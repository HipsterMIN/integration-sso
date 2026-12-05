package io.github.hipstermin.idem.gate.issuer;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.hipstermin.idem.gate.QSignApplication;
import io.github.hipstermin.idem.gate.issuer.IssuerFlowSupport.Resp;
import io.github.hipstermin.idem.gateslim.SlimIssuerGate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * 발급 엔진의 약속을 <b>gate 전체</b>에서 — 실제 애플리케이션 구성(기존 필터 · 컨트롤러 전부)에 실제 PostgreSQL(인가 상태 · 서명 키)과
 * 로컬 마스터 키 봉인을 붙이고, hub 만 대역이다. 작은 구성의 테스트({@link IssuerFlowTest})와 같은 약속을 돌린 다음, gate 전체에서만
 * 볼 수 있는 것을 더 본다(기존 경로, 보안 헤더의 겹침).
 * {@code @Tag("integration")} — {@code ./gradlew :idem-gate:integrationTest}(Docker 필요).
 */
@Tag("integration")
@SpringBootTest(classes = {QSignApplication.class, IssuerFlowPostgresIntegrationTest.HubIsAStub.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "idem.gate.issuer.enabled=true", "idem.gate.issuer.issuer=" + IssuerFlowSupport.ISSUER,
        "idem.kms.enabled=true", "idem.kms.provider=local", "idem.kms.local.master-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",   // 시험용 32바이트
        "spring.data.redis.host=127.0.0.1", "spring.data.redis.port=1",
        "idem.kafka.enabled=false", "idem.gate.oidc-front.rate-limit.enabled=false", "idem.gate.keycloak.allow-empty-client-secret=true",
        "management.health.redis.enabled=false"})
@DisplayName("발급 엔진 — gate 전체 + 실제 PostgreSQL(hub 만 대역): 같은 흐름, 그리고 기존 경로와 보안 헤더")
class IssuerFlowPostgresIntegrationTest extends IssuerFlowContract {

    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"))
                    .withDatabaseName("idem").withUsername("idem").withPassword("idem")
                    .waitingFor(Wait.forListeningPort());

    static {
        POSTGRES.start();
        Runtime.getRuntime().addShutdownHook(new Thread(POSTGRES::stop));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=idem_gate");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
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

    @Test
    @DisplayName("발급 엔진을 켜도 기존 경로는 그대로다 — 서명 없는 내부 API 는 종전대로 거절되고, 없는 경로는 404 다")
    void existingPathsAnswerAsBefore() throws Exception {
        assertThat(IssuerFlowSupport.postJson(base(), "/api/v1/internal/session/logout", "{}").status()).isEqualTo(401);
        assertThat(IssuerFlowSupport.postJson(base(), "/api/v1/auth/broker-input", "{}").status()).isEqualTo(400);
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
}
