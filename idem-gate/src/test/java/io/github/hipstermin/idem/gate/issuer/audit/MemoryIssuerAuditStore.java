package io.github.hipstermin.idem.gate.issuer.audit;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 감사 줄의 메모리 대역 — 실제 표와 같은 약속을 지킨다({@link IssuerAuditStoreContract} 가 둘을 같이 본다). */
public class MemoryIssuerAuditStore extends IssuerAuditStore {

    private static final class Row {
        final IssuerAuditEvent event;
        final Instant createdAt;
        int attempts;
        Instant nextAttemptAt;
        String lastError;

        Row(IssuerAuditEvent event, Instant now) {
            this.event = event;
            this.createdAt = now;
            this.nextAttemptAt = now;
        }
    }

    private final Map<String, Row> rows = new LinkedHashMap<>();

    public MemoryIssuerAuditStore() {
        super(null);
    }

    @Override
    public synchronized void insert(IssuerAuditEvent event, Instant now) {
        if (rows.containsKey(event.id())) throw new IllegalStateException("같은 id 의 줄이 있다: " + event.id());
        rows.put(event.id(), new Row(fit(event), now));
    }

    @Override
    public synchronized List<Pending> claim(Instant now, Instant leaseUntil, int limit) {
        List<Row> due = new ArrayList<>(rows.values().stream().filter(row -> !row.nextAttemptAt.isAfter(now)).toList());
        due.sort(Comparator.<Row, Instant>comparing(row -> row.nextAttemptAt).thenComparing(row -> row.event.occurredAt()).thenComparing(row -> row.event.id()));
        List<Row> claimed = due.subList(0, Math.min(limit, due.size()));
        List<Pending> out = new ArrayList<>();
        for (Row row : claimed) {
            row.nextAttemptAt = leaseUntil;
            out.add(new Pending(row.event, row.attempts));
        }
        out.sort(Comparator.<Pending, Instant>comparing(p -> p.event().occurredAt()).thenComparing(p -> p.event().id()));
        return out;
    }

    @Override
    public synchronized void delete(List<String> ids) {
        ids.forEach(rows::remove);
    }

    @Override
    public synchronized void retry(List<String> ids, Instant nextAttemptAt, String error) {
        for (String id : ids) {
            Row row = rows.get(id);
            if (row == null) continue;
            row.attempts++;
            row.nextAttemptAt = nextAttemptAt;
            row.lastError = cut(error, TEXT_MAX);
        }
    }

    @Override
    public synchronized int count() {
        return rows.size();
    }

    @Override
    public synchronized Instant oldest() {
        return rows.values().stream().map(row -> row.createdAt).min(Comparator.naturalOrder()).orElse(null);
    }

    // ── 테스트가 들여다보는 것 ─────────────────────────────────────────────

    public synchronized List<String> ids() {
        return new ArrayList<>(rows.keySet());
    }

    public synchronized int attempts(String id) {
        return rows.get(id).attempts;
    }

    public synchronized Instant nextAttemptAt(String id) {
        return rows.get(id).nextAttemptAt;
    }

    public synchronized String lastError(String id) {
        return rows.get(id).lastError;
    }
}
