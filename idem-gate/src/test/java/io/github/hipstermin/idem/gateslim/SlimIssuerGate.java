package io.github.hipstermin.idem.gateslim;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import io.github.hipstermin.idem.common.internal.InternalNonceStore;
import io.github.hipstermin.idem.gate.config.GateInternalApiConfiguration;
import io.github.hipstermin.idem.gate.config.GateSecurityConfig;
import io.github.hipstermin.idem.gate.issuer.HubStub;
import io.github.hipstermin.idem.gate.issuer.IssuerProperties;
import io.github.hipstermin.idem.gate.issuer.IssuerSecurityConfiguration;
import io.github.hipstermin.idem.gate.issuer.audit.RecordingIssuerAudit;
import io.github.hipstermin.idem.gate.issuer.authorization.AuthorizationTestBeans;
import io.github.hipstermin.idem.gate.issuer.authorization.IdemAuthorizationService;
import io.github.hipstermin.idem.gate.issuer.hub.HubGateway;
import io.github.hipstermin.idem.gate.issuer.key.IdemJwtEncoder;
import io.github.hipstermin.idem.gate.issuer.key.IssuerKeyTestSupport;
import io.github.hipstermin.idem.gate.issuer.key.SigningKeyRegistry;
import io.github.hipstermin.idem.gate.issuer.login.InMemoryLoginTxStore;
import io.github.hipstermin.idem.gate.issuer.login.LoginTxStore;
import io.github.hipstermin.idem.gate.issuer.login.OidcLoginCallbackController;
import io.github.hipstermin.idem.gate.issuer.logout.BackchannelLogoutQueue;
import io.github.hipstermin.idem.gate.issuer.logout.BackchannelLogoutSender;
import io.github.hipstermin.idem.gate.issuer.logout.HttpLogoutTokenPoster;
import io.github.hipstermin.idem.gate.issuer.logout.LogoutTokenFactory;
import io.github.hipstermin.idem.gate.issuer.logout.MemoryBackchannelLogoutStore;
import io.github.hipstermin.idem.gate.issuer.logout.OutboundTargetGuard;
import io.github.hipstermin.idem.gate.issuer.logout.RpInitiatedLogoutController;
import io.github.hipstermin.idem.gate.issuer.session.IssuerSessionEnd;
import io.github.hipstermin.idem.gate.issuer.session.IssuerSessionEndController;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.client.RestTemplate;

/**
 * 발급 엔진만 띄우는 작은 구성 — 발급 체인과 "나머지는 통과" 체인, 로그인 콜백, 로그아웃. DB · Redis 없이: 서명 키 · 인가 상태 · 로그인 왕복은 메모리, hub 는 대역.
 *
 * <p><b>gate 의 패키지({@code io.github.hipstermin.idem.gate}) 밖에 둔다.</b> 안에 두면 gate 전체를 띄우는 테스트의 컴포넌트 스캔에
 * 딸려 들어가고, 주 구성을 찾아 올라가는 테스트({@code @DataJpaTest})가 gate 대신 이것을 잡는다.
 */
@SpringBootConfiguration
@EnableAutoConfiguration
@Import({GateSecurityConfig.class, IssuerSecurityConfiguration.class, OidcLoginCallbackController.class, IssuerSessionEndController.class,
        RpInitiatedLogoutController.class, GateInternalApiConfiguration.class})
public class SlimIssuerGate {

    @Bean
    SigningKeyRegistry signingKeyRegistry() {
        return IssuerKeyTestSupport.newRegistry();
    }

    @Bean
    JwtEncoder issuerJwtEncoder(SigningKeyRegistry keys) {
        return new IdemJwtEncoder(keys);
    }

    @Bean
    JWKSource<SecurityContext> issuerJwkSource(SigningKeyRegistry keys) {
        return (selector, context) -> selector.select(new JWKSet(keys.publicJwks()));
    }

    /** 감사는 메모리에 모은다 — 테스트가 "무엇이 적혔는가" 를 본다. 줄 · 전달은 따로 본다. */
    @Bean
    RecordingIssuerAudit issuerAudit() {
        return new RecordingIssuerAudit();
    }

    @Bean
    IdemAuthorizationService issuerAuthorizationService(RecordingIssuerAudit audit) {
        return AuthorizationTestBeans.memoryService(audit);
    }

    @Bean
    @Primary
    HubStub hubStub() {
        return new HubStub();
    }

    /** 배달 표는 메모리에 — 이 구성에는 DB 가 없다. 실제 표는 gate 전체를 띄우는 통합 테스트가 같은 흐름으로 본다. */
    @Bean
    MemoryBackchannelLogoutStore backchannelLogoutStore() {
        return new MemoryBackchannelLogoutStore();
    }

    @Bean
    IssuerSessionEnd issuerSessionEnd(IdemAuthorizationService authorizations, MemoryBackchannelLogoutStore store, RecordingIssuerAudit audit) {
        return new IssuerSessionEnd(authorizations, new BackchannelLogoutQueue(store, Clock.systemUTC()), TransactionOperations.withoutTransaction(),
                audit);
    }

    /** RP 는 테스트가 루프백에 띄운 받는 곳이다 — 내부 주소를 허용한다(기본값은 막는다 — 스프링 연결 테스트가 본다). */
    @Bean(destroyMethod = "stop")
    BackchannelLogoutSender backchannelLogoutSender(MemoryBackchannelLogoutStore store, HubGateway hub, JwtEncoder encoder, IssuerProperties props,
                                                    RecordingIssuerAudit audit) {
        return new BackchannelLogoutSender(store, hub, new LogoutTokenFactory(encoder, props.issuer(), Duration.ofMinutes(2), Clock.systemUTC()),
                new OutboundTargetGuard(false, true, java.net.InetAddress::getAllByName, Duration.ofSeconds(3)), new HttpLogoutTokenPoster(Duration.ofSeconds(2), Duration.ofSeconds(3)), Clock.systemUTC(),
                Duration.ofHours(24), Duration.ofDays(7), 50, audit);
    }

    /** 내부 서명의 1회용 값도 메모리에 — 이 구성에는 Redis 가 없다(자동 구성이 만든 템플릿은 닿을 곳이 없다). */
    @Bean
    @Primary
    InternalNonceStore memoryNonceStore() {
        return InternalNonceStore.inMemory(Clock.systemUTC());
    }

    /** 로그인 왕복은 메모리에 — 이 구성에는 Redis 가 없다. Redis 구현은 gate 전체를 띄우는 통합 테스트가 같은 흐름으로 본다. */
    @Bean
    @Primary
    LoginTxStore memoryLoginTxStore() {
        return new InMemoryLoginTxStore(Clock.systemUTC());
    }

    /** hub 를 부르는 진짜 구현({@code HubHttpGateway})이 받는 것 — 만들어지기만 하고 불리지 않는다(대역이 앞선다). */
    @Bean
    RestTemplate restTemplate() {
        return new RestTemplate();
    }

    @Bean
    SessionCounter sessionCounter() {
        return new SessionCounter();
    }

    /** 만들어진 HTTP 세션을 센다 — gate 는 세션을 만들지 않는다는 약속을 본다. */
    public static class SessionCounter implements HttpSessionListener {

        public final AtomicInteger created = new AtomicInteger();

        @Override
        public void sessionCreated(HttpSessionEvent event) {
            created.incrementAndGet();
        }
    }
}
