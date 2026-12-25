package io.github.hipstermin.idem.gate.config;

import io.github.hipstermin.idem.common.internal.InternalNonceStore;
import io.github.hipstermin.idem.common.internal.InternalSignature;
import io.github.hipstermin.idem.common.internal.InternalSignatureFilter;
import io.github.hipstermin.idem.common.internal.RedisInternalNonceStore;
import io.github.hipstermin.idem.common.redis.RedisEvictionPolicyCheck;
import java.time.Clock;
import java.time.Duration;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * gate 의 내부 API — hub 가 부르는 경로의 문(2.0 fix-12, 4차 적대적 점검 M5).
 *
 * <p>내부 서명({@link InternalSignature})을 확인한 요청만 들인다. 종전에는 컨트롤러가 제각기 {@code HMAC(상관관계 ID:시각)} 을 봤다 —
 * 요청의 어느 것도 묶지 않는 서명이었고, hub 로 가는 서명이 gate 에서도 통했다.
 * <ul>
 *   <li>{@code /api/v1/internal/**} — 세션 종료 통지</li>
 *   <li>{@code /api/v1/auth/broker-input} — 1.x 의 인증 정규화 입력(부르는 곳이 없다 — 경로는 fix-16 에서 정리한다)</li>
 * </ul>
 * 컨트롤러는 필터가 남긴 표시를 다시 본다({@link InternalSignatureFilter#verified}).
 */
@Configuration
public class GateInternalApiConfiguration {

    private static final Logger log = LoggerFactory.getLogger(GateInternalApiConfiguration.class);

    /** 1.x 의 시제품이 쓰던 공개된 기본값 — 운영에서 이 값이면 뜨지 않는다. */
    static final String INSECURE_DEFAULT = "ido-internal-secret";

    /**
     * 1회용 값의 저장소 — Redis. 인스턴스가 여럿이어도 한 번만 받는다. Redis 가 없는 구성(테스트 하네스)은 그 인스턴스 안에서만 기억한다.
     */
    /**
     * 기동 때 Redis 의 밀어내기 정책을 본다(2.0 fix-15) — 아래의 1회용 값과 로그인 왕복의 상태 · 요청 한도의 계수가 Redis 에 있다.
     * 밀려나면 같은 요청이 다시 통한다. 알리기만 한다. Redis 없이 뜨는 구성(시험)에서는 아무것도 하지 않는다.
     */
    @Bean
    ApplicationListener<ApplicationReadyEvent> redisEvictionPolicyCheck(ObjectProvider<RedisConnectionFactory> connections) {
        RedisConnectionFactory factory = connections.getIfAvailable();
        if (factory == null) return event -> { };
        return new RedisEvictionPolicyCheck(factory);
    }

    @Bean
    InternalNonceStore internalNonceStore(ObjectProvider<StringRedisTemplate> redis) {
        StringRedisTemplate template = redis.getIfAvailable();
        if (template != null) return new RedisInternalNonceStore(template);
        log.warn("[internal-sig] Redis 가 없다 — 내부 서명의 1회용 값을 이 인스턴스 안에서만 기억한다(인스턴스가 여럿이면 재사용을 막지 못한다)");
        return InternalNonceStore.inMemory(Clock.systemUTC());
    }

    @Bean
    FilterRegistrationBean<InternalSignatureFilter> internalSignatureFilter(
            @Value("${idem.gate.hub.internal-sig-secret:}") String secret,
            @Value("${idem.gate.hub.internal-sig-ttl-seconds:60}") int ttlSeconds,
            InternalNonceStore nonces, Environment environment) {
        requireSecretInProduction(secret, environment.acceptsProfiles(Profiles.of("prod", "stage")));
        FilterRegistrationBean<InternalSignatureFilter> registration = new FilterRegistrationBean<>(new InternalSignatureFilter(
                InternalSignature.GATE, Set.of(InternalSignature.HUB), secret, Duration.ofSeconds(ttlSeconds), nonces, Clock.systemUTC(),
                InternalSignatureFilter.DEFAULT_MAX_BODY));
        registration.setName("internalSignatureFilter");
        registration.addUrlPatterns("/api/v1/internal/*", "/api/v1/auth/broker-input");
        return registration;
    }

    /** 운영 · 스테이지에서는 비밀이 없거나 공개된 기본값이면 뜨지 않는다(1.x 의 검증기가 하던 일이다). */
    static void requireSecretInProduction(String secret, boolean hardened) {
        boolean missing = secret == null || secret.isBlank();
        boolean insecure = INSECURE_DEFAULT.equals(secret);
        if (hardened && (missing || insecure)) {
            throw new IllegalStateException("IDEM_HUB_INTERNAL_SIG_SECRET " + (missing ? "미설정" : "이 공개 기본값")
                    + " — 운영·스테이지에서는 기동을 거부합니다 (openssl rand -hex 32 로 생성해 주입)");
        }
        if (insecure) {
            log.error("[internal-sig] IDEM_HUB_INTERNAL_SIG_SECRET 가 공개된 기본값이다 — 32자 이상의 무작위 값으로 바꾼다");
        }
    }
}
