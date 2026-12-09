package io.github.hipstermin.idem.gate.issuer;

import io.github.hipstermin.idem.gate.issuer.limit.ClientAuthFailures;
import io.github.hipstermin.idem.gate.issuer.limit.IssuerRateLimitFilter;
import io.github.hipstermin.idem.gate.issuer.limit.IssuerRateLimitProperties;
import io.github.hipstermin.idem.gate.issuer.limit.RedisWindowCounter;
import io.github.hipstermin.idem.gate.issuer.limit.WindowCounter;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 발급 엔진 엔드포인트의 요청 한도(2.0 PR-2.0-2e-4b). 발급 엔진이 꺼져 있으면 아무것도 만들지 않는다.
 *
 * <p>필터의 순서: 요청 주소를 정하는 필터({@code ClientAddressFilter}, 맨 앞) 바로 뒤, 보안 필터 체인의 앞.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "idem.gate.issuer.enabled", havingValue = "true")
@EnableConfigurationProperties(IssuerRateLimitProperties.class)
public class IssuerRateLimitConfiguration {

    static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 10;

    @Bean
    WindowCounter issuerWindowCounter(StringRedisTemplate redis) {
        return new RedisWindowCounter(redis);
    }

    @Bean
    ClientAuthFailures issuerClientAuthFailures(WindowCounter issuerWindowCounter, IssuerRateLimitProperties props) {
        return new ClientAuthFailures(issuerWindowCounter, Clock.systemUTC(), props.enabled() ? props.auditedClientAuthFailuresPerMinute() : 0);
    }

    @Bean
    FilterRegistrationBean<IssuerRateLimitFilter> issuerRateLimitFilter(WindowCounter issuerWindowCounter, IssuerRateLimitProperties props) {
        FilterRegistrationBean<IssuerRateLimitFilter> registration = new FilterRegistrationBean<>(
                new IssuerRateLimitFilter(issuerWindowCounter, props, Clock.systemUTC()));
        registration.setOrder(ORDER);
        registration.setName("issuerRateLimitFilter");
        return registration;
    }
}
