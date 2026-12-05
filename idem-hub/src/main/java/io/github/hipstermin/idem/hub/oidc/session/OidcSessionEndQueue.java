package io.github.hipstermin.idem.hub.oidc.session;

import io.github.hipstermin.idem.common.util.UuidV7;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * gate 에 알릴 세션 종료의 큐(2.0 PR-2.0-2e-1, {@code idem_hub.oidc_session_end}).
 *
 * <p>세션이 끝나는 자리(로그아웃 · 다른 사람의 재인증 · 동시 세션 상한 · 일괄 무효화)에서 gate 를 바로 부르지 않는다 — 그 자리들은
 * gate 가 느리거나 내려가 있어도 끝나야 한다. 줄 하나를 넣고 {@link OidcSessionEndRelay} 가 보낸다.
 *
 * <p>줄은 부른 쪽의 트랜잭션 안에서 들어간다(있으면). 그 트랜잭션이 끝나야 릴레이에 보이고, 되돌려지면 줄도 없다 — 세션은 이미
 * 끝났으므로(Redis) 그때는 gate 에 알리지 못한다. 토큰은 다음 재판정에서 끝난다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OidcSessionEndQueue {

    /** 부른 쪽이 사유를 주지 않았다(일괄 무효화의 사유는 부르는 쪽이 정한다) */
    static final String UNSPECIFIED = "UNSPECIFIED";

    private final JdbcTemplate jdbcTemplate;

    /** @return 넣은 줄의 id. 넣지 못했으면 null(세션 종료는 그대로 간다 — 토큰은 다음 재판정에서 끝난다) */
    public String enqueue(String sid, String qimUserId, String reason, String correlationId) {
        String id = UuidV7.generate();
        try {
            jdbcTemplate.update("""
                    INSERT INTO idem_hub.oidc_session_end (id, sid, qim_user_id, reason, correlation_id, status, attempts, next_attempt_at, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, 'PENDING', 0, NOW(), NOW(), NOW())
                    """, id, sid, truncate(qimUserId, 64), reason == null || reason.isBlank() ? UNSPECIFIED : truncate(reason, 40),
                    truncate(correlationId, 64));
            return id;
        } catch (RuntimeException e) {
            log.error("[OidcSessionEnd] 큐에 넣지 못했다 — gate 에 알리지 못한다(토큰은 다음 재판정에서 끝난다): reason={} err={}", reason, e.getMessage());
            return null;
        }
    }

    static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() > max ? s.substring(0, max) : s;
    }
}
