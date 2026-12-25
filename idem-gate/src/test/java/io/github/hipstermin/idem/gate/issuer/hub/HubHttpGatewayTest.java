package io.github.hipstermin.idem.gate.issuer.hub;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import io.github.hipstermin.idem.common.http.HttpClientJson;
import io.github.hipstermin.idem.common.internal.InternalSignature;
import io.github.hipstermin.idem.common.json.JsonMappers;
import io.github.hipstermin.idem.gate.issuer.audit.IssuerAuditEvent;
import io.github.hipstermin.idem.gate.issuer.login.UserLogin;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

@DisplayName("hub 연결(실제 구현) — 내부 서명, 답의 해석(hub 가 말한 것만 그렇게 읽는다), 닫힌 쪽 실패, client 를 잠깐 기억하기")
class HubHttpGatewayTest {

    static final String SECRET = "unit-test-internal-sig-secret";
    static final Instant T0 = Instant.parse("2027-01-01T00:00:00Z");
    static final String CLIENT_PATH = "/api/internal/v1/oidc/clients/";
    static final String LOGIN_REQUESTS = "/api/internal/v1/oidc/login-requests";
    static final String LOGIN_RESULTS = "/api/internal/v1/oidc/login-results";
    static final String ACCESS = "/api/internal/v1/oidc/access";
    static final String LOGOUT_REQUESTS = "/api/internal/v1/oidc/logout-requests";
    static final String AUDIT = "/api/internal/v1/oidc/audit-events";
    /** hub 가 내는 그대로(2d-1 의 {@code OidcClientView}) — gate 가 쓰지 않는 항목도 실려 온다 */
    static final String CLIENT_A = """
            {"clientId":"svc-a","serviceCode":"svc-a","active":true,"clientAuthMethod":"client_secret_post",
             "secretHashes":["%s","%s"],"redirectUris":["https://rp-a.example.org/callback","https://rp-a.example.org/cb2"],
             "postLogoutRedirectUris":["https://rp-a.example.org/"],"backchannelLogoutUri":null,
             "sessionPolicy":{"idleTimeoutMinutes":30,"absoluteTimeoutMinutes":480}}
            """.formatted("a".repeat(64), "b".repeat(64));
    static final UserLogin KIM = new UserLogin("user-kim", "pairwise-kim", "svc-a", "L2", "LOCAL_PASSWORD", T0, "sid-1");

    static WireMockServer hub;

    final AtomicReference<Instant> now = new AtomicReference<>(T0);
    final Clock clock = new Clock() {
        @Override public Instant instant() { return now.get(); }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }

        @Override public Clock withZone(ZoneId zone) { return this; }
    };
    HubHttpGateway gateway;

    @BeforeAll
    static void start() {
        hub = new WireMockServer(WireMockConfiguration.options().dynamicPort().extensions(new AnswersAsHub()));
        hub.start();
    }

    @AfterAll
    static void stop() {
        hub.stop();
    }

    @BeforeEach
    void fresh() {
        hub.resetAll();
        gateway = gateway(hub.baseUrl(), Duration.ofSeconds(5));
    }

    HubHttpGateway gateway(String baseUrl, Duration cacheTtl) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();      // gate 의 RestTemplate 과 같은 꼴
        factory.setConnectTimeout(500);
        factory.setReadTimeout(700);
        return new HubHttpGateway(HttpClientJson.pin(new RestTemplate(factory)), JsonMappers.lenient(), clock, baseUrl, SECRET, cacheTtl);
    }

    // ── 서명 ────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("부를 때마다 내부 서명(v2)을 단다 — 받는 쪽(hub) · 메서드 · 경로 · 시각 · 1회용 값 · 본문의 해시 위에. 1회용 값과 상관관계 ID 는 부를 때마다 새것이다")
    void everyCallIsSigned() {
        hub.stubFor(get(urlPathMatching(CLIENT_PATH + ".*")).willReturn(okJson(CLIENT_A)));
        hub.stubFor(post(urlEqualTo(LOGIN_REQUESTS)).willReturn(okJson("{\"loginUrl\":\"https://hub.example.org/api/v1/handoff/login/oidc?req=r1\"}")));
        hub.stubFor(post(urlEqualTo(LOGIN_RESULTS)).willReturn(okJson("{\"error\":\"access_denied\"}")));
        hub.stubFor(post(urlEqualTo(ACCESS)).willReturn(okJson("{\"allowed\":true,\"claims\":{}}")));
        hub.stubFor(post(urlEqualTo(LOGOUT_REQUESTS)).willReturn(okJson("{\"logoutUrl\":\"https://hub.example.org/api/v1/handoff/logout?req=r1\"}")));

        gateway.findClient("svc-a");
        now.set(T0.plusSeconds(61));
        gateway.startLogin(new LoginStart("t".repeat(43), "svc-a", Set.of(), null, List.of()));
        gateway.consumeLogin("t".repeat(43), "code-1");
        gateway.checkAccess("svc-a", KIM, false);
        gateway.startLogout(new LogoutStart("svc-a", "sid-1", null, null));

        List<LoggedRequest> sent = hub.findAll(com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor(urlPathMatching("/.*")));
        assertThat(sent).hasSize(5);
        Set<String> cids = new LinkedHashSet<>();
        Set<String> nonces = new LinkedHashSet<>();
        for (LoggedRequest request : sent) {
            String cid = request.getHeader("X-Correlation-Id");
            cids.add(cid);
            assertThat(cid).as(request.getUrl()).matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
            assertThat(request.getHeader("X-Internal-Caller")).isEqualTo("idem-gate");
            long at = request.getUrl().startsWith(CLIENT_PATH) ? T0.getEpochSecond() : T0.getEpochSecond() + 61;
            assertThat(request.getHeader("X-Internal-Ts")).as(request.getUrl()).isEqualTo(Long.toString(at));
            String nonce = request.getHeader("X-Internal-Nonce");
            nonces.add(nonce);
            assertThat(request.getHeader("X-Internal-Sig")).as(request.getUrl()).isEqualTo(expectedSignature(request));
            assertThat(request.getHeader("Accept")).contains("application/json");
            if (!request.getUrl().startsWith(CLIENT_PATH)) assertThat(request.getHeader("Content-Type")).startsWith("application/json");
        }
        assertThat(cids).hasSize(5);
        assertThat(nonces).as("1회용 값은 부를 때마다 새것이다").hasSize(5).allMatch(n -> n.matches("[0-9a-f]{32}"));
    }

    /** hub 가 그 요청에서 다시 계산할 서명 — 받은 메서드 · 경로 · 본문과 헤더의 시각 · 1회용 값으로. */
    static String expectedSignature(LoggedRequest request) {
        return InternalSignature.compute(SECRET.getBytes(StandardCharsets.UTF_8), "idem-gate", "idem-hub", request.getMethod().getName(), request.getUrl(),
                Long.parseLong(request.getHeader("X-Internal-Ts")), request.getHeader("X-Internal-Nonce"), request.getBody());
    }

    @Test
    @DisplayName("2.0 fix-12: hub 가 아닌 것이 낸 답은 hub 의 답으로 읽지 않는다 — 404 를 '그런 client 는 없다' · '모르는 코드' 로, 400 을 '읽지 못한 감사 묶음' · "
            + "'로그아웃 요청의 거절' 로 읽지 않는다. 멀쩡해 보이는 200 도 같다. 전부 '닿지 않는다' 다")
    void answersThatAreNotTheHubsAreNotBelieved() {
        // 잘못 가리킨 주소 · 인그레스의 기본 백엔드가 내는 답 — 답한 쪽의 이름이 없다
        hub.stubFor(get(urlPathMatching(CLIENT_PATH + ".*")).willReturn(aResponse().withStatus(404).withHeader(AnswersAsHub.NOT_HUB, "1")));
        hub.stubFor(post(urlEqualTo(LOGIN_RESULTS)).willReturn(aResponse().withStatus(404).withHeader(AnswersAsHub.NOT_HUB, "1")));
        hub.stubFor(post(urlEqualTo(LOGOUT_REQUESTS)).willReturn(aResponse().withStatus(400).withHeader(AnswersAsHub.NOT_HUB, "1")));
        hub.stubFor(post(urlEqualTo(AUDIT)).willReturn(aResponse().withStatus(400).withHeader(AnswersAsHub.NOT_HUB, "1")));
        List<IssuerAuditEvent> one = List.of(IssuerAuditEvent.ofClient(IssuerAuditEvent.TOKEN_DENIED, T0, "svc-a").failure("invalid_grant").build());

        assertThatThrownBy(() -> gateway.findClient("svc-a")).as("404 — 배달할 줄을 지우게 되는 답이다").isInstanceOf(HubUnavailableException.class);
        assertThatThrownBy(() -> gateway.consumeLogin("t".repeat(43), "code-1")).isInstanceOf(HubUnavailableException.class);
        assertThatThrownBy(() -> gateway.startLogout(new LogoutStart("svc-a", "sid-1", null, null))).isInstanceOf(HubUnavailableException.class);
        assertThatThrownBy(() -> gateway.recordAudit(one)).as("400 — 감사 사건을 지우게 되는 답이다").isInstanceOf(HubUnavailableException.class);

        hub.stubFor(get(urlPathMatching(CLIENT_PATH + ".*")).willReturn(okJson(CLIENT_A).withHeader(AnswersAsHub.NOT_HUB, "1")));
        assertThatThrownBy(() -> gateway.findClient("svc-a")).as("본문이 멀쩡한 200").isInstanceOf(HubUnavailableException.class);

        // 같은 답을 hub 가 했다면 그 뜻으로 읽는다
        hub.stubFor(get(urlPathMatching(CLIENT_PATH + ".*")).willReturn(aResponse().withStatus(404)));
        hub.stubFor(post(urlEqualTo(AUDIT)).willReturn(aResponse().withStatus(400)));
        assertThat(gateway.findClient("svc-a")).isEmpty();
        assertThatThrownBy(() -> gateway.recordAudit(one)).isInstanceOf(AuditRejectedException.class);
    }

    @Test
    @DisplayName("서명 비밀이 비어 있으면 만들어지지 않는다 — hub 가 모든 요청을 거절할 것을 기동 때 말한다")
    void blankSecretFailsFast() {
        for (String blank : new String[] {null, "", "   "}) {
            assertThatThrownBy(() -> new HubHttpGateway(new RestTemplate(), JsonMappers.lenient(), clock,
                    hub.baseUrl(), blank, Duration.ofSeconds(5)))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("IDEM_HUB_INTERNAL_SIG_SECRET");
        }
    }

    // ── client ──────────────────────────────────────────────────────────────

    @Test
    @DisplayName("client — hub 의 답을 그대로 옮긴다(상태 · 해시 둘 · 주소들 · 인증 방식). 404 는 없는 client 다")
    void clientIsReadFromHub() {
        hub.stubFor(get(urlEqualTo(CLIENT_PATH + "svc-a")).willReturn(okJson(CLIENT_A)));
        hub.stubFor(get(urlEqualTo(CLIENT_PATH + "svc-off")).willReturn(okJson(
                "{\"clientId\":\"svc-off\",\"active\":false,\"clientAuthMethod\":\"client_secret_basic\",\"secretHashes\":[],\"redirectUris\":[]}")));
        hub.stubFor(get(urlEqualTo(CLIENT_PATH + "nobody")).willReturn(aResponse().withStatus(404)));
        hub.stubFor(get(urlEqualTo(CLIENT_PATH + "svc-odd")).willReturn(okJson(
                "{\"clientId\":\"svc-odd\",\"active\":\"true\",\"clientAuthMethod\":\"client_secret_basic\",\"secretHashes\":[17,null,\"" + "a".repeat(64)
                        + "\"],\"redirectUris\":\"https://rp.example.org/cb\"}")));

        // 참이라고 말한 것만 켜진 서비스다(글자 "true" 는 아니다). 글자가 아닌 해시 · 목록이 아닌 주소는 읽지 않는다
        assertThat(gateway.findClient("svc-odd")).contains(new OidcClient("svc-odd", false, List.of("a".repeat(64)), Set.of(), OidcClient.BASIC));
        assertThat(gateway.findClient("svc-a")).contains(new OidcClient("svc-a", true, List.of("a".repeat(64), "b".repeat(64)),
                Set.of("https://rp-a.example.org/callback", "https://rp-a.example.org/cb2"), OidcClient.POST, null, Set.of("https://rp-a.example.org/")));
        assertThat(gateway.findClient("svc-off")).contains(new OidcClient("svc-off", false, List.of(), Set.of(), OidcClient.BASIC));
        assertThat(gateway.findClient("nobody")).isEmpty();
    }

    @Test
    @DisplayName("client 의 PKCE — hub 가 false 라고 말한 것만 끈다. 값이 없거나 불 값이 아니면 요구한다(닫힌 쪽)")
    void pkceIsRequiredUnlessHubSaysFalse() {
        String[][] cases = {
                {"svc-p1", "", "true"},                               // 값이 없다 (옛 hub)
                {"svc-p2", ",\"requirePkce\":true", "true"},
                {"svc-p3", ",\"requirePkce\":false", "false"},
                {"svc-p4", ",\"requirePkce\":\"false\"", "true"},      // 글자 "false" 는 끄는 말이 아니다
                {"svc-p5", ",\"requirePkce\":null", "true"},
                {"svc-p6", ",\"requirePkce\":0", "true"},
        };
        for (String[] c : cases) {
            hub.stubFor(get(urlEqualTo(CLIENT_PATH + c[0])).willReturn(okJson("{\"clientId\":\"" + c[0]
                    + "\",\"active\":true,\"clientAuthMethod\":\"client_secret_basic\",\"secretHashes\":[],\"redirectUris\":[]" + c[1] + "}")));
            assertThat(gateway.findClient(c[0]).orElseThrow().requirePkce()).as(c[0] + c[1]).isEqualTo(Boolean.parseBoolean(c[2]));
        }
    }

    @Test
    @DisplayName("client — 세션 종료를 받을 주소(backchannelLogoutUri)를 옮긴다. 없거나 글자가 아니면 없는 것이다(그 client 에는 알리지 않는다)")
    void backchannelLogoutUriIsReadFromHub() {
        String base = "{\"clientId\":\"%s\",\"active\":true,\"clientAuthMethod\":\"client_secret_basic\",\"secretHashes\":[],\"redirectUris\":[]%s}";
        hub.stubFor(get(urlEqualTo(CLIENT_PATH + "svc-bcl")).willReturn(okJson(base.formatted("svc-bcl",
                ",\"backchannelLogoutUri\":\"https://rp.agency.example/oidc/backchannel-logout\""))));
        hub.stubFor(get(urlEqualTo(CLIENT_PATH + "svc-null")).willReturn(okJson(base.formatted("svc-null", ",\"backchannelLogoutUri\":null"))));
        hub.stubFor(get(urlEqualTo(CLIENT_PATH + "svc-none")).willReturn(okJson(base.formatted("svc-none", ""))));
        hub.stubFor(get(urlEqualTo(CLIENT_PATH + "svc-odd")).willReturn(okJson(base.formatted("svc-odd", ",\"backchannelLogoutUri\":[\"https://x.example/\"]"))));

        assertThat(gateway.findClient("svc-bcl")).get().extracting(OidcClient::backchannelLogoutUri)
                .isEqualTo("https://rp.agency.example/oidc/backchannel-logout");
        for (String id : List.of("svc-null", "svc-none", "svc-odd")) {
            assertThat(gateway.findClient(id)).as(id).get().extracting(OidcClient::backchannelLogoutUri).isNull();
        }
    }

    @Test
    @DisplayName("client — 로그아웃 뒤 돌아갈 주소(postLogoutRedirectUris)를 옮긴다. 없거나 목록이 아니면 빈 것이다(그 client 로는 돌려보내지 않는다)")
    void postLogoutRedirectUrisAreReadFromHub() {
        String base = "{\"clientId\":\"%s\",\"active\":true,\"clientAuthMethod\":\"client_secret_basic\",\"secretHashes\":[],\"redirectUris\":[]%s}";
        hub.stubFor(get(urlEqualTo(CLIENT_PATH + "svc-two")).willReturn(okJson(base.formatted("svc-two",
                ",\"postLogoutRedirectUris\":[\"https://rp.example.org/bye\",\"https://rp.example.org/bye?from=idem\",17,null]"))));
        hub.stubFor(get(urlEqualTo(CLIENT_PATH + "svc-none")).willReturn(okJson(base.formatted("svc-none", ""))));
        hub.stubFor(get(urlEqualTo(CLIENT_PATH + "svc-odd")).willReturn(okJson(base.formatted("svc-odd", ",\"postLogoutRedirectUris\":\"https://rp.example.org/bye\""))));

        assertThat(gateway.findClient("svc-two")).get().extracting(OidcClient::postLogoutRedirectUris)
                .isEqualTo(Set.of("https://rp.example.org/bye", "https://rp.example.org/bye?from=idem"));
        for (String id : List.of("svc-none", "svc-odd")) {
            assertThat(gateway.findClient(id)).as(id).get().extracting(OidcClient::postLogoutRedirectUris).isEqualTo(Set.of());
        }
    }

    @Test
    @DisplayName("client_id 의 꼴이 서비스 코드가 아니면 hub 에 묻지 않는다 — 주소의 경로에 들어가는 값이다")
    void oddClientIdsNeverReachHub() {
        for (String id : new String[] {null, "", "a", "a".repeat(51), "svc/a", "../clients/svc-a", "svc a", "svc%2Fa", "svc?x=1", "svc#a", "svc.a", "가나다",
                "svc-a\n"}) {
            assertThat(gateway.findClient(id)).as(String.valueOf(id)).isEmpty();
        }
        assertThat(hub.getAllServeEvents()).isEmpty();
        assertThat(gateway.cachedClients()).isZero();
    }

    @Test
    @DisplayName("물은 것과 다른 client 가 오면 쓰지 않는다 — 없는 client 로도 읽지 않는다(닫힌 쪽)")
    void anotherClientInTheAnswerIsRefused() {
        hub.stubFor(get(urlEqualTo(CLIENT_PATH + "svc-b")).willReturn(okJson(CLIENT_A)));

        assertThatThrownBy(() -> gateway.findClient("svc-b")).isInstanceOf(HubUnavailableException.class);
        assertThat(gateway.cachedClients()).isZero();
    }

    @Test
    @DisplayName("client 는 잠깐(5초) 기억한다 — 그 안에는 hub 에 다시 묻지 않고, 지나면 다시 묻는다. 없는 client 도 기억한다. 실패는 기억하지 않는다")
    void clientsAreRememberedBriefly() {
        hub.stubFor(get(urlEqualTo(CLIENT_PATH + "svc-a")).willReturn(okJson(CLIENT_A)));
        hub.stubFor(get(urlEqualTo(CLIENT_PATH + "nobody")).willReturn(aResponse().withStatus(404)));

        for (int i = 0; i < 5; i++) {
            assertThat(gateway.findClient("svc-a")).isPresent();
            assertThat(gateway.findClient("nobody")).isEmpty();
        }
        now.set(T0.plusMillis(4_999));
        assertThat(gateway.findClient("svc-a")).isPresent();
        hub.verify(1, getRequestedFor(urlEqualTo(CLIENT_PATH + "svc-a")));
        hub.verify(1, getRequestedFor(urlEqualTo(CLIENT_PATH + "nobody")));

        // secret 을 회전했다 — 기억이 끝나면 새 해시가 보인다
        hub.stubFor(get(urlEqualTo(CLIENT_PATH + "svc-a")).willReturn(okJson(CLIENT_A.replace("a".repeat(64), "c".repeat(64)))));
        now.set(T0.plusMillis(5_000));
        assertThat(gateway.findClient("svc-a")).get().extracting(OidcClient::secretHashes).isEqualTo(List.of("c".repeat(64), "b".repeat(64)));
        hub.verify(2, getRequestedFor(urlEqualTo(CLIENT_PATH + "svc-a")));

        // 실패는 기억하지 않는다 — hub 가 돌아오면 바로 된다. 기억이 살아 있어도 hub 가 내려간 것을 가리지 않는다(끝난 기억으로 답하지 않는다)
        now.set(T0.plusSeconds(60));
        hub.stubFor(get(urlEqualTo(CLIENT_PATH + "svc-a")).willReturn(aResponse().withStatus(503)));
        assertThatThrownBy(() -> gateway.findClient("svc-a")).isInstanceOf(HubUnavailableException.class);
        assertThatThrownBy(() -> gateway.findClient("svc-a")).isInstanceOf(HubUnavailableException.class);
        hub.stubFor(get(urlEqualTo(CLIENT_PATH + "svc-a")).willReturn(okJson(CLIENT_A)));
        assertThat(gateway.findClient("svc-a")).isPresent();
        hub.verify(5, getRequestedFor(urlEqualTo(CLIENT_PATH + "svc-a")));
    }

    @Test
    @DisplayName("기억하는 시간이 0 이면 요청마다 묻는다. 기억은 1,000개를 넘지 않는다 — 없는 client_id 를 쏟아 부어도")
    void cacheCanBeOffAndIsBounded() {
        hub.stubFor(get(urlPathMatching(CLIENT_PATH + ".*")).willReturn(aResponse().withStatus(404)));
        HubHttpGateway uncached = gateway(hub.baseUrl(), Duration.ZERO);
        uncached.findClient("nobody");
        uncached.findClient("nobody");
        hub.verify(2, getRequestedFor(urlEqualTo(CLIENT_PATH + "nobody")));
        assertThat(uncached.cachedClients()).isZero();

        for (int i = 0; i < 1_200; i++) {
            gateway.findClient("flood-" + i);
            assertThat(gateway.cachedClients()).isLessThanOrEqualTo(1_000);
        }
        // 끝난 기억부터 치운다 — 살아 있는 것은 남는다
        now.set(T0.plusSeconds(6));
        gateway.findClient("after-expiry");
        assertThat(gateway.cachedClients()).isLessThanOrEqualTo(1_000);
    }

    // ── 로그인 요청 ─────────────────────────────────────────────────────────

    @Test
    @DisplayName("로그인 요청 등록 — tx · client · prompt · max_age · acr_values 를 넘기고 로그인 프런트의 주소를 받는다. max_age 가 없으면 싣지 않는다")
    void loginIsRegistered() {
        hub.stubFor(post(urlEqualTo(LOGIN_REQUESTS)).willReturn(okJson("{\"loginUrl\":\"https://hub.example.org/api/v1/handoff/login/oidc?req=r1\"}")));
        Set<String> prompt = new LinkedHashSet<>(List.of("login", "consent"));

        String url = gateway.startLogin(new LoginStart("t".repeat(43), "svc-a", prompt, 300L, List.of("L3", "L2")));
        gateway.startLogin(new LoginStart("u".repeat(43), "svc-a", Set.of(), null, List.of()));

        assertThat(url).isEqualTo("https://hub.example.org/api/v1/handoff/login/oidc?req=r1");
        hub.verify(postRequestedFor(urlEqualTo(LOGIN_REQUESTS)).withRequestBody(equalToJson(
                "{\"tx\":\"" + "t".repeat(43) + "\",\"clientId\":\"svc-a\",\"prompt\":[\"login\",\"consent\"],\"maxAge\":300,\"acrValues\":[\"L3\",\"L2\"]}",
                false, false)));
        hub.verify(postRequestedFor(urlEqualTo(LOGIN_REQUESTS)).withRequestBody(equalToJson(
                "{\"tx\":\"" + "u".repeat(43) + "\",\"clientId\":\"svc-a\",\"prompt\":[],\"acrValues\":[]}", false, false)));
    }

    @Test
    @DisplayName("로그인 프런트의 주소가 오지 않으면(없다 · 글자가 아니다 · http(s) 가 아니다) 브라우저를 보내지 않는다")
    void loginUrlMustBeAnHttpAddress() {
        for (String body : new String[] {"{}", "{\"loginUrl\":null}", "{\"loginUrl\":17}", "{\"loginUrl\":\"\"}", "{\"loginUrl\":\"javascript:alert(1)\"}",
                "{\"loginUrl\":\"/api/v1/handoff/login/oidc?req=r1\"}", "{\"loginUrl\":\"//evil.example.org/\"}"}) {
            hub.stubFor(post(urlEqualTo(LOGIN_REQUESTS)).willReturn(okJson(body)));
            assertThatThrownBy(() -> gateway.startLogin(new LoginStart("t".repeat(43), "svc-a", Set.of(), null, List.of()))).as(body)
                    .isInstanceOf(HubUnavailableException.class);
        }
    }

    // ── 로그아웃 요청 ───────────────────────────────────────────────────────

    @Test
    @DisplayName("로그아웃 요청 등록 — 검증한 것(서비스 · sid · 돌아갈 곳 · state)을 넘기고 로그아웃 프런트의 주소를 받는다. 없는 것은 싣지 않는다")
    void logoutIsRegistered() {
        hub.stubFor(post(urlEqualTo(LOGOUT_REQUESTS)).willReturn(okJson("{\"logoutUrl\":\"https://hub.example.org/api/v1/handoff/logout?req=r1\"}")));

        String url = gateway.startLogout(new LogoutStart("svc-a", "sid-0123456789abcdef", "https://rp-a.example.org/bye?from=idem", "st 1&x"));
        gateway.startLogout(new LogoutStart(null, null, null, null));

        assertThat(url).isEqualTo("https://hub.example.org/api/v1/handoff/logout?req=r1");
        hub.verify(postRequestedFor(urlEqualTo(LOGOUT_REQUESTS)).withRequestBody(equalToJson(
                "{\"clientId\":\"svc-a\",\"sid\":\"sid-0123456789abcdef\",\"postLogoutRedirectUri\":\"https://rp-a.example.org/bye?from=idem\","
                        + "\"state\":\"st 1&x\"}", false, false)));
        hub.verify(postRequestedFor(urlEqualTo(LOGOUT_REQUESTS)).withRequestBody(equalToJson("{}", false, false)));
    }

    @Test
    @DisplayName("로그아웃 요청 — hub 의 400 은 거절이다(다시 해도 같다). 그 밖의 실패와 이상한 주소는 닫힌 쪽이다")
    void logoutRefusalIsNotAnOutage() {
        LogoutStart start = new LogoutStart("svc-a", null, "https://rp-a.example.org/bye", null);
        hub.stubFor(post(urlEqualTo(LOGOUT_REQUESTS)).willReturn(aResponse().withStatus(400)));
        assertThatThrownBy(() -> gateway.startLogout(start)).isInstanceOf(LogoutRefusedException.class);

        for (int status : new int[] {401, 403, 404, 500, 503}) {
            hub.stubFor(post(urlEqualTo(LOGOUT_REQUESTS)).willReturn(aResponse().withStatus(status)));
            assertThatThrownBy(() -> gateway.startLogout(start)).as("status %d", status).isInstanceOf(HubUnavailableException.class);
        }
        for (String body : new String[] {"{}", "{\"logoutUrl\":null}", "{\"logoutUrl\":17}", "{\"logoutUrl\":\"javascript:alert(1)\"}",
                "{\"logoutUrl\":\"/api/v1/handoff/logout?req=r1\"}", "{\"logoutUrl\":\"//evil.example.org/\"}"}) {
            hub.stubFor(post(urlEqualTo(LOGOUT_REQUESTS)).willReturn(okJson(body)));
            assertThatThrownBy(() -> gateway.startLogout(start)).as(body).isInstanceOf(HubUnavailableException.class);
        }
    }

    @Test
    @DisplayName("400 을 거절로 읽는 것은 로그아웃 요청뿐이다 — client 조회 · 로그인 요청 · 로그인 결과 · 재판정의 400 은 종전대로 닫힌 쪽이다")
    void badRequestElsewhereIsStillAnOutage() {
        hub.stubFor(com.github.tomakehurst.wiremock.client.WireMock.any(urlPathMatching("/.*")).willReturn(aResponse().withStatus(400)));

        assertThatThrownBy(() -> gateway.findClient("svc-a")).isInstanceOf(HubUnavailableException.class);
        assertThatThrownBy(() -> gateway.startLogin(new LoginStart("t".repeat(43), "svc-a", Set.of(), null, List.of())))
                .isInstanceOf(HubUnavailableException.class);
        assertThatThrownBy(() -> gateway.consumeLogin("t".repeat(43), "code-1")).isInstanceOf(HubUnavailableException.class);
        assertThatThrownBy(() -> gateway.checkAccess("svc-a", KIM, true)).isInstanceOf(HubUnavailableException.class);
        assertThat(gateway.cachedClients()).isZero();
    }

    // ── 로그인 결과 ─────────────────────────────────────────────────────────

    @Test
    @DisplayName("로그인 결과 — 성공이면 로그인 사실(항목 전부), 거절이면 오류와 설명. hub 가 모르는 코드(404)는 hub 가 내려간 것과 다르다")
    void loginResultIsRead() {
        hub.stubFor(post(urlEqualTo(LOGIN_RESULTS)).withRequestBody(equalToJson("{\"tx\":\"tx-ok\",\"code\":\"code-ok\"}")).willReturn(okJson("""
                {"login":{"userId":"user-kim","subject":"pairwise-kim","serviceCode":"svc-a","authLevel":"L2","providerCode":"LOCAL_PASSWORD",
                 "authTime":"2027-01-01T00:00:00.123456789Z","sid":"sid-1"}}
                """)));
        hub.stubFor(post(urlEqualTo(LOGIN_RESULTS)).withRequestBody(equalToJson("{\"tx\":\"tx-denied\",\"code\":\"code-denied\"}"))
                .willReturn(okJson("{\"error\":\"access_denied\",\"errorDescription\":\"E-HUB-120 이 서비스를 쓸 수 없다\"}")));
        hub.stubFor(post(urlEqualTo(LOGIN_RESULTS)).withRequestBody(equalToJson("{\"tx\":\"tx-silent\",\"code\":\"code-silent\"}"))
                .willReturn(okJson("{\"error\":\"login_required\"}")));
        hub.stubFor(post(urlEqualTo(LOGIN_RESULTS)).withRequestBody(equalToJson("{\"tx\":\"tx-ok\",\"code\":\"used\"}"))
                .willReturn(aResponse().withStatus(404)));

        assertThat(gateway.consumeLogin("tx-ok", "code-ok")).isEqualTo(LoginOutcome.success(KIM));
        assertThat(gateway.consumeLogin("tx-denied", "code-denied")).isEqualTo(LoginOutcome.error("access_denied", "E-HUB-120 이 서비스를 쓸 수 없다"));
        assertThat(gateway.consumeLogin("tx-silent", "code-silent")).isEqualTo(LoginOutcome.error("login_required", null));
        assertThatThrownBy(() -> gateway.consumeLogin("tx-ok", "used")).isInstanceOf(UnknownLoginCodeException.class);
    }

    @Test
    @DisplayName("반쪽짜리 로그인 결과로 토큰을 만들지 않는다 — 로그인 사실과 오류가 같이 오거나 둘 다 없거나, 항목이 빠졌거나, 시각을 읽을 수 없으면 닫힌 쪽이다")
    void halfLoginResultsAreRefused() {
        String whole = "{\"userId\":\"user-kim\",\"subject\":\"pairwise-kim\",\"serviceCode\":\"svc-a\",\"authLevel\":\"L2\","
                + "\"providerCode\":\"LOCAL_PASSWORD\",\"authTime\":\"2027-01-01T00:00:00Z\",\"sid\":\"sid-1\"}";
        Map<String, String> bodies = new LinkedHashMap<>();
        bodies.put("둘 다 없다", "{}");
        bodies.put("둘 다 있다", "{\"login\":" + whole + ",\"error\":\"access_denied\"}");
        bodies.put("login 이 객체가 아니다", "{\"login\":\"user-kim\"}");
        bodies.put("오류가 글자가 아니다", "{\"error\":{\"code\":\"access_denied\"}}");
        for (String field : new String[] {"userId", "subject", "serviceCode", "authLevel", "providerCode", "authTime", "sid"}) {
            bodies.put(field + " 가 없다", "{\"login\":" + whole.replace("\"" + field + "\"", "\"x" + field + "\"") + "}");
        }
        bodies.put("sid 가 비었다", "{\"login\":" + whole.replace("\"sid-1\"", "\"\"") + "}");
        bodies.put("userId 가 글자가 아니다", "{\"login\":" + whole.replace("\"user-kim\"", "17") + "}");
        bodies.put("시각이 숫자다", "{\"login\":" + whole.replace("\"2027-01-01T00:00:00Z\"", "1798761600") + "}");
        bodies.put("시각을 읽을 수 없다", "{\"login\":" + whole.replace("2027-01-01T00:00:00Z", "어제") + "}");

        bodies.forEach((what, body) -> {
            hub.stubFor(post(urlEqualTo(LOGIN_RESULTS)).willReturn(okJson(body)));
            assertThatThrownBy(() -> gateway.consumeLogin("tx-1", "code-1")).as(what).isInstanceOf(HubUnavailableException.class);
        });
    }

    // ── 재판정 ──────────────────────────────────────────────────────────────

    @Test
    @DisplayName("재판정 — 누구의 어느 세션인지와 touch 를 넘긴다. 허용이면 userinfo 값(중첩된 값까지 그대로), 거부면 코드")
    void accessIsAsked() {
        hub.stubFor(post(urlEqualTo(ACCESS)).withRequestBody(equalToJson(
                "{\"clientId\":\"svc-a\",\"userId\":\"user-kim\",\"sid\":\"sid-1\",\"touch\":true}")).willReturn(okJson("""
                {"allowed":true,"claims":{"idem_service":"svc-a","idem_state":"ACTIVE","idem_roles":["USER","ADMIN"],"idem_assigned":true,
                 "idem_session_policy":{"idleTimeoutMinutes":30,"absoluteTimeoutMinutes":null},"idem_user_id":"user-kim"}}
                """)));
        hub.stubFor(post(urlEqualTo(ACCESS)).withRequestBody(equalToJson(
                "{\"clientId\":\"svc-a\",\"userId\":\"user-kim\",\"sid\":\"sid-1\",\"touch\":false}"))
                .willReturn(okJson("{\"allowed\":false,\"denyCode\":\"E-HUB-107\",\"temporary\":false}")));

        AccessCheck allowed = gateway.checkAccess("svc-a", KIM, true);
        AccessCheck denied = gateway.checkAccess("svc-a", KIM, false);

        assertThat(allowed.allowed()).isTrue();
        Map<String, Object> policy = new LinkedHashMap<>();
        policy.put("idleTimeoutMinutes", 30);
        policy.put("absoluteTimeoutMinutes", null);
        assertThat(allowed.claims()).containsOnlyKeys("idem_service", "idem_state", "idem_roles", "idem_assigned", "idem_session_policy", "idem_user_id")
                .containsEntry("idem_service", "svc-a").containsEntry("idem_roles", List.of("USER", "ADMIN")).containsEntry("idem_assigned", true)
                .containsEntry("idem_session_policy", policy);
        assertThat(denied).isEqualTo(AccessCheck.denied("E-HUB-107"));
    }

    @Test
    @DisplayName("\"지금은 판정하지 못한다\"(temporary)는 거부가 아니다 — 로그인이 끝났다고 답하면 RP 가 세션을 버린다. 읽을 수 없는 답도 닫힌 쪽이다")
    void temporaryDenialIsNotADenial() {
        for (String body : new String[] {"{\"allowed\":false,\"denyCode\":\"E-HUB-116\",\"temporary\":true}", "{}", "{\"allowed\":\"yes\"}",
                "{\"allowed\":null}", "{\"allowed\":1}"}) {
            hub.stubFor(post(urlEqualTo(ACCESS)).willReturn(okJson(body)));
            assertThatThrownBy(() -> gateway.checkAccess("svc-a", KIM, true)).as(body).isInstanceOf(HubUnavailableException.class);
        }
        // 허용인데 값이 없으면 빈 값이다 — 허용은 허용이다
        hub.stubFor(post(urlEqualTo(ACCESS)).willReturn(okJson("{\"allowed\":true}")));
        assertThat(gateway.checkAccess("svc-a", KIM, true)).isEqualTo(AccessCheck.allowed(Map.of()));
    }

    // ── 닫힌 쪽 실패 ────────────────────────────────────────────────────────

    @Test
    @DisplayName("hub 가 받지 않았거나(서명 거절 422 · 400 · 5xx) 답이 이상하면(빈 답 · JSON 이 아님 · 객체가 아님 · 200 이 아닌 2xx) 네 호출 모두 닫힌 쪽이다 — "
            + "\"없는 client\" 로도 \"모르는 코드\" 로도 \"거부\" 로도 읽지 않는다")
    void anythingElseIsUnavailable() {
        Map<String, Consumer<HubHttpGateway>> calls = new LinkedHashMap<>();
        calls.put("client", g -> g.findClient("svc-a"));
        calls.put("login-requests", g -> g.startLogin(new LoginStart("t".repeat(43), "svc-a", Set.of(), null, List.of())));
        calls.put("login-results", g -> g.consumeLogin("t".repeat(43), "code-1"));
        calls.put("access", g -> g.checkAccess("svc-a", KIM, true));
        Map<String, com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder> answers = new LinkedHashMap<>();
        answers.put("422 서명 거절", aResponse().withStatus(422).withHeader("Content-Type", "application/json").withBody("{\"code\":\"E-IDP-403\"}"));
        answers.put("400", aResponse().withStatus(400));
        answers.put("401", aResponse().withStatus(401));
        answers.put("403", aResponse().withStatus(403));
        answers.put("429", aResponse().withStatus(429));
        answers.put("500", aResponse().withStatus(500).withBody("{\"allowed\":true,\"clientId\":\"svc-a\"}"));
        answers.put("503", aResponse().withStatus(503));
        answers.put("204", aResponse().withStatus(204));
        // 200 이 아닌 성공 — 본문이 멀쩡해 보여도 hub 가 하는 답이 아니다
        answers.put("201 인데 본문은 멀쩡하다", aResponse().withStatus(201).withHeader("Content-Type", "application/json")
                .withBody("{\"clientId\":\"svc-a\",\"active\":true,\"secretHashes\":[],\"redirectUris\":[],\"clientAuthMethod\":\"client_secret_basic\","
                        + "\"loginUrl\":\"https://hub.example.org/api/v1/handoff/login/oidc?req=r1\",\"error\":\"access_denied\",\"allowed\":true}"));
        answers.put("빈 답", aResponse().withStatus(200));
        answers.put("JSON 이 아니다", aResponse().withStatus(200).withBody("<html>로그인</html>"));
        answers.put("객체가 아니다", okJson("[1,2,3]"));
        answers.put("글자다", okJson("\"ok\""));
        answers.put("끊겼다", aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER));
        answers.put("늦다", okJson("{\"allowed\":true}").withFixedDelay(1_500));

        answers.forEach((what, answer) -> {
            hub.resetAll();
            hub.stubFor(com.github.tomakehurst.wiremock.client.WireMock.any(urlPathMatching("/.*")).willReturn(answer));
            calls.forEach((name, call) -> assertThatThrownBy(() -> call.accept(gateway(hub.baseUrl(), Duration.ZERO))).as(what + " / " + name)
                    .isInstanceOf(HubUnavailableException.class));
        });
    }

    @Test
    @DisplayName("404 는 물은 것이 없다는 답이다 — client 는 없는 client, 로그인 결과는 모르는 코드. 로그인 요청 등록과 재판정에는 그런 답이 없다(닫힌 쪽)")
    void notFoundMeansWhatWasAskedIsNotThere() {
        hub.stubFor(com.github.tomakehurst.wiremock.client.WireMock.any(urlPathMatching("/.*")).willReturn(aResponse().withStatus(404)));

        assertThat(gateway.findClient("svc-a")).isEmpty();
        assertThatThrownBy(() -> gateway.consumeLogin("t".repeat(43), "code-1")).isInstanceOf(UnknownLoginCodeException.class);
        assertThatThrownBy(() -> gateway.startLogin(new LoginStart("t".repeat(43), "svc-a", Set.of(), null, List.of())))
                .isInstanceOf(HubUnavailableException.class);
        assertThatThrownBy(() -> gateway.checkAccess("svc-a", KIM, true)).isInstanceOf(HubUnavailableException.class);
    }

    @Test
    @DisplayName("hub 에 닿지 않으면(닫힌 포트) 닫힌 쪽이다. 주소 끝의 빗금은 있어도 된다")
    void unreachableHubIsUnavailable() {
        HubHttpGateway nowhere = gateway("http://127.0.0.1:1", Duration.ofSeconds(5));
        assertThatThrownBy(() -> nowhere.findClient("svc-a")).isInstanceOf(HubUnavailableException.class);
        assertThatThrownBy(() -> nowhere.checkAccess("svc-a", KIM, true)).isInstanceOf(HubUnavailableException.class);
        assertThat(nowhere.cachedClients()).isZero();

        hub.stubFor(get(urlEqualTo(CLIENT_PATH + "svc-a")).willReturn(okJson(CLIENT_A)));
        Optional<OidcClient> found = gateway(hub.baseUrl() + "/", Duration.ZERO).findClient("svc-a");
        assertThat(found).isPresent();
    }

    // ── 감사 ───────────────────────────────────────────────────────────────

    @Test
    @DisplayName("감사 사건을 묶어 보낸다 — hub 가 읽는 꼴 그대로(시각은 ISO-8601 · 결과는 SUCCESS/FAILURE · 없는 칸은 싣지 않는다), 한글도 그대로, 내부 서명과 함께. "
            + "빈 묶음은 보내지 않는다")
    void recordAudit_sendsTheBatch() {
        hub.stubFor(post(urlEqualTo(AUDIT)).willReturn(okJson("{\"accepted\":2,\"duplicates\":0}")));
        Instant at = Instant.parse("2026-12-06T08:30:15.123Z");
        IssuerAuditEvent issued = IssuerAuditEvent.of(IssuerAuditEvent.TOKEN_ISSUED, at, KIM).authorization("auth-1").sourceIp("203.0.113.7")
                .with("grant", "authorization_code").build();
        IssuerAuditEvent denied = IssuerAuditEvent.ofClient(IssuerAuditEvent.TOKEN_DENIED, at.plusMillis(1), null).failure("hub 가 거부했다").build();

        gateway.recordAudit(List.of(issued, denied));
        gateway.recordAudit(List.of());

        List<LoggedRequest> sent = hub.findAll(postRequestedFor(urlEqualTo(AUDIT)));
        assertThat(sent).hasSize(1);
        String expected = """
                {"events":[
                  {"id":"%s","occurredAt":"2026-12-06T08:30:15.123Z","action":"OIDC_TOKEN_ISSUED","outcome":"SUCCESS","actorType":"USER",
                   "actorId":"user-kim","resourceType":"OIDC_AUTHORIZATION","resourceId":"auth-1","clientId":"svc-a","sourceIp":"203.0.113.7",
                   "metadata":{"sid":"sid-1","grant":"authorization_code"}},
                  {"id":"%s","occurredAt":"2026-12-06T08:30:15.124Z","action":"OIDC_TOKEN_DENIED","outcome":"FAILURE","actorType":"AGENCY",
                   "detail":"hub 가 거부했다"}]}
                """.formatted(issued.id(), denied.id());
        // 순서도 여분의 칸도 본다 — 여기 없는 칸(토큰 · sub)이 실려 나가면 실패한다
        hub.verify(postRequestedFor(urlEqualTo(AUDIT)).withRequestBody(equalToJson(expected, false, false)));
        LoggedRequest request = sent.get(0);
        assertThat(new String(request.getBody(), StandardCharsets.UTF_8)).contains("hub 가 거부했다").doesNotContain("pairwise-kim");
        assertThat(request.getHeader("Content-Type")).startsWith("application/json");
        assertThat(request.getHeader("X-Internal-Caller")).isEqualTo("idem-gate");
        assertThat(request.getHeader("X-Internal-Ts")).isEqualTo(Long.toString(T0.getEpochSecond()));
        assertThat(request.getHeader("X-Internal-Sig")).as("서명은 보낸 본문의 해시를 묶는다").isEqualTo(expectedSignature(request));
    }

    @Test
    @DisplayName("감사 전달의 답 — 200 만 받은 것이다. 400 은 '읽지 못한다'(하나씩 다시 보낼 일), 그 밖(3xx · 401 · 404 · 422 · 5xx · 연결 실패 · 읽을 수 없는 답)은 "
            + "'닿지 않는다'(나중에 다시 보낼 일)")
    void recordAudit_answers() {
        List<IssuerAuditEvent> one = List.of(IssuerAuditEvent.ofClient(IssuerAuditEvent.TOKEN_DENIED, T0, "svc-a").failure("invalid_grant").build());

        hub.stubFor(post(urlEqualTo(AUDIT)).willReturn(aResponse().withStatus(400)));
        assertThatThrownBy(() -> gateway.recordAudit(one)).isInstanceOf(AuditRejectedException.class);

        for (int status : new int[] {204, 302, 401, 403, 404, 409, 422, 500, 502, 503}) {
            hub.stubFor(post(urlEqualTo(AUDIT)).willReturn(aResponse().withStatus(status).withHeader("Location", "https://elsewhere.example/")));
            assertThatThrownBy(() -> gateway.recordAudit(one)).as("%d", status).isInstanceOf(HubUnavailableException.class);
        }
        hub.stubFor(post(urlEqualTo(AUDIT)).willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));
        assertThatThrownBy(() -> gateway.recordAudit(one)).isInstanceOf(HubUnavailableException.class);
        hub.stubFor(post(urlEqualTo(AUDIT)).willReturn(aResponse().withStatus(200).withBody("<html>로그인</html>")));
        assertThatThrownBy(() -> gateway.recordAudit(one)).isInstanceOf(HubUnavailableException.class);

        // 200 이면 받은 것이다 — 새것인지 이미 있던 것인지는 hub 가 센다
        hub.stubFor(post(urlEqualTo(AUDIT)).willReturn(okJson("{\"accepted\":0,\"duplicates\":1}")));
        gateway.recordAudit(one);
    }
}
