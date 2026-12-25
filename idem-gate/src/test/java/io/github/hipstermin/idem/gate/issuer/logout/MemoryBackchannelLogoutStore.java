package io.github.hipstermin.idem.gate.issuer.logout;

import io.github.hipstermin.idem.gate.issuer.authorization.SessionClient;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 배달 표의 메모리 대역 — DB 없이 도는 테스트가 쓴다. 약속은 실제 구현과 같다({@code BackchannelLogoutStoreContract} 가 둘에 같이 돈다). */
public class MemoryBackchannelLogoutStore extends BackchannelLogoutStore {

    /** 한 줄. */
    public static final class Row {
        public String id;
        public String sid;
        public String clientId;
        public String subject;
        public String status = "PENDING";
        public int attempts;
        public Instant nextAttemptAt;
        public String lastError;
        public Instant createdAt;
        public Instant updatedAt;
    }

    private final Map<String, Row> rows = new LinkedHashMap<>();

    public MemoryBackchannelLogoutStore() {
        super(null);
    }

    /** 지금 있는 줄 전부(넣은 순서). */
    public synchronized List<Row> rows() {
        return new ArrayList<>(rows.values());
    }

    public synchronized void clear() {
        rows.clear();
    }

    @Override
    synchronized int enqueue(String sid, List<SessionClient> clients, Instant now) {
        int created = 0;
        for (SessionClient client : clients) {
            if (rows.values().stream().anyMatch(r -> r.sid.equals(sid) && r.clientId.equals(client.clientId()))) continue;
            Row row = new Row();
            row.id = UUID.randomUUID().toString();
            row.sid = sid;
            row.clientId = client.clientId();
            row.subject = client.subject();
            row.nextAttemptAt = now;
            row.createdAt = now;
            row.updatedAt = now;
            rows.put(row.id, row);
            created++;
        }
        return created;
    }

    @Override
    synchronized Delivery claim(Instant now, Instant leaseUntil) {
        Row due = rows.values().stream().filter(r -> r.status.equals("PENDING") && !r.nextAttemptAt.isAfter(now))
                .min(Comparator.comparing((Row r) -> r.nextAttemptAt).thenComparing(r -> r.id)).orElse(null);
        if (due == null) return null;
        due.nextAttemptAt = leaseUntil;
        due.updatedAt = now;
        due.attempts++;                                                      // 집으면서 올린다 — 돌려주는 값은 올리기 전의 것
        return new Delivery(due.id, due.sid, due.clientId, due.subject, due.attempts - 1, due.createdAt);
    }

    private Row pending(String id) {
        Row row = rows.get(id);
        return row != null && row.status.equals("PENDING") ? row : null;
    }

    @Override
    synchronized void delivered(String id, int attempts, Instant now) {
        Row row = pending(id);
        if (row == null) return;
        row.status = "DELIVERED";
        row.attempts = attempts;
        row.lastError = null;
        row.updatedAt = now;
    }

    @Override
    synchronized void retry(String id, int attempts, Instant nextAttemptAt, String error, Instant now) {
        Row row = pending(id);
        if (row == null) return;
        row.attempts = attempts;
        row.nextAttemptAt = nextAttemptAt;
        row.lastError = cut(error);
        row.updatedAt = now;
    }

    @Override
    synchronized void failed(String id, int attempts, String error, Instant now) {
        Row row = pending(id);
        if (row == null) return;
        row.status = "FAILED";
        row.attempts = attempts;
        row.lastError = cut(error);
        row.updatedAt = now;
    }

    @Override
    synchronized void drop(String id) {
        if (pending(id) != null) rows.remove(id);
    }

    @Override
    synchronized int purge(Instant before) {
        int size = rows.size();
        rows.values().removeIf(r -> !r.status.equals("PENDING") && r.updatedAt.isBefore(before));
        return size - rows.size();
    }
}
