package io.github.hipstermin.idem.gate.issuer.authorization;

import io.github.hipstermin.idem.gate.issuer.login.UserLogin;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@code idem_gate.oidc_authorization} · {@code oidc_refresh_consumed} 의 읽기·쓰기.
 *
 * <p>쓰기는 전부 행 버전을 올린다. 읽은 뒤에 줄이 바뀌었으면 {@link #update} 는 아무것도 쓰지 않고 false 를 준다 —
 * 같은 코드·refresh 토큰의 동시 사용에서 한쪽만 이기고, 세션 종료({@link #revokeBySid})를 뒤늦은 저장이 덮어쓰지 못한다.
 */
public class AuthorizationStore {

    private static final String COLUMNS = "id, version, registered_client_id, client_id, principal_name, user_id, service_code, sid, "
            + "auth_level, provider_code, auth_time, authorization_uri, redirect_uri, request_scopes, nonce, code_challenge, "
            + "code_challenge_method, authorized_scopes, "
            + "code_hash, code_issued_at, code_expires_at, code_invalidated, "
            + "access_hash, access_issued_at, access_expires_at, access_invalidated, access_scopes, access_claims, "
            + "refresh_hash, refresh_issued_at, refresh_expires_at, refresh_invalidated, "
            + "id_token_hash, id_token_issued_at, id_token_expires_at, id_token_invalidated, id_token_claims, expires_at";

    private static final String SELECT = "SELECT " + COLUMNS + " FROM idem_gate.oidc_authorization ";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public AuthorizationStore(JdbcTemplate jdbc, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.tx = tx;
    }

    /** @return 넣었으면 true. 같은 id(또는 같은 토큰 해시)의 줄이 이미 있으면 false */
    boolean insert(AuthorizationRow row, Instant now) {
        List<Object> args = new ArrayList<>(List.of(row.id(), row.registeredClientId(), row.clientId(), row.login().subject(),
                row.login().userId(), row.login().serviceCode(), row.login().sid(), row.login().authLevel(), row.login().providerCode(),
                Timestamp.from(row.login().authTime()), row.authorizationUri()));
        args.add(row.redirectUri());
        args.add(joined(row.requestScopes()));
        args.add(row.nonce());
        args.add(row.codeChallenge());
        args.add(row.codeChallengeMethod());
        args.add(joined(row.authorizedScopes()));
        addTokens(args, row);
        args.add(Timestamp.from(row.expiresAt()));
        args.add(Timestamp.from(now));
        args.add(Timestamp.from(now));
        try {
            jdbc.update("INSERT INTO idem_gate.oidc_authorization (id, version, registered_client_id, client_id, principal_name, user_id, "
                    + "service_code, sid, auth_level, provider_code, auth_time, authorization_uri, redirect_uri, request_scopes, nonce, "
                    + "code_challenge, code_challenge_method, authorized_scopes, "
                    + "code_hash, code_issued_at, code_expires_at, code_invalidated, "
                    + "access_hash, access_issued_at, access_expires_at, access_invalidated, access_scopes, access_claims, "
                    + "refresh_hash, refresh_issued_at, refresh_expires_at, refresh_invalidated, "
                    + "id_token_hash, id_token_issued_at, id_token_expires_at, id_token_invalidated, id_token_claims, "
                    + "expires_at, created_at, updated_at) "
                    + "VALUES (?, 1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, "
                    + "?, ?, ?, ?, "
                    + "?, ?, ?, ?, ?, CAST(? AS jsonb), "
                    + "?, ?, ?, ?, "
                    + "?, ?, ?, ?, CAST(? AS jsonb), "
                    + "?, ?, ?)", args.toArray());
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    /**
     * 읽었을 때의 버전 그대로일 때만 쓴다. 주체와 인가 요청은 바뀌지 않는다 — 토큰과 scope 만 쓴다.
     *
     * @param consumedRefreshHash 이 저장으로 물러나는 refresh 토큰의 해시(회전). 없으면 null. 같은 트랜잭션에서 기록한다
     * @return 썼으면 true. 그사이 줄이 바뀌었거나 없어졌으면 false
     */
    boolean update(AuthorizationRow row, long expectedVersion, String consumedRefreshHash, Instant now) {
        List<Object> args = new ArrayList<>();
        args.add(joined(row.authorizedScopes()));
        addTokens(args, row);
        args.add(Timestamp.from(row.expiresAt()));
        args.add(Timestamp.from(now));
        args.add(row.id());
        args.add(expectedVersion);
        return Boolean.TRUE.equals(tx.execute(status -> {
            int updated = jdbc.update("UPDATE idem_gate.oidc_authorization SET version = version + 1, authorized_scopes = ?, "
                    + "code_hash = ?, code_issued_at = ?, code_expires_at = ?, code_invalidated = ?, "
                    + "access_hash = ?, access_issued_at = ?, access_expires_at = ?, access_invalidated = ?, access_scopes = ?, "
                    + "access_claims = CAST(? AS jsonb), "
                    + "refresh_hash = ?, refresh_issued_at = ?, refresh_expires_at = ?, refresh_invalidated = ?, "
                    + "id_token_hash = ?, id_token_issued_at = ?, id_token_expires_at = ?, id_token_invalidated = ?, "
                    + "id_token_claims = CAST(? AS jsonb), "
                    + "expires_at = ?, updated_at = ? WHERE id = ? AND version = ?", args.toArray());
            if (updated == 0) return false;
            if (consumedRefreshHash != null) {
                jdbc.update("INSERT INTO idem_gate.oidc_refresh_consumed (token_hash, authorization_id, consumed_at) VALUES (?, ?, ?) "
                        + "ON CONFLICT (token_hash) DO NOTHING", consumedRefreshHash, row.id(), Timestamp.from(now));
            }
            return true;
        }));
    }

    AuthorizationRow findById(String id) {
        return first(jdbc.query(SELECT + "WHERE id = ?", AuthorizationStore::row, id));
    }

    /** @param kind 토큰의 종류. null 이면 네 종류 어디서든 찾는다(introspect·revoke 는 종류를 대지 않는다) */
    AuthorizationRow findByTokenHash(String hash, TokenKind kind) {
        if (kind == null) {
            return first(jdbc.query(SELECT + "WHERE code_hash = ? OR access_hash = ? OR refresh_hash = ? OR id_token_hash = ?",
                    AuthorizationStore::row, hash, hash, hash, hash));
        }
        String column = switch (kind) {
            case CODE -> "code_hash";
            case ACCESS -> "access_hash";
            case REFRESH -> "refresh_hash";
            case ID_TOKEN -> "id_token_hash";
        };
        return first(jdbc.query(SELECT + "WHERE " + column + " = ?", AuthorizationStore::row, hash));
    }

    /** 회전으로 물러난 refresh 토큰의 해시가 속한 인가 상태의 id. 없으면 null. */
    String findAuthorizationIdByConsumedRefreshHash(String hash) {
        List<String> ids = jdbc.queryForList("SELECT authorization_id FROM idem_gate.oidc_refresh_consumed WHERE token_hash = ?",
                String.class, hash);
        return ids.isEmpty() ? null : ids.get(0);
    }

    boolean delete(String id) {
        return jdbc.update("DELETE FROM idem_gate.oidc_authorization WHERE id = ?", id) > 0;
    }

    /**
     * 그 세션의 인가 상태를 전부 폐기한다 — 코드·액세스 토큰·refresh 토큰. ID 토큰은 그대로 둔다(자격이 아니다. RP 가 시작하는
     * 로그아웃의 {@code id_token_hint} 로만 쓰인다). 버전을 올리므로, 그 전에 줄을 읽어 간 요청의 저장은 실패한다.
     *
     * @return 이 호출로 폐기된 줄 수. 살아 있는 자격이 없는 줄(이미 폐기됐다)은 건드리지 않고 세지 않는다 — 두 번 불러도 된다
     */
    int revokeBySid(String sid, Instant now) {
        return jdbc.update(REVOKE + "WHERE sid = ? AND " + HAS_LIVE_CREDENTIAL, Timestamp.from(now), sid);
    }

    /**
     * 그 세션으로 토큰을 받아 간 client 와 거기에 내준 sub — 세션이 끝난 것을 알릴 곳이다(Back-Channel Logout, 2e-2).
     * 코드만 받고 교환하지 않은 줄은 넣지 않는다(RP 에는 아직 그 세션이 없다). 폐기된 줄은 넣는다 — 토큰이 끊겼어도
     * RP 의 세션은 남아 있을 수 있다.
     */
    List<SessionClient> clientsOfSession(String sid) {
        return jdbc.query("SELECT client_id, MIN(principal_name) FROM idem_gate.oidc_authorization "
                + "WHERE sid = ? AND id_token_hash IS NOT NULL GROUP BY client_id ORDER BY client_id",
                (rs, n) -> new SessionClient(rs.getString(1), rs.getString(2)), sid);
    }

    /** 인가 상태 하나를 폐기한다 — {@link #revokeBySid} 와 같은 일을 줄 하나에. */
    int revokeById(String id, Instant now) {
        return jdbc.update(REVOKE + "WHERE id = ? AND " + HAS_LIVE_CREDENTIAL, Timestamp.from(now), id);
    }

    private static final String REVOKE = "UPDATE idem_gate.oidc_authorization SET "
            + "code_invalidated = code_invalidated OR code_hash IS NOT NULL, "
            + "access_invalidated = access_invalidated OR access_hash IS NOT NULL, "
            + "refresh_invalidated = refresh_invalidated OR refresh_hash IS NOT NULL, "
            + "version = version + 1, updated_at = ? ";

    private static final String HAS_LIVE_CREDENTIAL = "((code_hash IS NOT NULL AND NOT code_invalidated) "
            + "OR (access_hash IS NOT NULL AND NOT access_invalidated) OR (refresh_hash IS NOT NULL AND NOT refresh_invalidated))";

    /**
     * 만료된 줄을 한 묶음 지운다. 다른 인스턴스가 잡고 있는 줄은 건너뛴다({@code SKIP LOCKED}) — 여러 인스턴스가 같이 돌아도 서로 기다리지 않는다.
     * 물러난 refresh 해시는 외래 키가 함께 지운다.
     *
     * <p>지울 줄을 고르는 SELECT 는 CTE 에 둔다 — 문장마다 한 번만 돈다. {@code WHERE id IN (SELECT … LIMIT n FOR UPDATE)} 로 쓰면
     * 실행 계획에 따라 그 SELECT 가 바깥 줄마다 다시 돌고, 그때마다 방금 지운 줄을 건너뛰어 다음 줄을 내놓는다 — {@code LIMIT} 이
     * 듣지 않고 만료된 줄을 한 문장이 전부 지운다. 표가 비어 있을 때 선 계획이 그렇다(감사 줄의 집기와 같다 — 2e-4a).
     */
    int deleteExpired(Instant cutoff, int limit) {
        return jdbc.update("WITH expired AS MATERIALIZED ("
                + "SELECT id FROM idem_gate.oidc_authorization WHERE expires_at < ? ORDER BY expires_at LIMIT ? FOR UPDATE SKIP LOCKED) "
                + "DELETE FROM idem_gate.oidc_authorization a USING expired WHERE a.id = expired.id",
                Timestamp.from(cutoff), limit);
    }

    private static void addTokens(List<Object> args, AuthorizationRow row) {
        addToken(args, row.code(), false, false);
        addToken(args, row.access(), true, true);
        addToken(args, row.refresh(), false, false);
        addToken(args, row.idToken(), false, true);
    }

    private static void addToken(List<Object> args, AuthorizationRow.Token token, boolean scopes, boolean claims) {
        args.add(token == null ? null : token.hash());
        args.add(token == null ? null : Timestamp.from(token.issuedAt()));
        args.add(token == null ? null : Timestamp.from(token.expiresAt()));
        args.add(token != null && token.invalidated());
        if (scopes) args.add(token == null ? null : joined(token.scopes()));
        if (claims) args.add(token == null ? null : token.claims());
    }

    private static AuthorizationRow row(ResultSet rs, int rowNum) throws SQLException {
        UserLogin login = new UserLogin(rs.getString("user_id"), rs.getString("principal_name"), rs.getString("service_code"),
                rs.getString("auth_level"), rs.getString("provider_code"), rs.getTimestamp("auth_time").toInstant(), rs.getString("sid"));
        return new AuthorizationRow(rs.getString("id"), rs.getLong("version"), rs.getString("registered_client_id"), rs.getString("client_id"),
                login, rs.getString("authorization_uri"), rs.getString("redirect_uri"), split(rs.getString("request_scopes")),
                rs.getString("nonce"), rs.getString("code_challenge"), rs.getString("code_challenge_method"),
                split(rs.getString("authorized_scopes")),
                token(rs, "code", false, false), token(rs, "access", true, true), token(rs, "refresh", false, false),
                token(rs, "id_token", false, true), rs.getTimestamp("expires_at").toInstant());
    }

    private static AuthorizationRow.Token token(ResultSet rs, String prefix, boolean scopes, boolean claims) throws SQLException {
        String hash = rs.getString(prefix + "_hash");
        if (hash == null) return null;
        return new AuthorizationRow.Token(hash, rs.getTimestamp(prefix + "_issued_at").toInstant(),
                rs.getTimestamp(prefix + "_expires_at").toInstant(), rs.getBoolean(prefix + "_invalidated"),
                scopes ? split(rs.getString(prefix + "_scopes")) : null, claims ? rs.getString(prefix + "_claims") : null);
    }

    private static String joined(Set<String> scopes) {
        return scopes == null ? "" : String.join(" ", new TreeSet<>(scopes));
    }

    private static Set<String> split(String scopes) {
        return scopes == null || scopes.isBlank() ? new TreeSet<>() : new TreeSet<>(Arrays.asList(scopes.split(" ")));
    }

    private static AuthorizationRow first(List<AuthorizationRow> rows) {
        return rows.isEmpty() ? null : rows.get(0);
    }
}
