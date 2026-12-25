package io.github.hipstermin.idem.gate.issuer;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.hipstermin.idem.gate.QSignApplication;
import io.github.hipstermin.idem.gate.issuer.IssuerFlowSupport.Browser;
import io.github.hipstermin.idem.gate.issuer.IssuerFlowSupport.Resp;
import io.github.hipstermin.idem.gate.issuer.audit.IssuerAuditEvent;
import io.github.hipstermin.idem.gate.issuer.audit.IssuerAuditRelay;
import io.github.hipstermin.idem.gate.issuer.hub.LoginOutcome;
import io.github.hipstermin.idem.gate.issuer.login.LoginTxStore;
import io.github.hipstermin.idem.gate.issuer.login.RedisLoginTxStore;
import io.github.hipstermin.idem.gateslim.SlimIssuerGate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * 발급 엔진의 약속을 <b>gate 전체</b>에서 — 실제 애플리케이션 구성(기존 필터 · 컨트롤러 전부)에 실제 PostgreSQL(인가 상태 · 서명 키)과
 * 실제 Redis(로그인 왕복), 로컬 마스터 키 봉인을 붙이고, hub 만 대역이다. 작은 구성의 테스트({@link IssuerFlowTest})와 같은 약속을 돌린 다음, gate 전체에서만
 * 볼 수 있는 것을 더 본다(기존 경로, 보안 헤더의 겹침).
 * {@code @Tag("integration")} — {@code ./gradlew :idem-gate:integrationTest}(Docker 필요).
 */
@Tag("integration")
@SpringBootTest(classes = {QSignApplication.class, IssuerFlowPostgresIntegrationTest.HubIsAStub.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "idem.gate.issuer.enabled=true", "idem.gate.issuer.issuer=" + IssuerFlowSupport.ISSUER,
        "idem.kms.enabled=true", "idem.kms.provider=local", "idem.kms.local.master-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",   // 시험용 32바이트
        "idem.gate.hub.internal-sig-secret=flow-it-secret",       // 발급 엔진을 켜면 있어야 뜬다(쓰이지는 않는다 — hub 는 대역)
        "idem.gate.issuer.backchannel-logout.allow-loopback=true",           // 로그아웃 토큰을 받는 RP 는 이 테스트가 루프백에 띄운 것이다(개발 · 테스트 전용 스위치)
        "idem.kafka.enabled=false",
        "idem.trusted-proxies=1",                // 2e-4b: 앞단 프록시 한 겹 — X-Forwarded-For 의 마지막 값이 요청을 보낸 쪽이다(헤더 없이 오면 소켓의 주소)
        "server.forward-headers-strategy=none",  // 겹 수 규칙은 웹 서버의 전달 헤더 처리와 함께 쓰지 못한다 — 어디서 돌려도(Kubernetes 안에서도) 꺼 둔다
        "management.health.redis.enabled=false"})
@DisplayName("발급 엔진 — gate 전체 + 실제 PostgreSQL · Redis(hub 만 대역): 같은 흐름, 그리고 로그인 왕복의 저장, 기존 경로와 보안 헤더")
class IssuerFlowPostgresIntegrationTest extends IssuerFlowContract {

    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"))
                    .withDatabaseName("idem").withUsername("idem").withPassword("idem")
                    .waitingFor(Wait.forListeningPort());

    /** 로그인 왕복의 저장소 — 메모리 구현이 아니라 실제 구현({@code RedisLoginTxStore})으로 같은 흐름을 돌린다 */
    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

    static {
        POSTGRES.start();
        REDIS.start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            POSTGRES.stop();
            REDIS.stop();
        }));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=idem_gate");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @TestConfiguration
    static class HubIsAStub {

        @Bean
        @Primary
        HubStub hubStub() {
            return new HubStub();
        }

        @Bean
        SlimIssuerGate.SessionCounter sessionCounter() {
            return new SlimIssuerGate.SessionCounter();
        }
    }

    @Value("${local.server.port}") int port;
    @Autowired HubStub hub;
    @Autowired JdbcTemplate jdbc;
    @Autowired SlimIssuerGate.SessionCounter sessions;
    @Autowired LoginTxStore txs;
    @Autowired StringRedisTemplate redis;
    @Autowired IssuerAuditRelay auditRelay;

    @Override
    String base() {
        return "http://localhost:" + port;
    }

    @Override
    HubStub hub() {
        return hub;
    }

    @Override
    String storedAuthorizations() {
        List<String> rows = new ArrayList<>(jdbc.queryForList("SELECT row_to_json(a)::text FROM idem_gate.oidc_authorization a ORDER BY id", String.class));
        rows.addAll(jdbc.queryForList("SELECT row_to_json(c)::text FROM idem_gate.oidc_refresh_consumed c ORDER BY token_hash", String.class));
        return String.join("\n", rows);
    }

    @Override
    int httpSessionsCreated() {
        return sessions.created.get();
    }

    @Override
    String sigSecret() {
        return "flow-it-secret";
    }

    /**
     * 이 구성의 감사는 실제 길을 전부 지난다 — 사건이 줄(표)에 적히고, 보내는 쪽이 집어 hub(대역)로 넘긴 뒤 지운다.
     * 줄이 빌 때까지 기다린 뒤 hub 가 받은 것을 준다.
     */
    @Override
    List<IssuerAuditEvent> audited() {
        drainAuditOutbox();
        return List.copyOf(hub.audits);
    }

    @Override
    void forgetAudited() {
        hub.auditDown = false;
        drainAuditOutbox();
        hub.audits.clear();
    }

    private int auditOutboxRows() {
        return jdbc.queryForObject("SELECT count(*) FROM idem_gate.issuer_audit_outbox", Integer.class);
    }

    private void drainAuditOutbox() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (auditOutboxRows() > 0 && System.nanoTime() < deadline) {
            auditRelay.wake();
            try {
                Thread.sleep(30);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        assertThat(auditOutboxRows()).as("감사 줄이 비지 않는다 — hub 로 넘어가지 않았다").isZero();
    }

    /** 프록시를 거쳐 온 토큰 요청 — {@code forwardedFor} 의 마지막 값이 프록시가 붙인 주소다. */
    private java.net.http.HttpResponse<String> tokenVia(String forwardedFor, String clientId, String secret) throws Exception {
        java.net.http.HttpRequest request = java.net.http.HttpRequest.newBuilder(java.net.URI.create(base() + "/oauth2/token"))
                .header("Content-Type", "application/x-www-form-urlencoded").header("X-Forwarded-For", forwardedFor)
                .header("Authorization", "Basic " + java.util.Base64.getEncoder().encodeToString((clientId + ":" + secret).getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString("grant_type=refresh_token&refresh_token=no-such-token")).build();
        return java.net.http.HttpClient.newHttpClient().send(request, java.net.http.HttpResponse.BodyHandlers.ofString());
    }

    @Test
    @DisplayName("client 인증 실패는 한 주소에서 분당 한도(30)까지만 감사에 적힌다 — 넘긴 실패에도 답은 같고(401), 그 주소의 맞는 secret 은 그대로 인증을 지난다"
            + "(같은 주소를 쓰는 다른 기관이 막히지 않는다). 주소는 프록시가 붙인 값이다 — 요청이 앞에 적어 보낸 값을 바꿔도 같은 주소로 센다")
    void clientAuthFailuresAreAuditedUpToTheBudgetPerAddress() throws Exception {
        while (java.time.Instant.now().getEpochSecond() % 60 > 45) Thread.sleep(500);        // 창(분)의 경계를 걸치지 않게
        String address = "198.51.100.77";
        for (int i = 0; i < 35; i++) {
            assertThat(tokenVia("203.0.113." + i + ", " + address, "svc-a", "wrong-secret-" + i).statusCode()).as("%d번째", i + 1).isEqualTo(401);
        }

        // 실패를 한도보다 많이 낸 주소에서도 맞는 secret 은 인증을 지난다 — 요청의 잘못(모르는 refresh 토큰)으로 답한다
        assertThat(tokenVia("203.0.113.200, " + address, "svc-a", SECRET_A).statusCode()).isEqualTo(400);
        // 다른 주소의 실패는 따로 센다 — 한도를 넘긴 주소를 앞에 적어 보내도
        assertThat(tokenVia(address + ", 198.51.100.78", "svc-a", "wrong-secret").statusCode()).isEqualTo(401);

        // 감사에는 그 주소의 실패가 30건만 남는다
        assertThat(audited(IssuerAuditEvent.CLIENT_AUTH_FAILED)).filteredOn(e -> address.equals(e.sourceIp())).hasSize(30);
        assertThat(audited(IssuerAuditEvent.CLIENT_AUTH_FAILED)).filteredOn(e -> "198.51.100.78".equals(e.sourceIp())).hasSize(1);
        assertThat(redis.keys("idem:gate:issuer-rl:authfail:" + address + ":*")).hasSize(1);
    }

    @Test
    @DisplayName("로그인 왕복은 Redis 에 있다 — 10분 안에 사라지는 열쇠 둘(왕복 · 결과)이고, 쿠키의 값이 아니라 해시가 들어가며, 쓰이고 나면 둘 다 없다")
    void loginRoundTripLivesInRedisAndLeavesNothingBehind() throws Exception {
        assertThat(txs).isInstanceOf(RedisLoginTxStore.class);
        Browser browser = new Browser(base());
        String tx = startLogin(browser, authorizeUrl("svc-a", RP_A, "st-redis"));
        String key = "idem:gate:oidc:tx:{" + tx + "}";

        String stored = redis.opsForValue().get(key);
        assertThat(stored).contains("\"clientId\":\"svc-a\"", "st-redis");
        assertThat(stored).doesNotContain(browser.cookies.get("__Host-idem_oidc_tx_" + tx));       // 쿠키 값은 브라우저에만 있다
        assertThat(redis.getExpire(key, TimeUnit.SECONDS)).isBetween(590L, 600L);
        assertThat(redis.hasKey(key + ":outcome")).isFalse();

        Resp back = browser.get("/oidc/login/callback?tx=" + tx + "&code=" + hub.finish(tx, LoginOutcome.success(kim("svc-a", "sid-redis"))));
        assertThat(back.status()).isEqualTo(302);
        assertThat(redis.opsForValue().get(key + ":outcome")).contains("\"sid\":\"sid-redis\"");
        assertThat(redis.getExpire(key + ":outcome", TimeUnit.SECONDS)).isBetween(1L, 600L);       // 결과는 왕복보다 오래 살지 않는다

        assertThat(browser.get(back.location()).query()).containsKey("code");
        assertThat(redis.hasKey(key)).isFalse();
        assertThat(redis.hasKey(key + ":outcome")).isFalse();
    }

    @Test
    @DisplayName("발급 엔진을 켜도 기존 경로는 그대로다 — 서명 없는 내부 API 는 거절되고(401 — 있는 경로든 없는 경로든), 없는 경로는 404 다"
            + "(2h-2 에서 없어진 Keycloak 세션 종료 API 도 — 서명한 요청으로 본다)")
    void existingPathsAnswerAsBefore() throws Exception {
        // 내부 경로는 서명 없는 요청에 무엇이 있는지 말하지 않는다(2.0 fix-12 — 문이 컨트롤러 앞에 있다)
        assertThat(IssuerFlowSupport.postJson(base(), "/api/v1/internal/session/logout", "{}").status()).as("서명 없는 요청 — 없는 경로").isEqualTo(401);
        assertThat(IssuerFlowSupport.postJson(base(), "/api/v1/internal/oidc/session-end", "{\"sid\":\"x\"}").status()).as("서명 없는 세션 종료 통지").isEqualTo(401);
        assertThat(IssuerFlowSupport.postJson(base(), "/api/v1/auth/broker-input", "{}").status()).as("1.x 의 인증 입력은 없어졌다(fix-16)").isEqualTo(404);
        // 서명한 요청으로 보면 Keycloak 세션 종료 API 는 없다
        assertThat(IssuerFlowSupport.postJson(base(), "/api/v1/internal/session/logout", "{}", hubSignature("/api/v1/internal/session/logout", "{}")).status())
                .as("Keycloak 세션 종료 API 는 없다").isEqualTo(404);
        assertThat(IssuerFlowSupport.get(base(), "/no/such/path", null).status()).isEqualTo(404);
        assertThat(IssuerFlowSupport.get(base(), "/realms/other/.well-known/openid-configuration", null).status()).isEqualTo(404);
        assertThat(IssuerFlowSupport.get(base(), "/api/v1/auth/a%2Fb", null).status()).isEqualTo(400);
    }

    @Test
    @DisplayName("발급 엔드포인트의 응답에도 gate 의 보안 헤더가 붙는다 — 한 번씩만(Spring Security 의 것과 겹치지 않는다). 토큰 응답은 저장되지 않는다")
    void securityHeadersOnIssuerEndpoints() throws Exception {
        Resp discovery = IssuerFlowSupport.get(base(), "/.well-known/openid-configuration", null);
        Resp token = IssuerFlowSupport.post(base(), "/oauth2/token", "svc-a", SECRET_A, Map.of("grant_type", "refresh_token", "refresh_token", "x"));

        for (Resp response : List.of(discovery, token)) {
            for (String header : List.of("x-content-type-options", "x-frame-options", "strict-transport-security", "content-security-policy",
                    "referrer-policy")) {
                assertThat(response.headers().get(header)).as(header).hasSize(1);
            }
        }
        assertThat(String.join(",", token.headers().get("cache-control"))).contains("no-store");
    }

    @Test
    @DisplayName("감사 사건은 줄(표)을 거쳐 hub 로 간다 — hub 에 닿지 않는 동안에도 토큰은 나가고 사건은 줄에 남는다(토큰 없이). 돌아오면 넘어가고 줄이 빈다")
    void auditEventsWaitInTheOutboxWhileHubIsUnreachable() throws Exception {
        hub.auditDown = true;
        Map<String, Object> tokens = tokensForA("sid-outbox-0123456789abcdef");            // 감사가 밀려도 발급은 된다

        List<Map<String, Object>> rows = jdbc.queryForList("SELECT id, action, outcome, actor_type, actor_id, client_id FROM idem_gate.issuer_audit_outbox");
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)).containsEntry("action", "OIDC_TOKEN_ISSUED").containsEntry("outcome", "SUCCESS").containsEntry("actor_type", "USER")
                .containsEntry("actor_id", "user-kim").containsEntry("client_id", "svc-a");
        String id = (String) rows.get(0).get("id");
        String row = jdbc.queryForObject("SELECT row_to_json(o)::text FROM idem_gate.issuer_audit_outbox o WHERE id = ?", String.class, id);
        assertThat(row).contains("sid-outbox-0123456789abcdef")
                .doesNotContain((String) tokens.get("access_token"), (String) tokens.get("refresh_token"), (String) tokens.get("id_token"));

        // 보내 본다 — hub 가 받지 않는다. 줄은 남고 횟수가 오른다
        for (int i = 0; i < 200 && attempts(id) == 0; i++) {
            auditRelay.wake();
            Thread.sleep(30);
        }
        assertThat(attempts(id)).isEqualTo(1);
        assertThat(hub.audits).isEmpty();
        assertThat(jdbc.queryForObject("SELECT last_error FROM idem_gate.issuer_audit_outbox WHERE id = ?", String.class, id)).isNotBlank();

        // hub 가 돌아왔다 — 다시 할 때(5초 뒤)가 되면 간다
        hub.auditDown = false;
        List<IssuerAuditEvent> arrived = audited();
        assertThat(arrived).extracting(IssuerAuditEvent::id).containsExactly(id);
        assertThat(arrived.get(0).metadata()).containsEntry("sid", "sid-outbox-0123456789abcdef").containsEntry("grant", "authorization_code");
    }

    private int attempts(String id) {
        return jdbc.queryForObject("SELECT attempts FROM idem_gate.issuer_audit_outbox WHERE id = ?", Integer.class, id);
    }
}
