package io.github.hipstermin.idem.hub.localaccount;

import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import io.github.hipstermin.idem.common.domain.AuthResult;
import io.github.hipstermin.idem.common.event.AuditLogEvent;
import io.github.hipstermin.idem.common.util.CorrelationIdHolder;
import io.github.hipstermin.idem.hub.audit.AuditLogPublisher;
import io.github.hipstermin.idem.hub.credential.Lockout;
import io.github.hipstermin.idem.hub.credential.PasswordRules;
import io.github.hipstermin.idem.hub.credential.SecretSealer;
import io.github.hipstermin.idem.hub.credential.TotpCodes;
import io.github.hipstermin.idem.hub.localaccount.LocalLoginTx.Step;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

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
    /** 비밀번호가 맞았다 — 로그인을 끝내지 않아도 남는다(2.0 fix-13). 끝난 로그인은 인증 수단의 공통 감사가 따로 남긴다 */
    public static final String ACTION_PASSWORD_ACCEPTED = "LOCAL_PASSWORD_ACCEPTED";

    static final String BAD_CREDENTIALS = "아이디 또는 비밀번호가 맞지 않습니다.";
    static final String LOCKED = "계정이 잠겨 있습니다. 잠시 뒤에 다시 시도하거나 관리자에게 문의하세요.";
    static final String EXPIRED = "로그인 시간이 지났거나 이미 끝난 로그인입니다. 처음부터 다시 시도하세요.";
    static final String OTHER_BROWSER = "이 브라우저에서 시작한 로그인이 아닙니다. 처음부터 다시 시도하세요.";
    static final String UNAVAILABLE = "이 계정으로는 로그인을 마칠 수 없습니다. 관리자에게 문의하세요.";
    static final String PASSWORD_MISMATCH = "두 비밀번호가 다릅니다.";
    static final String BAD_CODE = "코드가 맞지 않습니다.";
    static final String USED_CODE = "이미 사용한 코드입니다. 다음 코드를 입력하세요.";
    static final String BUSY = "지금은 요청이 많습니다. 잠시 뒤에 다시 시도하세요.";
    static final String TOO_MANY = "이 로그인으로 너무 많이 시도했습니다. 처음부터 다시 시도하세요.";
    static final String CHANGED = "그사이 이 계정의 비밀번호나 2단계 인증이 바뀌었습니다. 처음부터 다시 로그인하세요.";
    static final String TEMP_EXPIRED = "임시 비밀번호의 유효 기간이 지났습니다. 관리자에게 새 임시 비밀번호를 요청하세요.";
    static final String MFA_UNREADABLE = "이 계정의 2단계 인증 정보를 읽을 수 없습니다. 관리자에게 2단계 초기화를 요청하세요.";
    static final String ENROLL_CLOSED = "2단계 인증이 필요하지만 등록할 수 있는 기간이 지났습니다. 관리자에게 2단계 초기화를 요청하세요.";
    /** 해시를 계산할 차례를 기다리는 시간 — 넘으면 "잠시 뒤 다시" 로 답한다. */
    static final long HASH_WAIT_MS = 2_000;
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
    /** 동시에 도는 비밀번호 해시(PBKDF2)의 수를 묶는다 — 로그인하지 않은 요청이 CPU 를 다 쓰지 못한다(2.0 fix-13, 4차 점검 M11). */
    private final Semaphore hashing;
    /** 해시를 계산할 차례를 기다리는 시간(ms) — 테스트가 줄인다. */
    long hashWaitMs = HASH_WAIT_MS;
    private final FailureAuditCap auditCap;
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
        this.hashing = new Semaphore(props.concurrentHashes(), true);
        this.auditCap = new FailureAuditCap(props.getLogin().getFailureAuditPerMinute());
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
        // 끝난 뒤에 자격 증명이 다시 정해졌으면(관리자가 임시 비밀번호 · 2단계를 다시 냈다 — 그때 세션도 끊는다) 이 로그인의 결과는 내주지 않는다.
        // 종전에는 1회용 값을 든 브라우저가 끊긴 세션 대신 새 세션을 받았다(2.0 fix-13, 4차 점검 M10)
        if (tx.credentialVersion() == null || tx.credentialVersion() != account.getCredentialVersion()) return Optional.empty();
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

    /**
     * 비밀번호 제출. <b>트랜잭션이 없다</b>(2.0 fix-13, 4차 점검 M11) — 해시(PBKDF2 31만 회)를 DB 연결을 쥔 채 계산하지 않는다. 계정은 짧게 읽고,
     * 적는 것은 문장 하나씩이다({@link LocalAccountLogins}).
     */
    public Page submitPassword(String txId, String binding, String username, String password, String ip) {
        Bound bound = bound(txId, binding);
        if (bound.refused() != null) return bound.refused();
        LocalLoginTx tx = bound.tx();
        if (tx.step() != Step.PASSWORD) return form(tx, null);          // 순서가 어긋난 제출 — 지금 걸음의 화면을 다시 보인다
        // 로그인 한 건으로 낼 수 있는 횟수 — 실패해도 로그인은 그대로라, 상한이 없으면 한 건으로 10분 동안 몇 번이고 낸다
        long submissions = txs.countSubmission(txId, Duration.ofSeconds(Math.max(60, props.getLogin().getTxSeconds())));
        if (submissions > props.getLogin().getMaxSubmissions()) {
            txs.delete(txId);
            return gone(txId, TOO_MANY);
        }
        Instant now = clock.instant();
        String name = username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
        String given = password == null || password.length() > MAX_PASSWORD_LENGTH ? "" : password;
        LocalAccountEntity account = name.isEmpty() ? null : accounts.findByUsername(name).orElse(null);
        if (!acquireHashing()) return form(tx, BUSY);
        try {
            return verifyPassword(tx, account, given, ip, now);
        } finally {
            hashing.release();
        }
    }

    private Page verifyPassword(LocalLoginTx tx, LocalAccountEntity account, String given, String ip, Instant now) {
        PasswordRules rules = props.passwordRules();
        if (account == null) {
            rules.matches(given, dummyHash(rules));                     // 없는 이름도 같은 시간이 걸리게
            failed(null, ip, "unknown user", now);
            return form(tx, BAD_CREDENTIALS);
        }
        if (account.getStatus() == LocalAccountStatus.DISABLED) {
            rules.matches(given, account.getPasswordHash());
            failed(account, ip, "disabled", now);
            return form(tx, BAD_CREDENTIALS);
        }
        if (account.isEffectivelyLocked(now)) {
            failed(account, ip, "locked", now);
            return form(tx, LOCKED);
        }
        if (account.getStatus() == LocalAccountStatus.LOCKED) {
            logins.releaseExpiredLock(account.getAccountId(), now);     // 시한이 지났다
        }
        // 검증보다 먼저 센다 — 동시에 보낸 시도도 한도까지만 검증된다
        Lockout lockout = props.lockout();
        int attempts = logins.reserveAttempt(account.getAccountId(), now);
        if (attempts == 0 || attempts > lockout.maxAttempts()) return overLimit(tx, account, attempts, lockout, ip, now);
        // 빈 값이어도 해시는 계산한다 — 있는 이름과 없는 이름의 걸리는 시간이 같게
        boolean matches = rules.matches(given, account.getPasswordHash());
        if (given.isEmpty() || !matches) {
            failed(account, ip, "bad password attempts=" + attempts, now);
            if (logins.lockIfReached(account.getAccountId(), attempts, lockout, now)) locked(account, ip, attempts);
            return form(tx, BAD_CREDENTIALS);
        }
        logins.releaseAttempt(account.getAccountId(), now);            // 맞은 시도는 실패가 아니다 — 올린 것을 되돌린다
        // 관리자가 낸 임시 비밀번호에는 기한이 있다. 맞았을 때만 그렇게 말한다(틀린 쪽에는 같은 말)
        if (account.isMustChangePassword() && !account.getPasswordChangedAt().plus(props.onboarding()).isAfter(now)) {
            failed(account, ip, "temporary password expired", now);
            return form(tx, TEMP_EXPIRED);
        }
        // 비밀번호가 맞았다는 사실은 로그인을 끝내지 않아도 남는다 — 2단계에서 멈춘 로그인은 비밀번호가 새어 나갔다는 신호일 수 있다
        record(ACTION_PASSWORD_ACCEPTED, true, account, ip, null);
        tx = tx.toBuilder().accountId(account.getAccountId()).credentialVersion(account.getCredentialVersion()).build();
        if (account.isMustChangePassword()) {
            tx = tx.toBuilder().step(Step.CHANGE_PASSWORD).build();
            txs.save(tx);
            return form(tx, null);
        }
        return afterCredentials(tx, account, ip, now);
    }

    /**
     * 새 비밀번호. 해시(최근 비밀번호와의 대조 · 새 해시)는 트랜잭션 밖에서 계산하고, 바꾸는 것만 짧은 트랜잭션으로 한다
     * ({@link LocalAccountService#changePasswordAtLogin} — 이 로그인이 본 자격 증명의 판일 때만 바꾼다).
     */
    public Page submitNewPassword(String txId, String binding, String next, String confirm, String ip) {
        Bound bound = bound(txId, binding);
        if (bound.refused() != null) return bound.refused();
        LocalLoginTx tx = bound.tx();
        if (tx.step() != Step.CHANGE_PASSWORD) return form(tx, null);
        Usable usable = usable(tx);
        if (usable.refused() != null) return usable.refused();
        LocalAccountEntity account = usable.account();
        if (next == null || !next.equals(confirm)) return form(tx, PASSWORD_MISMATCH);
        if (next.length() > MAX_PASSWORD_LENGTH) return form(tx, "비밀번호는 " + MAX_PASSWORD_LENGTH + "자 이하여야 합니다.");
        if (!acquireHashing()) return form(tx, BUSY);
        String hash;
        try {
            List<String> violations = accountService.passwordViolations(account, next);
            if (!violations.isEmpty()) return form(tx, "비밀번호를 다시 정하세요: " + String.join(", ", violations));
            hash = props.passwordRules().hash(next);
        } finally {
            hashing.release();
        }
        // 세워 둔 사이에 비밀번호가 다시 정해졌으면(관리자가 다시 냈다 · 주인이 바꿨다) 덮어쓰지 않는다(4차 점검 M10)
        Integer version = accountService.changePasswordAtLogin(account.getAccountId(), tx.credentialVersion(), hash);
        if (version == null) return changed(tx);
        record(ACTION_PASSWORD_CHANGED, true, account, ip, null);
        return afterCredentials(tx.toBuilder().credentialVersion(version).build(), account, ip, clock.instant());
    }

    /** 2단계 코드. 트랜잭션이 없다 — 적는 것은 문장 하나씩이고, 문장마다 조건이 있다(판 · 상태). */
    public Page submitTotp(String txId, String binding, String code, String ip) {
        Bound bound = bound(txId, binding);
        if (bound.refused() != null) return bound.refused();
        LocalLoginTx tx = bound.tx();
        if (tx.step() != Step.TOTP_ENROLL && tx.step() != Step.TOTP_VERIFY) return form(tx, null);
        Usable usable = usable(tx);
        if (usable.refused() != null) return usable.refused();
        LocalAccountEntity account = usable.account();
        Instant now = clock.instant();
        if (account.isEffectivelyLocked(now)) {
            failed(account, ip, "locked", now);
            return form(tx, LOCKED);
        }
        boolean enrolling = tx.step() == Step.TOTP_ENROLL;
        if (enrolling && !account.canEnrollTotp(now)) {
            // 등록 화면에 세워 둔 사이에 등록할 수 있는 기간이 끝났다
            record(ACTION_MFA_FAILED, false, account, ip, "enroll window closed");
            txs.delete(txId);
            return gone(txId, ENROLL_CLOSED);
        }
        String sealed = enrolling ? tx.pendingTotpSecret() : account.getTotpSecretEnc();
        if (sealed == null) return gone(txId, EXPIRED);                 // 그사이 2단계가 초기화됐다 — 처음부터 다시
        // 검증보다 먼저 센다 — 동시에 보낸 코드도 한도까지만 견준다
        Lockout lockout = props.lockout();
        int attempts = logins.reserveAttempt(account.getAccountId(), now);
        if (attempts == 0 || attempts > lockout.maxAttempts()) return overLimit(tx, account, attempts, lockout, ip, now);
        String secret;
        try {
            secret = sealer.open(sealed);
        } catch (RuntimeException e) {
            // 봉인을 열지 못한다 — 봉인 키(IDEM_HUB_ADMIN_SECRET_KEY)가 바뀌었다. 종전에는 이 걸음이 500 이었다(4차 점검 — fix-15).
            // 이용자의 잘못이 아니므로 실패로 세지 않는다. 다시 등록하게 열지도 않는다 — 관리자가 2단계를 초기화해야 한다
            logins.releaseAttempt(account.getAccountId(), now);
            log.error("[LocalLogin] 2단계 비밀의 봉인을 열지 못했다 — 봉인 키(IDEM_HUB_ADMIN_SECRET_KEY)가 바뀌었는가. accountId={} 관리자가 이 계정의 "
                    + "2단계를 초기화해야 한다(관리 콘솔 · POST /api/v1/admin/local-accounts/{id}/reset-mfa): {}", account.getAccountId(), e.toString());
            record(ACTION_MFA_FAILED, false, account, ip, "totp secret unreadable");
            txs.delete(txId);
            return gone(txId, MFA_UNREADABLE);
        }
        TotpCodes totp = props.totp();
        OptionalLong step = totp.matchedStep(secret, code == null ? null : code.trim(), now);
        if (step.isEmpty()) {
            failed(account, ip, (enrolling ? "bad enroll code" : "bad totp") + " attempts=" + attempts, now);
            record(ACTION_MFA_FAILED, false, account, ip, enrolling ? "enroll" : "verify");
            if (logins.lockIfReached(account.getAccountId(), attempts, lockout, now)) locked(account, ip, attempts);
            return form(tx, BAD_CODE);
        }
        // 같은 스텝의 코드는 한 번만(RFC 6238 §5.2) — 훔쳐 본 코드를 창 안에서 되쓰지 못한다. 실패로 세지는 않는다(이용자가 두 번 누른 것일 수 있다)
        if (!txs.consumeTotpStep(account.getAccountId(), step.getAsLong(), totp.stepConsumptionTtl())) {
            logins.releaseAttempt(account.getAccountId(), now);
            record(ACTION_MFA_FAILED, false, account, ip, "totp reuse");
            return form(tx, USED_CODE);
        }
        if (enrolling) {
            // 판이 그대로이고, 아직 등록이 없고, 등록 기간 안일 때만 — 세워 둔 사이에 등록된 TOTP 를 덮어쓰지 않는다(4차 점검 M10 · M12)
            Integer version = logins.enrollTotp(account.getAccountId(), sealer.seal(secret), tx.credentialVersion(), now);
            if (version == null) {
                logins.releaseAttempt(account.getAccountId(), now);
                return changed(tx);
            }
            tx = tx.toBuilder().credentialVersion(version).build();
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
        } else if (account.canEnrollTotp(now)) {
            tx = tx.toBuilder().step(Step.TOTP_ENROLL).pendingTotpSecret(sealer.seal(props.totp().generateSecret())).build();
        } else {
            // 2단계가 필요한데 등록이 없고, 스스로 등록할 수 있는 기간도 아니다(2.0 fix-13, 4차 점검 M12). 종전에는 그 자리에서 등록했다 —
            // "필요" 는 요청이 정할 수 있어(level=L2), 비밀번호만 아는 사람이 남의 계정에 제 TOTP 를 등록할 수 있었다
            record(ACTION_MFA_FAILED, false, account, ip, "enroll window closed");
            txs.delete(tx.txId());
            return gone(tx.txId(), ENROLL_CLOSED);
        }
        txs.save(tx);
        return form(tx, null);
    }

    private Page done(LocalLoginTx tx, LocalAccountEntity account, boolean secondFactorDone, String ip, Instant now) {
        // 그사이 계정이 꺼졌거나 잠겼거나 자격 증명이 바뀌었으면 끝내지 않는다
        if (tx.credentialVersion() == null || !logins.recordSuccess(account.getAccountId(), ip, now, tx.credentialVersion())) {
            txs.delete(tx.txId());
            return gone(tx.txId(), UNAVAILABLE);
        }
        String proof = CryptoProviders.current().randomHex(32);
        txs.save(tx.toBuilder().step(Step.DONE).secondFactorDone(secondFactorDone).pendingTotpSecret(null).proofHash(hash(proof)).build());
        String url = tx.returnUrl() + (tx.returnUrl().contains("?") ? "&" : "?") + LocalPasswordProvider.PARAM_PROOF + "=" + proof;
        log.info("[LocalLogin] 로그인 끝: account={} secondFactor={} tx={}", account.getAccountId(), secondFactorDone, tx.txId());
        return new Page(Page.Kind.PROCEED, Step.DONE, tx.txId(), null, null, null, url);
    }

    /** 먼저 센 수가 한도를 넘었거나(동시에 온 시도들) 그사이 계정을 쓸 수 없게 됐다 — 검증하지 않는다. */
    private Page overLimit(LocalLoginTx tx, LocalAccountEntity account, int attempts, Lockout lockout, String ip, Instant now) {
        if (attempts > 0 && logins.lockIfReached(account.getAccountId(), attempts, lockout, now)) locked(account, ip, attempts);
        LocalAccountEntity current = accounts.findById(account.getAccountId()).orElse(null);
        boolean disabled = current == null || current.getStatus() == LocalAccountStatus.DISABLED;
        failed(account, ip, disabled ? "disabled" : "locked", now);
        // 꺼진 계정은 틀린 비밀번호와 같은 말로 답한다. 비밀번호를 지난 걸음에서는 로그인을 끝낸다
        if (disabled) return tx.step() == Step.PASSWORD ? form(tx, BAD_CREDENTIALS) : gone(tx.txId(), UNAVAILABLE);
        return form(tx, LOCKED);
    }

    /** 실패 하나 — 감사에 적는다. 한 주소의 것은 분당 상한까지만 적는다(답은 한다). */
    private void failed(LocalAccountEntity account, String ip, String detail, Instant now) {
        if (auditCap.allow(ip, now)) record(ACTION_LOGIN_FAILED, false, account, ip, detail);
    }

    /** 잠겼다 — 언제나 적는다(계정마다 잠금 한 번이다). */
    private void locked(LocalAccountEntity account, String ip, int attempts) {
        record(ACTION_LOCKED, false, account, ip, "attempts=" + attempts);
        log.warn("[LocalLogin] 잠금 account={} attempts={}", account.getAccountId(), attempts);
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

    private record Usable(LocalAccountEntity account, Page refused) {}

    /**
     * 비밀번호가 맞았던 계정 — 그사이 없어졌거나 꺼졌으면 이어 가지 못한다. <b>자격 증명이 바뀌었어도</b> 이어 가지 못한다(2.0 fix-13,
     * 4차 점검 M10): 종전에는 계정이 꺼졌는지만 다시 봐서, 비밀번호 걸음을 지나 세워 둔 로그인이 그사이 다시 낸 임시 비밀번호 · 초기화한 2단계 ·
     * 주인이 바꾼 비밀번호 뒤에도 10분 동안 끝까지 갔다.
     */
    private Usable usable(LocalLoginTx tx) {
        LocalAccountEntity account = tx.accountId() == null ? null : accounts.findById(tx.accountId()).orElse(null);
        if (account == null || account.getStatus() == LocalAccountStatus.DISABLED) return new Usable(null, gone(tx.txId(), UNAVAILABLE));
        if (tx.credentialVersion() == null || tx.credentialVersion() != account.getCredentialVersion()) return new Usable(null, changed(tx));
        return new Usable(account, null);
    }

    /** 이 로그인이 본 자격 증명은 이제 없다 — 로그인을 끝낸다. */
    private Page changed(LocalLoginTx tx) {
        txs.delete(tx.txId());
        return gone(tx.txId(), CHANGED);
    }

    private boolean acquireHashing() {
        try {
            return hashing.tryAcquire(hashWaitMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private Page form(LocalLoginTx tx, String message) {
        if (tx.step() == Step.DONE) return gone(tx.txId(), EXPIRED);    // 1회용 값은 이미 나갔다 — 다시 보일 수 없다
        if (tx.step() == Step.TOTP_ENROLL) {
            Usable usable = usable(tx);
            if (usable.refused() != null) return usable.refused();
            if (tx.pendingTotpSecret() == null) return gone(tx.txId(), UNAVAILABLE);
            String secret = sealer.open(tx.pendingTotpSecret());
            return new Page(Page.Kind.FORM, tx.step(), tx.txId(), message, secret,
                    props.totp().otpauthUri(usable.account().getUsername(), secret), null);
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

    /**
     * 한 주소에서 온 실패를 감사에 적는 분당 상한(2.0 fix-13, 4차 점검 M11) — 로그인하지 않은 요청 하나가 감사 행 하나였다.
     * 넘는 것은 답만 하고 적지 않는다. 인스턴스마다 따로 센다(맞추지 않아도 된다 — 묶는 것이 목적이다).
     */
    static final class FailureAuditCap {
        private static final int ADDRESSES_MAX = 10_000;
        private final int perMinute;
        private final Map<String, long[]> windows = new ConcurrentHashMap<>();

        FailureAuditCap(int perMinute) {
            this.perMinute = perMinute;
        }

        boolean allow(String ip, Instant now) {
            if (perMinute <= 0) return true;
            long minute = now.getEpochSecond() / 60;
            if (windows.size() > ADDRESSES_MAX) windows.values().removeIf(w -> w[0] != minute);
            if (windows.size() > ADDRESSES_MAX) windows.clear();
            String key = ip == null ? "-" : ip;
            long count = windows.compute(key, (k, w) -> w == null || w[0] != minute ? new long[] {minute, 1} : new long[] {minute, w[1] + 1})[1];
            if (count == perMinute + 1L) {
                log.warn("[LocalLogin] 한 주소의 로그인 실패가 분당 {}건을 넘었다 — 이번 분의 나머지는 감사에 적지 않는다: ip={}", perMinute, key);
            }
            return count <= perMinute;
        }
    }
}
