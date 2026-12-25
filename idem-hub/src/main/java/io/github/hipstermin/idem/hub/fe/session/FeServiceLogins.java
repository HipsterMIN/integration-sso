package io.github.hipstermin.idem.hub.fe.session;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.Predicate;

/**
 * "이 세션이 그 서비스에 로그인해 있다" 는 사실(2.0 fix-14 — 4차 적대적 점검 M7).
 *
 * <p>hub 의 세션은 여러 서비스가 함께 쓴다. 서비스마다 다른 세션 한도(프로파일 {@code policy.session})는 그 세션에 적지 않고 여기에 —
 * 세션 · 서비스의 짝마다 — 적는다. 종전에는 한 서비스의 한도로 공유 세션 자체를 조였다(절대 만료를 당기고, 같은 사람의 다른 세션을 끝냈다):
 * 엄격한 서비스 하나가 — 악의가 있든 없든 — 다른 서비스의 로그인을 끊었다.
 */
public interface FeServiceLogins {

    /**
     * 그 서비스에 (다시) 로그인했다 — 유휴 시계를 새로 돌리고, 밀려났다는 표시가 있으면 지운다.
     *
     * @param idle 그 서비스의 유휴 한도. 한도가 없으면 null
     */
    void start(String feSessionId, String serviceCode, Duration idle);

    /** 활동이 있었다 — 유휴 시계를 미룬다. @return 시계가 살아 있었는가(이미 다 됐으면 미루지 않고 false) */
    boolean touch(String feSessionId, String serviceCode, Duration idle);

    /** 유휴 시계가 살아 있는가. */
    boolean active(String feSessionId, String serviceCode);

    /** 이 세션은 그 서비스의 동시 세션 상한에서 밀려났는가. */
    boolean displaced(String feSessionId, String serviceCode);

    /**
     * 그 서비스에 로그인한 그 사람의 세션으로 넣고, 상한을 넘으면 오래된 로그인부터 밀어낸다. 밀려난 세션은 <b>끝나지 않는다</b> —
     * 그 서비스의 판정에서만 빠진다({@link #displaced}).
     *
     * @param alive 그 세션이 아직 살아 있는가 — 끝난 세션은 자리를 차지하지 않는다
     * @return 밀려난 세션들
     */
    List<String> admit(String serviceCode, String qimUserId, String feSessionId, int limit, Instant now, Predicate<String> alive);
}
