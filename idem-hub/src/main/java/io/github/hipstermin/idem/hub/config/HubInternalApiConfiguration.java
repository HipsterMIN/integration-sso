package io.github.hipstermin.idem.hub.config;

import io.github.hipstermin.idem.common.internal.InternalNonceStore;
import io.github.hipstermin.idem.common.internal.InternalSignature;
import io.github.hipstermin.idem.common.internal.InternalSignatureFilter;
import io.github.hipstermin.idem.common.internal.RedisInternalNonceStore;
import java.time.Clock;
import java.time.Duration;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * hub 의 내부 API({@code /api/internal/**}) — gate 가 부르는 경로의 문(2.0 fix-12, 4차 적대적 점검 M5).
 *
 * <p>내부 서명({@link InternalSignature})을 확인한 요청만 들인다. 서명은 받는 쪽 · 메서드 · 경로 · 시각 · 1회용 값 · 본문의 해시를 묶고,
 * 1회용 값은 한 번만 받는다. 종전에는 컨트롤러가 제각기 {@code HMAC(상관관계 ID:시각)} 을 봤다 — 요청의 어느 것도 묶지 않았고,
 * 서명을 보기 전에 본문을 읽었다(크기 상한 없이).
 *
 * <p>컨트롤러는 필터가 남긴 표시를 다시 본다({@link InternalSignatureFilter#verified}) — 필터의 경로 맞춤을 비켜 간 요청도 받지 않는다.
 * 비밀이 비어 있으면 기동하지 않는다({@code FailSecureBootGuard}).
 */
@Configuration
public class HubInternalApiConfiguration {

    /** 1회용 값의 저장소 — Redis. hub 의 인스턴스가 여럿이어도 한 번만 받는다. */
    @Bean
    InternalNonceStore internalNonceStore(StringRedisTemplate redis) {
        return new RedisInternalNonceStore(redis);
    }

    @Bean
    FilterRegistrationBean<InternalSignatureFilter> internalSignatureFilter(
            @Value("${idem.hub.gate.internal-sig-secret:}") String secret,
            @Value("${idem.hub.gate.internal-sig-ttl-seconds:60}") int ttlSeconds,
            InternalNonceStore nonces) {
        FilterRegistrationBean<InternalSignatureFilter> registration = new FilterRegistrationBean<>(new InternalSignatureFilter(
                InternalSignature.HUB, Set.of(InternalSignature.GATE), secret, Duration.ofSeconds(ttlSeconds), nonces, Clock.systemUTC(),
                InternalSignatureFilter.DEFAULT_MAX_BODY));
        registration.setName("internalSignatureFilter");
        registration.addUrlPatterns("/api/internal/*");
        return registration;
    }
}
