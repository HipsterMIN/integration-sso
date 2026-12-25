package io.github.hipstermin.idem.common.internal;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 내부 서명의 1회용 값을 한 번만 받게 한다(2.0 fix-12).
 *
 * <p>서명을 확인한 요청의 값만 여기 온다 — 서명 없는 요청이 저장소를 채우지 못한다. 값은 서명이 통하는 시간보다 조금 더 남는다.
 * 인스턴스가 여럿이면 저장소를 함께 써야 한다(Redis) — 한 인스턴스가 받은 요청을 다른 인스턴스에 다시 보낼 수 있다.
 */
public interface InternalNonceStore {

    /**
     * @param receiver 받는 쪽의 이름 — 같은 저장소를 여러 모듈이 써도 서로의 값을 막지 않는다
     * @return 처음 보는 값이면 true(적어 둔다), 이미 본 값이면 false
     * @throws RuntimeException 저장소에 닿지 않는다 — 부른 쪽은 그 요청을 받지 않는다
     */
    boolean firstUse(String receiver, String nonce, Duration ttl);

    /** 한 인스턴스 안에서만 기억한다 — 테스트와, 인스턴스가 하나뿐인 개발 구성에 쓴다. */
    static InternalNonceStore inMemory(Clock clock) {
        return new InternalNonceStore() {
            private static final int SWEEP_AT = 10_000;
            private final Map<String, Long> seen = new ConcurrentHashMap<>();

            @Override
            public boolean firstUse(String receiver, String nonce, Duration ttl) {
                long now = clock.millis();
                if (seen.size() > SWEEP_AT) seen.values().removeIf(until -> until <= now);
                Long before = seen.putIfAbsent(receiver + ":" + nonce, now + ttl.toMillis());
                if (before == null) return true;
                if (before > now) return false;
                seen.put(receiver + ":" + nonce, now + ttl.toMillis());      // 기한이 지난 값은 없던 것이다
                return true;
            }
        };
    }
}
