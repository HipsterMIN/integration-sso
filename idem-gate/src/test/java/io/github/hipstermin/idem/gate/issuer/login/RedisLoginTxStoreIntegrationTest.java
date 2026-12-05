package io.github.hipstermin.idem.gate.issuer.login;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.hipstermin.idem.gate.issuer.hub.LoginOutcome;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Redis 구현을 실제 Redis 에서 — 스크립트({@code PTTL} + {@code SET NX PX})와 {@code GETDEL} 은 대역으로는 볼 수 없다.
 * {@code @Tag("integration")} — {@code ./gradlew :idem-gate:integrationTest}(Docker 필요).
 */
@Tag("integration")
@DisplayName("로그인 왕복 저장소 — Redis 구현(실제 Redis): 메모리 대역과 같은 약속, 그리고 열쇠 둘 · 남은 수명 · id 의 꼴 · 읽을 수 없는 값")
class RedisLoginTxStoreIntegrationTest extends LoginTxStoreContract {

    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);
    static LettuceConnectionFactory connections;
    static StringRedisTemplate redis;

    final AtomicReference<Duration> ahead = new AtomicReference<>(Duration.ZERO);
    final Clock clock = new Clock() {
        @Override public Instant instant() { return Instant.now().plus(ahead.get()); }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }

        @Override public Clock withZone(ZoneId zone) { return this; }
    };
    final RedisLoginTxStore store = new RedisLoginTxStore(redis, clock);

    @BeforeAll
    static void start() {
        REDIS.start();
        connections = new LettuceConnectionFactory(new RedisStandaloneConfiguration(REDIS.getHost(), REDIS.getMappedPort(6379)));
        connections.afterPropertiesSet();
        redis = new StringRedisTemplate(connections);
        redis.afterPropertiesSet();
    }

    @AfterAll
    static void stop() {
        connections.destroy();
        REDIS.stop();
    }

    @Override
    LoginTxStore store() {
        return store;
    }

    @Test
    @DisplayName("열쇠는 둘이다 — 왕복과 그 결과. 같은 해시 태그({id})를 쓰고, 왕복은 10분, 결과는 왕복의 남은 수명만큼만 산다. 꺼내면 둘 다 없다")
    void twoKeysWithTheRemainingLifetime() {
        String id = newId();
        String key = "idem:gate:oidc:tx:{" + id + "}";
        assertThat(RedisLoginTxStore.key(id)).isEqualTo(key);
        assertThat(RedisLoginTxStore.outcomeKey(id)).isEqualTo(key + ":outcome");

        store.save(tx(id));
        assertThat(redis.getExpire(key, TimeUnit.MILLISECONDS)).isBetween(595_000L, 600_000L);
        assertThat(redis.hasKey(key + ":outcome")).isFalse();
        assertThat(redis.opsForValue().get(key)).doesNotContain("outcome");          // 결과는 왕복의 값에 섞이지 않는다

        redis.expire(key, Duration.ofSeconds(100));                                   // 왕복이 9분쯤 지났다
        store.attach(id, LoginOutcome.success(login("sid-1")));
        assertThat(redis.getExpire(key + ":outcome", TimeUnit.MILLISECONDS)).isBetween(95_000L, 100_000L);
        assertThat(redis.getExpire(key, TimeUnit.MILLISECONDS)).isBetween(95_000L, 100_000L);      // 붙인다고 왕복이 오래 살지 않는다

        assertThat(store.take(id)).isPresent();
        assertThat(redis.hasKey(key)).isFalse();
        assertThat(redis.hasKey(key + ":outcome")).isFalse();
    }

    @Test
    @DisplayName("수명이 끝난 왕복은 없는 것이다 — Redis 가 지운 뒤에는 찾지도, 붙이지도(결과만 남지 않는다), 꺼내지도 못한다")
    void goneWhenRedisExpiresIt() throws Exception {
        String id = newId();
        store.save(tx(id));
        redis.expire(RedisLoginTxStore.key(id), Duration.ofMillis(50));
        Thread.sleep(200);

        assertThat(store.find(id)).isEmpty();
        assertThat(store.attach(id, LoginOutcome.success(login("sid-1")))).isFalse();
        assertThat(redis.hasKey(RedisLoginTxStore.outcomeKey(id))).isFalse();
        assertThat(store.take(id)).isEmpty();
    }

    @Test
    @DisplayName("만든 지 10분이 지난 왕복은 Redis 에 남아 있어도 없는 것이다(수명을 잘못 준 경우의 두 번째 문)")
    void tenMinutesByItsOwnClockToo() {
        String id = newId();
        store.save(tx(id));
        ahead.set(LoginTxStore.TTL.minusSeconds(5));
        assertThat(store.find(id)).isPresent();

        ahead.set(LoginTxStore.TTL.plusSeconds(5));
        assertThat(redis.hasKey(RedisLoginTxStore.key(id))).isTrue();
        assertThat(store.find(id)).isEmpty();
        assertThat(store.take(id)).isEmpty();
    }

    @Test
    @DisplayName("id 의 꼴이 다르면 넣지도 묻지도 않는다 — 열쇠에 들어가는 값이다(해시 태그를 닫는 글자, 다른 열쇠를 가리키는 값)")
    void idsOfAnotherShapeNeverReachRedis() {
        String real = newId();
        store.save(tx(real));
        store.attach(real, LoginOutcome.success(login("sid-1")));
        Set<String> before = redis.keys("*");

        for (String id : List.of("short", "a".repeat(19), "a".repeat(65), real + "}:outcome", real + "}", "{" + real, real.substring(0, 42) + ".",
                real.substring(0, 42) + " ", real.substring(0, 20) + "\n" + real.substring(21), "*".repeat(43), "가".repeat(43), "")) {
            assertThatThrownBy(() -> store.save(tx43(id))).as(id).isInstanceOf(IllegalArgumentException.class);
            assertThat(store.find(id)).as(id).isEmpty();
            assertThat(store.attach(id, LoginOutcome.error("access_denied", null))).as(id).isFalse();
            assertThat(store.take(id)).as(id).isEmpty();
        }

        assertThat(redis.keys("*")).isEqualTo(before);
        assertThat(store.find(real)).get().extracting(t -> t.outcome().login().sid()).isEqualTo("sid-1");
    }

    private static LoginTx tx43(String id) {
        return new LoginTx(id, "binding-hash", "svc-a", "a=1", Instant.now(), null);
    }

    @Test
    @DisplayName("Redis 에 닿지 않으면 \"그런 왕복은 없다\" 가 아니라 닿지 않는다고 말한다 — 네 메서드 모두. 부르는 쪽이 닫힌 쪽으로 실패한다")
    void unreachableRedisIsUnavailable() {
        LettuceConnectionFactory nowhere = new LettuceConnectionFactory(new RedisStandaloneConfiguration("127.0.0.1", 1));
        nowhere.afterPropertiesSet();
        try {
            StringRedisTemplate template = new StringRedisTemplate(nowhere);
            template.afterPropertiesSet();
            RedisLoginTxStore unreachable = new RedisLoginTxStore(template, clock);
            String id = newId();

            assertThatThrownBy(() -> unreachable.save(tx(id))).isInstanceOf(LoginStoreUnavailableException.class);
            assertThatThrownBy(() -> unreachable.find(id)).isInstanceOf(LoginStoreUnavailableException.class);
            assertThatThrownBy(() -> unreachable.attach(id, LoginOutcome.error("access_denied", null))).isInstanceOf(LoginStoreUnavailableException.class);
            assertThatThrownBy(() -> unreachable.take(id)).isInstanceOf(LoginStoreUnavailableException.class);
            // 꼴이 다른 id 는 닿기 전에 걸러진다
            assertThat(unreachable.find("short")).isEmpty();
        } finally {
            nowhere.destroy();
        }
    }

    @Test
    @DisplayName("읽을 수 없는 값은 버린다 — 반쪽짜리 왕복으로 로그인을 잇지 않는다")
    void unreadableValuesAreDropped() {
        String brokenTx = newId();
        redis.opsForValue().set(RedisLoginTxStore.key(brokenTx), "{not json", Duration.ofMinutes(5));
        assertThat(store.find(brokenTx)).isEmpty();
        assertThat(redis.hasKey(RedisLoginTxStore.key(brokenTx))).isFalse();

        String brokenOutcome = newId();
        store.save(tx(brokenOutcome));
        // 로그인 사실도 오류도 없는 결과 — LoginOutcome 이 받지 않는다
        redis.opsForValue().set(RedisLoginTxStore.outcomeKey(brokenOutcome), "{\"login\":null,\"error\":null}", Duration.ofMinutes(5));
        assertThat(store.take(brokenOutcome)).isEmpty();
        assertThat(redis.hasKey(RedisLoginTxStore.key(brokenOutcome))).isFalse();
        assertThat(redis.hasKey(RedisLoginTxStore.outcomeKey(brokenOutcome))).isFalse();

        String noCreatedAt = newId();
        redis.opsForValue().set(RedisLoginTxStore.key(noCreatedAt), "{\"id\":\"" + noCreatedAt + "\",\"clientId\":\"svc-a\"}", Duration.ofMinutes(5));
        assertThat(store.find(noCreatedAt)).isEmpty();
    }
}
