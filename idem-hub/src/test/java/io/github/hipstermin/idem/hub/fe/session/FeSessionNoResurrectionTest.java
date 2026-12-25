package io.github.hipstermin.idem.hub.fe.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

@DisplayName("끝난 세션은 되살아나지 않는다(2.0 fix-14 — 4차 점검 M8) — 갱신 · 재인증 · 안내 플래그는 있는 세션에만 쓴다. "
        + "종전에는 읽고 → 고쳐 → 조건 없이 써서, 그 사이에 끝난 세션(관리자가 계정을 껐다)을 늦게 온 쓰기가 색인 없이 되살렸다")
class FeSessionNoResurrectionTest {

    static final String SESSION = "idem:fe:session:";

    private final FakeRedis redis = new FakeRedis();
    private final List<Object> events = new ArrayList<>();
    private FeSessionServiceImpl sut;

    @BeforeEach
    void setUp() {
        sut = new FeSessionServiceImpl(redis.template(), events::add);
        ReflectionTestUtils.setField(sut, "slidingTtlMinutes", 30L);
        ReflectionTestUtils.setField(sut, "absoluteTimeoutMinutes", 480L);
    }

    /** 세션을 읽은 직후 — 쓰기 전에 — 다른 쪽이 그 사람의 세션을 전부 끝낸다. */
    private FeSessionServiceImpl endedBetweenReadAndWrite(String userId) {
        FakeRedis racing = redis;
        org.springframework.data.redis.core.RedisTemplate<String, Object> template = racing.template();
        org.springframework.data.redis.core.ValueOperations<String, Object> values = template.opsForValue();
        // 첫 읽기는 세션을 돌려주고, 그 직후 무효화가 끼어든다
        java.util.concurrent.atomic.AtomicBoolean interleaved = new java.util.concurrent.atomic.AtomicBoolean();
        org.mockito.Mockito.lenient().when(values.get(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> {
            Object value = racing.get(inv.getArgument(0));
            String key = String.valueOf(inv.<Object>getArgument(0));
            if (key.startsWith(SESSION) && value != null && interleaved.compareAndSet(false, true)) {
                sut.invalidateByQimUserId(userId, "ACCOUNT_DISABLED");       // 관리자가 계정을 껐다
            }
            return value;
        });
        FeSessionServiceImpl racer = new FeSessionServiceImpl(template, events::add);
        ReflectionTestUtils.setField(racer, "slidingTtlMinutes", 30L);
        ReflectionTestUtils.setField(racer, "absoluteTimeoutMinutes", 480L);
        return racer;
    }

    @Test
    @DisplayName("갱신: 읽은 뒤에 세션이 끝나면 쓰지 않는다 — 세션은 없는 채로 남고 갱신은 '없다' 로 답한다")
    void refreshDoesNotResurrect() {
        FeSession fe = sut.create("u1", "ar-1", "L2", null, "MOCK");
        FeSessionServiceImpl racer = endedBetweenReadAndWrite("u1");

        assertThatThrownBy(() -> racer.refresh(fe.getFeSessionId())).isInstanceOf(NoSuchElementException.class)
                .hasMessageNotContaining(fe.getFeSessionId());                // 쿠키 값은 예외의 글에 싣지 않는다

        assertThat(redis.values).as("끝난 세션이 되살아나지 않았다").doesNotContainKey(SESSION + fe.getFeSessionId());
        assertThat(sut.findById(fe.getFeSessionId())).isEmpty();
        assertThat(sut.findBySid(fe.getSid())).isEmpty();
    }

    @Test
    @DisplayName("재인증 · 안내 플래그도 같다 — 그사이 끝난 세션에는 쓰지 않는다")
    void reauthenticationAndAdvisoryDoNotResurrect() {
        FeSession first = sut.create("u1", "ar-1", "L1", null, "MOCK");
        assertThat(endedBetweenReadAndWrite("u1").reauthenticated(first.getFeSessionId(), "ar-2", "L2", "MOCK")).isEmpty();
        assertThat(redis.values).doesNotContainKey(SESSION + first.getFeSessionId());

        FeSession second = sut.create("u2", "ar-1", "L1", null, "MOCK");
        FeSessionServiceImpl racer = endedBetweenReadAndWrite("u2");
        racer.markAdvisoryFlag("u2", "PROFILE_CHANGED");
        assertThat(redis.values).doesNotContainKey(SESSION + second.getFeSessionId());
    }

    @Test
    @DisplayName("살아 있는 세션의 갱신 · 재인증은 그대로 된다 — 유휴 시간은 설치본의 값이고 절대 만료를 넘지 않는다")
    void liveSessionsAreStillRewritten() {
        FeSession fe = sut.create("u1", "ar-1", "L1", null, "MOCK");

        FeSession refreshed = sut.refresh(fe.getFeSessionId());
        assertThat(refreshed.getLastActivityAt()).isAfterOrEqualTo(fe.getLastActivityAt());
        assertThat(redis.ttls.get(SESSION + fe.getFeSessionId())).isEqualTo(Duration.ofMinutes(30));
        assertThat(sut.reauthenticated(fe.getFeSessionId(), "ar-2", "L2", "LOCAL_PASSWORD").orElseThrow().getAuthLevel()).isEqualTo("L2");
        assertThat(sut.findBySid(fe.getSid())).isPresent();
    }
}
