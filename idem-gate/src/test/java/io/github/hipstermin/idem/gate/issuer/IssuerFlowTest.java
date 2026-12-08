package io.github.hipstermin.idem.gate.issuer;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.hipstermin.idem.gate.issuer.IssuerFlowSupport.Browser;
import io.github.hipstermin.idem.gate.issuer.IssuerFlowSupport.Resp;
import io.github.hipstermin.idem.gate.issuer.audit.IssuerAuditEvent;
import io.github.hipstermin.idem.gate.issuer.audit.RecordingIssuerAudit;
import io.github.hipstermin.idem.gate.issuer.authorization.AuthorizationTestBeans;
import io.github.hipstermin.idem.gate.issuer.authorization.IdemAuthorizationService;
import io.github.hipstermin.idem.gate.issuer.hub.LoginOutcome;
import io.github.hipstermin.idem.gate.issuer.login.InMemoryLoginTxStore;
import io.github.hipstermin.idem.gate.issuer.login.LoginTxStore;
import io.github.hipstermin.idem.gateslim.SlimIssuerGate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 발급 엔진의 약속을 DB 없이 — 발급 체인과 "나머지는 통과" 체인만 띄운 작은 구성({@link SlimIssuerGate})에 메모리 저장소와 hub 대역을 꽂는다(PR 게이트).
 * 같은 테스트가 gate 전체 + 실제 PostgreSQL 에서도 돈다({@code IssuerFlowPostgresIntegrationTest}).
 */
@SpringBootTest(classes = SlimIssuerGate.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "idem.gate.issuer.enabled=true", "idem.gate.issuer.issuer=" + IssuerFlowSupport.ISSUER,
        "idem.gate.hub.internal-sig-secret=slim-test-secret",       // 발급 엔진을 켜면 있어야 뜬다(쓰이지는 않는다 — hub 는 대역)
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
    @Autowired LoginTxStore txs;
    @Autowired RecordingIssuerAudit audit;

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

    @Override
    String sigSecret() {
        return "slim-test-secret";
    }

    /** 이 구성은 적힌 사건을 메모리에 모은다 — 줄(표)과 hub 로 보내는 길은 전체 구성의 통합 테스트가 지난다. */
    @Override
    List<IssuerAuditEvent> audited() {
        return List.copyOf(audit.events);
    }

    @Override
    void forgetAudited() {
        audit.reset();
    }

    @AfterEach
    void storeIsBack() {
        ((InMemoryLoginTxStore) txs).down = false;
    }

    @Test
    @DisplayName("로그인 왕복의 저장소에 닿지 않으면 닫힌 쪽으로 실패한다 — 인가 요청은 temporarily_unavailable 로 RP 에(쿠키 없이), 콜백은 503. "
            + "저장소가 돌아오면 같은 왕복이 이어지고, 그동안에도 이미 나간 토큰의 갱신과 userinfo 는 된다")
    void loginStoreOutageFailsClosed() throws Exception {
        InMemoryLoginTxStore store = (InMemoryLoginTxStore) txs;
        Map<String, Object> tokens = tokensForA("sid-0");                    // 저장소가 내려가기 전에 받은 토큰

        // ① 시작할 수 없다 — 왕복을 적어 둘 수 없으면 hub 로 보내지 않는다
        store.down = true;
        Browser browser = new Browser(base());
        Resp cannotStart = browser.get(authorizeUrl("svc-a", RP_A, "st-1"));
        assertThat(cannotStart.status()).isEqualTo(302);
        assertThat(cannotStart.location()).startsWith(RP_A + "?");
        assertThat(cannotStart.query()).containsEntry("error", "temporarily_unavailable").containsEntry("state", "st-1").doesNotContainKey("code");
        assertThat(cannotStart.setCookies()).isEmpty();

        // ② 콜백을 받을 수 없다 — 503 이고 hub 의 코드는 쓰지 않았다(저장소가 돌아오면 같은 주소가 된다)
        store.down = false;
        String tx = startLogin(browser, authorizeUrl("svc-a", RP_A, "st-1"));
        String code = hub.finish(tx, LoginOutcome.success(kim("svc-a", "sid-1")));
        store.down = true;
        Resp callbackDown = browser.get("/oidc/login/callback?tx=" + tx + "&code=" + code);
        assertThat(callbackDown.status()).isEqualTo(503);
        assertThat(callbackDown.headers().get("retry-after")).containsExactly("5");
        store.down = false;
        Resp back = browser.get("/oidc/login/callback?tx=" + tx + "&code=" + code);
        assertThat(back.status()).isEqualTo(302);

        // ③ 돌아온 인가 요청이 결과를 읽을 수 없다 — RP 에 temporarily_unavailable. 결과는 남아 있어 저장소가 돌아오면 code 가 나간다
        store.down = true;
        int loginsRegistered = hub.starts.size();
        Resp returnDown = browser.get(back.location());
        assertThat(returnDown.status()).isEqualTo(302);
        assertThat(returnDown.query()).containsEntry("error", "temporarily_unavailable").containsEntry("state", "st-1").doesNotContainKey("code");
        assertThat(hub.starts).as("쓰이지 않을 로그인 요청을 hub 에 등록하지 않는다").hasSize(loginsRegistered);
        // 그동안에도 이미 나간 토큰은 쓸 수 있다 — 갱신과 userinfo 는 이 저장소를 쓰지 않는다
        Resp refreshed = refresh((String) tokens.get("refresh_token"));
        assertThat(refreshed.status()).as(refreshed.body()).isEqualTo(200);
        assertThat(IssuerFlowSupport.get(base(), "/userinfo", (String) refreshed.json().get("access_token")).status()).isEqualTo(200);
        store.down = false;
        assertThat(browser.get(back.location()).query()).containsKey("code").containsEntry("state", "st-1");
    }
}
