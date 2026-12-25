package io.github.hipstermin.idem.hub.localaccount;

import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import io.github.hipstermin.idem.common.error.PlatformErrorCode;
import io.github.hipstermin.idem.common.error.PlatformException;
import io.github.hipstermin.idem.common.util.UuidV7;
import io.github.hipstermin.idem.hub.admin.auth.AdminAuditor;
import io.github.hipstermin.idem.hub.admin.auth.AdminPrincipal;
import io.github.hipstermin.idem.hub.credential.PasswordRules;
import io.github.hipstermin.idem.hub.fe.session.FeSessionService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 이용자 계정의 관리(2.0 PR-2.0-2f-1, {@code docs/oidc-issuer-design.md} §6.6) — 만들기 · 임시 비밀번호 · 상태 · 잠금 해제 · 2단계 초기화.
 *
 * <p>계정은 관리자가 만든다. 이용자가 스스로 가입하는 길과 비밀번호를 찾는 길은 없다(보낼 수단이 없다) — 잊으면 관리자가 임시
 * 비밀번호를 다시 낸다. 임시 비밀번호는 만든 응답에서 한 번만 보이고, 첫 로그인에서 바꾸게 한다.
 *
 * <p>이 계정으로 로그인하는 길은 인증 수단 {@code LOCAL_PASSWORD} 다({@link LocalLoginService}). 계정을 끄거나 임시 비밀번호 · 2단계를
 * 다시 내면 그 사람의 세션을 끝낸다 — 표준 OIDC 로그인이 나간 세션이면 gate 의 토큰도 폐기된다(2e-1).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LocalAccountService {

    public static final String ACTION_CREATED = "LOCAL_ACCOUNT_CREATED";
    public static final String ACTION_UPDATED = "LOCAL_ACCOUNT_UPDATED";
    public static final String ACTION_PASSWORD_RESET = "LOCAL_ACCOUNT_PASSWORD_RESET";
    public static final String ACTION_UNLOCKED = "LOCAL_ACCOUNT_UNLOCKED";
    public static final String ACTION_MFA_RESET = "LOCAL_ACCOUNT_MFA_RESET";
    /** 감사에 적는 자원의 종류. */
    public static final String RESOURCE = "LOCAL_ACCOUNT";

    private final LocalAccountRepository accounts;
    private final LocalAccountProperties props;
    private final AdminAuditor auditor;
    private final JdbcTemplate jdbcTemplate;
    private final LocalAccountLogins logins;
    private final FeSessionService feSessionService;

    /** 관리 화면에 보이는 계정 — 비밀번호 해시와 TOTP 비밀은 나가지 않는다. */
    public record AccountView(String accountId, String username, String displayName, LocalAccountStatus status, boolean totpEnrolled,
                              boolean mustChangePassword, Instant lastLoginAt, Instant lockedUntil, Instant createdAt, Instant mfaEnrollUntil) {
        static AccountView of(LocalAccountEntity a) {
            return new AccountView(a.getAccountId(), a.getUsername(), a.getDisplayName(), a.getStatus(), a.isTotpEnrolled(),
                    a.isMustChangePassword(), a.getLastLoginAt(), a.getLockedUntil(), a.getCreatedAt(), a.getMfaEnrollUntil());
        }
    }

    public List<AccountView> list() {
        return accounts.findAllByOrderByUsernameAsc().stream().map(AccountView::of).toList();
    }

    public AccountView get(String accountId) {
        return AccountView.of(find(accountId));
    }

    /** @return 만든 계정과, 한 번만 보이는 임시 비밀번호 */
    @Transactional
    public Map<String, Object> create(String username, String displayName, AdminPrincipal actor, String ip) {
        if (username == null || !username.matches("[a-z0-9._-]{3,64}")) {
            throw new PlatformException(PlatformErrorCode.LOCAL_ACCOUNT_INVALID, null, "username 은 소문자·숫자·._- 3~64자");
        }
        if (displayName != null && displayName.length() > 100) {
            throw new PlatformException(PlatformErrorCode.LOCAL_ACCOUNT_INVALID, null, "displayName 은 100자 이하");
        }
        if (accounts.findByUsername(username).isPresent()) {
            throw new PlatformException(PlatformErrorCode.LOCAL_ACCOUNT_CONFLICT, null, "이미 있는 이용자 계정: " + username);
        }
        String temp = temporaryPassword(props.passwordRules(), username);
        // 임시 비밀번호가 통하는 기간이고, 2단계를 스스로 등록할 수 있는 기간이다(2.0 fix-13)
        LocalAccountEntity account = LocalAccountEntity.builder()
                .accountId(UuidV7.generate()).username(username).displayName(blankToNull(displayName))
                .passwordHash(props.passwordRules().hash(temp)).status(LocalAccountStatus.ACTIVE)
                .mustChangePassword(true).mfaEnrollUntil(Instant.now().plus(props.onboarding())).createdBy(actor.username()).build();
        try {
            accounts.saveAndFlush(account);
        } catch (DataIntegrityViolationException e) {
            // 같은 이름을 동시에 만든 경우 — 표의 유일 제약이 막는다
            throw new PlatformException(PlatformErrorCode.LOCAL_ACCOUNT_CONFLICT, null, "이미 있는 이용자 계정: " + username);
        }
        auditor.record(ACTION_CREATED, actor.username(), RESOURCE, account.getAccountId(), ip, "SUCCESS", null, Map.of("username", username));
        return Map.of("account", AccountView.of(account), "temporaryPassword", temp,
                "warning", "임시 비밀번호는 지금만 표시됩니다. 첫 로그인에서 변경을 요구합니다. " + props.onboarding().toHours() + "시간 안에 처음 로그인해야 합니다.");
    }

    /**
     * @param status      {@code ACTIVE}(다시 쓰게 한다 — 잠금도 풀린다) 또는 {@code DISABLED}. null 이면 그대로. {@code LOCKED} 는 받지 않는다
     *                    (잠금은 실패 횟수가 건다)
     * @param displayName null 이면 그대로, 빈 값이면 지운다
     */
    @Transactional
    public AccountView update(String accountId, LocalAccountStatus status, String displayName, AdminPrincipal actor, String ip) {
        LocalAccountEntity account = find(accountId);
        if (status == LocalAccountStatus.LOCKED) {
            throw new PlatformException(PlatformErrorCode.LOCAL_ACCOUNT_INVALID, null, "status 는 ACTIVE 또는 DISABLED");
        }
        if (displayName != null && displayName.length() > 100) {
            throw new PlatformException(PlatformErrorCode.LOCAL_ACCOUNT_INVALID, null, "displayName 은 100자 이하");
        }
        if (status != null) {
            account.setStatus(status);
            if (status == LocalAccountStatus.ACTIVE) {
                account.setFailedAttempts((short) 0);
                account.setLockedUntil(null);
            } else {
                endSessions(account, "ACCOUNT_DISABLED");
            }
        }
        if (displayName != null) account.setDisplayName(blankToNull(displayName));
        account.setUpdatedAt(Instant.now());
        accounts.save(account);
        auditor.record(ACTION_UPDATED, actor.username(), RESOURCE, account.getAccountId(), ip, "SUCCESS", null,
                Map.of("status", account.getStatus().name()));
        return AccountView.of(account);
    }

    /** @return 한 번만 보이는 새 임시 비밀번호 — 다음 로그인에서 바꾸게 한다 */
    @Transactional
    public Map<String, Object> resetPassword(String accountId, AdminPrincipal actor, String ip) {
        LocalAccountEntity account = find(accountId);
        String temp = temporaryPassword(props.passwordRules(), account.getUsername());
        // 임시 비밀번호로 다시 들어오는 동안 2단계도 스스로 등록할 수 있다(등록이 없는 계정만 — 있는 등록은 그대로다)
        account.setMfaEnrollUntil(Instant.now().plus(props.onboarding()));
        applyNewPassword(account, temp, true);
        // 자격 증명의 판을 올린다 — 종전 비밀번호로 비밀번호 걸음을 지나 세워 둔 로그인은 여기서 끝난다(4차 점검 M10)
        logins.bumpCredentialVersion(account.getAccountId(), null, Instant.now());
        endSessions(account, "PASSWORD_RESET");
        auditor.success(ACTION_PASSWORD_RESET, actor.username(), RESOURCE, account.getAccountId(), ip);
        return Map.of("accountId", account.getAccountId(), "temporaryPassword", temp,
                "warning", "임시 비밀번호는 지금만 표시됩니다. " + props.onboarding().toHours() + "시간 안에 로그인해 바꿔야 합니다.");
    }

    @Transactional
    public AccountView unlock(String accountId, AdminPrincipal actor, String ip) {
        LocalAccountEntity account = find(accountId);
        if (account.getStatus() == LocalAccountStatus.LOCKED) account.setStatus(LocalAccountStatus.ACTIVE);
        account.setFailedAttempts((short) 0);
        account.setLockedUntil(null);
        account.setUpdatedAt(Instant.now());
        accounts.save(account);
        auditor.success(ACTION_UNLOCKED, actor.username(), RESOURCE, account.getAccountId(), ip);
        return AccountView.of(account);
    }

    /**
     * 인증 앱을 잃었을 때 — 등록을 지우고, 스스로 다시 등록할 수 있는 기간을 연다. 그 기간 안에 2단계가 필요한 로그인에서 다시 등록한다
     * (기간이 지나면 다시 초기화해야 한다 — 2.0 fix-13, 4차 점검 M12).
     */
    @Transactional
    public AccountView resetMfa(String accountId, AdminPrincipal actor, String ip) {
        LocalAccountEntity account = find(accountId);
        Instant now = Instant.now();
        account.setTotpSecretEnc(null);
        account.setTotpEnrolled(false);
        account.setMfaEnrollUntil(now.plus(props.onboarding()));
        account.setUpdatedAt(now);
        accounts.saveAndFlush(account);
        // 자격 증명의 판을 올린다 — 등록 걸음 · 코드 걸음에 세워 둔 로그인은 여기서 끝난다(4차 점검 M10)
        logins.bumpCredentialVersion(account.getAccountId(), null, now);
        endSessions(account, "MFA_RESET");
        auditor.success(ACTION_MFA_RESET, actor.username(), RESOURCE, account.getAccountId(), ip);
        return AccountView.of(account);
    }

    /**
     * 정책 검사 + 이력 기록 + 해시 저장.
     *
     * @param mustChange 관리자가 낸 임시 비밀번호면 true — 다음 로그인에서 바꾸게 한다
     */
    void applyNewPassword(LocalAccountEntity account, String next, boolean mustChange) {
        PasswordRules rules = props.passwordRules();
        List<String> violations = passwordViolations(account, next);
        if (!violations.isEmpty()) {
            throw new PlatformException(PlatformErrorCode.LOCAL_ACCOUNT_PASSWORD_POLICY, null, String.join(", ", violations));
        }
        storePassword(account, rules.hash(next), mustChange, Instant.now());
    }

    /**
     * 로그인 길의 비밀번호 바꾸기(2.0 fix-13) — 규칙 검사와 해시(PBKDF2)는 부르는 쪽이 <b>트랜잭션 밖에서</b> 끝내고 온다. 여기는 짧다.
     *
     * @param expectedVersion 그 로그인이 비밀번호 걸음에서 본 자격 증명의 판 — 그 판일 때만 바꾼다
     * @return 바꾼 뒤의 판. 그사이 판이 바뀌었으면(관리자가 다시 냈다 · 다른 로그인이 바꿨다) null 이고 아무것도 바꾸지 않는다
     */
    @Transactional
    public Integer changePasswordAtLogin(String accountId, Integer expectedVersion, String newHash) {
        if (expectedVersion == null) return null;
        Instant now = Instant.now();
        // 판을 먼저 올린다 — 이 문장이 그 행을 쥔다. 같은 판을 본 다른 쪽은 기다렸다가 진다
        Integer version = logins.bumpCredentialVersion(accountId, expectedVersion, now);
        if (version == null) return null;
        storePassword(find(accountId), newHash, false, now);
        return version;
    }

    /** 이력에 종전 해시를 남기고 새 해시를 적는다. 트랜잭션 안에서, 그 트랜잭션이 읽은 계정으로 부른다. */
    private void storePassword(LocalAccountEntity account, String newHash, boolean mustChange, Instant now) {
        jdbcTemplate.update("INSERT INTO idem_hub.local_account_password_history (account_id, password_hash) VALUES (?, ?)",
                account.getAccountId(), account.getPasswordHash());
        account.setPasswordHash(newHash);
        account.setPasswordChangedAt(now);
        account.setMustChangePassword(mustChange);
        account.setUpdatedAt(now);
        // 바로 내보낸다 — 로그인 길은 이 뒤에 같은 행을 문장으로 고친다(마지막 로그인 · 실패 수). 바뀐 칸만 나간다(@DynamicUpdate)
        accounts.saveAndFlush(account);
    }

    /** 새 비밀번호가 어기는 규칙 — 길이 · 종류 · 이름 포함 · 최근에 쓴 것 · 지금 것. 비면 써도 된다. */
    List<String> passwordViolations(LocalAccountEntity account, String next) {
        PasswordRules rules = props.passwordRules();
        List<String> recent = jdbcTemplate.query(
                "SELECT password_hash FROM idem_hub.local_account_password_history WHERE account_id = ? ORDER BY changed_at DESC LIMIT ?",
                (rs, i) -> rs.getString(1), account.getAccountId(), rules.history());
        List<String> violations = rules.violations(next, account.getUsername(), recent);
        if (!recent.contains(account.getPasswordHash()) && rules.matches(next, account.getPasswordHash())) {
            violations.add("현재 비밀번호와 같을 수 없음");
        }
        return violations;
    }

    /** 이 계정으로 로그인한 사람의 세션을 끝낸다. 한 번도 로그인하지 않은 계정에는 끝낼 세션이 없다. */
    private void endSessions(LocalAccountEntity account, String reason) {
        if (account.getMemberId() == null) return;
        feSessionService.invalidateByQimUserId(account.getMemberId(), reason);
    }

    private LocalAccountEntity find(String accountId) {
        return accounts.findById(accountId)
                .orElseThrow(() -> new PlatformException(PlatformErrorCode.LOCAL_ACCOUNT_NOT_FOUND, null, accountId));
    }

    /**
     * 임시 비밀번호 — 무작위 토큰에 종류(대문자 · 소문자 · 숫자 · 특수문자)를 채우는 꼬리를 붙인다. 규칙을 지나는 것이 나올 때까지 다시 만든다.
     * 종전에는 고정 접두({@code Tmp-})를 붙여, 이름이 {@code tmp} 인 계정은 "사용자명을 포함할 수 없음" 에 걸려 임시 비밀번호를 다시 낼 수 없었다.
     */
    static String temporaryPassword(PasswordRules rules, String username) {
        for (int i = 0; i < 50; i++) {
            String candidate = CryptoProviders.current().randomToken(12) + "-"
                    + (char) ('A' + CryptoProviders.current().randomInt(26)) + (char) ('a' + CryptoProviders.current().randomInt(26))
                    + CryptoProviders.current().randomInt(10);
            if (rules.violations(candidate, username, List.of()).isEmpty()) return candidate;
        }
        throw new IllegalStateException("규칙을 지나는 임시 비밀번호를 만들지 못했다 — 비밀번호 규칙을 본다");
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
