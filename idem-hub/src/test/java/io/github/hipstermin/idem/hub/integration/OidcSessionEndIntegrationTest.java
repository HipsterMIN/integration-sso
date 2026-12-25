package io.github.hipstermin.idem.hub.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import io.github.hipstermin.idem.common.internal.InternalSignature;
import io.github.hipstermin.idem.hub.fe.session.FeSession;
import io.github.hipstermin.idem.hub.fe.session.FeSessionEnded;
import io.github.hipstermin.idem.hub.fe.session.FeSessionService;
import io.github.hipstermin.idem.hub.oidc.session.OidcSessionEndQueue;
import io.github.hipstermin.idem.hub.oidc.session.OidcSessionEndRelay;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 2.0 PR-2.0-2e-1 — 표준 OIDC 로그인이 나간 세션이 끝난 것을 gate 에 알린다: 세션 종료 → 큐({@code idem_hub.oidc_session_end}) → 릴레이 → gate.
 * 실제 Redis(세션) · 실제 PostgreSQL(큐 · 감사)에서 돌고, gate 는 WireMock 이다.
 */
@DisplayName("2.0 — 세션 종료를 gate 에 알린다: 세션 종료 → 큐 → 릴레이 → gate(내부 서명) 통합 테스트")
class OidcSessionEndIntegrationTest extends IntegrationTestBase {

    private static final String SIG_SECRET = "integration-test-internal-sig-secret";
    private static final String PATH = "/api/v1/internal/oidc/session-end";

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("idem.hub.gate.base-url", () -> "http://localhost:" + wireMockServer.port());
        registry.add("idem.hub.gate.internal-sig-secret", () -> SIG_SECRET);
        registry.add("idem.hub.oidc.session-end.max-attempts", () -> "3");
        registry.add("idem.hub.oidc.session-end.batch-size", () -> "10");
        // 주기는 멀리 둔다 — 줄을 넣는 쪽이 깨우거나 테스트가 직접 돌린다
        registry.add("idem.hub.oidc.session-end.interval-ms", () -> "3600000");
        registry.add("idem.hub.oidc.session-end.initial-delay-ms", () -> "3600000");
    }

    @Autowired FeSessionService sessions;
    @Autowired OidcSessionEndQueue queue;
    @Autowired OidcSessionEndRelay relay;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate transactions;

    @BeforeEach
    void clean() {
        wireMockServer.resetAll();
        jdbc.update("DELETE FROM idem_hub.oidc_session_end");
    }

    private FeSession oidcSession(String user) {
        FeSession fe = sessions.create(user, "ar-" + user, "L2", null, "MOCK");
        sessions.markOidcLogin(fe.getFeSessionId());
        return fe;
    }

    private void gateAnswers(int status) {
        wireMockServer.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withStatus(status).withHeader("Content-Type", "application/json")
                .withBody("{\"revoked\":1}")));
    }

    private List<LoggedRequest> toldAbout(String sid) {
        return wireMockServer.findAll(postRequestedFor(urlEqualTo(PATH)).withRequestBody(matchingJsonPath("$.sid", equalTo(sid))));
    }

    private Map<String, Object> row(String sid) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM idem_hub.oidc_session_end WHERE sid = ?", sid);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private static <T> T await(Supplier<T> probe, java.util.function.Predicate<T> done) throws InterruptedException {
        T last = probe.get();
        for (int i = 0; i < 100 && !done.test(last); i++) {
            Thread.sleep(100);
            last = probe.get();
        }
        return last;
    }

    @Test
    @DisplayName("표준 OIDC 로그인이 나간 세션이 끝나면 gate 가 바로 듣는다 — 내부 서명 · sid · 까닭. 보낸 줄은 큐에 남지 않는다")
    void endedOidcSessionIsToldToGate() throws Exception {
        gateAnswers(200);
        FeSession loggedOut = oidcSession("qim-2e1-0001");
        FeSession withdrawn = oidcSession("qim-2e1-0002");
        long before = Instant.now().getEpochSecond();

        sessions.expire(loggedOut.getFeSessionId());
        sessions.invalidateByQimUserId("qim-2e1-0002", "WITHDRAWN");

        List<LoggedRequest> first = await(() -> toldAbout(loggedOut.getSid()), l -> !l.isEmpty());
        List<LoggedRequest> second = await(() -> toldAbout(withdrawn.getSid()), l -> !l.isEmpty());
        long after = Instant.now().getEpochSecond();
        assertThat(first).hasSize(1);
        assertThat(second).hasSize(1);
        assertThat(first.get(0).getBodyAsString()).isEqualTo("{\"sid\":\"" + loggedOut.getSid() + "\",\"reason\":\"" + FeSessionEnded.LOGOUT + "\"}");
        assertThat(second.get(0).getBodyAsString()).isEqualTo("{\"sid\":\"" + withdrawn.getSid() + "\",\"reason\":\"WITHDRAWN\"}");
        for (LoggedRequest request : List.of(first.get(0), second.get(0))) {
            String cid = request.getHeader("X-Correlation-Id");
            assertThat(cid).matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
            assertThat(request.getHeader("X-Internal-Caller")).isEqualTo("idem-hub");
            // 내부 서명(v2, 2.0 fix-12): 받는 쪽(gate) · 메서드 · 경로 · 시각 · 1회용 값 · 본문의 해시 위에 있다 — gate 가 같은 값을 다시 계산한다
            long ts = Long.parseLong(request.getHeader("X-Internal-Ts"));
            assertThat(ts).isBetween(before, after);
            assertThat(request.getHeader("X-Internal-Sig")).isEqualTo(InternalSignature.compute(SIG_SECRET.getBytes(StandardCharsets.UTF_8),
                    InternalSignature.HUB, InternalSignature.GATE, "POST", request.getUrl(), ts, request.getHeader("X-Internal-Nonce"), request.getBody()));
        }
        // 세션은 끝났고, 보낸 줄은 지워진다
        assertThat(sessions.findBySid(loggedOut.getSid())).isEmpty();
        assertThat(await(() -> row(loggedOut.getSid()), r -> r == null)).isNull();
        assertThat(await(() -> row(withdrawn.getSid()), r -> r == null)).isNull();
    }

    @Test
    @DisplayName("gate 가 모르는 세션은 알리지 않는다 — Handoff 로만 쓴 세션, 수명이 다해 치운 세션. 큐에 들어가는 것도 없다")
    void sessionsGateDoesNotKnowAreNotTold() throws Exception {
        gateAnswers(200);
        FeSession handoffOnly = sessions.create("qim-2e1-0003", "ar-3", "L2", null, "MOCK");
        FeSession expired = oidcSession("qim-2e1-0004");

        sessions.expire(handoffOnly.getFeSessionId());
        sessions.expire(expired.getFeSessionId(), FeSessionEnded.EXPIRED);
        Thread.sleep(700);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM idem_hub.oidc_session_end", Integer.class)).isZero();
        assertThat(wireMockServer.findAll(postRequestedFor(urlEqualTo(PATH)))).isEmpty();
    }

    @Test
    @DisplayName("gate 가 받지 않으면 간격을 늘려 다시 한다(20초 → 40초). 정한 횟수(3)를 넘기면 포기하고 감사에 남긴다 — 포기한 줄은 다시 보내지 않는다")
    void gateDownIsRetriedThenGivenUp() throws Exception {
        gateAnswers(503);
        FeSession fe = oidcSession("qim-2e1-0005");

        sessions.expire(fe.getFeSessionId());

        // 세션은 gate 와 상관없이 끝난다
        assertThat(sessions.findBySid(fe.getSid())).isEmpty();
        Map<String, Object> once = await(() -> row(fe.getSid()), r -> r != null && ((Number) r.get("attempts")).intValue() == 1);
        assertThat(once).containsEntry("status", "PENDING").containsEntry("reason", FeSessionEnded.LOGOUT);
        assertThat((String) once.get("last_error")).contains("503");
        assertThat(secondsUntil(fe.getSid())).isBetween(14L, 21L);
        // 때가 되지 않은 줄은 집지 않는다
        assertThat(relay.relayOnce()).isZero();
        assertThat(toldAbout(fe.getSid())).hasSize(1);

        due(fe.getSid());
        assertThat(relay.relayOnce()).isEqualTo(1);
        assertThat(row(fe.getSid())).containsEntry("status", "PENDING");
        assertThat(((Number) row(fe.getSid()).get("attempts")).intValue()).isEqualTo(2);
        assertThat(secondsUntil(fe.getSid())).isBetween(34L, 41L);

        due(fe.getSid());
        assertThat(relay.relayOnce()).isEqualTo(1);
        Map<String, Object> givenUp = row(fe.getSid());
        assertThat(givenUp).containsEntry("status", "FAILED");
        assertThat(((Number) givenUp.get("attempts")).intValue()).isEqualTo(3);
        String id = (String) givenUp.get("id");
        Integer audited = await(() -> jdbc.queryForObject("SELECT COUNT(*) FROM idem_hub.audit_log WHERE event_category = 'SESSION' "
                + "AND event_action = 'OIDC_SESSION_END_FAILED' AND resource_id = ?", Integer.class, id), n -> n != null && n > 0);
        assertThat(audited).isEqualTo(1);

        // gate 가 돌아와도 포기한 줄은 다시 보내지 않는다
        gateAnswers(200);
        due(fe.getSid());
        assertThat(relay.relayOnce()).isZero();
        assertThat(toldAbout(fe.getSid())).hasSize(3);
    }

    @Test
    @DisplayName("gate 가 돌아오면 다음 시도에 전해지고 줄이 지워진다")
    void deliveredOnceGateIsBack() throws Exception {
        gateAnswers(503);
        FeSession fe = oidcSession("qim-2e1-0006");
        sessions.expire(fe.getFeSessionId(), FeSessionEnded.REAUTH_OTHER_USER);
        await(() -> row(fe.getSid()), r -> r != null && ((Number) r.get("attempts")).intValue() == 1);

        gateAnswers(200);
        due(fe.getSid());
        assertThat(relay.relayOnce()).isEqualTo(1);

        assertThat(row(fe.getSid())).isNull();
        assertThat(toldAbout(fe.getSid())).hasSize(2);
        assertThat(toldAbout(fe.getSid()).get(0).getBodyAsString()).contains("\"reason\":\"" + FeSessionEnded.REAUTH_OTHER_USER + "\"");
    }

    @Test
    @DisplayName("사유 없이 끝낸 세션도 전해진다(UNSPECIFIED). 열보다 긴 값은 잘려 들어간다 — 큐에 맞지 않는 값이 세션 종료를 막지 않는다")
    void oddValuesStillGoThrough() throws Exception {
        gateAnswers(200);
        FeSession fe = oidcSession("qim-2e1-0008");

        sessions.invalidateByQimUserId("qim-2e1-0008", null);

        List<LoggedRequest> told = await(() -> toldAbout(fe.getSid()), l -> !l.isEmpty());
        assertThat(told).hasSize(1);
        assertThat(told.get(0).getBodyAsString()).isEqualTo("{\"sid\":\"" + fe.getSid() + "\",\"reason\":\"UNSPECIFIED\"}");

        String sid = CryptoProviders.current().randomToken(24);
        jdbc.update("UPDATE idem_hub.oidc_session_end SET next_attempt_at = NOW() + INTERVAL '1 hour'");   // 남은 줄이 있어도 지금 보내지 않게
        String id = queue.enqueue(sid, "u".repeat(100), "R".repeat(100), "c".repeat(100));
        assertThat(id).isNotNull();
        Map<String, Object> stored = row(sid);
        assertThat((String) stored.get("qim_user_id")).hasSize(64);
        assertThat((String) stored.get("reason")).hasSize(40);
        assertThat((String) stored.get("correlation_id")).hasSize(64);
    }

    @Test
    @DisplayName("줄마다 따로 간다 — 한 줄이 실패해도 같은 주기의 다른 줄은 전해지고 지워진다. 실패한 줄만 남아 다시 한다")
    void oneFailureDoesNotHoldBackTheOthers() {
        String refused = CryptoProviders.current().randomToken(24);
        String accepted = CryptoProviders.current().randomToken(24);
        gateAnswers(200);
        wireMockServer.stubFor(post(urlEqualTo(PATH)).withRequestBody(matchingJsonPath("$.sid", equalTo(refused)))
                .willReturn(aResponse().withStatus(500)));
        assertThat(queue.enqueue(refused, "qim-2e1-0009", FeSessionEnded.LOGOUT, null)).isNotNull();
        assertThat(queue.enqueue(accepted, "qim-2e1-0009", FeSessionEnded.LOGOUT, null)).isNotNull();

        assertThat(relay.relayOnce()).isEqualTo(2);

        assertThat(row(accepted)).isNull();
        assertThat(row(refused)).containsEntry("status", "PENDING");
        assertThat(((Number) row(refused).get("attempts")).intValue()).isEqualTo(1);
        assertThat(toldAbout(accepted)).hasSize(1);
        assertThat(toldAbout(refused)).hasSize(1);
        // 실패한 줄은 때가 될 때까지 다시 집지 않는다
        assertThat(relay.relayOnce()).isZero();
    }

    @Test
    @DisplayName("아무도 gate 를 기다리지 않는다 — gate 가 느려도 세션 종료는 바로 끝나고, 주기(hub 의 주기 작업이 같이 쓰는 스케줄러 스레드)도 "
            + "깨우기만 한다. 통지는 전용 스레드가 보낸다")
    void nobodyWaitsForGate() throws Exception {
        wireMockServer.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withStatus(200).withFixedDelay(1500)));
        FeSession fe = oidcSession("qim-2e1-0011");

        long started = System.nanoTime();
        sessions.expire(fe.getFeSessionId());
        long endedMs = (System.nanoTime() - started) / 1_000_000;

        assertThat(endedMs).as("세션 종료가 걸린 시간(ms)").isLessThan(1000);
        assertThat(sessions.findBySid(fe.getSid())).isEmpty();
        assertThat(await(() -> row(fe.getSid()), r -> r == null)).as("전용 스레드가 보내고 줄을 지운다").isNull();
        assertThat(toldAbout(fe.getSid())).hasSize(1);

        // 깨우지 못한 줄(넣기만 한 줄)은 주기가 보내게 한다 — 주기도 기다리지 않는다
        String sid = CryptoProviders.current().randomToken(24);
        assertThat(queue.enqueue(sid, "qim-2e1-0011", FeSessionEnded.LOGOUT, null)).isNotNull();
        started = System.nanoTime();
        relay.tick();
        long tickMs = (System.nanoTime() - started) / 1_000_000;

        assertThat(tickMs).as("주기가 걸린 시간(ms)").isLessThan(1000);
        assertThat(await(() -> row(sid), r -> r == null)).isNull();
        assertThat(toldAbout(sid)).hasSize(1);
    }

    @Test
    @DisplayName("세션을 끝낸 쪽이 트랜잭션 안이면 줄도 그 안에 들어간다 — 커밋되면 주기가 보내고, 되돌려지면 줄이 없다"
            + "(세션은 이미 끝났다 — gate 는 듣지 못하고 토큰은 다음 재판정에서 끝난다)")
    void theRowFollowsTheCallersTransaction() throws Exception {
        gateAnswers(200);
        FeSession rolledBack = oidcSession("qim-2e1-0012");
        FeSession committed = oidcSession("qim-2e1-0013");

        transactions.executeWithoutResult(status -> {
            sessions.invalidateByQimUserId("qim-2e1-0012", "MEMBER_WITHDRAWN");
            status.setRollbackOnly();
        });
        transactions.executeWithoutResult(status -> sessions.invalidateByQimUserId("qim-2e1-0013", "MEMBER_WITHDRAWN"));

        // 세션은 둘 다 끝났다 — Redis 는 트랜잭션을 따르지 않는다
        assertThat(sessions.findBySid(rolledBack.getSid())).isEmpty();
        assertThat(sessions.findBySid(committed.getSid())).isEmpty();
        // 커밋된 쪽: 깨울 때는 줄이 아직 보이지 않았을 수 있다 — 주기가 보낸다
        relay.tick();
        assertThat(await(() -> toldAbout(committed.getSid()), l -> !l.isEmpty())).hasSize(1);
        assertThat(await(() -> row(committed.getSid()), r -> r == null)).isNull();
        // 되돌려진 쪽: 줄이 없고 gate 는 듣지 못한다
        assertThat(row(rolledBack.getSid())).isNull();
        assertThat(toldAbout(rolledBack.getSid())).isEmpty();
    }

    @Test
    @DisplayName("한 주기는 정한 수(batch-size = 10)까지만 한다 — 줄이 계속 들어와도 한 주기가 끝나지 않는 일은 없다. 남은 줄은 다음 주기가 한다")
    void aCycleHandlesAtMostABatch() {
        gateAnswers(200);
        for (int i = 0; i < 12; i++) {
            assertThat(queue.enqueue(CryptoProviders.current().randomToken(24), "qim-2e1-0010", FeSessionEnded.LOGOUT, null)).isNotNull();
        }

        assertThat(relay.relayOnce()).isEqualTo(10);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM idem_hub.oidc_session_end", Integer.class)).isEqualTo(2);
        assertThat(relay.relayOnce()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM idem_hub.oidc_session_end", Integer.class)).isZero();
    }

    @Test
    @DisplayName("릴레이가 여럿이 같이 돌아도 한 줄은 한 번만 간다 — 집은 줄은 보내는 동안 다른 릴레이가 집지 못한다")
    void oneRowOneDeliveryAcrossRelays() throws Exception {
        wireMockServer.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withStatus(200).withFixedDelay(120)));
        List<String> sids = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            String sid = CryptoProviders.current().randomToken(24);
            sids.add(sid);
            assertThat(queue.enqueue(sid, "qim-2e1-0007", FeSessionEnded.LOGOUT, null)).isNotNull();
        }
        int relays = 4;
        ExecutorService pool = Executors.newFixedThreadPool(relays);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Integer>> handled = new ArrayList<>();
            for (int i = 0; i < relays; i++) {
                Callable<Integer> run = () -> {
                    go.await();
                    return relay.relayOnce();
                };
                handled.add(pool.submit(run));
            }
            go.countDown();
            int total = 0;
            for (Future<Integer> f : handled) total += f.get(60, TimeUnit.SECONDS);

            assertThat(total).isEqualTo(10);
        } finally {
            pool.shutdownNow();
        }
        for (String sid : sids) assertThat(toldAbout(sid)).as(sid).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM idem_hub.oidc_session_end", Integer.class)).isZero();
    }

    private void due(String sid) {
        jdbc.update("UPDATE idem_hub.oidc_session_end SET next_attempt_at = NOW() - INTERVAL '1 second' WHERE sid = ?", sid);
    }

    private long secondsUntil(String sid) {
        return jdbc.queryForObject("SELECT EXTRACT(EPOCH FROM (next_attempt_at - NOW()))::bigint FROM idem_hub.oidc_session_end WHERE sid = ?", Long.class, sid);
    }
}
