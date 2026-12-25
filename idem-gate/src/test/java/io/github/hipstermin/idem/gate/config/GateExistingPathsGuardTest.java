package io.github.hipstermin.idem.gate.config;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.hipstermin.idem.gate.QSignApplication;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 기존 경로 가드 — gate 를 통째로 띄워, Spring Security 를 올린 뒤에도 발급 엔드포인트가 아닌 경로가 종전과 같은지 본다
 * (2.0 PR-2.0-2b, {@code docs/oidc-issuer-design.md} §7·§8).
 *
 * <p><b>왜 전체 컨텍스트인가</b>: Spring Security 는 의존성만 넣어도 모든 경로를 401 로 만든다. gate 의 다른 테스트는 슬라이스·단위라
 * 그것을 잡지 못한다(설계 시제품에서 142건이 그대로 통과했다).
 *
 * <p><b>기대값의 출처</b>: Spring Security 를 넣기 전의 gate 를 같은 테스트로 띄워 잰 상태 코드와 응답 헤더 이름이다(21개 요청).
 * 넣은 뒤 19개가 같았고, 달라진 2개(경로에 {@code ;} 나 {@code //} 가 든 요청)는 Spring Security 의 방화벽이 400 으로 막는 것이다 —
 * 그 둘은 {@link #firewallRejectsMalformedPaths()} 가 따로 고정한다.
 *
 * <p><b>2.0 PR-2.0-2h-1</b>: 그 가운데 넷은 Keycloak 을 앞에서 가리던 프런트({@code /realms/**} · 루트 Discovery · Back-Channel 수신)의 것이었고
 * 프런트와 함께 없어졌다 — {@link #keycloakFrontIsGone()} 이 "없다" 를 고정한다. <b>PR-2.0-2h-2</b> 에서 둘이 더 없어졌다
 * (Keycloak 인가 URL 발급 · 내부 세션 종료 — {@link #keycloakRelayIsGone()}). 표의 나머지는 처음 잰 값 그대로다.
 *
 * <p>DB 는 H2 빈 스키마, Kafka 는 끔, Redis 는 닫힌 포트(쓰지 않는 경로만 본다). CI 의 단위 테스트 잡에서 돈다.
 * 관리 포트는 앱 포트와 따로 뜬다(Helm 설치본과 같은 모양 — {@code management.server.port} 가 다른 값).
 */
@SpringBootTest(classes = QSignApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:gateguard;DB_CLOSE_DELAY=-1", "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa", "spring.datasource.password=", "spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=none",
        "spring.data.redis.host=127.0.0.1", "spring.data.redis.port=1",
        "idem.kafka.enabled=false",
        "management.health.redis.enabled=false", "management.health.db.enabled=false"})
@DisplayName("기존 경로 가드 — Spring Security 를 올려도 gate 의 기존 경로는 종전과 같다")
class GateExistingPathsGuardTest {

    private static final HttpClient HTTP = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    /** 요청마다 달라지거나 전송 계층이 붙이는 헤더 — 비교에서 뺀다. */
    private static final Set<String> TRANSPORT = Set.of("date", "content-length", "transfer-encoding", "connection", "keep-alive", "vary");

    /** gate 의 SecurityHeadersFilter 가 내는 헤더 + 본문 타입. */
    private static final String FULL = "[cache-control, content-security-policy, content-type, permissions-policy, pragma, referrer-policy, "
            + "strict-transport-security, x-content-type-options, x-frame-options]";
    /** 내부 서명의 필터가 거절한 답 — 본문이 없다. */
    private static final String UNSIGNED_INTERNAL = "[cache-control, content-security-policy, permissions-policy, pragma, referrer-policy, "
            + "strict-transport-security, x-content-type-options, x-frame-options]";
    private static final String NO_CACHE_HEADERS = "[content-security-policy, content-type, permissions-policy, referrer-policy, "
            + "strict-transport-security, x-content-type-options, x-frame-options]";

    @Value("${local.server.port}")
    int port;

    @Value("${local.management.port}")
    int managementPort;

    @org.springframework.beans.factory.annotation.Autowired
    org.springframework.context.ApplicationContext context;

    record Seen(int status, String headers) { }

    private Seen call(int onPort, String method, String path, String body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + onPort + path))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (body != null) b.header("Content-Type", "application/json");
        HttpResponse<String> r = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
        Set<String> names = new TreeSet<>(r.headers().map().keySet());
        names.removeAll(TRANSPORT);
        return new Seen(r.statusCode(), names.toString());
    }

    /** {요청, 기대 상태, 기대 헤더 이름} — Spring Security 를 넣기 전에 잰 값. */
    private static final String[][] BEFORE_SPRING_SECURITY = {
            // 내부 API 는 gate 의 서명 검증이 막는다(Spring Security 가 아니다). 2.0 fix-12 에서 달라졌다: 서명은 컨트롤러 앞의 필터가 본다 —
            // 서명 없는 요청은 본문을 읽기 전에 401 이고 본문이 없다(종전에는 "필수 헤더가 없다" 의 400 이었다).
            // 2.0 fix-16: 1.x 의 인증 정규화 입력(/api/v1/auth/broker-input)은 경로째 없어졌다 — 내부 경로는 세션 종료 통지 하나다
            {"POST /api/v1/internal/oidc/session-end {}", "401", UNSIGNED_INTERNAL},
            {"GET /no/such/path", "404", FULL},
            {"GET /api/v1/auth/a%2Fb", "400", "[content-language, content-type]"},      // 인코딩된 슬래시 — Tomcat 이 막는다
            // 관리 포트가 따로 뜨면 앱 포트의 actuator 는 없다
            {"GET /actuator/health", "404", NO_CACHE_HEADERS},
            {"GET /actuator/prometheus", "404", NO_CACHE_HEADERS},
            {"GET /actuator/env", "404", NO_CACHE_HEADERS},
    };

    private static final String[][] MANAGEMENT_BEFORE_SPRING_SECURITY = {
            {"GET /actuator/health", "200", "[content-type]"},
            {"GET /actuator/prometheus", "200", "[content-type]"},
            {"GET /actuator/info", "200", "[content-type]"},
            {"GET /actuator", "200", "[content-type]"},
            {"GET /actuator/env", "404", "[content-type]"},          // 노출하지 않는 것은 계속 없다
            {"GET /actuator/flyway", "404", "[content-type]"},
    };

    private List<String> differences(int onPort, String[][] expected) throws Exception {
        List<String> diffs = new ArrayList<>();
        for (String[] e : expected) {
            String[] req = e[0].split(" ", 3);
            Seen seen = call(onPort, req[0], req[1], req.length > 2 ? req[2] : null);
            if (seen.status() != Integer.parseInt(e[1]) || !seen.headers().equals(e[2])) {
                diffs.add(e[0] + "\n    기대 " + e[1] + " " + e[2] + "\n    실제 " + seen.status() + " " + seen.headers());
            }
        }
        return diffs;
    }

    @Test
    @DisplayName("앱 포트 — 상태 코드와 응답 헤더 이름이 Spring Security 를 넣기 전과 같다(6개 요청)")
    void applicationPortAnswersAsBefore() throws Exception {
        List<String> diffs = differences(port, BEFORE_SPRING_SECURITY);
        assertThat(diffs).as("기존 경로의 응답이 달라졌다:\n" + String.join("\n", diffs)).isEmpty();
    }

    @Test
    @DisplayName("Keycloak 프런트는 없다 — /realms/** · 루트 Discovery(발급 엔진을 끈 gate) · Back-Channel 수신은 404 이고 보안 헤더가 붙는다")
    void keycloakFrontIsGone() throws Exception {
        // 2h-1 앞에는 차례로 200 · 400 · 404(헤더 없음) · 415 였다. 프런트가 Keycloak 의 응답을 그대로 흘리느라 건너뛰던 보안 헤더도 이제 붙는다
        for (String request : List.of("GET /.well-known/openid-configuration",
                "GET /realms/idem/.well-known/openid-configuration",
                "GET /realms/idem/protocol/openid-connect/auth?client_id=nope&response_type=code",
                "GET /realms/other/.well-known/openid-configuration", "GET /resources/x.css",
                "POST /api/v1/oidc/backchannel-logout")) {
            String[] parts = request.split(" ");
            Seen seen = call(port, parts[0], parts[1], null);
            assertThat(seen.status()).as(request).isEqualTo(404);
            // 확장자가 붙은 경로의 404 에는 Spring 이 Content-Disposition 을 더한다 — 보안 헤더가 빠지지 않았는지만 본다
            assertThat(seen.headers()).as(request).contains("content-security-policy", "strict-transport-security", "x-content-type-options", "x-frame-options");
        }
        assertThat(context.getBeanDefinitionNames()).noneMatch(n -> n.toLowerCase(java.util.Locale.ROOT).contains("oidcfront"));
    }

    @Test
    @DisplayName("Keycloak 중계 로그인과 세션 종료의 경로는 없다 — 인가 URL 발급 · 콜백 · 내부 세션 종료가 404 이고, Keycloak 설정 없이 뜬다")
    void keycloakRelayIsGone() throws Exception {
        // 2h-2 앞에는 서명 없는 요청에 차례로 403 · (콜백) 이었다 — 이제 받는 곳이 없다
        for (String request : List.of("POST /api/v1/oidc/KAKAO_OIDC/auth-url {}", "GET /api/v1/oidc/keycloak/callback?code=x&state=y")) {
            String[] parts = request.split(" ", 3);
            Seen seen = call(port, parts[0], parts[1], parts.length > 2 ? parts[2] : null);
            assertThat(seen.status()).as(request).isEqualTo(404);
            assertThat(seen.headers()).as(request).isEqualTo(FULL);
        }
        // 내부 세션 종료(…/internal/session/logout)도 받는 곳이 없다. 밖에서는 404 로 보이지 않는다 — 내부 경로는 서명 없는 요청에 무엇이 있는지
        // 말하지 않는다(2.0 fix-12: 필터가 401). 그래서 받는 곳이 없다는 것은 등록된 경로에서 본다
        assertThat(call(port, "POST", "/api/v1/internal/session/logout", "{}")).isEqualTo(new Seen(401, UNSIGNED_INTERNAL));
        assertThat(call(port, "POST", "/api/v1/internal/no/such/path", "{}")).as("있는 경로와 없는 경로의 답이 같다").isEqualTo(new Seen(401, UNSIGNED_INTERNAL));
        java.util.Set<String> mapped = new java.util.TreeSet<>();
        context.getBean("requestMappingHandlerMapping", org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping.class)
                .getHandlerMethods().keySet().forEach(info -> mapped.addAll(info.getPatternValues()));
        assertThat(mapped).doesNotContain("/api/v1/internal/session/logout").noneMatch(path -> path.contains("/session/logout"));
        assertThat(context.getBeanDefinitionNames()).noneMatch(n -> n.toLowerCase(java.util.Locale.ROOT).contains("keycloak"));
        // 이 테스트의 gate 는 idem.gate.keycloak.* 를 하나도 주지 않고 떴다 — 2h-2 앞에는 client secret 이 없으면 기동을 거부했다
        assertThat(context.getEnvironment().getProperty("idem.gate.keycloak.base-url")).isNull();
    }

    @Test
    @DisplayName("관리 포트 — health·prometheus·info 는 인증 없이 열려 있고, 노출하지 않는 것은 404 그대로다")
    void managementPortAnswersAsBefore() throws Exception {
        assertThat(managementPort).isNotEqualTo(port);
        List<String> diffs = differences(managementPort, MANAGEMENT_BEFORE_SPRING_SECURITY);
        assertThat(diffs).as("관리 포트의 응답이 달라졌다:\n" + String.join("\n", diffs)).isEmpty();
    }

    @Test
    @DisplayName("Spring Security 의 흔적이 없다 — 어느 응답에도 WWW-Authenticate·Set-Cookie·X-XSS-Protection·Expires 가 붙지 않는다")
    void noSpringSecurityFingerprints() throws Exception {
        for (String[][] table : List.of(BEFORE_SPRING_SECURITY, MANAGEMENT_BEFORE_SPRING_SECURITY)) {
            for (String[] e : table) {
                String[] req = e[0].split(" ", 3);
                Seen seen = call(table == BEFORE_SPRING_SECURITY ? port : managementPort, req[0], req[1], req.length > 2 ? req[2] : null);
                assertThat(seen.headers()).as(e[0]).doesNotContain("www-authenticate").doesNotContain("set-cookie")
                        .doesNotContain("x-xss-protection").doesNotContain("expires");
            }
        }
    }

    @Test
    @DisplayName("기본 사용자가 없다 — Spring Boot 가 만드는 user 계정과 로그에 찍히는 무작위 비밀번호가 생기지 않는다")
    void noDefaultUser() {
        assertThat(context.getBeanNamesForType(org.springframework.security.core.userdetails.UserDetailsService.class)).isEmpty();
    }

    @Test
    @DisplayName("발급 엔진은 기본으로 꺼져 있다 — 서명 키 레지스트리도 KMS 클라이언트도 인가 상태 저장소도 뜨지 않는다(gate 는 KMS 설정 없이 뜬다)")
    void issuerIsOffByDefault() {
        assertThat(context.getBeanNamesForType(io.github.hipstermin.idem.gate.issuer.key.SigningKeyRegistry.class)).isEmpty();
        assertThat(context.getBeanNamesForType(io.github.hipstermin.idem.common.crypto.kms.KmsClient.class)).isEmpty();
        assertThat(context.getBeanNamesForType(org.springframework.security.oauth2.jwt.JwtEncoder.class)).isEmpty();
        assertThat(context.getBeanNamesForType(org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService.class)).isEmpty();
        assertThat(context.getBeanNamesForType(io.github.hipstermin.idem.gate.issuer.authorization.AuthorizationCleanup.class)).isEmpty();
        // 감사 줄도 보내는 쪽도 없다(2e-4a) — hub 를 부르는 스레드가 생기지 않는다
        assertThat(context.getBeanNamesForType(io.github.hipstermin.idem.gate.issuer.audit.IssuerAudit.class)).isEmpty();
        assertThat(context.getBeanNamesForType(io.github.hipstermin.idem.gate.issuer.audit.IssuerAuditStore.class)).isEmpty();
        assertThat(context.getBeanNamesForType(io.github.hipstermin.idem.gate.issuer.audit.IssuerAuditRelay.class)).isEmpty();
    }

    @Test
    @DisplayName("발급 엔진을 켜지 않으면 발급 엔드포인트는 없다 — 인가 · 토큰 · JWKS · userinfo · introspect · revoke · 로그인 콜백 · 로그아웃 전부 404")
    void issuerEndpointsDoNotExistWhenOff() throws Exception {
        for (String request : List.of("GET /oauth2/authorize?response_type=code&client_id=x", "POST /oauth2/token", "GET /oauth2/jwks",
                "GET /userinfo", "POST /oauth2/introspect", "POST /oauth2/revoke", "GET /oidc/login/callback?tx=x&code=y",
                "GET /connect/logout", "POST /connect/logout")) {
            String[] parts = request.split(" ");
            assertThat(call(port, parts[0], parts[1], null).status()).as(request).isEqualTo(404);
        }
        assertThat(context.getBeanNamesForType(io.github.hipstermin.idem.gate.issuer.hub.HubGateway.class)).isEmpty();
        assertThat(context.getBeanNamesForType(io.github.hipstermin.idem.gate.issuer.login.LoginTxStore.class)).isEmpty();
        assertThat(context.getBeanNamesForType(io.github.hipstermin.idem.gate.issuer.login.OidcLoginCallbackController.class)).isEmpty();
        assertThat(context.getBeanNamesForType(io.github.hipstermin.idem.gate.issuer.logout.RpInitiatedLogoutController.class)).isEmpty();
    }

    @Test
    @DisplayName("발급 엔진의 구성은 우리 것뿐이다 — Spring Boot 의 authorization server 자동 구성이 없다(임의 RSA 키·JwtDecoder·issuer 가 빈 설정이 생기지 않는다)")
    void noBootAuthorizationServerAutoConfiguration() {
        // 자동 구성을 빼지 않으면 발급 엔진을 꺼도 아래 셋이 생긴다. 키는 기동할 때마다 새로 만들어지고, 설정의 issuer 는 비어 요청의 Host 머리에서 짐작된다
        assertThat(context.getBeanNamesForType(com.nimbusds.jose.jwk.source.JWKSource.class)).isEmpty();
        assertThat(context.getBeanNamesForType(org.springframework.security.oauth2.jwt.JwtDecoder.class)).isEmpty();
        assertThat(context.getBeanNamesForType(
                org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings.class)).isEmpty();
        assertThat(context.getBeanNamesForType(
                org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository.class)).isEmpty();
        // 보안 체인은 "나머지는 통과" 하나다
        assertThat(context.getBeanNamesForType(org.springframework.security.web.SecurityFilterChain.class)).containsExactly("everythingElse");
        // 원인을 직접 고정한다 — 그 자동 구성 패키지에서 온 빈 정의가 하나도 없다(Spring Boot 가 같은 패키지에 자동 구성을 더해도 여기서 걸린다)
        assertThat(context.getBeanDefinitionNames()).noneMatch(name -> name.contains("oauth2.server.authorization.autoconfigure"));
    }

    @Test
    @DisplayName("달라진 것 둘 — 경로에 ; 나 // 가 든 요청은 Spring Security 의 방화벽이 400 으로 막는다(보안 헤더는 그대로 붙는다)")
    void firewallRejectsMalformedPaths() throws Exception {
        // 넣기 전: ";b=c" 는 떼어 내고 컨트롤러까지 갔고(/api/v1/auth/a), "//" 는 404 였다
        assertThat(call(port, "GET", "/api/v1/auth/a;b=c", null)).isEqualTo(new Seen(400, FULL));
        assertThat(call(port, "GET", "/api/v1//auth/x", null)).isEqualTo(new Seen(400, FULL));
    }

    @Test
    @DisplayName("지운 경로는 없다 — 1.x 의 인증 API(/api/v1/auth/**) 전부: 서명 검증 없이 인증 성공 기록을 만들던 POST /oidc(2b), "
            + "부르는 곳이 없던 내부 입력 POST /broker-input 과 인증 없이 인증 결과를 내주던 GET /{id}(fix-16)")
    void legacyAuthEndpointsAreGone() throws Exception {
        Seen oidc = call(port, "POST", "/api/v1/auth/oidc", "{\"providerCode\":\"KAKAO_OIDC\",\"idToken\":\"a.eyJzdWIiOiJ4In0.c\",\"requestedLevel\":\"L1\"}");
        assertThat(oidc.status()).as("같은 자리에 남은 것이 없다(종전 405 — GET /{id} 가 남아 있었다)").isEqualTo(404);
        assertThat(call(port, "POST", "/api/v1/auth/broker-input", "{}").status()).isEqualTo(404);
        assertThat(call(port, "GET", "/api/v1/auth/018f6f2e-0000-7000-8000-000000000001", null).status())
                .as("인증 없이 인증 결과(식별자의 해시 · 인증 수준 · 수단)를 내주던 조회").isEqualTo(404);
    }
}
