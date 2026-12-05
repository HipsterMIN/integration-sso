package io.github.hipstermin.idem.gate.issuer.authorization;

import io.github.hipstermin.idem.gate.issuer.authorization.AuthorizationTestSupport.MemoryStore;
import org.junit.jupiter.api.DisplayName;

/** 저장소의 약속을 메모리 대역으로 — DB 없이 돈다(PR 게이트). 같은 테스트가 실제 PostgreSQL 에서도 돈다(통합 테스트). */
@DisplayName("인가 상태 저장소 — 프레임워크 흐름(메모리 대역): 해시만 저장, 타입 되돌리기, 회전, 폐기, 버전 대조, 정리")
class IdemAuthorizationServiceTest extends AuthorizationServiceContract {

    private final MemoryStore store = new MemoryStore();

    @Override
    AuthorizationStore store() {
        return store;
    }

    @Override
    String dump() {
        return store.dump();
    }
}
