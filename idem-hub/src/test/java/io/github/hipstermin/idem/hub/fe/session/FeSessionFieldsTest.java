package io.github.hipstermin.idem.hub.fe.session;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.hipstermin.idem.common.json.JsonMappers;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.serializer.GenericJacksonJsonRedisSerializer;

/**
 * 세션의 필드는 여러 곳에서 다시 조립된다(Redis 에서 읽기 · 갱신 · 정책 적용 · 플래그). 한 곳이라도 필드를 빠뜨리면 그 값은
 * <b>조용히</b> 사라진다 — 2.0 에서 더한 {@code sid} 가 그렇게 사라지면 토큰과 세션의 연결이 끊긴다. 필드를 이름으로 세지 않고
 * 클래스의 필드 전부를 돌며 본다: 필드를 더하면 이 테스트의 세션에도 값을 줘야 하고(안 주면 실패), 그러면 나머지가 지켜진다.
 */
@DisplayName("FeSession — 필드는 다시 조립돼도 빠지지 않는다 (2.0 PR-2.0-2d-2)")
class FeSessionFieldsTest {

    private static final Instant T = Instant.parse("2026-12-05T01:02:03.456789Z");

    static FeSession full() {
        return FeSession.builder()
                .feSessionId("fe-full").qimUserId("u-full").authResultId("ar-full").authLevel("L2")
                .createdAt(T).lastActivityAt(T.plusSeconds(60)).absoluteExpiresAt(T.plus(Duration.ofHours(8)))
                .returnUrl("https://portal.example.org/back")
                .idpSub("kc-sub").idpSid("kc-sid")
                .sid("sid-full").providerCode("MOCK").authTime(T.plusSeconds(5))
                .advisoryFlag(true)
                .build();
    }

    @Test
    @DisplayName("테스트의 세션은 모든 필드에 값이 있다 — 필드를 더했다면 여기에도 더한다")
    void theFixtureCoversEveryField() throws Exception {
        FeSession session = full();
        for (Field field : fields()) {
            Object value = field.get(session);
            assertThat(value).as("FeSession.%s 에 값이 없다 — full() 에 더하라", field.getName()).isNotNull().isNotEqualTo(false);
        }
    }

    @Test
    @DisplayName("Redis 를 다녀와도 모든 필드가 그대로다(운영과 같은 직렬화기 — 세션은 Map 으로 돌아온다)")
    void survivesTheRedisRoundTrip() throws Exception {
        GenericJacksonJsonRedisSerializer serializer = new GenericJacksonJsonRedisSerializer(JsonMappers.strict());
        Object stored = serializer.deserialize(serializer.serialize(full()));
        assertThat(stored).as("운영의 직렬화기는 타입을 싣지 않는다").isInstanceOf(java.util.Map.class);

        assertSameFields(FeSessionServiceImpl.castSession(stored), full());
    }

    @Test
    @DisplayName("플래그만 바꾼 사본도 나머지 필드를 다 갖는다")
    void advisoryCopyKeepsEverythingElse() throws Exception {
        FeSession cleared = full().withAdvisoryFlag(false);
        assertThat(cleared.isAdvisoryFlag()).isFalse();
        assertSameFields(cleared.withAdvisoryFlag(true), full());
    }

    static void assertSameFields(FeSession actual, FeSession expected, String... except) throws Exception {
        java.util.Set<String> skip = java.util.Set.of(except);
        for (Field field : fields()) {
            if (skip.contains(field.getName())) continue;
            assertThat(field.get(actual)).as("FeSession.%s", field.getName()).isEqualTo(field.get(expected));
        }
    }

    private static java.util.List<Field> fields() {
        java.util.List<Field> out = new java.util.ArrayList<>();
        for (Field field : FeSession.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) continue;
            field.setAccessible(true);
            out.add(field);
        }
        return out;
    }
}
