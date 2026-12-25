package io.github.hipstermin.idem.common.internal;

import java.time.Duration;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 1회용 값을 Redis 에 적는다({@code SET NX}) — 인스턴스가 여럿이어도 한 번만 받는다(2.0 fix-12).
 * 이 모듈은 Redis 를 직접 의존하지 않는다 — 쓰는 모듈(gate · hub)의 것을 쓴다.
 */
public class RedisInternalNonceStore implements InternalNonceStore {

    static final String KEY_PREFIX = "idem:internal-nonce:";

    private final StringRedisTemplate redis;

    public RedisInternalNonceStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public boolean firstUse(String receiver, String nonce, Duration ttl) {
        Boolean written = redis.opsForValue().setIfAbsent(KEY_PREFIX + receiver + ":" + nonce, "1", ttl);
        if (written == null) throw new IllegalStateException("1회용 값을 적지 못했다");
        return written;
    }
}
