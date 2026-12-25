package io.github.hipstermin.idem.hub.login;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.withSettings;

import io.github.hipstermin.idem.common.domain.AuthResult;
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
import io.github.hipstermin.idem.hub.fe.session.FeSessionEnded;
import io.github.hipstermin.idem.hub.fe.session.FeSessionPolicyEnforcer;
import io.github.hipstermin.idem.hub.fe.session.FeSessionService;
import io.github.hipstermin.idem.hub.handoff.HandoffService;
import io.github.hipstermin.idem.hub.handoff.validate.CallbackUrlValidator;
import io.github.hipstermin.idem.hub.identity.spi.IdentityLoginService;
import io.github.hipstermin.idem.hub.infrastructure.AgencyMetaRepository;
import io.github.hipstermin.idem.hub.oidc.login.OidcLoginService;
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
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * 로그인 프런트의 표준 OIDC 갈래 — gate 가 등록한 요청으로 들어와(①′) 결과를 gate 콜백으로 돌려준다(④′).
 * 인증 · 동의 화면은 Handoff 와 같은 것이고({@link HandoffLoginControllerTest}), 여기서는 갈라지는 곳만 본다.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("로그인 프런트 — 표준 OIDC 진입과 결과 전달 (2.0 PR-2.0-2d-2)")
class HandoffLoginControllerOidcTest {

    private static final String SVC = "AG_OIDC";
    private static final String BACK = "https://sso.example.org/oidc/login/callback?tx=tx-1&code=code-1";
    private static final ConsentItem TERMS = new ConsentItem("v-terms", "TERMS_OF_SERVICE", null, "ACTIVE", "2026-10", "이용약관", "https://idem.example.org/terms", true, Instant.EPOCH);

    @Mock AgencyMetaRepository agencyMetaRepository;
    @Mock IdentityLoginService identityLoginService;
    @Mock FeSessionService feSessionService;
    @Mock FeSessionPolicyEnforcer feSessionPolicyEnforcer;
    @Mock HandoffService handoffService;
    @Mock ServiceProfileService serviceProfileService;
    @Mock ConsentRegistryClient consentClient;
    @Mock AuditLogPublisher auditLogPublisher;
    @Mock OidcLoginService oidcLogin;

    private final Map<String, HandoffLoginRequest> mem = new HashMap<>();
    private HandoffLoginController sut;

    @BeforeEach
    void setUp() {
        lenient().when(feSessionPolicyEnforcer.fresh(any(), any())).thenReturn(true);       // 그 서비스의 절대 만료 — 기본은 한도 안(2.0 fix-14)
        sut = controller(List.of(provider("MOCK")), "");
        lenient().when(oidcLogin.approve(any(), any(), any(), anyString())).thenReturn(BACK);
        lenient().when(oidcLogin.refuse(any(), anyString(), any(), anyString())).thenReturn(BACK);
        lenient().when(agencyMetaRepository.findByCode(SVC)).thenReturn(Optional.of(AgencyMeta.builder().agencyCode(SVC)
                .officialName("표준 OIDC 기관").active(true).integrationType(IntegrationType.OIDC_RP).build()));
    }

    private HandoffLoginController controller(List<IdentityVerificationProvider> providers, String brokers) {
        HandoffLoginRequestStore store = mock(HandoffLoginRequestStore.class, withSettings().strictness(Strictness.LENIENT));
        org.mockito.Mockito.doAnswer(inv -> { HandoffLoginRequest r = inv.getArgument(0); mem.put(r.requestId(), r); return null; }).when(store).save(any());
        lenient().when(store.find(anyString())).thenAnswer(inv -> Optional.ofNullable(mem.get(inv.<String>getArgument(0))));
        lenient().doAnswer(inv -> mem.remove(inv.<String>getArgument(0))).when(store).delete(anyString());
        return new HandoffLoginController(store, agencyMetaRepository, new CallbackUrlValidator(), new IdentityProviderRegistry(providers),
                identityLoginService, feSessionService, feSessionPolicyEnforcer, handoffService,
                serviceProfileService, consentClient, auditLogPublisher, oidcLogin, binding, "http://hub.test/", brokers);
    }

    private static IdentityVerificationProvider provider(String code) {
        IdentityVerificationProvider p = mock(IdentityVerificationProvider.class, withSettings().strictness(Strictness.LENIENT));
        lenient().when(p.code()).thenReturn(code);
        lenient().when(p.level()).thenReturn(AuthResult.AuthLevel.L1);
        return p;
    }

    /** gate 가 등록해 둔 로그인 요청 */
    private String oidcRequest(boolean promptNone) {
        HandoffLoginRequest req = HandoffLoginRequest.builder().requestId("req-oidc").agencyCode(SVC)
                .callbackUrl("https://sso.example.org/oidc/login/callback").requestedLevel("L1")
                .correlationId("cid-gate").createdAt(Instant.now())
                .oidc(new HandoffLoginRequest.Oidc("tx-1", promptNone, null))
                .bindingHash(LoginBrowserBinding.hash(BROWSER)).build();       // 이 테스트의 브라우저가 이미 연 요청
        mem.put(req.requestId(), req);
        return req.requestId();
    }

    private static FeSession fe(String id, String user) {
        return FeSession.builder().feSessionId(id).qimUserId(user).authResultId("ar-1").authLevel("L1")
                .createdAt(Instant.now()).lastActivityAt(Instant.now())
                .sid("sid-" + id).providerCode("MOCK").authTime(Instant.now()).build();
    }

    /** 이 테스트의 브라우저가 가진 묶음 값(2.0 fix-8) */
    private static final String BROWSER = "a".repeat(64);

    private final LoginBrowserBinding binding = new LoginBrowserBinding("http://hub.test/");

    private MockHttpServletRequest browserWith(String feSessionId) {
        return browser(BROWSER, feSessionId);
    }

    private MockHttpServletRequest browser(String bindingValue, String feSessionId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        List<Cookie> cookies = new java.util.ArrayList<>();
        if (bindingValue != null) cookies.add(new Cookie(binding.cookieName(), bindingValue));
        if (feSessionId != null) cookies.add(new Cookie(FeSessionCookie.NAME, feSessionId));
        if (!cookies.isEmpty()) request.setCookies(cookies.toArray(Cookie[]::new));
        request.setRemoteAddr("203.0.113.9");
        return request;
    }

    private static String location(ResponseEntity<?> r) {
        return r.getHeaders().getFirst(HttpHeaders.LOCATION);
    }

    private void spiCompletesAs(String user) {
        VerifiedIdentity identity = new VerifiedIdentity("MOCK", "tx-spi", "mock:abc", "홍길동", "19900101", "1", "010",
                "MOCK", AuthResult.AuthLevel.L2, Instant.now(), Map.of(), SubjectScheme.EXTERNAL_SUB);
        given(identityLoginService.complete(eq("MOCK"), eq("tx-spi"), any(), anyString()))
                .willReturn(new IdentityLoginService.Completed(identity, user, false));
    }

    /** 인증 수단으로 떠났다가 돌아오는 중인 요청 */
    private String startedOidcRequest() {
        String req = oidcRequest(false);
        mem.put(req, mem.get(req).toBuilder().providerCode("MOCK").txId("tx-spi").build());
        return req;
    }

    // ── ①′ 진입 ─────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("진입: 세션이 조건에 맞으면 화면 없이 결과를 gate 콜백으로 302 한다(SSO)")
    void entry_sessionSatisfies() {
        String req = oidcRequest(false);
        FeSession session = fe("fe-1", "u1");
        given(feSessionService.findById("fe-1")).willReturn(Optional.of(session));
        given(oidcLogin.satisfies(any(), eq(session))).willReturn(true);

        ResponseEntity<String> r = sut.oidcEntry(req, browserWith("fe-1"));

        assertThat(r.getStatusCode().value()).isEqualTo(302);
        assertThat(location(r)).isEqualTo(BACK);
        verify(oidcLogin).approve(any(), eq(session), eq("203.0.113.9"), eq("cid-gate"));
        verify(handoffService, never()).issue(any());         // Handoff 티켓은 만들지 않는다
    }

    @Test
    @DisplayName("진입: 세션이 없으면 인증 수단으로 — 하나뿐이면 바로 시작한다(돌아올 곳은 이 프런트의 continue)")
    void entry_startsTheOnlyProvider() {
        String req = oidcRequest(false);
        given(identityLoginService.initiate(eq("MOCK"), anyString(), any(), anyString()))
                .willAnswer(inv -> new VerificationStart("MOCK", "tx-spi", inv.<String>getArgument(1) + "&mockTxId=tx-spi", Map.of()));

        ResponseEntity<String> r = sut.oidcEntry(req, browserWith(null));

        assertThat(r.getStatusCode().value()).isEqualTo(302);
        assertThat(location(r)).startsWith("http://hub.test/api/v1/handoff/login/continue?req=" + req);
        assertThat(mem.get(req).providerCode()).isEqualTo("MOCK");
        assertThat(mem.get(req).usesOidc()).as("인증 수단을 다녀와도 표준 OIDC 요청이다").isTrue();
        verify(oidcLogin, never()).approve(any(), any(), any(), anyString());
    }

    @Test
    @DisplayName("진입: 세션이 있어도 조건에 맞지 않으면(prompt=login · max_age · 수준) 다시 인증한다")
    void entry_sessionDoesNotSatisfy() {
        String req = oidcRequest(false);
        given(feSessionService.findById("fe-1")).willReturn(Optional.of(fe("fe-1", "u1")));
        given(oidcLogin.satisfies(any(), any())).willReturn(false);
        given(identityLoginService.initiate(eq("MOCK"), anyString(), any(), anyString()))
                .willReturn(new VerificationStart("MOCK", "tx-spi", "http://provider/x", Map.of()));

        ResponseEntity<String> r = sut.oidcEntry(req, browserWith("fe-1"));

        assertThat(location(r)).isEqualTo("http://provider/x");
        verify(oidcLogin, never()).approve(any(), any(), any(), anyString());
    }

    @Test
    @DisplayName("진입: 인증 수단이 여럿이면 고르는 화면 — 브로커(외부 IdP 중계)는 목록에 없다")
    void entry_chooserHasNoBrokers() {
        sut = controller(List.of(provider("MOCK"), provider("LOCAL_PASSWORD")), "mobile-id");
        String req = oidcRequest(false);

        ResponseEntity<String> r = sut.oidcEntry(req, browserWith(null));

        assertThat(r.getStatusCode().value()).isEqualTo(200);
        assertThat(r.getBody()).contains("provider=MOCK").contains("provider=LOCAL_PASSWORD").contains("표준 OIDC 기관")
                .doesNotContain("broker:").doesNotContain("mobile-id");
    }

    @Test
    @DisplayName("진입: prompt=none 인데 화면이 필요하면 그 까닭을 오류로 돌려준다 — 인증 수단으로 보내지 않는다")
    void entry_promptNoneNeedsInteraction() {
        String req = oidcRequest(true);
        given(oidcLogin.errorWhenSilent(any(), eq(Optional.empty()))).willReturn("login_required");

        ResponseEntity<String> r = sut.oidcEntry(req, browserWith(null));

        assertThat(r.getStatusCode().value()).isEqualTo(302);
        assertThat(location(r)).isEqualTo(BACK);
        verify(oidcLogin).refuse(any(), eq("login_required"), isNull(), eq("cid-gate"));
        verify(identityLoginService, never()).initiate(anyString(), anyString(), any(), anyString());
    }

    @Test
    @DisplayName("진입: Handoff 진입으로 만든 요청의 id 로는 이 문이 열리지 않는다 · 없는 id 도 마찬가지(410)")
    void entry_onlyOidcRequests() {
        mem.put("req-handoff", HandoffLoginRequest.builder().requestId("req-handoff").agencyCode("AG1")
                .callbackUrl("https://agency.example.org/cb").requestedLevel("L1").correlationId("cid").createdAt(Instant.now()).build());

        assertThat(sut.oidcEntry("req-handoff", browserWith("fe-1")).getStatusCode().value()).isEqualTo(410);
        assertThat(sut.oidcEntry("no-such-req", browserWith("fe-1")).getStatusCode().value()).isEqualTo(410);
        verify(oidcLogin, never()).approve(any(), any(), any(), anyString());
        verify(feSessionService, never()).findById(anyString());
    }

    @Test
    @DisplayName("인증 수단: 표준 OIDC 요청에는 브로커를 쓸 수 없다(주소를 고쳐 넣어도 400)")
    void start_brokerIsRefused() {
        sut = controller(List.of(provider("MOCK")), "mobile-id");
        String req = oidcRequest(false);

        ResponseEntity<String> r = sut.start(req, "broker:mobile-id", browserWith(null));

        assertThat(r.getStatusCode().value()).isEqualTo(400);
        assertThat(location(r)).isNull();
        assertThat(mem.get(req).providerCode()).isNull();
    }

    // ── ③ 복귀 ──────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("복귀: 세션이 없던 브라우저 — 인증 수단을 남긴 세션을 만들고 쿠키를 심은 뒤 결과를 낸다")
    void resume_createsASessionThatRemembersTheProvider() {
        String req = startedOidcRequest();
        spiCompletesAs("u1");
        FeSession created = fe("fe-new", "u1");
        given(feSessionService.create("u1", "tx-spi", "L2", null, "MOCK")).willReturn(created);
        MockHttpServletResponse response = new MockHttpServletResponse();

        ResponseEntity<String> r = sut.resume(req, Map.of("req", req), browserWith(null), response);

        assertThat(location(r)).isEqualTo(BACK);
        assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).startsWith(FeSessionCookie.NAME + "=fe-new");
        verify(oidcLogin).approve(any(), eq(created), eq("203.0.113.9"), eq("cid-gate"));
    }

    @Test
    @DisplayName("복귀(재인증): 같은 사람이면 세션을 잇는다 — 새 세션도 새 쿠키도 없다")
    void resume_sameUserKeepsTheSession() {
        String req = startedOidcRequest();
        spiCompletesAs("u1");
        FeSession old = fe("fe-1", "u1");
        FeSession again = old.toBuilder().authLevel("L2").authTime(Instant.now()).build();
        given(feSessionService.findById("fe-1")).willReturn(Optional.of(old));
        given(oidcLogin.satisfies(any(), eq(old))).willReturn(false);
        given(feSessionService.reauthenticated("fe-1", "tx-spi", "L2", "MOCK")).willReturn(Optional.of(again));
        MockHttpServletResponse response = new MockHttpServletResponse();

        ResponseEntity<String> r = sut.resume(req, Map.of("req", req), browserWith("fe-1"), response);

        assertThat(location(r)).isEqualTo(BACK);
        assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).isNull();
        verify(oidcLogin).approve(any(), eq(again), any(), anyString());
        verify(feSessionService, never()).expire(anyString());
        verify(feSessionService, never()).expire(anyString(), anyString());
        verify(feSessionService, never()).create(anyString(), anyString(), anyString(), any(), anyString());
    }

    @Test
    @DisplayName("복귀(재인증): 다른 사람이 인증했으면 앞 사람의 세션을 끝내고 새 세션을 만든다")
    void resume_differentUserReplacesTheSession() {
        String req = startedOidcRequest();
        spiCompletesAs("u2");
        FeSession old = fe("fe-1", "u1");
        FeSession created = fe("fe-2", "u2");
        given(feSessionService.findById("fe-1")).willReturn(Optional.of(old));
        given(oidcLogin.satisfies(any(), eq(old))).willReturn(false);
        given(feSessionService.create("u2", "tx-spi", "L2", null, "MOCK")).willReturn(created);
        MockHttpServletResponse response = new MockHttpServletResponse();

        sut.resume(req, Map.of("req", req), browserWith("fe-1"), response);

        verify(feSessionService).expire("fe-1", FeSessionEnded.REAUTH_OTHER_USER);      // 까닭이 함께 간다 — gate 에 알릴 때 쓰인다
        verify(feSessionService, never()).reauthenticated(anyString(), anyString(), anyString(), anyString());
        assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).startsWith(FeSessionCookie.NAME + "=fe-2");
        verify(oidcLogin).approve(any(), eq(created), any(), anyString());
    }

    @Test
    @DisplayName("복귀(재인증): 잇는 사이에 세션이 끝났으면 새로 만든다")
    void resume_sessionGoneWhileReauthenticating() {
        String req = startedOidcRequest();
        spiCompletesAs("u1");
        FeSession old = fe("fe-1", "u1");
        FeSession created = fe("fe-2", "u1");
        given(feSessionService.findById("fe-1")).willReturn(Optional.of(old));
        given(oidcLogin.satisfies(any(), eq(old))).willReturn(false);
        given(feSessionService.reauthenticated("fe-1", "tx-spi", "L2", "MOCK")).willReturn(Optional.empty());
        given(feSessionService.create("u1", "tx-spi", "L2", null, "MOCK")).willReturn(created);
        MockHttpServletResponse response = new MockHttpServletResponse();

        sut.resume(req, Map.of("req", req), browserWith("fe-1"), response);

        assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).startsWith(FeSessionCookie.NAME + "=fe-2");
        verify(oidcLogin).approve(any(), eq(created), any(), anyString());
    }

    @Test
    @DisplayName("복귀: 그사이 조건에 맞는 세션이 생겼으면(다른 탭) 그 세션으로 답한다 — 인증 수단의 결과를 다시 받지 않는다")
    void resume_sessionAlreadySatisfies() {
        String req = startedOidcRequest();
        FeSession session = fe("fe-1", "u1");
        given(feSessionService.findById("fe-1")).willReturn(Optional.of(session));
        given(oidcLogin.satisfies(any(), eq(session))).willReturn(true);

        ResponseEntity<String> r = sut.resume(req, Map.of("req", req), browserWith("fe-1"), new MockHttpServletResponse());

        assertThat(location(r)).isEqualTo(BACK);
        verify(identityLoginService, never()).complete(anyString(), anyString(), any(), anyString());
    }

    // ── ③′ 동의 → ④′ 결과 ───────────────────────────────────────────────────────

    private void consentRequired() {
        given(serviceProfileService.find(SVC)).willReturn(Optional.of(ServiceProfile.builder().consent(new ServiceProfile.Consent(true, null)).build()));
        given(consentClient.missing(eq("u1"), eq(SVC), anyString())).willReturn(List.of(TERMS));
    }

    private String atConsentPage() {
        String req = oidcRequest(false);
        FeSession session = fe("fe-1", "u1");
        lenient().when(feSessionService.findById("fe-1")).thenReturn(Optional.of(session));
        lenient().when(oidcLogin.satisfies(any(), eq(session))).thenReturn(true);
        consentRequired();
        mem.put(req, mem.get(req).toBuilder().consentAskedOf(LoginBrowserBinding.hash("fe-1")).build());   // 동의 화면이 이 세션에 그려졌다
        return req;
    }

    @Test
    @DisplayName("동의: 필수 미동의가 있으면 결과 대신 동의 화면 — 요청은 그대로 살아 있다")
    void consent_pageBeforeTheResult() {
        String req = atConsentPage();

        ResponseEntity<String> r = sut.oidcEntry(req, browserWith("fe-1"));

        assertThat(r.getStatusCode().value()).isEqualTo(200);
        assertThat(r.getBody()).contains("name=\"agree\" value=\"v-terms\"").contains("action=\"http://hub.test/api/v1/handoff/login/consent\"");
        assertThat(mem).containsKey(req);
        verify(oidcLogin, never()).approve(any(), any(), any(), anyString());
    }

    @Test
    @DisplayName("동의: prompt=none 이면 동의 화면을 보일 수 없다 — consent_required 로 돌려준다")
    void consent_promptNone() {
        String req = oidcRequest(true);
        FeSession session = fe("fe-1", "u1");
        given(feSessionService.findById("fe-1")).willReturn(Optional.of(session));
        given(oidcLogin.satisfies(any(), eq(session))).willReturn(true);
        consentRequired();

        ResponseEntity<String> r = sut.oidcEntry(req, browserWith("fe-1"));

        assertThat(r.getStatusCode().value()).isEqualTo(302);
        verify(oidcLogin).refuse(any(), eq("consent_required"), isNull(), eq("cid-gate"));
    }

    @Test
    @DisplayName("동의 제출: 결과는 302 가 아니라 중간 화면으로 넘긴다 — form 제출 뒤의 리다이렉트 사슬을 끊는다")
    void consent_agreeProceedsThroughAPage() {
        String req = atConsentPage();

        ResponseEntity<String> r = sut.consent(req, List.of("v-terms"), null, browserWith("fe-1"));

        assertThat(r.getStatusCode().value()).isEqualTo(200);
        assertThat(location(r)).as("302 로 보내면 Chromium 이 동의 화면의 form-action 을 gate 와 RP 에 적용한다").isNull();
        assertThat(r.getBody())
                .contains("<meta http-equiv=\"refresh\" content=\"0;url=https://sso.example.org/oidc/login/callback?tx=tx-1&amp;code=code-1\">")
                .contains("<a href=\"https://sso.example.org/oidc/login/callback?tx=tx-1&amp;code=code-1\">")
                .doesNotContain("<script");
        assertThat(r.getHeaders().getCacheControl()).isEqualTo("no-store");
        verify(consentClient).agree(eq("u1"), eq("v-terms"), eq("TERMS_OF_SERVICE"), eq("LOGIN_FRONT:" + SVC), eq("203.0.113.9"), anyString());
        verify(oidcLogin).approve(any(), any(), eq("203.0.113.9"), eq("cid-gate"));
    }

    @Test
    @DisplayName("동의 거부: access_denied(E-HUB-125)를 코드로 돌려준다 — 역시 중간 화면으로")
    void consent_declined() {
        String req = atConsentPage();

        ResponseEntity<String> r = sut.consent(req, null, "1", browserWith("fe-1"));

        assertThat(r.getStatusCode().value()).isEqualTo(200);
        assertThat(r.getBody()).contains("http-equiv=\"refresh\"");
        verify(oidcLogin).refuse(any(), eq("access_denied"), eq(PlatformErrorCode.IDO_CONSENT_DECLINED), eq("cid-gate"));
        verify(oidcLogin, never()).approve(any(), any(), any(), anyString());
        verify(consentClient, never()).agree(anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("동의 상태를 알 수 없으면 결과를 내지 않고 '잠시 뒤 다시' 로 돌려준다 — RP 가 답을 받는다")
    void consent_statusUnavailable() {
        String req = oidcRequest(false);
        FeSession session = fe("fe-1", "u1");
        given(feSessionService.findById("fe-1")).willReturn(Optional.of(session));
        given(oidcLogin.satisfies(any(), eq(session))).willReturn(true);
        given(serviceProfileService.find(SVC)).willReturn(Optional.of(ServiceProfile.builder().consent(new ServiceProfile.Consent(true, null)).build()));
        given(consentClient.missing(eq("u1"), eq(SVC), anyString())).willThrow(new PlatformException(PlatformErrorCode.IDO_QIM_UNREACHABLE, "cid-gate"));

        ResponseEntity<String> r = sut.oidcEntry(req, browserWith("fe-1"));

        assertThat(r.getStatusCode().value()).isEqualTo(302);
        assertThat(location(r)).isEqualTo(BACK);
        verify(oidcLogin).refuse(any(), eq("temporarily_unavailable"), eq(PlatformErrorCode.IDO_QIM_UNREACHABLE), eq("cid-gate"));
        verify(oidcLogin, never()).approve(any(), any(), any(), anyString());
    }

    @Test
    @DisplayName("동의 화면의 CSP: 표준 OIDC 는 form-action 에 다른 출처를 더하지 않는다(Handoff 는 기관 콜백 출처를 더한다)")
    void consent_pageDoesNotWidenFormAction() {
        String req = atConsentPage();
        MockHttpServletRequest request = browserWith("fe-1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.setHeader("Content-Security-Policy", "default-src 'none'; form-action 'self'; frame-ancestors 'none'");
        org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(
                new org.springframework.web.context.request.ServletRequestAttributes(request, response));
        try {
            sut.oidcEntry(req, request);
        } finally {
            org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        }

        assertThat(response.getHeader("Content-Security-Policy")).isEqualTo("default-src 'none'; form-action 'self'; frame-ancestors 'none'");
    }

    // ── 2.0 fix-8: 요청은 그것을 시작한 브라우저의 것이다 (4차 점검 H2 · M6) ───────────────────

    /** gate 가 막 등록한 요청 — 아직 어느 브라우저에도 묶이지 않았다 */
    private String unboundOidcRequest() {
        String req = oidcRequest(false);
        mem.put(req, mem.get(req).toBuilder().bindingHash(null).build());
        return req;
    }

    @Test
    @DisplayName("진입: gate 가 등록한 요청은 처음 연 브라우저에 묶인다 — 쿠키가 없던 브라우저에는 쿠키를 심는다")
    void entry_bindsTheFirstBrowser() {
        String req = unboundOidcRequest();
        given(identityLoginService.initiate(eq("MOCK"), anyString(), any(), anyString()))
                .willReturn(new VerificationStart("MOCK", "tx-spi", "http://provider/x", Map.of()));

        ResponseEntity<String> r = sut.oidcEntry(req, browser(null, null));

        String cookie = r.getHeaders().getFirst(HttpHeaders.SET_COOKIE);
        assertThat(cookie).startsWith(binding.cookieName() + "=").contains("HttpOnly").contains("SameSite=Lax");
        String value = cookie.substring(cookie.indexOf('=') + 1, cookie.indexOf(';'));
        assertThat(mem.get(req).bindingHash()).isEqualTo(LoginBrowserBinding.hash(value));
        assertThat(location(r)).isEqualTo("http://provider/x");
    }

    @Test
    @DisplayName("진입: 이미 다른 브라우저에 묶인 요청은 열리지 않는다(410) — 세션이 조건에 맞아도 결과를 내지 않는다")
    void entry_requestOfAnotherBrowser() {
        String req = oidcRequest(false);                                // BROWSER 가 연 요청
        FeSession session = fe("fe-9", "u9");
        lenient().when(feSessionService.findById("fe-9")).thenReturn(Optional.of(session));
        lenient().when(oidcLogin.satisfies(any(), any())).thenReturn(true);

        ResponseEntity<String> r = sut.oidcEntry(req, browser("b".repeat(64), "fe-9"));

        assertThat(r.getStatusCode().value()).isEqualTo(410);
        verify(oidcLogin, never()).approve(any(), any(), any(), anyString());
        assertThat(mem.get(req).bindingHash()).isEqualTo(LoginBrowserBinding.hash(BROWSER));
    }

    @Test
    @DisplayName("복귀(로그인 CSRF): 공격자가 제 계정으로 인증을 마친 요청의 복귀 주소를 피해자가 열어도 — 세션을 만들지 않고, 피해자의 세션을 끝내지 않는다")
    void resume_fromAnotherBrowserChangesNothing() {
        String req = startedOidcRequest();                              // 공격자의 브라우저(BROWSER)가 열고 인증 수단까지 다녀왔다
        MockHttpServletRequest victim = browser("b".repeat(64), "fe-victim");
        MockHttpServletResponse response = new MockHttpServletResponse();

        ResponseEntity<String> r = sut.resume(req, Map.of("req", req, "lp", "proof-of-the-attacker"), victim, response);

        assertThat(r.getStatusCode().value()).isEqualTo(410);
        assertThat(r.getBody()).contains("이 브라우저에서 시작한 로그인이 아닙니다");
        assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).as("공격자 계정의 세션 쿠키가 심기지 않는다").isNull();
        verify(identityLoginService, never()).complete(anyString(), anyString(), any(), anyString());
        verify(feSessionService, never()).findById(anyString());
        verify(feSessionService, never()).expire(anyString(), anyString());
        verify(feSessionService, never()).create(anyString(), anyString(), anyString(), any(), anyString());
        verify(oidcLogin, never()).approve(any(), any(), any(), anyString());
        assertThat(mem).containsKey(req);
    }

    @Test
    @DisplayName("인증 수단 시작: 아직 묶이지 않은 요청(진입을 거치지 않았다)과 다른 브라우저의 요청은 410")
    void start_onlyTheBoundBrowser() {
        String unbound = unboundOidcRequest();
        assertThat(sut.start(unbound, "MOCK", browserWith(null)).getStatusCode().value()).isEqualTo(410);

        String req = oidcRequest(false);
        assertThat(sut.start(req, "MOCK", browser("b".repeat(64), null)).getStatusCode().value()).isEqualTo(410);
        assertThat(sut.start(req, "MOCK", browser(null, null)).getStatusCode().value()).isEqualTo(410);
        verify(identityLoginService, never()).initiate(anyString(), anyString(), any(), anyString());
    }

    @Test
    @DisplayName("동의 제출(재인증 건너뛰기): 인증 화면에 서 있는 요청에 답만 보내면 403 — prompt=login · max_age · acr_values 를 비켜 가지 못한다")
    void consent_cannotSkipReauthentication() {
        String req = oidcRequest(false);                                // 세션이 조건에 맞지 않아 인증 화면으로 간 요청 — 동의 화면은 그려지지 않았다
        FeSession old = fe("fe-1", "u1");
        given(feSessionService.findById("fe-1")).willReturn(Optional.of(old));

        ResponseEntity<String> r = sut.consent(req, null, null, browserWith("fe-1"));

        assertThat(r.getStatusCode().value()).isEqualTo(403);
        assertThat(r.getBody()).contains("동의 화면을 거치지 않은 제출");
        verify(oidcLogin, never()).approve(any(), any(), any(), anyString());
        assertThat(mem).containsKey(req);
    }

    @Test
    @DisplayName("동의 제출: 동의 화면을 본 세션이 아니면 403 — 다른 세션의 답으로 결과를 내지 않는다")
    void consent_onlyTheSessionThatWasAsked() {
        String req = oidcRequest(false);
        mem.put(req, mem.get(req).toBuilder().consentAskedOf(LoginBrowserBinding.hash("fe-1")).build());   // fe-1 에 그려졌다
        FeSession other = fe("fe-2", "u2");
        given(feSessionService.findById("fe-2")).willReturn(Optional.of(other));

        ResponseEntity<String> r = sut.consent(req, List.of("v-terms"), null, browserWith("fe-2"));

        assertThat(r.getStatusCode().value()).isEqualTo(403);
        verify(oidcLogin, never()).approve(any(), any(), any(), anyString());
    }

    @Test
    @DisplayName("동의 화면을 그리면 그 세션을 요청에 적는다 — 답은 그 세션에서만 온다")
    void consentPageRemembersTheSession() {
        String req = oidcRequest(false);
        FeSession session = fe("fe-1", "u1");
        given(feSessionService.findById("fe-1")).willReturn(Optional.of(session));
        given(oidcLogin.satisfies(any(), eq(session))).willReturn(true);
        consentRequired();

        ResponseEntity<String> page = sut.oidcEntry(req, browserWith("fe-1"));

        assertThat(page.getStatusCode().value()).isEqualTo(200);
        assertThat(mem.get(req).consentAskedOf()).isEqualTo(LoginBrowserBinding.hash("fe-1"));
    }
}
