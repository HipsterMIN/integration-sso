package io.github.hipstermin.idem.gate.issuer.audit;

import java.time.Clock;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** 적힌 사건을 메모리에 모아 두는 대역 — 테스트가 "무엇이 감사에 적혔는가" 를 본다. */
public class RecordingIssuerAudit extends IssuerAudit {

    public final List<IssuerAuditEvent> events = new CopyOnWriteArrayList<>();

    public RecordingIssuerAudit() {
        super(null, Clock.systemUTC());
    }

    @Override
    public void record(IssuerAuditEvent event) {
        events.add(event);
    }

    public void reset() {
        events.clear();
    }

    /** 그 이름의 사건들 — 적힌 순서대로. */
    public List<IssuerAuditEvent> of(String action) {
        return events.stream().filter(event -> event.action().equals(action)).toList();
    }
}
