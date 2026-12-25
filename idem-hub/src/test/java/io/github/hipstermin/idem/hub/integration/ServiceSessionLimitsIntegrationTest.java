package io.github.hipstermin.idem.hub.integration;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import io.github.hipstermin.idem.common.domain.HandoffPayload;
import io.github.hipstermin.idem.hub.domain.IntegrationType;
import io.github.hipstermin.idem.hub.fe.session.FeSession;
import io.github.hipstermin.idem.hub.fe.session.FeSessionPolicyEnforcer;
import io.github.hipstermin.idem.hub.fe.session.FeSessionPolicyEnforcer.Verdict;
import io.github.hipstermin.idem.hub.fe.session.FeSessionService;
import io.github.hipstermin.idem.hub.infrastructure.jpa.entity.AgencyMetaJpaEntity;
import io.github.hipstermin.idem.hub.infrastructure.jpa.repository.AgencyMetaJpaRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 2.0 fix-14(4차 적대적 점검 M7) — 서비스의 세션 한도(프로파일 {@code policy.session})는 그 서비스의 판정에만 쓴다. 실제 Redis 에서 본다:
 * hub 의 세션(값 · 수명)은 한 글자도 바뀌지 않고, 같은 사람의 다른 세션은 끝나지 않는다.
 */
@DisplayName("2.0 fix-14 — 서비스의 세션 한도는 hub 의 세션을 조이지도 끝내지도 않는다(실제 Redis)")
class ServiceSessionLimitsIntegrationTest extends IntegrationTestBase {

    private static final String STRICT = "SESSION_STRICT_001";
    private static final String PLAIN = "SESSION_PLAIN_001";

    @Autowired FeSessionService sessions;
    @Autowired FeSessionPolicyEnforcer enforcer;
    @Autowired AgencyMetaJpaRepository agencies;
    @Autowired JdbcTemplate jdbc;
    @Autowired RedisTemplate<String, Object> redis;
    @Autowired StringRedisTemplate strings;

    @BeforeEach
    void services() {
        for (String code : new String[] {STRICT, PLAIN}) {
            jdbc.update("DELETE FROM idem_hub.agency_meta_history WHERE agency_code = ?", code);
            agencies.findById(code).ifPresent(agencies::delete);
        }
        // 테넌트 관리자가 둘 수 있는 가장 엄한 서비스 — 스키마의 하한이다(유휴 1분 · 절대 1분 · 동시 1)
        agencies.save(service(STRICT).profile("{\"schemaVersion\":1,\"service\":{\"code\":\"" + STRICT + "\",\"name\":\"엄한 서비스\"},"
                + "\"protocol\":{\"type\":\"DIRECT\"},\"policy\":{\"minAuthLevel\":\"L1\",\"session\":{\"idleMinutes\":1,\"absoluteMinutes\":1,\"concurrent\":1}}}").build());
        agencies.save(service(PLAIN).build());
    }

    private static AgencyMetaJpaEntity.AgencyMetaJpaEntityBuilder service(String code) {
        return AgencyMetaJpaEntity.builder().agencyCode(code).officialName(code).minAuthLevel("L1").policyVersion("1.0")
                .apiKeyHash(CryptoProviders.current().sha256Hex(code + "-key")).callbackWhitelist("[\"https://" + code.toLowerCase() + ".example.org/cb\"]")
                .allowedAttributes("[]").integrationType(IntegrationType.DIRECT).active(true);
    }

    @Test
    @DisplayName("엄한 서비스에 로그인해도 hub 의 세션은 그대로다 — 절대 만료가 당겨지지 않고, 유휴 수명이 줄지 않고, 같은 사람의 다른 세션이 끝나지 않는다. "
            + "밀려난 로그인은 그 서비스의 판정에서만 빠진다")
    void theSharedSessionIsLeftAlone() {
        String user = "qim-fix14-" + System.nanoTime();
        FeSession desk = sessions.create(user, "ar-desk", "L2", null, "MOCK");
        FeSession phone = sessions.create(user, "ar-phone", "L2", null, "MOCK");
        Instant deskAbsolute = desk.getAbsoluteExpiresAt();
        Long deskTtl = redis.getExpire("idem:fe:session:" + desk.getFeSessionId(), TimeUnit.SECONDS);

        HandoffPayload.SessionPolicy applied = enforcer.loggedIn(desk, STRICT, "cid-1");
        enforcer.loggedIn(phone, STRICT, "cid-2");                           // 같은 사람이 다른 기기로 같은 서비스에 들어왔다

        assertThat(applied).as("기관이 제 세션에 적용할 한도는 그대로 돌려준다").isEqualTo(new HandoffPayload.SessionPolicy(1, 1, 1));
        // hub 의 세션 — 둘 다 살아 있고, 값과 수명이 그대로다
        FeSession deskNow = sessions.findById(desk.getFeSessionId()).orElseThrow();
        assertThat(sessions.findById(phone.getFeSessionId())).isPresent();
        assertThat(deskNow.getAbsoluteExpiresAt()).as("절대 만료를 당기지 않는다").isEqualTo(deskAbsolute);
        assertThat(redis.getExpire("idem:fe:session:" + desk.getFeSessionId(), TimeUnit.SECONDS)).as("유휴 수명을 줄이지 않는다(종전에는 1분이 됐다)")
                .isBetween(deskTtl - 30, deskTtl);
        assertThat(sessions.findBySid(desk.getSid())).as("밀려난 세션도 sid 로 찾아진다 — 끝난 것이 아니다").isPresent();

        // 그 서비스의 판정 — 오래된 로그인(desk)은 밀려났고, 새 로그인(phone)은 통한다. 한도가 없는 서비스에는 둘 다 통한다
        assertThat(enforcer.check(deskNow, STRICT, true)).isEqualTo(Verdict.DISPLACED);
        assertThat(enforcer.check(phone, STRICT, true)).isEqualTo(Verdict.OK);
        assertThat(enforcer.check(deskNow, PLAIN, true)).isEqualTo(Verdict.OK);
        assertThat(enforcer.fresh(deskNow, STRICT)).as("방금 인증했다").isTrue();

        // 밀려난 쪽이 다시 들어오면 가장 새 로그인이 된다
        enforcer.loggedIn(deskNow, STRICT, "cid-3");
        assertThat(enforcer.check(deskNow, STRICT, true)).isEqualTo(Verdict.OK);
        assertThat(enforcer.check(phone, STRICT, false)).isEqualTo(Verdict.DISPLACED);
    }

    @Test
    @DisplayName("절대 만료는 인증한 때에서, 유휴는 그 서비스의 활동에서 잰다 — 넘으면 그 서비스의 재판정만 거부된다. 유휴 시계의 수명이 곧 그 서비스의 한도다")
    void absoluteAndIdleArePerService() {
        String user = "qim-fix14-" + System.nanoTime();
        FeSession fe = sessions.create(user, "ar-1", "L2", null, "MOCK");
        enforcer.loggedIn(fe, STRICT, "cid-1");

        String idleKey = "idem:hub:fe:svc-idle:" + fe.getFeSessionId() + ":" + STRICT;
        assertThat(strings.getExpire(idleKey, TimeUnit.SECONDS)).as("유휴 1분").isBetween(1L, 60L);
        assertThat(enforcer.check(fe, STRICT, false)).isEqualTo(Verdict.OK);

        // 그 서비스에서 1분 동안 활동이 없었다(시계가 다 됐다) — 갱신으로 되살아나지 않는다
        strings.delete(idleKey);
        assertThat(enforcer.check(fe, STRICT, true)).isEqualTo(Verdict.IDLE);
        assertThat(strings.hasKey(idleKey)).isFalse();
        assertThat(enforcer.check(fe, PLAIN, true)).as("다른 서비스에는 통한다").isEqualTo(Verdict.OK);
        assertThat(sessions.findById(fe.getFeSessionId())).as("hub 의 세션은 살아 있다").isPresent();

        // 2분 전에 인증한 세션 — 그 서비스(절대 1분)에는 다시 인증해야 들어가고, 나간 토큰도 끝난다
        FeSession old = fe.toBuilder().authTime(Instant.now().minus(Duration.ofMinutes(2))).build();
        assertThat(enforcer.fresh(old, STRICT)).isFalse();
        assertThat(enforcer.check(old, STRICT, true)).isEqualTo(Verdict.STALE);
        assertThat(enforcer.fresh(old, PLAIN)).isTrue();
    }
}
