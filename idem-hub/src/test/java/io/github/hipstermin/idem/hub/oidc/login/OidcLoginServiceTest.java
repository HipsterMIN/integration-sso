package io.github.hipstermin.idem.hub.oidc.login;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import io.github.hipstermin.idem.common.domain.AuthResult;
import io.github.hipstermin.idem.common.error.PlatformErrorCode;
import io.github.hipstermin.idem.hub.audit.AuditLogPublisher;
import io.github.hipstermin.idem.hub.domain.IntegrationType;
import io.github.hipstermin.idem.hub.fe.session.FeSession;
import io.github.hipstermin.idem.hub.fe.session.FeSessionPolicyEnforcer;
import io.github.hipstermin.idem.hub.fe.session.FeSessionService;
import io.github.hipstermin.idem.hub.login.HandoffLoginRequest;
import io.github.hipstermin.idem.hub.login.HandoffLoginRequestStore;
import io.github.hipstermin.idem.hub.oidc.client.OidcClientDirectory;
import io.github.hipstermin.idem.hub.oidc.client.OidcClientView;
import io.github.hipstermin.idem.hub.serviceprofile.ServiceProfile;
import io.github.hipstermin.idem.hub.serviceprofile.ServiceProfileService;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
@DisplayName("OidcLoginService — 로그인 요청 등록 · 세션으로 답할 수 있는가 · 결과 · 재판정 (2.0 PR-2.0-2d-2)")
class OidcLoginServiceTest {

    private static final String SVC = "AG1";
    private static final String TX = "tx-0123456789abcdefghijklmnop";
    private static final String GATE = "https://sso.example.org";

    @Mock HandoffLoginRequestStore requests;
    @Mock OidcLoginResultStore results;
    @Mock OidcClientDirectory clients;
    @Mock ServiceProfileService profiles;
    @Mock OidcAccessEvaluator evaluator;
    @Mock FeSessionService sessions;
    @Mock FeSessionPolicyEnforcer sessionPolicy;
    @Mock AuditLogPublisher audit;
    private OidcLoginService sut;

    @BeforeEach
    void setUp() {
        sut = new OidcLoginService(requests, results, clients, profiles, evaluator, sessions, sessionPolicy, audit,
                "https://hub.example.org/", GATE + "/");
        // 그 서비스의 세션 한도(policy.session) — 기본은 "한도 안" 이다. 한도를 넘는 경우는 그 테스트가 따로 정한다(2.0 fix-14)
        org.mockito.Mockito.lenient().when(sessionPolicy.fresh(any(), any())).thenReturn(true);
        org.mockito.Mockito.lenient().when(sessionPolicy.check(any(), any(), org.mockito.ArgumentMatchers.anyBoolean()))
                .thenReturn(FeSessionPolicyEnforcer.Verdict.OK);
        lenient().when(clients.find(SVC)).thenReturn(Optional.of(new OidcClientView(SVC, SVC, true, "client_secret_basic",
                List.of("aa"), List.of("https://rp.example.org/cb"), List.of(), null, null)));
        profile(AuthResult.AuthLevel.L1);
        lenient().when(results.put(any())).thenReturn("code-1");
    }

    private void profile(AuthResult.AuthLevel min) {
        lenient().when(profiles.find(SVC)).thenReturn(Optional.of(ServiceProfile.builder()
                .schemaVersion(1).service(new ServiceProfile.Service(SVC, "기관", ServiceProfile.ServiceStatus.ACTIVE))
                .protocol(ServiceProfile.Protocol.builder().type(IntegrationType.OIDC_RP).build())
                .policy(new ServiceProfile.Policy(min, null, null, null, null, null, null)).build()));
    }

    private HandoffLoginRequest registered(List<String> prompt, Long maxAge, List<String> acr) {
        sut.register(TX, SVC, prompt, maxAge, acr, "cid-1");
        ArgumentCaptor<HandoffLoginRequest> saved = ArgumentCaptor.forClass(HandoffLoginRequest.class);
        verify(requests).save(saved.capture());
        return saved.getValue();
    }

    private static FeSession session(String level, Instant authTime) {
        return FeSession.builder().feSessionId("fe-1").qimUserId("qim-1").authResultId("ar-1").authLevel(level)
                .createdAt(authTime).lastActivityAt(authTime).absoluteExpiresAt(authTime.plus(Duration.ofHours(8)))
                .sid("sid-1").providerCode("MOCK").authTime(authTime).build();
    }

    private static HandoffLoginRequest request(boolean promptNone, Instant notBefore, String level) {
        return HandoffLoginRequest.builder().requestId("req-1").agencyCode(SVC).callbackUrl(GATE + "/oidc/login/callback")
                .requestedLevel(level).correlationId("cid-1").createdAt(Instant.now())
                .oidc(new HandoffLoginRequest.Oidc(TX, promptNone, notBefore)).build();
    }

    // ── 등록 ────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("등록: 요청은 서비스 · gate 콜백 · 조건을 담고, 브라우저에는 요청의 id 만 실린 주소가 간다")
    void register() {
        String loginUrl = sut.register(TX, SVC, List.of(), null, List.of(), "cid-1");

        ArgumentCaptor<HandoffLoginRequest> saved = ArgumentCaptor.forClass(HandoffLoginRequest.class);
        verify(requests).save(saved.capture());
        HandoffLoginRequest req = saved.getValue();
        assertThat(loginUrl).isEqualTo("https://hub.example.org/api/v1/handoff/login/oidc?req=" + req.requestId());
        assertThat(req.usesOidc()).isTrue();
        assertThat(req.agencyCode()).isEqualTo(SVC);
        assertThat(req.callbackUrl()).as("돌아갈 곳은 hub 의 설정에서 온다 — 요청이 정하지 않는다").isEqualTo(GATE + "/oidc/login/callback");
        assertThat(req.requestedLevel()).isEqualTo("L1");
        assertThat(req.correlationId()).isEqualTo("cid-1");
        assertThat(req.oidc().tx()).isEqualTo(TX);
        assertThat(req.oidc().promptNone()).isFalse();
        assertThat(req.oidc().authNotBefore()).as("조건이 없으면 어느 세션이든 좋다").isNull();
    }

    @Test
    @DisplayName("등록: prompt=login · select_account 는 '지금부터 인증한 세션' 을 요구한다")
    void promptLoginRequiresFreshAuthentication() {
        Instant before = Instant.now();
        HandoffLoginRequest req = registered(List.of("login"), null, null);
        assertThat(req.oidc().authNotBefore()).isBetween(before, Instant.now());
    }

    @Test
    @DisplayName("등록: max_age 는 '지금에서 그만큼 앞' 보다 뒤에 인증한 세션을 요구한다 — 0 은 지금")
    void maxAge() {
        Instant before = Instant.now();
        HandoffLoginRequest req = registered(List.of(), 300L, null);
        assertThat(req.oidc().authNotBefore()).isBetween(before.minusSeconds(300), Instant.now().minusSeconds(300));
    }

    @Test
    @DisplayName("등록: prompt=login 과 max_age 가 함께 오면 더 엄한 쪽(지금)이다")
    void promptLoginWinsOverMaxAge() {
        Instant before = Instant.now();
        HandoffLoginRequest req = registered(List.of("login"), 3600L, null);
        assertThat(req.oidc().authNotBefore()).isAfterOrEqualTo(before);
    }

    @Test
    @DisplayName("등록: 인증 수준은 acr_values 의 첫 아는 값과 서비스의 최소 수준 가운데 높은 쪽이다")
    void requiredLevel() {
        assertThat(registered(null, null, List.of("urn:unknown", "L2", "L3")).requestedLevel()).isEqualTo("L2");
    }

    @Test
    @DisplayName("등록: 서비스의 최소 수준이 RP 가 청한 것보다 높으면 그것을 따른다")
    void profileMinimumWins() {
        profile(AuthResult.AuthLevel.L3);
        assertThat(registered(null, null, List.of("l2")).requestedLevel()).isEqualTo("L3");
    }

    @Test
    @DisplayName("등록: prompt=none 을 기억한다")
    void promptNone() {
        assertThat(registered(List.of("none"), null, null).oidc().promptNone()).isTrue();
    }

    @ParameterizedTest(name = "[{index}] tx=\"{0}\"")
    @ValueSource(strings = {"", "short", "has space 0123456789abcdefgh", "slash/0123456789abcdefghijkl", "0123456789abcdefghij\n"})
    @DisplayName("등록: tx 의 꼴이 올바르지 않으면 받지 않는다")
    void malformedTx(String tx) {
        assertThatThrownBy(() -> sut.register(tx, SVC, null, null, null, "cid-1")).isInstanceOf(IllegalArgumentException.class);
        verify(requests, never()).save(any());
    }

    @Test
    @DisplayName("등록: 모르는 prompt · none 과 다른 값의 조합 · 음수 max_age · 지나치게 많은 acr_values 는 받지 않는다")
    void malformedConditions() {
        assertThatThrownBy(() -> sut.register(TX, SVC, List.of("whatever"), null, null, "c")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> sut.register(TX, SVC, List.of("none", "login"), null, null, "c")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> sut.register(TX, SVC, null, -1L, null, "c")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> sut.register(TX, SVC, null, null, java.util.Collections.nCopies(17, "L1"), "c")).isInstanceOf(IllegalArgumentException.class);
        verify(requests, never()).save(any());
    }

    @Test
    @DisplayName("등록: 없는 client · 꺼진 client 에는 로그인 요청을 만들지 않는다")
    void unknownOrInactiveClient() {
        given(clients.find("NOPE")).willReturn(Optional.empty());
        assertThatThrownBy(() -> sut.register(TX, "NOPE", null, null, null, "c")).isInstanceOf(NoSuchElementException.class);

        given(clients.find(SVC)).willReturn(Optional.of(new OidcClientView(SVC, SVC, false, "client_secret_basic",
                List.of(), List.of(), List.of(), null, null)));
        assertThatThrownBy(() -> sut.register(TX, SVC, null, null, null, "c")).isInstanceOf(NoSuchElementException.class);
        verify(requests, never()).save(any());
    }

    // ── 세션으로 답해도 되는가 ────────────────────────────────────────────────────

    @Test
    @DisplayName("세션: 조건이 없으면 살아 있는 세션으로 답한다(SSO)")
    void anySessionWhenNoCondition() {
        assertThat(sut.satisfies(request(false, null, "L1"), session("L1", Instant.now().minusSeconds(3600)))).isTrue();
    }

    @Test
    @DisplayName("세션: 요구한 시각보다 앞서 인증한 세션으로는 답하지 않는다")
    void staleSession() {
        Instant notBefore = Instant.now().minusSeconds(60);
        assertThat(sut.satisfies(request(false, notBefore, "L1"), session("L1", notBefore.minusSeconds(1)))).isFalse();
        assertThat(sut.satisfies(request(false, notBefore, "L1"), session("L1", notBefore.plusSeconds(1)))).isTrue();
    }

    @Test
    @DisplayName("세션: 인증 수준이 모자라면 답하지 않는다 — 더 강한 인증을 받게 한다")
    void insufficientLevel() {
        assertThat(sut.satisfies(request(false, null, "L2"), session("L1", Instant.now()))).isFalse();
        assertThat(sut.satisfies(request(false, null, "L2"), session("L3", Instant.now()))).isTrue();
        assertThat(sut.satisfies(request(false, null, "L2"), session("CONV", Instant.now()))).as("읽을 수 없는 수준은 가장 낮은 것으로 본다").isFalse();
    }

    @Test
    @DisplayName("세션: 토큰에 실을 것(sid · 인증 수단 · 인증 시각)을 모르는 세션은 쓰지 않는다")
    void sessionsWithoutTokenFactsAreNotUsed() {
        Instant now = Instant.now();
        HandoffLoginRequest req = request(false, null, "L1");
        assertThat(sut.satisfies(req, session("L1", now).toBuilder().sid(null).build())).isFalse();
        assertThat(sut.satisfies(req, session("L1", now).toBuilder().providerCode(null).build())).isFalse();
        assertThat(sut.satisfies(req, session("L1", now).toBuilder().providerCode(" ").build())).isFalse();
        assertThat(sut.satisfies(req, session("L1", now).toBuilder().authTime(null).build())).isFalse();
    }

    @Test
    @DisplayName("prompt=none: 세션이 없거나 오래됐으면 login_required, 세션은 쓸 만한데 수준이 모자라면 interaction_required")
    void errorWhenSilent() {
        Instant notBefore = Instant.now().minusSeconds(60);
        assertThat(sut.errorWhenSilent(request(true, null, "L1"), Optional.empty())).isEqualTo("login_required");
        assertThat(sut.errorWhenSilent(request(true, notBefore, "L1"), Optional.of(session("L1", notBefore.minusSeconds(5))))).isEqualTo("login_required");
        assertThat(sut.errorWhenSilent(request(true, null, "L1"), Optional.of(session("L1", Instant.now()).toBuilder().sid(null).build())))
                .isEqualTo("login_required");
        assertThat(sut.errorWhenSilent(request(true, null, "L2"), Optional.of(session("L1", Instant.now())))).isEqualTo("interaction_required");
    }

    // ── 결과 ────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("승인: 정책이 허용하면 로그인 사실을 코드에 묶어 gate 콜백으로 — 요청은 한 번만 쓰인다")
    void approveAllowed() {
        Instant authTime = Instant.parse("2026-12-05T01:02:03Z");
        FeSession fe = session("L2", authTime);
        given(evaluator.evaluate(SVC, "qim-1", "L2", "MOCK", true, "cid-1")).willReturn(new OidcAccessEvaluator.Decision(
                true, null, null, null, "di-ag1", AuthResult.AuthLevel.L2, "MOCK", Map.of("idem_service", SVC)));

        String back = sut.approve(request(false, null, "L1"), fe, "10.0.0.1", "cid-1");

        assertThat(back).isEqualTo(GATE + "/oidc/login/callback?tx=" + TX + "&code=code-1");
        ArgumentCaptor<OidcLoginOutcome> outcome = ArgumentCaptor.forClass(OidcLoginOutcome.class);
        verify(results).put(outcome.capture());
        assertThat(outcome.getValue()).isEqualTo(OidcLoginOutcome.success(TX,
                new OidcLoginOutcome.Login("qim-1", "di-ag1", SVC, "L2", "MOCK", authTime, "sid-1")));
        verify(requests).delete("req-1");
        verify(sessionPolicy).loggedIn(org.mockito.ArgumentMatchers.argThat(s -> "fe-1".equals(s.getFeSessionId())), eq(SVC), eq("cid-1"));
        verify(sessions).markOidcLogin("fe-1");                  // 이 세션의 sid 가 gate 로 나간다 — 끝나면 gate 에 알릴 세션이다
        ArgumentCaptor<AuditLogPublisher.AuditEntry> entry = ArgumentCaptor.forClass(AuditLogPublisher.AuditEntry.class);
        verify(audit).publish(entry.capture());
        assertThat(entry.getValue().eventAction()).isEqualTo("OIDC_LOGIN_APPROVED");
        assertThat(entry.getValue().actorId()).isEqualTo("qim-1");
        assertThat(entry.getValue().agencyCode()).isEqualTo(SVC);
        assertThat(entry.getValue().sourceIp()).isEqualTo("10.0.0.1");
    }

    @Test
    @DisplayName("승인: 정책이 거부하면 결과는 access_denied 다 — 코드는 그래도 나가고, 로그인 사실은 실리지 않는다")
    void approveDenied() {
        given(evaluator.evaluate(anyString(), anyString(), anyString(), anyString(), anyBoolean(), anyString())).willReturn(
                new OidcAccessEvaluator.Decision(false, PlatformErrorCode.IDO_ASSIGNMENT_REQUIRED, "할당되지 않은 사용자", "ASSIGNMENT", null, null, null, Map.of()));

        String back = sut.approve(request(false, null, "L1"), session("L1", Instant.now()), "10.0.0.1", "cid-1");

        assertThat(back).startsWith(GATE + "/oidc/login/callback?tx=" + TX + "&code=");
        ArgumentCaptor<OidcLoginOutcome> outcome = ArgumentCaptor.forClass(OidcLoginOutcome.class);
        verify(results).put(outcome.capture());
        assertThat(outcome.getValue().login()).isNull();
        assertThat(outcome.getValue().error()).isEqualTo("access_denied");
        assertThat(outcome.getValue().errorDescription()).startsWith("E-HUB-120 ");
        verify(sessionPolicy, never()).loggedIn(any(), anyString(), anyString());
        verify(sessions, never()).markOidcLogin(anyString());    // 거부한 로그인으로는 sid 가 나가지 않는다
        ArgumentCaptor<AuditLogPublisher.AuditEntry> entry = ArgumentCaptor.forClass(AuditLogPublisher.AuditEntry.class);
        verify(audit).publish(entry.capture());
        assertThat(entry.getValue().eventAction()).isEqualTo("OIDC_LOGIN_DENIED");
        assertThat(entry.getValue().outcomeDetail()).contains("E-HUB-120").contains("ASSIGNMENT");
    }

    @Test
    @DisplayName("승인: 다시 해 볼 수 있는 거부(의존 장애 · 한도)는 temporarily_unavailable 로 전한다")
    void approveTemporarilyUnavailable() {
        given(evaluator.evaluate(anyString(), anyString(), anyString(), anyString(), anyBoolean(), anyString())).willReturn(
                new OidcAccessEvaluator.Decision(false, PlatformErrorCode.IDO_AUTHZ_UNAVAILABLE, null, "DEPENDENCY", null, null, null, Map.of()));

        sut.approve(request(false, null, "L1"), session("L1", Instant.now()), null, "cid-1");

        ArgumentCaptor<OidcLoginOutcome> outcome = ArgumentCaptor.forClass(OidcLoginOutcome.class);
        verify(results).put(outcome.capture());
        assertThat(outcome.getValue().error()).isEqualTo("temporarily_unavailable");
        assertThat(outcome.getValue().errorDescription()).startsWith("E-HUB-117 ");
    }

    @Test
    @DisplayName("승인: 감사 기록이 실패해도 결과는 나간다")
    void auditFailureDoesNotBlockTheResult() {
        given(evaluator.evaluate(anyString(), anyString(), anyString(), anyString(), anyBoolean(), anyString())).willReturn(
                new OidcAccessEvaluator.Decision(true, null, null, null, "di-ag1", AuthResult.AuthLevel.L1, "MOCK", Map.of()));
        org.mockito.Mockito.doThrow(new IllegalStateException("감사 저장소 장애")).when(audit).publish(any());

        assertThat(sut.approve(request(false, null, "L1"), session("L1", Instant.now()), null, "cid-1")).contains("code=code-1");
    }

    @Test
    @DisplayName("거절: 정책을 보기 전에 끝난 로그인도 코드로 돌려준다 — 설명의 첫 낱말은 Idem 오류 코드")
    void refuse() {
        String back = sut.refuse(request(true, null, "L1"), "access_denied", PlatformErrorCode.IDO_CONSENT_DECLINED, "cid-1");

        assertThat(back).isEqualTo(GATE + "/oidc/login/callback?tx=" + TX + "&code=code-1");
        ArgumentCaptor<OidcLoginOutcome> outcome = ArgumentCaptor.forClass(OidcLoginOutcome.class);
        verify(results).put(outcome.capture());
        assertThat(outcome.getValue()).isEqualTo(OidcLoginOutcome.error(TX, "access_denied",
                "E-HUB-125 " + PlatformErrorCode.IDO_CONSENT_DECLINED.getDefaultMessage()));
        verify(requests).delete("req-1");
        verify(evaluator, never()).evaluate(anyString(), anyString(), anyString(), anyString(), anyBoolean(), anyString());
    }

    @Test
    @DisplayName("거절: Idem 오류 코드가 없는 거절(login_required …)은 설명 없이 간다")
    void refuseWithoutCode() {
        sut.refuse(request(true, null, "L1"), "login_required", null, "cid-1");

        ArgumentCaptor<OidcLoginOutcome> outcome = ArgumentCaptor.forClass(OidcLoginOutcome.class);
        verify(results).put(outcome.capture());
        assertThat(outcome.getValue()).isEqualTo(OidcLoginOutcome.error(TX, "login_required", null));
    }

    // ── 재판정 ──────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("재판정: 세션이 살아 있고 정책이 허용하면 userinfo 로 내줄 값이 온다 — 한도에는 넣지 않는다")
    void recheckAllowed() {
        given(sessions.findBySid("sid-1")).willReturn(Optional.of(session("L2", Instant.now())));
        given(evaluator.evaluate(SVC, "qim-1", "L2", "MOCK", false, "cid-1")).willReturn(new OidcAccessEvaluator.Decision(
                true, null, null, null, "di-ag1", AuthResult.AuthLevel.L2, "MOCK", Map.of("idem_state", "APPROVED")));

        OidcLoginService.Recheck r = sut.recheck(SVC, "qim-1", "sid-1", false, "cid-1");

        assertThat(r.allowed()).isTrue();
        assertThat(r.claims()).containsEntry("idem_state", "APPROVED");
        verify(sessions, never()).refresh(anyString());         // userinfo 는 활동이 아니다
    }

    @Test
    @DisplayName("재판정: refresh 는 활동이다 — 세션의 유휴 시간을 미룬다")
    void recheckTouches() {
        given(sessions.findBySid("sid-1")).willReturn(Optional.of(session("L2", Instant.now())));
        given(evaluator.evaluate(anyString(), anyString(), anyString(), anyString(), anyBoolean(), anyString())).willReturn(
                new OidcAccessEvaluator.Decision(true, null, null, null, "di-ag1", AuthResult.AuthLevel.L2, "MOCK", Map.of()));

        assertThat(sut.recheck(SVC, "qim-1", "sid-1", true, "cid-1").allowed()).isTrue();
        verify(sessions).refresh("fe-1");
    }

    @Test
    @DisplayName("재판정: 세션이 끝났으면 거부한다(E-HUB-107) — 세션이 끝나면 토큰도 끝난다. 다른 사람의 sid 도 마찬가지다")
    void recheckWithoutSession() {
        given(sessions.findBySid("sid-gone")).willReturn(Optional.empty());
        OidcLoginService.Recheck gone = sut.recheck(SVC, "qim-1", "sid-gone", true, "cid-1");
        assertThat(gone.allowed()).isFalse();
        assertThat(gone.denyCode()).isEqualTo("E-HUB-107");
        assertThat(gone.temporary()).isFalse();

        given(sessions.findBySid("sid-1")).willReturn(Optional.of(session("L2", Instant.now())));
        OidcLoginService.Recheck another = sut.recheck(SVC, "qim-OTHER", "sid-1", true, "cid-1");
        assertThat(another.allowed()).isFalse();
        assertThat(another.denyCode()).isEqualTo("E-HUB-107");
        verify(evaluator, never()).evaluate(anyString(), anyString(), anyString(), anyString(), anyBoolean(), anyString());
        verify(sessions, never()).refresh(anyString());
    }

    @Test
    @DisplayName("재판정: 정책이 거부하면 그 코드로, 다시 해 볼 수 있는 거부인지도 함께 답한다 — 거부된 세션은 미루지 않는다")
    void recheckDenied() {
        given(sessions.findBySid("sid-1")).willReturn(Optional.of(session("L2", Instant.now())));
        given(evaluator.evaluate(anyString(), anyString(), anyString(), anyString(), anyBoolean(), anyString())).willReturn(
                new OidcAccessEvaluator.Decision(false, PlatformErrorCode.IDO_POLICY_REJECTED, "정지된 사용자", "USER_STATUS", null, null, null, Map.of()));
        OidcLoginService.Recheck denied = sut.recheck(SVC, "qim-1", "sid-1", true, "cid-1");
        assertThat(denied.allowed()).isFalse();
        assertThat(denied.denyCode()).isEqualTo("E-HUB-104");
        assertThat(denied.temporary()).isFalse();

        given(evaluator.evaluate(anyString(), anyString(), anyString(), anyString(), anyBoolean(), anyString())).willReturn(
                new OidcAccessEvaluator.Decision(false, PlatformErrorCode.IDO_QIM_UNREACHABLE, null, "DEPENDENCY", null, null, null, Map.of()));
        assertThat(sut.recheck(SVC, "qim-1", "sid-1", true, "cid-1").temporary()).as("의존 장애로 로그인이 끝난 것은 아니다").isTrue();
        verify(sessions, never()).refresh(anyString());
    }

    @Test
    @DisplayName("재판정: 판정하는 사이에 세션이 끝났으면 거부한다")
    void recheckSessionVanishesWhileTouching() {
        given(sessions.findBySid("sid-1")).willReturn(Optional.of(session("L2", Instant.now())));
        given(evaluator.evaluate(anyString(), anyString(), anyString(), anyString(), anyBoolean(), anyString())).willReturn(
                new OidcAccessEvaluator.Decision(true, null, null, null, "di-ag1", AuthResult.AuthLevel.L2, "MOCK", Map.of()));
        given(sessions.refresh("fe-1")).willThrow(new NoSuchElementException("FE 세션 없음"));

        OidcLoginService.Recheck r = sut.recheck(SVC, "qim-1", "sid-1", true, "cid-1");

        assertThat(r.allowed()).isFalse();
        assertThat(r.denyCode()).isEqualTo("E-HUB-107");
    }

    @Test
    @DisplayName("결과 수령은 저장소에 맡긴다 — 한 번만")
    void exchange() {
        OidcLoginOutcome outcome = OidcLoginOutcome.error(TX, "login_required", null);
        given(results.take(TX, "code-1")).willReturn(Optional.of(outcome));

        assertThat(sut.exchange(TX, "code-1")).contains(outcome);
        verify(results).take(eq(TX), eq("code-1"));
    }

    // ── 2.0 fix-14: 서비스의 세션 한도(policy.session)는 그 서비스의 판정에만 쓴다(4차 점검 M7) ────────────

    @Test
    @DisplayName("세션: 그 서비스의 절대 만료보다 오래된 인증으로는 답하지 않는다 — 그 서비스에는 다시 인증하고 들어간다. prompt=none 이면 login_required")
    void sessionOlderThanTheServicesAbsoluteLimit() {
        FeSession fe = session("L2", Instant.now().minusSeconds(3600));
        assertThat(sut.satisfies(request(false, null, "L1"), fe)).isTrue();

        given(sessionPolicy.fresh(any(), any())).willReturn(false);         // 그 서비스의 절대 만료(예: 30분)를 넘긴 인증

        assertThat(sut.satisfies(request(false, null, "L1"), fe)).isFalse();
        assertThat(sut.errorWhenSilent(request(true, null, "L1"), Optional.of(fe))).isEqualTo(OidcLoginOutcome.LOGIN_REQUIRED);
    }

    @Test
    @DisplayName("재판정: 그 서비스의 한도(절대 만료 · 유휴 · 동시 세션)를 넘었으면 거부한다(E-HUB-107) — hub 의 세션은 살아 있어도 그 서비스의 토큰은 끝난다. "
            + "거부된 요청은 공유 세션의 유휴 시간을 미루지 않는다")
    void recheckOutsideTheServicesLimits() {
        given(sessions.findBySid("sid-1")).willReturn(Optional.of(session("L2", Instant.now())));
        given(evaluator.evaluate(anyString(), anyString(), anyString(), anyString(), anyBoolean(), anyString())).willReturn(
                new OidcAccessEvaluator.Decision(true, null, null, null, "di-ag1", AuthResult.AuthLevel.L2, "MOCK", Map.of("idem_state", "APPROVED")));

        for (FeSessionPolicyEnforcer.Verdict verdict : List.of(FeSessionPolicyEnforcer.Verdict.STALE, FeSessionPolicyEnforcer.Verdict.IDLE,
                FeSessionPolicyEnforcer.Verdict.DISPLACED)) {
            given(sessionPolicy.check(any(), eq(SVC), anyBoolean())).willReturn(verdict);
            OidcLoginService.Recheck r = sut.recheck(SVC, "qim-1", "sid-1", true, "cid-1");
            assertThat(r.allowed()).as(verdict.name()).isFalse();
            assertThat(r.denyCode()).isEqualTo("E-HUB-107");
            assertThat(r.temporary()).as("다시 해 본다고 되는 거부가 아니다 — 인가 요청을 다시 보내야 한다").isFalse();
            assertThat(r.claims()).isEmpty();
        }
        verify(sessions, never()).refresh(anyString());
        // 활동(토큰 갱신)인지 조회(userinfo)인지를 그대로 넘긴다 — 조회는 그 서비스의 유휴 시계를 미루지 않는다
        given(sessionPolicy.check(any(), eq(SVC), anyBoolean())).willReturn(FeSessionPolicyEnforcer.Verdict.OK);
        sut.recheck(SVC, "qim-1", "sid-1", false, "cid-1");
        verify(sessionPolicy).check(any(), eq(SVC), eq(false));
    }
}
