package io.github.hipstermin.idem.gate.issuer.audit;

import io.github.hipstermin.idem.gate.issuer.audit.IssuerAuditStore.Pending;
import io.github.hipstermin.idem.gate.issuer.hub.AuditRejectedException;
import io.github.hipstermin.idem.gate.issuer.hub.HubGateway;
import io.github.hipstermin.idem.gate.issuer.hub.HubUnavailableException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 줄에 적힌 사건을 hub 의 감사로 넘긴다(2.0 PR-2.0-2e-4a, {@code docs/oidc-issuer-design.md} §7).
 *
 * <ul>
 *   <li>전용 스레드 하나가 묶음으로 집어 hub 의 내부 API 로 보낸다. hub 가 받았다고 답한 줄만 지운다.</li>
 *   <li>hub 에 닿지 않으면 간격을 늘려 다시 한다(5초 → 15초 → 1분 → 5분). <b>포기하지 않는다</b> — 감사는 늦을 수 있어도 빠지면 안 된다.
 *       오래 쌓이면 ERROR 로 알린다.</li>
 *   <li>hub 가 묶음을 읽지 못하면(400) 하나씩 보내 읽지 못하는 줄만 버린다 — 한 줄이 나머지를 막지 않는다.</li>
 *   <li>같은 줄이 두 번 갈 수 있다(보낸 뒤 지우기 전에 죽으면). hub 가 사건의 id 로 한 번만 적는다.</li>
 * </ul>
 */
public class IssuerAuditRelay {

    private static final Logger log = LoggerFactory.getLogger(IssuerAuditRelay.class);

    /** 집은 묶음을 쥐고 있는 시간 — hub 를 부르는 데 걸릴 수 있는 시간보다 넉넉하게. */
    static final Duration LEASE = Duration.ofMinutes(1);
    /** 한 묶음의 상한 — hub 가 한 번에 받는 수다. 넘겨 보내면 hub 가 묶음을 통째로 받지 않는다. */
    static final int MAX_BATCH = 200;
    /** 한 차례에 보내는 묶음의 상한 — 많이 쌓였어도 한 차례가 끝없이 돌지 않는다. */
    static final int MAX_ROUNDS = 20;
    /** 쌓였다는 ERROR 를 다시 내는 간격. */
    static final Duration ALARM_EVERY = Duration.ofMinutes(10);

    private final IssuerAuditStore store;
    private final HubGateway hub;
    private final Clock clock;
    private final int batchSize;
    private final Duration alarmAfter;
    private final AtomicLong dropped = new AtomicLong();
    private volatile Instant lastAlarm;

    /** 도는 것 하나, 기다리는 것 하나면 충분하다. 그보다 많이 깨우면 버린다. */
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(1), task -> {
        Thread thread = new Thread(task, "issuer-audit-relay");
        thread.setDaemon(true);
        return thread;
    }, new ThreadPoolExecutor.DiscardPolicy());

    public IssuerAuditRelay(IssuerAuditStore store, HubGateway hub, Clock clock, int batchSize, Duration alarmAfter) {
        this.store = store;
        this.hub = hub;
        this.clock = clock;
        this.batchSize = Math.max(1, Math.min(batchSize, MAX_BATCH));
        this.alarmAfter = alarmAfter;
    }

    /** 주기 — 스케줄러 스레드에서는 깨우기만 한다. */
    @Scheduled(fixedDelayString = "${idem.gate.issuer.audit.interval:5s}", initialDelayString = "${idem.gate.issuer.audit.interval:5s}")
    public void tick() {
        wake();
    }

    /** 전용 스레드가 한 번 돌게 한다 — 부른 쪽은 기다리지 않는다. */
    public void wake() {
        worker.execute(this::run);
    }

    private void run() {
        try {
            forwardOnce();
        } catch (RuntimeException e) {
            log.warn("감사 전달: 이번 차례 실패(다음 주기에 다시) — {}", e.getMessage());
        }
    }

    public void stop() {
        worker.shutdownNow();
    }

    /**
     * 때가 된 줄을 hub 로 넘긴다.
     *
     * @return 이번 차례에 hub 가 받은 사건의 수
     */
    int forwardOnce() {
        int forwarded = 0;
        for (int round = 0; round < MAX_ROUNDS; round++) {
            Instant now = clock.instant();
            List<Pending> batch = store.claim(now, now.plus(LEASE), batchSize);
            if (batch.isEmpty()) break;
            Sent sent = send(batch);
            forwarded += sent.accepted();
            if (sent.hubDown() || batch.size() < batchSize) break;      // hub 가 받지 않으면 이번 차례는 그만
        }
        watch();
        return forwarded;
    }

    /**
     * 묶음 하나를 보낸 결과.
     *
     * @param accepted hub 가 받은 수
     * @param hubDown  hub 에 닿지 않았다(남은 줄은 미뤄 뒀다)
     */
    private record Sent(int accepted, boolean hubDown) {
    }

    private Sent send(List<Pending> batch) {
        List<IssuerAuditEvent> events = batch.stream().map(Pending::event).toList();
        List<String> ids = events.stream().map(IssuerAuditEvent::id).toList();
        try {
            hub.recordAudit(events);
        } catch (AuditRejectedException e) {
            if (batch.size() == 1) {
                // 이 줄은 몇 번을 보내도 같다 — 버리고 남긴다. 사건 이름과 client 만 찍는다
                store.delete(ids);
                dropped.incrementAndGet();
                IssuerAuditEvent event = events.get(0);
                log.error("감사 전달: hub 가 읽지 못하는 사건을 버린다 — hub 의 감사에 남지 않는다 (action={}, client={}, 난 시각={})", event.action(),
                        event.clientId(), event.occurredAt());
                return new Sent(0, false);
            }
            // 어느 줄 때문인지 모른다 — 하나씩 보낸다
            int accepted = 0;
            for (Pending one : batch) {
                Sent single = send(List.of(one));
                accepted += single.accepted();
                if (single.hubDown()) return new Sent(accepted, true);       // 못 보낸 나머지는 임대가 끝난 뒤 다시 집힌다
            }
            return new Sent(accepted, false);
        } catch (RuntimeException e) {
            // hub 에 닿지 않았다(HubUnavailableException) — 또는 뜻밖의 오류. 어느 쪽이든 버리지 않고 미룬다
            int attempts = batch.stream().mapToInt(Pending::attempts).max().orElse(0) + 1;
            Duration wait = backoff(attempts);
            String why = e instanceof HubUnavailableException ? e.getMessage() : e.getClass().getSimpleName() + ": " + e.getMessage();
            store.retry(ids, clock.instant().plus(wait), why);
            log.warn("감사 전달: hub 가 받지 않는다 — {}초 뒤 다시 ({}건, {}번째, 까닭={})", wait.toSeconds(), ids.size(), attempts, why);
            return new Sent(0, true);
        }
        // hub 가 받았다 — 지운다. 지우지 못하고 죽으면 임대가 끝난 뒤 다시 가고, hub 가 id 로 한 번만 적는다
        store.delete(ids);
        return new Sent(events.size(), false);
    }

    /** 오래 쌓였으면 알린다 — 감사가 hub 에 닿지 않고 있다는 뜻이다. */
    private void watch() {
        Instant oldest = store.oldest();
        Instant now = clock.instant();
        if (oldest == null || now.isBefore(oldest.plus(alarmAfter))) return;
        if (lastAlarm != null && now.isBefore(lastAlarm.plus(ALARM_EVERY))) return;
        lastAlarm = now;
        log.error("감사 전달: 사건이 hub 로 가지 못하고 쌓여 있다 — {}건, 가장 오래된 것은 {}분 전 (hub 가 돌아오면 이어서 보낸다)", store.count(),
                Duration.between(oldest, now).toMinutes());
    }

    /** hub 가 읽지 못해 버린 사건의 수(기동 뒤). */
    public long dropped() {
        return dropped.get();
    }

    /** n 번째 시도가 실패한 뒤 기다리는 시간. */
    static Duration backoff(int attempts) {
        return switch (attempts) {
            case 1 -> Duration.ofSeconds(5);
            case 2 -> Duration.ofSeconds(15);
            case 3 -> Duration.ofMinutes(1);
            default -> Duration.ofMinutes(5);
        };
    }
}
