package io.github.hipstermin.idem.hub.login;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import io.github.hipstermin.idem.hub.audit.AuditLogPublisher;
import io.github.hipstermin.idem.hub.domain.AgencyMeta;
import io.github.hipstermin.idem.hub.domain.IntegrationType;
import io.github.hipstermin.idem.hub.fe.session.FeSession;
import io.github.hipstermin.idem.hub.fe.session.FeSessionCookie;
import io.github.hipstermin.idem.hub.fe.session.FeSessionService;
import io.github.hipstermin.idem.hub.infrastructure.AgencyMetaRepository;
import io.github.hipstermin.idem.hub.metrics.SloMetrics;
import io.github.hipstermin.idem.hub.oidc.client.OidcClientDirectory;
import io.github.hipstermin.idem.hub.oidc.client.OidcClientView;
import io.github.hipstermin.idem.hub.oidc.logout.OidcLogoutRequestStore;
import io.github.hipstermin.idem.hub.oidc.logout.OidcLogoutService;
import io.github.hipstermin.idem.hub.slo.SloService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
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
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

@ExtendWith(MockitoExtension.class)
@DisplayName("로그아웃 프런트 — 끝나는 것은 이 브라우저의 세션뿐이다. ID 토큰이 그 세션의 것이면 묻지 않고, 아니면 먼저 묻는다 (2.0 PR-2.0-2e-3)")
class LogoutFrontControllerTest {

    private static final String SVC = "AG_OIDC";
    private static final String AFTER = "https://rp.example.org/logged-out?from=idem";

    @Mock StringRedisTemplate redis;
    @Mock ValueOperations<String, String> values;
    @Mock OidcClientDirectory clients;
    @Mock FeSessionService feSessionService;
    @Mock SloService sloService;
    @Mock AgencyMetaRepository agencyMetaRepository;
    @Mock AuditLogPublisher auditLogPublisher;

    private final Map<String, String> mem = new HashMap<>();
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private OidcLogoutService logouts;
    private LogoutFrontController sut;

    @BeforeEach
    void setUp() {
        lenient().when(redis.opsForValue()).thenReturn(values);
        lenient().doAnswer(inv -> mem.put(inv.getArgument(0), inv.getArgument(1))).when(values).set(anyString(), anyString(), any(Duration.class));
        lenient().when(values.get(anyString())).thenAnswer(inv -> mem.get(inv.<String>getArgument(0)));
        lenient().when(values.getAndDelete(anyString())).thenAnswer(inv -> mem.remove(inv.<String>getArgument(0)));
        lenient().when(values.setIfPresent(anyString(), anyString(), any(Duration.class)))
                .thenAnswer(inv -> mem.containsKey(inv.<String>getArgument(0)) && mem.put(inv.getArgument(0), inv.getArgument(1)) != null);
        lenient().when(clients.find(SVC)).thenReturn(Optional.of(new OidcClientView(SVC, SVC, true, OidcClientView.AUTH_BASIC, List.of(),
                List.of("https://rp.example.org/cb"), List.of(AFTER), null, null)));
        lenient().when(agencyMetaRepository.findByCode(SVC)).thenReturn(Optional.of(AgencyMeta.builder().agencyCode(SVC)
                .officialName("민원 <포털> & 기관").active(true).integrationType(IntegrationType.OIDC_RP).build()));
        logouts = new OidcLogoutService(new OidcLogoutRequestStore(redis), clients, "http://hub.test");
        sut = new LogoutFrontController(logouts, feSessionService, sloService, new SloMetrics(meters), agencyMetaRepository, auditLogPublisher);
    }

    // ── 도우미 ──────────────────────────────────────────────────────────────

    /** gate 가 등록해 둔 로그아웃 요청의 id */
    private String registered(String clientId, String sid, String postLogoutRedirectUri, String state) {
        String url = logouts.register(clientId, sid, postLogoutRedirectUri, state, "cid-gate");
        return url.substring(url.indexOf("req=") + 4);
    }

    private FeSession sessionInBrowser(String id, String user) {
        FeSession fe = FeSession.builder().feSessionId(id).qimUserId(user).authResultId("ar-1").authLevel("L1")
                .createdAt(Instant.now()).lastActivityAt(Instant.now())
                .sid("sid-of-" + id + "-0123456789").providerCode("MOCK").authTime(Instant.now()).build();
        lenient().when(feSessionService.findById(id)).thenReturn(Optional.of(fe));
        return fe;
    }

    private static MockHttpServletRequest browserWith(String feSessionId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (feSessionId != null) request.setCookies(new Cookie(FeSessionCookie.NAME, feSessionId));
        request.setRemoteAddr("203.0.113.9");
        return request;
    }

    private static String location(ResponseEntity<?> r) {
        return r.getHeaders().getFirst(HttpHeaders.LOCATION);
    }

    /** 확인 화면까지 간다 — 이 브라우저(세션)가 그 화면을 봤다 */
    private void seesTheQuestion(String req, String feSessionId) {
        ResponseEntity<String> page = sut.entry(req, browserWith(feSessionId), new MockHttpServletResponse());
        assertThat(page.getBody()).contains("로그아웃하시겠습니까?");
    }

    private static void assertCookieCleared(MockHttpServletResponse response) {
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE)).singleElement().asString()
                .startsWith(FeSessionCookie.NAME + "=;").contains("Max-Age=0").contains("HttpOnly").contains("Path=/");
    }

    private void assertLoggedOut(FeSession fe) {
        InOrder order = inOrder(feSessionService, sloService);
        order.verify(feSessionService).expire(fe.getFeSessionId());      // 세션이 먼저 끝난다 — 여기서 gate 로 가는 통지가 난다
        order.verify(sloService).executeSlo(fe, "cid-gate");             // 그다음 기관 webhook · 감사
    }

    private void assertNothingEnded() {
        verify(feSessionService, never()).expire(anyString());
        verify(feSessionService, never()).expire(anyString(), anyString());
        verifyNoInteractions(sloService, auditLogPublisher);
    }

    // ── 같은 세션의 ID 토큰 ─────────────────────────────────────────────────

    @Test
    @DisplayName("요청의 sid 가 이 브라우저의 세션 것이면 묻지 않고 끝낸다 — 세션 종료 → SLO → 쿠키 삭제 → 등록된 돌아갈 곳으로 302")
    void sameSessionLogsOutWithoutAsking() {
        FeSession fe = sessionInBrowser("fe-1", "qim-1");
        String req = registered(SVC, fe.getSid(), AFTER, "st 1");
        MockHttpServletResponse response = new MockHttpServletResponse();

        ResponseEntity<String> result = sut.entry(req, browserWith("fe-1"), response);

        assertThat(result.getStatusCode().value()).isEqualTo(302);
        assertThat(location(result)).isEqualTo(AFTER + "&state=st%201");
        assertThat(result.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertLoggedOut(fe);
        assertCookieCleared(response);
        assertThat(logouts.find(req)).as("요청은 한 번 쓰고 지운다").isEmpty();

        ArgumentCaptor<AuditLogPublisher.AuditEntry> audit = ArgumentCaptor.forClass(AuditLogPublisher.AuditEntry.class);
        verify(auditLogPublisher).publish(audit.capture());
        assertThat(audit.getValue().eventCategory()).isEqualTo("SESSION");
        assertThat(audit.getValue().eventAction()).isEqualTo("OIDC_RP_LOGOUT");
        assertThat(audit.getValue().actorType()).isEqualTo("USER");
        assertThat(audit.getValue().actorId()).isEqualTo("qim-1");
        assertThat(audit.getValue().resourceType()).isEqualTo("OIDC_CLIENT");
        assertThat(audit.getValue().resourceId()).isEqualTo(SVC);
        assertThat(audit.getValue().agencyCode()).isEqualTo(SVC);
        assertThat(audit.getValue().correlationId()).isEqualTo("cid-gate");
        assertThat(audit.getValue().sourceIp()).isEqualTo("203.0.113.9");
        assertThat(audit.getValue().outcome()).isEqualTo("SUCCESS");
        assertThat(audit.getValue().metadata()).containsEntry("via", "RP_INITIATED").containsEntry("asked", false);
        // 포털의 로그아웃과 같은 지표에 잡힌다
        assertThat(meters.counter(SloMetrics.METRIC_SLO_INITIATE).count()).isEqualTo(1.0);
        assertThat(meters.counter(SloMetrics.METRIC_SLO_COMPLETED).count()).isEqualTo(1.0);
        assertThat(meters.counter(SloMetrics.METRIC_SLO_SKIPPED).count()).isZero();
    }

    @Test
    @DisplayName("돌아갈 곳이 없으면 \"로그아웃되었습니다\" 화면에서 끝난다")
    void withoutAReturnAddressItEndsOnOurPage() {
        FeSession fe = sessionInBrowser("fe-1", "qim-1");
        String req = registered(SVC, fe.getSid(), null, null);

        ResponseEntity<String> result = sut.entry(req, browserWith("fe-1"), new MockHttpServletResponse());

        assertThat(result.getStatusCode().value()).isEqualTo(200);
        assertThat(location(result)).isNull();
        assertThat(result.getBody()).contains("로그아웃되었습니다");
        assertLoggedOut(fe);
    }

    // ── 묻는다 ──────────────────────────────────────────────────────────────

    @Test
    @DisplayName("ID 토큰 없이 온 요청은 먼저 묻는다 — 화면이 나오고 아무것도 끝나지 않는다. 요청은 남아 있다(답을 기다린다)")
    void withoutAHintItAsksFirst() {
        sessionInBrowser("fe-1", "qim-1");
        String req = registered(SVC, null, AFTER, "s");

        ResponseEntity<String> result = sut.entry(req, browserWith("fe-1"), new MockHttpServletResponse());

        assertThat(result.getStatusCode().value()).isEqualTo(200);
        assertThat(location(result)).isNull();
        assertThat(result.getHeaders().getContentType()).hasToString("text/html;charset=UTF-8");
        assertThat(result.getBody()).contains("로그아웃하시겠습니까?")
                .contains("<form method=\"post\" action=\"/api/v1/handoff/logout\">")
                .contains("<input type=\"hidden\" name=\"req\" value=\"" + req + "\">")
                .contains("name=\"decline\" value=\"1\"")
                .contains("민원 &lt;포털&gt; &amp; 기관")                         // 서비스 이름은 이스케이프해서 그린다
                .doesNotContain("<포털>").doesNotContain("rp.example.org").doesNotContain("<script").doesNotContain("style=");
        assertNothingEnded();
        assertThat(logouts.find(req)).isPresent();
    }

    @Test
    @DisplayName("다른 세션의 ID 토큰으로 온 요청도 먼저 묻는다 — 남의(또는 지난) ID 토큰이 이 브라우저의 세션을 말없이 끝내지 못한다")
    void anotherSessionsHintAsksFirst() {
        sessionInBrowser("fe-1", "qim-1");
        String req = registered(SVC, "sid-of-another-session-01", AFTER, null);

        ResponseEntity<String> result = sut.entry(req, browserWith("fe-1"), new MockHttpServletResponse());

        assertThat(result.getStatusCode().value()).isEqualTo(200);
        assertThat(result.getBody()).contains("로그아웃하시겠습니까?");
        assertNothingEnded();
    }

    @Test
    @DisplayName("서비스를 모르는 요청의 확인 화면은 서비스를 말하지 않는다")
    void theConfirmationDoesNotNameAnUnknownService() {
        sessionInBrowser("fe-1", "qim-1");
        String req = registered(null, null, null, null);

        ResponseEntity<String> result = sut.entry(req, browserWith("fe-1"), new MockHttpServletResponse());

        assertThat(result.getBody()).contains("로그아웃하시겠습니까?").doesNotContain("에서 로그아웃을 요청했습니다");
    }

    @Test
    @DisplayName("\"로그아웃\" 을 누르면 끝낸다 — form 제출 뒤라 302 가 아니라 중간 화면으로 돌아갈 곳에 넘긴다. 감사에는 물었다고 남는다")
    void confirmingLogsOut() {
        FeSession fe = sessionInBrowser("fe-1", "qim-1");
        String req = registered(SVC, null, AFTER, "s");
        seesTheQuestion(req, "fe-1");
        MockHttpServletResponse response = new MockHttpServletResponse();

        ResponseEntity<String> result = sut.answer(req, null, browserWith("fe-1"), response);

        assertThat(result.getStatusCode().value()).isEqualTo(200);
        assertThat(location(result)).as("form 제출 뒤의 302 는 Chromium 이 form-action 으로 막는다").isNull();
        assertThat(result.getBody()).contains("http-equiv=\"refresh\" content=\"0;url=" + AFTER.replace("&", "&amp;") + "&amp;state=s\"");
        assertLoggedOut(fe);
        assertCookieCleared(response);
        ArgumentCaptor<AuditLogPublisher.AuditEntry> audit = ArgumentCaptor.forClass(AuditLogPublisher.AuditEntry.class);
        verify(auditLogPublisher).publish(audit.capture());
        assertThat(audit.getValue().metadata()).containsEntry("asked", true);
    }

    @Test
    @DisplayName("\"취소\" 를 누르면 그대로 둔다 — 세션도 쿠키도 그대로이고 RP 로 돌려보내지 않는다. 요청은 지운다")
    void decliningKeepsTheSession() {
        sessionInBrowser("fe-1", "qim-1");
        String req = registered(SVC, null, AFTER, "s");
        seesTheQuestion(req, "fe-1");
        MockHttpServletResponse response = new MockHttpServletResponse();

        ResponseEntity<String> result = sut.answer(req, "1", browserWith("fe-1"), response);

        assertThat(result.getStatusCode().value()).isEqualTo(200);
        assertThat(result.getBody()).contains("로그아웃하지 않았습니다").doesNotContain("refresh").doesNotContain("rp.example.org");
        assertThat(location(result)).isNull();
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE)).isEmpty();
        assertNothingEnded();
        assertThat(logouts.find(req)).isEmpty();
    }

    @Test
    @DisplayName("같은 요청으로 두 번 답하지 못한다 — 두 번 눌러도 로그아웃은 한 번이고 둘째는 410 이다")
    void answeredOnce() {
        FeSession fe = sessionInBrowser("fe-1", "qim-1");
        String req = registered(SVC, null, AFTER, null);
        seesTheQuestion(req, "fe-1");

        sut.answer(req, null, browserWith("fe-1"), new MockHttpServletResponse());
        ResponseEntity<String> again = sut.answer(req, null, browserWith("fe-1"), new MockHttpServletResponse());
        ResponseEntity<String> reopened = sut.entry(req, browserWith("fe-1"), new MockHttpServletResponse());

        assertThat(again.getStatusCode().value()).isEqualTo(410);
        assertThat(reopened.getStatusCode().value()).isEqualTo(410);
        assertThat(again.getBody()).contains("로그아웃을 진행할 수 없습니다").contains("E-IDO-400");
        verify(feSessionService).expire(fe.getFeSessionId());
    }

    @Test
    @DisplayName("확인 화면을 본 세션의 답만 받는다 — 남이 얻은 요청으로 꾸민 답도, 다른 세션이 된 브라우저의 답도 받지 않는다(쿠키의 SameSite 에만 기대지 않는다)")
    void onlyTheSessionThatWasAskedMayAnswer() {
        FeSession victim = sessionInBrowser("fe-1", "qim-1");
        sessionInBrowser("fe-2", "qim-2");
        // 공격자가 gate 를 불러 얻은 요청 — 이 브라우저에는 확인 화면이 뜬 적이 없다
        String forged = registered(SVC, null, AFTER, null);
        // 확인 화면은 fe-2 가 봤는데 답은 fe-1 의 브라우저에서 온다
        String otherSessions = registered(SVC, null, AFTER, null);
        seesTheQuestion(otherSessions, "fe-2");

        ResponseEntity<String> neverAsked = sut.answer(forged, null, browserWith("fe-1"), new MockHttpServletResponse());
        ResponseEntity<String> askedSomeoneElse = sut.answer(otherSessions, null, browserWith("fe-1"), new MockHttpServletResponse());

        for (ResponseEntity<String> refused : List.of(neverAsked, askedSomeoneElse)) {
            assertThat(refused.getStatusCode().value()).isEqualTo(410);
            assertThat(location(refused)).isNull();
            assertThat(refused.getBody()).doesNotContain("refresh");
        }
        assertNothingEnded();
        assertThat(victim.getFeSessionId()).isEqualTo("fe-1");
        assertThat(logouts.find(forged)).as("꾸민 답이 온 요청은 버린다").isEmpty();
    }

    // ── 세션이 없다 ─────────────────────────────────────────────────────────

    @Test
    @DisplayName("이 브라우저에 세션이 없으면 끝낼 것이 없다 — ID 토큰의 세션이 다른 곳에 살아 있어도 건드리지 않는다. 돌아갈 곳으로는 보낸다")
    void withoutACookieNothingEnds() {
        String req = registered(SVC, "sid-of-a-session-elsewhere-01", AFTER, "s");
        MockHttpServletResponse response = new MockHttpServletResponse();

        ResponseEntity<String> result = sut.entry(req, browserWith(null), response);

        assertThat(result.getStatusCode().value()).isEqualTo(302);
        assertThat(location(result)).isEqualTo(AFTER + "&state=s");
        assertNothingEnded();
        verify(feSessionService, never()).findBySid(anyString());           // sid 로 세션을 찾지도 않는다
        // 쿠키를 내밀지 않은 요청에는 지우는 헤더도 내지 않는다 — 다른 사이트의 form 제출에는 브라우저가 쿠키를 싣지 않는다.
        // 그 답이 쿠키를 지우면 세션을 끝내지 못하는 요청으로 그 브라우저의 로그인을 풀 수 있게 된다
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE)).isEmpty();
        assertThat(logouts.find(req)).isEmpty();
        assertThat(meters.counter(SloMetrics.METRIC_SLO_SKIPPED).count()).isEqualTo(1.0);
        assertThat(meters.counter(SloMetrics.METRIC_SLO_COMPLETED).count()).isZero();
    }

    @Test
    @DisplayName("쿠키는 있는데 그 세션이 이미 끝났어도 같다. 확인 화면을 보는 사이에 끝난 경우도 같다")
    void aStaleCookieIsNoSession() {
        lenient().when(feSessionService.findById("fe-gone")).thenReturn(Optional.empty());
        String direct = registered(SVC, "sid-of-a-session-elsewhere-01", null, null);
        String asked = registered(SVC, null, AFTER, null);

        MockHttpServletResponse entryResponse = new MockHttpServletResponse();
        MockHttpServletResponse answerResponse = new MockHttpServletResponse();
        ResponseEntity<String> entry = sut.entry(direct, browserWith("fe-gone"), entryResponse);
        ResponseEntity<String> answer = sut.answer(asked, null, browserWith("fe-gone"), answerResponse);

        assertThat(entry.getStatusCode().value()).isEqualTo(200);
        assertThat(entry.getBody()).contains("로그아웃되었습니다");
        assertThat(answer.getBody()).contains("http-equiv=\"refresh\"");
        assertNothingEnded();
        // 내민 쿠키는 끝난 세션의 것이다 — 지운다
        assertCookieCleared(entryResponse);
        assertCookieCleared(answerResponse);
    }

    @Test
    @DisplayName("쿠키 없이 온 답(다른 사이트가 낸 form 제출)은 아무것도 끝내지 못하고, 쿠키를 지우는 헤더도 받지 못한다")
    void anAnswerWithoutACookieTouchesNothing() {
        sessionInBrowser("fe-1", "qim-1");
        String req = registered(SVC, null, AFTER, null);
        seesTheQuestion(req, "fe-1");
        MockHttpServletResponse response = new MockHttpServletResponse();

        ResponseEntity<String> result = sut.answer(req, null, browserWith(null), response);

        assertThat(result.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE)).isEmpty();
        assertNothingEnded();
    }

    // ── 요청이 없다 ─────────────────────────────────────────────────────────

    @Test
    @DisplayName("모르는 요청 · 만료된 요청은 410 이다 — 세션이 있어도 아무것도 하지 않는다")
    void unknownRequestsAreGone() {
        sessionInBrowser("fe-1", "qim-1");

        ResponseEntity<String> entry = sut.entry("nope", browserWith("fe-1"), new MockHttpServletResponse());
        ResponseEntity<String> answer = sut.answer("nope", null, browserWith("fe-1"), new MockHttpServletResponse());

        assertThat(entry.getStatusCode().value()).isEqualTo(410);
        assertThat(answer.getStatusCode().value()).isEqualTo(410);
        assertThat(location(entry)).isNull();
        assertNothingEnded();
    }

    @Test
    @DisplayName("감사를 남기지 못해도 로그아웃은 끝난다")
    void auditFailureDoesNotUndoTheLogout() {
        FeSession fe = sessionInBrowser("fe-1", "qim-1");
        String req = registered(SVC, fe.getSid(), AFTER, null);
        org.mockito.Mockito.doThrow(new IllegalStateException("audit down")).when(auditLogPublisher).publish(any());

        ResponseEntity<String> result = sut.entry(req, browserWith("fe-1"), new MockHttpServletResponse());

        assertThat(result.getStatusCode().value()).isEqualTo(302);
        assertLoggedOut(fe);
    }
}
