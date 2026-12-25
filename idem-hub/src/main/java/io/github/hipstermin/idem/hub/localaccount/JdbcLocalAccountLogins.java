package io.github.hipstermin.idem.hub.localaccount;

import io.github.hipstermin.idem.hub.credential.Lockout;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** {@link LocalAccountLogins} 의 PostgreSQL 구현 — 문장 하나가 걸음 하나다. */
@Component
@RequiredArgsConstructor
public class JdbcLocalAccountLogins implements LocalAccountLogins {

    private final JdbcTemplate jdbc;

    @Override
    public int reserveAttempt(String accountId, Instant now) {
        // SMALLINT 를 넘지 않게 둔다 — 한도를 넘긴 계정은 잠겨 여기까지 오지 않으므로 실제로는 한도 근처에 머문다
        List<Integer> attempts = jdbc.queryForList("""
                UPDATE idem_hub.local_account SET failed_attempts = LEAST(failed_attempts + 1, 30000), updated_at = ?
                 WHERE account_id = ? AND status = 'ACTIVE' RETURNING failed_attempts
                """, Integer.class, Timestamp.from(now), accountId);
        return attempts.isEmpty() || attempts.get(0) == null ? 0 : attempts.get(0);
    }

    @Override
    public void releaseAttempt(String accountId, Instant now) {
        jdbc.update("UPDATE idem_hub.local_account SET failed_attempts = GREATEST(failed_attempts - 1, 0), updated_at = ? WHERE account_id = ?",
                Timestamp.from(now), accountId);
    }

    @Override
    public boolean lockIfReached(String accountId, int attempts, Lockout lockout, Instant now) {
        if (!lockout.reached(attempts)) return false;
        return jdbc.update("""
                UPDATE idem_hub.local_account SET status = 'LOCKED', locked_until = ?, updated_at = ?
                 WHERE account_id = ? AND status = 'ACTIVE'
                """, Timestamp.from(lockout.until(now)), Timestamp.from(now), accountId) == 1;
    }

    @Override
    public void releaseExpiredLock(String accountId, Instant now) {
        jdbc.update("""
                UPDATE idem_hub.local_account SET status = 'ACTIVE', failed_attempts = 0, locked_until = NULL, updated_at = ?
                 WHERE account_id = ? AND status = 'LOCKED' AND locked_until IS NOT NULL AND locked_until <= ?
                """, Timestamp.from(now), accountId, Timestamp.from(now));
    }

    @Override
    public boolean recordSuccess(String accountId, String ip, Instant now, int credentialVersion) {
        return jdbc.update("""
                UPDATE idem_hub.local_account
                   SET failed_attempts = 0, locked_until = NULL, last_login_at = ?, last_login_ip = ?, updated_at = ?
                 WHERE account_id = ? AND status = 'ACTIVE' AND credential_version = ?
                """, Timestamp.from(now), ip, Timestamp.from(now), accountId, credentialVersion) == 1;
    }

    @Override
    public Integer bumpCredentialVersion(String accountId, Integer expected, Instant now) {
        List<Integer> version = expected == null
                ? jdbc.queryForList("""
                        UPDATE idem_hub.local_account SET credential_version = credential_version + 1, updated_at = ?
                         WHERE account_id = ? RETURNING credential_version
                        """, Integer.class, Timestamp.from(now), accountId)
                : jdbc.queryForList("""
                        UPDATE idem_hub.local_account SET credential_version = credential_version + 1, updated_at = ?
                         WHERE account_id = ? AND credential_version = ? RETURNING credential_version
                        """, Integer.class, Timestamp.from(now), accountId, expected);
        return version.isEmpty() ? null : version.get(0);
    }

    @Override
    public Integer enrollTotp(String accountId, String sealedSecret, int expectedVersion, Instant now) {
        List<Integer> version = jdbc.queryForList("""
                UPDATE idem_hub.local_account
                   SET totp_secret_enc = ?, totp_enrolled = TRUE, mfa_enroll_until = NULL, credential_version = credential_version + 1, updated_at = ?
                 WHERE account_id = ? AND credential_version = ? AND totp_enrolled = FALSE AND mfa_enroll_until > ?
                RETURNING credential_version
                """, Integer.class, sealedSecret, Timestamp.from(now), accountId, expectedVersion, Timestamp.from(now));
        return version.isEmpty() ? null : version.get(0);
    }

    @Override
    public void linkMember(String accountId, String memberId) {
        jdbc.update("UPDATE idem_hub.local_account SET member_id = ? WHERE account_id = ? AND member_id IS DISTINCT FROM ?",
                memberId, accountId, memberId);
    }
}
