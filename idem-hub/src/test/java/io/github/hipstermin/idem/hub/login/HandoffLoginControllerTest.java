package io.github.hipstermin.idem.hub.login;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import io.github.hipstermin.idem.common.domain.AuthResult;
import io.github.hipstermin.idem.common.domain.HandoffTicket;
import io.github.hipstermin.idem.common.error.PlatformErrorCode;
import io.github.hipstermin.idem.common.error.PlatformException;
import io.github.hipstermin.idem.common.identity.SubjectScheme;
import io.github.hipstermin.idem.common.spi.identity.IdentityProviderRegistry;
import io.github.hipstermin.idem.common.spi.identity.IdentityVerificationProvider;
import io.github.hipstermin.idem.common.spi.identity.VerificationStart;
import io.github.hipstermin.idem.common.spi.identity.VerifiedIdentity;
import io.github.hipstermin.idem.hub.audit.AuditLogPublisher;
import io.github.hipstermin.idem.hub.consent.ConsentItem;
import io.github.hipstermin.idem.hub.consent.ConsentRegistryClient;
import io.github.hipstermin.idem.hub.domain.AgencyMeta;
import io.github.hipstermin.idem.hub.domain.IntegrationType;
import io.github.hipstermin.idem.hub.fe.session.FeSession;
import io.github.hipstermin.idem.hub.fe.session.FeSessionCookie;
import io.github.hipstermin.idem.hub.fe.session.FeSessionPolicyEnforcer;
import io.github.hipstermin.idem.hub.fe.session.FeSessionService;
import io.github.hipstermin.idem.hub.handoff.HandoffIssueCommand;
import io.github.hipstermin.idem.hub.handoff.HandoffService;
import io.github.hipstermin.idem.hub.handoff.validate.CallbackUrlValidator;
import io.github.hipstermin.idem.hub.identity.spi.IdentityLoginService;
import io.github.hipstermin.idem.hub.infrastructure.AgencyMetaRepository;
import io.github.hipstermin.idem.hub.serviceprofile.ServiceProfile;
import io.github.hipstermin.idem.hub.serviceprofile.ServiceProfileService;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.util.HashMap;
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
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

/** 1.1 코어 로그인 프런트 — 진입 검증·제공자 선택·SPI 완료·발급·콜백. Redis 저장소는 메모리 스텁. */
@ExtendWith(MockitoExtension.class)
class HandoffLoginControllerTest {

    private static final String AG = "AG1";
    private static final String CB = "https://agency.example.org/cb";
    /** 이 테스트의 브라우저가 가진 묶음 값(2.0 fix-8) — 진입한 브라우저와 뒤 걸음의 브라우저가 같다 */
    private static final String BROWSER = "a".repeat(64);

    private final LoginBrowserBinding binding = new LoginBrowserBinding("http://hub.test/");

    /** 묶음 쿠키만 가진 브라우저(세션 없음) */
    private MockHttpServletRequest browser() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie(binding.cookieName(), BROWSER));
        return request;
    }

    @Mock AgencyMetaRepository agencyMetaRepository;
    @Mock IdentityLoginService identityLoginService;
    @Mock FeSessionService feSessionService;
    @Mock FeSessionPolicyEnforcer feSessionPolicyEnforcer;
    @Mock HandoffService handoffService;
    @Mock ServiceProfileService serviceProfileService;
    @Mock ConsentRegistryClient consentClient;
    @Mock AuditLogPublisher auditLogPublisher;
    @Mock io.github.hipstermin.idem.hub.oidc.login.OidcLoginService oidcLogin;

    /** 메모리 저장소 — Redis 없이 동작 */
    private final Map<String, HandoffLoginRequest> mem = new HashMap<>();
    private HandoffLoginRequestStore store;
    private IdentityProviderRegistry registry;
    private IdentityVerificationProvider mockProvider;
    private HandoffLoginController sut;

    @BeforeEach
    void setUp() {
        // 그 서비스의 절대 만료(policy.session) — 기본은 "인증이 충분히 새것이다"(2.0 fix-14)
        org.mockito.Mockito.lenient().when(feSessionPolicyEnforcer.fresh(any(), any())).thenReturn(true);
        store = mock(HandoffLoginRequestStore.class, org.mockito.Mockito.withSettings().strictness(org.mockito.quality.Strictness.LENIENT));
        org.mockito.Mockito.doAnswer(inv -> { HandoffLoginRequest r = inv.getArgument(0); mem.put(r.requestId(), r); return null; }).when(store).save(any());
        org.mockito.Mockito.lenient().when(store.find(anyString())).thenAnswer(inv -> Optional.ofNullable(mem.get(inv.<String>getArgument(0))));
        org.mockito.Mockito.lenient().doAnswer(inv -> mem.remove(inv.<String>getArgument(0))).when(store).delete(anyString());

        mockProvider = mock(IdentityVerificationProvider.class, org.mockito.Mockito.withSettings().strictness(org.mockito.quality.Strictness.LENIENT));
        org.mockito.Mockito.lenient().when(mockProvider.code()).thenReturn("MOCK");
        org.mockito.Mockito.lenient().when(mockProvider.level()).thenReturn(AuthResult.AuthLevel.L1);
        registry = new IdentityProviderRegistry(List.of(mockProvider));

        sut = new HandoffLoginController(store, agencyMetaRepository, new CallbackUrlValidator(), registry,
                identityLoginService, feSessionService, feSessionPolicyEnforcer, handoffService,
                serviceProfileService, consentClient, auditLogPublisher, oidcLogin, binding, "http://hub.test/", "");
    }

    private void agency(IntegrationType type, boolean active) {
        AgencyMeta a = AgencyMeta.builder().agencyCode(AG).officialName("테스트 기관").active(active)
                .integrationType(type).callbackWhitelist(List.of(CB)).build();
        given(agencyMetaRepository.findByCode(AG)).willReturn(Optional.of(a));
    }

    private static FeSession fe(String level) {
        return FeSession.builder().feSessionId("fe-1").qimUserId("u1").authResultId("ar-1").authLevel(level)
                .createdAt(Instant.now()).lastActivityAt(Instant.now()).build();
    }

    private static String location(ResponseEntity<?> r) {
        return r.getHeaders().getFirst(HttpHeaders.LOCATION);
    }

    // ── 진입 검증 ────────────────────────────────────────────────────────────

    @Test
    @DisplayName("없거나 비활성 기관 → 404 오류 화면, 콜백으로 보내지 않는다")
    void entry_unknownAgency() {
        given(agencyMetaRepository.findByCode(AG)).willReturn(Optional.empty());
        ResponseEntity<String> r = sut.entry(AG, CB, null, null, null, browser());
        assertThat(r.getStatusCode().value()).isEqualTo(404);
        assertThat(r.getBody()).contains("E-AGENCY-307");
        assertThat(location(r)).isNull();
    }

    @Test
    @DisplayName("OIDC_RP 기관 → 400 E-HUB-121 (표준 OIDC 로 안내)")
    void entry_oidcRpAgency() {
        agency(IntegrationType.OIDC_RP, true);
        ResponseEntity<String> r = sut.entry(AG, CB, null, null, null, browser());
        assertThat(r.getStatusCode().value()).isEqualTo(400);
        assertThat(r.getBody()).contains("E-HUB-121");
    }

    @Test
    @DisplayName("화이트리스트 밖 콜백 → 403 오류 화면 (open redirect 방지), 진입 상태 저장 없음")
    void entry_callbackNotWhitelisted() {
        agency(IntegrationType.DIRECT, true);
        ResponseEntity<String> r = sut.entry(AG, "https://evil.example.org/cb", null, null, null, browser());
        assertThat(r.getStatusCode().value()).isEqualTo(403);
        assertThat(r.getBody()).contains("E-AGENCY-304");
        assertThat(mem).isEmpty();
    }

    @Test
    @DisplayName("HTML 화면은 값을 이스케이프한다")
    void pagesEscape() {
        assertThat(LoginPages.error("<x>", "a&b\"c'", null)).doesNotContain("<x>").contains("&lt;x&gt;").contains("a&amp;b&quot;c&#39;");
    }

    // ── 제공자 시작 ───────────────────────────────────────────────────────────

    @Test
    @DisplayName("제공자가 하나면 자동 시작: initiate(returnUrl=…/continue?req=) 후 제공자 화면으로 302, 상태에 provider·txId 저장")
    void entry_singleProviderAutoStart() {
        agency(IntegrationType.DIRECT, true);
        given(identityLoginService.initiate(eq("MOCK"), anyString(), any(), anyString()))
                .willAnswer(inv -> new VerificationStart("MOCK", "tx-1", inv.<String>getArgument(1) + "&mockTxId=tx-1", Map.of()));

        ResponseEntity<String> r = sut.entry(AG, CB, null, "L2", "st-1", browser());

        assertThat(r.getStatusCode().value()).isEqualTo(302);
        assertThat(location(r)).startsWith("http://hub.test/api/v1/handoff/login/continue?req=").contains("&mockTxId=tx-1");
        HandoffLoginRequest saved = mem.values().iterator().next();
        assertThat(saved.providerCode()).isEqualTo("MOCK");
        assertThat(saved.txId()).isEqualTo("tx-1");
        assertThat(saved.requestedLevel()).isEqualTo("L2");
        assertThat(saved.state()).isEqualTo("st-1");
        assertThat(saved.callbackUrl()).isEqualTo(CB);
    }

    @Test
    @DisplayName("제공자가 여럿(브로커 설정 포함)이면 선택 화면 200 — 링크는 /start?req=&provider=")
    void entry_chooser() {
        sut = new HandoffLoginController(store, agencyMetaRepository, new CallbackUrlValidator(), registry,
                identityLoginService, feSessionService, feSessionPolicyEnforcer, handoffService,
                serviceProfileService, consentClient, auditLogPublisher, oidcLogin, binding, "http://hub.test", "mobile-id");
        agency(IntegrationType.DIRECT, true);
        ResponseEntity<String> r = sut.entry(AG, CB, null, null, null, browser());
        assertThat(r.getStatusCode().value()).isEqualTo(200);
        assertThat(r.getBody()).contains("테스트 기관").contains("provider=MOCK").contains("provider=broker:mobile-id");
        verify(identityLoginService, never()).initiate(any(), any(), any(), any());
    }

    @Test
    @DisplayName("broker:<name> 시작 → /api/v1/broker/<name>/authorize?returnUrl=…/continue?req=… 로 302 (허용 목록 밖은 400)")
    void start_broker() {
        sut = new HandoffLoginController(store, agencyMetaRepository, new CallbackUrlValidator(), registry,
                identityLoginService, feSessionService, feSessionPolicyEnforcer, handoffService,
                serviceProfileService, consentClient, auditLogPublisher, oidcLogin, binding, "http://hub.test", "mobile-id");
        agency(IntegrationType.DIRECT, true);
        sut.entry(AG, CB, null, null, null, browser());
        String req = mem.keySet().iterator().next();

        ResponseEntity<String> r = sut.start(req, "broker:mobile-id", browser());
        assertThat(r.getStatusCode().value()).isEqualTo(302);
        assertThat(location(r)).startsWith("http://hub.test/api/v1/broker/mobile-id/authorize?returnUrl=")
                .contains("continue%3Freq%3D" + req).contains("requestedLevel=L1");
        assertThat(mem.get(req).providerCode()).isEqualTo("broker:mobile-id");

        ResponseEntity<String> bad = sut.start(req, "broker:other", browser());
        assertThat(bad.getStatusCode().value()).isEqualTo(400);
    }

    @Test
    @DisplayName("만료·미존재 요청 → 410 오류 화면")
    void start_expired() {
        assertThat(sut.start("nope", "MOCK", browser()).getStatusCode().value()).isEqualTo(410);
        assertThat(sut.resume("nope", Map.of(), browser(), new MockHttpServletResponse()).getStatusCode().value()).isEqualTo(410);
    }

    // ── 복귀 → 발급 → 콜백 ────────────────────────────────────────────────────

    private String startedRequest() {
        agency(IntegrationType.DIRECT, true);
        given(identityLoginService.initiate(eq("MOCK"), anyString(), any(), anyString()))
                .willReturn(new VerificationStart("MOCK", "tx-1", "http://provider/x", Map.of()));
        sut.entry(AG, CB, null, "L1", "st-9", browser());
        return mem.keySet().iterator().next();
    }

    @Test
    @DisplayName("SPI 복귀: complete(콜백 파라미터) → registry 확정 → FE 세션 + 쿠키 → 발급 → 302 callback?ticketId&state, 상태는 1회 소비")
    void resume_spiCompletesAndIssues() {
        String req = startedRequest();
        VerifiedIdentity identity = new VerifiedIdentity("MOCK", "tx-1", "mock:abc", "홍길동", "19900101", "1", "010",
                "MOCK", AuthResult.AuthLevel.L1, Instant.now(), Map.of(), SubjectScheme.EXTERNAL_SUB);
        given(identityLoginService.complete(eq("MOCK"), eq("tx-1"), any(), anyString()))
                .willReturn(new IdentityLoginService.Completed(identity, "u1", true));
        given(feSessionService.create("u1", "tx-1", "L1", null, "MOCK")).willReturn(fe("L1"));
        given(handoffService.issue(any())).willReturn(HandoffTicket.builder().ticketId("t-123").agencyCode(AG).qimUserId("u1").build());
        MockHttpServletResponse response = new MockHttpServletResponse();

        ResponseEntity<String> r = sut.resume(req, Map.of("req", req, "mockTxId", "tx-1"), browser(), response);

        assertThat(r.getStatusCode().value()).isEqualTo(302);
        assertThat(location(r)).isEqualTo(CB + "?ticketId=t-123&state=st-9");
        assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).startsWith(FeSessionCookie.NAME + "=fe-1").contains("HttpOnly");
        ArgumentCaptor<HandoffIssueCommand> cmd = ArgumentCaptor.forClass(HandoffIssueCommand.class);
        verify(handoffService).issue(cmd.capture());
        assertThat(cmd.getValue().getAgencyCode()).isEqualTo(AG);
        assertThat(cmd.getValue().getQimUserId()).isEqualTo("u1");
        assertThat(cmd.getValue().getProviderCode()).isEqualTo("MOCK");
        assertThat(cmd.getValue().getRedirectUri()).isEqualTo(CB);
        verify(feSessionPolicyEnforcer).loggedIn(org.mockito.ArgumentMatchers.argThat(s -> "fe-1".equals(s.getFeSessionId())), eq(AG), anyString());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, String>> params = ArgumentCaptor.forClass(Map.class);
        verify(identityLoginService).complete(eq("MOCK"), eq("tx-1"), params.capture(), anyString());
        assertThat(params.getValue()).containsEntry("mockTxId", "tx-1").doesNotContainKey("req");
        assertThat(mem).isEmpty();   // 1회 소비
    }

    @Test
    @DisplayName("이미 FE 세션 쿠키가 있으면 진입에서 바로 발급 → 302 callback (제공자 호출 없음)")
    void entry_existingSessionIssuesDirectly() {
        agency(IntegrationType.DIRECT, true);
        given(feSessionService.findById("fe-1")).willReturn(Optional.of(fe("L2")));
        given(handoffService.issue(any())).willReturn(HandoffTicket.builder().ticketId("t-9").agencyCode(AG).qimUserId("u1").build());
        MockHttpServletRequest request = browser();
        request.setCookies(new Cookie(FeSessionCookie.NAME, "fe-1"));

        ResponseEntity<String> r = sut.entry(AG, CB, null, null, null, request);

        assertThat(location(r)).isEqualTo(CB + "?ticketId=t-9");
        verify(identityLoginService, never()).initiate(any(), any(), any(), any());
        ArgumentCaptor<HandoffIssueCommand> cmd = ArgumentCaptor.forClass(HandoffIssueCommand.class);
        verify(handoffService).issue(cmd.capture());
        assertThat(cmd.getValue().getAuthLevel()).isEqualTo(AuthResult.AuthLevel.L2);
        assertThat(cmd.getValue().getProviderCode()).isEqualTo("SESSION");
    }

    @Test
    @DisplayName("2.0 fix-14(4차 점검 M7): 그 서비스의 절대 만료보다 오래된 인증이면 진입에서 바로 발급하지 않는다 — 다시 인증하게 한다. "
            + "발급하면 그 서비스의 로그인으로 적을 뿐 hub 의 세션은 조이지 않는다")
    void entry_sessionTooOldForThisServiceMustReauthenticate() {
        agency(IntegrationType.DIRECT, true);
        given(feSessionService.findById("fe-1")).willReturn(Optional.of(fe("L2")));
        given(feSessionPolicyEnforcer.fresh(any(), eq(AG))).willReturn(false);      // 이 서비스가 정한 시간보다 오래된 인증
        given(identityLoginService.initiate(eq("MOCK"), anyString(), any(), anyString()))
                .willReturn(new VerificationStart("MOCK", "tx-1", "http://provider/x", Map.of()));
        MockHttpServletRequest request = browser();
        request.setCookies(new Cookie(FeSessionCookie.NAME, "fe-1"));

        ResponseEntity<String> r = sut.entry(AG, CB, null, null, null, request);

        verify(handoffService, never()).issue(any());
        verify(identityLoginService).initiate(eq("MOCK"), anyString(), any(), anyString());       // 인증 수단으로 보낸다 — 다시 인증한다
        assertThat(location(r)).as("콜백으로 바로 넘기지 않는다").isEqualTo("http://provider/x");
        verify(feSessionPolicyEnforcer, never()).loggedIn(any(), anyString(), anyString());
        verify(feSessionService, never()).expire(anyString());
        verify(feSessionService, never()).expire(anyString(), anyString());
    }

    // ── 2.0 fix-17: 서비스의 최소 인증 수준 ───────────────────────────────────────────────────

    private void agencyWithMinimum(AuthResult.AuthLevel min) {
        AgencyMeta a = AgencyMeta.builder().agencyCode(AG).officialName("테스트 기관").active(true)
                .integrationType(IntegrationType.DIRECT).callbackWhitelist(List.of(CB)).minAuthLevel(min).build();
        given(agencyMetaRepository.findByCode(AG)).willReturn(Optional.of(a));
    }

    @SuppressWarnings("unchecked")
    private String askedOfTheMethod() {
        ArgumentCaptor<Map<String, String>> params = ArgumentCaptor.forClass(Map.class);
        verify(identityLoginService, org.mockito.Mockito.atLeastOnce()).initiate(eq("MOCK"), anyString(), params.capture(), anyString());
        return params.getValue().get("requestedLevel");
    }

    @Test
    @DisplayName("2.0 fix-17: 서비스의 최소 수준이 요청의 level 보다 높으면 그 수준을 인증 수단에 청한다 — 종전에는 level 없는 요청이 L1 을 청해 "
            + "인증을 마친 뒤 발급에서 E-HUB-105 로 거절됐다(아이디 · 비밀번호는 2단계를 묻지 않았다). 요청이 더 높게 청하면 그 값이다")
    void entry_asksTheMethodForTheServiceMinimum() {
        agencyWithMinimum(AuthResult.AuthLevel.L2);
        given(identityLoginService.initiate(eq("MOCK"), anyString(), any(), anyString()))
                .willReturn(new VerificationStart("MOCK", "tx-1", "http://provider/x", Map.of()));

        sut.entry(AG, CB, null, null, null, browser());            // level 없이
        assertThat(mem.values().iterator().next().requestedLevel()).isEqualTo("L2");
        assertThat(askedOfTheMethod()).isEqualTo("L2");

        mem.clear();
        sut.entry(AG, CB, null, "L1", null, browser());            // 낮게 청해도 서비스의 최소 수준
        assertThat(mem.values().iterator().next().requestedLevel()).isEqualTo("L2");

        mem.clear();
        sut.entry(AG, CB, null, "L3", null, browser());            // 더 높게 청하면 그 값
        assertThat(mem.values().iterator().next().requestedLevel()).isEqualTo("L3");
        assertThat(askedOfTheMethod()).isEqualTo("L3");
    }

    @Test
    @DisplayName("2.0 fix-17: 최소 수준이 없거나 L1 인 서비스는 종전과 같다 — level 없는 요청은 L1 을 청한다")
    void entry_servicesAtTheLowestLevelAreUnchanged() {
        agency(IntegrationType.DIRECT, true);                      // 최소 수준 없음
        given(identityLoginService.initiate(eq("MOCK"), anyString(), any(), anyString()))
                .willReturn(new VerificationStart("MOCK", "tx-1", "http://provider/x", Map.of()));
        sut.entry(AG, CB, null, null, null, browser());
        assertThat(mem.values().iterator().next().requestedLevel()).isEqualTo("L1");

        mem.clear();
        agencyWithMinimum(AuthResult.AuthLevel.L1);
        sut.entry(AG, CB, null, null, null, browser());
        assertThat(mem.values().iterator().next().requestedLevel()).isEqualTo("L1");
    }

    @Test
    @DisplayName("2.0 fix-17: 세션의 수준이 이 로그인이 청하는 수준에 못 미치면 진입에서 바로 발급하지 않는다 — 거절(E-HUB-105) 대신 "
            + "더 강한 인증을 받게 한다. 수준이 닿는 세션은 종전대로 화면 없이 발급한다")
    void entry_sessionBelowTheServiceMinimumStepsUp() {
        agencyWithMinimum(AuthResult.AuthLevel.L2);
        given(feSessionService.findById("fe-1")).willReturn(Optional.of(fe("L1")));
        given(identityLoginService.initiate(eq("MOCK"), anyString(), any(), anyString()))
                .willReturn(new VerificationStart("MOCK", "tx-1", "http://provider/x", Map.of()));
        MockHttpServletRequest request = browser();
        request.setCookies(new Cookie(binding.cookieName(), BROWSER), new Cookie(FeSessionCookie.NAME, "fe-1"));

        ResponseEntity<String> r = sut.entry(AG, CB, null, null, null, request);

        verify(handoffService, never()).issue(any());
        assertThat(location(r)).as("인증 수단으로 보낸다").isEqualTo("http://provider/x");
        verify(feSessionService, never()).expire(anyString());
        verify(feSessionService, never()).expire(anyString(), anyString());

        // 수준이 닿는 세션(L2)은 바로 발급
        given(feSessionService.findById("fe-1")).willReturn(Optional.of(fe("L2")));
        given(handoffService.issue(any())).willReturn(HandoffTicket.builder().ticketId("t-9").agencyCode(AG).qimUserId("u1").build());
        assertThat(location(sut.entry(AG, CB, null, null, null, request))).isEqualTo(CB + "?ticketId=t-9");
    }

    @Test
    @DisplayName("2.0 fix-17: 다시 인증하고 돌아오면 옛 세션으로 끝내지 않는다 — 인증 수단의 결과를 꺼내 세션의 수준을 올린 뒤 발급한다")
    void resume_stepUpConsumesTheNewAuthentication() {
        HandoffLoginRequest started = HandoffLoginRequest.builder().requestId("0123456789abcdef0123456789abcdef").agencyCode(AG).callbackUrl(CB)
                .requestedLevel("L2").state("st-9").correlationId("cid-1").createdAt(Instant.now())
                .providerCode("MOCK").txId("tx-2").bindingHash(LoginBrowserBinding.hash(BROWSER)).build();
        mem.put(started.requestId(), started);
        FeSession old = FeSession.builder().feSessionId("fe-1").sid("sid-1").qimUserId("u1").authResultId("ar-1").authLevel("L1")
                .createdAt(Instant.now()).lastActivityAt(Instant.now()).build();
        given(feSessionService.findById("fe-1")).willReturn(Optional.of(old));
        VerifiedIdentity identity = new VerifiedIdentity("MOCK", "tx-2", "mock:abc", "홍길동", "19900101", "1", "010",
                "MOCK", AuthResult.AuthLevel.L2, Instant.now(), Map.of(), SubjectScheme.EXTERNAL_SUB);
        given(identityLoginService.complete(eq("MOCK"), eq("tx-2"), any(), anyString()))
                .willReturn(new IdentityLoginService.Completed(identity, "u1", false));
        given(feSessionService.reauthenticated("fe-1", "tx-2", "L2", "MOCK")).willReturn(Optional.of(fe("L2")));
        given(handoffService.issue(any())).willReturn(HandoffTicket.builder().ticketId("t-7").agencyCode(AG).qimUserId("u1").build());
        MockHttpServletRequest request = browser();
        request.setCookies(new Cookie(binding.cookieName(), BROWSER), new Cookie(FeSessionCookie.NAME, "fe-1"));

        ResponseEntity<String> r = sut.resume(started.requestId(), Map.of("req", started.requestId(), "mockTxId", "tx-2"), request, new MockHttpServletResponse());

        verify(identityLoginService).complete(eq("MOCK"), eq("tx-2"), any(), anyString());
        verify(feSessionService).reauthenticated("fe-1", "tx-2", "L2", "MOCK");
        ArgumentCaptor<HandoffIssueCommand> cmd = ArgumentCaptor.forClass(HandoffIssueCommand.class);
        verify(handoffService).issue(cmd.capture());
        assertThat(cmd.getValue().getAuthLevel()).isEqualTo(AuthResult.AuthLevel.L2);
        assertThat(location(r)).isEqualTo(CB + "?ticketId=t-7&state=st-9");
    }

    @Test
    @DisplayName("2.0 fix-17: 브로커로 인증하고 돌아온 요청은 세션의 수준을 견주지 않는다 — 수준이 모자라면 발급의 정책이 거절해 서비스의 콜백에 "
            + "그 오류가 간다('로그인이 끝나지 않았다' 는 화면에서 멈추지 않는다)")
    void resume_brokerSessionGoesToThePolicy() {
        HandoffLoginRequest started = HandoffLoginRequest.builder().requestId("fedcba9876543210fedcba9876543210").agencyCode(AG).callbackUrl(CB)
                .requestedLevel("L2").state("st-9").correlationId("cid-1").createdAt(Instant.now())
                .providerCode(HandoffLoginRequest.BROKER_PREFIX + "kakao").bindingHash(LoginBrowserBinding.hash(BROWSER)).build();
        mem.put(started.requestId(), started);
        given(feSessionService.findById("fe-1")).willReturn(Optional.of(fe("L1")));
        given(handoffService.issue(any())).willThrow(new PlatformException(PlatformErrorCode.IDO_AUTH_LEVEL_INSUFFICIENT, "cid-1"));
        MockHttpServletRequest request = browser();
        request.setCookies(new Cookie(binding.cookieName(), BROWSER), new Cookie(FeSessionCookie.NAME, "fe-1"));

        ResponseEntity<String> r = sut.resume(started.requestId(), Map.of("req", started.requestId()), request, new MockHttpServletResponse());

        verify(handoffService).issue(any());
        assertThat(location(r)).startsWith(CB + "?error=E-HUB-105");
    }

    @Test
    @DisplayName("2.0 fix-17: 수준을 말하지 않는 인증 수단의 결과는 L1 이다 — 청한 수준(요청의 level · 서비스의 최소 수준)을 대신 적지 않는다")
    void resume_methodWithoutLevelIsTheLowest() {
        String req = startedRequest();
        mem.put(req, mem.get(req).toBuilder().requestedLevel("L3").build());
        VerifiedIdentity identity = new VerifiedIdentity("MOCK", "tx-1", "mock:abc", "홍길동", "19900101", "1", "010",
                "MOCK", null, Instant.now(), Map.of(), SubjectScheme.EXTERNAL_SUB);
        given(identityLoginService.complete(eq("MOCK"), eq("tx-1"), any(), anyString()))
                .willReturn(new IdentityLoginService.Completed(identity, "u1", true));
        given(feSessionService.create("u1", "tx-1", "L1", null, "MOCK")).willReturn(fe("L1"));
        given(handoffService.issue(any())).willReturn(HandoffTicket.builder().ticketId("t-1").agencyCode(AG).qimUserId("u1").build());

        sut.resume(req, Map.of("req", req, "mockTxId", "tx-1"), browser(), new MockHttpServletResponse());

        verify(feSessionService).create("u1", "tx-1", "L1", null, "MOCK");
    }

    @Test
    @DisplayName("정책 거부(E-HUB-120)는 콜백으로 error·error_description·state 를 실어 302 — 오류 화면이 아니다")
    void resume_policyDenialRedirectsWithError() {
        String req = startedRequest();
        VerifiedIdentity identity = new VerifiedIdentity("MOCK", "tx-1", "mock:abc", null, null, null, null,
                null, AuthResult.AuthLevel.L1, Instant.now(), Map.of(), SubjectScheme.EXTERNAL_SUB);
        given(identityLoginService.complete(eq("MOCK"), eq("tx-1"), any(), anyString()))
                .willReturn(new IdentityLoginService.Completed(identity, "u1", false));
        given(feSessionService.create("u1", "tx-1", "L1", null, "MOCK")).willReturn(fe("L1"));
        given(handoffService.issue(any())).willThrow(new PlatformException(PlatformErrorCode.IDO_ASSIGNMENT_REQUIRED, "cid"));

        ResponseEntity<String> r = sut.resume(req, Map.of("req", req), browser(), new MockHttpServletResponse());

        assertThat(r.getStatusCode().value()).isEqualTo(302);
        assertThat(location(r)).startsWith(CB + "?error=E-HUB-120&error_description=").endsWith("&state=st-9");
    }

    @Test
    @DisplayName("SPI 인증 실패 → 오류 화면(콜백으로 보내지 않는다), FE 세션 없음")
    void resume_spiFailure() {
        String req = startedRequest();
        given(identityLoginService.complete(eq("MOCK"), eq("tx-1"), any(), anyString()))
                .willThrow(new PlatformException(PlatformErrorCode.IDO_AUTH_VERIFICATION_FAILED, "cid"));
        ResponseEntity<String> r = sut.resume(req, Map.of("req", req), browser(), new MockHttpServletResponse());
        assertThat(r.getStatusCode().value()).isEqualTo(400);
        assertThat(r.getBody()).contains("E-HUB-110");
        verify(feSessionService, never()).create(any(), any(), any(), any());
        verify(handoffService, never()).issue(any());
    }

    @Test
    @DisplayName("브로커 경로 복귀인데 쿠키가 없으면 401 오류 화면")
    void resume_brokerWithoutCookie() {
        sut = new HandoffLoginController(store, agencyMetaRepository, new CallbackUrlValidator(), registry,
                identityLoginService, feSessionService, feSessionPolicyEnforcer, handoffService,
                serviceProfileService, consentClient, auditLogPublisher, oidcLogin, binding, "http://hub.test", "mobile-id");
        agency(IntegrationType.DIRECT, true);
        sut.entry(AG, CB, null, null, null, browser());
        String req = mem.keySet().iterator().next();
        sut.start(req, "broker:mobile-id", browser());
        ResponseEntity<String> r = sut.resume(req, Map.of("req", req), browser(), new MockHttpServletResponse());
        assertThat(r.getStatusCode().value()).isEqualTo(401);
        assertThat(r.getBody()).contains("E-HUB-107");
    }

    // ── 1.1 동의 카탈로그 (플랜 §5 #8) ─────────────────────────────────────────

    private static final ConsentItem TERMS = new ConsentItem("v-terms", "TERMS_OF_SERVICE", null, "ACTIVE", "2026-10", "이용약관", "https://idem.example.org/terms", true, Instant.EPOCH);
    private static final ConsentItem MARKETING = new ConsentItem("v-mkt", "MARKETING", AG, "ACTIVE", "1", "마케팅 수신", "javascript:alert(1)", false, Instant.EPOCH);

    private void consentProfile(boolean enabled, Boolean includePlatform) {
        ServiceProfile profile = ServiceProfile.builder().consent(new ServiceProfile.Consent(enabled, includePlatform)).build();
        given(serviceProfileService.find(AG)).willReturn(Optional.of(profile));
    }

    private MockHttpServletRequest withCookie() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie(binding.cookieName(), BROWSER), new Cookie(FeSessionCookie.NAME, "fe-1"));
        request.setRemoteAddr("203.0.113.9");
        return request;
    }

    @Test
    @DisplayName("동의 켜짐 + 필수 미동의 → 발급 대신 동의 화면 200 (form action=…/login/consent, agree=versionId, 요청 상태 유지, 링크는 http(s) 만)")
    void consent_pageWhenRequiredMissing() {
        agency(IntegrationType.DIRECT, true);
        consentProfile(true, null);
        given(feSessionService.findById("fe-1")).willReturn(Optional.of(fe("L1")));
        given(consentClient.missing(eq("u1"), eq(AG), anyString())).willReturn(List.of(TERMS, MARKETING));

        ResponseEntity<String> r = sut.entry(AG, CB, null, null, "st-c", withCookie());

        assertThat(r.getStatusCode().value()).isEqualTo(200);
        assertThat(r.getBody()).contains("action=\"http://hub.test/api/v1/handoff/login/consent\"")
                .contains("name=\"agree\" value=\"v-terms\"").contains("이용약관").contains("(필수)")
                .contains("value=\"v-mkt\"").contains("(선택)")
                .contains("https://idem.example.org/terms").doesNotContain("javascript:")
                .contains("name=\"decline\"");
        assertThat(mem).hasSize(1);
        verify(handoffService, never()).issue(any());
    }

    @Test
    @DisplayName("동의 화면은 필터가 넣은 CSP form-action 'self' 에 기관 콜백 출처를 더한다 — Chromium 이 form POST 뒤 콜백 302 를 막지 않도록 (G2-4)")
    void consent_pageAllowsCallbackOriginInFormAction() {
        agency(IntegrationType.DIRECT, true);
        consentProfile(true, null);
        given(feSessionService.findById("fe-1")).willReturn(Optional.of(fe("L1")));
        given(consentClient.missing(eq("u1"), eq(AG), anyString())).willReturn(List.of(TERMS));
        MockHttpServletRequest request = withCookie();
        org.springframework.mock.web.MockHttpServletResponse response = new org.springframework.mock.web.MockHttpServletResponse();
        response.setHeader("Content-Security-Policy", "default-src 'none'; form-action 'self'; base-uri 'none'");
        org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(
                new org.springframework.web.context.request.ServletRequestAttributes(request, response));
        try {
            ResponseEntity<String> r = sut.entry(AG, CB, null, null, "st-c", request);
            assertThat(r.getStatusCode().value()).isEqualTo(200);
            assertThat(response.getHeader("Content-Security-Policy"))
                    .isEqualTo("default-src 'none'; form-action 'self' https://agency.example.org; base-uri 'none'");
        } finally {
            org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        }
    }

    @Test
    @DisplayName("선택 항목만 미동의면 화면 없이 바로 발급; 동의가 꺼진 서비스는 registry 를 부르지 않는다")
    void consent_optionalOnlyOrDisabledIssuesDirectly() {
        agency(IntegrationType.DIRECT, true);
        consentProfile(true, null);
        given(feSessionService.findById("fe-1")).willReturn(Optional.of(fe("L1")));
        given(consentClient.missing(eq("u1"), eq(AG), anyString())).willReturn(List.of(MARKETING));
        given(handoffService.issue(any())).willReturn(HandoffTicket.builder().ticketId("t-1").agencyCode(AG).qimUserId("u1").build());
        assertThat(location(sut.entry(AG, CB, null, null, null, withCookie()))).isEqualTo(CB + "?ticketId=t-1");

        consentProfile(false, null);
        assertThat(location(sut.entry(AG, CB, null, null, null, withCookie()))).isEqualTo(CB + "?ticketId=t-1");
        verify(consentClient, org.mockito.Mockito.times(1)).missing(any(), any(), any());
    }

    @Test
    @DisplayName("includePlatform=false 면 플랫폼 공통 항목은 묻지 않는다")
    void consent_includePlatformFalse() {
        agency(IntegrationType.DIRECT, true);
        consentProfile(true, false);
        given(feSessionService.findById("fe-1")).willReturn(Optional.of(fe("L1")));
        given(consentClient.missing(eq("u1"), eq(AG), anyString())).willReturn(List.of(TERMS, MARKETING));
        given(handoffService.issue(any())).willReturn(HandoffTicket.builder().ticketId("t-2").agencyCode(AG).qimUserId("u1").build());
        assertThat(location(sut.entry(AG, CB, null, null, null, withCookie()))).isEqualTo(CB + "?ticketId=t-2");
    }

    @Test
    @DisplayName("동의 제출: 서버가 다시 계산한 미동의 목록 안의 항목만 기록(LOGIN_FRONT:<service>, IP) → 감사 CONSENT_AGREED → 발급 → 콜백, 상태 1회 소비")
    void consent_submitRecordsAndIssues() {
        agency(IntegrationType.DIRECT, true);
        consentProfile(true, null);
        given(feSessionService.findById("fe-1")).willReturn(Optional.of(fe("L1")));
        given(consentClient.missing(eq("u1"), eq(AG), anyString())).willReturn(List.of(TERMS, MARKETING));
        sut.entry(AG, CB, null, null, "st-c", withCookie());
        String req = mem.keySet().iterator().next();
        given(handoffService.issue(any())).willReturn(HandoffTicket.builder().ticketId("t-3").agencyCode(AG).qimUserId("u1").build());

        ResponseEntity<String> r = sut.consent(req, List.of("v-terms", "v-forged"), null, withCookie());

        assertThat(r.getStatusCode().value()).isEqualTo(302);
        assertThat(location(r)).isEqualTo(CB + "?ticketId=t-3&state=st-c");
        verify(consentClient).agree(eq("u1"), eq("v-terms"), eq("TERMS_OF_SERVICE"), eq("LOGIN_FRONT:" + AG), eq("203.0.113.9"), anyString());
        verify(consentClient, never()).agree(any(), eq("v-forged"), any(), any(), any(), any());
        verify(consentClient, never()).agree(any(), eq("v-mkt"), any(), any(), any(), any());
        ArgumentCaptor<AuditLogPublisher.AuditEntry> audit = ArgumentCaptor.forClass(AuditLogPublisher.AuditEntry.class);
        verify(auditLogPublisher).publish(audit.capture());
        assertThat(audit.getValue().eventAction()).isEqualTo("CONSENT_AGREED");
        assertThat(audit.getValue().actorId()).isEqualTo("u1");
        assertThat(audit.getValue().agencyCode()).isEqualTo(AG);
        assertThat(audit.getValue().metadata()).containsEntry("versionIds", List.of("v-terms"));
        assertThat(mem).isEmpty();
    }

    @Test
    @DisplayName("필수 항목을 빼고 제출하면 오류 문구와 함께 동의 화면을 다시 보이고 기록·발급하지 않는다")
    void consent_submitWithoutRequiredRerenders() {
        agency(IntegrationType.DIRECT, true);
        consentProfile(true, null);
        given(feSessionService.findById("fe-1")).willReturn(Optional.of(fe("L1")));
        given(consentClient.missing(eq("u1"), eq(AG), anyString())).willReturn(List.of(TERMS, MARKETING));
        sut.entry(AG, CB, null, null, null, withCookie());
        String req = mem.keySet().iterator().next();

        ResponseEntity<String> r = sut.consent(req, List.of("v-mkt"), null, withCookie());

        assertThat(r.getStatusCode().value()).isEqualTo(200);
        assertThat(r.getBody()).contains("필수 항목에 모두 동의해야").contains("value=\"v-terms\"");
        verify(consentClient, never()).agree(any(), any(), any(), any(), any(), any());
        verify(handoffService, never()).issue(any());
        assertThat(mem).containsKey(req);
    }

    @Test
    @DisplayName("동의 거부 → 상태 삭제, 감사 CONSENT_DECLINED, 302 callback?error=E-HUB-125&error_description&state")
    void consent_declineRedirectsError() {
        agency(IntegrationType.DIRECT, true);
        consentProfile(true, null);
        given(feSessionService.findById("fe-1")).willReturn(Optional.of(fe("L1")));
        given(consentClient.missing(eq("u1"), eq(AG), anyString())).willReturn(List.of(TERMS));
        sut.entry(AG, CB, null, null, "st-d", withCookie());
        String req = mem.keySet().iterator().next();

        ResponseEntity<String> r = sut.consent(req, null, "1", withCookie());

        assertThat(r.getStatusCode().value()).isEqualTo(302);
        assertThat(location(r)).startsWith(CB + "?error=E-HUB-125&error_description=").endsWith("&state=st-d");
        ArgumentCaptor<AuditLogPublisher.AuditEntry> audit = ArgumentCaptor.forClass(AuditLogPublisher.AuditEntry.class);
        verify(auditLogPublisher).publish(audit.capture());
        assertThat(audit.getValue().eventAction()).isEqualTo("CONSENT_DECLINED");
        verify(handoffService, never()).issue(any());
        verify(consentClient, never()).agree(any(), any(), any(), any(), any(), any());
        assertThat(mem).isEmpty();
    }

    @Test
    @DisplayName("동의 제출: 만료 요청 410, 세션 쿠키 없음 401; registry 장애는 오류 화면(503) — 콜백으로 보내지 않고 발급하지 않는다")
    void consent_expiredNoSessionAndRegistryDown() {
        assertThat(sut.consent("nope", null, null, withCookie()).getStatusCode().value()).isEqualTo(410);

        agency(IntegrationType.DIRECT, true);
        consentProfile(true, null);
        given(feSessionService.findById("fe-1")).willReturn(Optional.of(fe("L1")));
        given(consentClient.missing(eq("u1"), eq(AG), anyString())).willReturn(List.of(TERMS));
        sut.entry(AG, CB, null, null, null, withCookie());
        String req = mem.keySet().iterator().next();
        ResponseEntity<String> noCookie = sut.consent(req, List.of("v-terms"), null, browser());
        assertThat(noCookie.getStatusCode().value()).isEqualTo(401);
        assertThat(noCookie.getBody()).contains("E-HUB-107");

        given(consentClient.missing(eq("u1"), eq(AG), anyString())).willThrow(new PlatformException(PlatformErrorCode.IDO_QIM_UNREACHABLE, "cid", "down"));
        ResponseEntity<String> down = sut.entry(AG, CB, null, null, null, withCookie());
        assertThat(down.getStatusCode().value()).isEqualTo(PlatformErrorCode.IDO_QIM_UNREACHABLE.getHttpStatus().value());
        assertThat(down.getBody()).contains("E-HUB-106");
        assertThat(location(down)).isNull();
        verify(handoffService, never()).issue(any());
    }

    @Test
    @DisplayName("appendQuery: 기존 쿼리가 있어도 ticketId·state 를 올바르게 붙인다")
    void appendQuery() {
        assertThat(HandoffLoginController.appendQuery("https://a.example/cb?x=1", Map.of("ticketId", "t"), "s t"))
                .isEqualTo("https://a.example/cb?x=1&ticketId=t&state=s%20t");
        assertThat(HandoffLoginController.appendQuery("https://a.example/cb", Map.of("ticketId", "t"), null)).isEqualTo("https://a.example/cb?ticketId=t");
        assertThat(HandoffLoginController.appendQuery("https://a.example/cb", Map.of("ticketId", "t"), " ")).isEqualTo("https://a.example/cb?ticketId=t");
        assertThat(ReflectionTestUtils.getField(sut, "publicUrl")).isEqualTo("http://hub.test");
    }

    @Test
    @DisplayName("appendQuery: state 의 더하기는 %2B 다(그대로 두면 받는 쪽이 빈칸으로 읽는다). 중괄호도 인코딩한다(그대로 두면 주소가 되지 않는다)")
    void appendQuery_plusAndBraces() {
        assertThat(HandoffLoginController.appendQuery("https://a.example/cb", Map.of("ticketId", "t"), "a+b"))
                .isEqualTo("https://a.example/cb?ticketId=t&state=a%2Bb");
        assertThat(HandoffLoginController.appendQuery("https://a.example/cb", Map.of("ticketId", "t"), "{\"n\":1}"))
                .isEqualTo("https://a.example/cb?ticketId=t&state=%7B%22n%22%3A1%7D");
    }

    @Test
    @DisplayName("appendQuery: 콜백 주소에 이미 인코딩된 값은 그대로 둔다 — %2F 가 %252F 가 되지 않는다")
    void appendQuery_keepsEncodedCallback() {
        assertThat(HandoffLoginController.appendQuery("https://a.example/cb?next=%2Fhome%3Fa%3D1", Map.of("ticketId", "t"), "s"))
                .isEqualTo("https://a.example/cb?next=%2Fhome%3Fa%3D1&ticketId=t&state=s");
    }

    /** 받는 쪽(서블릿 컨테이너)이 쿼리에서 읽는 값 — {@code +} 는 빈칸, {@code %XX} 는 풀기 */
    private static String received(String url, String name) {
        for (String pair : java.net.URI.create(url).getRawQuery().split("&")) {
            int eq = pair.indexOf('=');
            if (pair.substring(0, eq).equals(name)) return java.net.URLDecoder.decode(pair.substring(eq + 1), java.nio.charset.StandardCharsets.UTF_8);
        }
        return null;
    }

    @Test
    @DisplayName("state 는 무슨 글자가 들었든 기관이 그대로 읽는다 — 더하기 · 빈칸 · 중괄호 · 한글 · & = # %. 발급은 302 로 끝난다")
    void stateComesBackAsGiven() {
        agency(IntegrationType.DIRECT, true);
        given(feSessionService.findById("fe-1")).willReturn(Optional.of(fe("L2")));
        given(handoffService.issue(any())).willReturn(HandoffTicket.builder().ticketId("t-9").agencyCode(AG).qimUserId("u1").build());

        for (String state : List.of("a+b", "a b", "{\"n\":1}", "{n}", "한글/값?", "a&b=c#d", "100%", "a%2Bb", "YWJj+/8=", "AbC-_.~*'()!$,;:@")) {
            MockHttpServletRequest request = browser();
            request.setCookies(new Cookie(FeSessionCookie.NAME, "fe-1"));

            ResponseEntity<String> r = sut.entry(AG, CB, null, null, state, request);

            assertThat(r.getStatusCode().value()).as(state).isEqualTo(302);
            assertThat(received(location(r), "state")).as(location(r)).isEqualTo(state);
            assertThat(received(location(r), "ticketId")).isEqualTo("t-9");
        }
    }

    @Test
    @DisplayName("정책 거부의 콜백도 같다 — error_description(한글 · 빈칸)과 state 가 그대로 읽힌다")
    void denialCallbackComesBackAsGiven() {
        agency(IntegrationType.DIRECT, true);
        given(feSessionService.findById("fe-1")).willReturn(Optional.of(fe("L2")));
        given(handoffService.issue(any())).willThrow(new PlatformException(PlatformErrorCode.IDO_ASSIGNMENT_REQUIRED, "cid"));
        MockHttpServletRequest request = browser();
        request.setCookies(new Cookie(FeSessionCookie.NAME, "fe-1"));

        ResponseEntity<String> r = sut.entry(AG, CB, null, null, "s+1 {x}", request);

        assertThat(r.getStatusCode().value()).isEqualTo(302);
        assertThat(received(location(r), "error")).isEqualTo("E-HUB-120");
        assertThat(received(location(r), "error_description")).isEqualTo(PlatformErrorCode.IDO_ASSIGNMENT_REQUIRED.getDefaultMessage());
        assertThat(received(location(r), "state")).isEqualTo("s+1 {x}");
    }

    // ── 2.0 fix-8: 요청은 그것을 시작한 브라우저의 것이다 (4차 점검 H2) ─────────────────────────

    @Test
    @DisplayName("진입: 묶음 쿠키가 없던 브라우저에는 쿠키를 심고(HttpOnly · SameSite=Lax), 요청에는 그 해시만 적는다")
    void entry_bindsTheRequestToTheBrowser() {
        agency(IntegrationType.DIRECT, true);
        given(identityLoginService.initiate(eq("MOCK"), anyString(), any(), anyString()))
                .willReturn(new VerificationStart("MOCK", "tx-1", "http://provider/x", Map.of()));

        ResponseEntity<String> r = sut.entry(AG, CB, null, null, null, new MockHttpServletRequest());

        String cookie = r.getHeaders().getFirst(HttpHeaders.SET_COOKIE);
        assertThat(cookie).startsWith(binding.cookieName() + "=").contains("HttpOnly").contains("SameSite=Lax").contains("Path=/");
        String value = cookie.substring(cookie.indexOf('=') + 1, cookie.indexOf(';'));
        HandoffLoginRequest saved = mem.values().iterator().next();
        assertThat(saved.bindingHash()).isEqualTo(LoginBrowserBinding.hash(value)).isNotEqualTo(value);
        assertThat(location(r)).as("쿠키를 실어도 응답은 그대로다").isEqualTo("http://provider/x");

        // 이미 쿠키가 있는 브라우저에는 다시 심지 않는다 — 값은 브라우저마다 하나다
        assertThat(sut.entry(AG, CB, null, null, null, browser()).getHeaders().get(HttpHeaders.SET_COOKIE)).isNull();
    }

    @Test
    @DisplayName("다른 브라우저의 복귀 · 시작 · 동의는 410 — 인증 결과를 꺼내지 않고, 세션을 만들지도 끝내지도 않고, 요청은 그대로 둔다")
    void otherBrowserCannotContinue() {
        String req = startedRequest();                                  // 이 브라우저(BROWSER)가 시작했다
        MockHttpServletRequest other = new MockHttpServletRequest();   // 공격자가 건넨 주소를 연 피해자의 브라우저 — 세션이 있다
        other.setCookies(new Cookie(binding.cookieName(), "b".repeat(64)), new Cookie(FeSessionCookie.NAME, "fe-victim"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        ResponseEntity<String> resumed = sut.resume(req, Map.of("req", req, "mockTxId", "tx-1"), other, response);

        assertThat(resumed.getStatusCode().value()).isEqualTo(410);
        assertThat(resumed.getBody()).contains("이 브라우저에서 시작한 로그인이 아닙니다");
        assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).as("세션 쿠키를 심지 않는다").isNull();
        verify(identityLoginService, never()).complete(anyString(), anyString(), any(), anyString());
        verify(feSessionService, never()).create(anyString(), anyString(), anyString(), any(), anyString());
        verify(feSessionService, never()).expire(anyString(), anyString());
        verify(feSessionService, never()).findById(anyString());
        assertThat(mem).as("요청은 그대로 — 시작한 브라우저가 이어 갈 수 있다").containsKey(req);

        assertThat(sut.start(req, "MOCK", other).getStatusCode().value()).isEqualTo(410);
        assertThat(sut.consent(req, List.of("v-terms"), null, other).getStatusCode().value()).isEqualTo(410);
        // 쿠키가 아예 없는 요청(다른 사이트가 낸 요청, 스크립트)도 같다
        assertThat(sut.resume(req, Map.of("req", req), new MockHttpServletRequest(), new MockHttpServletResponse()).getStatusCode().value()).isEqualTo(410);
        verify(handoffService, never()).issue(any());
    }

    @Test
    @DisplayName("동의 제출: 동의 화면을 거치지 않은 요청에 답만 보내면 403 — 발급하지 않는다")
    void consent_withoutHavingBeenAsked() {
        String req = startedRequest();                                  // 인증 수단으로 떠난 요청 — 동의 화면은 아직 그려지지 않았다
        given(feSessionService.findById("fe-1")).willReturn(Optional.of(fe("L1")));

        ResponseEntity<String> r = sut.consent(req, List.of("v-terms"), null, withCookie());

        assertThat(r.getStatusCode().value()).isEqualTo(403);
        assertThat(r.getBody()).contains("동의 화면을 거치지 않은 제출");
        verify(handoffService, never()).issue(any());
        verify(consentClient, never()).agree(anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
        assertThat(mem).containsKey(req);
    }

    @Test
    @DisplayName("2.0 fix-16 — 브로커에서 돌아오는 길의 안내 화면: 끝났는데 돌아갈 서비스가 없으면 200 의 안내, 끝내지 못했으면 400 의 안내. "
            + "주소에 적힌 코드 · 추적 ID 는 꼴이 맞을 때만 보인다(이 주소는 누구나 지어 열 수 있다)")
    void brokerReturnPages() {
        ResponseEntity<String> signedIn = sut.signedIn();
        assertThat(signedIn.getStatusCode().value()).isEqualTo(200);
        assertThat(signedIn.getBody()).contains("로그인되었습니다").contains("서비스로 돌아가");

        ResponseEntity<String> failed = sut.failed("MISSING_TX_ID", "cid-1");
        assertThat(failed.getStatusCode().value()).isEqualTo(400);
        assertThat(failed.getBody()).contains("로그인을 끝내지 못했습니다").contains("MISSING_TX_ID").contains("cid-1");

        ResponseEntity<String> forged = sut.failed("<script>alert(1)</script>", "x\" onmouseover=\"y");
        assertThat(forged.getStatusCode().value()).isEqualTo(400);
        assertThat(forged.getBody()).contains("LOGIN_FAILED").doesNotContain("script>alert").doesNotContain("onmouseover");
        assertThat(sut.failed(null, null).getBody()).contains("LOGIN_FAILED");
    }
}
