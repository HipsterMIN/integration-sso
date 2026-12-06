package io.github.hipstermin.idem.gate.issuer.logout;

import org.junit.jupiter.api.DisplayName;

/** 배달 표의 약속을 메모리 대역으로 — DB 없이 돈다(PR 게이트). 같은 테스트가 실제 PostgreSQL 에서도 돈다(통합 테스트). */
@DisplayName("Back-Channel Logout 배달 표 — 약속(메모리 대역): 세션 · client 마다 하나, 집기와 임대, 다시 하기, 끝난 줄, 정리")
class MemoryBackchannelLogoutStoreTest extends BackchannelLogoutStoreContract {

    private final MemoryBackchannelLogoutStore store = new MemoryBackchannelLogoutStore();

    @Override
    BackchannelLogoutStore store() {
        return store;
    }

    @Override
    String state(String sid, String clientId) {
        return store.rows().stream().filter(r -> r.sid.equals(sid) && r.clientId.equals(clientId))
                .map(r -> r.status + ":" + r.attempts + ":" + r.lastError).findFirst().orElse(null);
    }

    @Override
    int count() {
        return store.rows().size();
    }
}
