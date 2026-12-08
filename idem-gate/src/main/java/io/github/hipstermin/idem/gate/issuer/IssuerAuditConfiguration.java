package io.github.hipstermin.idem.gate.issuer;

import io.github.hipstermin.idem.gate.issuer.audit.IssuerAudit;
import io.github.hipstermin.idem.gate.issuer.audit.IssuerAuditRelay;
import io.github.hipstermin.idem.gate.issuer.audit.IssuerAuditStore;
import io.github.hipstermin.idem.gate.issuer.hub.HubGateway;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 발급 엔진의 사건을 hub 의 감사로 넘기기(2.0 PR-2.0-2e-4a) — {@code idem.gate.issuer.enabled=true} 일 때만 뜬다.
 * 설정은 {@code idem.gate.issuer.audit.*}.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "idem.gate.issuer.enabled", havingValue = "true")
@EnableConfigurationProperties(IssuerProperties.class)
public class IssuerAuditConfiguration {

    @Bean
    IssuerAuditStore issuerAuditStore(JdbcTemplate jdbc) {
        return new IssuerAuditStore(jdbc);
    }

    /** 사건이 난 자리가 부르는 것 — 줄에 적는다. */
    @Bean
    IssuerAudit issuerAudit(IssuerAuditStore store) {
        return new IssuerAudit(store, Clock.systemUTC());
    }

    /** 줄에 적힌 사건을 hub 로 — 주기는 {@code idem.gate.issuer.audit.interval}(기본 5초). */
    @Bean(destroyMethod = "stop")
    IssuerAuditRelay issuerAuditRelay(IssuerAuditStore store, HubGateway hub, IssuerProperties props) {
        return new IssuerAuditRelay(store, hub, Clock.systemUTC(), props.audit().batchSize(), props.audit().alarmAfter());
    }
}
