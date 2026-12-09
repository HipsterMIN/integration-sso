package io.github.hipstermin.idem.hub.localaccount;

import io.github.hipstermin.idem.hub.credential.Lockout;
import java.sql.Timestamp;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** {@link LocalAccountLogins} 의 PostgreSQL 구현 — 문장 하나가 걸음 하나다. */
@Component
@RequiredArgsConstructor
public class JdbcLocalAccountLogins implements LocalAccountLogins {

    private final JdbcTemplate jdbc;

    @Override
    @Transactional
    public int registerFailure(String accountId, Lockout lockout, Instant now) {
        // SMALLINT 를 넘지 않게 둔다 — 잠긴 계정은 여기까지 오지 않아 실제로는 한도 근처에 머문다
        Integer attempts = jdbc.queryForObject("""
                UPDATE idem_hub.local_account SET failed_attempts = LEAST(failed_attempts + 1, 30000), updated_at = ?
                 WHERE account_id = ? RETURNING failed_attempts
                """, Integer.class, Timestamp.from(now), accountId);
        int count = attempts == null ? 0 : attempts;
        if (lockout.reached(count)) {
            jdbc.update("""
                    UPDATE idem_hub.local_account SET status = 'LOCKED', locked_until = ?, updated_at = ?
                     WHERE account_id = ? AND status = 'ACTIVE'
                    """, Timestamp.from(lockout.until(now)), Timestamp.from(now), accountId);
        }
        return count;
    }

    @Override
    public void releaseExpiredLock(String accountId, Instant now) {
        jdbc.update("""
                UPDATE idem_hub.local_account SET status = 'ACTIVE', failed_attempts = 0, locked_until = NULL, updated_at = ?
                 WHERE account_id = ? AND status = 'LOCKED' AND locked_until IS NOT NULL AND locked_until <= ?
                """, Timestamp.from(now), accountId, Timestamp.from(now));
    }

    @Override
    public boolean recordSuccess(String accountId, String ip, Instant now) {
        return jdbc.update("""
                UPDATE idem_hub.local_account
                   SET failed_attempts = 0, locked_until = NULL, last_login_at = ?, last_login_ip = ?, updated_at = ?
                 WHERE account_id = ? AND status = 'ACTIVE'
                """, Timestamp.from(now), ip, Timestamp.from(now), accountId) == 1;
    }

    @Override
    public void enrollTotp(String accountId, String sealedSecret) {
        jdbc.update("UPDATE idem_hub.local_account SET totp_secret_enc = ?, totp_enrolled = TRUE, updated_at = NOW() WHERE account_id = ?",
                sealedSecret, accountId);
    }

    @Override
    public void linkMember(String accountId, String memberId) {
        jdbc.update("UPDATE idem_hub.local_account SET member_id = ? WHERE account_id = ? AND member_id IS DISTINCT FROM ?",
                memberId, accountId, memberId);
    }
}
