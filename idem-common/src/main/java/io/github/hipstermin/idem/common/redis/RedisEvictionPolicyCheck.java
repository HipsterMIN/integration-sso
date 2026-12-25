package io.github.hipstermin.idem.common.redis;

import java.util.Properties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;

/**
 * 기동 때 Redis 의 밀어내기 정책을 본다(2.0 fix-15 — 4차 적대적 점검).
 *
 * <p><b>Idem 은 Redis 에 캐시가 아니라 상태를 둔다</b> — 세션과 그 색인, 1회용 값(재사용 방지), 요청 한도의 계수, 폴링 위치.
 * 밀어내기가 켜져 있으면({@code allkeys-*} · {@code volatile-*}) 메모리가 찼을 때 Redis 가 그것을 조용히 지운다: 세션의 색인은 로그인 ·
 * 무효화 때만 닿아서 요청마다 읽는 세션보다 먼저 지워지고, 그 뒤로는 계정을 꺼도 그 세션이 끝나지 않는다. 1회용 값이 지워지면
 * 같은 요청이 다시 통한다. 종전의 설치본(compose)은 {@code allkeys-lru} 였다.
 *
 * <p>{@code noeviction} 이면 찼을 때 쓰기가 실패한다 — 새 로그인이 눈에 보이게 실패하고, 있는 상태는 남는다. 알리기만 한다:
 * 바깥의 Redis(관리형 서비스)는 정책을 바꾸는 데 시간이 걸리고, 상한이 없는 Redis 는 정책이 무엇이든 밀어내지 않는다.
 */
public class RedisEvictionPolicyCheck implements ApplicationListener<ApplicationReadyEvent> {

    private static final Logger log = LoggerFactory.getLogger(RedisEvictionPolicyCheck.class);

    private final RedisConnectionFactory connections;

    public RedisEvictionPolicyCheck(RedisConnectionFactory connections) {
        this.connections = connections;
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        String policy = evictingPolicy();
        if (policy != null) {
            log.warn("Redis 의 밀어내기 정책이 {} 다. Idem 은 Redis 에 상태를 둔다(세션과 그 색인 · 1회용 값 · 요청 한도의 계수) — 메모리가 차면 Redis 가 "
                    + "그것을 조용히 지운다: 세션의 색인이 세션보다 먼저 지워지면 계정을 꺼도 그 세션이 끝나지 않고, 1회용 값이 지워지면 같은 요청이 "
                    + "다시 통한다. maxmemory-policy 를 noeviction 으로 두고 메모리 사용량을 감시한다(차면 쓰기가 실패한다 — 눈에 보인다)", policy);
        }
    }

    /** @return 밀어내기가 켜진 정책의 이름. 밀어내지 않거나(noeviction · 상한 없음) 알 수 없으면 null */
    public String evictingPolicy() {
        try (RedisConnection connection = connections.getConnection()) {
            return evicting(connection.serverCommands().info("memory"));
        } catch (RuntimeException e) {
            // INFO 를 막아 둔 Redis 도 있다 — 기동을 막지 않는다
            log.debug("Redis 의 밀어내기 정책을 읽지 못했다: {}", e.toString());
            return null;
        }
    }

    static String evicting(Properties memory) {
        if (memory == null) return null;
        String policy = memory.getProperty("maxmemory_policy");
        if (policy == null || policy.isBlank() || "noeviction".equalsIgnoreCase(policy.trim())) return null;
        String limit = memory.getProperty("maxmemory");
        if (limit != null && "0".equals(limit.trim())) return null;          // 상한이 없으면 밀어내지 않는다
        return policy.trim();
    }
}
