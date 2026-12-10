package io.github.hipstermin.idem.gate.issuer.login;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import io.github.hipstermin.idem.gate.issuer.hub.LoginOutcome;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 로그인 왕복 저장소의 약속 — 메모리 대역과 Redis 구현이 같은 약속을 지킨다. 대역으로 돌린 흐름 테스트가 실제 구현의 동작을 말하려면
 * 둘이 같아야 한다.
 */
abstract class LoginTxStoreContract {

    static final int RACERS = 16;

    abstract LoginTxStore store();

    static String newId() {
        return CryptoProviders.current().randomToken(32);        // 발급 엔진이 만드는 꼴 그대로(43자)
    }

    static LoginTx tx(String id) {
        return new LoginTx(id, "binding-hash-" + id.substring(0, 6), "svc-a",
                "client_id=svc-a&nonce=n1&nonce=n0&state=s+t%26x%3D1%EA%B0%80", Instant.now().truncatedTo(ChronoUnit.MILLIS), null);
    }

    static UserLogin login(String sid) {
        return new UserLogin("user-1", "sub-1", "svc-a", "L2", "LOCAL_PASSWORD", Instant.parse("2027-01-01T00:00:00.987Z"), sid);
    }

    @Test
    @DisplayName("저장한 그대로 찾는다 — 찾는 것은 쓰는 것이 아니다(몇 번이든 된다). 결과가 붙기 전에는 결과가 없다")
    void savedAsIsAndFindDoesNotConsume() {
        LoginTx saved = tx(newId());
        store().save(saved);

        assertThat(store().find(saved.id())).contains(saved);
        assertThat(store().find(saved.id())).contains(saved);
        assertThat(store().find(newId())).isEmpty();
        assertThat(store().find(null)).isEmpty();
    }

    @Test
    @DisplayName("hub 의 결과는 한 번만 붙는다 — 같은 콜백이 다시 와도 먼저 붙은 결과가 남는다. 없는 왕복에는 붙지 않는다")
    void outcomeIsAttachedOnce() {
        String id = newId();
        store().save(tx(id));

        assertThat(store().attach(id, LoginOutcome.success(login("sid-1")))).isTrue();
        assertThat(store().attach(id, LoginOutcome.error("access_denied", "나중 것"))).isFalse();
        assertThat(store().attach(newId(), LoginOutcome.success(login("sid-1")))).isFalse();
        assertThat(store().attach(null, LoginOutcome.success(login("sid-1")))).isFalse();

        assertThat(store().find(id)).get().extracting(LoginTx::outcome).isEqualTo(LoginOutcome.success(login("sid-1")));
    }

    @Test
    @DisplayName("결과는 붙인 그대로 돌아온다 — 로그인 사실의 항목 전부(인증 시각은 초 단위), 거절의 오류와 설명(없는 설명은 없는 채로)")
    void outcomeComesBackAsAttached() {
        String ok = newId();
        String denied = newId();
        String bare = newId();
        store().save(tx(ok));
        store().save(tx(denied));
        store().save(tx(bare));
        store().attach(ok, LoginOutcome.success(login("sid-가-1")));
        store().attach(denied, LoginOutcome.error("access_denied", "E-HUB-120 이 서비스를 쓸 수 없다 \"따옴표\" \\ 역빗금"));
        store().attach(bare, LoginOutcome.error("temporarily_unavailable", null));

        UserLogin back = store().take(ok).orElseThrow().outcome().login();
        assertThat(back).isEqualTo(login("sid-가-1"));
        assertThat(back.authTime()).isEqualTo(Instant.parse("2027-01-01T00:00:00Z"));
        assertThat(store().take(denied).orElseThrow().outcome())
                .isEqualTo(LoginOutcome.error("access_denied", "E-HUB-120 이 서비스를 쓸 수 없다 \"따옴표\" \\ 역빗금"));
        assertThat(store().take(bare).orElseThrow().outcome()).isEqualTo(LoginOutcome.error("temporarily_unavailable", null));
    }

    @Test
    @DisplayName("꺼내면 없어진다 — 로그인 결과는 한 번만 쓰인다. 꺼낸 뒤에는 결과를 붙일 수도 없다")
    void takenOnce() {
        String id = newId();
        LoginTx saved = tx(id);
        store().save(saved);
        store().attach(id, LoginOutcome.success(login("sid-1")));

        assertThat(store().take(id)).contains(new LoginTx(id, saved.bindingHash(), saved.clientId(), saved.query(), saved.createdAt(),
                LoginOutcome.success(login("sid-1"))));
        assertThat(store().take(id)).isEmpty();
        assertThat(store().find(id)).isEmpty();
        assertThat(store().attach(id, LoginOutcome.error("access_denied", "늦게 온 것"))).isFalse();
        assertThat(store().find(id)).isEmpty();
        assertThat(store().take(null)).isEmpty();
    }

    @Test
    @DisplayName("결과 없이 꺼낼 수도 있다(브라우저가 연 왕복이 많아 버리는 경우) — 결과는 없는 채로 온다")
    void takenWithoutOutcome() {
        String id = newId();
        store().save(tx(id));

        assertThat(store().take(id)).get().extracting(LoginTx::outcome).isNull();
        assertThat(store().take(id)).isEmpty();
    }

    @Test
    @DisplayName("여럿이 같이 붙여도 하나만 붙는다 — 붙었다는 답을 받은 쪽의 결과가 남는다")
    void concurrentAttachOneWins() throws Exception {
        String id = newId();
        store().save(tx(id));
        List<Callable<Boolean>> racers = new ArrayList<>();
        for (int i = 0; i < RACERS; i++) {
            String description = "racer-" + i;
            racers.add(() -> store().attach(id, LoginOutcome.error("access_denied", description)));
        }

        List<Boolean> results = race(racers);

        assertThat(results).filteredOn(Boolean::booleanValue).hasSize(1);
        String winner = "racer-" + results.indexOf(true);
        assertThat(store().find(id)).get().extracting(t -> t.outcome().errorDescription()).isEqualTo(winner);
    }

    @Test
    @DisplayName("여럿이 같이 꺼내도 하나만 받는다 — 로그인 결과 하나로 코드가 둘 나가지 않는다")
    void concurrentTakeOneWins() throws Exception {
        String id = newId();
        store().save(tx(id));
        store().attach(id, LoginOutcome.success(login("sid-1")));
        List<Callable<Optional<LoginTx>>> racers = new ArrayList<>();
        for (int i = 0; i < RACERS; i++) racers.add(() -> store().take(id));

        List<Optional<LoginTx>> results = race(racers);

        assertThat(results).filteredOn(Optional::isPresent).hasSize(1);
        assertThat(results).filteredOn(Optional::isPresent).singleElement()
                .extracting(t -> t.orElseThrow().outcome()).isEqualTo(LoginOutcome.success(login("sid-1")));
    }

    /** 한 줄에 세워 놓고 같이 출발시킨다. */
    static <T> List<T> race(List<Callable<T>> racers) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(racers.size());
        try {
            CountDownLatch ready = new CountDownLatch(racers.size());
            CountDownLatch go = new CountDownLatch(1);
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> racer : racers) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return racer.call();
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) results.add(future.get(30, TimeUnit.SECONDS));
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
