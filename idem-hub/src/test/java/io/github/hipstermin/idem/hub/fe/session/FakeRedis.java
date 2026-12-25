package io.github.hipstermin.idem.hub.fe.session;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

import io.github.hipstermin.idem.common.json.JsonMappers;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.serializer.GenericJacksonJsonRedisSerializer;

/**
 * 테스트용 Redis 대역 — 값을 <b>운영과 같은 직렬화기</b>로 바이트로 바꿔 두었다가 읽을 때 되돌린다.
 * 운영의 직렬화기는 타입을 싣지 않으므로 세션은 Map 으로 돌아온다. 대역이 객체를 그대로 돌려주면
 * "Map 에서 세션을 되살리는 코드가 필드를 빠뜨렸다" 는 결함을 테스트가 보지 못한다.
 */
final class FakeRedis {

    final Map<String, byte[]> values = new HashMap<>();
    final Map<String, Duration> ttls = new HashMap<>();
    final Map<String, Set<Object>> sets = new HashMap<>();
    private final GenericJacksonJsonRedisSerializer serializer = new GenericJacksonJsonRedisSerializer(JsonMappers.strict());

    @SuppressWarnings("unchecked")
    RedisTemplate<String, Object> template() {
        RedisTemplate<String, Object> redis = mock(RedisTemplate.class, withSettings().strictness(Strictness.LENIENT));
        ValueOperations<String, Object> v = mock(ValueOperations.class, withSettings().strictness(Strictness.LENIENT));
        SetOperations<String, Object> s = mock(SetOperations.class, withSettings().strictness(Strictness.LENIENT));
        lenient().when(redis.opsForValue()).thenReturn(v);
        lenient().when(redis.opsForSet()).thenReturn(s);

        lenient().when(v.get(any())).thenAnswer(inv -> get(inv.getArgument(0)));
        lenient().doAnswer(inv -> {
            values.put(inv.getArgument(0), serializer.serialize(inv.getArgument(1)));
            ttls.put(inv.getArgument(0), inv.getArgument(2));
            return null;
        }).when(v).set(anyString(), any(), any(Duration.class));

        // 있는 열쇠에만 쓴다(SET … XX) — 2.0 fix-14: 갱신 · 재인증 · 안내 플래그가 그사이 끝난 세션을 되살리지 않는다
        lenient().when(v.setIfPresent(anyString(), any(), any(Duration.class))).thenAnswer(inv -> {
            if (!values.containsKey(inv.<String>getArgument(0))) return false;
            values.put(inv.getArgument(0), serializer.serialize(inv.getArgument(1)));
            ttls.put(inv.getArgument(0), inv.getArgument(2));
            return true;
        });

        lenient().when(redis.delete(anyString())).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            boolean existed = values.remove(key) != null | sets.remove(key) != null;
            ttls.remove(key);
            return existed;
        });
        lenient().when(redis.getExpire(anyString())).thenAnswer(inv -> {
            Duration ttl = ttls.get(inv.<String>getArgument(0));
            return ttl == null ? -2L : ttl.getSeconds();
        });
        lenient().when(redis.expire(anyString(), any(Duration.class))).thenAnswer(inv -> {
            ttls.put(inv.getArgument(0), inv.getArgument(1));
            return true;
        });

        lenient().when(s.add(anyString(), any())).thenAnswer(inv -> {
            sets.computeIfAbsent(inv.getArgument(0), k -> new LinkedHashSet<>()).add(inv.getArgument(1));
            return 1L;
        });
        lenient().when(s.members(anyString())).thenAnswer(inv -> {
            Set<Object> members = sets.get(inv.<String>getArgument(0));
            return members == null ? Set.of() : new LinkedHashSet<>(members);
        });
        lenient().when(s.remove(anyString(), any())).thenAnswer(inv -> {
            Set<Object> members = sets.get(inv.<String>getArgument(0));
            return members != null && members.remove(inv.getArgument(1)) ? 1L : 0L;
        });
        return redis;
    }

    Object get(Object key) {
        byte[] raw = values.get(key);
        return raw == null ? null : serializer.deserialize(raw);
    }
}
