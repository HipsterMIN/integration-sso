package io.github.hipstermin.idem.hub.localaccount;

import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import io.github.hipstermin.idem.common.domain.AuthResult;
import io.github.hipstermin.idem.common.event.AuditLogEvent;
import io.github.hipstermin.idem.common.util.CorrelationIdHolder;
import io.github.hipstermin.idem.hub.audit.AuditLogPublisher;
import io.github.hipstermin.idem.hub.credential.PasswordRules;
import io.github.hipstermin.idem.hub.credential.SecretSealer;
import io.github.hipstermin.idem.hub.credential.TotpCodes;
import io.github.hipstermin.idem.hub.localaccount.LocalLoginTx.Step;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalLong;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 아이디 · 비밀번호 로그인(2.0 PR-2.0-2f-2, {@code docs/oidc-issuer-design.md} §6.6) — 비밀번호 → (첫 로그인이면 비밀번호 바꾸기) →
 * (2단계가 필요하면 TOTP 등록 · 검증) → 끝. 화면({@code LocalPasswordLoginController})과 인증 수단({@link LocalPasswordProvider})이 쓴다.
 *
 * <ul>
 *   <li><b>브라우저에 묶는다.</b> 화면을 처음 연 브라우저의 쿠키 값(해시)을 로그인에 적고, 그 뒤의 요청은 같은 값을 대야 한다 —
 *       남이 시작한 로그인의 주소를 받아 이어 가지 못하고, 다른 사이트가 form 을 대신 보내지 못한다(쿠키는 SameSite=Lax 다).</li>
 *   <li><b>끝나면 1회용 값을 브라우저에 준다.</b> 인증 결과는 그 값을 댄 요청에만 나간다 — 로그인을 시작한 쪽(주소를 아는 쪽)이
 *       이용자가 인증을 마친 틈에 결과를 가로채지 못한다.</li>
 *   <li>틀린 이름 · 틀린 비밀번호 · 꺼진 계정은 같은 말로 답한다. 없는 이름에도 해시를 한 번 계산한다(걸리는 시간이 같게).
 *       잠긴 계정은 잠겼다고 알린다 — 잠긴 것을 모르고 계속 넣는 이용자에게는 알려야 하는 상태다(관리자 로그인과 같다).</li>
 *   <li>실패는 계정마다 센다(비밀번호와 2단계 코드를 함께). 한도에 닿으면 잠근다. 잠금은 이미 로그인한 세션을 끊지 않는다 —
 *       남의 이름으로 틀린 비밀번호를 넣어 그 사람을 로그아웃시키지 못한다.</li>
 * </ul>
 */
@Slf4j
@Service
public class LocalLoginService {

    public static final String ACTION_LOGIN_FAILED = "LOCAL_LOGIN_FAILED";
    public static final String ACTION_LOCKED = "LOCAL_ACCOUNT_LOCKED";
    public static final String ACTION_PASSWORD_CHANGED = "LOCAL_PASSWORD_CHANGED";
    public static final String ACTION_MFA_ENROLLED = "LOCAL_MFA_ENROLLED";
    public static final String ACTION_MFA_FAILED = "LOCAL_MFA_FAILED";

    static final String BAD_CREDENTIALS = "아이디 또는 비밀번호가 맞지 않습니다.";
    static final String LOCKED = "계정이 잠겨 있습니다. 잠시 뒤에 다시 시도하거나 관리자에게 문의하세요.";
    static final String EXPIRED = "로그인 시간이 지났거나 이미 끝난 로그인입니다. 처음부터 다시 시도하세요.";
    static final String OTHER_BROWSER = "이 브라우저에서 시작한 로그인이 아닙니다. 처음부터 다시 시도하세요.";
    static final String UNAVAILABLE = "이 계정으로는 로그인을 마칠 수 없습니다. 관리자에게 문의하세요.";
    static final String PASSWORD_MISMATCH = "두 비밀번호가 다릅니다.";
    static final String BAD_CODE = "코드가 맞지 않습니다.";
    static final String USED_CODE = "이미 사용한 코드입니다. 다음 코드를 입력하세요.";
    /** 받는 비밀번호의 가장 긴 길이 — 해시는 길이만큼 일을 한다. */
    static final int MAX_PASSWORD_LENGTH = 256;

    private final LocalAccountRepository accounts;
    private final LocalAccountService accountService;
    private final LocalAccountLogins logins;
    private final LocalLoginTxStore txs;
    private final LocalAccountProperties props;
    private final SecretSealer sealer;
    private final AuditLogPublisher audit;
    private final Clock clock;
    /** 없는 이름에 견줄 해시 — 처음 쓸 때 한 번 만든다. */
    private volatile String dummyHash;

    @Autowired
    public LocalLoginService(LocalAccountRepository accounts, LocalAccountService accountService, LocalAccountLogins logins,
                             LocalLoginTxStore txs, LocalAccountProperties props, SecretSealer localAccountTotpSealer, AuditLogPublisher audit) {
        this(accounts, accountService, logins, txs, props, localAccountTotpSealer, audit, Clock.systemUTC());
    }

    LocalLoginService(LocalAccountRepository accounts, LocalAccountService accountService, LocalAccountLogins logins, LocalLoginTxStore txs,
                      LocalAccountProperties props, SecretSealer sealer, AuditLogPublisher audit, Clock clock) {
        this.accounts = accounts;
        this.accountService = accountService;
        this.logins = logins;
        this.txs = txs;
        this.props = props;
        this.sealer = sealer;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * 화면에 보일 것.
     *
     * @param kind       FORM(지금 걸음의 화면) · PROCEED({@code url} 로 넘긴다) · GONE(이 로그인은 이어 갈 수 없다)
     * @param message    화면에 보일 말(없으면 null)
     * @param totpSecret 등록 화면에 보일 TOTP 비밀(base32). 그 밖의 화면에서는 null
     */
    public record Page(Kind kind, Step step, String txId, String message, String totpSecret, String otpauthUri, String url) {
        public enum Kind { FORM, PROCEED, GONE }
    }

    /** 끝난 로그인의 결과. */
    public record Verified(String accountId, String name, AuthResult.AuthLevel level, Instant verifiedAt) {}

    // ── 인증 수단이 부르는 것 ─────────────────────────────────────────────────────────

    /** @return 새 로그인의 식별자 */
    public String start(String returnUrl, boolean secondFactorRequested) {
        String txId = "lp-" + CryptoProviders.current().randomHex(24);
        txs.save(LocalLoginTx.builder().txId(txId).returnUrl(returnUrl).secondFactorRequested(secondFactorRequested).step(Step.PASSWORD)
                .expiresAt(clock.instant().plusSeconds(Math.max(60, props.getLogin().getTxSeconds()))).build());
        return txId;
    }

    /**
     * 끝난 로그인의 결과를 한 번 내준다.
     *
     * @param proof 끝났을 때 브라우저에 준 1회용 값. 맞지 않으면 내주지 않고, 로그인도 그대로 둔다(값을 가진 브라우저가 뒤에 올 수 있다)
     */
    public Optional<Verified> finish(String txId, String proof) {
        Optional<LocalLoginTx> found = txs.find(txId);
        if (found.isEmpty() || found.get().step() != Step.DONE || proof == null || proof.isBlank()) return Optional.empty();
        LocalLoginTx tx = found.get();
        if (!CryptoProviders.current().constantTimeEquals(tx.proofHash(), hash(proof))) return Optional.empty();
        if (!txs.delete(txId)) return Optional.empty();                  // 한 번만 — 같은 값을 든 요청이 동시에 둘이면 하나만 받는다
        LocalAccountEntity account = accounts.findById(tx.accountId()).orElse(null);
        if (account == null || account.getStatus() != LocalAccountStatus.ACTIVE) return Optional.empty();
        String name = account.getDisplayName() != null ? account.getDisplayName() : account.getUsername();
        return Optional.of(new Verified(account.getAccountId(), name,
                tx.secondFactorDone() ? AuthResult.AuthLevel.L2 : AuthResult.AuthLevel.L1, clock.instant()));
    }

    // ── 화면이 부르는 것 ────────────────────────────────────────────────────────────

    /** 화면을 연다 — 처음 연 브라우저에 묶는다. */
    public Page open(String txId, String binding) {
        Optional<LocalLoginTx> found = txs.find(txId);
        if (found.isEmpty() || binding == null || binding.isBlank()) return gone(txId, EXPIRED);
        LocalLoginTx tx = found.get();
        if (tx.bindingHash() == null) {
            tx = tx.toBuilder().bindingHash(hash(binding)).build();
            txs.save(tx);
        } else if (!CryptoProviders.current().constantTimeEquals(tx.bindingHash(), hash(binding))) {
            return gone(txId, OTHER_BROWSER);
        }
        return form(tx, null);
    }

    @Transactional
    public Page submitPassword(String txId, String binding, String username, String password, String ip) {
        Bound bound = bound(txId, binding);
        if (bound.refused() != null) return bound.refused();
        LocalLoginTx tx = bound.tx();
        if (tx.step() != Step.PASSWORD) return form(tx, null);          // 순서가 어긋난 제출 — 지금 걸음의 화면을 다시 보인다
        Instant now = clock.instant();
        String name = username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
        String given = password == null || password.length() > MAX_PASSWORD_LENGTH ? "" : password;
        PasswordRules rules = props.passwordRules();
        LocalAccountEntity account = name.isEmpty() ? null : accounts.findByUsername(name).orElse(null);
        if (account == null) {
            rules.matches(given, dummyHash(rules));                     // 없는 이름도 같은 시간이 걸리게
            record(ACTION_LOGIN_FAILED, false, null, ip, "unknown user");
            return form(tx, BAD_CREDENTIALS);
        }
        if (account.getStatus() == LocalAccountStatus.DISABLED) {
            rules.matches(given, account.getPasswordHash());
            record(ACTION_LOGIN_FAILED, false, account, ip, "disabled");
            return form(tx, BAD_CREDENTIALS);
        }
        if (account.isEffectivelyLocked(now)) {
            record(ACTION_LOGIN_FAILED, false, account, ip, "locked");
            return form(tx, LOCKED);
        }
        if (account.getStatus() == LocalAccountStatus.LOCKED) {
            logins.releaseExpiredLock(account.getAccountId(), now);     // 시한이 지났다
        }
        // 빈 값이어도 해시는 계산한다 — 있는 이름과 없는 이름의 걸리는 시간이 같게
        boolean matches = rules.matches(given, account.getPasswordHash());
        if (given.isEmpty() || !matches) {
            fail(account, ip, "bad password", now);
            return form(tx, BAD_CREDENTIALS);
        }
        tx = tx.toBuilder().accountId(account.getAccountId()).build();
        if (account.isMustChangePassword()) {
            tx = tx.toBuilder().step(Step.CHANGE_PASSWORD).build();
            txs.save(tx);
            return form(tx, null);
        }
        return afterCredentials(tx, account, ip, now);
    }

    @Transactional
    public Page submitNewPassword(String txId, String binding, String next, String confirm, String ip) {
        Bound bound = bound(txId, binding);
        if (bound.refused() != null) return bound.refused();
        LocalLoginTx tx = bound.tx();
        if (tx.step() != Step.CHANGE_PASSWORD) return form(tx, null);
        LocalAccountEntity account = usable(tx);
        if (account == null) return gone(txId, UNAVAILABLE);
        if (next == null || !next.equals(confirm)) return form(tx, PASSWORD_MISMATCH);
        if (next.length() > MAX_PASSWORD_LENGTH) return form(tx, "비밀번호는 " + MAX_PASSWORD_LENGTH + "자 이하여야 합니다.");
        List<String> violations = accountService.passwordViolations(account, next);
        if (!violations.isEmpty()) return form(tx, "비밀번호를 다시 정하세요: " + String.join(", ", violations));
        accountService.applyNewPassword(account, next, false);
        record(ACTION_PASSWORD_CHANGED, true, account, ip, null);
        return afterCredentials(tx, account, ip, clock.instant());
    }

    @Transactional
    public Page submitTotp(String txId, String binding, String code, String ip) {
        Bound bound = bound(txId, binding);
        if (bound.refused() != null) return bound.refused();
        LocalLoginTx tx = bound.tx();
        if (tx.step() != Step.TOTP_ENROLL && tx.step() != Step.TOTP_VERIFY) return form(tx, null);
        LocalAccountEntity account = usable(tx);
        if (account == null) return gone(txId, UNAVAILABLE);
        Instant now = clock.instant();
        if (account.isEffectivelyLocked(now)) {
            record(ACTION_LOGIN_FAILED, false, account, ip, "locked");
            return form(tx, LOCKED);
        }
        boolean enrolling = tx.step() == Step.TOTP_ENROLL;
        String sealed = enrolling ? tx.pendingTotpSecret() : account.getTotpSecretEnc();
        if (sealed == null) return gone(txId, EXPIRED);                 // 그사이 2단계가 초기화됐다 — 처음부터 다시
        String secret = sealer.open(sealed);
        TotpCodes totp = props.totp();
        OptionalLong step = totp.matchedStep(secret, code == null ? null : code.trim(), now);
        if (step.isEmpty()) {
            fail(account, ip, enrolling ? "bad enroll code" : "bad totp", now);
            record(ACTION_MFA_FAILED, false, account, ip, enrolling ? "enroll" : "verify");
            return form(tx, BAD_CODE);
        }
        // 같은 스텝의 코드는 한 번만(RFC 6238 §5.2) — 훔쳐 본 코드를 창 안에서 되쓰지 못한다. 실패로 세지는 않는다(이용자가 두 번 누른 것일 수 있다)
        if (!txs.consumeTotpStep(account.getAccountId(), step.getAsLong(), totp.stepConsumptionTtl())) {
            record(ACTION_MFA_FAILED, false, account, ip, "totp reuse");
            return form(tx, USED_CODE);
        }
        if (enrolling) {
            logins.enrollTotp(account.getAccountId(), sealer.seal(secret));
            record(ACTION_MFA_ENROLLED, true, account, ip, null);
        }
        return done(tx, account, true, ip, now);
    }

    // ── 걸음 ────────────────────────────────────────────────────────────────────────

    /** 비밀번호까지 지났다 — 2단계가 필요하면 그 화면으로, 아니면 끝낸다. */
    private Page afterCredentials(LocalLoginTx tx, LocalAccountEntity account, String ip, Instant now) {
        boolean secondFactor = account.isTotpEnrolled() || props.getMfa().isRequired() || tx.secondFactorRequested();
        if (!secondFactor) return done(tx, account, false, ip, now);
        if (account.isTotpEnrolled()) {
            tx = tx.toBuilder().step(Step.TOTP_VERIFY).build();
        } else {
            tx = tx.toBuilder().step(Step.TOTP_ENROLL).pendingTotpSecret(sealer.seal(props.totp().generateSecret())).build();
        }
        txs.save(tx);
        return form(tx, null);
    }

    private Page done(LocalLoginTx tx, LocalAccountEntity account, boolean secondFactorDone, String ip, Instant now) {
        if (!logins.recordSuccess(account.getAccountId(), ip, now)) return gone(tx.txId(), UNAVAILABLE);
        String proof = CryptoProviders.current().randomHex(32);
        txs.save(tx.toBuilder().step(Step.DONE).secondFactorDone(secondFactorDone).pendingTotpSecret(null).proofHash(hash(proof)).build());
        String url = tx.returnUrl() + (tx.returnUrl().contains("?") ? "&" : "?") + LocalPasswordProvider.PARAM_PROOF + "=" + proof;
        log.info("[LocalLogin] 로그인 끝: account={} secondFactor={} tx={}", account.getAccountId(), secondFactorDone, tx.txId());
        return new Page(Page.Kind.PROCEED, Step.DONE, tx.txId(), null, null, null, url);
    }

    private void fail(LocalAccountEntity account, String ip, String reason, Instant now) {
        int attempts = logins.registerFailure(account.getAccountId(), props.lockout(), now);
        record(ACTION_LOGIN_FAILED, false, account, ip, reason + " attempts=" + attempts);
        if (props.lockout().reached(attempts)) {
            record(ACTION_LOCKED, false, account, ip, "attempts=" + attempts);
            log.warn("[LocalLogin] 잠금 account={} attempts={}", account.getAccountId(), attempts);
        }
    }

    // ── 도우미 ──────────────────────────────────────────────────────────────────────

    private record Bound(LocalLoginTx tx, Page refused) {}

    /** 이 브라우저가 연 로그인인가. 화면을 열지 않고 보낸 것(묶이지 않은 로그인)도 받지 않는다. */
    private Bound bound(String txId, String binding) {
        Optional<LocalLoginTx> found = txs.find(txId);
        if (found.isEmpty()) return new Bound(null, gone(txId, EXPIRED));
        LocalLoginTx tx = found.get();
        if (binding == null || binding.isBlank() || tx.bindingHash() == null
                || !CryptoProviders.current().constantTimeEquals(tx.bindingHash(), hash(binding))) {
            return new Bound(null, gone(txId, OTHER_BROWSER));
        }
        return new Bound(tx, null);
    }

    /** 비밀번호가 맞았던 계정 — 그사이 없어졌거나 꺼졌으면 null. */
    private LocalAccountEntity usable(LocalLoginTx tx) {
        if (tx.accountId() == null) return null;
        LocalAccountEntity account = accounts.findById(tx.accountId()).orElse(null);
        return account == null || account.getStatus() == LocalAccountStatus.DISABLED ? null : account;
    }

    private Page form(LocalLoginTx tx, String message) {
        if (tx.step() == Step.DONE) return gone(tx.txId(), EXPIRED);    // 1회용 값은 이미 나갔다 — 다시 보일 수 없다
        if (tx.step() == Step.TOTP_ENROLL) {
            LocalAccountEntity account = usable(tx);
            if (account == null || tx.pendingTotpSecret() == null) return gone(tx.txId(), UNAVAILABLE);
            String secret = sealer.open(tx.pendingTotpSecret());
            return new Page(Page.Kind.FORM, tx.step(), tx.txId(), message, secret, props.totp().otpauthUri(account.getUsername(), secret), null);
        }
        return new Page(Page.Kind.FORM, tx.step(), tx.txId(), message, null, null, null);
    }

    private static Page gone(String txId, String message) {
        return new Page(Page.Kind.GONE, null, txId, message, null, null, null);
    }

    private static String hash(String value) {
        return CryptoProviders.current().sha256Hex(value);
    }

    private String dummyHash(PasswordRules rules) {
        String hash = dummyHash;
        if (hash == null) {
            hash = rules.hash(CryptoProviders.current().randomHex(16));
            dummyHash = hash;
        }
        return hash;
    }

    /**
     * 감사에 남긴다 — 분류 AUTH. 없는 이름으로 온 시도에는 넣은 이름을 적지 않는다(이름 칸에 비밀번호를 넣는 일이 있다).
     * 주체는 registry 의 사용자 ID 다 — 처음 로그인이면 아직 없다. 성공한 로그인은 인증 수단의 공통 감사(PROVIDER_VERIFIED)가 남긴다.
     */
    private void record(String action, boolean success, LocalAccountEntity account, String ip, String detail) {
        audit.publish(AuditLogPublisher.AuditEntry.builder()
                .eventCategory(AuditLogEvent.CATEGORY_AUTH)
                .eventAction(action)
                .actorType(AuditLogEvent.ACTOR_USER)
                .actorId(account == null ? null : account.getMemberId())
                .resourceType(LocalAccountService.RESOURCE)
                .resourceId(account == null ? null : account.getAccountId())
                .sourceIp(ip)
                .correlationId(CorrelationIdHolder.get())
                .outcome(success ? AuditLogEvent.OUTCOME_SUCCESS : AuditLogEvent.OUTCOME_FAILURE)
                .outcomeDetail(detail)
                .build());
    }
}
