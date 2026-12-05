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
 * 로그인 왕복의 대역 — 이 프로세스의 메모리에 둔다. Redis 없이 도는 테스트가 쓴다. 실제 구현({@link RedisLoginTxStore})과 같은 약속을
 * 지키는지는 {@code LoginTxStoreContract} 가 둘에 똑같이 돌려 본다. (2c-4 에서는 본 코드였다 — 인스턴스가 하나일 때만 맞아 2d-3 에서 Redis 로 바꿨다.)
 */
public class InMemoryLoginTxStore implements LoginTxStore {

    private static final int SWEEP_EVERY = 256;

    private final Map<String, LoginTx> txs = new ConcurrentHashMap<>();
    private final AtomicInteger saves = new AtomicInteger();
    private final Clock clock;

    /** 저장소에 닿지 않는 상황 — Redis 구현처럼 어느 메서드든 {@link LoginStoreUnavailableException} 을 던진다. */
    public volatile boolean down;

    public InMemoryLoginTxStore(Clock clock) {
        this.clock = clock;
    }

    private void reach() {
        if (down) throw new LoginStoreUnavailableException("대역: 저장소가 내려가 있다", null);
    }

    @Override
    public void save(LoginTx tx) {
        reach();
        txs.put(tx.id(), tx);
        if (saves.incrementAndGet() % SWEEP_EVERY == 0) {       // 돌아오지 않은 왕복이 쌓이지 않게
            Instant now = clock.instant();
            txs.values().removeIf(old -> expired(old, now));
        }
    }

    @Override
    public Optional<LoginTx> find(String id) {
        reach();
        if (id == null) return Optional.empty();
        LoginTx tx = txs.get(id);
        return tx == null || expired(tx, clock.instant()) ? Optional.empty() : Optional.of(tx);
    }

    @Override
    public boolean attach(String id, LoginOutcome outcome) {
        reach();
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
        reach();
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
