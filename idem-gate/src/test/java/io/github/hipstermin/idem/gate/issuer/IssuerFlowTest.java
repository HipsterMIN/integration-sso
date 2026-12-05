package io.github.hipstermin.idem.gate.issuer;

import io.github.hipstermin.idem.gate.issuer.authorization.AuthorizationTestBeans;
import io.github.hipstermin.idem.gate.issuer.authorization.IdemAuthorizationService;
import io.github.hipstermin.idem.gateslim.SlimIssuerGate;
import org.junit.jupiter.api.DisplayName;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 발급 엔진의 약속을 DB 없이 — 발급 체인과 "나머지는 통과" 체인만 띄운 작은 구성({@link SlimIssuerGate})에 메모리 저장소와 hub 대역을 꽂는다(PR 게이트).
 * 같은 테스트가 gate 전체 + 실제 PostgreSQL 에서도 돈다({@code IssuerFlowPostgresIntegrationTest}).
 */
@SpringBootTest(classes = SlimIssuerGate.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "idem.gate.issuer.enabled=true", "idem.gate.issuer.issuer=" + IssuerFlowSupport.ISSUER,
        "spring.flyway.enabled=false", "spring.datasource.url=jdbc:h2:mem:issuerflow;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=none", "spring.data.redis.port=1", "management.health.redis.enabled=false",
        "spring.autoconfigure.exclude=org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration,"
                + "org.springframework.boot.security.oauth2.server.authorization.autoconfigure.servlet.OAuth2AuthorizationServerAutoConfiguration,"
                + "org.springframework.boot.security.oauth2.server.authorization.autoconfigure.servlet.OAuth2AuthorizationServerJwtAutoConfiguration"})
@DisplayName("발급 엔진 — 실제 HTTP 흐름(메모리 저장소 · hub 대역): Discovery, 코드 + PKCE 끝-끝, hub 의 판정, 로그인 결과의 결합, 재판정, client 인증")
class IssuerFlowTest extends IssuerFlowContract {

    @Value("${local.server.port}") int port;
    @Autowired HubStub hub;
    @Autowired IdemAuthorizationService authorizations;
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
        return AuthorizationTestBeans.dump(authorizations);
    }

    @Override
    int httpSessionsCreated() {
        return sessions.created.get();
    }
}
