package io.github.hipstermin.idem.hub.localaccount;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import io.github.hipstermin.idem.common.error.PlatformErrorCode;
import io.github.hipstermin.idem.common.error.PlatformException;
import io.github.hipstermin.idem.hub.admin.auth.AdminAuditor;
import io.github.hipstermin.idem.hub.admin.auth.AdminPrincipal;
import io.github.hipstermin.idem.hub.admin.auth.AdminRole;
import io.github.hipstermin.idem.hub.credential.PasswordRules;
import io.github.hipstermin.idem.hub.fe.session.FeSessionService;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("이용자 계정의 관리 — 만들기(임시 비밀번호 1회) · 상태 · 임시 비밀번호 다시 내기 · 잠금 해제 · 2단계 초기화. 모두 감사에 남는다")
class LocalAccountServiceTest {

    @Mock LocalAccountRepository accounts;
    @Mock AdminAuditor auditor;
    @Mock JdbcTemplate jdbcTemplate;
    @Mock LocalAccountLogins logins;
    @Mock FeSessionService feSessionService;

    final LocalAccountProperties props = new LocalAccountProperties();
    final PasswordRules rules = props.passwordRules();
    final AdminPrincipal actor = new AdminPrincipal("a1", "sys", AdminRole.SYSTEM_ADMIN, null, "s", false);
    /** 대역의 비밀번호 이력 — 가장 최근 것이 앞에 온다. */
    final List<String> history = new ArrayList<>();
    LocalAccountService sut;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        sut = new LocalAccountService(accounts, props, auditor, jdbcTemplate, logins, feSessionService);
        given(accounts.save(any())).willAnswer(inv -> inv.getArgument(0));
        given(accounts.saveAndFlush(any())).willAnswer(inv -> inv.getArgument(0));
        given(accounts.findByUsername(anyString())).willReturn(Optional.empty());
        given(jdbcTemplate.query(anyString(), any(RowMapper.class), any(), any())).willAnswer(inv -> new ArrayList<>(history));
        // 인자를 Object 로 적는다 — 그냥 any() 면 컴파일러가 update(String, Object[], int[]) 를 고른다
        given(jdbcTemplate.update(anyString(), any(Object.class), any(Object.class))).willAnswer(inv -> {
            history.add(0, inv.getArgument(2));
            return 1;
        });
    }

    LocalAccountEntity stored(String id, String username, String password) {
        LocalAccountEntity account = LocalAccountEntity.builder().accountId(id).username(username).passwordHash(rules.hash(password))
                .mustChangePassword(false).build();
        given(accounts.findById(id)).willReturn(Optional.of(account));
        return account;
    }

    @Test
    @DisplayName("만들기 — 임시 비밀번호는 응답에 한 번만 나가고 표에는 해시로 들어간다. 첫 로그인에서 바꾸게 한다. 감사에 누가 만들었는지 남는다")
    void createReturnsTheTemporaryPasswordOnce() {
        Map<String, Object> created = sut.create("kim.minsu", " 김민수 ", actor, "203.0.113.7");

        String temp = (String) created.get("temporaryPassword");
        LocalAccountService.AccountView view = (LocalAccountService.AccountView) created.get("account");
        ArgumentCaptor<LocalAccountEntity> saved = ArgumentCaptor.forClass(LocalAccountEntity.class);
        verify(accounts).saveAndFlush(saved.capture());
        assertThat(temp).isNotBlank();
        assertThat(rules.violations(temp, "kim.minsu", List.of())).as("임시 비밀번호는 정책의 기본값을 채운다").isEmpty();
        assertThat(saved.getValue().getPasswordHash()).isNotEqualTo(temp);
        assertThat(rules.matches(temp, saved.getValue().getPasswordHash())).isTrue();
        assertThat(saved.getValue().getCreatedBy()).isEqualTo("sys");
        assertThat(view.accountId()).hasSize(36);
        assertThat(view.username()).isEqualTo("kim.minsu");
        assertThat(view.displayName()).isEqualTo("김민수");
        assertThat(view.status()).isEqualTo(LocalAccountStatus.ACTIVE);
        assertThat(view.mustChangePassword()).isTrue();
        assertThat(view.totpEnrolled()).isFalse();
        // 2.0 fix-13: 만들 때 2단계를 스스로 등록할 수 있는 기간이 열린다 — 임시 비밀번호가 통하는 기간과 같다(기본 168시간)
        assertThat(view.mfaEnrollUntil()).isBetween(Instant.now().plus(Duration.ofHours(167)), Instant.now().plus(Duration.ofHours(169)));
        assertThat((String) created.get("warning")).contains("168시간");
        verify(auditor).record(eq(LocalAccountService.ACTION_CREATED), eq("sys"), eq("LOCAL_ACCOUNT"), eq(view.accountId()), eq("203.0.113.7"),
                eq("SUCCESS"), eq(null), eq(Map.of("username", "kim.minsu")));
        assertThat(sut.create("lee", null, actor, "ip").get("temporaryPassword")).as("계정마다 다르다").isNotEqualTo(temp);
    }

    @Test
    @DisplayName("만들기의 거절 — 이름의 꼴이 아니면 400, 이미 있으면 409. 동시에 만들어 표의 유일 제약에 걸려도 409 다. 거절은 계정을 만들지 않는다")
    void createRejectsBadOrTakenNames() {
        for (String bad : new String[] {null, "", "ab", "Kim", "kim minsu", "kim@example.com", "a".repeat(65)}) {
            assertThatThrownBy(() -> sut.create(bad, null, actor, "ip")).as("이름 %s", bad)
                    .isInstanceOf(PlatformException.class).extracting("errorCode").isEqualTo(PlatformErrorCode.LOCAL_ACCOUNT_INVALID);
        }
        assertThatThrownBy(() -> sut.create("kim", "가".repeat(101), actor, "ip"))
                .isInstanceOf(PlatformException.class).extracting("errorCode").isEqualTo(PlatformErrorCode.LOCAL_ACCOUNT_INVALID);
        verify(accounts, never()).saveAndFlush(any());

        given(accounts.findByUsername("kim")).willReturn(Optional.of(LocalAccountEntity.builder().accountId("x").username("kim").passwordHash("h").build()));
        assertThatThrownBy(() -> sut.create("kim", null, actor, "ip"))
                .isInstanceOf(PlatformException.class).extracting("errorCode").isEqualTo(PlatformErrorCode.LOCAL_ACCOUNT_CONFLICT);

        given(accounts.saveAndFlush(any())).willThrow(new DataIntegrityViolationException("uq_local_account_username"));
        assertThatThrownBy(() -> sut.create("park", null, actor, "ip"))
                .isInstanceOf(PlatformException.class).extracting("errorCode").isEqualTo(PlatformErrorCode.LOCAL_ACCOUNT_CONFLICT);
        verify(auditor, never()).record(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("임시 비밀번호 다시 내기 — 새 값이 한 번 나가고, 쓰던 해시는 이력으로 가고, 다음 로그인에서 바꾸게 한다")
    void resetPasswordIssuesANewTemporaryPassword() {
        LocalAccountEntity account = stored("acc-1", "kim", "Old-Password-1!");
        String oldHash = account.getPasswordHash();

        Map<String, Object> reset = sut.resetPassword("acc-1", actor, "ip");

        String temp = (String) reset.get("temporaryPassword");
        assertThat(reset.get("accountId")).isEqualTo("acc-1");
        assertThat(rules.matches(temp, account.getPasswordHash())).isTrue();
        assertThat(rules.matches("Old-Password-1!", account.getPasswordHash())).isFalse();
        assertThat(account.isMustChangePassword()).isTrue();
        assertThat(history).containsExactly(oldHash);
        verify(auditor).success(LocalAccountService.ACTION_PASSWORD_RESET, "sys", "LOCAL_ACCOUNT", "acc-1", "ip");
        // 2.0 fix-13: 자격 증명의 판을 올린다(종전 비밀번호로 세워 둔 로그인이 끝난다) · 2단계를 스스로 등록할 수 있는 기간을 다시 연다
        verify(logins).bumpCredentialVersion(eq("acc-1"), eq(null), any());
        assertThat(account.getMfaEnrollUntil()).isAfter(Instant.now().plus(Duration.ofHours(167)));
    }

    @Test
    @DisplayName("2.0 fix-13: 임시 비밀번호는 무작위다 — 고정 접두가 없다. 이름이 tmp 인 계정도 만들고 다시 낼 수 있다(종전에는 '사용자명을 포함할 수 없음' 에 걸렸다)")
    void temporaryPasswordsHaveNoFixedWords() {
        Map<String, Object> created = sut.create("tmp", null, actor, "ip");
        String first = (String) created.get("temporaryPassword");
        assertThat(rules.violations(first, "tmp", List.of())).isEmpty();
        assertThat(first.toLowerCase(java.util.Locale.ROOT)).doesNotContain("tmp");

        LocalAccountEntity account = stored("acc-tmp", "tmp", "Old-Password-1!");
        String again = (String) sut.resetPassword("acc-tmp", actor, "ip").get("temporaryPassword");
        assertThat(rules.matches(again, account.getPasswordHash())).isTrue();
        for (int i = 0; i < 20; i++) {
            String temp = LocalAccountService.temporaryPassword(rules, "abc");
            assertThat(rules.violations(temp, "abc", List.of())).as(temp).isEmpty();
            assertThat(temp).hasSizeGreaterThanOrEqualTo(16);
        }
    }

    @Test
    @DisplayName("2.0 fix-13(4차 점검 M10): 로그인 길의 비밀번호 바꾸기는 그 로그인이 본 판일 때만 바꾼다 — 그사이 판이 바뀌었으면 아무것도 바꾸지 않는다")
    void passwordChangeAtLoginIsConditional() {
        LocalAccountEntity account = stored("acc-1", "kim", "Old-Password-1!");
        String oldHash = account.getPasswordHash();
        String newHash = rules.hash("Brand-New-Pass-2!");

        given(logins.bumpCredentialVersion(eq("acc-1"), eq(3), any())).willReturn(null);       // 다른 쪽이 먼저 바꿨다
        assertThat(sut.changePasswordAtLogin("acc-1", 3, newHash)).isNull();
        assertThat(account.getPasswordHash()).isEqualTo(oldHash);
        assertThat(history).isEmpty();
        assertThat(sut.changePasswordAtLogin("acc-1", null, newHash)).as("판을 모르는 로그인").isNull();

        given(logins.bumpCredentialVersion(eq("acc-1"), eq(4), any())).willReturn(5);
        assertThat(sut.changePasswordAtLogin("acc-1", 4, newHash)).isEqualTo(5);
        assertThat(account.getPasswordHash()).isEqualTo(newHash);
        assertThat(account.isMustChangePassword()).isFalse();
        assertThat(history).containsExactly(oldHash);
    }

    @Test
    @DisplayName("새 비밀번호의 규칙 — 정책(길이 · 종류 · 이름 포함)을 어기거나, 지금 것과 같거나, 최근에 쓴 것이면 400 이고 아무것도 바뀌지 않는다")
    void newPasswordMustFollowTheRules() {
        LocalAccountEntity account = stored("acc-1", "kim", "Current-Pass-1!");
        String currentHash = account.getPasswordHash();
        history.add(rules.hash("Earlier-Pass-1!"));

        for (String bad : new String[] {"short1!A", "alllowercase-only", "Kim-is-my-name-1", "Current-Pass-1!", "Earlier-Pass-1!"}) {
            assertThatThrownBy(() -> sut.applyNewPassword(account, bad, false)).as(bad)
                    .isInstanceOf(PlatformException.class).extracting("errorCode").isEqualTo(PlatformErrorCode.LOCAL_ACCOUNT_PASSWORD_POLICY);
        }
        assertThat(account.getPasswordHash()).isEqualTo(currentHash);
        assertThat(history).hasSize(1);
        verify(accounts, never()).save(any());

        sut.applyNewPassword(account, "Brand-New-Pass-2!", false);

        assertThat(rules.matches("Brand-New-Pass-2!", account.getPasswordHash())).isTrue();
        assertThat(account.isMustChangePassword()).isFalse();
        assertThat(history).hasSize(2).first().isEqualTo(currentHash);
    }

    @Test
    @DisplayName("상태 — 비활성으로 두고 다시 살릴 수 있다. 다시 살리면 잠금도 풀린다. 잠금(LOCKED)은 관리자가 걸지 못한다. 이름만 바꾸면 상태는 그대로다")
    void updateChangesStatusAndDisplayName() {
        LocalAccountEntity account = stored("acc-1", "kim", "Current-Pass-1!");
        account.setFailedAttempts((short) 4);
        account.setLockedUntil(Instant.parse("2030-01-01T00:00:00Z"));

        assertThat(sut.update("acc-1", LocalAccountStatus.DISABLED, null, actor, "ip").status()).isEqualTo(LocalAccountStatus.DISABLED);
        assertThat(account.getFailedAttempts()).as("비활성은 실패 수를 건드리지 않는다").isEqualTo((short) 4);

        LocalAccountService.AccountView active = sut.update("acc-1", LocalAccountStatus.ACTIVE, "김민수", actor, "ip");
        assertThat(active.status()).isEqualTo(LocalAccountStatus.ACTIVE);
        assertThat(active.displayName()).isEqualTo("김민수");
        assertThat(active.lockedUntil()).isNull();
        assertThat(account.getFailedAttempts()).isZero();

        assertThat(sut.update("acc-1", null, "", actor, "ip").displayName()).as("빈 값은 지운다").isNull();
        assertThat(account.getStatus()).isEqualTo(LocalAccountStatus.ACTIVE);
        assertThatThrownBy(() -> sut.update("acc-1", LocalAccountStatus.LOCKED, null, actor, "ip"))
                .isInstanceOf(PlatformException.class).extracting("errorCode").isEqualTo(PlatformErrorCode.LOCAL_ACCOUNT_INVALID);
        verify(auditor).record(eq(LocalAccountService.ACTION_UPDATED), eq("sys"), eq("LOCAL_ACCOUNT"), eq("acc-1"), eq("ip"), eq("SUCCESS"), eq(null),
                eq(Map.of("status", "DISABLED")));
    }

    @Test
    @DisplayName("잠금 해제와 2단계 초기화 — 잠긴 계정이 다시 쓰이고 실패 수가 0 이 된다. 비활성 계정은 잠금 해제로 살아나지 않는다. 초기화는 등록과 비밀을 지운다")
    void unlockAndResetMfa() {
        LocalAccountEntity locked = stored("acc-1", "kim", "Current-Pass-1!");
        locked.setStatus(LocalAccountStatus.LOCKED);
        locked.setFailedAttempts((short) 5);
        locked.setLockedUntil(Instant.parse("2030-01-01T00:00:00Z"));
        locked.setTotpEnrolled(true);
        locked.setTotpSecretEnc("v1:iv:ct");

        LocalAccountService.AccountView unlocked = sut.unlock("acc-1", actor, "ip");

        assertThat(unlocked.status()).isEqualTo(LocalAccountStatus.ACTIVE);
        assertThat(unlocked.lockedUntil()).isNull();
        assertThat(locked.getFailedAttempts()).isZero();
        assertThat(unlocked.totpEnrolled()).as("잠금 해제는 2단계를 건드리지 않는다").isTrue();
        verify(auditor).success(LocalAccountService.ACTION_UNLOCKED, "sys", "LOCAL_ACCOUNT", "acc-1", "ip");

        LocalAccountService.AccountView reset = sut.resetMfa("acc-1", actor, "ip");
        assertThat(reset.totpEnrolled()).isFalse();
        assertThat(locked.getTotpSecretEnc()).isNull();
        // 2.0 fix-13: 초기화는 스스로 다시 등록할 수 있는 기간을 열고, 자격 증명의 판을 올린다(코드 걸음에 세워 둔 로그인이 끝난다)
        assertThat(reset.mfaEnrollUntil()).isAfter(Instant.now().plus(Duration.ofHours(167)));
        verify(logins).bumpCredentialVersion(eq("acc-1"), eq(null), any());
        verify(auditor).success(LocalAccountService.ACTION_MFA_RESET, "sys", "LOCAL_ACCOUNT", "acc-1", "ip");

        LocalAccountEntity disabled = stored("acc-2", "lee", "Current-Pass-1!");
        disabled.setStatus(LocalAccountStatus.DISABLED);
        assertThat(sut.unlock("acc-2", actor, "ip").status()).isEqualTo(LocalAccountStatus.DISABLED);
    }

    @Test
    @DisplayName("없는 계정은 404 다 — 읽기 · 바꾸기 · 임시 비밀번호 · 잠금 해제 · 초기화 모두. 목록은 이름 순서이고 비밀번호 해시가 나가지 않는다")
    void unknownAccountAndList() {
        given(accounts.findById("nope")).willReturn(Optional.empty());
        assertThatThrownBy(() -> sut.get("nope")).isInstanceOf(PlatformException.class).extracting("errorCode").isEqualTo(PlatformErrorCode.LOCAL_ACCOUNT_NOT_FOUND);
        assertThatThrownBy(() -> sut.update("nope", null, "x", actor, "ip")).isInstanceOf(PlatformException.class);
        assertThatThrownBy(() -> sut.resetPassword("nope", actor, "ip")).isInstanceOf(PlatformException.class);
        assertThatThrownBy(() -> sut.unlock("nope", actor, "ip")).isInstanceOf(PlatformException.class);
        assertThatThrownBy(() -> sut.resetMfa("nope", actor, "ip")).isInstanceOf(PlatformException.class);

        given(accounts.findAllByOrderByUsernameAsc()).willReturn(List.of(
                LocalAccountEntity.builder().accountId("1").username("kim").passwordHash("pbkdf2-hash").totpSecretEnc("v1:iv:ct").build(),
                LocalAccountEntity.builder().accountId("2").username("lee").passwordHash("pbkdf2-hash").build()));
        List<LocalAccountService.AccountView> list = sut.list();
        assertThat(list).extracting(LocalAccountService.AccountView::username).containsExactly("kim", "lee");
        assertThat(list.toString()).doesNotContain("pbkdf2-hash", "v1:iv:ct");
    }

    @Test
    @DisplayName("계정을 끄거나 임시 비밀번호 · 2단계를 다시 내면 그 사람의 세션을 끝낸다 — 되살리기 · 이름 바꾸기 · 잠금 해제는 끝내지 않는다. "
            + "한 번도 로그인하지 않은 계정(registry 사용자와 이어지지 않았다)에는 끝낼 세션이 없다")
    void adminActionsEndTheSessionsOfThatPerson() {
        LocalAccountEntity account = stored("acc-1", "kim", "Current-Pass-1!");
        account.setMemberId("qim-user-1");

        sut.update("acc-1", LocalAccountStatus.DISABLED, null, actor, "ip");
        verify(feSessionService).invalidateByQimUserId("qim-user-1", "ACCOUNT_DISABLED");
        sut.resetPassword("acc-1", actor, "ip");
        verify(feSessionService).invalidateByQimUserId("qim-user-1", "PASSWORD_RESET");
        sut.resetMfa("acc-1", actor, "ip");
        verify(feSessionService).invalidateByQimUserId("qim-user-1", "MFA_RESET");

        sut.update("acc-1", LocalAccountStatus.ACTIVE, null, actor, "ip");
        sut.update("acc-1", null, "김민수", actor, "ip");
        sut.unlock("acc-1", actor, "ip");
        verifyNoMoreInteractions(feSessionService);

        stored("acc-2", "lee", "Current-Pass-1!");
        sut.update("acc-2", LocalAccountStatus.DISABLED, null, actor, "ip");
        sut.resetPassword("acc-2", actor, "ip");
        verifyNoMoreInteractions(feSessionService);
    }
}
