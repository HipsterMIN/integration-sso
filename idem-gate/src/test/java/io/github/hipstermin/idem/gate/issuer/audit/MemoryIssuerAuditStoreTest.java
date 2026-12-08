package io.github.hipstermin.idem.gate.issuer.audit;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;

/** 감사 줄의 약속을 메모리 대역으로 — DB 없이 돈다(PR 게이트). 같은 테스트가 실제 PostgreSQL 에서도 돈다(통합 테스트). */
@DisplayName("감사 줄 — 약속(메모리 대역): 적은 대로 나온다, 집기와 임대, 지우기와 미루기, 칸의 길이")
class MemoryIssuerAuditStoreTest extends IssuerAuditStoreContract {

    private final MemoryIssuerAuditStore store = new MemoryIssuerAuditStore();

    @Override
    IssuerAuditStore store() {
        return store;
    }

    @Override
    String state(String id) {
        if (!store.ids().contains(id)) return null;
        return store.attempts(id) + ":" + Duration.between(T0, store.nextAttemptAt(id)).toSeconds() + ":" + store.lastError(id);
    }
}
