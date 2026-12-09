package io.github.hipstermin.idem.gate.issuer.limit;

import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

/** Redis 로 센다 — 올리기와 만료 걸기를 한 번에 한다(올린 뒤 죽어도 만료 없는 열쇠가 남지 않는다). */
public class RedisWindowCounter implements WindowCounter {

    private static final DefaultRedisScript<Long> INCREMENT = new DefaultRedisScript<>("""
            local cur = redis.call('INCR', KEYS[1])
            if cur == 1 then redis.call('EXPIRE', KEYS[1], tonumber(ARGV[1])) end
            return cur
            """, Long.class);

    private final StringRedisTemplate redis;

    public RedisWindowCounter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public long increment(String key, int ttlSeconds) {
        Long count = redis.execute(INCREMENT, List.of(key), String.valueOf(ttlSeconds));
        if (count == null) throw new IllegalStateException("Redis 가 수를 돌려주지 않았다");
        return count;
    }

    @Override
    public long current(String key) {
        String value = redis.opsForValue().get(key);
        if (value == null) return 0;
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
