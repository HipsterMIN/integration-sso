package io.github.hipstermin.idem.gate.issuer.limit;

/**
 * 고정 창의 수를 세는 곳(2.0 PR-2.0-2e-4b). 열쇠에 창(초 · 분)이 들어 있다 — 창이 지나면 열쇠가 사라진다.
 * 인스턴스가 여럿이어도 한 곳에서 세야 한다(Redis). 닿지 않으면 던진다 — 어떻게 할지는 부르는 쪽이 정한다.
 */
public interface WindowCounter {

    /** 하나 올리고 올린 뒤의 수를 돌려준다. 처음 올릴 때 {@code ttlSeconds} 뒤에 사라지게 해 둔다. */
    long increment(String key, int ttlSeconds);

    /** 지금의 수. 없으면 0 이다. */
    long current(String key);
}
