package io.github.hipstermin.idem.gate.issuer.audit;

import io.github.hipstermin.idem.common.json.JsonMappers;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * hub 의 감사로 보낼 사건의 줄({@code idem_gate.issuer_audit_outbox}, 2.0 PR-2.0-2e-4a).
 *
 * <p>사건이 난 자리에서 한 줄을 적고({@link #insert}), 보내는 쪽({@link IssuerAuditRelay})이 묶음으로 <b>집어</b>({@link #claim} —
 * 잠깐 임대한다) hub 에 넘긴 뒤 지운다. hub 를 부르는 동안 DB 트랜잭션을 잡고 있지 않는다. 보내다 죽으면 임대가 끝난 뒤 다른 쪽이
 * 다시 집는다 — 전달은 적어도 한 번이고, 중복은 hub 가 사건의 id 로 거른다.
 */
public class IssuerAuditStore {

    static final int TEXT_MAX = 500;

    private static final JsonMapper JSON = JsonMappers.strict();
    private static final TypeReference<LinkedHashMap<String, Object>> MAP = new TypeReference<>() { };

    /**
     * 집은 줄 하나.
     *
     * @param attempts hub 에 보내 본 횟수(이번 것은 아직 세지 않았다)
     */
    public record Pending(IssuerAuditEvent event, int attempts) {
    }

    private final JdbcTemplate jdbc;

    public IssuerAuditStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 사건 하나를 적는다. 곧바로 보낼 수 있다. */
    public void insert(IssuerAuditEvent given, Instant now) {
        IssuerAuditEvent event = fit(given);
        Timestamp at = Timestamp.from(now);
        jdbc.update("INSERT INTO idem_gate.issuer_audit_outbox (id, occurred_at, action, outcome, actor_type, actor_id, resource_type, resource_id, "
                + "client_id, source_ip, detail, metadata, attempts, next_attempt_at, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?)",
                event.id(), Timestamp.from(event.occurredAt()), event.action(), event.success() ? "SUCCESS" : "FAILURE", event.actorType(),
                event.actorId(), event.resourceType(), event.resourceId(), event.clientId(), event.sourceIp(), event.detail(),
                event.metadata().isEmpty() ? null : JSON.writeValueAsString(event.metadata()), at, at);
    }

    /**
     * 때가 된 줄을 난 순서대로 {@code limit} 개까지 집는다. 집은 줄은 {@code leaseUntil} 까지 다른 쪽이 집지 못한다(여러 인스턴스가
     * 같이 돌아도 한 줄은 한 곳만 — {@code SKIP LOCKED}). 지우지도 미루지도 못하고 죽으면 그때 다시 집힌다.
     *
     * <p>집을 줄을 고르는 SELECT 는 CTE 에 둔다 — 문장마다 한 번만 돈다. {@code WHERE id IN (SELECT … LIMIT n FOR UPDATE)} 로 쓰면
     * 실행 계획에 따라 그 SELECT 가 바깥 줄마다 다시 돈다. 다시 돌 때는 방금 집은 줄을 건너뛰고 다음 줄을 내놓으므로 {@code LIMIT} 이
     * 듣지 않고 때가 된 줄을 전부 집는다. 줄이 비어 있을 때 선 계획이 그렇다 — 줄은 대개 비어 있다.
     */
    public List<Pending> claim(Instant now, Instant leaseUntil, int limit) {
        List<Pending> claimed = jdbc.query("WITH due AS MATERIALIZED ("
                + "SELECT id FROM idem_gate.issuer_audit_outbox WHERE next_attempt_at <= ? "
                + "ORDER BY next_attempt_at, occurred_at, id LIMIT ? FOR UPDATE SKIP LOCKED) "
                + "UPDATE idem_gate.issuer_audit_outbox o SET next_attempt_at = ? FROM due WHERE o.id = due.id "
                + "RETURNING o.id, o.occurred_at, o.action, o.outcome, o.actor_type, o.actor_id, o.resource_type, o.resource_id, o.client_id, "
                + "o.source_ip, o.detail, o.metadata, o.attempts",
                (rs, n) -> new Pending(new IssuerAuditEvent(rs.getString("id"), rs.getTimestamp("occurred_at").toInstant(), rs.getString("action"),
                        "SUCCESS".equals(rs.getString("outcome")), rs.getString("actor_type"), rs.getString("actor_id"),
                        rs.getString("resource_type"), rs.getString("resource_id"), rs.getString("client_id"), rs.getString("source_ip"),
                        rs.getString("detail"), metadata(rs.getString("metadata"))), rs.getInt("attempts")),
                Timestamp.from(now), limit, Timestamp.from(leaseUntil));
        // RETURNING 의 순서는 정해져 있지 않다 — 난 순서로 돌려준다
        List<Pending> ordered = new ArrayList<>(claimed);
        ordered.sort((a, b) -> {
            int byTime = a.event().occurredAt().compareTo(b.event().occurredAt());
            return byTime != 0 ? byTime : a.event().id().compareTo(b.event().id());
        });
        return ordered;
    }

    /** hub 가 받았다(또는 받을 수 없는 줄이라 버린다) — 지운다. */
    public void delete(List<String> ids) {
        if (ids.isEmpty()) return;
        jdbc.update("DELETE FROM idem_gate.issuer_audit_outbox WHERE id IN (" + marks(ids.size()) + ")", ids.toArray());
    }

    /** 이번에는 안 됐다 — {@code nextAttemptAt} 에 다시 한다. */
    public void retry(List<String> ids, Instant nextAttemptAt, String error) {
        if (ids.isEmpty()) return;
        List<Object> args = new ArrayList<>();
        args.add(Timestamp.from(nextAttemptAt));
        args.add(cut(error, TEXT_MAX));
        args.addAll(ids);
        jdbc.update("UPDATE idem_gate.issuer_audit_outbox SET attempts = attempts + 1, next_attempt_at = ?, last_error = ? WHERE id IN ("
                + marks(ids.size()) + ")", args.toArray());
    }

    /** 남아 있는 줄의 수. */
    public int count() {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM idem_gate.issuer_audit_outbox", Integer.class);
        return n == null ? 0 : n;
    }

    /** 가장 오래된 줄이 적힌 시각. 줄이 없으면 null. */
    public Instant oldest() {
        Timestamp at = jdbc.queryForObject("SELECT MIN(created_at) FROM idem_gate.issuer_audit_outbox", Timestamp.class);
        return at == null ? null : at.toInstant();
    }

    private static Map<String, Object> metadata(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            return JSON.readValue(json, MAP);
        } catch (RuntimeException e) {
            return Map.of();                 // 읽지 못하는 것은 버리고 사건은 보낸다
        }
    }

    private static String marks(int n) {
        return String.join(", ", Collections.nCopies(n, "?"));
    }

    /**
     * 표의 칸에 맞춘 사건 — 길어서 INSERT 가 실패하면 그 사건을 잃는다. 실제로 넘는 것은 까닭 글({@code detail})뿐이다.
     * 칸의 길이는 hub 의 감사 표와 같다(hub 는 넘는 것을 받지 않는다).
     *
     * <p>제어 문자는 빈칸으로 바꾼다. 0 바이트가 든 글은 DB 가 받지 않는다 — 그대로 두면 그 사건을 잃는다. 까닭 글에는 밖에서 온 글이
     * 실린다(RP 가 깨진 응답을 보내면 HTTP 클라이언트의 예외 글에 그 바이트가 그대로 들어간다).
     */
    static IssuerAuditEvent fit(IssuerAuditEvent event) {
        return new IssuerAuditEvent(event.id(), event.occurredAt(), cut(event.action(), 80), event.success(), event.actorType(),
                cut(event.actorId(), 100), cut(event.resourceType(), 50), cut(event.resourceId(), 100), cut(event.clientId(), 50),
                cut(event.sourceIp(), 45), cut(event.detail(), TEXT_MAX), plain(event.metadata()));
    }

    /** 제어 문자를 빈칸으로 바꾸고 {@code max} 자에서 자른다. */
    static String cut(String text, int max) {
        if (text == null) return null;
        String plain = plain(text);
        return plain.length() > max ? plain.substring(0, max) : plain;
    }

    /** 제어 문자(0 바이트 · 줄바꿈 · ESC 같은 것)를 빈칸으로 바꾼 글. */
    static String plain(String text) {
        StringBuilder out = null;
        for (int i = 0; i < text.length(); i++) {
            if (Character.isISOControl(text.charAt(i))) {
                if (out == null) out = new StringBuilder(text);
                out.setCharAt(i, ' ');
            }
        }
        return out == null ? text : out.toString();
    }

    /** metadata 의 글자 값에서도 제어 문자를 뺀다 — hub 의 감사 표(JSONB)는 0 바이트의 이스케이프를 받지 않는다. */
    private static Map<String, Object> plain(Map<String, Object> metadata) {
        Map<String, Object> out = new LinkedHashMap<>();
        metadata.forEach((key, value) -> out.put(key, value instanceof String text ? plain(text) : value));
        return out;
    }
}
