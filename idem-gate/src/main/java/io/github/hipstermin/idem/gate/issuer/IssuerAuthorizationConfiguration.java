package io.github.hipstermin.idem.gate.issuer;

import io.github.hipstermin.idem.gate.issuer.audit.IssuerAudit;
import io.github.hipstermin.idem.gate.issuer.authorization.AuthorizationCleanup;
import io.github.hipstermin.idem.gate.issuer.authorization.AuthorizationStore;
import io.github.hipstermin.idem.gate.issuer.authorization.IdemAuthorizationService;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 발급 엔진의 인가 상태 저장소 — {@code idem.gate.issuer.enabled=true} 일 때만 뜬다(2.0 PR-2.0-2c-3. 기본은 끔).
 * 발급 엔드포인트의 체인(2c-4)이 {@code OAuth2AuthorizationService} 로 받아 쓴다.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "idem.gate.issuer.enabled", havingValue = "true")
@EnableConfigurationProperties(IssuerProperties.class)
public class IssuerAuthorizationConfiguration {

    @Bean
    AuthorizationStore issuerAuthorizationStore(JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
        return new AuthorizationStore(jdbc, new TransactionTemplate(transactionManager));
    }

    @Bean
    IdemAuthorizationService issuerAuthorizationService(AuthorizationStore store, IssuerAudit audit) {
        return new IdemAuthorizationService(store, Clock.systemUTC(), audit);
    }

    /** 만료된 줄의 정리 — 주기는 {@code idem.gate.issuer.authorizations.cleanup-interval}. */
    @Bean
    AuthorizationCleanup issuerAuthorizationCleanup(AuthorizationStore store) {
        return new AuthorizationCleanup(store, Clock.systemUTC());
    }
}
