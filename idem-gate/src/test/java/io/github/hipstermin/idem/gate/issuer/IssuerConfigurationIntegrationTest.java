package io.github.hipstermin.idem.gate.issuer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKMatcher;
import com.nimbusds.jose.jwk.JWKSelector;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import io.github.hipstermin.idem.common.crypto.kms.KmsClient;
import io.github.hipstermin.idem.gate.QSignApplication;
import io.github.hipstermin.idem.gate.issuer.authorization.AuthorizationCleanup;
import io.github.hipstermin.idem.gate.issuer.authorization.IdemAuthorizationService;
import io.github.hipstermin.idem.gate.issuer.hub.HubGateway;
import io.github.hipstermin.idem.gate.issuer.hub.HubHttpGateway;
import io.github.hipstermin.idem.gate.issuer.hub.OidcClient;
import io.github.hipstermin.idem.gate.issuer.key.IdemJwtEncoder;
import io.github.hipstermin.idem.gate.issuer.key.SigningKeyRegistry;
import io.github.hipstermin.idem.gate.issuer.login.IdemUserAuthentication;
import io.github.hipstermin.idem.gate.issuer.login.LoginStoreUnavailableException;
import io.github.hipstermin.idem.gate.issuer.login.LoginTxStore;
import io.github.hipstermin.idem.gate.issuer.login.RedisLoginTxStore;
import io.github.hipstermin.idem.gate.issuer.login.UserLogin;
import io.github.hipstermin.idem.gate.issuer.logout.BackchannelLogoutQueue;
import io.github.hipstermin.idem.gate.issuer.logout.BackchannelLogoutSender;
import io.github.hipstermin.idem.gate.issuer.logout.HttpLogoutTokenPoster;
import io.github.hipstermin.idem.gate.issuer.logout.LogoutTokenPoster;
import io.github.hipstermin.idem.gate.issuer.logout.OutboundTargetGuard;
import io.github.hipstermin.idem.gate.issuer.session.IssuerSessionEnd;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.security.Signature;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationCode;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * 발급 엔진을 켠 gate 를 통째로 띄워(실제 PostgreSQL·Flyway V7·V8) 스프링 연결을 본다 — 조건부 구성, KMS 클라이언트 들이기,
 * 속성 기본값, 기동 시 키 생성, 인가 상태 저장소. 단위 테스트는 객체를 직접 조립하므로 이것을 보지 못한다.
 * {@code @Tag("integration")} — {@code ./gradlew :idem-gate:integrationTest}(Docker 필요).
 */
@Tag("integration")
@SpringBootTest(classes = QSignApplication.class, properties = {
        "idem.gate.issuer.enabled=true", "idem.gate.issuer.issuer=http://gate.example.org",
        "idem.kms.enabled=true", "idem.kms.provider=local", "idem.kms.local.master-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",   // 시험용 32바이트
        "spring.data.redis.host=127.0.0.1", "spring.data.redis.port=1",
        "idem.gate.hub.internal-sig-secret=" + IssuerConfigurationIntegrationTest.SIG_SECRET,
        "idem.kafka.enabled=false",
        "management.health.redis.enabled=false"})
@DisplayName("발급 엔진 — 스프링 연결(실제 PostgreSQL): 켜면 키가 만들어지고 JwtEncoder·JWKS 가 그 키를 쓴다. 인가 상태 저장소는 우리 것이고, "
        + "hub 는 설정의 주소로 설정의 비밀로 서명해 부른다")
class IssuerConfigurationIntegrationTest {

    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"))
                    .withDatabaseName("idem").withUsername("idem").withPassword("idem")
                    .waitingFor(Wait.forListeningPort());

    static final String SIG_SECRET = "config-it-internal-sig-secret";

    /** hub 노릇 — gate 가 내부 API 를 어디로, 어떤 머리를 달아 부르는지 본다 */
    static final WireMockServer HUB = new WireMockServer(WireMockConfiguration.options().dynamicPort()
            .extensions(new io.github.hipstermin.idem.gate.issuer.hub.AnswersAsHub()));

    static {
        POSTGRES.start();
        HUB.start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            POSTGRES.stop();
            HUB.stop();
        }));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=idem_gate");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("idem.gate.hub.base-url", HUB::baseUrl);
    }

    @Autowired SigningKeyRegistry registry;
    @Autowired JwtEncoder encoder;
    @Autowired JWKSource<SecurityContext> jwkSource;
    @Autowired KmsClient kms;
    @Autowired IssuerProperties props;
    @Autowired JdbcTemplate jdbc;
    @Autowired ApplicationContext context;
    @Autowired OAuth2AuthorizationService authorizations;
    /** 실제 빈을 감싼다 — 세션 종료가 한 트랜잭션인지 볼 때 한 번 실패하게 만든다 */
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean BackchannelLogoutQueue logoutQueue;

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
    @DisplayName("Back-Channel Logout 의 연결 — 배달 표(V9)가 있고, 속성의 기본값이 설계대로이고, 보낼 주소의 검사는 기본으로 내부 주소를 막는다. "
            + "세션 종료는 폐기와 알릴 줄 만들기를 한 트랜잭션으로 한다")
    void backchannelLogoutIsWiredWithSafeDefaults() {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM idem_gate.backchannel_logout_delivery", Integer.class)).isZero();
        IssuerProperties.BackchannelLogout config = props.backchannelLogout();
        assertThat(config.tokenTtl()).isEqualTo(Duration.ofMinutes(2));
        assertThat(config.connectTimeout()).isEqualTo(Duration.ofSeconds(3));
        assertThat(config.readTimeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(config.giveUpAfter()).isEqualTo(Duration.ofHours(24));
        assertThat(config.retention()).isEqualTo(Duration.ofDays(7));
        assertThat(config.batchSize()).isEqualTo(50);
        assertThat(config.allowPrivateHosts()).isFalse();
        assertThat(config.allowLoopback()).as("개발 · 테스트 전용 — 기본은 꺼져 있다").isFalse();
        assertThat(context.getBean(OutboundTargetGuard.class).refusal(java.net.URI.create("http://127.0.0.1:9/logout"))).contains("내부 주소");
        assertThat(context.getBean(LogoutTokenPoster.class)).isInstanceOf(HttpLogoutTokenPoster.class);
        assertThat(context.getBeanNamesForType(BackchannelLogoutSender.class)).containsExactly("issuerBackchannelLogoutSender");

        // 끝낼 것이 없는 세션 — 아무 일도 없다
        IssuerSessionEnd sessionEnd = context.getBean(IssuerSessionEnd.class);
        assertThat(sessionEnd.end("sid-nobody-0123456789abcdef")).isEqualTo(new IssuerSessionEnd.Result(0, 0));

        // 한 트랜잭션: 알릴 줄을 만들지 못하면 폐기도 되돌려진다 — 토큰만 끊기고 RP 는 듣지 못하는 일이 없다(hub 가 다시 알린다)
        String sid = "sid-atomic-0123456789abcdef";
        UserLogin login = new UserLogin("user-2", "pairwise-sub-2", "svc-a", "L2", "LOCAL_PASSWORD", Instant.now(), sid);
        RegisteredClient client = RegisteredClient.withId("svc-a").clientId("svc-a").clientSecret("unused")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).redirectUri("https://rp.example.org/callback").build();
        OAuth2Authorization pending = OAuth2Authorization.withRegisteredClient(client).principalName(login.subject())
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).authorizedScopes(Set.of("openid"))
                .attribute(Principal.class.getName(), new IdemUserAuthentication(login))
                .attribute(OAuth2AuthorizationRequest.class.getName(), OAuth2AuthorizationRequest.authorizationCode()
                        .authorizationUri(props.issuer() + "/oauth2/authorize").clientId("svc-a").redirectUri("https://rp.example.org/callback")
                        .scopes(Set.of("openid")).build())
                .token(new OAuth2AuthorizationCode("code-of-the-atomic-test", Instant.now(), Instant.now().plusSeconds(60))).build();
        authorizations.save(pending);
        // 스프링이 조립한 세션 종료 그대로, 줄을 만드는 쪽만 한 번 실패하게 한다
        org.mockito.Mockito.doThrow(new IllegalStateException("줄을 만들지 못했다(시험)")).when(logoutQueue)
                .enqueue(org.mockito.ArgumentMatchers.eq(sid), org.mockito.ArgumentMatchers.anyList());

        assertThatThrownBy(() -> sessionEnd.end(sid)).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("SELECT code_invalidated FROM idem_gate.oidc_authorization WHERE id = ?", Boolean.class, pending.getId()))
                .as("폐기가 되돌려졌다").isFalse();

        // 다시 알려 오면 끝난다 — 교환 전의 코드뿐이라 알릴 RP 는 없다
        org.mockito.Mockito.reset(logoutQueue);
        assertThat(sessionEnd.end(sid)).isEqualTo(new IssuerSessionEnd.Result(1, 0));
        assertThat(jdbc.queryForObject("SELECT code_invalidated FROM idem_gate.oidc_authorization WHERE id = ?", Boolean.class, pending.getId())).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM idem_gate.backchannel_logout_delivery", Integer.class)).isZero();
    }

    @Test
    @DisplayName("JwtEncoder 는 우리 것이고, 서명은 JWKS 가 내는 공개키로 검증된다. JWKS 에 개인키 성분은 없다")
    void encoderSignsWithRegistryKeyAndJwksVerifies() throws Exception {
        assertThat(encoder).isInstanceOf(IdemJwtEncoder.class);
        assertThat(context.getBeanNamesForType(JWKSource.class)).containsExactly("issuerJwkSource");   // 키의 출처는 레지스트리 하나다
        // 보안 체인은 둘 — 발급 엔드포인트의 것이 앞, "나머지는 통과" 가 뒤
        assertThat(context.getBeanNamesForType(org.springframework.security.web.SecurityFilterChain.class))
                .containsExactlyInAnyOrder("issuerChain", "everythingElse");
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

    @Test
    @DisplayName("hub 연결은 실제 구현이다 — 설정의 주소(idem.gate.hub.base-url)로, 설정의 비밀(idem.gate.hub.internal-sig-secret)로 서명해 부른다. "
            + "로그인 왕복의 저장소는 Redis 구현이고, client 를 기억하는 시간의 기본값은 5초다")
    void hubGatewayIsRealAndSignsWithTheConfiguredSecret() {
        HubGateway hub = context.getBean(HubGateway.class);
        assertThat(hub).isInstanceOf(HubHttpGateway.class);
        assertThat(context.getBeanNamesForType(HubGateway.class)).containsExactly("issuerHubGateway");
        assertThat(context.getBean(LoginTxStore.class)).isInstanceOf(RedisLoginTxStore.class);
        // 이 구성의 Redis 는 닿지 않는 자리다(포트 1) — 저장소는 "그런 왕복은 없다" 가 아니라 닿지 않는다고 답한다
        assertThatThrownBy(() -> context.getBean(LoginTxStore.class).find("A".repeat(43))).isInstanceOf(LoginStoreUnavailableException.class);
        assertThat(props.hub().clientCacheTtl()).isEqualTo(Duration.ofSeconds(5));
        HUB.stubFor(WireMock.get(WireMock.urlEqualTo("/api/internal/v1/oidc/clients/svc-a")).willReturn(WireMock.okJson("""
                {"clientId":"svc-a","serviceCode":"svc-a","active":true,"clientAuthMethod":"client_secret_basic",
                 "secretHashes":["%s"],"redirectUris":["https://rp.example.org/callback"],"postLogoutRedirectUris":[],
                 "backchannelLogoutUri":null,"sessionPolicy":null}
                """.formatted("a".repeat(64)))));

        long before = Instant.now().getEpochSecond();
        Optional<OidcClient> client = hub.findClient("svc-a");
        long after = Instant.now().getEpochSecond();

        assertThat(client).contains(new OidcClient("svc-a", true, List.of("a".repeat(64)), Set.of("https://rp.example.org/callback"),
                OidcClient.BASIC));
        LoggedRequest sent = HUB.findAll(WireMock.getRequestedFor(WireMock.urlEqualTo("/api/internal/v1/oidc/clients/svc-a"))).get(0);
        String cid = sent.getHeader("X-Correlation-Id");
        assertThat(cid).matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");      // hub 가 받는 꼴(36자 이하) — 벗어나면 hub 가 값을 바꿔 서명이 깨진다
        assertThat(sent.getHeader("X-Internal-Caller")).isEqualTo("idem-gate");
        // 서명(v2)은 설정의 비밀로, 받는 쪽(hub) · 메서드 · 경로 · 시각 · 1회용 값 · 본문의 해시 위에 있다
        assertThat(Long.parseLong(sent.getHeader("X-Internal-Ts"))).isBetween(before, after);
        assertThat(sent.getHeader("X-Internal-Sig")).isEqualTo(io.github.hipstermin.idem.common.internal.InternalSignature.compute(
                SIG_SECRET.getBytes(StandardCharsets.UTF_8), "idem-gate", "idem-hub", "GET", "/api/internal/v1/oidc/clients/svc-a",
                Long.parseLong(sent.getHeader("X-Internal-Ts")), sent.getHeader("X-Internal-Nonce"), sent.getBody()));

        // 설정의 시간만큼 기억한다 — 바로 다시 물으면 hub 에 가지 않는다
        assertThat(hub.findClient("svc-a")).isEqualTo(client);
        HUB.verify(1, WireMock.getRequestedFor(WireMock.urlEqualTo("/api/internal/v1/oidc/clients/svc-a")));
    }

    @Test
    @DisplayName("인가 상태 저장소는 우리 것이고 실제 표(Flyway V8)에 쓴다 — 토큰 값이 아니라 해시가 들어간다. 정리 작업이 뜨고 주기의 기본값은 5분이다")
    void authorizationStoreIsOursAndWritesHashes() {
        assertThat(authorizations).isInstanceOf(IdemAuthorizationService.class);
        assertThat(context.getBeanNamesForType(OAuth2AuthorizationService.class)).containsExactly("issuerAuthorizationService");
        assertThat(context.getBeanNamesForType(AuthorizationCleanup.class)).hasSize(1);
        assertThat(props.authorizations().cleanupInterval()).isEqualTo(Duration.ofMinutes(5));

        UserLogin login = new UserLogin("user-1", "pairwise-sub-1", "svc-a", "L2", "LOCAL_PASSWORD", Instant.now(), "sid-1");
        RegisteredClient client = RegisteredClient.withId("svc-a").clientId("svc-a").clientSecret("unused")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).redirectUri("https://rp.example.org/callback").build();
        OAuth2Authorization authorization = OAuth2Authorization.withRegisteredClient(client).principalName(login.subject())
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).authorizedScopes(Set.of("openid"))
                .attribute(Principal.class.getName(), new IdemUserAuthentication(login))
                .attribute(OAuth2AuthorizationRequest.class.getName(), OAuth2AuthorizationRequest.authorizationCode()
                        .authorizationUri(props.issuer() + "/oauth2/authorize").clientId("svc-a").redirectUri("https://rp.example.org/callback")
                        .scopes(Set.of("openid")).state("state-from-rp").build())
                .token(new OAuth2AuthorizationCode("the-code-value", Instant.now(), Instant.now().plusSeconds(60))).build();

        authorizations.save(authorization);

        OAuth2Authorization found = authorizations.findByToken("the-code-value", new OAuth2TokenType("code"));
        assertThat(found.getId()).isEqualTo(authorization.getId());
        assertThat(found.getPrincipalName()).isEqualTo("pairwise-sub-1");
        assertThat(jdbc.queryForObject("SELECT code_hash FROM idem_gate.oidc_authorization WHERE id = ?", String.class, authorization.getId()))
                .hasSize(43).isNotEqualTo("the-code-value");
        assertThat(jdbc.queryForObject("SELECT row_to_json(a)::text FROM idem_gate.oidc_authorization a WHERE id = ?", String.class,
                authorization.getId())).doesNotContain("the-code-value", "state-from-rp");

        authorizations.remove(found);
        assertThat(authorizations.findById(authorization.getId())).isNull();
    }
}
