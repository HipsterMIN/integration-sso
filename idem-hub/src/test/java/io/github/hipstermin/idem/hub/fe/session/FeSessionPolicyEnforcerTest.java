package io.github.hipstermin.idem.hub.fe.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import io.github.hipstermin.idem.common.domain.HandoffPayload;
import io.github.hipstermin.idem.hub.domain.IntegrationType;
import io.github.hipstermin.idem.hub.fe.session.FeSessionPolicyEnforcer.Verdict;
import io.github.hipstermin.idem.hub.serviceprofile.ServiceProfile;
import io.github.hipstermin.idem.hub.serviceprofile.ServiceProfileService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("서비스의 세션 한도(policy.session)는 그 서비스의 판정에만 쓴다 — hub 의 세션은 조이지도 끝내지도 않는다(2.0 fix-14, 4차 점검 M7)")
class FeSessionPolicyEnforcerTest {

    @Mock ServiceProfileService profiles;
    @Mock FeSessionService sessions;

    Instant now = Instant.parse("2026-12-25T09:00:00Z");
    final Clock clock = new Clock() {
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    };
    final MemoryLogins logins = new MemoryLogins();
    FeSessionPolicyEnforcer sut;

    /** 대역 — 열쇠마다 수명을 든다(시계가 지나면 없다). */
    class MemoryLogins implements FeServiceLogins {
        final Map<String, Instant> idleUntil = new HashMap<>();
        final Set<String> out = new HashSet<>();
        final Map<String, Map<String, Instant>> byService = new HashMap<>();

        @Override public void start(String feSessionId, String serviceCode, Duration idle) {
            out.remove(feSessionId + ":" + serviceCode);
            if (idle != null) idleUntil.put(feSessionId + ":" + serviceCode, now.plus(idle));
        }

        @Override public boolean touch(String feSessionId, String serviceCode, Duration idle) {
            if (!active(feSessionId, serviceCode)) return false;
            idleUntil.put(feSessionId + ":" + serviceCode, now.plus(idle));
            return true;
        }

        @Override public boolean active(String feSessionId, String serviceCode) {
            Instant until = idleUntil.get(feSessionId + ":" + serviceCode);
            return until != null && until.isAfter(now);
        }

        @Override public boolean displaced(String feSessionId, String serviceCode) {
            return out.contains(feSessionId + ":" + serviceCode);
        }

        @Override public List<String> admit(String serviceCode, String qimUserId, String feSessionId, int limit, Instant at, Predicate<String> alive) {
            Map<String, Instant> members = byService.computeIfAbsent(serviceCode + ":" + qimUserId, k -> new LinkedHashMap<>());
            members.put(feSessionId, at);
            members.keySet().removeIf(id -> !id.equals(feSessionId) && !alive.test(id));
            List<String> oldestFirst = members.entrySet().stream().sorted(Map.Entry.comparingByValue()).map(Map.Entry::getKey).toList();
            List<String> displaced = new ArrayList<>();
            for (int i = 0; i < oldestFirst.size() - limit; i++) {
                String oldest = oldestFirst.get(i);
                if (oldest.equals(feSessionId)) continue;
                members.remove(oldest);
                out.add(oldest + ":" + serviceCode);
                idleUntil.remove(oldest + ":" + serviceCode);
                displaced.add(oldest);
            }
            return displaced;
        }
    }

    @BeforeEach
    void setUp() {
        sut = new FeSessionPolicyEnforcer(profiles, logins, sessions, clock);
        given(sessions.findById(anyString())).willAnswer(inv -> Optional.of(session(inv.getArgument(0), "u1", now)));
    }

    private void service(String code, Integer idle, Integer absolute, Integer concurrent) {
        ServiceProfile.Session session = idle == null && absolute == null && concurrent == null ? null : new ServiceProfile.Session(idle, absolute, concurrent);
        given(profiles.find(code)).willReturn(Optional.of(ServiceProfile.builder().schemaVersion(1)
                .service(new ServiceProfile.Service(code, "기관", ServiceProfile.ServiceStatus.ACTIVE))
                .protocol(ServiceProfile.Protocol.builder().type(IntegrationType.DIRECT).build())
                .policy(ServiceProfile.Policy.builder().session(session).build()).build()));
    }

    private static FeSession session(String id, String user, Instant authTime) {
        return FeSession.builder().feSessionId(id).qimUserId(user).authResultId("ar").authLevel("L1").sid("sid-" + id)
                .createdAt(authTime).lastActivityAt(authTime).authTime(authTime).absoluteExpiresAt(authTime.plus(Duration.ofMinutes(480))).build();
    }

    @Test
    @DisplayName("로그인(승인 · 발급)은 hub 의 세션을 건드리지 않는다 — 한도는 페이로드로 돌려주고, 그 서비스의 로그인으로만 적는다")
    void loggingInNeverTouchesTheSharedSession() {
        service("STRICT", 1, 1, 1);
        FeSession fe = session("fe-1", "u1", now);

        HandoffPayload.SessionPolicy applied = sut.loggedIn(fe, "STRICT", "cid");

        assertThat(applied).isEqualTo(new HandoffPayload.SessionPolicy(1, 1, 1));
        // 세션 저장소에는 읽기도 쓰기도 없다(동시 세션이 하나뿐이라 살아 있는지 물을 다른 세션도 없다)
        verifyNoMoreInteractions(sessions);
        assertThat(logins.active("fe-1", "STRICT")).isTrue();

        service("PLAIN", null, null, null);
        assertThat(sut.loggedIn(fe, "PLAIN", "cid")).as("한도가 없는 서비스").isNull();
        assertThat(sut.loggedIn(null, "STRICT", "cid")).isNull();
        assertThat(sut.check(fe, "PLAIN", true)).isEqualTo(Verdict.OK);
        assertThat(sut.fresh(fe, "PLAIN")).isTrue();
        assertThat(sut.fresh(fe, "NO_SUCH_SERVICE")).isTrue();
    }

    @Test
    @DisplayName("절대 만료 — 인증한 때에서 잰다. 넘었으면 그 서비스에는 다시 인증하고 들어가고(fresh), 이미 나간 토큰은 재판정에서 끝난다. 다른 서비스에는 그대로 통한다")
    void absoluteIsMeasuredFromAuthentication() {
        service("STRICT", null, 30, null);
        service("LOOSE", null, 240, null);
        FeSession fe = session("fe-1", "u1", now);
        sut.loggedIn(fe, "STRICT", "cid");

        now = now.plus(Duration.ofMinutes(29));
        assertThat(sut.fresh(fe, "STRICT")).isTrue();
        assertThat(sut.check(fe, "STRICT", true)).isEqualTo(Verdict.OK);

        now = now.plus(Duration.ofMinutes(1));
        assertThat(sut.fresh(fe, "STRICT")).as("30분이 된 인증").isFalse();
        assertThat(sut.check(fe, "STRICT", true)).isEqualTo(Verdict.STALE);
        assertThat(sut.fresh(fe, "LOOSE")).as("다른 서비스의 한도는 따로다").isTrue();
        assertThat(sut.check(fe, "LOOSE", false)).isEqualTo(Verdict.OK);

        // 다시 인증하면(인증한 때가 새로워진다) 그 서비스에도 다시 통한다
        FeSession reauthenticated = fe.toBuilder().authTime(now).build();
        assertThat(sut.fresh(reauthenticated, "STRICT")).isTrue();
        // 인증한 때를 모르는 세션은 만든 때에서 잰다. 둘 다 모르면 통하지 않는다
        assertThat(sut.fresh(fe.toBuilder().authTime(null).createdAt(now).build(), "STRICT")).isTrue();
        assertThat(sut.fresh(fe.toBuilder().authTime(null).createdAt(null).build(), "STRICT")).isFalse();
    }

    @Test
    @DisplayName("유휴 — 그 서비스의 활동(승인 · 토큰 갱신)에서 잰다. 조회(userinfo)는 시계를 미루지 않고, 다 된 시계는 되살아나지 않는다. "
            + "다른 서비스의 활동은 이 서비스의 시계를 미루지 않는다")
    void idleIsPerService() {
        service("A", 10, null, null);
        service("B", 10, null, null);
        FeSession fe = session("fe-1", "u1", now);
        sut.loggedIn(fe, "A", "cid");
        sut.loggedIn(fe, "B", "cid");

        now = now.plus(Duration.ofMinutes(8));
        assertThat(sut.check(fe, "A", true)).as("갱신 — 시계를 미룬다").isEqualTo(Verdict.OK);
        assertThat(sut.check(fe, "B", false)).as("조회 — 미루지 않는다").isEqualTo(Verdict.OK);

        now = now.plus(Duration.ofMinutes(3));                               // A 는 3분, B 는 11분 쉬었다
        assertThat(sut.check(fe, "A", false)).isEqualTo(Verdict.OK);
        assertThat(sut.check(fe, "B", true)).as("A 의 활동이 B 의 시계를 미루지 않았다").isEqualTo(Verdict.IDLE);
        assertThat(sut.check(fe, "B", true)).as("다 된 시계는 갱신으로 되살아나지 않는다").isEqualTo(Verdict.IDLE);

        sut.loggedIn(fe, "B", "cid");                                        // 인가 요청을 다시 보냈다 — 새 로그인이다
        assertThat(sut.check(fe, "B", true)).isEqualTo(Verdict.OK);
    }

    @Test
    @DisplayName("동시 세션 — 그 서비스에 로그인한 세션끼리 센다. 넘으면 오래된 로그인이 그 서비스에서 밀려나고(세션은 끝나지 않는다), 다시 들어오면 가장 새 로그인이 된다. "
            + "그 서비스에 들어온 적 없는 세션은 세지 않는다")
    void concurrentCountsOnlyLoginsToThatService() {
        service("ONE", null, null, 1);
        service("OTHER", null, null, null);
        FeSession desk = session("fe-desk", "u1", now);
        FeSession phone = session("fe-phone", "u1", now);
        FeSession tablet = session("fe-tablet", "u1", now);                 // ONE 에 들어온 적이 없다
        sut.loggedIn(desk, "ONE", "cid");
        sut.loggedIn(tablet, "OTHER", "cid");

        now = now.plusSeconds(60);
        sut.loggedIn(phone, "ONE", "cid");

        assertThat(sut.check(desk, "ONE", true)).as("오래된 로그인은 이 서비스에서 밀려났다").isEqualTo(Verdict.DISPLACED);
        assertThat(sut.check(phone, "ONE", true)).isEqualTo(Verdict.OK);
        assertThat(sut.check(desk, "OTHER", true)).as("다른 서비스에는 그대로 통한다").isEqualTo(Verdict.OK);
        assertThat(sut.check(tablet, "ONE", true)).as("들어온 적 없는 세션은 밀려난 것이 아니다").isEqualTo(Verdict.OK);
        org.mockito.Mockito.verify(sessions, org.mockito.Mockito.never()).expire(anyString());
        org.mockito.Mockito.verify(sessions, org.mockito.Mockito.never()).expire(anyString(), anyString());

        now = now.plusSeconds(60);
        sut.loggedIn(desk, "ONE", "cid");                                    // 밀려난 쪽이 다시 들어왔다
        assertThat(sut.check(desk, "ONE", true)).isEqualTo(Verdict.OK);
        assertThat(sut.check(phone, "ONE", true)).isEqualTo(Verdict.DISPLACED);
    }

    @Test
    @DisplayName("끝난 세션은 동시 세션의 자리를 차지하지 않는다. 기록이 실패해도 발급은 되돌리지 않는다")
    void endedSessionsDoNotCountAndFailuresAreSwallowed() {
        service("ONE", null, null, 1);
        FeSession old = session("fe-old", "u1", now);
        sut.loggedIn(old, "ONE", "cid");
        given(sessions.findById("fe-old")).willReturn(Optional.empty());     // 그 세션은 끝났다

        now = now.plusSeconds(60);
        sut.loggedIn(session("fe-new", "u1", now), "ONE", "cid");

        assertThat(logins.out).as("끝난 세션을 밀어낼 일은 없다").isEmpty();

        FeServiceLogins broken = new MemoryLogins() {
            @Override public void start(String feSessionId, String serviceCode, Duration idle) {
                throw new IllegalStateException("redis down");
            }
        };
        assertThat(new FeSessionPolicyEnforcer(profiles, broken, sessions, clock).loggedIn(old, "ONE", "cid")).isNotNull();
    }
}
