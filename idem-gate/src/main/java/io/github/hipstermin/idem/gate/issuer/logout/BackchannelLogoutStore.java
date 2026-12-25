package io.github.hipstermin.idem.gate.issuer.logout;

import io.github.hipstermin.idem.common.util.PlainText;
import io.github.hipstermin.idem.gate.issuer.authorization.SessionClient;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Back-Channel Logout 의 배달 표({@code idem_gate.backchannel_logout_delivery}, 2.0 PR-2.0-2e-2).
 *
 * <p>줄 하나가 "이 세션이 끝난 것을 이 client 에 알린다" 이다. 보내는 쪽({@link BackchannelLogoutSender})은 줄을 <b>집고</b>
 * ({@link #claim} — 잠깐 임대한다), RP 를 부른 뒤 결과를 적는다. RP 를 부르는 동안 DB 트랜잭션을 잡고 있지 않는다.
 * 보내다 죽으면 임대가 끝난 뒤 다른 쪽이 다시 집는다 — 배달은 적어도 한 번이다.
 */
public class BackchannelLogoutStore {

    static final int ERROR_MAX = 500;

    /**
     * 집은 줄 하나.
     *
     * @param id       로그아웃 토큰의 {@code jti} — 다시 보낼 때도 같다
     * @param attempts 이번 것을 빼고, 보내려고 집은 횟수. 결과를 적은 시도와 결과를 적지 못한 시도(보내다 죽었다)를 함께 센다 —
     *                 보내 보지 않고 미룬 것은 세지 않는다(미룰 때 되돌려 적는다)
     */
    public record Delivery(String id, String sid, String clientId, String subject, int attempts, Instant createdAt) {
    }

    private final JdbcTemplate jdbc;

    public BackchannelLogoutStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 그 세션의 client 마다 줄을 만든다. 그 세션 · client 의 줄이 이미 있으면(보냈든 보내는 중이든) 만들지 않는다 —
     * hub 가 같은 세션 종료를 두 번 알려도 RP 는 한 번만 듣는다.
     *
     * @return 새로 생긴 줄 수
     */
    int enqueue(String sid, List<SessionClient> clients, Instant now) {
        Timestamp at = Timestamp.from(now);
        int created = 0;
        for (SessionClient client : clients) {
            created += jdbc.update("INSERT INTO idem_gate.backchannel_logout_delivery "
                    + "(id, sid, client_id, subject, status, attempts, next_attempt_at, created_at, updated_at) "
                    + "VALUES (?, ?, ?, ?, 'PENDING', 0, ?, ?, ?) ON CONFLICT (sid, client_id) DO NOTHING",
                    UUID.randomUUID().toString(), sid, client.clientId(), client.subject(), at, at, at);
        }
        return created;
    }

    /**
     * 때가 된 줄 하나를 집는다. 집은 줄은 {@code leaseUntil} 까지 다른 쪽이 집지 못한다(여러 인스턴스 · 여러 스레드가 같이 돌아도
     * 한 줄은 한 곳만 — {@code SKIP LOCKED}). 결과를 적지 못하고 죽으면 그때 다시 집힌다.
     *
     * <p><b>집으면서 횟수를 올린다</b>(2.0 fix-11 — 4차 점검 M4). 종전에는 결과를 적을 때만 올려, 결과를 적지 못하는 줄(보내는 도중에
     * 멎거나 죽는다)은 횟수가 0 인 채로 임대가 끝날 때마다 영영 다시 집혔다. 돌려주는 {@link Delivery#attempts()} 는 올리기 전의 값이다.
     *
     * @return 집은 줄. 없으면 null
     */
    Delivery claim(Instant now, Instant leaseUntil) {
        List<Delivery> claimed = jdbc.query("UPDATE idem_gate.backchannel_logout_delivery SET attempts = attempts + 1, next_attempt_at = ?, updated_at = ? "
                + "WHERE id = (SELECT id FROM idem_gate.backchannel_logout_delivery WHERE status = 'PENDING' AND next_attempt_at <= ? "
                + "ORDER BY next_attempt_at, id LIMIT 1 FOR UPDATE SKIP LOCKED) "
                + "RETURNING id, sid, client_id, subject, attempts - 1 AS attempts, created_at",
                (rs, n) -> new Delivery(rs.getString("id"), rs.getString("sid"), rs.getString("client_id"), rs.getString("subject"),
                        rs.getInt("attempts"), rs.getTimestamp("created_at").toInstant()),
                Timestamp.from(leaseUntil), Timestamp.from(now), Timestamp.from(now));
        return claimed.isEmpty() ? null : claimed.get(0);
    }

    /** RP 가 받았다. 줄은 보관 기간 동안 남는다 — 같은 세션이 다시 와도 또 보내지 않는다. */
    void delivered(String id, int attempts, Instant now) {
        jdbc.update("UPDATE idem_gate.backchannel_logout_delivery SET status = 'DELIVERED', attempts = ?, last_error = NULL, updated_at = ? "
                + "WHERE id = ? AND status = 'PENDING'", attempts, Timestamp.from(now), id);
    }

    /** 이번에는 안 됐다 — {@code nextAttemptAt} 에 다시 한다. */
    void retry(String id, int attempts, Instant nextAttemptAt, String error, Instant now) {
        jdbc.update("UPDATE idem_gate.backchannel_logout_delivery SET attempts = ?, next_attempt_at = ?, last_error = ?, updated_at = ? "
                + "WHERE id = ? AND status = 'PENDING'", attempts, Timestamp.from(nextAttemptAt), cut(error), Timestamp.from(now), id);
    }

    /** 포기한다. 줄은 보관 기간 동안 남는다. */
    void failed(String id, int attempts, String error, Instant now) {
        jdbc.update("UPDATE idem_gate.backchannel_logout_delivery SET status = 'FAILED', attempts = ?, last_error = ?, updated_at = ? "
                + "WHERE id = ? AND status = 'PENDING'", attempts, cut(error), Timestamp.from(now), id);
    }

    /** 보낼 곳이 없는 줄(그 client 에 받을 주소가 없다)을 지운다. */
    void drop(String id) {
        jdbc.update("DELETE FROM idem_gate.backchannel_logout_delivery WHERE id = ? AND status = 'PENDING'", id);
    }

    /** 끝난 줄(보냈거나 포기한 줄) 가운데 {@code before} 전에 끝난 것을 지운다. @return 지운 줄 수 */
    int purge(Instant before) {
        return jdbc.update("DELETE FROM idem_gate.backchannel_logout_delivery WHERE status <> 'PENDING' AND updated_at < ?", Timestamp.from(before));
    }

    /**
     * 줄 · 로그 · 감사에 적을 오류 글 — 제어 문자를 빈칸으로 바꾸고 칸의 길이에서 자른다. RP 가 깨진 응답(상태 줄의 0 바이트)을 보내면
     * HTTP 클라이언트의 예외 글에 그 바이트가 그대로 들어온다. DB 는 그런 글을 받지 않는다 — 그대로 적으려 하면 시도 횟수도 포기도
     * 적히지 않아 임대가 끝날 때마다 영영 다시 보낸다.
     */
    static String cut(String error) {
        return PlainText.cut(error, ERROR_MAX);
    }
}
