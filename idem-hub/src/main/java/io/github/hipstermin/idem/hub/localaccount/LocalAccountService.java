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
    private final FeSessionService feSessionService;

    /** 관리 화면에 보이는 계정 — 비밀번호 해시와 TOTP 비밀은 나가지 않는다. */
    public record AccountView(String accountId, String username, String displayName, LocalAccountStatus status, boolean totpEnrolled,
                              boolean mustChangePassword, Instant lastLoginAt, Instant lockedUntil, Instant createdAt) {
        static AccountView of(LocalAccountEntity a) {
            return new AccountView(a.getAccountId(), a.getUsername(), a.getDisplayName(), a.getStatus(), a.isTotpEnrolled(),
                    a.isMustChangePassword(), a.getLastLoginAt(), a.getLockedUntil(), a.getCreatedAt());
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
        String temp = temporaryPassword();
        LocalAccountEntity account = LocalAccountEntity.builder()
                .accountId(UuidV7.generate()).username(username).displayName(blankToNull(displayName))
                .passwordHash(props.passwordRules().hash(temp)).status(LocalAccountStatus.ACTIVE)
                .mustChangePassword(true).createdBy(actor.username()).build();
        try {
            accounts.saveAndFlush(account);
        } catch (DataIntegrityViolationException e) {
            // 같은 이름을 동시에 만든 경우 — 표의 유일 제약이 막는다
            throw new PlatformException(PlatformErrorCode.LOCAL_ACCOUNT_CONFLICT, null, "이미 있는 이용자 계정: " + username);
        }
        auditor.record(ACTION_CREATED, actor.username(), RESOURCE, account.getAccountId(), ip, "SUCCESS", null, Map.of("username", username));
        return Map.of("account", AccountView.of(account), "temporaryPassword", temp,
                "warning", "임시 비밀번호는 지금만 표시됩니다. 첫 로그인에서 변경을 요구합니다.");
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
        String temp = temporaryPassword();
        applyNewPassword(account, temp, true);
        endSessions(account, "PASSWORD_RESET");
        auditor.success(ACTION_PASSWORD_RESET, actor.username(), RESOURCE, account.getAccountId(), ip);
        return Map.of("accountId", account.getAccountId(), "temporaryPassword", temp, "warning", "임시 비밀번호는 지금만 표시됩니다.");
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

    /** 인증 앱을 잃었을 때 — 등록을 지운다. 다음에 2단계가 필요한 로그인에서 다시 등록한다. */
    @Transactional
    public AccountView resetMfa(String accountId, AdminPrincipal actor, String ip) {
        LocalAccountEntity account = find(accountId);
        account.setTotpSecretEnc(null);
        account.setTotpEnrolled(false);
        account.setUpdatedAt(Instant.now());
        accounts.save(account);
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
        jdbcTemplate.update("INSERT INTO idem_hub.local_account_password_history (account_id, password_hash) VALUES (?, ?)",
                account.getAccountId(), account.getPasswordHash());
        Instant now = Instant.now();
        account.setPasswordHash(rules.hash(next));
        account.setPasswordChangedAt(now);
        account.setMustChangePassword(mustChange);
        account.setUpdatedAt(now);
        // 바로 내보낸다 — 로그인 길은 이 뒤에 같은 행을 문장으로 고친다(마지막 로그인 · 실패 수). 커밋 때 내보내면 그것을 옛 값으로 덮는다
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

    static String temporaryPassword() {
        // 정책의 기본값(길이 10+, 3종류)을 언제나 채운다: 무작위 토큰 + 고정 접두
        return "Tmp-" + CryptoProviders.current().randomToken(12) + "9";
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
