package io.github.hipstermin.idem.common.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Properties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.RedisConnectionFactory;

@DisplayName("2.0 fix-15 — Redis 의 밀어내기 정책: Idem 은 Redis 에 상태를 둔다. 밀어내기가 켜져 있으면 기동 때 알린다")
class RedisEvictionPolicyCheckTest {

    static Properties memory(String policy, String limit) {
        Properties p = new Properties();
        if (policy != null) p.setProperty("maxmemory_policy", policy);
        if (limit != null) p.setProperty("maxmemory", limit);
        return p;
    }

    @Test
    @DisplayName("상한이 있고 정책이 noeviction 이 아니면 그 이름을 낸다 — 종전의 설치본(allkeys-lru · 512MB)이 그랬다. "
            + "noeviction 이거나 상한이 없으면(밀어내지 않는다) 아니다")
    void evictingPolicies() {
        assertThat(RedisEvictionPolicyCheck.evicting(memory("allkeys-lru", "536870912"))).isEqualTo("allkeys-lru");
        assertThat(RedisEvictionPolicyCheck.evicting(memory("volatile-ttl", "1048576"))).isEqualTo("volatile-ttl");
        assertThat(RedisEvictionPolicyCheck.evicting(memory("volatile-lru", null))).as("상한을 알 수 없으면 정책으로 본다").isEqualTo("volatile-lru");
        assertThat(RedisEvictionPolicyCheck.evicting(memory("noeviction", "536870912"))).isNull();
        assertThat(RedisEvictionPolicyCheck.evicting(memory("allkeys-lru", "0"))).isNull();
        assertThat(RedisEvictionPolicyCheck.evicting(memory(null, "536870912"))).isNull();
        assertThat(RedisEvictionPolicyCheck.evicting(null)).isNull();
    }

    @Test
    @DisplayName("Redis 에 묻지 못해도 기동을 막지 않는다(INFO 를 막아 둔 관리형 Redis · 연결 실패)")
    void neverBlocksStartup() {
        RedisConnectionFactory factory = mock(RedisConnectionFactory.class);
        when(factory.getConnection()).thenThrow(new RedisConnectionFailureException("down"));
        RedisEvictionPolicyCheck check = new RedisEvictionPolicyCheck(factory);

        assertThat(check.evictingPolicy()).isNull();
        check.onApplicationEvent(null);
    }
}
