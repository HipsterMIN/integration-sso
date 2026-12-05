package io.github.hipstermin.idem.hub.oidc.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;

@DisplayName("gate 에 알릴 세션 종료의 큐 (2.0 PR-2.0-2e-1) — 넣지 못해도 세션 종료를 막지 않는다")
class OidcSessionEndQueueTest {

    @Test
    @DisplayName("DB 에 넣지 못하면 null 이다 — 예외를 내지 않는다(부른 쪽은 세션을 끝내는 중이다)")
    void insertFailureIsQuiet() {
        JdbcTemplate down = mock(JdbcTemplate.class, invocation -> {
            throw new DataAccessResourceFailureException("db down");
        });

        assertThat(new OidcSessionEndQueue(down).enqueue("sid-1", "u1", "LOGOUT", null)).isNull();
    }

    @Test
    @DisplayName("긴 값은 열의 길이로 자른다 — 없는 값은 그대로 둔다")
    void truncate() {
        assertThat(OidcSessionEndQueue.truncate("abcdef", 3)).isEqualTo("abc");
        assertThat(OidcSessionEndQueue.truncate("abc", 3)).isEqualTo("abc");
        assertThat(OidcSessionEndQueue.truncate(null, 3)).isNull();
    }
}
