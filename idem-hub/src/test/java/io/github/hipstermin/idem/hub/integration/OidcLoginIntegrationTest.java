package io.github.hipstermin.idem.hub.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.client.WireMock;
import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import io.github.hipstermin.idem.hub.domain.IntegrationType;
import io.github.hipstermin.idem.hub.fe.session.FeSessionCookie;
import io.github.hipstermin.idem.hub.fe.session.FeSessionService;
import io.github.hipstermin.idem.hub.infrastructure.jpa.entity.AgencyMetaJpaEntity;
import io.github.hipstermin.idem.hub.infrastructure.jpa.repository.AgencyMetaJpaRepository;
import io.github.hipstermin.idem.hub.login.HandoffLoginRequest;
import io.github.hipstermin.idem.hub.login.HandoffLoginRequestStore;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 2.0 PR-2.0-2d-2: 표준 OIDC 로그인의 hub 쪽 끝-끝 — 실제 hub(PostgreSQL · Redis) + Mock 본인인증 플러그인 + registry(WireMock).
 * gate 는 이 테스트다: 내부 서명으로 로그인 요청을 등록하고, 브라우저처럼 한 홉씩 가고(리다이렉트를 따라가지 않는다), 콜백에 실려 온
 * 1회용 코드를 결과와 바꾸고, 재판정을 묻는다.
 */
@DisplayName("2.0 — 표준 OIDC 로그인 위임(hub 쪽): 요청 등록 → 로그인 프런트 → 1회용 결과 코드 → 재판정 통합 테스트")
class OidcLoginIntegrationTest extends IntegrationTestBase {

    /** hub 가 브라우저를 되돌릴 자기 주소 — 기동할 때 고정되므로 자리표시자를 두고 홉마다 테스트 서버의 주소로 바꿔 끼운다 */
    private static final String PUBLIC_URL = "http://hub.public.test";
    private static final String GATE = "https://sso.example.org";
    private static final String CALLBACK = GATE + "/oidc/login/callback";
    private static final String SIG_SECRET = "integration-test-internal-sig-secret";
    private static final String SVC = "IT_2D2_OIDC";
    private static final String HANDOFF_SVC = "IT_2D2_HANDOFF";
    private static final String HANDOFF_CB = "https://agency.example.org/cb";
    private static final String USER = "qim-2d2-0001";
    private static final String OTHER_USER = "qim-2d2-0002";

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("idem.plugins.mock-auth.enabled", () -> "true");
        registry.add("idem.hub.public-url", () -> PUBLIC_URL);
        registry.add("idem.hub.oidc.issuer", () -> GATE);
        registry.add("idem.hub.gate.internal-sig-secret", () -> SIG_SECRET);
        // 출처 검사(CORS 매핑)는 테스트 프로파일에서 꺼져 있다 — 설치본처럼 켠다(2.0 fix-8 의 출처 테스트). Origin 을 싣지 않는 요청에는 걸리지 않는다
        registry.add("idem.hub.cors.enabled", () -> "true");
        // 로그인 프런트에는 IP 당 한도(초당 20 · 분당 100 · 하루 1,000)가 걸려 있다. 이 테스트는 한 주소에서 로그인을 수십 번 잇달아 한다 —
        // 빠르게 돌면 한도에 닿아 429 가 섞인다(테스트가 보려는 것이 아니다). 한도는 켜 둔 채 닿지 않을 만큼 올린다.
        registry.add("idem.hub.auth.rate-limit.tps", () -> "100000");
        registry.add("idem.hub.auth.rate-limit.per-minute", () -> "100000");
        registry.add("idem.hub.auth.rate-limit.daily", () -> "1000000");
    }

    @LocalServerPort int port;
    @Autowired AgencyMetaJpaRepository agencies;
    @Autowired FeSessionService feSessionService;
    @Autowired HandoffLoginRequestStore loginRequests;
    @Autowired StringRedisTemplate stringRedis;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper om;

    private final RestTemplate http = noRedirect();
    private String base;

    @BeforeEach
    void setUp() {
        base = "http://localhost:" + port;
        wireMockServer.resetAll();
        WireMock.configureFor("localhost", wireMockServer.port());
        registryKnows(USER);
        for (String code : List.of(SVC, HANDOFF_SVC)) {
            jdbc.update("DELETE FROM idem_hub.agency_meta_history WHERE agency_code = ?", code);
            agencies.findById(code).ifPresent(agencies::delete);
        }
        jdbc.update("DELETE FROM idem_hub.audit_log WHERE agency_code = ?", SVC);
        service("L1", true, "");
        agencies.save(AgencyMetaJpaEntity.builder()
                .agencyCode(HANDOFF_SVC).officialName("2d-2 Handoff 기관").minAuthLevel("L1").policyVersion("1.0")
                .callbackWhitelist("[\"" + HANDOFF_CB + "\"]").integrationType(IntegrationType.DIRECT).active(true).build());
    }

    /** registry(WireMock): 인증한 사람은 {@code user} 로 확정되고, 서비스별 가명은 {@code di-<user>} 다 */
    private void registryKnows(String user) {
        stubFor(get(urlPathMatching("/api/v1/users/.*")).willReturn(json(200, "{\"status\":\"ACTIVE\"}")));
        stubFor(post(urlPathEqualTo("/api/v1/internal/users/register-subject"))
                .willReturn(json(201, "{\"qimUserId\":\"" + user + "\",\"status\":\"ACTIVE\",\"isNew\":false}")));
        stubFor(get(urlPathEqualTo("/api/v1/internal/users/" + user))
                .willReturn(json(200, "{\"qimUserId\":\"" + user + "\",\"status\":\"ACTIVE\",\"nameMasked\":\"홍*동\",\"subjectScheme\":\"EXTERNAL_SUB\"}")));
        stubFor(get(urlPathEqualTo("/api/v1/internal/users/" + user + "/di"))
                .willReturn(json(200, "{\"qimUserId\":\"" + user + "\",\"agencyCode\":\"" + SVC + "\",\"di\":\"di-" + user + "\",\"isNew\":false,\"scheme\":\"PAIRWISE_HMAC\"}")));
    }

    /** 표준 OIDC 서비스(= client). {@code extraProfile} 은 프로파일 JSON 에 더할 블록(앞에 쉼표) */
    private void service(String minAuthLevel, boolean active, String extraProfile) {
        agencies.save(AgencyMetaJpaEntity.builder()
                .agencyCode(SVC).officialName("2d-2 OIDC 기관").minAuthLevel(minAuthLevel).policyVersion("1.0")
                .integrationType(IntegrationType.OIDC_RP).active(active)
                .profile("{\"schemaVersion\":1,\"service\":{\"code\":\"" + SVC + "\",\"name\":\"2d-2 OIDC 기관\"},"
                        + "\"protocol\":{\"type\":\"OIDC_RP\",\"oidc\":{\"redirectUris\":[\"https://rp.example.org/cb\"]}},"
                        + "\"policy\":{\"minAuthLevel\":\"" + minAuthLevel + "\"}" + extraProfile + "}")
                .build());
    }

    // ── 로그인 → 결과 → SSO ──────────────────────────────────────────────────────

    @Test
    @DisplayName("로그인: 등록 → 진입 → 인증(MOCK) → gate 콜백(tx · 1회용 코드) → 결과 한 번만. 두 번째 서비스 요청은 화면 없이(SSO) 같은 세션이다")
    void loginThenSso() throws Exception {
        Browser browser = new Browser();
        String tx = tx();

        String loginUrl = register(tx, "[]", null, "[]");
        assertThat(loginUrl).startsWith(PUBLIC_URL + "/api/v1/handoff/login/oidc?req=");
        assertThat(loginUrl).as("주소에는 요청의 id 뿐이다").doesNotContain(tx).doesNotContain(SVC).doesNotContain("sso.example.org");

        // ①′ 진입 → 인증 수단이 하나(MOCK)라 바로 시작 → …/continue?req=&mockTxId=
        ResponseEntity<String> entry = browser.get(local(loginUrl));
        assertThat(entry.getStatusCode().value()).as("body=%s", entry.getBody()).isEqualTo(302);
        String toContinue = location(entry);
        assertThat(toContinue).startsWith(PUBLIC_URL + "/api/v1/handoff/login/continue?req=").contains("mockTxId=mock-");

        // ③ 복귀 → 세션 + 쿠키 → 정책 → ④′ gate 콜백
        ResponseEntity<String> back = browser.get(local(toContinue));
        assertThat(back.getStatusCode().value()).as("body=%s", back.getBody()).isEqualTo(302);
        Map<String, String> q = callbackQuery(location(back));
        assertThat(q).containsOnlyKeys("tx", "code");
        assertThat(q.get("tx")).isEqualTo(tx);
        assertThat(browser.cookie).as("FE 세션 쿠키").startsWith(FeSessionCookie.NAME + "=");

        // gate 가 코드를 결과와 바꾼다 — 한 번만
        ResponseEntity<String> first = exchange(tx, q.get("code"));
        assertThat(first.getStatusCode().value()).as(first.getBody()).isEqualTo(200);
        assertThat(first.getHeaders().getCacheControl()).isEqualTo("no-store");
        JsonNode result = om.readTree(first.getBody());
        assertThat(result.propertyNames()).as("성공이면 login 뿐이다").containsExactly("login");
        JsonNode login = result.path("login");
        assertThat(login.propertyNames()).containsExactlyInAnyOrder("userId", "subject", "serviceCode", "authLevel", "providerCode", "authTime", "sid");
        assertThat(login.path("userId").asString()).isEqualTo(USER);
        assertThat(login.path("subject").asString()).as("sub 는 서비스별 가명이다").isEqualTo("di-" + USER);
        assertThat(login.path("serviceCode").asString()).isEqualTo(SVC);
        assertThat(login.path("authLevel").asString()).isEqualTo("L1");
        assertThat(login.path("providerCode").asString()).isEqualTo("MOCK");
        Instant authTime = Instant.parse(login.path("authTime").asString());
        assertThat(authTime).isBetween(Instant.now().minusSeconds(60), Instant.now());
        String sid = login.path("sid").asString();
        assertThat(sid).isNotBlank();
        assertThat(browser.cookie).as("sid 는 세션 쿠키의 값이 아니다").doesNotContain(sid);

        ResponseEntity<String> second = exchange(tx, q.get("code"));
        assertThat(second.getStatusCode().value()).as("코드는 한 번만").isEqualTo(404);
        assertThat(second.getBody()).isNull();

        // SSO: 같은 브라우저의 다음 요청은 인증 수단을 거치지 않는다 — 같은 세션, 같은 인증 시각
        String tx2 = tx();
        ResponseEntity<String> sso = browser.get(local(register(tx2, "[]", null, "[]")));
        assertThat(sso.getStatusCode().value()).as("body=%s", sso.getBody()).isEqualTo(302);
        assertThat(location(sso)).as("화면 없이 바로 gate 로").startsWith(CALLBACK + "?tx=" + tx2 + "&code=");
        JsonNode again = om.readTree(exchange(tx2, callbackQuery(location(sso)).get("code")).getBody()).path("login");
        assertThat(again.path("sid").asString()).isEqualTo(sid);
        assertThat(Instant.parse(again.path("authTime").asString())).isEqualTo(authTime);

        // 이 세션의 sid 가 gate 로 나갔다는 표시가 생긴다(세션 값과 따로) — 세션이 끝나면 gate 에 알릴 세션이다(2e-1)
        String feSessionId = feSessionService.findBySid(sid).orElseThrow().getFeSessionId();
        assertThat(stringRedis.hasKey("idem:fe:oidc:" + feSessionId)).isTrue();

        assertThat(auditCount("OIDC_LOGIN_APPROVED", USER)).as("감사: 로그인 두 번").isEqualTo(2);
    }

    @Test
    @DisplayName("재인증: prompt=login 과 max_age=0 은 세션이 있어도 다시 인증시킨다 — 같은 사람이면 세션은 이어지고(sid 그대로) 인증 시각만 새로워진다")
    void promptLoginReauthenticatesAndKeepsTheSession() throws Exception {
        Browser browser = new Browser();
        JsonNode first = login(browser, "[]", null, "[]");
        String cookie = browser.cookie;

        // max_age 가 넉넉하면 화면 없이
        String txAge = tx();
        assertThat(location(browser.get(local(register(txAge, "[]", 3600L, "[]"))))).startsWith(CALLBACK + "?tx=" + txAge);

        for (String[] condition : new String[][] {{"[\"login\"]", null}, {"[]", "0"}, {"[\"select_account\"]", null}}) {
            Thread.sleep(5);
            String tx = tx();
            ResponseEntity<String> entry = browser.get(local(register(tx, condition[0], condition[1] == null ? null : Long.valueOf(condition[1]), "[]")));
            assertThat(location(entry)).as("조건 %s·%s: 세션이 있어도 인증 수단으로", condition[0], condition[1])
                    .startsWith(PUBLIC_URL + "/api/v1/handoff/login/continue?req=");
            ResponseEntity<String> back = browser.get(local(location(entry)));
            JsonNode again = om.readTree(exchange(tx, callbackQuery(location(back)).get("code")).getBody()).path("login");
            assertThat(again.path("sid").asString()).as("같은 사람 — 세션은 이어진다").isEqualTo(first.path("sid").asString());
            assertThat(Instant.parse(again.path("authTime").asString())).as("인증 시각은 새로워진다")
                    .isAfter(Instant.parse(first.path("authTime").asString()));
            assertThat(browser.cookie).as("새 쿠키가 없다").isEqualTo(cookie);
            first = again;
        }
    }

    @Test
    @DisplayName("재인증: 다른 사람이 인증하면 앞 사람의 세션을 끝내고 새 세션을 만든다 — 앞 세션의 토큰은 재판정에서 끝난다")
    void anotherUserReplacesTheSession() throws Exception {
        Browser browser = new Browser();
        JsonNode first = login(browser, "[]", null, "[]");
        String firstCookie = browser.cookie;

        registryKnows(OTHER_USER);        // 이제 MOCK 으로 인증하는 사람은 다른 사람이다
        JsonNode second = login(browser, "[\"login\"]", null, "[]");

        assertThat(second.path("userId").asString()).isEqualTo(OTHER_USER);
        assertThat(second.path("subject").asString()).isEqualTo("di-" + OTHER_USER);
        assertThat(second.path("sid").asString()).isNotEqualTo(first.path("sid").asString());
        assertThat(browser.cookie).as("새 세션의 쿠키").isNotEqualTo(firstCookie);
        assertThat(access(USER, first.path("sid").asString(), false).path("allowed").asBoolean()).as("앞 사람의 세션은 끝났다").isFalse();
        assertThat(access(OTHER_USER, second.path("sid").asString(), false).path("allowed").asBoolean()).isTrue();
    }

    // ── prompt=none ─────────────────────────────────────────────────────────────

    @Test
    @DisplayName("prompt=none: 세션이 없으면 화면 없이 login_required, 세션이 있으면 성공, 수준이 모자라면 interaction_required — 전부 코드로 돌아온다")
    void promptNone() throws Exception {
        Browser browser = new Browser();
        String tx = tx();
        ResponseEntity<String> silent = browser.get(local(register(tx, "[\"none\"]", null, "[]")));
        assertThat(silent.getStatusCode().value()).isEqualTo(302);
        assertThat(location(silent)).as("인증 수단으로 가지 않는다").startsWith(CALLBACK + "?tx=" + tx + "&code=");
        JsonNode refused = om.readTree(exchange(tx, callbackQuery(location(silent)).get("code")).getBody());
        assertThat(refused.propertyNames()).as("거절이면 error 뿐이다(설명은 있을 때만)").containsExactly("error");
        assertThat(refused.path("error").asString()).isEqualTo("login_required");
        assertThat(browser.cookie).as("세션은 만들어지지 않았다").isNull();

        login(browser, "[]", null, "[]");
        String tx2 = tx();
        ResponseEntity<String> ok = browser.get(local(register(tx2, "[\"none\"]", null, "[]")));
        assertThat(om.readTree(exchange(tx2, callbackQuery(location(ok)).get("code")).getBody()).has("login")).isTrue();

        String tx3 = tx();
        ResponseEntity<String> stepUp = browser.get(local(register(tx3, "[\"none\"]", null, "[\"L3\"]")));
        assertThat(om.readTree(exchange(tx3, callbackQuery(location(stepUp)).get("code")).getBody()).path("error").asString())
                .as("MOCK 은 L1 이다 — L3 을 청하면 화면이 필요하다").isEqualTo("interaction_required");
    }

    // ── 정책 ────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("정책 거부: 코드는 나가지만 결과는 access_denied 다 — 설명의 첫 낱말이 Idem 오류 코드이고 로그인 사실은 실리지 않는다")
    void policyDenial() throws Exception {
        service("L3", true, "");          // MOCK 은 L1 — 인증 수준 규칙이 거부한다
        Browser browser = new Browser();
        String tx = tx();
        ResponseEntity<String> entry = browser.get(local(register(tx, "[]", null, "[]")));
        ResponseEntity<String> back = browser.get(local(location(entry)));
        assertThat(location(back)).startsWith(CALLBACK + "?tx=" + tx + "&code=");

        JsonNode result = om.readTree(exchange(tx, callbackQuery(location(back)).get("code")).getBody());

        assertThat(result.has("login")).isFalse();
        assertThat(result.path("error").asString()).isEqualTo("access_denied");
        assertThat(result.path("errorDescription").asString()).matches("^E-HUB-\\d{3} .+");
        assertThat(auditCount("OIDC_LOGIN_DENIED", USER)).isEqualTo(1);
        assertThat(auditCount("OIDC_LOGIN_APPROVED", USER)).isZero();
    }

    // ── 동의 ────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("동의: 필수 미동의면 동의 화면(CSP form-action 은 'self' 뿐) → 제출하면 중간 화면이 gate 로 넘긴다(302 가 아니다) · 거부는 access_denied(E-HUB-125) · prompt=none 은 consent_required")
    void consent() throws Exception {
        service("L1", true, ",\"consent\":{\"enabled\":true}");
        stubFor(get(urlPathEqualTo("/api/v1/internal/users/" + USER + "/consents/missing")).willReturn(json(200,
                "[{\"versionId\":\"v-terms\",\"consentType\":\"TERMS_OF_SERVICE\",\"status\":\"ACTIVE\",\"versionTag\":\"2026-12\",\"title\":\"이용약관\",\"required\":true}]")));
        stubFor(post(urlPathEqualTo("/api/v1/internal/users/" + USER + "/consents"))
                .willReturn(json(200, "{\"qimUserId\":\"" + USER + "\",\"consentType\":\"TERMS_OF_SERVICE\",\"agreed\":true}")));
        Browser browser = new Browser();

        // 동의 화면
        String tx = tx();
        ResponseEntity<String> page = browser.get(local(location(browser.get(local(register(tx, "[]", null, "[]"))))));
        assertThat(page.getStatusCode().value()).as("body=%s", page.getBody()).isEqualTo(200);
        assertThat(page.getBody()).contains("name=\"agree\" value=\"v-terms\"");
        assertThat(page.getHeaders().getFirst("Content-Security-Policy"))
                .as("표준 OIDC 는 form-action 에 gate 나 RP 의 출처를 더하지 않는다 — 중간 화면으로 사슬을 끊는다")
                .contains("form-action 'self';").doesNotContain("sso.example.org").doesNotContain("rp.example.org");

        // 동의 → 중간 화면(200) → gate 콜백
        ResponseEntity<String> agreed = browser.postForm(base + "/api/v1/handoff/login/consent", form("req", hidden(page.getBody()), "agree", "v-terms"));
        assertThat(agreed.getStatusCode().value()).as("body=%s", agreed.getBody()).isEqualTo(200);
        assertThat(location(agreed)).as("form 제출에 302 로 답하지 않는다").isNull();
        String next = metaRefresh(agreed.getBody());
        assertThat(next).startsWith(CALLBACK + "?tx=" + tx + "&code=");
        assertThat(agreed.getBody()).doesNotContain("<script");
        assertThat(om.readTree(exchange(tx, callbackQuery(next).get("code")).getBody()).has("login")).isTrue();

        // 거부 (registry 스텁은 여전히 미동의)
        String tx2 = tx();
        ResponseEntity<String> page2 = browser.get(local(register(tx2, "[]", null, "[]")));
        assertThat(page2.getStatusCode().value()).as("세션이 있으니 바로 동의 화면").isEqualTo(200);
        ResponseEntity<String> declined = browser.postForm(base + "/api/v1/handoff/login/consent", form("req", hidden(page2.getBody()), "decline", "1"));
        assertThat(declined.getStatusCode().value()).isEqualTo(200);
        JsonNode refusal = om.readTree(exchange(tx2, callbackQuery(metaRefresh(declined.getBody())).get("code")).getBody());
        assertThat(refusal.path("error").asString()).isEqualTo("access_denied");
        assertThat(refusal.path("errorDescription").asString()).startsWith("E-HUB-125 ");

        // prompt=none 은 동의 화면을 보일 수 없다
        String tx3 = tx();
        ResponseEntity<String> silent = browser.get(local(register(tx3, "[\"none\"]", null, "[]")));
        assertThat(silent.getStatusCode().value()).isEqualTo(302);
        assertThat(om.readTree(exchange(tx3, callbackQuery(location(silent)).get("code")).getBody()).path("error").asString()).isEqualTo("consent_required");
    }

    // ── 재판정 ──────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("재판정: 세션이 살아 있으면 허용 + userinfo 값, 세션이 끝나면 거부(E-HUB-107) — 다른 사람의 것 · 모르는 sid · 꺼진 서비스도 거부")
    void recheck() throws Exception {
        Browser browser = new Browser();
        JsonNode login = login(browser, "[]", null, "[]");
        String sid = login.path("sid").asString();

        JsonNode allowed = access(USER, sid, false);
        assertThat(allowed.propertyNames()).containsExactlyInAnyOrder("allowed", "claims");
        assertThat(allowed.path("allowed").asBoolean()).isTrue();
        JsonNode claims = allowed.path("claims");
        assertThat(claims.path("idem_service").asString()).isEqualTo(SVC);
        assertThat(claims.path("idem_state").asString()).isEqualTo("APPROVED");
        assertThat(claims.path("idem_subject").asString()).isEqualTo("di-" + USER);
        assertThat(claims.path("idem_subject_scheme").asString()).isEqualTo("PAIRWISE_HMAC");
        assertThat(claims.path("idem_user_id").asString()).isEqualTo(USER);
        assertThat(claims.path("idem_roles").isArray()).isTrue();

        JsonNode wrongUser = access(OTHER_USER, sid, false);
        assertThat(wrongUser.propertyNames()).containsExactlyInAnyOrder("allowed", "denyCode", "temporary");
        assertThat(wrongUser.path("allowed").asBoolean()).isFalse();
        assertThat(wrongUser.path("denyCode").asString()).isEqualTo("E-HUB-107");
        assertThat(wrongUser.path("temporary").asBoolean()).isFalse();
        assertThat(access(USER, "no-such-sid", false).path("denyCode").asString()).isEqualTo("E-HUB-107");

        service("L1", false, "");         // 서비스를 껐다
        JsonNode off = access(USER, sid, false);
        assertThat(off.path("allowed").asBoolean()).isFalse();
        assertThat(off.path("denyCode").asString()).isEqualTo("E-AGENCY-301");
        service("L1", true, "");

        feSessionService.expire(browser.cookie.substring(FeSessionCookie.NAME.length() + 1));      // 로그아웃
        JsonNode ended = access(USER, sid, true);
        assertThat(ended.path("allowed").asBoolean()).as("세션이 끝나면 토큰도 끝난다").isFalse();
        assertThat(ended.path("denyCode").asString()).isEqualTo("E-HUB-107");
    }

    @Test
    @DisplayName("재판정: refresh(touch)는 세션의 유휴 시간을 미루고, userinfo 는 미루지 않는다")
    void recheckTouchSlidesTheIdleTimeout() throws Exception {
        Browser browser = new Browser();
        String sid = login(browser, "[]", null, "[]").path("sid").asString();
        String key = "idem:fe:session:" + browser.cookie.substring(FeSessionCookie.NAME.length() + 1);
        stringRedis.expire(key, Duration.ofSeconds(90));        // 유휴 시간이 거의 다 됐다

        assertThat(access(USER, sid, false).path("allowed").asBoolean()).isTrue();
        assertThat(stringRedis.getExpire(key)).as("userinfo 는 활동이 아니다").isLessThanOrEqualTo(90);

        assertThat(access(USER, sid, true).path("allowed").asBoolean()).isTrue();
        assertThat(stringRedis.getExpire(key)).as("refresh 는 활동이다").isGreaterThan(600);
    }

    // ── 코드 · 서명 · 등록의 거절 ────────────────────────────────────────────────

    @Test
    @DisplayName("코드는 그 왕복(tx)의 것이어야 한다 — 다른 tx 와 내면 404 이고, 그 코드는 진짜 tx 로도 더는 쓸 수 없다")
    void codeIsBoundToItsTx() throws Exception {
        Browser browser = new Browser();
        String tx = tx();
        ResponseEntity<String> back = browser.get(local(location(browser.get(local(register(tx, "[]", null, "[]"))))));
        String code = callbackQuery(location(back)).get("code");

        assertThat(exchange(tx(), code).getStatusCode().value()).isEqualTo(404);
        assertThat(exchange(tx, code).getStatusCode().value()).as("끼워 넣어 본 코드는 버려졌다").isEqualTo(404);
        assertThat(exchange(tx, "no-such-code").getStatusCode().value()).isEqualTo(404);
    }

    @Test
    @DisplayName("내부 API 셋 모두 내부 서명이 없으면 답하지 않는다(422) — 로그인 요청도 만들어지지 않는다")
    void internalApisRequireTheSignature() {
        HttpHeaders unsigned = new HttpHeaders();
        unsigned.setContentType(MediaType.APPLICATION_JSON);
        unsigned.set("X-Correlation-Id", UUID.randomUUID().toString());
        HttpHeaders wrongKey = signed("another-internal-secret-of-32-chars!!");
        Map<String, String> calls = new LinkedHashMap<>();
        calls.put("/api/internal/v1/oidc/login-requests", "{\"tx\":\"" + tx() + "\",\"clientId\":\"" + SVC + "\"}");
        calls.put("/api/internal/v1/oidc/login-results", "{\"tx\":\"" + tx() + "\",\"code\":\"whatever\"}");
        calls.put("/api/internal/v1/oidc/access", "{\"clientId\":\"" + SVC + "\",\"userId\":\"" + USER + "\",\"sid\":\"whatever\"}");

        for (HttpHeaders headers : List.of(unsigned, wrongKey)) {
            for (Map.Entry<String, String> call : calls.entrySet()) {
                ResponseEntity<String> res = http.exchange(base + call.getKey(), HttpMethod.POST, new HttpEntity<>(call.getValue(), headers), String.class);
                assertThat(res.getStatusCode().value()).as("%s body=%s", call.getKey(), res.getBody()).isEqualTo(422);
                assertThat(res.getBody()).contains("E-IDP-403").doesNotContain("loginUrl").doesNotContain("allowed");
            }
        }
    }

    @Test
    @DisplayName("등록의 거절: 없는 client · Handoff 서비스 · 꺼진 서비스는 404, 꼴이 틀린 요청은 400")
    void registrationRejects() {
        assertThat(registerRaw("{\"tx\":\"" + tx() + "\",\"clientId\":\"IT_2D2_NOPE\"}").getStatusCode().value()).isEqualTo(404);
        assertThat(registerRaw("{\"tx\":\"" + tx() + "\",\"clientId\":\"" + HANDOFF_SVC + "\"}").getStatusCode().value()).isEqualTo(404);
        service("L1", false, "");
        assertThat(registerRaw("{\"tx\":\"" + tx() + "\",\"clientId\":\"" + SVC + "\"}").getStatusCode().value()).isEqualTo(404);
        service("L1", true, "");

        assertThat(registerRaw("{\"tx\":\"short\",\"clientId\":\"" + SVC + "\"}").getStatusCode().value()).isEqualTo(400);
        assertThat(registerRaw("{\"clientId\":\"" + SVC + "\"}").getStatusCode().value()).as("tx 없음").isEqualTo(400);
        assertThat(registerRaw("{\"tx\":\"" + tx() + "\",\"clientId\":\"" + SVC + "\",\"prompt\":[\"none\",\"login\"]}").getStatusCode().value()).isEqualTo(400);
        assertThat(registerRaw("{\"tx\":\"" + tx() + "\",\"clientId\":\"" + SVC + "\",\"prompt\":[\"whatever\"]}").getStatusCode().value()).isEqualTo(400);
        assertThat(registerRaw("{\"tx\":\"" + tx() + "\",\"clientId\":\"" + SVC + "\",\"maxAge\":-1}").getStatusCode().value()).isEqualTo(400);
    }

    // ── Handoff 와의 경계 ────────────────────────────────────────────────────────

    @Test
    @DisplayName("Handoff 진입으로 만든 요청의 id 로는 OIDC 문이 열리지 않고, OIDC 요청에는 브로커 인증 수단을 쓸 수 없다")
    void doorsAreSeparate() {
        HandoffLoginRequest handoff = HandoffLoginRequest.builder().requestId(HandoffLoginRequestStore.newRequestId()).agencyCode(HANDOFF_SVC)
                .callbackUrl(HANDOFF_CB).requestedLevel("L1").correlationId(UUID.randomUUID().toString()).createdAt(Instant.now()).build();
        loginRequests.save(handoff);
        ResponseEntity<String> wrongDoor = http.getForEntity(URI.create(base + "/api/v1/handoff/login/oidc?req=" + handoff.requestId()), String.class);
        assertThat(wrongDoor.getStatusCode().value()).isEqualTo(410);
        assertThat(location(wrongDoor)).isNull();

        String loginUrl = register(tx(), "[]", null, "[]");
        String req = loginUrl.substring(loginUrl.indexOf("req=") + 4);
        String brokerStart = base + "/api/v1/handoff/login/start?req=" + req + "&provider=broker:mobile-id";
        // 2.0 fix-8: 진입을 거치지 않은(어느 브라우저에도 묶이지 않은) 요청에는 인증 수단을 시작하지 못한다
        assertThat(http.getForEntity(URI.create(brokerStart), String.class).getStatusCode().value()).isEqualTo(410);
        Browser browser = new Browser();
        browser.get(local(loginUrl));                // 진입 — 이 브라우저에 묶인다
        ResponseEntity<String> broker = browser.get(brokerStart);
        assertThat(broker.getStatusCode().value()).isEqualTo(400);
        assertThat(location(broker)).isNull();
    }

    @Test
    @DisplayName("한 번 로그인하면 두 방식의 서비스를 다 쓴다: Handoff 로 로그인한 세션으로 표준 OIDC 가 화면 없이 되고(인증 수단이 세션에 남았다), 그 반대도 된다")
    void oneSessionForBothProtocols() throws Exception {
        // Handoff 로 로그인
        Browser browser = new Browser();
        ResponseEntity<String> entry = browser.get(base + "/api/v1/handoff/login?service=" + HANDOFF_SVC
                + "&callback=https%3A%2F%2Fagency.example.org%2Fcb&provider=MOCK&state=s1");
        ResponseEntity<String> issued = browser.get(local(location(entry)));
        assertThat(location(issued)).as("body=%s", issued.getBody()).startsWith(HANDOFF_CB + "?ticketId=");

        // 그 세션으로 표준 OIDC — 화면 없이
        String tx = tx();
        ResponseEntity<String> sso = browser.get(local(register(tx, "[]", null, "[]")));
        assertThat(location(sso)).as("body=%s", sso.getBody()).startsWith(CALLBACK + "?tx=" + tx + "&code=");
        JsonNode login = om.readTree(exchange(tx, callbackQuery(location(sso)).get("code")).getBody()).path("login");
        assertThat(login.path("providerCode").asString()).as("Handoff 로 만든 세션에도 인증 수단이 남는다").isEqualTo("MOCK");
        assertThat(login.path("userId").asString()).isEqualTo(USER);

        // 반대: 표준 OIDC 로 로그인한 새 브라우저가 Handoff 서비스로 — 화면 없이 티켓
        Browser other = new Browser();
        login(other, "[]", null, "[]");
        ResponseEntity<String> handoff = other.get(base + "/api/v1/handoff/login?service=" + HANDOFF_SVC
                + "&callback=https%3A%2F%2Fagency.example.org%2Fcb&state=s2");
        assertThat(location(handoff)).as("body=%s", handoff.getBody()).startsWith(HANDOFF_CB + "?ticketId=").endsWith("&state=s2");
    }

    // ── 도우미 ──────────────────────────────────────────────────────────────────

    /** 쿠키를 들고 다니는 브라우저 — 리다이렉트는 따라가지 않는다 */
    private final class Browser {
        /** FE 세션 쿠키 */
        String cookie;
        /** 로그인 프런트의 묶음 쿠키(2.0 fix-8) — 브라우저마다 하나다 */
        String binding;

        ResponseEntity<String> get(String url) {
            HttpHeaders h = new HttpHeaders();
            carry(h);
            return remember(http.exchange(URI.create(url), HttpMethod.GET, new HttpEntity<>(h), String.class));
        }

        ResponseEntity<String> postForm(String url, MultiValueMap<String, String> form) {
            HttpHeaders h = new HttpHeaders();
            h.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
            carry(h);
            return remember(http.exchange(URI.create(url), HttpMethod.POST, new HttpEntity<>(form, h), String.class));
        }

        private void carry(HttpHeaders h) {
            String both = java.util.stream.Stream.of(binding, cookie).filter(java.util.Objects::nonNull).collect(java.util.stream.Collectors.joining("; "));
            if (!both.isEmpty()) h.add(HttpHeaders.COOKIE, both);
        }

        private ResponseEntity<String> remember(ResponseEntity<String> res) {
            for (String c : res.getHeaders().getOrEmpty(HttpHeaders.SET_COOKIE)) {
                if (c.startsWith(FeSessionCookie.NAME + "=")) cookie = c.substring(0, c.indexOf(';'));
                if (c.startsWith("idemLoginBind=")) binding = c.substring(0, c.indexOf(';'));
            }
            return res;
        }
    }

    /** 로그인 한 번(필요하면 MOCK 인증을 거쳐) → 결과의 {@code login} */
    private JsonNode login(Browser browser, String promptJson, Long maxAge, String acrJson) {
        String tx = tx();
        ResponseEntity<String> hop = browser.get(local(register(tx, promptJson, maxAge, acrJson)));
        if (location(hop) != null && location(hop).startsWith(PUBLIC_URL)) hop = browser.get(local(location(hop)));
        assertThat(location(hop)).as("gate 콜백으로 — body=%s", hop.getBody()).startsWith(CALLBACK + "?tx=" + tx + "&code=");
        ResponseEntity<String> result = exchange(tx, callbackQuery(location(hop)).get("code"));
        assertThat(result.getStatusCode().value()).as(result.getBody()).isEqualTo(200);
        JsonNode login = om.readTree(result.getBody()).path("login");
        assertThat(login.isObject()).as("로그인 성공 — %s", result.getBody()).isTrue();
        return login;
    }

    private String register(String tx, String promptJson, Long maxAge, String acrJson) {
        ResponseEntity<String> res = registerRaw("{\"tx\":\"" + tx + "\",\"clientId\":\"" + SVC + "\",\"prompt\":" + promptJson
                + (maxAge != null ? ",\"maxAge\":" + maxAge : "") + ",\"acrValues\":" + acrJson + "}");
        assertThat(res.getStatusCode().value()).as("등록 body=%s", res.getBody()).isEqualTo(200);
        return om.readTree(res.getBody()).path("loginUrl").asString();
    }

    private ResponseEntity<String> registerRaw(String body) {
        return http.exchange(base + "/api/internal/v1/oidc/login-requests", HttpMethod.POST, new HttpEntity<>(body, signed(SIG_SECRET)), String.class);
    }

    private ResponseEntity<String> exchange(String tx, String code) {
        return http.exchange(base + "/api/internal/v1/oidc/login-results", HttpMethod.POST,
                new HttpEntity<>("{\"tx\":\"" + tx + "\",\"code\":\"" + code + "\"}", signed(SIG_SECRET)), String.class);
    }

    private JsonNode access(String userId, String sid, boolean touch) {
        ResponseEntity<String> res = http.exchange(base + "/api/internal/v1/oidc/access", HttpMethod.POST,
                new HttpEntity<>("{\"clientId\":\"" + SVC + "\",\"userId\":\"" + userId + "\",\"sid\":\"" + sid + "\",\"touch\":" + touch + "}",
                        signed(SIG_SECRET)), String.class);
        assertThat(res.getStatusCode().value()).as("재판정은 거부도 200 이다 — %s", res.getBody()).isEqualTo(200);
        return om.readTree(res.getBody());
    }

    /** gate 와 같은 규격의 내부 서명 — HMAC("{cid}:{epoch}"). cid 는 hub 의 규격(36자 이내) 안이어야 한다 */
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

    /** gate 가 만드는 것과 같은 꼴의 왕복 식별자 */
    private static String tx() {
        return CryptoProviders.current().randomToken(32);
    }

    /** hub 의 공개 주소 → 이 테스트 서버 */
    private String local(String url) {
        assertThat(url).as("hub 의 공개 주소여야 한다").startsWith(PUBLIC_URL);
        return base + url.substring(PUBLIC_URL.length());
    }

    private static String location(ResponseEntity<?> res) {
        return res.getHeaders().getFirst(HttpHeaders.LOCATION);
    }

    private static Map<String, String> callbackQuery(String url) {
        assertThat(url).as("gate 콜백").startsWith(CALLBACK + "?");
        Map<String, String> out = new LinkedHashMap<>();
        for (String pair : url.substring(CALLBACK.length() + 1).split("&")) {
            int eq = pair.indexOf('=');
            out.put(pair.substring(0, eq), pair.substring(eq + 1));
        }
        return out;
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
        assertThat(i).as("동의 화면의 req 숨은 입력").isPositive();
        return html.substring(i + marker.length(), html.indexOf('"', i + marker.length()));
    }

    private static MultiValueMap<String, String> form(String... pairs) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        for (int i = 0; i < pairs.length; i += 2) form.add(pairs[i], pairs[i + 1]);
        return form;
    }

    /** 감사는 비동기로 남는다 — 잠깐 기다리며 센다 */
    private int auditCount(String action, String actor) throws InterruptedException {
        List<Integer> seen = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM idem_hub.audit_log WHERE agency_code = ? AND event_category = 'AUTH' "
                    + "AND event_action = ? AND actor_type = 'USER' AND actor_id = ?", Integer.class, SVC, action, actor);
            seen.add(n);
            if (seen.size() >= 4 && seen.subList(seen.size() - 4, seen.size()).stream().distinct().count() == 1) return n;
            Thread.sleep(100);
        }
        return seen.get(seen.size() - 1);
    }

    private static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder json(int status, String body) {
        return aResponse().withStatus(status).withHeader("Content-Type", "application/json").withBody(body);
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

    // ── 2.0 fix-8: 4차 점검 H1 · H2 ─────────────────────────────────────────────────────

    @Test
    @DisplayName("로그인 CSRF: 공격자가 인증만 마친 요청의 복귀 주소를 피해자가 열어도 — 피해자의 세션은 그대로고 공격자의 세션은 심기지 않는다. 시작한 브라우저는 이어 갈 수 있다")
    void anotherBrowserCannotFinishMyLogin() throws Exception {
        Browser victim = new Browser();
        String victimSid = login(victim, "[]", null, "[]").path("sid").asString();
        String victimCookie = victim.cookie;

        // 공격자: 제 브라우저로 로그인을 시작해(prompt=login) 인증 수단까지 다녀온다 — 복귀 주소를 얻고 따라가지 않는다
        registryKnows(OTHER_USER);
        Browser attacker = new Browser();
        String tx = tx();
        ResponseEntity<String> entry = attacker.get(local(register(tx, "[\"login\"]", null, "[]")));
        String toContinue = location(entry);
        assertThat(toContinue).startsWith(PUBLIC_URL + "/api/v1/handoff/login/continue?req=");
        assertThat(attacker.binding).as("진입한 브라우저에 묶음 쿠키").startsWith("idemLoginBind=");

        // 피해자가 그 주소를 연다(링크 · 리다이렉트) — 세션 쿠키가 실린다
        ResponseEntity<String> opened = victim.get(local(toContinue));

        assertThat(opened.getStatusCode().value()).isEqualTo(410);
        assertThat(opened.getBody()).contains("이 브라우저에서 시작한 로그인이 아닙니다");
        assertThat(victim.cookie).as("피해자의 세션 쿠키는 그대로다").isEqualTo(victimCookie);
        assertThat(feSessionService.findBySid(victimSid)).as("피해자의 세션은 끝나지 않았다").isPresent();

        // 시작한 브라우저는 그대로 끝낼 수 있다 — 남이 열어 본 것이 요청을 없애지 않았다
        ResponseEntity<String> finished = attacker.get(local(toContinue));
        assertThat(location(finished)).startsWith(CALLBACK + "?tx=" + tx + "&code=");
    }

    @Test
    @DisplayName("출처 검사: 프록시 뒤에서 같은 출처의 form 제출(Origin = 공개 주소)은 '다른 출처' 로 읽혀도 통과한다. 남의 출처는 403")
    void formPostsFromThePublicOriginPassBehindAProxy() throws Exception {
        // 이 테스트 서버가 보는 주소는 http://localhost:{port} 다 — 공개 주소와 다르다(TLS 를 끝내는 프록시 뒤와 같은 꼴).
        // JDK 의 HTTP 클라이언트는 Origin 헤더를 조용히 뺀다 — 소켓으로 직접 보낸다(그래서 종전의 테스트가 이 결함을 보지 못했다)
        for (String path : List.of("/api/v1/handoff/logout", "/api/v1/handoff/login/consent", "/api/v1/handoff/login/local/password")) {
            assertThat(rawFormPost(path, null)).as(path + " — Origin 없음: 핸들러까지 간다").isNotEqualTo(403);
            assertThat(rawFormPost(path, PUBLIC_URL)).as(path + " — 공개 주소의 출처: 핸들러까지 간다").isNotEqualTo(403);
            assertThat(rawFormPost(path, "https://evil.example")).as(path + " — 남의 출처").isEqualTo(403);
        }
        assertThat(rawFormPost("/api/v1/handoff/logout", PUBLIC_URL)).as("없는 요청이라는 핸들러의 답").isEqualTo(410);
    }

    /** form POST 를 소켓으로 직접 보낸다 → 상태 코드. {@code origin} 이 있으면 Origin 헤더로 싣는다 */
    private int rawFormPost(String path, String origin) throws Exception {
        byte[] body = "req=no-such-request&tx=no-such-tx".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        try (java.net.Socket socket = new java.net.Socket("localhost", port)) {
            socket.setSoTimeout(10_000);
            String head = "POST " + path + " HTTP/1.1\r\nHost: localhost:" + port + "\r\n"
                    + (origin != null ? "Origin: " + origin + "\r\n" : "")
                    + "Content-Type: application/x-www-form-urlencoded\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n";
            java.io.OutputStream out = socket.getOutputStream();
            out.write(head.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            out.write(body);
            out.flush();
            String statusLine = new java.io.BufferedReader(new java.io.InputStreamReader(socket.getInputStream(), java.nio.charset.StandardCharsets.US_ASCII)).readLine();
            return Integer.parseInt(statusLine.split(" ")[1]);
        }
    }
}
