package io.github.hipstermin.idem.hub.oidc.login;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import io.github.hipstermin.idem.common.domain.AuthResult;
import io.github.hipstermin.idem.common.error.PlatformErrorCode;
import io.github.hipstermin.idem.common.error.PlatformException;
import io.github.hipstermin.idem.common.identity.SubjectScheme;
import io.github.hipstermin.idem.hub.domain.IntegrationType;
import io.github.hipstermin.idem.hub.identity.SubjectIdentifierResolver;
import io.github.hipstermin.idem.hub.infrastructure.QAuthzClient;
import io.github.hipstermin.idem.hub.infrastructure.ServiceAccess;
import io.github.hipstermin.idem.hub.policy.PolicyEngine;
import io.github.hipstermin.idem.hub.policy.rule.PolicyContext;
import io.github.hipstermin.idem.hub.policy.rule.PolicyDecision;
import io.github.hipstermin.idem.hub.policy.rule.PolicyEvaluation;
import io.github.hipstermin.idem.hub.ratelimit.AgencyRateLimiter;
import io.github.hipstermin.idem.hub.serviceprofile.ServiceProfile;
import io.github.hipstermin.idem.hub.serviceprofile.ServiceProfileService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
@DisplayName("OidcAccessEvaluator — 표준 OIDC 로그인의 판정: Handoff 와 같은 정책, sub 는 여기서 정한다 (2.0 PR-2.0-2d-2)")
class OidcAccessEvaluatorTest {

    private static final String SVC = "AG1";
    private static final String USER = "qim-1";

    @Mock ServiceProfileService profiles;
    @Mock PolicyEngine policyEngine;
    @Mock QAuthzClient authz;
    @Mock SubjectIdentifierResolver subjects;
    @Mock AgencyRateLimiter rateLimiter;
    @InjectMocks OidcAccessEvaluator sut;

    @BeforeEach
    void allowByDefault() {
        lenient().when(rateLimiter.tryAcquire(anyString(), any(), any())).thenReturn(true);
        lenient().when(policyEngine.evaluate(any(), anyBoolean())).thenReturn(PolicyEvaluation.allowedAll());
        lenient().when(authz.getServiceAccess(anyString(), anyString(), anyMap(), anyString()))
                .thenReturn(new ServiceAccess(true, true, "DIRECT", List.of("viewer")));
    }

    private void profile(SubjectScheme scheme, ServiceProfile.Assignment assignment, ServiceProfile.Session session, ServiceProfile.Limits limits,
                         IntegrationType type, ServiceProfile.ServiceStatus status) {
        given(profiles.find(SVC)).willReturn(Optional.of(ServiceProfile.builder()
                .schemaVersion(1)
                .service(new ServiceProfile.Service(SVC, "기관", status))
                .protocol(ServiceProfile.Protocol.builder().type(type)
                        .oidc(new ServiceProfile.Oidc(List.of("https://rp.example.org/cb"), null, null, null)).build())
                .identity(scheme == null ? null : new ServiceProfile.Identity(scheme, null, null))
                .policy(new ServiceProfile.Policy(AuthResult.AuthLevel.L1, null, null, session, null, null, assignment))
                .limits(limits)
                .build()));
    }

    private void oidcProfile(SubjectScheme scheme) {
        profile(scheme, null, null, null, IntegrationType.OIDC_RP, ServiceProfile.ServiceStatus.ACTIVE);
    }

    private OidcAccessEvaluator.Decision evaluate(boolean count) {
        return sut.evaluate(SVC, USER, "L2", "MOCK", count, "cid-1");
    }

    @Test
    @DisplayName("허용: sub 는 서비스별 가명이고(기본), 답의 어휘는 Handoff 검증 응답과 같다")
    void allowedWithPairwiseSubject() {
        oidcProfile(null);
        given(policyEngine.resolveAgencySubjectId(any(), eq(USER), eq(SVC), anyString())).willReturn("di-ag1");

        OidcAccessEvaluator.Decision d = evaluate(true);

        assertThat(d.allowed()).isTrue();
        assertThat(d.subject()).isEqualTo("di-ag1");
        assertThat(d.authLevel()).isEqualTo(AuthResult.AuthLevel.L2);
        assertThat(d.providerCode()).isEqualTo("MOCK");
        assertThat(d.claims()).containsEntry("idem_service", SVC).containsEntry("idem_state", "APPROVED")
                .containsEntry("idem_subject", "di-ag1").containsEntry("idem_subject_scheme", "PAIRWISE_HMAC")
                .containsEntry("idem_roles", List.of("viewer")).containsEntry("idem_assigned", true)
                .containsEntry("idem_user_id", USER).doesNotContainKey("idem_session_policy");
        verifyNoInteractions(subjects);          // 파생 스킴이면 고른 값이 곧 sub 다 — 따로 묻지 않는다
        ArgumentCaptor<PolicyContext> ctx = ArgumentCaptor.forClass(PolicyContext.class);
        verify(policyEngine).evaluate(ctx.capture(), eq(true));
        assertThat(ctx.getValue().serviceCode()).isEqualTo(SVC);
        assertThat(ctx.getValue().authLevel()).isEqualTo(AuthResult.AuthLevel.L2);
        assertThat(ctx.getValue().providerCode()).as("정책은 세션의 진짜 인증 수단을 본다").isEqualTo("MOCK");
    }

    @Test
    @DisplayName("저장 스킴(이메일 …)을 고른 서비스: sub 는 그래도 서비스별 가명이고, 고른 값은 idem_subject 로 나간다")
    void storedSchemeStillGetsAPairwiseSub() {
        oidcProfile(SubjectScheme.EMAIL);
        given(policyEngine.resolveAgencySubjectId(any(), eq(USER), eq(SVC), anyString())).willReturn("hong@example.org");
        given(subjects.resolve(eq(SubjectScheme.PAIRWISE_HMAC), any())).willReturn(Optional.of("di-ag1"));

        OidcAccessEvaluator.Decision d = evaluate(true);

        assertThat(d.subject()).as("sub 는 바뀌거나 다시 쓰이면 안 된다").isEqualTo("di-ag1");
        assertThat(d.claims()).containsEntry("idem_subject", "hong@example.org").containsEntry("idem_subject_scheme", "EMAIL");
    }

    @Test
    @DisplayName("플랫폼 ID 를 고른 서비스: sub 가 플랫폼 ID 다(명시했을 때만)")
    void platformIdWhenChosen() {
        oidcProfile(SubjectScheme.PLATFORM_ID);
        given(policyEngine.resolveAgencySubjectId(any(), eq(USER), eq(SVC), anyString())).willReturn(USER);

        assertThat(evaluate(true).subject()).isEqualTo(USER);
        verifyNoInteractions(subjects);
    }

    @Test
    @DisplayName("sub 를 정할 수 없으면 거부한다 — sub 없는 토큰은 없다")
    void noSubjectNoLogin() {
        oidcProfile(SubjectScheme.EMAIL);
        given(policyEngine.resolveAgencySubjectId(any(), eq(USER), eq(SVC), anyString())).willReturn("hong@example.org");
        given(subjects.resolve(eq(SubjectScheme.PAIRWISE_HMAC), any())).willReturn(Optional.empty());

        OidcAccessEvaluator.Decision d = evaluate(true);

        assertThat(d.allowed()).isFalse();
        assertThat(d.denyCode()).isEqualTo(PlatformErrorCode.IDO_IDENTITY_UNRESOLVED);
        assertThat(d.claims()).isEmpty();
    }

    @Test
    @DisplayName("정책이 거부하면 그 규칙의 오류 코드로 거부한다 — 설명의 첫 낱말이 Idem 오류 코드다")
    void policyDenial() {
        oidcProfile(null);
        given(policyEngine.evaluate(any(), anyBoolean())).willReturn(new PolicyEvaluation(List.of(
                PolicyDecision.deny("ASSIGNMENT", "할당되지 않은 사용자", "NOT_ASSIGNED", PlatformErrorCode.IDO_ASSIGNMENT_REQUIRED))));

        OidcAccessEvaluator.Decision d = evaluate(true);

        assertThat(d.allowed()).isFalse();
        assertThat(d.denyCode()).isEqualTo(PlatformErrorCode.IDO_ASSIGNMENT_REQUIRED);
        assertThat(d.rule()).isEqualTo("ASSIGNMENT");
        assertThat(d.describe()).startsWith("E-HUB-120 ").contains("할당되지 않은 사용자");
        assertThat(d.temporary()).isFalse();
        verify(policyEngine, never()).resolveAgencySubjectId(any(), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("표준 OIDC 가 아닌 서비스 · 없는 서비스 · 꺼진 서비스는 거부한다")
    void notAnOidcClient() {
        profile(null, null, null, null, IntegrationType.DIRECT, ServiceProfile.ServiceStatus.ACTIVE);
        assertThat(evaluate(true).denyCode()).isEqualTo(PlatformErrorCode.IDO_OIDC_CLIENT_UNKNOWN);

        given(profiles.find(SVC)).willReturn(Optional.empty());
        assertThat(evaluate(true).denyCode()).isEqualTo(PlatformErrorCode.IDO_OIDC_CLIENT_UNKNOWN);

        profile(null, null, null, null, IntegrationType.OIDC_RP, ServiceProfile.ServiceStatus.INACTIVE);
        assertThat(evaluate(true).denyCode()).isEqualTo(PlatformErrorCode.AGENCY_NOT_REGISTERED);

        verifyNoInteractions(policyEngine, authz, rateLimiter);
    }

    @Test
    @DisplayName("요청 한도: 로그인은 한도에 넣고(넘으면 '다시 해 볼 수 있는' 거부), 재판정은 넣지 않는다")
    void limitsCountLoginsOnly() {
        profile(null, null, null, new ServiceProfile.Limits(5, 100), IntegrationType.OIDC_RP, ServiceProfile.ServiceStatus.ACTIVE);
        given(policyEngine.resolveAgencySubjectId(any(), eq(USER), eq(SVC), anyString())).willReturn("di-ag1");
        given(rateLimiter.tryAcquire(SVC, 5, 100L)).willReturn(false);

        OidcAccessEvaluator.Decision login = evaluate(true);
        assertThat(login.allowed()).isFalse();
        assertThat(login.denyCode()).isEqualTo(PlatformErrorCode.AGENCY_RATE_LIMIT_EXCEEDED);
        assertThat(login.temporary()).as("한도 초과로 로그인이 끝난 것은 아니다").isTrue();

        OidcAccessEvaluator.Decision recheck = evaluate(false);
        assertThat(recheck.allowed()).as("재판정은 한도를 쓰지 않는다").isTrue();
        verify(rateLimiter).tryAcquire(SVC, 5, 100L);       // 한 번만 — 로그인 때
    }

    @Test
    @DisplayName("의존 시스템 장애는 닫힌 쪽으로 — 다만 '다시 해 볼 수 있는' 거부다")
    void dependencyFailureIsTemporary() {
        oidcProfile(null);
        given(policyEngine.evaluate(any(), anyBoolean()))
                .willThrow(new PlatformException(PlatformErrorCode.IDO_AUTHZ_UNAVAILABLE, "cid-1", "authz 에 닿지 않음"));

        OidcAccessEvaluator.Decision d = evaluate(true);

        assertThat(d.allowed()).isFalse();
        assertThat(d.denyCode()).isEqualTo(PlatformErrorCode.IDO_AUTHZ_UNAVAILABLE);
        assertThat(d.temporary()).isTrue();

        org.mockito.Mockito.doThrow(new IllegalStateException("예상하지 못한 것")).when(policyEngine).evaluate(any(), anyBoolean());
        OidcAccessEvaluator.Decision unexpected = evaluate(true);
        assertThat(unexpected.allowed()).isFalse();
        assertThat(unexpected.denyCode()).isEqualTo(PlatformErrorCode.IDO_DEPENDENCY_UNAVAILABLE);
        assertThat(unexpected.temporary()).isTrue();
    }

    @Test
    @DisplayName("할당이 필수인 서비스: 할당된 사람은 APPROVED, 셀프 가입으로 들어온 사람은 GUEST, authz 가 꺼져 있으면 거부")
    void assignmentRequired() {
        profile(null, new ServiceProfile.Assignment(true, true), null, null, IntegrationType.OIDC_RP, ServiceProfile.ServiceStatus.ACTIVE);
        given(policyEngine.resolveAgencySubjectId(any(), eq(USER), eq(SVC), anyString())).willReturn("di-ag1");

        assertThat(evaluate(false).claims()).containsEntry("idem_state", "APPROVED").containsEntry("idem_assigned", true);

        given(authz.getServiceAccess(anyString(), anyString(), anyMap(), anyString()))
                .willReturn(new ServiceAccess(true, false, null, List.of()));
        assertThat(evaluate(false).claims()).containsEntry("idem_state", "GUEST").containsEntry("idem_assigned", false);

        given(authz.getServiceAccess(anyString(), anyString(), anyMap(), anyString())).willReturn(ServiceAccess.disabled());
        OidcAccessEvaluator.Decision d = evaluate(false);
        assertThat(d.allowed()).isFalse();
        assertThat(d.denyCode()).isEqualTo(PlatformErrorCode.IDO_AUTHZ_UNAVAILABLE);
    }

    @Test
    @DisplayName("프로파일의 세션 정책은 정한 항목만 idem_session_policy 로 나간다 · authz 가 꺼져 있으면 idem_assigned 는 없다")
    void sessionPolicyAndAssignedAreOptional() {
        profile(null, null, new ServiceProfile.Session(15, null, 2), null, IntegrationType.OIDC_RP, ServiceProfile.ServiceStatus.ACTIVE);
        given(policyEngine.resolveAgencySubjectId(any(), eq(USER), eq(SVC), anyString())).willReturn("di-ag1");
        given(authz.getServiceAccess(anyString(), anyString(), anyMap(), anyString())).willReturn(ServiceAccess.disabled());

        Map<String, Object> claims = evaluate(false).claims();

        assertThat(claims).containsEntry("idem_session_policy", Map.of("idleMinutes", 15, "concurrent", 2)).doesNotContainKey("idem_assigned");
        assertThat(claims).containsEntry("idem_roles", List.of());
    }

    @Test
    @DisplayName("세션의 인증 수준을 읽을 수 없으면(L1~L3 가 아닌 값) 가장 낮은 수준으로 본다")
    void unknownLevelIsTheLowest() {
        oidcProfile(null);
        given(policyEngine.resolveAgencySubjectId(any(), eq(USER), eq(SVC), anyString())).willReturn("di-ag1");

        assertThat(sut.evaluate(SVC, USER, "CONV", "MOCK", false, "cid-1").authLevel()).isEqualTo(AuthResult.AuthLevel.L1);
    }
}
