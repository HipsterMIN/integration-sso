package io.github.hipstermin.idem.gate.issuer.login;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.hipstermin.idem.gate.issuer.hub.LoginOutcome;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("로그인 왕복 저장소 — 메모리 대역: Redis 구현과 같은 약속(결과는 한 번만 붙고 한 번만 꺼낸다), 그리고 10분")
class InMemoryLoginTxStoreTest extends LoginTxStoreContract {

    /** 시계를 실제 시각에서 밀어 둔다 — 약속 테스트는 지금 시각으로 왕복을 만든다 */
    final AtomicReference<Duration> ahead = new AtomicReference<>(Duration.ZERO);
    final Clock clock = new Clock() {
        @Override public Instant instant() { return Instant.now().plus(ahead.get()); }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }

        @Override public Clock withZone(ZoneId zone) { return this; }
    };
    final InMemoryLoginTxStore store = new InMemoryLoginTxStore(clock);

    @Override
    LoginTxStore store() {
        return store;
    }

    @Test
    @DisplayName("10분이 지난 왕복은 없는 것이다 — 찾지도, 결과를 붙이지도, 꺼내지도 못한다. 돌아오지 않은 왕복은 쌓이지 않는다")
    void expiresAfterTenMinutes() {
        String old = newId();
        store.save(tx(old));
        ahead.set(LoginTxStore.TTL.minusSeconds(5));
        assertThat(store.find(old)).isPresent();

        ahead.set(LoginTxStore.TTL.plusSeconds(5));
        assertThat(store.find(old)).isEmpty();
        assertThat(store.attach(old, LoginOutcome.success(login("sid-1")))).isFalse();
        assertThat(store.take(old)).isEmpty();

        ahead.set(Duration.ZERO);
        for (int i = 0; i < 300; i++) store.save(tx(newId()));               // 버려진 왕복들
        ahead.set(Duration.ofMinutes(11));
        for (int i = 0; i < 300; i++) {
            LoginTx fresh = tx(newId());
            store.save(new LoginTx(fresh.id(), fresh.bindingHash(), fresh.clientId(), fresh.query(), clock.instant(), null));
        }
        assertThat(store.size()).isLessThan(400);                            // 만료된 것은 저장하다가 치운다
    }
}
