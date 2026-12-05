package io.github.hipstermin.idem.hub.oidc.session;

import io.github.hipstermin.idem.hub.audit.AuditLogPublisher;
import jakarta.annotation.PreDestroy;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 세션 종료를 gate 에 전하는 릴레이(2.0 PR-2.0-2e-1).
 *
 * <ul>
 *   <li>큐({@code idem_hub.oidc_session_end})에서 때가 된 줄을 하나씩 집어({@code FOR UPDATE SKIP LOCKED} — 인스턴스가 여럿이어도
 *       한 줄은 한 곳만) gate 를 부른다. 줄마다 트랜잭션이 하나다 — gate 를 부르는 동안 잠그는 것은 그 줄뿐이고, 그 시간은 호출 하나의
 *       제한 시간을 넘지 않는다. 성공하면 줄을 지운다 — 큐는 배달 수단이고 기록은 로그와 감사다.</li>
 *   <li>실패하면 간격을 늘려 다시 한다(10초 · 2^n). 정한 횟수를 넘기면 포기하고(FAILED) 감사에 남긴다. 그때도 토큰은 다음 재판정에서
 *       끝난다(세션이 없다) — 남는 것은 "RP 에 로그아웃을 알리지 못했다" 이다.</li>
 *   <li>줄을 넣은 쪽이 {@link #wake()} 로 깨우면 주기를 기다리지 않고 바로 한 번 돈다. 넣은 스레드에서 gate 를 부르지는 않는다.</li>
 *   <li><b>gate 를 부르는 일은 전용 스레드 하나가 한다.</b> hub 의 주기 작업(웹훅 · 아웃박스 · 감사 재생 …)은 스케줄러 스레드 하나를
 *       같이 쓴다 — 거기서 gate 를 기다리면 gate 가 멈춘 동안 그 작업들이 전부 밀린다. 주기({@link #tick()})도 깨우기만 한다.</li>
 * </ul>
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "idem.hub.oidc.session-end.enabled", havingValue = "true", matchIfMissing = true)
public class OidcSessionEndRelay {

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactions;
    private final GateSessionEndClient gate;
    private final AuditLogPublisher auditLogPublisher;

    /**
     * 도는 것 하나, 기다리는 것 하나면 충분하다 — 기다리는 차례는 그 뒤에 들어온 줄까지 본다. 그보다 많이 깨우면 버린다
     * (로그아웃이 몰려도 쌓이지 않는다).
     */
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(1), task -> {
        Thread thread = new Thread(task, "oidc-session-end-relay");
        thread.setDaemon(true);
        return thread;
    }, new ThreadPoolExecutor.DiscardPolicy());

    /** 한 주기에 처리하는 줄의 상한 */
    @Value("${idem.hub.oidc.session-end.batch-size:50}")
    private int batchSize = 50;

    @Value("${idem.hub.oidc.session-end.backoff-base-seconds:10}")
    private int backoffBaseSeconds = 10;

    /** 이만큼 해 보고 포기한다 — 기본 10번이면 마지막 시도는 처음에서 세 시간쯤 뒤다 */
    @Value("${idem.hub.oidc.session-end.max-attempts:10}")
    private int maxAttempts = 10;

    public OidcSessionEndRelay(JdbcTemplate jdbcTemplate, TransactionTemplate transactions, GateSessionEndClient gate,
                               AuditLogPublisher auditLogPublisher) {
        this.jdbcTemplate = jdbcTemplate;
        this.transactions = transactions;
        this.gate = gate;
        this.auditLogPublisher = auditLogPublisher;
    }

    /** 주기 — 때가 된 줄(다시 할 줄 · 깨우지 못한 줄)을 보내게 한다. 스케줄러 스레드에서는 깨우기만 한다. */
    @Scheduled(fixedDelayString = "${idem.hub.oidc.session-end.interval-ms:5000}", initialDelayString = "${idem.hub.oidc.session-end.initial-delay-ms:20000}")
    public void tick() {
        wake();
    }

    /** 전용 스레드가 한 번 돌게 한다 — 부른 쪽은 기다리지 않는다. 방금 넣은 줄을 주기를 기다리지 않고 보낼 때도 이것을 부른다. */
    public void wake() {
        worker.execute(this::relay);
    }

    private void relay() {
        try {
            int n = relayOnce();
            if (n > 0) log.info("[OidcSessionEnd] {}건 처리", n);
        } catch (Exception e) {
            log.warn("[OidcSessionEnd] 이번 차례 실패(다음 주기에 다시): {}", e.getMessage());
        }
    }

    @PreDestroy
    void stop() {
        worker.shutdownNow();
    }

    /** @return 이번에 처리한 줄의 수({@code batch-size} 까지) */
    public int relayOnce() {
        int handled = 0;
        while (handled < batchSize && Boolean.TRUE.equals(transactions.execute(status -> attemptNext()))) handled++;
        return handled;
    }

    /** 때가 된 줄 하나를 잠그고 보낸다. @return 그런 줄이 있었는가 */
    private boolean attemptNext() {
        List<Map<String, Object>> due = jdbcTemplate.queryForList("""
                SELECT id, sid, qim_user_id, reason, correlation_id, attempts
                FROM idem_hub.oidc_session_end
                WHERE status = 'PENDING' AND next_attempt_at <= NOW()
                ORDER BY next_attempt_at
                LIMIT 1
                FOR UPDATE SKIP LOCKED
                """);
        if (due.isEmpty()) return false;
        attempt(due.get(0));
        return true;
    }

    private void attempt(Map<String, Object> row) {
        String id = (String) row.get("id");
        String reason = (String) row.get("reason");
        int attempts = ((Number) row.get("attempts")).intValue() + 1;
        GateSessionEndClient.Result result = gate.notifyEnded((String) row.get("sid"), reason);
        if (result.success()) {
            jdbcTemplate.update("DELETE FROM idem_hub.oidc_session_end WHERE id = ?", id);
            log.info("[OidcSessionEnd] gate 에 알렸다({}번째 시도): reason={} id={}", attempts, reason, id);
            return;
        }
        String error = OidcSessionEndQueue.truncate(result.error(), 1000);
        if (attempts >= maxAttempts) {
            jdbcTemplate.update("UPDATE idem_hub.oidc_session_end SET status = 'FAILED', attempts = ?, last_error = ?, updated_at = NOW() WHERE id = ?",
                    attempts, error, id);
            log.error("[OidcSessionEnd] gate 에 알리지 못하고 포기한다({}번) — 토큰은 재판정에서 끝나지만 RP 는 통지를 받지 못한다: reason={} id={} err={}",
                    attempts, reason, id, error);
            auditLogPublisher.publish(AuditLogPublisher.AuditEntry.builder()
                    .eventCategory("SESSION").eventAction("OIDC_SESSION_END_FAILED")
                    .actorType("SYSTEM").actorId("idem-hub")
                    .resourceType("FE_SESSION").resourceId(id)
                    .correlationId((String) row.get("correlation_id"))
                    .metadata(Map.of("qimUserId", String.valueOf(row.get("qim_user_id")), "reason", String.valueOf(reason), "attempts", attempts,
                            "lastError", error != null ? error : ""))
                    .build());
            return;
        }
        long delay = (long) backoffBaseSeconds << attempts;       // 10초 · 2^n
        jdbcTemplate.update("""
                UPDATE idem_hub.oidc_session_end
                SET attempts = ?, next_attempt_at = NOW() + (? * INTERVAL '1 second'), last_error = ?, updated_at = NOW() WHERE id = ?
                """, attempts, delay, error, id);
        log.warn("[OidcSessionEnd] gate 에 알리지 못했다({}/{}) — {}초 뒤 다시: reason={} id={} err={}", attempts, maxAttempts, delay, reason, id, error);
    }
}
