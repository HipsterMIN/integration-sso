package io.github.hipstermin.idem.hub.fe.session;

import io.github.hipstermin.idem.common.domain.HandoffPayload;
import io.github.hipstermin.idem.hub.policy.PolicyEngineImpl;
import io.github.hipstermin.idem.hub.serviceprofile.ServiceProfile;
import io.github.hipstermin.idem.hub.serviceprofile.ServiceProfileService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 프로파일 {@code policy.session}(유휴 · 절대 만료 · 동시 세션)을 <b>그 서비스의 판정에만</b> 쓴다(2.0 fix-14 — 4차 적대적 점검 M7).
 *
 * <p>종전(D3, 1.0.1)에는 서비스로 넘어가는 순간 그 서비스의 한도로 hub 의 세션 자체를 조였다 — 절대 만료를 당기고, 동시 세션 상한을 넘는
 * 같은 사람의 다른 세션을 끝냈다. hub 의 세션은 여러 서비스가 함께 쓴다: 테넌트 관리자가 {@code {idle: 1, absolute: 1, concurrent: 1}} 인
 * 서비스를 두고 이용자를 화면 없이({@code prompt=none}) 보내면 그 이용자의 세션이 끊겼고, 악의가 없어도 엄격한 서비스 하나가 다른 서비스의
 * 로그인을 끊었다. 이제 공유 세션은 설치본의 값만 따른다.
 * <ul>
 *   <li><b>절대 만료</b> — "이 서비스는 N분 안에 한 인증만 받는다". 인증한 때({@code authTime})에서 잰다. 넘었으면 그 서비스에는 다시 인증하고
 *       들어가고({@link #fresh} — 로그인 프런트), 이미 나간 토큰은 재판정에서 끝난다({@link #check}). 표준 OIDC 의 {@code max_age} 와 같은 뜻이다.</li>
 *   <li><b>유휴</b> — 그 서비스의 활동(승인 · 토큰 갱신)에서 잰다. 다른 서비스의 활동이 이 서비스의 시계를 미루지 않는다. 다 되면 그 서비스의
 *       재판정이 거부된다 — RP 는 인가 요청을 다시 보낸다(hub 의 세션이 살아 있으면 화면 없이 된다).</li>
 *   <li><b>동시 세션</b> — 그 서비스에 로그인한 세션끼리 센다. 넘으면 오래된 로그인이 <b>그 서비스에서</b> 밀려난다(세션은 끝나지 않는다).
 *       밀려난 세션이 그 서비스에 다시 들어오면 가장 새 로그인이 된다.</li>
 * </ul>
 * 같은 값은 Handoff 페이로드에도 실려 기관이 제 세션에 적용한다(종전 그대로). 밀려난 것을 서비스에 먼저 알리지는 않는다 — 표준 OIDC 의 RP 는
 * 다음 토큰 갱신 · userinfo 에서 알게 된다.
 */
@Slf4j
@Component
public class FeSessionPolicyEnforcer {

    /** 그 서비스의 판정. */
    public enum Verdict {
        OK,
        /** 인증이 그 서비스의 절대 만료보다 오래됐다 */
        STALE,
        /** 그 서비스의 유휴 한도 동안 활동이 없었다 */
        IDLE,
        /** 그 서비스의 동시 세션 상한에서 밀려났다 */
        DISPLACED
    }

    private final ServiceProfileService serviceProfileService;
    private final FeServiceLogins logins;
    private final FeSessionService sessions;
    private final Clock clock;

    @Autowired
    public FeSessionPolicyEnforcer(ServiceProfileService serviceProfileService, FeServiceLogins logins, FeSessionService sessions) {
        this(serviceProfileService, logins, sessions, Clock.systemUTC());
    }

    FeSessionPolicyEnforcer(ServiceProfileService serviceProfileService, FeServiceLogins logins, FeSessionService sessions, Clock clock) {
        this.serviceProfileService = serviceProfileService;
        this.logins = logins;
        this.sessions = sessions;
        this.clock = clock;
    }

    /**
     * 이 세션의 인증은 그 서비스가 받는 만큼 새것인가 — 아니면 그 서비스에는 다시 인증하고 들어간다. 한도가 없는 서비스는 언제나 true.
     */
    public boolean fresh(FeSession fe, String serviceCode) {
        HandoffPayload.SessionPolicy policy = policyOf(serviceCode);
        return policy == null || !stale(fe, policy, clock.instant());
    }

    /**
     * 그 서비스에 로그인했다(승인 · Handoff 발급) — 유휴 시계를 돌리고 동시 세션을 센다. hub 의 세션은 건드리지 않는다.
     * 실패는 발급을 되돌리지 않는다(로그로 남긴다).
     *
     * @return 그 서비스의 한도(프로파일에 없으면 null)
     */
    public HandoffPayload.SessionPolicy loggedIn(FeSession fe, String serviceCode, String correlationId) {
        if (fe == null || fe.getFeSessionId() == null || serviceCode == null) return null;
        HandoffPayload.SessionPolicy policy = policyOf(serviceCode);
        if (policy == null) return null;
        try {
            logins.start(fe.getFeSessionId(), serviceCode, minutes(policy.idleMinutes()));
            if (positive(policy.concurrent()) && fe.getQimUserId() != null) {
                List<String> displaced = logins.admit(serviceCode, fe.getQimUserId(), fe.getFeSessionId(), policy.concurrent(), clock.instant(),
                        id -> sessions.findById(id).isPresent());
                for (String other : displaced) {
                    log.warn("[FeSessionPolicy] 동시 세션 상한 — 오래된 로그인을 이 서비스에서 내보냈다(세션은 그대로다): service={} max={} session={} cid={}",
                            serviceCode, policy.concurrent(), FeSessionCookie.ref(other), correlationId);
                }
            }
        } catch (RuntimeException e) {
            log.error("[FeSessionPolicy] 서비스 로그인 기록 실패(발급은 유지): service={} session={} cid={} err={}",
                    serviceCode, FeSessionCookie.ref(fe.getFeSessionId()), correlationId, e.getMessage());
        }
        return policy;
    }

    /**
     * 이미 나간 토큰의 재판정 — 이 세션은 아직 그 서비스의 한도 안인가.
     *
     * @param touch 활동인가(토큰 갱신) — 그러면 유휴 시계를 미룬다. 조회(userinfo)는 미루지 않는다
     */
    public Verdict check(FeSession fe, String serviceCode, boolean touch) {
        HandoffPayload.SessionPolicy policy = policyOf(serviceCode);
        if (policy == null) return Verdict.OK;
        if (stale(fe, policy, clock.instant())) return Verdict.STALE;
        if (positive(policy.concurrent()) && logins.displaced(fe.getFeSessionId(), serviceCode)) return Verdict.DISPLACED;
        Duration idle = minutes(policy.idleMinutes());
        if (idle != null) {
            boolean alive = touch ? logins.touch(fe.getFeSessionId(), serviceCode, idle) : logins.active(fe.getFeSessionId(), serviceCode);
            if (!alive) return Verdict.IDLE;
        }
        return Verdict.OK;
    }

    private HandoffPayload.SessionPolicy policyOf(String serviceCode) {
        if (serviceCode == null) return null;
        ServiceProfile profile = serviceProfileService.find(serviceCode).orElse(null);
        return PolicyEngineImpl.sessionPolicyOf(profile);
    }

    /** 인증한 때(모르면 세션을 만든 때)에서 그 서비스의 절대 만료가 지났는가. */
    private static boolean stale(FeSession fe, HandoffPayload.SessionPolicy policy, Instant now) {
        if (!positive(policy.absoluteMinutes())) return false;
        Instant authenticated = fe.getAuthTime() != null ? fe.getAuthTime() : fe.getCreatedAt();
        return authenticated == null || !authenticated.plus(Duration.ofMinutes(policy.absoluteMinutes())).isAfter(now);
    }

    private static boolean positive(Integer value) {
        return value != null && value > 0;
    }

    private static Duration minutes(Integer value) {
        return positive(value) ? Duration.ofMinutes(value) : null;
    }
}
