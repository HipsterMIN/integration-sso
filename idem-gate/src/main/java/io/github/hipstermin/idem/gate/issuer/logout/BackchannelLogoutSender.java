package io.github.hipstermin.idem.gate.issuer.logout;

import io.github.hipstermin.idem.gate.issuer.audit.IssuerAudit;
import io.github.hipstermin.idem.gate.issuer.audit.IssuerAuditEvent;
import io.github.hipstermin.idem.gate.issuer.hub.HubGateway;
import io.github.hipstermin.idem.gate.issuer.hub.HubUnavailableException;
import io.github.hipstermin.idem.gate.issuer.hub.OidcClient;
import io.github.hipstermin.idem.gate.issuer.logout.BackchannelLogoutStore.Delivery;
import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Back-Channel Logout 을 보낸다(2.0 PR-2.0-2e-2, {@code docs/oidc-issuer-design.md} §3.5) — 세션이 끝난 것을 그 세션으로 토큰을 받아 간
 * RP 에 알린다. 배달 표에서 한 줄씩 집어, 그 client 의 받을 주소({@code backchannelLogoutUri})를 hub 에 묻고, 로그아웃 토큰을 만들어 POST 한다.
 *
 * <ul>
 *   <li><b>전용 스레드 하나가 보낸다.</b> 세션 종료를 받은 요청도, 주기(스케줄러 스레드)도 깨우기만 한다 — 느린 RP 를 기다리지 않는다.</li>
 *   <li>RP 가 2xx 로 답하면 끝이다. 아니면 간격을 늘려 다시 한다(30초 → 2분 → 10분 → 그 뒤로 1시간마다). 줄이 생긴 지 정한 시간
 *       (기본 24시간)이 지나면 포기한다.</li>
 *   <li><b>연결조차 안 된 RP 에는 잠깐(30초) 다른 줄도 보내지 않는다.</b> 죽은 RP 하나의 줄이 쌓여 있어도 다른 RP 의 통지가 그 뒤에서
 *       기다리지 않는다.</li>
 *   <li>받을 주소가 없는 client 의 줄은 지운다. hub 에 닿지 않아 주소를 알 수 없으면 횟수를 세지 않고 곧 다시 한다.</li>
 *   <li>보낼 주소는 보내기 직전에 본다({@link OutboundTargetGuard}) — 내부 주소로 풀리는 이름에는 보내지 않는다.</li>
 * </ul>
 * 로그에는 {@code sid} 도 토큰도 찍지 않는다. 줄의 id(= 토큰의 {@code jti})와 client 만 찍는다.
 */
public class BackchannelLogoutSender {

    private static final Logger log = LoggerFactory.getLogger(BackchannelLogoutSender.class);

    /** 집은 줄을 쥐고 있는 시간 — 보내는 데 걸릴 수 있는 시간(이름 풀이 · 연결 · 응답)보다 넉넉하게. */
    static final Duration LEASE = Duration.ofMinutes(2);
    /** hub 에 닿지 않아 보낼 곳을 모를 때 다시 하는 간격. RP 탓이 아니므로 횟수를 세지 않는다. */
    static final Duration HUB_RETRY = Duration.ofSeconds(30);
    /** 연결조차 안 된 RP 에 다른 줄을 보내지 않는 시간. */
    static final Duration PAUSE = Duration.ofSeconds(30);

    private final BackchannelLogoutStore store;
    private final HubGateway hub;
    private final LogoutTokenFactory tokens;
    private final OutboundTargetGuard guard;
    private final LogoutTokenPoster poster;
    private final Clock clock;
    private final Duration giveUpAfter;
    private final Duration retention;
    private final int batchSize;
    private final IssuerAudit audit;

    /** client → 이때까지는 보내지 않는다(방금 닿지 못했다). 인스턴스마다 따로 안다 — 맞추지 않아도 된다. */
    private final Map<String, Instant> paused = new ConcurrentHashMap<>();

    /** 도는 것 하나, 기다리는 것 하나면 충분하다 — 기다리는 차례가 그 뒤에 들어온 줄까지 본다. 그보다 많이 깨우면 버린다. */
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(1), task -> {
        Thread thread = new Thread(task, "backchannel-logout-sender");
        thread.setDaemon(true);
        return thread;
    }, new ThreadPoolExecutor.DiscardPolicy());

    public BackchannelLogoutSender(BackchannelLogoutStore store, HubGateway hub, LogoutTokenFactory tokens, OutboundTargetGuard guard,
                                   LogoutTokenPoster poster, Clock clock, Duration giveUpAfter, Duration retention, int batchSize) {
        this(store, hub, tokens, guard, poster, clock, giveUpAfter, retention, batchSize, IssuerAudit.NONE);
    }

    public BackchannelLogoutSender(BackchannelLogoutStore store, HubGateway hub, LogoutTokenFactory tokens, OutboundTargetGuard guard,
                                   LogoutTokenPoster poster, Clock clock, Duration giveUpAfter, Duration retention, int batchSize,
                                   IssuerAudit audit) {
        this.audit = audit;
        this.store = store;
        this.hub = hub;
        this.tokens = tokens;
        this.guard = guard;
        this.poster = poster;
        this.clock = clock;
        this.giveUpAfter = giveUpAfter;
        this.retention = retention;
        this.batchSize = batchSize;
    }

    /** 주기 — 다시 할 때가 된 줄을 보내게 한다. 스케줄러 스레드에서는 깨우기만 한다. */
    @Scheduled(fixedDelayString = "${idem.gate.issuer.backchannel-logout.interval:5s}",
            initialDelayString = "${idem.gate.issuer.backchannel-logout.interval:5s}")
    public void tick() {
        wake();
    }

    /** 전용 스레드가 한 번 돌게 한다 — 부른 쪽은 기다리지 않는다. */
    public void wake() {
        worker.execute(this::run);
    }

    private void run() {
        try {
            sendOnce();
        } catch (RuntimeException e) {
            log.warn("Back-Channel Logout: 이번 차례 실패(다음 주기에 다시) — {}", e.getMessage());
        }
    }

    /** 끝난 줄(보냈거나 포기한 줄)을 보관 기간 뒤에 지운다. DB 만 건드린다. */
    @Scheduled(fixedDelayString = "${idem.gate.issuer.backchannel-logout.cleanup-interval:1h}",
            initialDelayString = "${idem.gate.issuer.backchannel-logout.cleanup-interval:1h}")
    public void cleanup() {
        int purged = store.purge(clock.instant().minus(retention));
        if (purged > 0) log.info("Back-Channel Logout: 끝난 배달 {}건을 지웠다", purged);
    }

    public void stop() {
        worker.shutdownNow();
    }

    /** 때가 된 줄을 하나씩 집어 보낸다. @return 이번에 집은 줄 수(한 번에 {@code batch-size} 까지) */
    int sendOnce() {
        int handled = 0;
        while (handled < batchSize) {
            Instant now = clock.instant();
            Delivery delivery = store.claim(now, now.plus(LEASE));
            if (delivery == null) break;
            handle(delivery, now);
            handled++;
        }
        return handled;
    }

    private void handle(Delivery d, Instant now) {
        Instant pausedUntil = paused.get(d.clientId());
        if (pausedUntil != null) {
            if (now.isBefore(pausedUntil)) {
                postpone(d, pausedUntil, "방금 그 RP 에 닿지 못했다 — 잠시 뒤 다시", now);
                return;
            }
            paused.remove(d.clientId());
        }
        Optional<OidcClient> client;
        try {
            client = hub.findClient(d.clientId());
        } catch (HubUnavailableException e) {
            postpone(d, now.plus(HUB_RETRY), "hub 에 닿지 않아 보낼 곳을 알 수 없다", now);
            return;
        }
        String target = client.filter(OidcClient::active).map(OidcClient::backchannelLogoutUri).orElse(null);
        if (target == null || target.isBlank()) {
            store.drop(d.id());          // 받을 주소가 없는 client(또는 없어진 client) — 알릴 일이 없다
            return;
        }
        URI uri;
        try {
            uri = URI.create(target.trim());
        } catch (IllegalArgumentException e) {
            notSent(d, "받을 주소를 읽을 수 없다", false, now);
            return;
        }
        String refusal = guard.refusal(uri);
        if (refusal != null) {
            notSent(d, refusal, false, clock.instant());
            return;
        }
        int status;
        try {
            status = poster.post(uri, tokens.mint(d));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();          // 내려가는 중이다 — 임대가 끝나면 다른 쪽이 집는다
            return;
        } catch (IOException | RuntimeException e) {
            notSent(d, e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage()), true, clock.instant());
            return;
        }
        Instant done = clock.instant();
        if (status >= 200 && status < 300) {
            store.delivered(d.id(), d.attempts() + 1, done);
            log.info("Back-Channel Logout: RP 에 알렸다 (client={}, {}번째, jti={})", d.clientId(), d.attempts() + 1, d.id());
            audit.record(IssuerAuditEvent.ofSystem(IssuerAuditEvent.BACKCHANNEL_LOGOUT, done, d.clientId()).session(d.sid())
                    .with("attempts", d.attempts() + 1).with("jti", d.id()).build());
        } else {
            notSent(d, "RP 응답 " + status, false, done);
        }
    }

    /** 보내 보지 않고 미룬다 — 횟수를 세지 않는다. 그래도 줄이 정한 시간을 넘겼으면 포기한다. */
    private void postpone(Delivery d, Instant until, String why, Instant now) {
        if (tooOld(d, now)) {
            giveUp(d, d.attempts(), why, now);
            return;
        }
        store.retry(d.id(), d.attempts(), until, why, now);
    }

    /** 이번 시도는 안 됐다 — 간격을 늘려 다시 한다. @param unreachable 연결조차 안 됐다(그 RP 에는 잠깐 보내지 않는다) */
    private void notSent(Delivery d, String error, boolean unreachable, Instant now) {
        int attempts = d.attempts() + 1;
        if (unreachable) paused.put(d.clientId(), now.plus(PAUSE));
        if (tooOld(d, now)) {
            giveUp(d, attempts, error, now);
            return;
        }
        Duration wait = backoff(attempts);
        store.retry(d.id(), attempts, now.plus(wait), error, now);
        log.warn("Back-Channel Logout: RP 에 알리지 못했다 — {}초 뒤 다시 (client={}, {}번째, jti={}, 까닭={})", wait.toSeconds(), d.clientId(), attempts,
                d.id(), BackchannelLogoutStore.cut(error));
    }

    private void giveUp(Delivery d, int attempts, String error, Instant now) {
        store.failed(d.id(), attempts, error, now);
        log.error("Back-Channel Logout: RP 에 알리지 못하고 포기한다 — 그 RP 의 세션은 스스로 끝날 때까지 남는다 (client={}, {}번 보냈다, jti={}, 까닭={})",
                d.clientId(), attempts, d.id(), BackchannelLogoutStore.cut(error));
        audit.record(IssuerAuditEvent.ofSystem(IssuerAuditEvent.BACKCHANNEL_LOGOUT, now, d.clientId()).session(d.sid())
                .failure(BackchannelLogoutStore.cut(error)).with("attempts", attempts).with("jti", d.id()).build());
    }

    private boolean tooOld(Delivery d, Instant now) {
        return !now.isBefore(d.createdAt().plus(giveUpAfter));
    }

    /** n 번째 시도가 실패한 뒤 기다리는 시간. */
    static Duration backoff(int attempts) {
        return switch (attempts) {
            case 1 -> Duration.ofSeconds(30);
            case 2 -> Duration.ofMinutes(2);
            case 3 -> Duration.ofMinutes(10);
            default -> Duration.ofHours(1);
        };
    }
}
