package io.github.hipstermin.idem.gate.issuer.login;

import io.github.hipstermin.idem.gate.issuer.hub.LoginOutcome;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 로그인 왕복을 이 프로세스의 메모리에 둔다(2.0 PR-2.0-2c-4). <b>인스턴스가 하나일 때만 맞다</b> — 왕복을 시작한 인스턴스와
 * 콜백을 받는 인스턴스가 다르면 로그인이 이어지지 않는다. Redis 구현(2d)이 이것을 대신한다. 발급 엔진은 그때까지 기본으로 꺼져 있다.
 */
public class InMemoryLoginTxStore implements LoginTxStore {

    private static final int SWEEP_EVERY = 256;

    private final Map<String, LoginTx> txs = new ConcurrentHashMap<>();
    private final AtomicInteger saves = new AtomicInteger();
    private final Clock clock;

    public InMemoryLoginTxStore(Clock clock) {
        this.clock = clock;
    }

    @Override
    public void save(LoginTx tx) {
        txs.put(tx.id(), tx);
        if (saves.incrementAndGet() % SWEEP_EVERY == 0) {       // 돌아오지 않은 왕복이 쌓이지 않게
            Instant now = clock.instant();
            txs.values().removeIf(old -> expired(old, now));
        }
    }

    @Override
    public Optional<LoginTx> find(String id) {
        if (id == null) return Optional.empty();
        LoginTx tx = txs.get(id);
        return tx == null || expired(tx, clock.instant()) ? Optional.empty() : Optional.of(tx);
    }

    @Override
    public boolean attach(String id, LoginOutcome outcome) {
        if (id == null) return false;
        Instant now = clock.instant();
        AtomicBoolean attached = new AtomicBoolean();
        txs.computeIfPresent(id, (key, tx) -> {
            if (expired(tx, now) || tx.outcome() != null) return tx;
            attached.set(true);
            return tx.with(outcome);
        });
        return attached.get();
    }

    @Override
    public Optional<LoginTx> take(String id) {
        if (id == null) return Optional.empty();
        LoginTx tx = txs.remove(id);
        return tx == null || expired(tx, clock.instant()) ? Optional.empty() : Optional.of(tx);
    }

    /** 살아 있는 왕복의 수(시험용). */
    int size() {
        return txs.size();
    }

    private static boolean expired(LoginTx tx, Instant now) {
        return tx.createdAt().plus(TTL).isBefore(now);
    }
}
