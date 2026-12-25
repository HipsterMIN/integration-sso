package io.github.hipstermin.idem.gate.issuer.logout;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.hipstermin.idem.gate.issuer.HubStub;
import io.github.hipstermin.idem.gate.issuer.audit.IssuerAuditEvent;
import io.github.hipstermin.idem.gate.issuer.audit.RecordingIssuerAudit;
import io.github.hipstermin.idem.gate.issuer.authorization.SessionClient;
import io.github.hipstermin.idem.gate.issuer.hub.OidcClient;
import io.github.hipstermin.idem.gate.issuer.key.IssuerKeyTestSupport;
import io.github.hipstermin.idem.gate.issuer.logout.LogoutTestSupport.MutableClock;
import io.github.hipstermin.idem.gate.issuer.logout.MemoryBackchannelLogoutStore.Row;
import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Back-Channel Logout 을 보낸다 — RP 가 받을 때까지 간격을 늘려 다시, 죽은 RP 가 다른 RP 를 막지 않게, 보낼 곳이 없으면 보내지 않는다")
class BackchannelLogoutSenderTest {

    static final Instant T0 = Instant.parse("2026-12-05T10:00:00Z");
    static final String RP_A = "https://rp-a.agency.example/oidc/backchannel-logout";
    static final String RP_C = "https://rp-c.agency.example/logout";

    /** RP 노릇 — 받은 요청을 적고, 주소마다 정해 둔 답(상태 코드 또는 예외)을 차례로 준다. 정해 둔 것이 없으면 200. */
    static final class FakeRp implements LogoutTokenPoster {
        record Call(URI uri, String token) { }

        final List<Call> calls = new ArrayList<>();
        final Map<String, Deque<Object>> answers = new HashMap<>();
        final Map<String, Object> always = new HashMap<>();

        void answer(String uri, Object... inOrder) {
            answers.computeIfAbsent(uri, k -> new ArrayDeque<>()).addAll(List.of(inOrder));
        }

        @Override
        public synchronized int post(URI uri, String logoutToken) throws IOException {
            calls.add(new Call(uri, logoutToken));
            Deque<Object> queue = answers.get(uri.toString());
            Object answer = queue != null && !queue.isEmpty() ? queue.poll() : always.getOrDefault(uri.toString(), 200);
            if (answer instanceof IOException e) throw e;
            if (answer instanceof RuntimeException e) throw e;
            return (Integer) answer;
        }

        List<Call> to(String uri) {
            return calls.stream().filter(c -> c.uri().toString().equals(uri)).toList();
        }
    }

    final MemoryBackchannelLogoutStore store = new MemoryBackchannelLogoutStore();
    final HubStub hub = new HubStub();
    final FakeRp rp = new FakeRp();
    final MutableClock clock = new MutableClock(T0);
    final BackchannelLogoutQueue queue = new BackchannelLogoutQueue(store, clock);
    final Map<String, String> dns = new HashMap<>();
    final RecordingIssuerAudit audit = new RecordingIssuerAudit();
    BackchannelLogoutSender sut;

    @BeforeEach
    void setUp() {
        hub.clients.put("svc-a", client("svc-a", true, RP_A));
        hub.clients.put("svc-b", client("svc-b", true, null));               // 세션 종료를 받지 않는 client
        hub.clients.put("svc-c", client("svc-c", true, RP_C));
        sut = sender(50);
    }

    @AfterEach
    void tearDown() {
        sut.stop();
    }

    static OidcClient client(String id, boolean active, String backchannelLogoutUri) {
        return new OidcClient(id, active, List.of(), Set.of("https://" + id + ".example/cb"), OidcClient.BASIC, backchannelLogoutUri);
    }

    BackchannelLogoutSender sender(int batchSize) {
        LogoutTokenFactory tokens = new LogoutTokenFactory(IssuerKeyTestSupport.newEncoder(), "https://gate.example.org", Duration.ofMinutes(2), clock);
        OutboundTargetGuard guard = new OutboundTargetGuard(false, host -> {
            String ip = dns.getOrDefault(host, "203.0.113.10");
            if (ip.isEmpty()) throw new java.net.UnknownHostException(host);        // 빈 값 = 풀리지 않는 이름
            return new InetAddress[] {InetAddress.getByName(ip)};
        });
        return new BackchannelLogoutSender(store, hub, tokens, guard, rp, clock, Duration.ofHours(24), Duration.ofDays(7), batchSize, audit);
    }

    Row row(String sid, String clientId) {
        return store.rows().stream().filter(r -> r.sid.equals(sid) && r.clientId.equals(clientId)).findFirst().orElse(null);
    }

    void ended(String sid, String... clientIds) {
        List<SessionClient> clients = new ArrayList<>();
        for (String id : clientIds) clients.add(new SessionClient(id, "pairwise-kim-" + id));
        queue.enqueue(sid, clients);
    }

    @Test
    @DisplayName("세션이 끝났다 → 받을 주소가 있는 RP 마다 로그아웃 토큰이 간다. 토큰은 그 RP 의 것이다(aud · sub · sid). 보낸 줄은 남는다")
    void tellsEachRpThatHasAnAddress() {
        ended("sid-1", "svc-a", "svc-b", "svc-c");

        assertThat(sut.sendOnce()).isEqualTo(3);

        assertThat(rp.calls).hasSize(2);
        Map<String, Object> toA = LogoutTestSupport.claims(rp.to(RP_A).get(0).token());
        Map<String, Object> toC = LogoutTestSupport.claims(rp.to(RP_C).get(0).token());
        assertThat(toA).containsEntry("aud", List.of("svc-a")).containsEntry("sub", "pairwise-kim-svc-a").containsEntry("sid", "sid-1")
                .containsEntry("jti", row("sid-1", "svc-a").id);
        assertThat(toC).containsEntry("aud", List.of("svc-c")).containsEntry("sub", "pairwise-kim-svc-c").containsEntry("sid", "sid-1");
        assertThat(row("sid-1", "svc-a").status).isEqualTo("DELIVERED");
        assertThat(row("sid-1", "svc-a").attempts).isEqualTo(1);
        // 받을 주소가 없는 client 의 줄은 남기지 않는다
        assertThat(row("sid-1", "svc-b")).isNull();
        // 더 보낼 것이 없다
        assertThat(sut.sendOnce()).isZero();
        assertThat(rp.calls).hasSize(2);
    }

    @Test
    @DisplayName("RP 가 2xx 로 답해야 끝난다 — 200 · 204 는 받은 것, 302(따라가지 않는다) · 400 · 500 은 아니다")
    void onlyTwoHundredsCount() {
        int[] statuses = {200, 204, 302, 400, 500};
        for (int i = 0; i < statuses.length; i++) {
            String uri = "https://rp-" + i + ".agency.example/logout";
            hub.clients.put("svc-" + i, client("svc-" + i, true, uri));
            rp.answer(uri, statuses[i]);
            ended("sid-x", "svc-" + i);
        }

        sut.sendOnce();

        assertThat(row("sid-x", "svc-0").status).isEqualTo("DELIVERED");
        assertThat(row("sid-x", "svc-1").status).isEqualTo("DELIVERED");
        for (int i = 2; i < statuses.length; i++) {
            assertThat(row("sid-x", "svc-" + i).status).as("status %d", statuses[i]).isEqualTo("PENDING");
            assertThat(row("sid-x", "svc-" + i).lastError).isEqualTo("RP 응답 " + statuses[i]);
        }
    }

    @Test
    @DisplayName("안 되면 간격을 늘려 다시 한다 — 30초 → 2분 → 10분 → 1시간. 때가 되기 전에는 보내지 않는다. 다시 보내는 토큰은 jti 가 같고 시각이 새것이다")
    void retriesWithGrowingIntervals() {
        rp.answer(RP_A, 503, 503, 503, 503, 200);
        ended("sid-1", "svc-a");

        long[] waits = {30, 120, 600, 3600};
        for (int attempt = 1; attempt <= 4; attempt++) {
            assertThat(sut.sendOnce()).as("%d번째", attempt).isEqualTo(1);
            Row row = row("sid-1", "svc-a");
            assertThat(row.status).isEqualTo("PENDING");
            assertThat(row.attempts).isEqualTo(attempt);
            assertThat(row.nextAttemptAt).isEqualTo(clock.instant().plusSeconds(waits[attempt - 1]));
            assertThat(row.lastError).isEqualTo("RP 응답 503");
            // 때가 되기 1초 전에는 집히지 않는다
            clock.advance(Duration.ofSeconds(waits[attempt - 1] - 1));
            assertThat(sut.sendOnce()).isZero();
            clock.advance(Duration.ofSeconds(1));
        }
        assertThat(sut.sendOnce()).isEqualTo(1);

        assertThat(row("sid-1", "svc-a").status).isEqualTo("DELIVERED");
        assertThat(row("sid-1", "svc-a").attempts).isEqualTo(5);
        assertThat(row("sid-1", "svc-a").lastError).isNull();
        List<FakeRp.Call> sent = rp.to(RP_A);
        assertThat(sent).hasSize(5);
        assertThat(sent.stream().map(c -> LogoutTestSupport.claims(c.token()).get("jti")).distinct()).hasSize(1);
        assertThat(sent.stream().map(c -> LogoutTestSupport.claims(c.token()).get("iat")).distinct()).hasSize(5);
        Map<String, Object> last = LogoutTestSupport.claims(sent.get(4).token());
        assertThat(last).containsEntry("iat", (int) clock.instant().getEpochSecond()).containsEntry("exp", (int) clock.instant().getEpochSecond() + 120);
    }

    @Test
    @DisplayName("줄이 생긴 지 24시간이 지나도록 못 보냈으면 포기한다 — 포기한 줄은 다시 보내지 않고 남는다")
    void givesUpAfterTheDeadline() {
        rp.always.put(RP_A, 500);
        ended("sid-1", "svc-a");

        int sends = 0;
        for (int i = 0; i < 100 && row("sid-1", "svc-a").status.equals("PENDING"); i++) {
            sends += sut.sendOnce();
            clock.advance(Duration.ofMinutes(30));
        }

        Row row = row("sid-1", "svc-a");
        assertThat(row.status).isEqualTo("FAILED");
        assertThat(row.lastError).isEqualTo("RP 응답 500");
        // 30초 · 2분 · 10분 뒤, 그다음은 1시간마다 — 24시간 동안 스물일곱 번쯤
        assertThat(row.attempts).isEqualTo(sends).isBetween(24, 28);
        assertThat(rp.to(RP_A)).hasSize(sends);
        clock.advance(Duration.ofHours(5));
        assertThat(sut.sendOnce()).isZero();
        // 같은 세션 종료가 다시 와도 새 줄은 없다
        ended("sid-1", "svc-a");
        assertThat(store.rows()).hasSize(1);
    }

    @Test
    @DisplayName("배달의 결과는 감사에 남는다 — 알린 것(몇 번째에)과 포기한 것(까닭과 함께). 다시 해 보는 동안의 실패와, 보낼 곳이 없어 지운 줄은 적지 않는다. "
            + "로그아웃 토큰은 적지 않는다")
    void deliveryResultsAreAudited() {
        rp.always.put(RP_C, 500);
        ended("sid-1", "svc-a", "svc-b", "svc-c");

        sut.sendOnce();

        // svc-a 는 갔고, svc-c 는 다시 해 볼 것이고, svc-b 는 보낼 곳이 없다 — 지금은 한 줄이다
        assertThat(audit.events).hasSize(1);
        IssuerAuditEvent told = audit.events.get(0);
        assertThat(told.action()).isEqualTo("OIDC_BACKCHANNEL_LOGOUT");
        assertThat(told.success()).isTrue();
        assertThat(told.actorType()).isEqualTo("SYSTEM");
        assertThat(told.actorId()).isEqualTo("idem-gate");
        assertThat(told.clientId()).isEqualTo("svc-a");
        assertThat(told.resourceType()).isEqualTo("SESSION");
        assertThat(told.resourceId()).isEqualTo("sid-1");
        assertThat(told.sourceIp()).isNull();
        assertThat(told.occurredAt()).isEqualTo(T0);
        assertThat(told.metadata()).isEqualTo(Map.of("attempts", 1, "jti", row("sid-1", "svc-a").id));
        assertThat(String.valueOf(told)).doesNotContain(rp.to(RP_A).get(0).token());

        // svc-c 를 포기할 때까지 — 그동안의 실패는 적지 않는다
        for (int i = 0; i < 100 && row("sid-1", "svc-c").status.equals("PENDING"); i++) {
            assertThat(audit.events).hasSize(1);
            clock.advance(Duration.ofMinutes(30));
            sut.sendOnce();
        }
        Row gone = row("sid-1", "svc-c");
        assertThat(gone.status).isEqualTo("FAILED");
        assertThat(audit.events).hasSize(2);
        IssuerAuditEvent gaveUp = audit.events.get(1);
        assertThat(gaveUp.action()).isEqualTo("OIDC_BACKCHANNEL_LOGOUT");
        assertThat(gaveUp.success()).isFalse();
        assertThat(gaveUp.clientId()).isEqualTo("svc-c");
        assertThat(gaveUp.resourceId()).isEqualTo("sid-1");
        assertThat(gaveUp.detail()).isEqualTo("RP 응답 500");
        assertThat(gaveUp.metadata()).isEqualTo(Map.of("attempts", gone.attempts, "jti", gone.id));
        assertThat(gaveUp.occurredAt()).isEqualTo(clock.instant());
        // 포기한 뒤에는 더 적지 않는다
        clock.advance(Duration.ofHours(5));
        sut.sendOnce();
        assertThat(audit.events).hasSize(2);
    }

    @Test
    @DisplayName("hub 에 닿지 않아 끝내 보내지 못한 줄도 감사에 남는다 — 한 번도 보내지 못했다는 것과 까닭")
    void givingUpWithoutEverSendingIsAudited() {
        ended("sid-1", "svc-a");
        hub.clientsDown = true;
        clock.advance(Duration.ofHours(24));

        sut.sendOnce();

        assertThat(audit.events).hasSize(1);
        IssuerAuditEvent gaveUp = audit.events.get(0);
        assertThat(gaveUp.success()).isFalse();
        assertThat(gaveUp.clientId()).isEqualTo("svc-a");
        assertThat(gaveUp.detail()).contains("hub");
        assertThat(gaveUp.metadata()).containsEntry("attempts", 0);
    }

    @Test
    @DisplayName("보낼 곳이 없으면 보내지 않고 줄을 지운다 — 받을 주소가 없는 client, 꺼진 client, 없어진 client")
    void nothingToSendDropsTheRow() {
        hub.clients.put("svc-off", client("svc-off", false, "https://rp-off.agency.example/logout"));
        hub.clients.put("svc-blank", client("svc-blank", true, "  "));
        ended("sid-1", "svc-b", "svc-off", "svc-blank", "svc-gone");

        assertThat(sut.sendOnce()).isEqualTo(4);

        assertThat(rp.calls).isEmpty();
        assertThat(store.rows()).isEmpty();
        assertThat(audit.events).as("알릴 곳이 없었던 것은 사건이 아니다").isEmpty();
    }

    @Test
    @DisplayName("hub 에 닿지 않아 받을 주소를 모르면 30초 뒤 다시 한다 — RP 탓이 아니므로 보낸 횟수로 세지 않는다. hub 가 돌아오면 간다")
    void hubOutageIsNotTheRpsFault() {
        ended("sid-1", "svc-a");
        hub.clientsDown = true;

        assertThat(sut.sendOnce()).isEqualTo(1);

        Row row = row("sid-1", "svc-a");
        assertThat(rp.calls).isEmpty();
        assertThat(row.status).isEqualTo("PENDING");
        assertThat(row.attempts).isZero();
        assertThat(row.nextAttemptAt).isEqualTo(T0.plusSeconds(30));
        assertThat(row.lastError).contains("hub");

        hub.clientsDown = false;
        clock.advance(Duration.ofSeconds(30));
        assertThat(sut.sendOnce()).isEqualTo(1);
        assertThat(row("sid-1", "svc-a").status).isEqualTo("DELIVERED");
        assertThat(row("sid-1", "svc-a").attempts).isEqualTo(1);
    }

    @Test
    @DisplayName("hub 가 24시간 내내 닿지 않으면 그 줄도 포기한다 — 끝없이 돌지 않는다")
    void hubOutagePastTheDeadlineGivesUp() {
        ended("sid-1", "svc-a");
        hub.clientsDown = true;
        clock.advance(Duration.ofHours(24));

        sut.sendOnce();

        assertThat(row("sid-1", "svc-a").status).isEqualTo("FAILED");
        assertThat(row("sid-1", "svc-a").attempts).isZero();
        assertThat(rp.calls).isEmpty();
    }

    @Test
    @DisplayName("연결조차 안 되는 RP 에는 30초 동안 다른 줄도 보내지 않는다 — 죽은 RP 의 줄이 쌓여 있어도 다른 RP 의 통지는 바로 간다")
    void deadRpDoesNotHoldUpTheOthers() {
        rp.always.put(RP_A, new ConnectException("Connection refused"));
        ended("sid-1", "svc-a");
        ended("sid-2", "svc-a");
        ended("sid-3", "svc-a");
        ended("sid-4", "svc-c");

        assertThat(sut.sendOnce()).isEqualTo(4);

        assertThat(rp.to(RP_A)).as("죽은 RP 에는 한 번만 연결해 본다").hasSize(1);
        assertThat(rp.to(RP_C)).hasSize(1);
        assertThat(row("sid-4", "svc-c").status).isEqualTo("DELIVERED");
        List<Row> toDeadRp = store.rows().stream().filter(r -> r.clientId.equals("svc-a")).toList();
        List<Row> tried = toDeadRp.stream().filter(r -> r.attempts == 1).toList();
        List<Row> putOff = toDeadRp.stream().filter(r -> r.attempts == 0).toList();
        assertThat(tried).hasSize(1);
        assertThat(tried.get(0).lastError).isEqualTo("ConnectException: Connection refused");
        // 나머지 둘은 보내 보지 않고 미뤘다 — 횟수를 세지 않는다
        assertThat(putOff).hasSize(2).allSatisfy(r -> {
            assertThat(r.status).isEqualTo("PENDING");
            assertThat(r.nextAttemptAt).isEqualTo(T0.plusSeconds(30));
        });

        // 30초 뒤: RP 가 돌아왔다 — 밀린 줄이 간다
        rp.always.remove(RP_A);
        clock.advance(Duration.ofSeconds(30));
        sut.sendOnce();
        assertThat(store.rows().stream().filter(r -> r.status.equals("DELIVERED")).count()).isEqualTo(4);
    }

    @Test
    @DisplayName("RP 가 답은 하는데 거절(5xx)이면 그 RP 의 다른 줄은 그대로 보낸다 — 멈추는 것은 연결이 안 될 때뿐이다")
    void refusalDoesNotPauseTheRp() {
        rp.answer(RP_A, 500);
        ended("sid-1", "svc-a");
        ended("sid-2", "svc-a");

        sut.sendOnce();

        assertThat(rp.to(RP_A)).hasSize(2);
        assertThat(store.rows().stream().filter(r -> r.status.equals("DELIVERED")).count()).isEqualTo(1);
    }

    @Test
    @DisplayName("받을 주소가 내부 주소로 풀리면 보내지 않는다 — 까닭을 적고 다시 해 본다(이름이나 설정이 고쳐질 수 있다). 읽을 수 없는 주소도 같다")
    void refusedTargetIsNeverCalled() {
        dns.put("rp-a.agency.example", "10.0.0.5");
        hub.clients.put("svc-bad", client("svc-bad", true, "https://bad host/logout"));
        ended("sid-1", "svc-a", "svc-bad");

        sut.sendOnce();

        assertThat(rp.calls).isEmpty();
        assertThat(row("sid-1", "svc-a").status).isEqualTo("PENDING");
        assertThat(row("sid-1", "svc-a").attempts).isEqualTo(1);
        assertThat(row("sid-1", "svc-a").lastError).contains("내부 주소").contains("allow-private-hosts");
        assertThat(row("sid-1", "svc-a").nextAttemptAt).isEqualTo(T0.plusSeconds(30));
        assertThat(row("sid-1", "svc-bad").lastError).isEqualTo("받을 주소를 읽을 수 없다");

        // 이름이 고쳐졌다 — 다음 차례에 간다
        dns.remove("rp-a.agency.example");
        clock.advance(Duration.ofSeconds(30));
        sut.sendOnce();
        assertThat(row("sid-1", "svc-a").status).isEqualTo("DELIVERED");
        assertThat(rp.to(RP_A)).hasSize(1);
    }

    @Test
    @DisplayName("한 차례는 정한 수까지만 집는다 — 나머지는 다음 차례가 한다")
    void aRoundIsBounded() {
        sut.stop();
        sut = sender(5);
        for (int i = 0; i < 7; i++) ended("sid-" + i, "svc-a");

        assertThat(sut.sendOnce()).isEqualTo(5);
        assertThat(sut.sendOnce()).isEqualTo(2);
        assertThat(sut.sendOnce()).isZero();
        assertThat(rp.to(RP_A)).hasSize(7);
    }

    @Test
    @DisplayName("정리: 끝난 줄은 보관 기간(7일)이 지나면 지운다 — 그동안은 같은 세션 종료가 다시 와도 또 보내지 않는다")
    void cleanupPurgesFinishedRowsAfterRetention() {
        ended("sid-1", "svc-a");
        sut.sendOnce();

        clock.advance(Duration.ofDays(7).minusSeconds(1));
        sut.cleanup();
        assertThat(store.rows()).hasSize(1);
        ended("sid-1", "svc-a");
        assertThat(sut.sendOnce()).isZero();

        clock.advance(Duration.ofSeconds(2));
        sut.cleanup();
        assertThat(store.rows()).isEmpty();
    }

    @Test
    @DisplayName("깨우는 쪽은 기다리지 않는다 — RP 가 답하지 않고 있어도 wake() 와 주기(tick)는 바로 돌아오고, 보내는 일은 전용 스레드가 한다")
    void wakingDoesNotWaitForTheRp() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<String> thread = new AtomicReference<>();
        LogoutTokenPoster slow = (uri, token) -> {
            thread.set(Thread.currentThread().getName());
            entered.countDown();
            if (!release.await(10, TimeUnit.SECONDS)) throw new IOException("테스트가 풀어 주지 않았다");
            return 200;
        };
        sut.stop();
        LogoutTokenFactory tokens = new LogoutTokenFactory(IssuerKeyTestSupport.newEncoder(), "https://gate.example.org", Duration.ofMinutes(2), clock);
        sut = new BackchannelLogoutSender(store, hub, tokens, new OutboundTargetGuard(false, host -> new InetAddress[] {InetAddress.getByName("203.0.113.10")}),
                slow, clock, Duration.ofHours(24), Duration.ofDays(7), 50);
        ended("sid-1", "svc-a");

        long started = System.nanoTime();
        sut.wake();
        sut.tick();
        sut.tick();
        long wakeMs = (System.nanoTime() - started) / 1_000_000;

        assertThat(entered.await(5, TimeUnit.SECONDS)).as("전용 스레드가 보내기 시작했다").isTrue();
        assertThat(wakeMs).isLessThan(1_000);
        assertThat(thread.get()).isEqualTo("backchannel-logout-sender");
        assertThat(row("sid-1", "svc-a").status).isEqualTo("PENDING");
        release.countDown();
        for (int i = 0; i < 100 && !row("sid-1", "svc-a").status.equals("DELIVERED"); i++) Thread.sleep(20);
        assertThat(row("sid-1", "svc-a").status).isEqualTo("DELIVERED");
    }

    // ── 2.0 fix-11: 4차 점검 M4 와 송신의 작은 항목 ──────────────────────────────────────────

    @Test
    @DisplayName("보내 보지 않고 미룬 줄은 한 차례의 몫을 쓰지 않는다 — 죽은 RP 에 밀린 줄이 많아도 다른 RP 의 줄이 같은 차례에 간다")
    void postponedRowsDoNotUseUpTheRound() {
        sut.stop();
        sut = sender(2);
        rp.always.put(RP_A, new ConnectException("Connection refused"));
        for (int i = 1; i <= 5; i++) ended("sid-" + i, "svc-a");
        clock.advance(Duration.ofSeconds(1));
        ended("sid-9", "svc-c");                                             // 죽은 RP 의 다섯 줄 뒤에 생겼다

        int claimed = sut.sendOnce();

        assertThat(rp.to(RP_A)).as("죽은 RP 에는 한 번만 연결해 본다").hasSize(1);
        assertThat(row("sid-9", "svc-c").status).as("몫(2)은 실제로 다룬 줄로 센다 — 미룬 넷은 세지 않는다").isEqualTo("DELIVERED");
        assertThat(claimed).isEqualTo(6);
        // 그래도 한 차례가 끝없이 돌지는 않는다 — 집는 수는 몫의 열 배까지다
        sut.stop();
        sut = sender(1);
        clock.advance(Duration.ofSeconds(1));
        for (int i = 0; i < 30; i++) ended("sid-more-" + i, "svc-a");        // 아직 멈춰 있는 RP 의 줄 서른
        assertThat(sut.sendOnce()).isLessThanOrEqualTo(BackchannelLogoutSender.CLAIMS_PER_BATCH);
    }

    @Test
    @DisplayName("결과를 적지 못하는 줄(보내는 도중에 멎거나 죽는다)도 끝난다 — 집을 때마다 횟수를 세고, 일정이 낼 수 있는 횟수를 넘기면 보내지 않고 포기한다. "
            + "종전에는 횟수가 0 인 채로 임대가 끝날 때마다 영영 다시 집혔다")
    void aRowWhoseResultIsNeverRecordedIsGivenUp() {
        int max = BackchannelLogoutSender.scheduledAttempts(Duration.ofHours(24)) + BackchannelLogoutSender.ATTEMPTS_SLACK;
        assertThat(BackchannelLogoutSender.scheduledAttempts(Duration.ofHours(24))).as("30초 · 2분 · 10분 뒤, 그다음은 1시간마다").isEqualTo(28);
        ended("sid-1", "svc-a");
        // 보내다 죽는 송신기 — 때가 된 줄을 집기만 하고 결과를 적지 못한다. svc-a 의 줄은 상한만큼, 한 차례 늦게 생긴 svc-c 의 줄은 하나 덜
        for (int i = 0; i < max; i++) {
            if (i == 1) ended("sid-2", "svc-c");
            Instant now = clock.instant();
            while (store.claim(now, now.plus(BackchannelLogoutSender.LEASE)) != null) {
                // 집기만 한다
            }
            clock.advance(BackchannelLogoutSender.LEASE);
        }
        assertThat(row("sid-1", "svc-a").attempts).isEqualTo(max);
        assertThat(row("sid-2", "svc-c").attempts).isEqualTo(max - 1);
        assertThat(clock.instant()).as("포기할 때(24시간)는 아직 멀다").isBefore(T0.plus(Duration.ofHours(2)));

        assertThat(sut.sendOnce()).isEqualTo(2);

        assertThat(rp.to(RP_A)).as("상한을 넘긴 줄은 다시 보내지 않는다").isEmpty();
        Row stuck = row("sid-1", "svc-a");
        assertThat(stuck.status).isEqualTo("FAILED");
        assertThat(stuck.attempts).isEqualTo(max);
        assertThat(stuck.lastError).contains("결과를 적지 못한 채 " + max + "번");
        assertThat(rp.to(RP_C)).as("상한 바로 아래의 줄은 한 번 더 보낸다").hasSize(1);
        assertThat(row("sid-2", "svc-c").status).isEqualTo("DELIVERED");
        assertThat(row("sid-2", "svc-c").attempts).isEqualTo(max);
        // 포기는 감사에 남는다
        IssuerAuditEvent gaveUp = audit.events.stream().filter(e -> !e.success()).findFirst().orElseThrow();
        assertThat(gaveUp.clientId()).isEqualTo("svc-a");
        assertThat(gaveUp.detail()).contains("결과를 적지 못한 채");
        clock.advance(Duration.ofHours(5));
        assertThat(sut.sendOnce()).isZero();
    }

    @Test
    @DisplayName("이름이 풀리지 않는 RP 는 닿지 못한 RP 다 — 그 RP 의 다른 줄은 30초 미룬다(줄마다 이름 풀이를 기다리지 않는다). 다른 RP 의 줄은 간다")
    void unresolvableNamePausesThatRp() {
        dns.put("rp-a.agency.example", "");
        ended("sid-1", "svc-a");
        ended("sid-2", "svc-a");
        ended("sid-3", "svc-a");
        ended("sid-4", "svc-c");

        sut.sendOnce();

        assertThat(rp.to(RP_A)).isEmpty();
        List<Row> toUnresolved = store.rows().stream().filter(r -> r.clientId.equals("svc-a")).toList();
        assertThat(toUnresolved.stream().filter(r -> r.attempts == 1)).as("이름을 풀어 본 것은 한 줄이다").hasSize(1)
                .allSatisfy(r -> assertThat(r.lastError).isEqualTo("이름을 풀 수 없다"));
        assertThat(toUnresolved.stream().filter(r -> r.attempts == 0)).as("나머지는 풀어 보지 않고 미뤘다").hasSize(2)
                .allSatisfy(r -> assertThat(r.nextAttemptAt).isEqualTo(T0.plusSeconds(30)));
        assertThat(row("sid-4", "svc-c").status).isEqualTo("DELIVERED");

        // 이름이 돌아왔다 — 밀린 줄이 간다
        dns.remove("rp-a.agency.example");
        clock.advance(Duration.ofSeconds(30));
        sut.sendOnce();
        assertThat(store.rows().stream().filter(r -> r.status.equals("DELIVERED")).count()).isEqualTo(4);
    }
}
