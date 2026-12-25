package io.github.hipstermin.idem.hub.fe.session;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * {@link FeServiceLogins} 의 Redis 구현(2.0 fix-14).
 * <ul>
 *   <li>{@code idem:hub:fe:svc-idle:{세션}:{서비스}} — 유휴 시계. 수명이 곧 그 서비스의 유휴 한도다.</li>
 *   <li>{@code idem:hub:fe:svc-logins:{서비스}:{사용자}} — 그 서비스에 로그인한 그 사람의 세션들(정렬 집합, 점수는 로그인한 때).</li>
 *   <li>{@code idem:hub:fe:svc-out:{세션}:{서비스}} — 동시 세션 상한에서 밀려났다는 표시.</li>
 * </ul>
 * 뒤의 둘은 세션이 살 수 있는 가장 긴 시간(설치본의 절대 만료)만큼 둔다. Redis 오류는 예외로 올라간다 — 판정은 닫힌 쪽이다.
 */
@Component
public class RedisFeServiceLogins implements FeServiceLogins {

    static final String IDLE_PREFIX = "idem:hub:fe:svc-idle:";
    static final String LOGINS_PREFIX = "idem:hub:fe:svc-logins:";
    static final String OUT_PREFIX = "idem:hub:fe:svc-out:";

    private final StringRedisTemplate redis;
    private final Duration longest;

    public RedisFeServiceLogins(StringRedisTemplate redis, @Value("${idem.hub.fe.session.absolute-timeout-minutes:480}") long absoluteTimeoutMinutes) {
        this.redis = redis;
        this.longest = Duration.ofMinutes(Math.max(1, absoluteTimeoutMinutes));
    }

    @Override
    public void start(String feSessionId, String serviceCode, Duration idle) {
        redis.delete(OUT_PREFIX + feSessionId + ":" + serviceCode);
        if (idle != null) redis.opsForValue().set(IDLE_PREFIX + feSessionId + ":" + serviceCode, "1", idle);
    }

    @Override
    public boolean touch(String feSessionId, String serviceCode, Duration idle) {
        // 있는 열쇠의 수명만 늘린다 — 다 된 시계를 되살리지 않는다
        return Boolean.TRUE.equals(redis.expire(IDLE_PREFIX + feSessionId + ":" + serviceCode, idle));
    }

    @Override
    public boolean active(String feSessionId, String serviceCode) {
        return Boolean.TRUE.equals(redis.hasKey(IDLE_PREFIX + feSessionId + ":" + serviceCode));
    }

    @Override
    public boolean displaced(String feSessionId, String serviceCode) {
        return Boolean.TRUE.equals(redis.hasKey(OUT_PREFIX + feSessionId + ":" + serviceCode));
    }

    @Override
    public List<String> admit(String serviceCode, String qimUserId, String feSessionId, int limit, Instant now, Predicate<String> alive) {
        String key = LOGINS_PREFIX + serviceCode + ":" + qimUserId;
        redis.opsForZSet().add(key, feSessionId, now.toEpochMilli());
        redis.expire(key, longest);
        Set<String> members = redis.opsForZSet().range(key, 0, -1);          // 오래된 로그인부터
        List<String> displaced = new ArrayList<>();
        if (members == null) return displaced;
        List<String> living = new ArrayList<>();
        for (String member : members) {
            if (member.equals(feSessionId) || alive.test(member)) living.add(member);
            else redis.opsForZSet().remove(key, member);                     // 끝난 세션은 자리를 차지하지 않는다
        }
        for (int i = 0; i < living.size() - limit; i++) {
            String oldest = living.get(i);
            if (oldest.equals(feSessionId)) continue;                        // 방금 들어온 세션은 남긴다
            redis.opsForZSet().remove(key, oldest);
            redis.opsForValue().set(OUT_PREFIX + oldest + ":" + serviceCode, "1", longest);
            redis.delete(IDLE_PREFIX + oldest + ":" + serviceCode);
            displaced.add(oldest);
        }
        return displaced;
    }
}
