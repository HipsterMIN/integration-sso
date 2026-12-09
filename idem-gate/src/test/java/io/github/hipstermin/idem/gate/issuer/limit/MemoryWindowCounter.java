package io.github.hipstermin.idem.gate.issuer.limit;

import java.util.LinkedHashMap;
import java.util.Map;

/** 메모리로 세는 대역 — 창의 만료는 흉내 내지 않는다(열쇠에 창이 들어 있어 시계를 옮기면 새 열쇠가 된다). */
final class MemoryWindowCounter implements WindowCounter {

    final Map<String, Long> counts = new LinkedHashMap<>();
    final Map<String, Integer> ttls = new LinkedHashMap<>();
    boolean down;

    @Override
    public long increment(String key, int ttlSeconds) {
        if (down) throw new IllegalStateException("대역: Redis 에 닿지 않는다");
        ttls.putIfAbsent(key, ttlSeconds);
        return counts.merge(key, 1L, Long::sum);
    }

    @Override
    public long current(String key) {
        if (down) throw new IllegalStateException("대역: Redis 에 닿지 않는다");
        return counts.getOrDefault(key, 0L);
    }
}
