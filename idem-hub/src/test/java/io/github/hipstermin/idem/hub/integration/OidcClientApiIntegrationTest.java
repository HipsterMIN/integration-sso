package io.github.hipstermin.idem.hub.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
 * 표준 OIDC client — 관리 API(상태 · secret 발급)와 secret 해시의 보관·회전(실제 PostgreSQL), 그리고 gate 가 묻는 내부 API.
 *
 * <p>2.0 PR-2.0-2d-1 에서 생겼고, PR-2.0-2h-1 에서 Keycloak 대역(WireMock)을 걷어냈다 — client 는 서비스 프로파일 그 자체이고
 * secret 은 hub 가 만든다. 프로파일을 저장할 때도 secret 을 발급할 때도 바깥 시스템을 부르지 않는다.
 *
 * <p>테스트 인스턴스는 클래스에 하나다 — 관리자 로그인을 한 번만 한다. 메서드마다 새로 로그인하면 TOTP 재사용 방지 때문에
 * 네 번째 로그인부터 다음 30초 구간을 기다린다(이 클래스가 그렇게 4분 넘게 걸렸다).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("2.0 — 표준 OIDC client: 관리 API(상태 · secret 발급) · secret 해시 보관·회전 · gate 가 묻는 내부 API 통합 테스트 (PostgreSQL)")
class OidcClientApiIntegrationTest extends IntegrationTestBase {

    private static final String SIG_SECRET = "integration-test-internal-sig-secret";
    private static final String ISSUER = "https://sso.example.org";
    private static final String CODE = "IT_2D1_OIDC";
    private static final String HANDOFF = "IT_2D1_DIRECT";
    private static final Instant T0 = Instant.parse("2026-12-05T00:00:00Z");

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("idem.hub.oidc.issuer", () -> ISSUER);
        registry.add("idem.hub.gate.internal-sig-secret", () -> SIG_SECRET);
    }

    @LocalServerPort int port;
    @Autowired TestRestTemplate rest;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper om;
    @Autowired OidcClientSecretStore store;

    @BeforeEach
    void setUp() {
        wireMockServer.resetAll();     // 이 클래스는 바깥을 부르지 않는다 — 다른 클래스가 남긴 대역만 치운다
        GateSigner.attach(rest.getRestTemplate());
        for (String code : List.of(CODE, HANDOFF)) {
            jdbc.update("DELETE FROM idem_hub.agency_meta_history WHERE agency_code = ?", code);
            jdbc.update("DELETE FROM idem_hub.agency_meta WHERE agency_code = ?", code);     // secret 행은 FK 가 함께 지운다
        }
    }

    // ── 저장소 (실제 PostgreSQL) ─────────────────────────────────────────────────

    @Test
    @DisplayName("저장소: 첫 secret → 겹침 회전(둘) → 겹침이 끝나면 하나")
    void store_overlapKeepsThePreviousUntilItExpires() {
        putProfile(HANDOFF, directProfile());
        assertThat(store.liveHashes(HANDOFF, T0)).isEmpty();
        assertThat(store.currentIssuedAt(HANDOFF)).isEmpty();

        store.replace(HANDOFF, "h1", Duration.ZERO, "admin", T0);
        assertThat(store.liveHashes(HANDOFF, T0)).containsExactly("h1");
        assertThat(store.currentIssuedAt(HANDOFF)).contains(T0);

        Instant t1 = T0.plusSeconds(600);
        store.replace(HANDOFF, "h2", Duration.ofHours(24), "admin", t1);
        assertThat(store.liveHashes(HANDOFF, t1)).as("지금의 것이 먼저").containsExactly("h2", "h1");
        assertThat(store.currentIssuedAt(HANDOFF)).as("겹침 중인 옛 secret 이 아니라 지금의 것").contains(t1);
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
        rotate("");

        String path = "/api/internal/v1/oidc/clients/";
        HttpHeaders none = new HttpHeaders();
        none.set("X-Correlation-Id", UUID.randomUUID().toString());
        HttpHeaders wrongKey = signed("another-internal-secret-of-32-chars!!");
        HttpHeaders garbage = signed(SIG_SECRET);
        garbage.set("X-Internal-Sig", "v2=" + "00".repeat(32));
        // 종전 꼴(v1): HMAC(상관관계 ID:시각) — 요청의 어느 것도 묶지 않던 서명
        HttpHeaders oldForm = new HttpHeaders();
        String cid = UUID.randomUUID().toString();
        oldForm.set("X-Correlation-Id", cid);
        oldForm.set("X-Internal-Caller", "idem-gate");
        oldForm.set("X-Internal-Sig", CryptoProviders.current().hmacSha256Hex(SIG_SECRET.getBytes(StandardCharsets.UTF_8), cid + ":" + (System.currentTimeMillis() / 1000L)));
        HttpHeaders stale = signed(SIG_SECRET);
        stale.set("X-Internal-Ts", Long.toString(System.currentTimeMillis() / 1000L - 3600));

        for (HttpHeaders headers : List.of(none, wrongKey, garbage, oldForm, stale)) {
            for (String client : List.of(CODE, "IT_2D1_NOPE")) {
                ResponseEntity<String> res = rest.exchange(url(path + client), HttpMethod.GET, new HttpEntity<>(headers), String.class);
                assertThat(res.getStatusCode().value()).as("client=%s body=%s", client, res.getBody()).isEqualTo(401);
                assertThat(res.getBody()).as("있는 client 와 없는 client 의 답이 같다 — 본문이 없다").isNull();
                assertThat(res.getHeaders().getFirst("X-Internal-Responder")).as("서명을 확인하지 않은 요청에는 이름을 대지 않는다").isNull();
            }
        }
        // 2.0 fix-12: 서명은 그 경로의 것이다 — 한 client 를 묻는 서명으로 다른 client 를 묻지 못하고, 받은 요청을 그대로 다시 보내지 못한다
        HttpHeaders forNope = GateSigner.signedFor(SIG_SECRET, HttpMethod.GET, path + "IT_2D1_NOPE", null);
        assertThat(rest.exchange(url(path + CODE), HttpMethod.GET, new HttpEntity<>(forNope), String.class).getStatusCode().value())
                .as("다른 경로의 서명").isEqualTo(401);
        HttpHeaders once = GateSigner.signedFor(SIG_SECRET, HttpMethod.GET, path + CODE, null);
        ResponseEntity<String> first = rest.exchange(url(path + CODE), HttpMethod.GET, new HttpEntity<>(once), String.class);
        assertThat(first.getStatusCode().value()).isEqualTo(200);
        assertThat(first.getHeaders().getFirst("X-Internal-Responder")).as("hub 는 서명을 확인한 요청의 답에 제 이름을 붙인다").isEqualTo("idem-hub");
        assertThat(rest.exchange(url(path + CODE), HttpMethod.GET, new HttpEntity<>(once), String.class).getStatusCode().value())
                .as("같은 요청을 다시(1회용 값)").isEqualTo(401);
        // 없는 client 의 404 에도 이름이 붙는다 — gate 는 이것이 있는 404 만 "그런 client 는 없다" 로 읽는다
        ResponseEntity<String> absent = client("IT_2D1_NOPE");
        assertThat(absent.getStatusCode().value()).isEqualTo(404);
        assertThat(absent.getHeaders().getFirst("X-Internal-Responder")).isEqualTo("idem-hub");
    }

    @Test
    @DisplayName("내부 API: 없는 서비스 · Handoff 로 붙는 서비스 · 코드 꼴이 아닌 값 · 1.2 의 client_id(idem-svc-…)는 404 다")
    void api_unknownClientsAre404() {
        putProfile(HANDOFF, directProfile());
        putProfile(CODE, oidcProfile("ACTIVE", ""));
        for (String client : List.of("IT_2D1_NOPE", HANDOFF, "idem-svc-" + CODE, "idem-svc-" + CODE + "x", "A", "AG%20X")) {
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
        String secret = rotate("").path("clientSecret").asString();

        ResponseEntity<String> res = client(CODE);

        assertThat(res.getStatusCode().value()).as(res.getBody()).isEqualTo(200);
        assertThat(res.getHeaders().getCacheControl()).isEqualTo("no-store");
        JsonNode body = om.readTree(res.getBody());
        assertThat(body.propertyNames()).containsExactlyInAnyOrder("clientId", "serviceCode", "active", "clientAuthMethod",
                "secretHashes", "redirectUris", "postLogoutRedirectUris", "backchannelLogoutUri", "sessionPolicy", "requirePkce");
        assertThat(body.path("requirePkce").asBoolean()).as("프로파일이 끄지 않았으면 PKCE 는 필수다").isTrue();
        assertThat(body.path("clientId").asString()).isEqualTo(CODE);
        assertThat(body.path("serviceCode").asString()).isEqualTo(CODE);
        assertThat(body.path("active").asBoolean()).isTrue();
        assertThat(body.path("clientAuthMethod").asString()).isEqualTo("client_secret_post");
        assertThat(texts(body.path("secretHashes"))).containsExactly(sha256(secret));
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

    // ── 관리 API: 상태 ──────────────────────────────────────────────────────────

    @Test
    @DisplayName("상태: 표준 OIDC 프로파일을 저장하면 곧 client 다 — client_id 는 서비스 코드, issuer 는 gate 의 공개 주소. secret 은 발급 전이다")
    void status_profileIsTheClient() throws Exception {
        putProfile(CODE, oidcProfile("ACTIVE", ""));

        JsonNode before = status(CODE);

        assertThat(before.propertyNames()).as("발급 전에는 secretRotatedAt 이 없다")
                .containsExactlyInAnyOrder("serviceCode", "clientId", "issuer", "discoveryUrl", "provisioned", "enabled", "redirectUris", "secretIssued");
        assertThat(before.path("serviceCode").asString()).isEqualTo(CODE);
        assertThat(before.path("clientId").asString()).as("1.2 의 idem-svc-{code} 가 아니다").isEqualTo(CODE);
        assertThat(before.path("issuer").asString()).isEqualTo(ISSUER);
        assertThat(before.path("discoveryUrl").asString()).isEqualTo(ISSUER + "/.well-known/openid-configuration");
        assertThat(before.path("provisioned").asBoolean()).isTrue();
        assertThat(before.path("enabled").asBoolean()).isTrue();
        assertThat(texts(before.path("redirectUris"))).containsExactly("https://rp.example.org/cb");
        assertThat(before.path("secretIssued").asBoolean()).isFalse();

        Instant issuedAfter = Instant.now().minusSeconds(5);
        JsonNode issued = rotate("");
        JsonNode after = status(CODE);

        assertThat(after.path("secretIssued").asBoolean()).isTrue();
        assertThat(Instant.parse(after.path("secretRotatedAt").asString())).isBetween(issuedAfter, Instant.now().plusSeconds(5));
        assertThat(after.toString()).as("상태에는 secret 도 해시도 없다")
                .doesNotContain(issued.path("clientSecret").asString()).doesNotContain(sha256(issued.path("clientSecret").asString()));
    }

    @Test
    @DisplayName("상태: 꺼진 서비스는 enabled=false, 표준 OIDC 가 아닌 서비스는 provisioned=false, 없는 서비스는 403 E-AGENCY-301")
    void status_inactiveNonOidcAndUnknown() throws Exception {
        putProfile(CODE, oidcProfile("INACTIVE", ""));
        JsonNode inactive = status(CODE);
        assertThat(inactive.path("provisioned").asBoolean()).isTrue();
        assertThat(inactive.path("enabled").asBoolean()).isFalse();

        putProfile(HANDOFF, directProfile());
        JsonNode handoff = status(HANDOFF);
        assertThat(handoff.path("provisioned").asBoolean()).isFalse();
        assertThat(handoff.path("enabled").asBoolean()).isFalse();
        assertThat(handoff.path("secretIssued").asBoolean()).isFalse();
        assertThat(handoff.path("redirectUris")).isEmpty();

        ResponseEntity<String> unknown = rest.exchange(url("/api/v1/admin/services/IT_2D1_NOPE/oidc-client"), HttpMethod.GET,
                new HttpEntity<>(adminHeaders(rest, url(""))), String.class);
        assertThat(unknown.getStatusCode().value()).as(unknown.getBody()).isEqualTo(403);
        assertThat(unknown.getBody()).contains("E-AGENCY-301");
    }

    // ── 관리 API: secret 발급(회전) ──────────────────────────────────────────────

    @Test
    @DisplayName("발급: hub 가 secret 을 만든다 — 43자 base64url, 부를 때마다 다르고, 응답에서 한 번 보이고 hub 에는 해시만 남는다")
    void rotation_hubGeneratesTheSecretAndKeepsOnlyTheHash() throws Exception {
        putProfile(CODE, oidcProfile("ACTIVE", ""));

        JsonNode first = rotate("");
        String s1 = first.path("clientSecret").asString();

        assertThat(first.propertyNames()).containsExactlyInAnyOrder("serviceCode", "clientId", "clientSecret", "issuer", "discoveryUrl");
        assertThat(first.path("clientId").asString()).isEqualTo(CODE);
        assertThat(first.path("issuer").asString()).isEqualTo(ISSUER);
        assertThat(first.path("discoveryUrl").asString()).isEqualTo(ISSUER + "/.well-known/openid-configuration");
        assertThat(s1).as("32바이트의 base64url").matches("^[A-Za-z0-9_-]{43}$");
        assertThat(hashes()).containsExactly(sha256(s1));
        assertThat(jdbc.queryForList("SELECT secret_hash FROM idem_hub.oidc_client_secret WHERE service_code = ?", String.class, CODE))
                .as("원문은 어디에도 없다").containsExactly(sha256(s1));
        assertThat(jdbc.queryForObject("SELECT COALESCE(profile::text, '') FROM idem_hub.agency_meta WHERE agency_code = ?", String.class, CODE))
                .as("프로파일에도 secret 은 없다").doesNotContain(s1).doesNotContain(sha256(s1));
        assertThat(jdbc.queryForObject("SELECT created_by FROM idem_hub.oidc_client_secret WHERE service_code = ?", String.class, CODE))
                .as("누가 발급했는지 남는다").isEqualTo(AdminTestSupport.USERNAME);

        String s2 = rotate("?overlapHours=24").path("clientSecret").asString();
        assertThat(s2).matches("^[A-Za-z0-9_-]{43}$").isNotEqualTo(s1);
        assertThat(hashes()).as("겹침을 주면 옛 것과 함께 — 지금의 것이 먼저").containsExactly(sha256(s2), sha256(s1));

        String s3 = rotate("").path("clientSecret").asString();
        assertThat(s3).isNotIn(s1, s2);
        assertThat(hashes()).as("기본은 겹침 없음 — 옛 secret 은 그 자리에서 끝난다").containsExactly(sha256(s3));

        // 감사는 테스트 사이에 지우지 않는다 — 이 클래스의 다른 메서드가 남긴 줄이 있을 수 있어 "셋 이상" 으로 본다
        JsonNode audit = auditPage(CODE, "OIDC_CLIENT_SECRET_ROTATED", 3);
        assertThat(audit.path("total").asLong()).as(audit.toString()).isGreaterThanOrEqualTo(3);
        JsonNode row = audit.path("items").get(0);
        assertThat(row.path("actorId").asString()).isEqualTo(AdminTestSupport.USERNAME);
        assertThat(row.path("resourceType").asString()).isEqualTo("OIDC_CLIENT");
        assertThat(row.path("resourceId").asString()).as("client_id = 서비스 코드").isEqualTo(CODE);
        assertThat(audit.toString()).as("감사에 secret 이 남지 않는다").doesNotContain(s1).doesNotContain(s2).doesNotContain(s3);
    }

    @Test
    @DisplayName("발급: overlapHours 가 범위(0~168) 밖이면 400 이고 아무것도 바뀌지 않는다")
    void rotation_overlapOutOfRangeChangesNothing() throws Exception {
        putProfile(CODE, oidcProfile("ACTIVE", ""));
        String secret = rotate("").path("clientSecret").asString();

        for (String query : List.of("?overlapHours=-1", "?overlapHours=169")) {
            ResponseEntity<String> res = rest.exchange(url("/api/v1/admin/services/" + CODE + "/oidc-client/secret" + query), HttpMethod.POST,
                    new HttpEntity<>(adminHeaders(rest, url(""))), String.class);
            assertThat(res.getStatusCode().value()).as(res.getBody()).isEqualTo(400);
            assertThat(res.getBody()).contains("E-HUB-113").doesNotContain("clientSecret");
        }
        assertThat(hashes()).containsExactly(sha256(secret));
        assertThat(rows(CODE)).isEqualTo(1);
    }

    @Test
    @DisplayName("발급: 표준 OIDC 가 아닌 서비스에는 secret 을 내주지 않는다(400 E-HUB-121) — 없는 서비스는 403 E-AGENCY-301")
    void rotation_onlyForOidcServices() {
        putProfile(HANDOFF, directProfile());

        ResponseEntity<String> handoff = rest.exchange(url("/api/v1/admin/services/" + HANDOFF + "/oidc-client/secret"), HttpMethod.POST,
                new HttpEntity<>(adminHeaders(rest, url(""))), String.class);
        assertThat(handoff.getStatusCode().value()).as(handoff.getBody()).isEqualTo(400);
        assertThat(handoff.getBody()).contains("E-HUB-121").doesNotContain("clientSecret");
        assertThat(rows(HANDOFF)).isZero();

        ResponseEntity<String> unknown = rest.exchange(url("/api/v1/admin/services/IT_2D1_NOPE/oidc-client/secret"), HttpMethod.POST,
                new HttpEntity<>(adminHeaders(rest, url(""))), String.class);
        assertThat(unknown.getStatusCode().value()).as(unknown.getBody()).isEqualTo(403);
        assertThat(unknown.getBody()).contains("E-AGENCY-301").doesNotContain("clientSecret");
        assertThat(rows("IT_2D1_NOPE")).isZero();
    }

    @Test
    @DisplayName("발급: 꺼진 서비스에도 미리 발급해 둘 수 있다 — 켜기 전에 기관에 전달하는 순서가 된다")
    void rotation_worksBeforeTheServiceIsActivated() throws Exception {
        putProfile(CODE, oidcProfile("INACTIVE", ""));

        String secret = rotate("").path("clientSecret").asString();

        JsonNode view = om.readTree(client(CODE).getBody());
        assertThat(view.path("active").asBoolean()).isFalse();
        assertThat(texts(view.path("secretHashes"))).containsExactly(sha256(secret));

        putProfile(CODE, oidcProfile("ACTIVE", ""));
        assertThat(hashes()).as("켜도 secret 은 그대로다").containsExactly(sha256(secret));
        assertThat(status(CODE).path("enabled").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("표준 OIDC 를 그만 쓰면 client 가 아니게 되고 secret 은 지워진다 — 유형을 되돌려도 옛 secret 은 되살아나지 않는다")
    void leavingOidcDeletesTheSecrets() throws Exception {
        putProfile(CODE, oidcProfile("ACTIVE", ""));
        rotate("");
        assertThat(rows(CODE)).isEqualTo(1);

        putProfile(CODE, """
                {"schemaVersion":1,"service":{"code":"IT_2D1_OIDC","name":"2d-1 OIDC 기관"},"protocol":{"type":"DIRECT"},"policy":{"minAuthLevel":"L1"}}
                """);
        assertThat(client(CODE).getStatusCode().value()).isEqualTo(404);
        assertThat(rows(CODE)).isZero();
        assertThat(status(CODE).path("provisioned").asBoolean()).isFalse();

        putProfile(CODE, oidcProfile("ACTIVE", ""));
        assertThat(hashes()).as("다시 표준 OIDC 가 되어도 secret 은 새로 발급해야 한다").isEmpty();
        assertThat(status(CODE).path("secretIssued").asBoolean()).isFalse();
    }

    // ── 도우미 ──────────────────────────────────────────────────────────────────

    private String url(String path) {
        return "http://localhost:" + port + path;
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

    private JsonNode adminGet(String path) {
        ResponseEntity<String> res = rest.exchange(url(path), HttpMethod.GET, new HttpEntity<>(adminHeaders(rest, url(""))), String.class);
        assertThat(res.getStatusCode().value()).as("GET %s body=%s", path, res.getBody()).isEqualTo(200);
        return om.readTree(res.getBody());
    }

    private JsonNode status(String code) {
        return adminGet("/api/v1/admin/services/" + code + "/oidc-client");
    }

    /** 관리 API 로 secret 을 발급한다 — 응답의 {@code clientSecret} 이 hub 가 만든 새 secret 이다. */
    private JsonNode rotate(String query) {
        ResponseEntity<String> res = rest.exchange(url("/api/v1/admin/services/" + CODE + "/oidc-client/secret" + query), HttpMethod.POST,
                new HttpEntity<>(adminHeaders(rest, url(""))), String.class);
        assertThat(res.getStatusCode().value()).as("rotate body=%s", res.getBody()).isEqualTo(200);
        return om.readTree(res.getBody());
    }

    /** 감사는 비동기(@Async) 적재 — 잠깐 기다린다. */
    private JsonNode auditPage(String code, String action, int minTotal) throws InterruptedException {
        JsonNode page = null;
        for (int i = 0; i < 50; i++) {
            page = adminGet("/api/v1/admin/audit?agencyCode=" + code + "&action=" + action + "&size=5");
            if (page.path("total").asLong() >= minTotal) return page;
            Thread.sleep(100);
        }
        return page;
    }

    /** gate 가 다는 내부 서명(v2) — 실제 서명은 보내는 순간에 GateSigner 가 한다(메서드 · 경로 · 본문을 묶는다). */
    private static HttpHeaders signed(String secret) {
        String cid = UUID.randomUUID().toString();
        HttpHeaders h = new HttpHeaders();
        h.set("X-Correlation-Id", cid);
        GateSigner.mark(h, secret);      // 보내는 순간에 서명한다 — 메서드 · 경로 · 본문 위에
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
