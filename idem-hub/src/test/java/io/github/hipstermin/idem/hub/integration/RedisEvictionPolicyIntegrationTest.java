package io.github.hipstermin.idem.hub.integration;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.hipstermin.idem.common.redis.RedisEvictionPolicyCheck;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;

/**
 * 2.0 fix-15 — 기동 때 Redis 의 밀어내기 정책을 본다. 실제 Redis 에 물어 읽는다(hub 는 Redisson 으로 붙는다 — INFO 의 답을 읽는 길이 다르다).
 */
@DisplayName("2.0 fix-15 — Redis 의 밀어내기 정책을 실제 Redis 에서 읽는다: 종전 설치본의 allkeys-lru 를 알아본다")
class RedisEvictionPolicyIntegrationTest extends IntegrationTestBase {

    @Autowired RedisEvictionPolicyCheck check;
    @Autowired RedisConnectionFactory connections;

    @Test
    @DisplayName("상한 없이 뜬 Redis(시험 · 리허설)는 밀어내지 않는다. 종전의 설치본처럼 상한과 allkeys-lru 를 주면 그 이름을 내고, noeviction 이면 아니다")
    void readsThePolicyFromRedis() {
        assertThat(check.evictingPolicy()).isNull();
        try (RedisConnection connection = connections.getConnection()) {
            connection.serverCommands().setConfig("maxmemory", "536870912");
            connection.serverCommands().setConfig("maxmemory-policy", "allkeys-lru");
            assertThat(check.evictingPolicy()).isEqualTo("allkeys-lru");

            connection.serverCommands().setConfig("maxmemory-policy", "noeviction");
            assertThat(check.evictingPolicy()).isNull();
        } finally {
            try (RedisConnection connection = connections.getConnection()) {
                connection.serverCommands().setConfig("maxmemory-policy", "noeviction");
                connection.serverCommands().setConfig("maxmemory", "0");
            }
        }
    }
}
