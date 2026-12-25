package io.github.hipstermin.idem.hub.localaccount;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import io.github.hipstermin.idem.common.domain.AuthResult;
import io.github.hipstermin.idem.hub.audit.AuditLogPublisher;
import io.github.hipstermin.idem.hub.credential.Lockout;
import io.github.hipstermin.idem.hub.credential.SecretSealer;
import io.github.hipstermin.idem.hub.credential.TotpCodes;
import io.github.hipstermin.idem.hub.localaccount.LocalLoginService.Page;
import io.github.hipstermin.idem.hub.localaccount.LocalLoginTx.Step;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("아이디 · 비밀번호 로그인 — 비밀번호 → (첫 로그인이면 바꾸기) → (필요하면 2단계) → 끝. 연 브라우저에 묶이고, 결과는 1회용 값을 댄 요청에만 나간다")
class LocalLoginServiceTest {

    static final String RETURN = "https://hub.example/api/v1/handoff/login/continue?req=r1";
    static final String RIGHT = "Right-Pass-2026!";
    /** 해시는 느리다(PBKDF2) — 한 번만 만든다. */
    static final String RIGHT_HASH = new LocalAccountProperties().passwordRules().hash(RIGHT);
    static final String A = "browser-a-cookie";
    static final String B = "browser-b-cookie";

    Instant now = Instant.parse("2026-12-09T01:00:10Z");
    final Clock clock = new Clock() {
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    };
    final Map<String, LocalAccountEntity> byId = new LinkedHashMap<>();
    final MemoryTxStore txs = new MemoryTxStore();
    final MemoryLogins logins = new MemoryLogins();
    final LocalAccountProperties props = new LocalAccountProperties();
    final SecretSealer sealer = new SecretSealer(CryptoProviders.current().randomBytes(32), "idem-local-totp");
    @Mock LocalAccountRepository accounts;
    @Mock LocalAccountService accountService;
    @Mock AuditLogPublisher audit;
    LocalLoginService sut;

    /** 대역: 로그인 상태 — 시계가 지나면 없다. */
    class MemoryTxStore implements LocalLoginTxStore {
        final Map<String, LocalLoginTx> map = new HashMap<>();
        final Set<String> steps = new HashSet<>();

        @Override public void save(LocalLoginTx tx) { map.put(tx.txId(), tx); }

        @Override public Optional<LocalLoginTx> find(String txId) {
            LocalLoginTx tx = txId == null ? null : map.get(txId);
            return tx == null || !tx.expiresAt().isAfter(now) ? Optional.empty() : Optional.of(tx);
        }

        @Override public boolean delete(String txId) { return map.remove(txId) != null; }

        @Override public boolean consumeTotpStep(String accountId, long step, Duration ttl) { return steps.add(accountId + ":" + step); }
    }

    /** 대역: 로그인 길에서 계정에 적는 것 — 표의 문장과 같은 뜻으로 엔티티를 고친다. */
    class MemoryLogins implements LocalAccountLogins {
        @Override public int registerFailure(String accountId, Lockout lockout, Instant at) {
            LocalAccountEntity a = byId.get(accountId);
            a.setFailedAttempts((short) (a.getFailedAttempts() + 1));
            if (lockout.reached(a.getFailedAttempts()) && a.getStatus() == LocalAccountStatus.ACTIVE) {
                a.setStatus(LocalAccountStatus.LOCKED);
                a.setLockedUntil(lockout.until(at));
            }
            return a.getFailedAttempts();
        }

        @Override public void releaseExpiredLock(String accountId, Instant at) {
            LocalAccountEntity a = byId.get(accountId);
            if (a.getStatus() == LocalAccountStatus.LOCKED && a.getLockedUntil() != null && !a.getLockedUntil().isAfter(at)) {
                a.setStatus(LocalAccountStatus.ACTIVE);
                a.setFailedAttempts((short) 0);
                a.setLockedUntil(null);
            }
        }

        @Override public boolean recordSuccess(String accountId, String ip, Instant at) {
            LocalAccountEntity a = byId.get(accountId);
            if (a.getStatus() != LocalAccountStatus.ACTIVE) return false;
            a.setFailedAttempts((short) 0);
            a.setLockedUntil(null);
            a.setLastLoginAt(at);
            a.setLastLoginIp(ip);
            return true;
        }

        @Override public void enrollTotp(String accountId, String sealedSecret) {
            byId.get(accountId).setTotpSecretEnc(sealedSecret);
            byId.get(accountId).setTotpEnrolled(true);
        }

        @Override public void linkMember(String accountId, String memberId) { byId.get(accountId).setMemberId(memberId); }
    }

    @BeforeEach
    void setUp() {
        sut = new LocalLoginService(accounts, accountService, logins, txs, props, sealer, audit, clock);
        given(accounts.findByUsername(anyString())).willAnswer(inv ->
                byId.values().stream().filter(a -> a.getUsername().equals(inv.getArgument(0))).findFirst());
        given(accounts.findById(anyString())).willAnswer(inv -> Optional.ofNullable(byId.get((String) inv.getArgument(0))));
        given(accountService.passwordViolations(any(), anyString())).willAnswer(inv -> new ArrayList<String>());
    }

    LocalAccountEntity account(String id, String username) {
        LocalAccountEntity account = LocalAccountEntity.builder().accountId(id).username(username).passwordHash(RIGHT_HASH)
                .mustChangePassword(false).build();
        byId.put(id, account);
        return account;
    }

    /** 화면을 연 로그인. */
    String opened(boolean secondFactorRequested, String browser) {
        String tx = sut.start(RETURN, secondFactorRequested);
        assertThat(sut.open(tx, browser).kind()).isEqualTo(Page.Kind.FORM);
        return tx;
    }

    static String proofOf(Page page) {
        assertThat(page.kind()).as("끝난 화면: %s", page.message()).isEqualTo(Page.Kind.PROCEED);
        assertThat(page.url()).startsWith(RETURN + "&lp=");
        return page.url().substring(page.url().indexOf("&lp=") + 4);
    }

    /** 창(±1 스텝) 안의 어느 코드와도 다른 6자리. */
    String wrongCode(String secret) {
        TotpCodes totp = props.totp();
        Set<String> valid = Set.of(totp.currentCode(secret, now.minusSeconds(30)), totp.currentCode(secret, now), totp.currentCode(secret, now.plusSeconds(30)));
        for (int i = 0; ; i++) {
            String candidate = String.format("%06d", i);
            if (!valid.contains(candidate)) return candidate;
        }
    }

    List<AuditLogPublisher.AuditEntry> audited() {
        ArgumentCaptor<AuditLogPublisher.AuditEntry> entries = ArgumentCaptor.forClass(AuditLogPublisher.AuditEntry.class);
        verify(audit, atLeast(0)).publish(entries.capture());
        return entries.getAllValues();
    }

    @Test
    @DisplayName("비밀번호만으로 끝나는 로그인 — L1 이다. 끝나면 1회용 값이 돌아갈 주소에 붙고, 그 값을 대야 결과가 나가며 한 번만 나간다. 마지막 로그인이 적힌다")
    void passwordOnlyLoginEndsAtL1() {
        LocalAccountEntity kim = account("acc-1", "kim");
        kim.setDisplayName("김민수");
        kim.setFailedAttempts((short) 2);
        String tx = sut.start(RETURN, false);

        Page first = sut.open(tx, A);
        assertThat(first.kind()).isEqualTo(Page.Kind.FORM);
        assertThat(first.step()).isEqualTo(Step.PASSWORD);
        assertThat(first.message()).isNull();
        String proof = proofOf(sut.submitPassword(tx, A, " KIM ", RIGHT, "203.0.113.7"));     // 이름은 앞뒤 빈칸 · 대소문자를 가리지 않는다

        assertThat(proof).hasSize(64);
        assertThat(kim.getLastLoginIp()).isEqualTo("203.0.113.7");
        assertThat(kim.getLastLoginAt()).isEqualTo(now);
        assertThat(kim.getFailedAttempts()).as("성공하면 실패 수를 지운다").isZero();
        assertThat(sut.finish(tx, null)).as("값 없이").isEmpty();
        assertThat(sut.finish(tx, "0".repeat(64))).as("틀린 값").isEmpty();
        LocalLoginService.Verified verified = sut.finish(tx, proof).orElseThrow();   // 틀린 값이 로그인을 없애지 않았다
        assertThat(verified.accountId()).isEqualTo("acc-1");
        assertThat(verified.name()).isEqualTo("김민수");
        assertThat(verified.level()).isEqualTo(AuthResult.AuthLevel.L1);
        assertThat(verified.verifiedAt()).isEqualTo(now);
        assertThat(sut.finish(tx, proof)).as("한 번만").isEmpty();
        assertThat(sut.open(tx, A).kind()).isEqualTo(Page.Kind.GONE);
        assertThat(txs.map).isEmpty();
    }

    @Test
    @DisplayName("없는 이름 · 틀린 비밀번호 · 꺼진 계정은 같은 말로 답한다. 실패는 틀린 비밀번호만 센다. 없는 이름으로 온 시도의 감사에는 넣은 이름이 없다")
    void wrongCredentialsAnswerAlike() {
        LocalAccountEntity kim = account("acc-1", "kim");
        LocalAccountEntity off = account("acc-2", "lee");
        off.setStatus(LocalAccountStatus.DISABLED);
        String tx = opened(false, A);

        Page unknown = sut.submitPassword(tx, A, "typed-password-by-mistake", RIGHT, "ip");
        Page wrong = sut.submitPassword(tx, A, "kim", "Wrong-Pass-2026!", "ip");
        Page disabled = sut.submitPassword(tx, A, "lee", RIGHT, "ip");
        Page empty = sut.submitPassword(tx, A, "kim", null, "ip");
        Page tooLong = sut.submitPassword(tx, A, "kim", "x".repeat(257), "ip");
        Page noName = sut.submitPassword(tx, A, null, RIGHT, "ip");

        for (Page page : List.of(unknown, wrong, disabled, empty, tooLong, noName)) {
            assertThat(page.kind()).isEqualTo(Page.Kind.FORM);
            assertThat(page.step()).isEqualTo(Step.PASSWORD);
            assertThat(page.message()).isEqualTo(LocalLoginService.BAD_CREDENTIALS);
        }
        assertThat(kim.getFailedAttempts()).as("틀린 비밀번호 · 빈 값 · 너무 긴 값").isEqualTo((short) 3);
        assertThat(off.getFailedAttempts()).as("꺼진 계정은 세지 않는다").isZero();
        assertThat(audited()).allSatisfy(e -> assertThat(e.toString()).doesNotContain("typed-password-by-mistake"));
        assertThat(audited()).filteredOn(e -> e.resourceId() == null).as("없는 이름").hasSize(2)
                .allSatisfy(e -> assertThat(e.eventAction()).isEqualTo(LocalLoginService.ACTION_LOGIN_FAILED));
        assertThat(sut.submitPassword(tx, A, "kim", RIGHT, "ip").kind()).as("그 뒤에 맞게 넣으면 된다").isEqualTo(Page.Kind.PROCEED);
    }

    @Test
    @DisplayName("실패 다섯 번에 잠긴다 — 잠긴 동안은 맞는 비밀번호도 받지 않고 잠겼다고 알린다. 15분 뒤에는 풀려 있다")
    void locksAfterFiveFailures() {
        LocalAccountEntity kim = account("acc-1", "kim");
        String tx = opened(false, A);

        for (int i = 1; i <= 5; i++) {
            assertThat(sut.submitPassword(tx, A, "kim", "Wrong-Pass-" + i, "ip").message()).isEqualTo(LocalLoginService.BAD_CREDENTIALS);
            assertThat(kim.getFailedAttempts()).isEqualTo((short) i);
        }
        assertThat(kim.getStatus()).isEqualTo(LocalAccountStatus.LOCKED);
        assertThat(kim.getLockedUntil()).isEqualTo(now.plus(Duration.ofMinutes(15)));

        Page locked = sut.submitPassword(tx, A, "kim", RIGHT, "ip");
        assertThat(locked.kind()).isEqualTo(Page.Kind.FORM);
        assertThat(locked.message()).isEqualTo(LocalLoginService.LOCKED);
        assertThat(kim.getFailedAttempts()).as("잠긴 동안의 시도는 세지 않는다").isEqualTo((short) 5);
        assertThat(audited()).filteredOn(e -> LocalLoginService.ACTION_LOCKED.equals(e.eventAction())).hasSize(1);

        now = now.plus(Duration.ofMinutes(15));
        String later = opened(false, A);
        assertThat(sut.submitPassword(later, A, "kim", RIGHT, "ip").kind()).isEqualTo(Page.Kind.PROCEED);
        assertThat(kim.getStatus()).isEqualTo(LocalAccountStatus.ACTIVE);
        assertThat(kim.getFailedAttempts()).isZero();
    }

    @Test
    @DisplayName("임시 비밀번호로 들어오면 바꾸기 전에는 끝나지 않는다 — 두 값이 다르거나 정책을 어기면 까닭을 보이고, 바꾸면 이어 간다")
    void temporaryPasswordMustBeChanged() {
        LocalAccountEntity kim = account("acc-1", "kim");
        kim.setMustChangePassword(true);
        String tx = opened(false, A);

        Page change = sut.submitPassword(tx, A, "kim", RIGHT, "ip");
        assertThat(change.kind()).isEqualTo(Page.Kind.FORM);
        assertThat(change.step()).isEqualTo(Step.CHANGE_PASSWORD);
        assertThat(sut.open(tx, A).step()).as("화면을 다시 열어도 같은 걸음").isEqualTo(Step.CHANGE_PASSWORD);
        assertThat(sut.finish(tx, "anything")).as("바꾸기 전에는 결과가 없다").isEmpty();

        assertThat(sut.submitNewPassword(tx, A, "New-Pass-2026!", "New-Pass-2027!", "ip").message()).isEqualTo(LocalLoginService.PASSWORD_MISMATCH);
        assertThat(sut.submitNewPassword(tx, A, "x".repeat(257), "x".repeat(257), "ip").message()).contains("256");
        given(accountService.passwordViolations(kim, "short")).willReturn(List.of("길이 10자 이상", "대문자·소문자·숫자·특수문자 중 3종류 이상"));
        assertThat(sut.submitNewPassword(tx, A, "short", "short", "ip").message()).contains("길이 10자 이상", "3종류 이상");
        verify(accountService, never()).applyNewPassword(any(), anyString(), anyBoolean());

        Page done = sut.submitNewPassword(tx, A, "New-Pass-2026!", "New-Pass-2026!", "203.0.113.7");

        verify(accountService).applyNewPassword(kim, "New-Pass-2026!", false);
        assertThat(sut.finish(tx, proofOf(done)).orElseThrow().level()).isEqualTo(AuthResult.AuthLevel.L1);
        assertThat(audited()).filteredOn(e -> LocalLoginService.ACTION_PASSWORD_CHANGED.equals(e.eventAction())).hasSize(1)
                .first().satisfies(e -> assertThat(e.resourceId()).isEqualTo("acc-1"));
    }

    @Test
    @DisplayName("서비스가 L2 이상을 청하면 2단계까지 간다 — 등록하지 않은 계정은 등록하고(키를 보인다), 코드가 맞아야 끝나며 L2 다. "
            + "다음 로그인부터는 청하지 않아도 코드를 낸다. 같은 스텝의 코드는 두 번 쓰지 못한다")
    void secondFactorEnrollThenVerify() {
        LocalAccountEntity kim = account("acc-1", "kim");
        String tx = opened(true, A);

        Page enroll = sut.submitPassword(tx, A, "kim", RIGHT, "ip");
        assertThat(enroll.kind()).isEqualTo(Page.Kind.FORM);
        assertThat(enroll.step()).isEqualTo(Step.TOTP_ENROLL);
        String secret = enroll.totpSecret();
        assertThat(secret).hasSize(32);
        assertThat(enroll.otpauthUri()).startsWith("otpauth://totp/Idem%3Akim?secret=" + secret);
        assertThat(sut.open(tx, A).totpSecret()).as("화면을 다시 열어도 같은 키").isEqualTo(secret);
        assertThat(txs.map.get(tx).pendingTotpSecret()).as("로그인 상태에는 봉인해 둔다").startsWith("v1:").doesNotContain(secret);

        Page bad = sut.submitTotp(tx, A, wrongCode(secret), "ip");
        assertThat(bad.message()).isEqualTo(LocalLoginService.BAD_CODE);
        assertThat(bad.totpSecret()).isEqualTo(secret);
        assertThat(kim.getFailedAttempts()).as("틀린 코드도 실패로 센다").isEqualTo((short) 1);
        assertThat(kim.isTotpEnrolled()).isFalse();

        String code = props.totp().currentCode(secret, now);
        String proof = proofOf(sut.submitTotp(tx, A, " " + code + " ", "ip"));
        assertThat(kim.isTotpEnrolled()).isTrue();
        assertThat(kim.getTotpSecretEnc()).startsWith("v1:").doesNotContain(secret);
        assertThat(sealer.open(kim.getTotpSecretEnc())).isEqualTo(secret);
        assertThat(sut.finish(tx, proof).orElseThrow().level()).isEqualTo(AuthResult.AuthLevel.L2);

        // 다음 로그인 — 서비스가 청하지 않아도(L1) 등록한 계정은 코드를 낸다
        String second = opened(false, B);
        Page verify = sut.submitPassword(second, B, "kim", RIGHT, "ip");
        assertThat(verify.step()).isEqualTo(Step.TOTP_VERIFY);
        assertThat(verify.totpSecret()).as("검증 화면에는 키가 없다").isNull();
        Page reused = sut.submitTotp(second, B, code, "ip");
        assertThat(reused.message()).isEqualTo(LocalLoginService.USED_CODE);
        assertThat(kim.getFailedAttempts()).as("되쓴 코드는 실패로 세지 않는다").isZero();
        now = now.plusSeconds(30);
        assertThat(sut.finish(second, proofOf(sut.submitTotp(second, B, props.totp().currentCode(secret, now), "ip"))).orElseThrow().level())
                .isEqualTo(AuthResult.AuthLevel.L2);
        assertThat(audited()).filteredOn(e -> LocalLoginService.ACTION_MFA_ENROLLED.equals(e.eventAction())).hasSize(1);
        assertThat(audited()).filteredOn(e -> LocalLoginService.ACTION_MFA_FAILED.equals(e.eventAction())).hasSize(2);
    }

    @Test
    @DisplayName("모든 계정에 2단계를 요구하는 설정이면 서비스가 청하지 않아도 등록부터 한다")
    void mfaRequiredEnrollsEveryone() {
        account("acc-1", "kim");
        props.getMfa().setRequired(true);

        assertThat(sut.submitPassword(opened(false, A), A, "kim", RIGHT, "ip").step()).isEqualTo(Step.TOTP_ENROLL);
    }

    @Test
    @DisplayName("로그인은 화면을 처음 연 브라우저에 묶인다 — 다른 브라우저 · 쿠키 없는 요청 · 화면을 열지 않고 보낸 요청은 이어 가지 못한다. "
            + "시간이 지난 로그인과 없는 로그인도 마찬가지다")
    void boundToTheBrowserThatOpenedIt() {
        account("acc-1", "kim");
        String tx = sut.start(RETURN, false);

        assertThat(sut.submitPassword(tx, A, "kim", RIGHT, "ip").message()).as("화면을 열지 않고").isEqualTo(LocalLoginService.OTHER_BROWSER);
        assertThat(sut.open(tx, null).kind()).as("쿠키 없이 열기").isEqualTo(Page.Kind.GONE);
        assertThat(sut.open(tx, A).kind()).isEqualTo(Page.Kind.FORM);
        Page other = sut.open(tx, B);
        assertThat(other.kind()).isEqualTo(Page.Kind.GONE);
        assertThat(other.message()).isEqualTo(LocalLoginService.OTHER_BROWSER);
        assertThat(sut.submitPassword(tx, B, "kim", RIGHT, "ip").kind()).isEqualTo(Page.Kind.GONE);
        assertThat(sut.submitPassword(tx, null, "kim", RIGHT, "ip").kind()).isEqualTo(Page.Kind.GONE);
        assertThat(sut.submitNewPassword(tx, B, "a", "a", "ip").kind()).isEqualTo(Page.Kind.GONE);
        assertThat(sut.submitTotp(tx, B, "123456", "ip").kind()).isEqualTo(Page.Kind.GONE);
        assertThat(txs.map.get(tx).bindingHash()).as("쿠키 값이 아니라 해시를 둔다").hasSize(64).isNotEqualTo(A);

        assertThat(sut.open("lp-no-such-login", A).message()).isEqualTo(LocalLoginService.EXPIRED);
        assertThat(sut.submitPassword("lp-no-such-login", A, "kim", RIGHT, "ip").message()).isEqualTo(LocalLoginService.EXPIRED);
        now = now.plusSeconds(600);
        assertThat(sut.submitPassword(tx, A, "kim", RIGHT, "ip").message()).as("10분 뒤").isEqualTo(LocalLoginService.EXPIRED);
    }

    @Test
    @DisplayName("걸음을 건너뛰지 못한다 — 비밀번호 걸음에서 새 비밀번호나 코드를 보내면 지금 걸음의 화면이 다시 나오고 아무것도 바뀌지 않는다")
    void stepsCannotBeSkipped() {
        LocalAccountEntity kim = account("acc-1", "kim");
        String tx = opened(true, A);

        assertThat(sut.submitTotp(tx, A, "123456", "ip").step()).isEqualTo(Step.PASSWORD);
        assertThat(sut.submitNewPassword(tx, A, "New-Pass-2026!", "New-Pass-2026!", "ip").step()).isEqualTo(Step.PASSWORD);
        assertThat(sut.finish(tx, "anything")).isEmpty();
        verify(accountService, never()).applyNewPassword(any(), anyString(), anyBoolean());
        assertThat(kim.getFailedAttempts()).isZero();

        assertThat(sut.submitPassword(tx, A, "kim", RIGHT, "ip").step()).isEqualTo(Step.TOTP_ENROLL);
        assertThat(sut.submitPassword(tx, A, "kim", RIGHT, "ip").step()).as("지난 걸음을 다시 보내도 지금 걸음").isEqualTo(Step.TOTP_ENROLL);
        assertThat(sut.finish(tx, "anything")).as("2단계 전에는 결과가 없다").isEmpty();
    }

    @Test
    @DisplayName("도중에 계정이 꺼지면 끝내지 못한다 — 2단계 화면에서도, 끝난 뒤 결과를 내주기 직전에도")
    void accountTurnedOffMidway() {
        LocalAccountEntity kim = account("acc-1", "kim");
        kim.setTotpEnrolled(true);
        kim.setTotpSecretEnc(sealer.seal(props.totp().generateSecret()));
        String tx = opened(false, A);
        assertThat(sut.submitPassword(tx, A, "kim", RIGHT, "ip").step()).isEqualTo(Step.TOTP_VERIFY);

        kim.setStatus(LocalAccountStatus.DISABLED);
        Page refused = sut.submitTotp(tx, A, props.totp().currentCode(sealer.open(kim.getTotpSecretEnc()), now), "ip");
        assertThat(refused.kind()).isEqualTo(Page.Kind.GONE);
        assertThat(refused.message()).isEqualTo(LocalLoginService.UNAVAILABLE);

        LocalAccountEntity lee = account("acc-2", "lee");
        String done = opened(false, B);
        String proof = proofOf(sut.submitPassword(done, B, "lee", RIGHT, "ip"));
        lee.setStatus(LocalAccountStatus.DISABLED);
        assertThat(sut.finish(done, proof)).isEmpty();
    }
}
