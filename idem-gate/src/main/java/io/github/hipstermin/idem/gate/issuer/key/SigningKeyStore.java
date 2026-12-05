package io.github.hipstermin.idem.gate.issuer.key;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** {@code idem_gate.signing_key} 의 읽기·쓰기. "ACTIVE 하나·PENDING 하나" 는 DB 의 부분 유일 인덱스가 지킨다. */
public class SigningKeyStore {

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public SigningKeyStore(JdbcTemplate jdbc, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.tx = tx;
    }

    public List<SigningKey> findAll() {
        return jdbc.query("SELECT kid, algorithm, public_key, private_key_sealed, status, created_at, activated_at, retired_at "
                + "FROM idem_gate.signing_key ORDER BY created_at, kid", (rs, i) -> new SigningKey(
                rs.getString("kid"), rs.getString("algorithm"), rs.getString("public_key"), rs.getString("private_key_sealed"),
                SigningKey.Status.valueOf(rs.getString("status")), instant(rs.getTimestamp("created_at")),
                instant(rs.getTimestamp("activated_at")), instant(rs.getTimestamp("retired_at"))));
    }

    /** @return 넣었으면 true. 같은 상태의 키가 이미 있으면(다른 인스턴스가 먼저 넣었다) false */
    public boolean insert(SigningKey k) {
        try {
            jdbc.update("INSERT INTO idem_gate.signing_key (kid, algorithm, public_key, private_key_sealed, status, created_at, activated_at) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?)", k.kid(), k.algorithm(), k.publicKey(), k.privateKeySealed(), k.status().name(),
                    Timestamp.from(k.createdAt()), k.activatedAt() == null ? null : Timestamp.from(k.activatedAt()));
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    /**
     * 예고 키를 서명 키로 올리고 지금의 서명 키를 물린다 — 한 트랜잭션.
     * 예고 키를 먼저 잠근다: 두 인스턴스가 같이 들어와도 늦은 쪽은 "이미 올라갔다" 를 보고 아무것도 하지 않는다
     * (잠그지 않으면 늦은 쪽이 방금 올라간 키를 물려 서명 키가 없어진다).
     *
     * @return 이 호출이 올렸으면 true
     */
    public boolean promote(String pendingKid, Instant now) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            List<String> locked = jdbc.queryForList(
                    "SELECT kid FROM idem_gate.signing_key WHERE kid = ? AND status = 'PENDING' FOR UPDATE", String.class, pendingKid);
            if (locked.isEmpty()) return false;
            jdbc.update("UPDATE idem_gate.signing_key SET status = 'RETIRED', retired_at = ? WHERE status = 'ACTIVE'", Timestamp.from(now));
            jdbc.update("UPDATE idem_gate.signing_key SET status = 'ACTIVE', activated_at = ? WHERE kid = ?", Timestamp.from(now), pendingKid);
            return true;
        }));
    }

    /** 물린 지 오래된 키를 지운다 — 그 키로 서명한 토큰은 다 만료됐다. */
    public int deleteRetiredBefore(Instant cutoff) {
        return jdbc.update("DELETE FROM idem_gate.signing_key WHERE status = 'RETIRED' AND retired_at < ?", Timestamp.from(cutoff));
    }

    private static Instant instant(Timestamp t) { return t == null ? null : t.toInstant(); }
}
