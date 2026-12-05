package io.github.hipstermin.idem.hub.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import io.github.hipstermin.idem.hub.oidc.client.OidcClientSecretStore;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 2.0 PR-2.0-2d-1: 자체 발급 엔진(gate)의 client — secret 해시의 보관·회전(실제 PostgreSQL)과 gate 가 묻는 내부 API.
 * 전환기에는 secret 을 Keycloak 이 만들므로 Keycloak 은 WireMock 이다.
 *
 * <p>테스트 인스턴스는 클래스에 하나다 — 관리자 로그인을 한 번만 한다. 메서드마다 새로 로그인하면 TOTP 재사용 방지 때문에
 * 네 번째 로그인부터 다음 30초 구간을 기다린다(이 클래스가 그렇게 4분 넘게 걸렸다).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("2.0 — 표준 OIDC client: secret 해시 보관·회전과 gate 가 묻는 내부 API 통합 테스트 (PostgreSQL · Keycloak WireMock)")
class OidcClientApiIntegrationTest extends IntegrationTestBase {

    private static final String SIG_SECRET = "integration-test-internal-sig-secret";
    private static final String CODE = "IT_2D1_OIDC";
    private static final String HANDOFF = "IT_2D1_DIRECT";
    private static final String CLIENTS = "/admin/realms/idem/clients";
    private static final String KC_UUID = "uuid-2d1";
    private static final Instant T0 = Instant.parse("2026-12-05T00:00:00Z");

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("idem.hub.keycloak.base-url", () -> "http://localhost:" + wireMockServer.port());
        registry.add("idem.hub.keycloak.realm", () -> "idem");
        registry.add("idem.hub.oidc-rp.provisioner.client-secret", () -> "it-provisioner-secret");
        registry.add("idem.hub.oidc-rp.issuer", () -> "https://sso.example.org/realms/idem");
        registry.add("idem.hub.gate.internal-sig-secret", () -> SIG_SECRET);
    }

    @LocalServerPort int port;
    @Autowired TestRestTemplate rest;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper om;
    @Autowired OidcClientSecretStore store;

    @BeforeEach
    void setUp() {
        WireMock.configureFor("localhost", wireMockServer.port());
        wireMockServer.resetAll();
        for (String code : List.of(CODE, HANDOFF)) {
            jdbc.update("DELETE FROM idem_hub.agency_meta_history WHERE agency_code = ?", code);
            jdbc.update("DELETE FROM idem_hub.agency_meta WHERE agency_code = ?", code);     // secret 행은 FK 가 함께 지운다
        }
        // Keycloak admin API: 토큰 → client 없음 → 생성(201) → 그 뒤로는 있음. 갱신(PUT)은 언제나 204
        stubFor(post(urlEqualTo("/realms/idem/protocol/openid-connect/token")).willReturn(json(200, "{\"access_token\":\"prov-tok\",\"expires_in\":300}")));
        stubFor(get(urlPathEqualTo(CLIENTS)).inScenario("kc").whenScenarioStateIs(Scenario.STARTED).willReturn(json(200, "[]")));
        stubFor(post(urlEqualTo(CLIENTS)).inScenario("kc").whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(201).withHeader("Location", "http://kc" + CLIENTS + "/" + KC_UUID)).willSetStateTo("created"));
        stubFor(get(urlPathEqualTo(CLIENTS)).inScenario("kc").whenScenarioStateIs("created")
                .willReturn(json(200, "[{\"id\":\"" + KC_UUID + "\",\"clientId\":\"idem-svc-" + CODE + "\",\"enabled\":true,"
                        + "\"redirectUris\":[\"https://rp.example.org/cb\"]}]")));
        stubFor(put(urlEqualTo(CLIENTS + "/" + KC_UUID)).willReturn(aResponse().withStatus(204)));
        stubFor(get(urlEqualTo(CLIENTS + "/" + KC_UUID + "/protocol-mappers/models"))
                .willReturn(json(200, "[{\"name\":\"idem-identity-provider\"},{\"name\":\"idem-service\"}]")));
    }

    // ── 저장소 (실제 PostgreSQL) ─────────────────────────────────────────────────

    @Test
    @DisplayName("저장소: 첫 secret → 겹침 회전(둘) → 겹침이 끝나면 하나")
    void store_overlapKeepsThePreviousUntilItExpires() {
        putProfile(HANDOFF, directProfile());
        assertThat(store.liveHashes(HANDOFF, T0)).isEmpty();

        store.replace(HANDOFF, "h1", Duration.ZERO, "admin", T0);
        assertThat(store.liveHashes(HANDOFF, T0)).containsExactly("h1");

        Instant t1 = T0.plusSeconds(600);
        store.replace(HANDOFF, "h2", Duration.ofHours(24), "admin", t1);
        assertThat(store.liveHashes(HANDOFF, t1)).as("지금의 것이 먼저").containsExactly("h2", "h1");
        assertThat(store.liveHashes(HANDOFF, t1.plus(Duration.ofHours(24)).minusSeconds(1))).containsExactly("h2", "h1");
        assertThat(store.liveHashes(HANDOFF, t1.plus(Duration.ofHours(24)))).as("겹침이 끝난 순간부터 옛 secret 은 받지 않는다").containsExactly("h2");
    }

    @Test
    @DisplayName("저장소: 겹치는 옛 secret 은 바로 앞의 하나뿐이다 — 그보다 오래된 것은 회전하는 순간 끝난다")
    void store_onlyOnePreviousSecretOverlaps() {
        putProfile(HANDOFF, directProfile());
        store.replace(HANDOFF, "h1", Duration.ZERO, "admin", T0);
        store.replace(HANDOFF, "h2", Duration.ofHours(24), "admin", T0.plusSeconds(60));
        store.replace(HANDOFF, "h3", Duration.ofHours(24), "admin", T0.plusSeconds(120));

        assertThat(store.liveHashes(HANDOFF, T0.plusSeconds(180))).containsExactly("h3", "h2");
        assertThat(rows(HANDOFF)).isEqualTo(2);
    }

    @Test
    @DisplayName("저장소: 겹침 0 은 옛 secret 을 전부 그 자리에서 끝낸다(겹침 중이던 것도)")
    void store_zeroOverlapEndsEverythingOld() {
        putProfile(HANDOFF, directProfile());
        store.replace(HANDOFF, "h1", Duration.ZERO, "admin", T0);
        store.replace(HANDOFF, "h2", Duration.ofHours(24), "admin", T0.plusSeconds(60));
        store.replace(HANDOFF, "h3", Duration.ZERO, "admin", T0.plusSeconds(120));

        assertThat(store.liveHashes(HANDOFF, T0.plusSeconds(120))).containsExactly("h3");
        assertThat(rows(HANDOFF)).isEqualTo(1);
    }

    @Test
    @DisplayName("저장소: 등록되지 않은 서비스에는 secret 을 두지 못한다")
    void store_unknownServiceIsRejected() {
        assertThatThrownBy(() -> store.replace("IT_2D1_NOPE", "h1", Duration.ZERO, "admin", T0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(rows("IT_2D1_NOPE")).isZero();
    }

    @Test
    @DisplayName("저장소: 같은 서비스를 동시에 회전해도 지금의 secret 은 하나다 — 실패하는 회전이 없다")
    void store_concurrentRotationsKeepOneCurrentSecret() throws Exception {
        putProfile(HANDOFF, directProfile());
        store.replace(HANDOFF, "h0", Duration.ZERO, "admin", T0);
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (int round = 0; round < 5; round++) {
                CountDownLatch start = new CountDownLatch(1);
                List<Future<?>> rotations = new ArrayList<>();
                for (int i = 0; i < threads; i++) {
                    String hash = "r" + round + "-" + i;
                    rotations.add(pool.submit(() -> {
                        start.await();
                        store.replace(HANDOFF, hash, Duration.ofHours(1), "admin", Instant.now());
                        return null;
                    }));
                }
                start.countDown();
                for (Future<?> rotation : rotations) rotation.get(30, TimeUnit.SECONDS);      // 하나라도 던지면 여기서 드러난다

                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM idem_hub.oidc_client_secret WHERE service_code = ? AND expires_at IS NULL",
                        Integer.class, HANDOFF)).as("라운드 %d: 지금의 secret", round).isEqualTo(1);
                assertThat(rows(HANDOFF)).as("라운드 %d: 지금의 것 + 바로 앞의 것", round).isEqualTo(2);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("저장소: 서비스를 지우면 그 secret 도 사라진다(FK)")
    void store_deletingTheServiceDeletesItsSecrets() {
        putProfile(HANDOFF, directProfile());
        store.replace(HANDOFF, "h1", Duration.ZERO, "admin", T0);
        jdbc.update("DELETE FROM idem_hub.agency_meta_history WHERE agency_code = ?", HANDOFF);
        jdbc.update("DELETE FROM idem_hub.agency_meta WHERE agency_code = ?", HANDOFF);

        assertThat(rows(HANDOFF)).isZero();
    }

    // ── gate 가 묻는 내부 API ────────────────────────────────────────────────────

    @Test
    @DisplayName("내부 API: 서명이 없거나 틀리면 답하지 않는다 — client 가 있는지도 알려 주지 않는다")
    void api_requiresTheInternalSignature() {
        putProfile(CODE, oidcProfile("ACTIVE", ""));
        rotate("", "kc-secret-1");

        HttpHeaders none = new HttpHeaders();
        none.set("X-Correlation-Id", UUID.randomUUID().toString());
        HttpHeaders wrongKey = signed("another-internal-secret-of-32-chars!!");
        HttpHeaders garbage = signed(SIG_SECRET);
        garbage.set("X-Internal-Sig", "00".repeat(32));
        HttpHeaders noCorrelationId = signed(SIG_SECRET);
        noCorrelationId.remove("X-Correlation-Id");

        for (HttpHeaders headers : List.of(none, wrongKey, garbage, noCorrelationId)) {
            for (String client : List.of(CODE, "IT_2D1_NOPE")) {
                ResponseEntity<String> res = rest.exchange(url("/api/internal/v1/oidc/clients/" + client), HttpMethod.GET, new HttpEntity<>(headers), String.class);
                assertThat(res.getStatusCode().value()).as("client=%s body=%s", client, res.getBody()).isEqualTo(422);
                assertThat(res.getBody()).contains("E-IDP-403").doesNotContain("secretHashes").doesNotContain("redirectUris");
            }
        }
    }

    @Test
    @DisplayName("내부 API: 없는 서비스 · Handoff 로 붙는 서비스 · 코드 꼴이 아닌 값은 404 다")
    void api_unknownClientsAre404() {
        putProfile(HANDOFF, directProfile());
        for (String client : List.of("IT_2D1_NOPE", HANDOFF, "idem-svc-" + CODE + "x", "A", "AG%20X")) {
            ResponseEntity<String> res = client(client);
            assertThat(res.getStatusCode().value()).as("client=%s body=%s", client, res.getBody()).isEqualTo(404);
            assertThat(res.getBody()).as("404 에는 본문이 없다").isNull();
        }
    }

    @Test
    @DisplayName("내부 API: 표준 OIDC 프로파일이 곧 client 다 — 응답의 모양(gate 와의 계약)")
    void api_clientContract() throws Exception {
        putProfile(CODE, """
                {"schemaVersion":1,
                 "service":{"code":"IT_2D1_OIDC","name":"2d-1 OIDC 기관","status":"ACTIVE"},
                 "protocol":{"type":"OIDC_RP","oidc":{"redirectUris":["https://rp.example.org/cb","https://rp.example.org/cb2"],
                                                   "postLogoutRedirectUris":["https://rp.example.org/bye"],
                                                   "backchannelLogoutUri":"https://rp.example.org/bc",
                                                   "clientAuthMethod":"CLIENT_SECRET_POST"}},
                 "policy":{"minAuthLevel":"L1","session":{"idleMinutes":15,"absoluteMinutes":240}}}
                """);
        rotate("", "kc-secret-1");

        ResponseEntity<String> res = client(CODE);

        assertThat(res.getStatusCode().value()).as(res.getBody()).isEqualTo(200);
        assertThat(res.getHeaders().getCacheControl()).isEqualTo("no-store");
        JsonNode body = om.readTree(res.getBody());
        assertThat(body.propertyNames()).containsExactlyInAnyOrder("clientId", "serviceCode", "active", "clientAuthMethod",
                "secretHashes", "redirectUris", "postLogoutRedirectUris", "backchannelLogoutUri", "sessionPolicy");
        assertThat(body.path("clientId").asString()).isEqualTo(CODE);
        assertThat(body.path("serviceCode").asString()).isEqualTo(CODE);
        assertThat(body.path("active").asBoolean()).isTrue();
        assertThat(body.path("clientAuthMethod").asString()).isEqualTo("client_secret_post");
        assertThat(texts(body.path("secretHashes"))).containsExactly(sha256("kc-secret-1"));
        assertThat(texts(body.path("redirectUris"))).containsExactly("https://rp.example.org/cb", "https://rp.example.org/cb2");
        assertThat(texts(body.path("postLogoutRedirectUris"))).containsExactly("https://rp.example.org/bye");
        assertThat(body.path("backchannelLogoutUri").asString()).isEqualTo("https://rp.example.org/bc");
        assertThat(body.path("sessionPolicy").toString()).isEqualTo("{\"idleMinutes\":15,\"absoluteMinutes\":240}");
    }

    @Test
    @DisplayName("내부 API: 꺼진 서비스는 active=false 로 답한다 — secret 을 발급하기 전이면 해시가 비어 있다")
    void api_inactiveServiceAndNoSecretYet() throws Exception {
        putProfile(CODE, oidcProfile("INACTIVE", ""));

        JsonNode body = om.readTree(client(CODE).getBody());

        assertThat(body.path("active").asBoolean()).isFalse();
        assertThat(body.path("clientAuthMethod").asString()).isEqualTo("client_secret_basic");
        assertThat(body.path("secretHashes").isArray()).isTrue();
        assertThat(body.path("secretHashes")).isEmpty();
        assertThat(body.has("backchannelLogoutUri")).isFalse();
        assertThat(body.has("sessionPolicy")).isFalse();
    }

    // ── 관리 API 의 회전 → 해시 ──────────────────────────────────────────────────

    @Test
    @DisplayName("회전: secret 은 응답에서 한 번 보이고 hub 에는 해시만 남는다 — 겹침을 주면 옛 것과 함께, 주지 않으면 새 것만")
    void rotation_storesOnlyTheHash() throws Exception {
        putProfile(CODE, oidcProfile("ACTIVE", ""));

        assertThat(rotate("", "kc-secret-1").path("clientSecret").asString()).isEqualTo("kc-secret-1");
        assertThat(hashes()).containsExactly(sha256("kc-secret-1"));
        assertThat(jdbc.queryForList("SELECT secret_hash FROM idem_hub.oidc_client_secret WHERE service_code = ?", String.class, CODE))
                .as("원문은 어디에도 없다").containsExactly(sha256("kc-secret-1"));
        assertThat(jdbc.queryForObject("SELECT created_by FROM idem_hub.oidc_client_secret WHERE service_code = ?", String.class, CODE))
                .as("누가 회전했는지 남는다").isNotBlank();

        rotate("?overlapHours=24", "kc-secret-2");
        assertThat(hashes()).containsExactly(sha256("kc-secret-2"), sha256("kc-secret-1"));

        rotate("", "kc-secret-3");
        assertThat(hashes()).as("기본은 겹침 없음 — 옛 secret 은 그 자리에서 끝난다").containsExactly(sha256("kc-secret-3"));
    }

    @Test
    @DisplayName("회전: overlapHours 가 범위(0~168) 밖이면 400 이고 아무것도 바뀌지 않는다 — Keycloak 의 secret 도 그대로다")
    void rotation_overlapOutOfRangeChangesNothing() throws Exception {
        putProfile(CODE, oidcProfile("ACTIVE", ""));
        rotate("", "kc-secret-1");
        wireMockServer.resetRequests();

        for (String query : List.of("?overlapHours=-1", "?overlapHours=169")) {
            stubFor(post(urlEqualTo(CLIENTS + "/" + KC_UUID + "/client-secret")).willReturn(json(200, "{\"type\":\"secret\",\"value\":\"must-not-be-issued\"}")));
            ResponseEntity<String> res = rest.exchange(url("/api/v1/admin/services/" + CODE + "/oidc-client/secret" + query), HttpMethod.POST,
                    new HttpEntity<>(adminHeaders(rest, url(""))), String.class);
            assertThat(res.getStatusCode().value()).as(res.getBody()).isEqualTo(400);
            assertThat(res.getBody()).contains("E-IDO-113");
        }
        wireMockServer.verify(0, postRequestedFor(urlEqualTo(CLIENTS + "/" + KC_UUID + "/client-secret")));
        assertThat(hashes()).containsExactly(sha256("kc-secret-1"));
    }

    @Test
    @DisplayName("표준 OIDC 를 그만 쓰면 client 가 아니게 되고 secret 은 지워진다 — 유형을 되돌려도 옛 secret 은 되살아나지 않는다")
    void leavingOidcDeletesTheSecrets() throws Exception {
        putProfile(CODE, oidcProfile("ACTIVE", ""));
        rotate("", "kc-secret-1");
        assertThat(rows(CODE)).isEqualTo(1);

        putProfile(CODE, """
                {"schemaVersion":1,"service":{"code":"IT_2D1_OIDC","name":"2d-1 OIDC 기관"},"protocol":{"type":"DIRECT"},"policy":{"minAuthLevel":"L1"}}
                """);
        assertThat(client(CODE).getStatusCode().value()).isEqualTo(404);
        assertThat(rows(CODE)).isZero();

        putProfile(CODE, oidcProfile("ACTIVE", ""));
        assertThat(hashes()).as("다시 표준 OIDC 가 되어도 secret 은 새로 발급해야 한다").isEmpty();
    }

    // ── 도우미 ──────────────────────────────────────────────────────────────────

    private String url(String path) {
        return "http://localhost:" + port + path;
    }

    private static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder json(int status, String body) {
        return aResponse().withStatus(status).withHeader("Content-Type", "application/json").withBody(body);
    }

    private static String sha256(String secret) {
        return CryptoProviders.current().sha256Hex(secret);
    }

    private static String directProfile() {
        return """
                {"schemaVersion":1,"service":{"code":"IT_2D1_DIRECT","name":"2d-1 Handoff 기관"},"protocol":{"type":"DIRECT"},"policy":{"minAuthLevel":"L1"}}
                """;
    }

    private static String oidcProfile(String status, String extraOidc) {
        return """
                {"schemaVersion":1,
                 "service":{"code":"IT_2D1_OIDC","name":"2d-1 OIDC 기관","status":"%s"},
                 "protocol":{"type":"OIDC_RP","oidc":{"redirectUris":["https://rp.example.org/cb"]%s}},
                 "policy":{"minAuthLevel":"L1"}}
                """.formatted(status, extraOidc);
    }

    private void putProfile(String code, String json) {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        withAdmin(h, rest, url(""));
        ResponseEntity<String> res = rest.exchange(url("/api/v1/admin/services/" + code + "/profile"), HttpMethod.PUT, new HttpEntity<>(json, h), String.class);
        assertThat(res.getStatusCode().value()).as("profile PUT body=%s", res.getBody()).isEqualTo(200);
    }

    /** 관리 API 로 secret 을 회전한다 — Keycloak(WireMock)이 {@code issued} 를 새 secret 으로 내준다. */
    private JsonNode rotate(String query, String issued) {
        stubFor(post(urlEqualTo(CLIENTS + "/" + KC_UUID + "/client-secret")).willReturn(json(200, "{\"type\":\"secret\",\"value\":\"" + issued + "\"}")));
        ResponseEntity<String> res = rest.exchange(url("/api/v1/admin/services/" + CODE + "/oidc-client/secret" + query), HttpMethod.POST,
                new HttpEntity<>(adminHeaders(rest, url(""))), String.class);
        assertThat(res.getStatusCode().value()).as("rotate body=%s", res.getBody()).isEqualTo(200);
        return om.readTree(res.getBody());
    }

    /** gate 와 같은 규격의 내부 서명 — HMAC("{cid}:{epoch}"). cid 는 hub 의 규격(36자 이내) 안이어야 한다. */
    private static HttpHeaders signed(String secret) {
        String cid = UUID.randomUUID().toString();
        HttpHeaders h = new HttpHeaders();
        h.set("X-Correlation-Id", cid);
        h.set("X-Internal-Caller", "idem-gate");
        h.set("X-Internal-Sig", CryptoProviders.current().hmacSha256Hex(secret.getBytes(StandardCharsets.UTF_8),
                cid + ":" + (System.currentTimeMillis() / 1000L)));
        return h;
    }

    private ResponseEntity<String> client(String clientId) {
        return rest.exchange(url("/api/internal/v1/oidc/clients/" + clientId), HttpMethod.GET, new HttpEntity<>(signed(SIG_SECRET)), String.class);
    }

    private List<String> hashes() {
        ResponseEntity<String> res = client(CODE);
        assertThat(res.getStatusCode().value()).as(res.getBody()).isEqualTo(200);
        return texts(om.readTree(res.getBody()).path("secretHashes"));
    }

    private static List<String> texts(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(node -> values.add(node.asString()));
        return values;
    }

    private int rows(String code) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM idem_hub.oidc_client_secret WHERE service_code = ?", Integer.class, code);
    }
}
