package io.github.hipstermin.idem.gate.issuer.authorization;

import java.time.Clock;

/** 다른 패키지의 테스트가 쓰는 인가 상태 저장소 — DB 없이(메모리 대역). */
public final class AuthorizationTestBeans {

    private AuthorizationTestBeans() { }

    public static IdemAuthorizationService memoryService() {
        return new IdemAuthorizationService(new AuthorizationTestSupport.MemoryStore(), Clock.systemUTC());
    }

    /** 메모리 대역에 저장된 것 전부를 글자로 — "토큰 글자가 없다" 를 볼 때 쓴다. */
    public static String dump(IdemAuthorizationService service) {
        return ((AuthorizationTestSupport.MemoryStore) service.store()).dump();
    }
}
