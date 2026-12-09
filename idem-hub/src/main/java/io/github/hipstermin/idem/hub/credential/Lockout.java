package io.github.hipstermin.idem.hub.credential;

import java.time.Duration;
import java.time.Instant;

/**
 * 실패 횟수로 잠그는 규칙(2.0 PR-2.0-2f-1) — 관리자 계정과 이용자 계정이 같이 쓴다.
 *
 * @param maxAttempts 실패가 이 횟수에 닿으면 잠근다
 * @param duration    잠가 두는 시간
 */
public record Lockout(int maxAttempts, Duration duration) {

    public boolean reached(int attempts) {
        return attempts >= maxAttempts;
    }

    public Instant until(Instant now) {
        return now.plus(duration);
    }
}
