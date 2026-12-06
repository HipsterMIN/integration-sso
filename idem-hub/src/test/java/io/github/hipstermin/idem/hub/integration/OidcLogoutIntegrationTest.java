package io.github.hipstermin.idem.hub.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import io.github.hipstermin.idem.hub.domain.IntegrationType;
import io.github.hipstermin.idem.hub.fe.session.FeSession;
import io.github.hipstermin.idem.hub.fe.session.FeSessionCookie;
import io.github.hipstermin.idem.hub.fe.session.FeSessionService;
import io.github.hipstermin.idem.hub.infrastructure.jpa.entity.AgencyMetaJpaEntity;
import io.github.hipstermin.idem.hub.infrastructure.jpa.repository.AgencyMetaJpaRepository;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.DefaultResponseErrorHandler;
import org.springframework.web.client.RestTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 2.0 PR-2.0-2e-3: RP 가 시작한 로그아웃의 hub 쪽 끝-끝 — 실제 hub(PostgreSQL · Redis)에 HTTP 로.
 * gate 는 이 테스트다(내부 서명으로 로그아웃 요청을 등록한다). 세션 종료 통지를 받는 gate 는 WireMock 이다 —
 * 로그아웃 프런트가 세션을 끝내면 2e-1 의 통지가 그리로 간다.
 */
@DisplayName("2.0 — RP 가 시작한 로그아웃(hub 쪽): 요청 등록 → 로그아웃 프런트(묻거나 바로) → 세션 종료 → gate 통지 · 돌아갈 곳 통합 테스트")
class OidcLogoutIntegrationTest extends IntegrationTestBase {

    private static final String PUBLIC_URL = "http://hub.public.test";
    private static final String SIG_SECRET = "integration-test-internal-sig-secret";
    private static final String GATE_SESSION_END = "/api/v1/internal/oidc/session-end";
    private static final String SVC = "IT_2E3_OIDC";
    private static final String OTHER_SVC = "IT_2E3_OTHER";
    private static final String OFF_SVC = "IT_2E3_OFF";
    private static final String HANDOFF_SVC = "IT_2E3_HANDOFF";
    private static final String AFTER = "https://rp.example.org/logged-out?from=idem";
    private static final String USER = "qim-2e3-0001";

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("idem.hub.public-url", () -> PUBLIC_URL);
        registry.add("idem.hub.gate.base-url", () -> "http://localhost:" + wireMockServer.port());
        registry.add("idem.hub.gate.internal-sig-secret", () -> SIG_SECRET);
        // 로그아웃 프런트에도 IP 당 한도가 걸려 있다 — 한 주소에서 잇달아 부르는 이 테스트가 닿지 않을 만큼 올린다(한도는 켜 둔다)
        registry.add("idem.hub.auth.rate-limit.tps", () -> "100000");
        registry.add("idem.hub.auth.rate-limit.per-minute", () -> "100000");
        registry.add("idem.hub.auth.rate-limit.daily", () -> "1000000");
    }

    @LocalServerPort int port;
    @Autowired AgencyMetaJpaRepository agencies;
    @Autowired FeSessionService sessions;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper om;

    private final RestTemplate http = noRedirect();
    private String base;

    @BeforeEach
    void setUp() {
        base = "http://localhost:" + port;
        wireMockServer.resetAll();
        wireMockServer.stubFor(post(urlEqualTo(GATE_SESSION_END)).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json").withBody("{\"revoked\":1}")));
        wireMockServer.stubFor(get(urlPathMatching("/api/v1/users/.*")).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json").withBody("{\"status\":\"ACTIVE\"}")));
        for (String code : List.of(SVC, OTHER_SVC, OFF_SVC, HANDOFF_SVC)) {
            jdbc.update("DELETE FROM idem_hub.agency_meta_history WHERE agency_code = ?", code);
            agencies.findById(code).ifPresent(agencies::delete);
        }
        jdbc.update("DELETE FROM idem_hub.audit_log WHERE actor_id = ?", USER);
        jdbc.update("DELETE FROM idem_hub.oidc_session_end");
        oidcService(SVC, "2e-3 민원 <포털>", true, AFTER, "https://rp.example.org/bye");
        oidcService(OTHER_SVC, "2e-3 다른 기관", true, "https://other.example.org/bye");
        oidcService(OFF_SVC, "2e-3 꺼진 기관", false, "https://off.example.org/bye");
        agencies.save(AgencyMetaJpaEntity.builder()
                .agencyCode(HANDOFF_SVC).officialName("2e-3 Handoff 기관").minAuthLevel("L1").policyVersion("1.0")
                .callbackWhitelist("[\"https://agency.example.org/cb\"]").integrationType(IntegrationType.DIRECT).active(true).build());
    }

    /** 표준 OIDC 서비스(= client)와 그 서비스가 로그아웃 뒤 돌아갈 곳 */
    private void oidcService(String code, String name, boolean active, String... postLogoutRedirectUris) {
        String uris = "\"" + String.join("\",\"", postLogoutRedirectUris) + "\"";
        agencies.save(AgencyMetaJpaEntity.builder()
                .agencyCode(code).officialName(name).minAuthLevel("L1").policyVersion("1.0")
                .integrationType(IntegrationType.OIDC_RP).active(active)
                .profile("{\"schemaVersion\":1,\"service\":{\"code\":\"" + code + "\",\"name\":\"" + name.replace("\"", "") + "\"},"
                        + "\"protocol\":{\"type\":\"OIDC_RP\",\"oidc\":{\"redirectUris\":[\"https://rp.example.org/cb\"],"
                        + "\"postLogoutRedirectUris\":[" + uris + "]}},\"policy\":{\"minAuthLevel\":\"L1\"}}")
                .build());
    }

    /** 표준 OIDC 로그인이 나간 세션 — 끝나면 gate 가 들어야 하는 세션이다 */
    private FeSession oidcSession(String user) {
        FeSession fe = sessions.create(user, "ar-" + user, "L2", null, null, null, "MOCK");
        sessions.markOidcLogin(fe.getFeSessionId());
        return fe;
    }

    // ── 같은 세션의 ID 토큰 ─────────────────────────────────────────────────────

    @Test
    @DisplayName("ID 토큰이 이 브라우저의 세션 것이면 묻지 않는다: 등록 → 프런트 → 세션 종료 · 쿠키 삭제 → 돌아갈 곳(state) → gate 가 그 sid 를 듣는다. 같은 주소는 다시 쓸 수 없다")
    void sameSessionLogsOutWithoutAsking() throws Exception {
        FeSession fe = oidcSession(USER);
        Browser browser = new Browser(fe);

        String logoutUrl = register("{\"clientId\":\"" + SVC + "\",\"sid\":\"" + fe.getSid() + "\",\"postLogoutRedirectUri\":\"" + AFTER
                + "\",\"state\":\"st 1&x=+y\"}");
        assertThat(logoutUrl).startsWith(PUBLIC_URL + "/api/v1/handoff/logout?req=");
        assertThat(logoutUrl).as("주소에는 요청의 id 뿐이다").doesNotContain(fe.getSid()).doesNotContain(SVC).doesNotContain("rp.example.org");

        ResponseEntity<String> out = browser.get(local(logoutUrl));

        assertThat(out.getStatusCode().value()).as("body=%s", out.getBody()).isEqualTo(302);
        assertThat(location(out)).isEqualTo(AFTER + "&state=st%201%26x%3D%2By");
        assertThat(out.getHeaders().getOrEmpty(HttpHeaders.SET_COOKIE)).anySatisfy(c ->
                assertThat(c).startsWith(FeSessionCookie.NAME + "=;").contains("Max-Age=0"));
        assertThat(sessions.findById(fe.getFeSessionId())).as("세션이 끝났다").isEmpty();
        assertThat(sessions.findBySid(fe.getSid())).isEmpty();

        // 세션이 끝난 것을 gate 가 듣는다(2e-1) — gate 는 그 sid 의 토큰을 폐기하고 RP 들에 알린다(2e-2)
        List<LoggedRequest> told = await(() -> toldAbout(fe.getSid()), l -> !l.isEmpty());
        assertThat(told).hasSize(1);
        assertThat(told.get(0).getBodyAsString()).isEqualTo("{\"sid\":\"" + fe.getSid() + "\",\"reason\":\"LOGOUT\"}");

        Map<String, Object> audit = await(() -> audit("OIDC_RP_LOGOUT"), a -> a != null);
        assertThat(audit).as("감사 — 누가 어느 서비스의 요청으로 로그아웃했는가").isNotNull();
        assertThat(audit).containsEntry("event_category", "SESSION").containsEntry("actor_type", "USER").containsEntry("actor_id", USER)
                .containsEntry("resource_type", "OIDC_CLIENT").containsEntry("resource_id", SVC).containsEntry("agency_code", SVC)
                .containsEntry("outcome", "SUCCESS");
        assertThat(String.valueOf(audit.get("metadata"))).contains("\"via\"").contains("RP_INITIATED").contains("\"asked\": false");
        assertThat(await(() -> audit("SLO_LOGOUT"), a -> a != null)).as("포털의 로그아웃과 같은 감사도 남는다").isNotNull();

        ResponseEntity<String> again = browser.get(local(logoutUrl));
        assertThat(again.getStatusCode().value()).isEqualTo(410);
        assertThat(location(again)).isNull();
    }

    @Test
    @DisplayName("돌아갈 곳 없이 온 요청은 \"로그아웃되었습니다\" 화면에서 끝난다 — 서비스를 몰라도 세션은 끝난다")
    void withoutAReturnAddressItEndsOnOurPage() {
        FeSession fe = oidcSession(USER);

        ResponseEntity<String> out = new Browser(fe).get(local(register("{\"sid\":\"" + fe.getSid() + "\"}")));

        assertThat(out.getStatusCode().value()).isEqualTo(200);
        assertThat(location(out)).isNull();
        assertThat(out.getBody()).contains("로그아웃되었습니다");
        assertThat(sessions.findById(fe.getFeSessionId())).isEmpty();
    }

    // ── 묻는다 ──────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("ID 토큰 없이 오면 먼저 묻는다: 확인 화면(같은 경로로 form POST · form-action 'self') → \"로그아웃\" → 세션 종료 → 중간 화면이 돌아갈 곳으로 넘긴다")
    void withoutAHintItAsksFirst() throws Exception {
        FeSession fe = oidcSession(USER);
        Browser browser = new Browser(fe);
        String logoutUrl = register("{\"clientId\":\"" + SVC + "\",\"postLogoutRedirectUri\":\"" + AFTER + "\",\"state\":\"s\"}");

        ResponseEntity<String> page = browser.get(local(logoutUrl));

        assertThat(page.getStatusCode().value()).as("body=%s", page.getBody()).isEqualTo(200);
        assertThat(location(page)).isNull();
        assertThat(page.getBody()).contains("로그아웃하시겠습니까?").contains("2e-3 민원 &lt;포털&gt;")
                .contains("<form method=\"post\" action=\"/api/v1/handoff/logout\">");
        assertThat(page.getHeaders().getFirst("Content-Security-Policy")).contains("default-src 'none'").contains("form-action 'self'")
                .contains("frame-ancestors 'none'");
        assertThat(page.getHeaders().getFirst("X-Frame-Options")).isEqualTo("DENY");
        assertThat(page.getHeaders().getCacheControl()).contains("no-store");
        assertThat(sessions.findById(fe.getFeSessionId())).as("묻는 동안에는 아무것도 끝나지 않는다").isPresent();
        assertThat(toldAbout(fe.getSid())).isEmpty();

        ResponseEntity<String> done = browser.postForm(base + "/api/v1/handoff/logout", form("req", hidden(page.getBody())));

        assertThat(done.getStatusCode().value()).as("body=%s", done.getBody()).isEqualTo(200);
        assertThat(location(done)).as("form 제출 뒤에는 302 로 다른 출처에 보내지 않는다").isNull();
        assertThat(metaRefresh(done.getBody())).isEqualTo(AFTER + "&state=s");
        assertThat(sessions.findById(fe.getFeSessionId())).isEmpty();
        assertThat(await(() -> toldAbout(fe.getSid()), l -> !l.isEmpty())).hasSize(1);
        assertThat(String.valueOf(await(() -> audit("OIDC_RP_LOGOUT"), a -> a != null).get("metadata"))).contains("\"asked\": true");

        ResponseEntity<String> twice = browser.postForm(base + "/api/v1/handoff/logout", form("req", hidden(page.getBody())));
        assertThat(twice.getStatusCode().value()).isEqualTo(410);
    }

    @Test
    @DisplayName("다른 세션의 ID 토큰으로 오면 먼저 묻고, 끝나는 것은 이 브라우저의 세션이다 — ID 토큰이 가리킨 세션은 그대로다")
    void anotherSessionsHintAsksAndEndsOnlyThisBrowsersSession() throws Exception {
        FeSession here = oidcSession(USER);
        FeSession elsewhere = oidcSession("qim-2e3-0002");
        Browser browser = new Browser(here);

        ResponseEntity<String> page = browser.get(local(register("{\"clientId\":\"" + SVC + "\",\"sid\":\"" + elsewhere.getSid() + "\"}")));
        assertThat(page.getBody()).contains("로그아웃하시겠습니까?");
        assertThat(sessions.findById(here.getFeSessionId())).isPresent();

        ResponseEntity<String> done = browser.postForm(base + "/api/v1/handoff/logout", form("req", hidden(page.getBody())));

        assertThat(done.getBody()).contains("로그아웃되었습니다");
        assertThat(sessions.findById(here.getFeSessionId())).isEmpty();
        assertThat(sessions.findBySid(elsewhere.getSid())).as("ID 토큰의 세션은 건드리지 않는다").isPresent();
        assertThat(await(() -> toldAbout(here.getSid()), l -> !l.isEmpty())).hasSize(1);
        assertThat(toldAbout(elsewhere.getSid())).isEmpty();
        sessions.expire(elsewhere.getFeSessionId());
    }

    @Test
    @DisplayName("\"취소\" 하면 그대로다 — 세션이 살아 있고 gate 는 듣지 않는다. 그 요청으로는 다시 답할 수 없다")
    void decliningKeepsTheSession() throws Exception {
        FeSession fe = oidcSession(USER);
        Browser browser = new Browser(fe);
        ResponseEntity<String> page = browser.get(local(register("{\"clientId\":\"" + SVC + "\",\"postLogoutRedirectUri\":\"" + AFTER + "\"}")));
        String req = hidden(page.getBody());

        ResponseEntity<String> declined = browser.postForm(base + "/api/v1/handoff/logout", form("req", req, "decline", "1"));

        assertThat(declined.getStatusCode().value()).isEqualTo(200);
        assertThat(declined.getBody()).contains("로그아웃하지 않았습니다").doesNotContain("rp.example.org");
        assertThat(location(declined)).isNull();
        assertThat(declined.getHeaders().getOrEmpty(HttpHeaders.SET_COOKIE)).isEmpty();
        assertThat(sessions.findById(fe.getFeSessionId())).isPresent();
        Thread.sleep(300);
        assertThat(toldAbout(fe.getSid())).isEmpty();
        assertThat(audit("OIDC_RP_LOGOUT")).isNull();

        assertThat(browser.postForm(base + "/api/v1/handoff/logout", form("req", req)).getStatusCode().value()).isEqualTo(410);
        assertThat(sessions.findById(fe.getFeSessionId())).as("만료된 요청으로는 끝나지 않는다").isPresent();
        sessions.expire(fe.getFeSessionId());
    }

    @Test
    @DisplayName("확인 화면을 본 세션의 답만 받는다 — 화면을 거치지 않은 답(남이 얻은 요청으로 꾸민 것)도, 다른 세션의 브라우저가 낸 답도 410 이고 아무 세션도 끝나지 않는다")
    void onlyTheSessionThatWasAskedMayAnswer() throws Exception {
        FeSession victim = oidcSession(USER);
        FeSession other = oidcSession("qim-2e3-0003");
        Browser victimBrowser = new Browser(victim);

        // 공격자가 등록만 해 둔 요청 — 피해자의 브라우저는 확인 화면을 본 적이 없다
        String forged = register("{\"clientId\":\"" + SVC + "\",\"postLogoutRedirectUri\":\"" + AFTER + "\"}");
        String forgedReq = forged.substring(forged.indexOf("req=") + 4);
        ResponseEntity<String> neverAsked = victimBrowser.postForm(base + "/api/v1/handoff/logout", form("req", forgedReq));

        // 확인 화면은 다른 세션이 봤다 — 그 요청으로 피해자의 브라우저가 답한다
        ResponseEntity<String> page = new Browser(other).get(local(register("{\"clientId\":\"" + SVC + "\"}")));
        ResponseEntity<String> askedSomeoneElse = victimBrowser.postForm(base + "/api/v1/handoff/logout", form("req", hidden(page.getBody())));

        for (ResponseEntity<String> refused : List.of(neverAsked, askedSomeoneElse)) {
            assertThat(refused.getStatusCode().value()).as("body=%s", refused.getBody()).isEqualTo(410);
            assertThat(location(refused)).isNull();
        }
        // 다른 사이트가 낸 form 제출에는 브라우저가 세션 쿠키를 싣지 않는다 — 그런 답은 아무것도 끝내지 못하고, 쿠키를 지우는 헤더도 받지 못한다
        String crossSite = register("{\"clientId\":\"" + SVC + "\",\"postLogoutRedirectUri\":\"" + AFTER + "\"}");
        ResponseEntity<String> withoutCookie = new Browser(null).postForm(base + "/api/v1/handoff/logout",
                form("req", crossSite.substring(crossSite.indexOf("req=") + 4)));
        assertThat(withoutCookie.getStatusCode().value()).isEqualTo(200);
        assertThat(withoutCookie.getHeaders().getOrEmpty(HttpHeaders.SET_COOKIE)).isEmpty();
        assertThat(sessions.findById(victim.getFeSessionId())).as("피해자의 세션은 그대로다").isPresent();
        assertThat(sessions.findById(other.getFeSessionId())).isPresent();
        Thread.sleep(300);
        assertThat(toldAbout(victim.getSid())).isEmpty();
        assertThat(audit("OIDC_RP_LOGOUT")).isNull();
        sessions.expire(victim.getFeSessionId());
        sessions.expire(other.getFeSessionId());
    }

    // ── 세션이 없는 브라우저 ────────────────────────────────────────────────────

    @Test
    @DisplayName("쿠키 없이 ID 토큰의 sid 만 들고 오면 아무 세션도 끝나지 않는다 — 새어 나간 ID 토큰으로 남을 로그아웃시킬 수 없다. 돌아갈 곳으로는 보낸다")
    void withoutACookieNothingEnds() throws Exception {
        FeSession victim = oidcSession(USER);
        String body = "{\"clientId\":\"" + SVC + "\",\"sid\":\"" + victim.getSid() + "\",\"postLogoutRedirectUri\":\"" + AFTER + "\"}";

        ResponseEntity<String> noCookie = new Browser(null).get(local(register(body)));
        Browser stale = new Browser(null);
        stale.cookie = FeSessionCookie.NAME + "=" + UUID.randomUUID();
        ResponseEntity<String> staleCookie = stale.get(local(register(body)));

        for (ResponseEntity<String> out : List.of(noCookie, staleCookie)) {
            assertThat(out.getStatusCode().value()).as("body=%s", out.getBody()).isEqualTo(302);
            assertThat(location(out)).isEqualTo(AFTER);
        }
        // 쿠키를 내밀지 않은 요청에는 지우는 헤더를 내지 않는다. 내민(끝난 세션의) 쿠키는 지운다
        assertThat(noCookie.getHeaders().getOrEmpty(HttpHeaders.SET_COOKIE)).isEmpty();
        assertThat(staleCookie.getHeaders().getOrEmpty(HttpHeaders.SET_COOKIE)).anySatisfy(c -> assertThat(c).startsWith(FeSessionCookie.NAME + "=;"));
        assertThat(sessions.findById(victim.getFeSessionId())).as("그 세션은 살아 있다").isPresent();
        assertThat(sessions.findBySid(victim.getSid())).isPresent();
        Thread.sleep(300);
        assertThat(toldAbout(victim.getSid())).isEmpty();
        assertThat(audit("OIDC_RP_LOGOUT")).isNull();
        sessions.expire(victim.getFeSessionId());
    }

    // ── 등록의 검증 ─────────────────────────────────────────────────────────────

    @Test
    @DisplayName("등록: 내부 서명이 없으면 답하지 않는다(422). 돌아갈 곳은 그 서비스의 프로파일과 글자까지 같아야 한다(400) — hub 가 다시 대조한다")
    void registrationValidates() {
        String ok = "{\"clientId\":\"" + SVC + "\",\"postLogoutRedirectUri\":\"" + AFTER + "\"}";
        HttpHeaders unsigned = signed(SIG_SECRET);
        unsigned.remove("X-Internal-Sig");
        assertThat(registerRaw(ok, unsigned).getStatusCode().value()).isEqualTo(422);
        assertThat(registerRaw(ok, signed("another-secret-0123456789abcdef")).getStatusCode().value()).isEqualTo(422);

        Map<String, String> bad = new java.util.LinkedHashMap<>();
        bad.put("등록되지 않은 주소", "{\"clientId\":\"" + SVC + "\",\"postLogoutRedirectUri\":\"https://evil.example/after\"}");
        bad.put("매개변수를 더했다", "{\"clientId\":\"" + SVC + "\",\"postLogoutRedirectUri\":\"" + AFTER + "&next=x\"}");
        bad.put("다른 서비스에 등록된 주소", "{\"clientId\":\"" + OTHER_SVC + "\",\"postLogoutRedirectUri\":\"" + AFTER + "\"}");
        bad.put("꺼진 서비스", "{\"clientId\":\"" + OFF_SVC + "\",\"postLogoutRedirectUri\":\"https://off.example.org/bye\"}");
        bad.put("Handoff 서비스는 client 가 아니다", "{\"clientId\":\"" + HANDOFF_SVC + "\",\"postLogoutRedirectUri\":\"https://agency.example.org/cb\"}");
        bad.put("서비스를 모른다", "{\"postLogoutRedirectUri\":\"" + AFTER + "\"}");
        bad.put("sid 의 꼴", "{\"clientId\":\"" + SVC + "\",\"sid\":\"x' OR '1'='1\"}");
        bad.put("state 가 길다", "{\"clientId\":\"" + SVC + "\",\"postLogoutRedirectUri\":\"" + AFTER + "\",\"state\":\"" + "s".repeat(513) + "\"}");
        bad.forEach((why, body) -> {
            ResponseEntity<String> res = registerRaw(body, signed(SIG_SECRET));
            assertThat(res.getStatusCode().value()).as(why).isEqualTo(400);
            assertThat(res.getBody()).as(why).isNullOrEmpty();
        });

        // 돌아갈 곳이 없으면 누구든 청할 수 있다 — 로그아웃은 된다
        for (String body : List.of("{}", "{\"clientId\":\"" + OFF_SVC + "\"}", "{\"clientId\":\"IT_2E3_NOPE\",\"sid\":\"sid-0123456789abcdef\"}", ok)) {
            ResponseEntity<String> res = registerRaw(body, signed(SIG_SECRET));
            assertThat(res.getStatusCode().value()).as(body).isEqualTo(200);
            assertThat(res.getHeaders().getCacheControl()).isEqualTo("no-store");
        }
    }

    @Test
    @DisplayName("모르는 요청으로는 프런트가 열리지 않는다(410) — 세션이 있어도 그대로다. req 없이 오면 400")
    void unknownRequestsOpenNothing() {
        FeSession fe = oidcSession(USER);
        Browser browser = new Browser(fe);

        assertThat(browser.get(base + "/api/v1/handoff/logout?req=00000000000000000000000000000000").getStatusCode().value()).isEqualTo(410);
        assertThat(browser.postForm(base + "/api/v1/handoff/logout", form("req", "00000000000000000000000000000000")).getStatusCode().value()).isEqualTo(410);
        assertThat(browser.get(base + "/api/v1/handoff/logout").getStatusCode().value()).isEqualTo(400);

        assertThat(sessions.findById(fe.getFeSessionId())).isPresent();
        sessions.expire(fe.getFeSessionId());
    }

    // ── 도우미 ──────────────────────────────────────────────────────────────────

    /** 쿠키를 들고 다니는 브라우저 — 리다이렉트는 따라가지 않는다 */
    private final class Browser {
        String cookie;

        Browser(FeSession session) {
            if (session != null) cookie = FeSessionCookie.NAME + "=" + session.getFeSessionId();
        }

        ResponseEntity<String> get(String url) {
            HttpHeaders h = new HttpHeaders();
            if (cookie != null) h.add(HttpHeaders.COOKIE, cookie);
            return http.exchange(URI.create(url), HttpMethod.GET, new HttpEntity<>(h), String.class);
        }

        ResponseEntity<String> postForm(String url, MultiValueMap<String, String> form) {
            HttpHeaders h = new HttpHeaders();
            h.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
            if (cookie != null) h.add(HttpHeaders.COOKIE, cookie);
            return http.exchange(URI.create(url), HttpMethod.POST, new HttpEntity<>(form, h), String.class);
        }
    }

    private String register(String body) {
        ResponseEntity<String> res = registerRaw(body, signed(SIG_SECRET));
        assertThat(res.getStatusCode().value()).as("등록 body=%s", res.getBody()).isEqualTo(200);
        return om.readTree(res.getBody()).path("logoutUrl").asString();
    }

    private ResponseEntity<String> registerRaw(String body, HttpHeaders headers) {
        return http.exchange(base + "/api/internal/v1/oidc/logout-requests", HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
    }

    /** gate 와 같은 규격의 내부 서명 — HMAC("{cid}:{epoch}") */
    private static HttpHeaders signed(String secret) {
        String cid = UUID.randomUUID().toString();
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        h.set("X-Correlation-Id", cid);
        h.set("X-Internal-Caller", "idem-gate");
        h.set("X-Internal-Sig", CryptoProviders.current().hmacSha256Hex(secret.getBytes(StandardCharsets.UTF_8),
                cid + ":" + (System.currentTimeMillis() / 1000L)));
        return h;
    }

    private List<LoggedRequest> toldAbout(String sid) {
        return wireMockServer.findAll(postRequestedFor(urlEqualTo(GATE_SESSION_END)).withRequestBody(matchingJsonPath("$.sid", equalTo(sid))));
    }

    /** 이 사용자의 감사 한 줄(가장 최근) — 없으면 null. 감사는 비동기로 남는다 */
    private Map<String, Object> audit(String action) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT event_category, event_action, actor_type, actor_id, resource_type, resource_id, "
                + "agency_code, outcome, metadata::text AS metadata FROM idem_hub.audit_log WHERE actor_id = ? AND event_action = ? "
                + "ORDER BY occurred_at DESC LIMIT 1", USER, action);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private static <T> T await(Supplier<T> probe, Predicate<T> done) throws InterruptedException {
        T last = probe.get();
        for (int i = 0; i < 100 && !done.test(last); i++) {
            Thread.sleep(100);
            last = probe.get();
        }
        return last;
    }

    /** hub 의 공개 주소 → 이 테스트 서버 */
    private String local(String url) {
        assertThat(url).as("hub 의 공개 주소여야 한다").startsWith(PUBLIC_URL);
        return base + url.substring(PUBLIC_URL.length());
    }

    private static String location(ResponseEntity<?> res) {
        return res.getHeaders().getFirst(HttpHeaders.LOCATION);
    }

    /** 중간 화면의 {@code <meta http-equiv="refresh" content="0;url=…">} — 브라우저가 따라갈 주소 */
    private static String metaRefresh(String html) {
        String marker = "http-equiv=\"refresh\" content=\"0;url=";
        int i = html.indexOf(marker);
        assertThat(i).as("중간 화면의 meta refresh — %s", html).isPositive();
        return html.substring(i + marker.length(), html.indexOf('"', i + marker.length())).replace("&amp;", "&");
    }

    private static String hidden(String html) {
        String marker = "name=\"req\" value=\"";
        int i = html.indexOf(marker);
        assertThat(i).as("확인 화면의 req 숨은 입력 — %s", html).isPositive();
        return html.substring(i + marker.length(), html.indexOf('"', i + marker.length()));
    }

    private static MultiValueMap<String, String> form(String... pairs) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        for (int i = 0; i < pairs.length; i += 2) form.add(pairs[i], pairs[i + 1]);
        return form;
    }

    /** 리다이렉트를 따라가지 않고 4xx · 5xx 도 응답으로 받는다 — 브라우저의 홉을 하나씩 본다 */
    private static RestTemplate noRedirect() {
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory() {
            @Override
            protected void prepareConnection(HttpURLConnection connection, String httpMethod) throws java.io.IOException {
                super.prepareConnection(connection, httpMethod);
                connection.setInstanceFollowRedirects(false);
            }
        };
        f.setConnectTimeout(5_000);
        f.setReadTimeout(30_000);
        RestTemplate t = new RestTemplate(f);
        t.setErrorHandler(new DefaultResponseErrorHandler() {
            @Override
            public boolean hasError(ClientHttpResponse response) {
                return false;
            }
        });
        return t;
    }
}
