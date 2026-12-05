package io.github.hipstermin.idem.gate.issuer;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKMatcher;
import com.nimbusds.jose.jwk.JWKSelector;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import io.github.hipstermin.idem.common.crypto.kms.KmsClient;
import io.github.hipstermin.idem.gate.QSignApplication;
import io.github.hipstermin.idem.gate.issuer.key.IdemJwtEncoder;
import io.github.hipstermin.idem.gate.issuer.key.SigningKeyRegistry;
import java.nio.charset.StandardCharsets;
import java.security.Signature;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * 발급 엔진을 켠 gate 를 통째로 띄워(실제 PostgreSQL·Flyway V7) 서명 키의 스프링 연결을 본다 — 조건부 구성, KMS 클라이언트 들이기,
 * 속성 기본값, 기동 시 키 생성. 단위 테스트는 객체를 직접 조립하므로 이것을 보지 못한다.
 * {@code @Tag("integration")} — {@code ./gradlew :idem-gate:integrationTest}(Docker 필요).
 */
@Tag("integration")
@SpringBootTest(classes = QSignApplication.class, properties = {
        "idem.gate.issuer.enabled=true", "idem.gate.issuer.issuer=http://gate.example.org",
        "idem.kms.enabled=true", "idem.kms.provider=local", "idem.kms.local.master-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",   // 시험용 32바이트
        "spring.data.redis.host=127.0.0.1", "spring.data.redis.port=1",
        "idem.kafka.enabled=false", "idem.gate.oidc-front.rate-limit.enabled=false", "idem.gate.keycloak.allow-empty-client-secret=true",
        "management.health.redis.enabled=false"})
@DisplayName("발급 엔진의 서명 키 — 스프링 연결(실제 PostgreSQL): 켜면 키가 만들어지고 JwtEncoder·JWKS 가 그 키를 쓴다")
class IssuerKeyConfigurationIntegrationTest {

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

    @Autowired SigningKeyRegistry registry;
    @Autowired JwtEncoder encoder;
    @Autowired JWKSource<SecurityContext> jwkSource;
    @Autowired KmsClient kms;
    @Autowired IssuerProperties props;
    @Autowired JdbcTemplate jdbc;
    @Autowired ApplicationContext context;

    @Test
    @DisplayName("기동하면 서명 키 한 줄이 있고(로컬 마스터 키로 봉인), 속성의 기본값이 설계대로다")
    void startCreatesSealedKeyAndBindsDefaults() {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM idem_gate.signing_key WHERE status = 'ACTIVE'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT private_key_sealed FROM idem_gate.signing_key", String.class)).startsWith("local:v1:");
        assertThat(kms.providerName()).contains("local");
        assertThat(props.issuer()).isEqualTo("http://gate.example.org");
        assertThat(props.keys().rotation()).isEqualTo(Duration.ofDays(90));
        assertThat(props.keys().announce()).isEqualTo(Duration.ofHours(24));
        assertThat(props.keys().retire()).isEqualTo(Duration.ofHours(24));
        assertThat(props.keys().refresh()).isEqualTo(Duration.ofSeconds(60));
    }

    @Test
    @DisplayName("JwtEncoder 는 우리 것이고, 서명은 JWKS 가 내는 공개키로 검증된다. JWKS 에 개인키 성분은 없다")
    void encoderSignsWithRegistryKeyAndJwksVerifies() throws Exception {
        assertThat(encoder).isInstanceOf(IdemJwtEncoder.class);
        assertThat(context.getBeanNamesForType(JWKSource.class)).containsExactly("issuerJwkSource");   // 키의 출처는 레지스트리 하나다
        assertThat(context.getBeanDefinitionNames()).noneMatch(name -> name.contains("oauth2.server.authorization.autoconfigure"));
        Instant now = Instant.now();
        Jwt jwt = encoder.encode(JwtEncoderParameters.from(JwtClaimsSet.builder().issuer(props.issuer()).subject("pw-x")
                .audience(List.of("svc")).issuedAt(now).expiresAt(now.plusSeconds(60)).build()));

        List<JWK> published = jwkSource.get(new JWKSelector(new JWKMatcher.Builder().build()), null);
        assertThat(published).hasSize(1).allSatisfy(j -> assertThat(j.isPrivate()).isFalse());
        RSAKey key = (RSAKey) published.get(0);
        assertThat(key.getKeyID()).isEqualTo(registry.current().kid()).isEqualTo(jwt.getHeaders().get("kid"));

        String[] p = jwt.getTokenValue().split("\\.");
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initVerify(key.toRSAPublicKey());
        s.update((p[0] + "." + p[1]).getBytes(StandardCharsets.US_ASCII));
        assertThat(s.verify(Base64.getUrlDecoder().decode(p[2]))).isTrue();
    }
}
