package io.github.hipstermin.idem.hub.credential;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("실패 횟수로 잠그는 규칙")
class LockoutTest {

    @Test
    @DisplayName("실패가 정한 횟수에 닿으면 잠그고, 정한 시간 뒤에 풀린다")
    void locksAtTheLimitForTheDuration() {
        Lockout lockout = new Lockout(5, Duration.ofMinutes(15));
        Instant now = Instant.parse("2026-12-09T01:00:00Z");

        assertThat(lockout.reached(4)).isFalse();
        assertThat(lockout.reached(5)).isTrue();
        assertThat(lockout.reached(6)).isTrue();
        assertThat(lockout.until(now)).isEqualTo(Instant.parse("2026-12-09T01:15:00Z"));
    }
}
