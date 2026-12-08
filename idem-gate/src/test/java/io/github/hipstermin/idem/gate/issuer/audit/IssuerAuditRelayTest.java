package io.github.hipstermin.idem.gate.issuer.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.hipstermin.idem.gate.issuer.HubStub;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
@DisplayName("감사 전달 — 묶어서 hub 로 넘기고, 받았다는 답을 들은 줄만 지운다. hub 에 닿지 않으면 간격을 늘려 끝까지 다시 하고, "
        + "읽지 못하는 줄 하나가 나머지를 막지 않는다")
class IssuerAuditRelayTest {

    static final Instant T0 = Instant.parse("2026-12-06T09:00:00Z");

    /** 테스트가 돌리는 시계. */
    static final class TestClock extends Clock {
        volatile Instant now = T0;

        void plus(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    final MemoryIssuerAuditStore store = new MemoryIssuerAuditStore();
    final HubStub hub = new HubStub();
    final TestClock clock = new TestClock();
    final List<IssuerAuditRelay> started = new ArrayList<>();
    final IssuerAuditRelay relay = relay(store, hub, 3);

    IssuerAuditRelay relay(IssuerAuditStore store, HubStub hub, int batchSize) {
        IssuerAuditRelay made = new IssuerAuditRelay(store, hub, clock, batchSize, Duration.ofMinutes(15));
        started.add(made);
        return made;
    }

    @AfterEach
    void stop() {
        started.forEach(IssuerAuditRelay::stop);
    }

    /** T0 에서 {@code seconds} 초 앞서 난 사건을 지금 줄에 적는다. */
    IssuerAuditEvent write(long secondsBefore) {
        IssuerAuditEvent event = IssuerAuditEvent.ofClient(IssuerAuditEvent.TOKEN_DENIED, T0.minusSeconds(secondsBefore), "svc-a")
                .failure("invalid_grant").build();
        store.insert(event, clock.instant());
        return event;
    }

    static List<String> ids(List<IssuerAuditEvent> events) {
        return events.stream().map(IssuerAuditEvent::id).toList();
    }

    @Test
    @DisplayName("때가 된 줄을 난 순서대로 묶어 보낸다 — 묶음이 차면 이어서 더 집고, hub 가 받은 줄은 지운다. 보낼 것이 없으면 hub 를 부르지 않는다")
    void forwardsInBatches() {
        List<IssuerAuditEvent> written = new ArrayList<>();
        for (int i = 1; i <= 7; i++) written.add(write(i));          // 나중에 적은 것이 먼저 난 사건이다
        List<String> byTime = ids(written.reversed());

        assertThat(relay.forwardOnce()).isEqualTo(7);

        assertThat(ids(hub.audits)).isEqualTo(byTime);
        assertThat(hub.auditCalls).hasValue(3);                      // 3 + 3 + 1
        assertThat(store.count()).isZero();
        assertThat(relay.forwardOnce()).isZero();
        assertThat(hub.auditCalls).hasValue(3);
        assertThat(relay.dropped()).isZero();
    }

    @Test
    @DisplayName("hub 에 닿지 않으면 줄은 남는다 — 5초 · 15초 · 1분 · 5분으로 간격을 늘려 다시 하고, 포기하지 않는다. hub 가 돌아오면 전부 간다")
    void hubDown_retriesWithBackoff_neverGivesUp() {
        IssuerAuditEvent e1 = write(2);
        IssuerAuditEvent e2 = write(1);
        hub.auditDown = true;

        assertThat(relay.forwardOnce()).isZero();
        assertThat(store.count()).isEqualTo(2);
        assertThat(store.attempts(e1.id())).isEqualTo(1);
        assertThat(store.nextAttemptAt(e1.id())).isEqualTo(T0.plusSeconds(5));
        assertThat(store.lastError(e2.id())).contains("내려가");

        // 때가 되기 전에는 다시 부르지 않는다
        clock.plus(Duration.ofSeconds(4));
        relay.forwardOnce();
        assertThat(hub.auditCalls).hasValue(1);

        long[] waits = {5, 15, 60, 300, 300};                        // 두 번째 시도부터 다섯 번을 더 — 그 뒤로는 5분마다
        clock.plus(Duration.ofSeconds(1));
        for (int i = 1; i < waits.length; i++) {
            Instant now = clock.instant();
            relay.forwardOnce();
            assertThat(store.attempts(e1.id())).as("%d번째 실패", i + 1).isEqualTo(i + 1);
            assertThat(store.nextAttemptAt(e1.id())).as("%d번째 실패 뒤", i + 1).isEqualTo(now.plusSeconds(waits[i]));
            clock.plus(Duration.ofSeconds(waits[i]));
        }

        // 하루가 넘게 닿지 않아도 남아 있다
        for (int i = 0; i < 300; i++) {
            relay.forwardOnce();
            clock.plus(Duration.ofMinutes(5));
        }
        assertThat(store.count()).isEqualTo(2);
        assertThat(store.attempts(e1.id())).isEqualTo(305);
        assertThat(relay.dropped()).isZero();
        assertThat(hub.audits).isEmpty();

        hub.auditDown = false;
        assertThat(relay.forwardOnce()).isEqualTo(2);
        assertThat(ids(hub.audits)).containsExactly(e1.id(), e2.id());
        assertThat(store.count()).isZero();
    }

    @Test
    @DisplayName("hub 에 닿지 않으면 그 차례는 거기서 그만둔다 — 쌓인 묶음을 차례로 다 실패시키지 않는다. 손대지 않은 줄은 그대로 남는다")
    void hubDown_stopsTheTurn() {
        List<IssuerAuditEvent> written = new ArrayList<>();
        for (int i = 7; i >= 1; i--) written.add(write(i));          // 난 순서대로
        hub.auditDown = true;

        assertThat(relay.forwardOnce()).isZero();

        assertThat(hub.auditCalls).hasValue(1);                      // 첫 묶음(3개)만 보내 봤다
        assertThat(written.subList(0, 3)).allSatisfy(event -> assertThat(store.attempts(event.id())).isEqualTo(1));
        assertThat(written.subList(3, 7)).allSatisfy(event -> {
            assertThat(store.attempts(event.id())).isZero();
            assertThat(store.nextAttemptAt(event.id())).isEqualTo(T0);    // 집지도 않았다 — 다음 차례에 바로 집힌다
        });
        assertThat(store.count()).isEqualTo(7);
    }

    @Test
    @DisplayName("hub 가 묶음을 읽지 못하면(400) 하나씩 보내 읽지 못하는 줄만 버린다 — 나머지는 간다. 버린 수를 세고 ERROR 로 남긴다")
    void rejectedBatch_isSentOneByOne_onlyTheUnreadableIsDropped(CapturedOutput output) {
        IssuerAuditEvent e1 = write(3);
        IssuerAuditEvent bad = write(2);
        IssuerAuditEvent e3 = write(1);
        hub.unreadableAuditIds.add(bad.id());

        assertThat(relay.forwardOnce()).isEqualTo(2);

        assertThat(ids(hub.audits)).containsExactly(e1.id(), e3.id());
        assertThat(store.count()).isZero();                          // 읽지 못하는 줄도 남기지 않는다 — 몇 번을 보내도 같다
        assertThat(relay.dropped()).isEqualTo(1);
        assertThat(hub.auditCalls).hasValue(4);                      // 묶음 한 번 + 하나씩 세 번
        assertThat(output.getOut()).contains("hub 가 읽지 못하는 사건을 버린다").contains("action=OIDC_TOKEN_DENIED");
    }

    @Test
    @DisplayName("하나씩 보내는 도중에 hub 가 내려가면 거기서 멈춘다 — 보낸 것은 지우고, 못 보낸 것은 남는다(버리지 않는다). 돌아오면 이어서 간다")
    void hubGoesDownWhileSendingOneByOne() {
        HubStub flaky = new HubStub() {
            @Override
            public void recordAudit(List<IssuerAuditEvent> events) {
                if (auditCalls.get() == 2) auditDown = true;         // 세 번째 호출부터 내려가 있다
                super.recordAudit(events);
            }
        };
        IssuerAuditRelay sut = relay(store, flaky, 3);
        IssuerAuditEvent e1 = write(3);
        IssuerAuditEvent e2 = write(2);
        IssuerAuditEvent bad = write(1);
        flaky.unreadableAuditIds.add(bad.id());

        assertThat(sut.forwardOnce()).isEqualTo(1);                  // 묶음(400) → e1(받음) → e2(닿지 않음)

        assertThat(ids(flaky.audits)).containsExactly(e1.id());
        assertThat(store.ids()).containsExactlyInAnyOrder(e2.id(), bad.id());
        assertThat(store.attempts(e2.id())).isEqualTo(1);
        assertThat(store.attempts(bad.id())).isZero();               // 보내 보지 못했다 — 집힌 채로 임대가 끝나기를 기다린다
        assertThat(sut.dropped()).isZero();

        flaky.auditDown = false;
        flaky.auditCalls.set(100);
        clock.plus(Duration.ofSeconds(5));
        assertThat(sut.forwardOnce()).isEqualTo(1);
        assertThat(ids(flaky.audits)).containsExactly(e1.id(), e2.id());
        clock.plus(IssuerAuditRelay.LEASE);
        assertThat(sut.forwardOnce()).isZero();
        assertThat(store.count()).isZero();
        assertThat(sut.dropped()).isEqualTo(1);
    }

    @Test
    @DisplayName("뜻밖의 오류도 버리지 않는다 — hub 에 닿지 않은 것과 같이 미뤘다가 다시 보낸다")
    void unexpectedFailureIsRetriedNotDropped() {
        HubStub broken = new HubStub() {
            @Override
            public void recordAudit(List<IssuerAuditEvent> events) {
                if (auditCalls.getAndIncrement() == 0) throw new IllegalStateException("대역: 뜻밖의 오류");
                audits.addAll(events);
            }
        };
        IssuerAuditRelay sut = relay(store, broken, 3);
        IssuerAuditEvent e1 = write(1);

        assertThat(sut.forwardOnce()).isZero();
        assertThat(store.attempts(e1.id())).isEqualTo(1);
        assertThat(store.lastError(e1.id())).contains("IllegalStateException");
        assertThat(sut.dropped()).isZero();

        clock.plus(Duration.ofSeconds(5));
        assertThat(sut.forwardOnce()).isEqualTo(1);
        assertThat(store.count()).isZero();
    }

    @Test
    @DisplayName("보낸 뒤 지우기 전에 죽으면 같은 줄이 다시 간다(적어도 한 번) — 임대가 끝난 뒤에. hub 는 사건의 id 로 한 번만 적는다")
    void crashBetweenSendAndDelete_resendsAfterTheLease() {
        AtomicInteger deletes = new AtomicInteger();
        MemoryIssuerAuditStore crashing = new MemoryIssuerAuditStore() {
            @Override
            public synchronized void delete(List<String> ids) {
                if (deletes.getAndIncrement() == 0) throw new IllegalStateException("대역: 지우기 전에 죽었다");
                super.delete(ids);
            }
        };
        IssuerAuditRelay sut = relay(crashing, hub, 3);
        IssuerAuditEvent event = IssuerAuditEvent.ofClient(IssuerAuditEvent.TOKEN_DENIED, T0, "svc-a").failure("invalid_grant").build();
        crashing.insert(event, clock.instant());

        assertThatThrownBy(sut::forwardOnce).isInstanceOf(IllegalStateException.class);
        assertThat(ids(hub.audits)).containsExactly(event.id());
        assertThat(crashing.count()).isEqualTo(1);

        clock.plus(IssuerAuditRelay.LEASE.minusSeconds(1));
        assertThat(sut.forwardOnce()).isZero();                      // 아직 임대 중이다
        clock.plus(Duration.ofSeconds(1));
        assertThat(sut.forwardOnce()).isEqualTo(1);
        assertThat(ids(hub.audits)).containsExactly(event.id(), event.id());      // 같은 id 로 두 번 — hub 가 거른다
        assertThat(crashing.count()).isZero();
    }

    @Test
    @DisplayName("다른 인스턴스가 집은 줄은 건드리지 않는다 — 임대가 끝날 때까지")
    void rowsClaimedElsewhereAreLeftAlone() {
        IssuerAuditEvent e1 = write(3);
        IssuerAuditEvent e2 = write(2);
        IssuerAuditEvent e3 = write(1);
        assertThat(store.claim(clock.instant(), clock.instant().plus(IssuerAuditRelay.LEASE), 2)).hasSize(2);       // 다른 쪽이 둘을 집었다

        assertThat(relay.forwardOnce()).isEqualTo(1);
        assertThat(ids(hub.audits)).containsExactly(e3.id());
        assertThat(store.ids()).containsExactlyInAnyOrder(e1.id(), e2.id());
    }

    @Test
    @DisplayName("한 차례는 묶음 20개까지다 — 많이 쌓였어도 끝없이 돌지 않고, 다음 차례가 잇는다")
    void oneTurnIsBounded() {
        for (int i = 0; i < 3 * IssuerAuditRelay.MAX_ROUNDS + 5; i++) write(i);

        assertThat(relay.forwardOnce()).isEqualTo(3 * IssuerAuditRelay.MAX_ROUNDS);
        assertThat(store.count()).isEqualTo(5);
        assertThat(relay.forwardOnce()).isEqualTo(5);
        assertThat(store.count()).isZero();
        assertThat(Set.copyOf(ids(hub.audits))).hasSize(3 * IssuerAuditRelay.MAX_ROUNDS + 5);
    }

    @Test
    @DisplayName("한 묶음은 200개까지다(hub 가 한 번에 받는 수) — 설정이 더 커도 넘겨 보내지 않는다. 0 이하의 설정은 1 로 본다")
    void batchSizeIsBounded() {
        List<Integer> sizes = new ArrayList<>();
        HubStub counting = new HubStub() {
            @Override
            public void recordAudit(List<IssuerAuditEvent> events) {
                sizes.add(events.size());
                super.recordAudit(events);
            }
        };
        for (int i = 0; i < 250; i++) write(i);

        assertThat(relay(store, counting, 10_000).forwardOnce()).isEqualTo(250);
        assertThat(sizes).containsExactly(200, 50);

        sizes.clear();
        write(2);
        write(1);
        assertThat(relay(store, counting, 0).forwardOnce()).isEqualTo(2);
        assertThat(sizes).containsExactly(1, 1);
    }

    @Test
    @DisplayName("오래 쌓이면 ERROR 로 알린다 — 15분이 넘게 못 간 줄이 있을 때, 10분에 한 번만. 다 가고 나면 조용하다")
    void alarmsWhenEventsPileUp(CapturedOutput output) {
        write(1);
        hub.auditDown = true;
        String alarm = "사건이 hub 로 가지 못하고 쌓여 있다";

        relay.forwardOnce();
        clock.plus(Duration.ofMinutes(14));
        relay.forwardOnce();
        assertThat(output.getOut()).doesNotContain(alarm);

        clock.plus(Duration.ofMinutes(1));
        relay.forwardOnce();
        assertThat(count(output.getOut(), alarm)).isEqualTo(1);
        clock.plus(Duration.ofMinutes(9));
        relay.forwardOnce();
        assertThat(count(output.getOut(), alarm)).isEqualTo(1);
        clock.plus(Duration.ofMinutes(1));
        relay.forwardOnce();
        assertThat(count(output.getOut(), alarm)).isEqualTo(2);
        assertThat(output.getOut()).contains("쌓여 있다 — 1건");

        hub.auditDown = false;
        clock.plus(Duration.ofMinutes(10));
        assertThat(relay.forwardOnce()).isEqualTo(1);
        clock.plus(Duration.ofMinutes(10));
        relay.forwardOnce();
        assertThat(count(output.getOut(), alarm)).isEqualTo(2);
    }

    static int count(String text, String part) {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length())) n++;
        return n;
    }

    @Test
    @DisplayName("깨우는 쪽은 기다리지 않는다 — 전용 스레드 하나가 보낸다. 여러 번 깨워도 한 번에 하나만 돌고, 멈춘 뒤에는 돌지 않는다")
    void wakeHandsOverToOneWorkerThread() throws Exception {
        Set<String> threads = ConcurrentHashMap.newKeySet();
        AtomicInteger running = new AtomicInteger();
        AtomicInteger most = new AtomicInteger();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        HubStub slow = new HubStub() {
            @Override
            public void recordAudit(List<IssuerAuditEvent> events) {
                threads.add(Thread.currentThread().getName());
                most.accumulateAndGet(running.incrementAndGet(), Math::max);
                entered.countDown();
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    running.decrementAndGet();
                }
                super.recordAudit(events);
            }
        };
        IssuerAuditRelay sut = relay(store, slow, 1);
        write(2);
        write(1);

        long before = System.nanoTime();
        for (int i = 0; i < 10; i++) sut.wake();
        assertThat(Duration.ofNanos(System.nanoTime() - before)).isLessThan(Duration.ofSeconds(2));       // hub 가 답하기를 기다리지 않았다
        assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
        release.countDown();
        for (int i = 0; i < 200 && store.count() > 0; i++) Thread.sleep(25);

        assertThat(store.count()).isZero();
        assertThat(slow.audits).hasSize(2);
        assertThat(threads).containsExactly("issuer-audit-relay");
        assertThat(most).hasValue(1);

        sut.stop();
        write(1);
        sut.wake();                                                   // 멈춘 뒤의 깨우기는 던지지도 돌지도 않는다
        Thread.sleep(200);
        assertThat(store.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("다시 하는 간격 — 5초 · 15초 · 1분, 그 뒤로는 5분")
    void backoff() {
        assertThat(IssuerAuditRelay.backoff(1)).isEqualTo(Duration.ofSeconds(5));
        assertThat(IssuerAuditRelay.backoff(2)).isEqualTo(Duration.ofSeconds(15));
        assertThat(IssuerAuditRelay.backoff(3)).isEqualTo(Duration.ofMinutes(1));
        assertThat(IssuerAuditRelay.backoff(4)).isEqualTo(Duration.ofMinutes(5));
        assertThat(IssuerAuditRelay.backoff(1000)).isEqualTo(Duration.ofMinutes(5));
    }
}
