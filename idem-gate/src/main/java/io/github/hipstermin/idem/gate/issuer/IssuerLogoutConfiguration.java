package io.github.hipstermin.idem.gate.issuer;

import io.github.hipstermin.idem.gate.issuer.audit.IssuerAudit;
import io.github.hipstermin.idem.gate.issuer.authorization.IdemAuthorizationService;
import io.github.hipstermin.idem.gate.issuer.hub.HubGateway;
import io.github.hipstermin.idem.gate.issuer.logout.BackchannelLogoutQueue;
import io.github.hipstermin.idem.gate.issuer.logout.BackchannelLogoutSender;
import io.github.hipstermin.idem.gate.issuer.logout.BackchannelLogoutStore;
import io.github.hipstermin.idem.gate.issuer.logout.HttpLogoutTokenPoster;
import io.github.hipstermin.idem.gate.issuer.logout.LogoutTokenFactory;
import io.github.hipstermin.idem.gate.issuer.logout.LogoutTokenPoster;
import io.github.hipstermin.idem.gate.issuer.logout.OutboundTargetGuard;
import io.github.hipstermin.idem.gate.issuer.session.IssuerSessionEnd;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 발급 엔진의 세션 종료와 Back-Channel Logout 송신(2.0 PR-2.0-2e-2) — {@code idem.gate.issuer.enabled=true} 일 때만 뜬다.
 * 설정은 {@code idem.gate.issuer.backchannel-logout.*}.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "idem.gate.issuer.enabled", havingValue = "true")
@EnableConfigurationProperties(IssuerProperties.class)
public class IssuerLogoutConfiguration {

    @Bean
    BackchannelLogoutStore issuerBackchannelLogoutStore(JdbcTemplate jdbc) {
        return new BackchannelLogoutStore(jdbc);
    }

    @Bean
    BackchannelLogoutQueue issuerBackchannelLogoutQueue(BackchannelLogoutStore store) {
        return new BackchannelLogoutQueue(store, Clock.systemUTC());
    }

    /** 세션 종료 — 인가 상태 폐기와 알릴 줄 만들기를 한 트랜잭션으로. */
    @Bean
    IssuerSessionEnd issuerSessionEnd(IdemAuthorizationService authorizations, BackchannelLogoutQueue logouts,
                                      PlatformTransactionManager transactionManager, IssuerAudit audit) {
        return new IssuerSessionEnd(authorizations, logouts, new TransactionTemplate(transactionManager), audit);
    }

    @Bean
    LogoutTokenFactory issuerLogoutTokenFactory(JwtEncoder encoder, IssuerProperties props) {
        return new LogoutTokenFactory(encoder, props.issuer(), props.backchannelLogout().tokenTtl(), Clock.systemUTC());
    }

    @Bean(destroyMethod = "close")
    OutboundTargetGuard issuerLogoutTargetGuard(IssuerProperties props) {
        IssuerProperties.BackchannelLogout config = props.backchannelLogout();
        if (config.allowLoopback()) {
            org.slf4j.LoggerFactory.getLogger(IssuerLogoutConfiguration.class).warn(
                    "Back-Channel Logout: 루프백으로 풀리는 RP 에도 보낸다(allow-loopback) — 개발 · 테스트 전용이다. 운영에서는 끈다");
        }
        // 이름 풀이의 기한은 연결 제한 시간과 같다 — 풀지 못한 이름은 닿지 못한 RP 와 같이 다룬다
        return new OutboundTargetGuard(config.allowPrivateHosts(), config.allowLoopback(), java.net.InetAddress::getAllByName, config.connectTimeout());
    }

    @Bean
    LogoutTokenPoster issuerLogoutTokenPoster(IssuerProperties props) {
        return new HttpLogoutTokenPoster(props.backchannelLogout().connectTimeout(), props.backchannelLogout().readTimeout());
    }

    @Bean(destroyMethod = "stop")
    BackchannelLogoutSender issuerBackchannelLogoutSender(BackchannelLogoutStore store, HubGateway hub, LogoutTokenFactory tokens,
                                                          OutboundTargetGuard guard, LogoutTokenPoster poster, IssuerProperties props,
                                                          IssuerAudit audit) {
        IssuerProperties.BackchannelLogout config = props.backchannelLogout();
        return new BackchannelLogoutSender(store, hub, tokens, guard, poster, Clock.systemUTC(), config.giveUpAfter(), config.retention(),
                config.batchSize(), audit);
    }
}
