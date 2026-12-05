package io.github.hipstermin.idem.hub.fe.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

@DisplayName("FeSessionServiceImpl — 세션이 끝난 것을 알린다 · 표준 OIDC 로그인이 나간 세션의 표시 (2.0 PR-2.0-2e-1)")
class FeSessionEndedTest {

    private static final String SESSION = "idem:fe:session:";
    private static final String MARK = "idem:fe:oidc:";

    private final FakeRedis redis = new FakeRedis();
    private final List<Object> events = new ArrayList<>();
    private boolean listenerFails;
    private FeSessionServiceImpl sut;

    @BeforeEach
    void setUp() {
        sut = new FeSessionServiceImpl(redis.template(), event -> {
            if (listenerFails) throw new IllegalStateException("듣는 쪽이 실패했다");
            events.add(event);
        });
        ReflectionTestUtils.setField(sut, "slidingTtlMinutes", 30L);
        ReflectionTestUtils.setField(sut, "absoluteTimeoutMinutes", 480L);
    }

    @Test
    @DisplayName("세션을 끝내면 사건이 하나 난다 — sid · 사람 · 까닭. 표준 OIDC 로그인이 나가지 않은 세션은 그렇게 적혀 나간다")
    void expirePublishesOnce() {
        FeSession fe = sut.create("u1", "ar-1", "L2", null, null, null, "MOCK");

        sut.expire(fe.getFeSessionId());

        assertThat(events).containsExactly(new FeSessionEnded(fe.getSid(), "u1", FeSessionEnded.LOGOUT, false));
        assertThat(sut.findById(fe.getFeSessionId())).isEmpty();
        // 이미 끝난 세션 · 없는 세션을 끝내도 사건은 나지 않는다
        sut.expire(fe.getFeSessionId());
        sut.expire("no-such-session", FeSessionEnded.REAUTH_OTHER_USER);
        assertThat(events).hasSize(1);
    }

    @Test
    @DisplayName("표시: 표준 OIDC 로그인이 나갔다고 적으면 세션이 끝날 때의 사건에 실린다. 세션 값도 유휴 시간도 건드리지 않고, 세션이 끝나면 같이 지워진다")
    void markIsKeptApartAndCarriedByTheEvent() {
        FeSession fe = sut.create("u1", "ar-1", "L2", null, null, null, "MOCK");
        String key = SESSION + fe.getFeSessionId();
        redis.ttls.put(key, Duration.ofSeconds(777));                        // 유휴 시간이 이만큼 남았다
        byte[] before = redis.values.get(key);

        sut.markOidcLogin(fe.getFeSessionId());
        sut.markOidcLogin(fe.getFeSessionId());

        // 세션 값은 한 글자도 바뀌지 않는다 — 같은 세션을 다시 쓰는 다른 요청과 서로 덮어쓸 일이 없다
        assertThat(redis.values.get(key)).isEqualTo(before);
        assertThat(redis.ttls.get(key)).isEqualTo(Duration.ofSeconds(777));
        assertThat(redis.values).containsKey(MARK + fe.getFeSessionId());
        // 갱신 · 재인증 · 정책 적용이 세션을 통째로 다시 써도 표시는 남는다
        sut.refresh(fe.getFeSessionId());
        sut.reauthenticated(fe.getFeSessionId(), "ar-2", "L3", "MOCK");
        sut.applySessionPolicy(fe.getFeSessionId(), 10, 60, null);

        sut.expire(fe.getFeSessionId(), FeSessionEnded.REAUTH_OTHER_USER);

        assertThat(events).containsExactly(new FeSessionEnded(fe.getSid(), "u1", FeSessionEnded.REAUTH_OTHER_USER, true));
        assertThat(redis.values).doesNotContainKey(MARK + fe.getFeSessionId());
    }

    @Test
    @DisplayName("표시의 수명: 세션이 살 수 있는 가장 긴 시간(절대 만료까지)이다 — 세션보다 먼저 사라지지 않고, 유휴로 사라진 세션의 표시가 끝없이 남지도 않는다")
    void markLivesAsLongAsTheSessionCan() {
        FeSession fe = sut.create("u1", "ar-1", "L2", null, null, null, "MOCK");

        sut.markOidcLogin(fe.getFeSessionId());
        assertThat(redis.ttls.get(MARK + fe.getFeSessionId()).getSeconds()).isBetween(480 * 60L - 5, 480 * 60L);

        sut.applySessionPolicy(fe.getFeSessionId(), null, 1, null);          // 서비스의 정책이 절대 만료를 만든 지 1분 뒤로 당겼다
        sut.markOidcLogin(fe.getFeSessionId());
        assertThat(redis.ttls.get(MARK + fe.getFeSessionId()).getSeconds()).isBetween(1L, 60L);
    }

    @Test
    @DisplayName("표시: 없는 세션 · 이미 끝난 세션에는 적지 않는다")
    void markNeedsALiveSession() {
        FeSession fe = sut.create("u1", "ar-1", "L2", null, null, null, "MOCK");
        sut.expire(fe.getFeSessionId());

        sut.markOidcLogin("no-such-session");
        sut.markOidcLogin(fe.getFeSessionId());

        assertThat(redis.values.keySet()).noneMatch(k -> k.startsWith(MARK));
        assertThat(sut.findById(fe.getFeSessionId())).isEmpty();
    }

    @Test
    @DisplayName("표시는 지우면서 읽는다 — 같은 세션을 둘이 동시에 끝내도 '표준 OIDC 로그인이 나간 세션' 으로 알리는 것은 한 번이다")
    void markIsConsumedOnce() {
        FeSession fe = sut.create("u1", "ar-1", "L2", null, null, null, "MOCK");
        sut.markOidcLogin(fe.getFeSessionId());
        String key = SESSION + fe.getFeSessionId();
        byte[] session = redis.values.get(key);

        sut.expire(fe.getFeSessionId());
        redis.values.put(key, session);                                      // 다른 쪽은 세션이 지워지기 전에 읽었다
        sut.expire(fe.getFeSessionId());

        assertThat(events).containsExactly(new FeSessionEnded(fe.getSid(), "u1", FeSessionEnded.LOGOUT, true),
                new FeSessionEnded(fe.getSid(), "u1", FeSessionEnded.LOGOUT, false));
    }

    @Test
    @DisplayName("일괄 무효화: 그 사람의 세션마다 사건이 난다 — 준 사유와 함께, 표시가 있는 세션은 표시와 함께")
    void invalidateByUserPublishesPerSession() {
        FeSession oidc = sut.create("u1", "ar-1", "L2", null, null, null, "MOCK");
        FeSession handoffOnly = sut.create("u1", "ar-2", "L2", null, null, null, "MOCK");
        FeSession someoneElse = sut.create("u2", "ar-3", "L2", null, null, null, "MOCK");
        sut.markOidcLogin(oidc.getFeSessionId());

        sut.invalidateByQimUserId("u1", "WITHDRAWN");

        assertThat(events).containsExactlyInAnyOrder(new FeSessionEnded(oidc.getSid(), "u1", "WITHDRAWN", true),
                new FeSessionEnded(handoffOnly.getSid(), "u1", "WITHDRAWN", false));
        assertThat(sut.findBySid(oidc.getSid())).isEmpty();
        assertThat(sut.findBySid(someoneElse.getSid())).isPresent();
    }

    @Test
    @DisplayName("수명이 다한 세션을 읽다가 치우면 까닭은 EXPIRED 다 — 누가 끝낸 것이 아니다")
    void expiredOnReadIsToldApart() {
        FeSession fe = sut.create("u1", "ar-1", "L2", null, null, null, "MOCK");
        sut.markOidcLogin(fe.getFeSessionId());
        sut.applySessionPolicy(fe.getFeSessionId(), null, 1, null);          // 절대 만료를 1분 뒤로 당긴다
        FeSession stored = sut.findById(fe.getFeSessionId()).orElseThrow();
        redis.template().opsForValue().set(SESSION + fe.getFeSessionId(),
                stored.toBuilder().absoluteExpiresAt(Instant.now().minusSeconds(5)).build(), Duration.ofMinutes(5));

        assertThat(sut.findById(fe.getFeSessionId())).isEmpty();

        assertThat(events).containsExactly(new FeSessionEnded(fe.getSid(), "u1", FeSessionEnded.EXPIRED, true));
    }

    @Test
    @DisplayName("듣는 쪽이 실패해도 세션은 끝난다 — 알리지 못한 것이 로그아웃을 막지 않는다")
    void listenerFailureDoesNotKeepTheSession() {
        FeSession fe = sut.create("u1", "ar-1", "L2", null, null, null, "MOCK");
        listenerFails = true;

        sut.expire(fe.getFeSessionId());
        sut.invalidateByQimUserId("u1", "WITHDRAWN");

        assertThat(sut.findById(fe.getFeSessionId())).isEmpty();
        assertThat(sut.findBySid(fe.getSid())).isEmpty();
    }
}
