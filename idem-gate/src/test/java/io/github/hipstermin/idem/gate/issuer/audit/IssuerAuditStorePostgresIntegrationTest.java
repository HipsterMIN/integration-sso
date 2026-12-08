package io.github.hipstermin.idem.gate.issuer.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.hipstermin.idem.gate.issuer.audit.IssuerAuditStore.Pending;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * 감사 줄을 <b>실제 PostgreSQL</b>(Flyway V10 적용)에서 검사한다 — 메모리 대역과 같은 약속 전부, 그리고 메모리로는 볼 수 없는 것:
 * 여러 인스턴스가 같이 집어도 한 줄은 한 곳만 집는다({@code SKIP LOCKED}), 집는 수의 상한이 실행 계획과 무관하다, 표의 제약,
 * 표에 토큰을 넣을 칸이 없다.
 */
@Tag("integration")
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)     // 스레드들이 서로의 커밋을 봐야 한다 — 테스트 트랜잭션으로 감싸지 않는다
@DisplayName("감사 줄 — PostgreSQL: 같은 약속, 그리고 여럿이 같이 집어도 한 줄은 한 번, 표의 제약과 칸")
class IssuerAuditStorePostgresIntegrationTest extends IssuerAuditStoreContract {

    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"))
                    .withDatabaseName("idem").withUsername("idem").withPassword("idem")
                    .waitingFor(Wait.forListeningPort());

    static {
        POSTGRES.start();
        Runtime.getRuntime().addShutdownHook(new Thread(POSTGRES::stop));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=idem_gate");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.flyway.enabled", () -> "true");
    }

    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM idem_gate.issuer_audit_outbox");
    }

    @Override
    IssuerAuditStore store() {
        return new IssuerAuditStore(jdbc);
    }

    @Override
    String state(String id) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT attempts, next_attempt_at, last_error FROM idem_gate.issuer_audit_outbox WHERE id = ?", id);
        if (rows.isEmpty()) return null;
        Instant next = ((java.sql.Timestamp) rows.get(0).get("next_attempt_at")).toInstant();
        return rows.get(0).get("attempts") + ":" + Duration.between(T0, next).toSeconds() + ":" + rows.get(0).get("last_error");
    }

    @Test
    @DisplayName("여섯이 같이 집는다 — 줄 200개가 한 번씩만 집힌다. 서로 기다리지도 않는다")
    void concurrentClaimsNeverShareARow() throws Exception {
        IssuerAuditStore store = store();
        for (int i = 0; i < 200; i++) store.insert(event(i), T0);
        int threads = 6;
        Set<String> seen = ConcurrentHashMap.newKeySet();
        List<String> twice = java.util.Collections.synchronizedList(new ArrayList<>());
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CyclicBarrier start = new CyclicBarrier(threads);
            List<Future<Integer>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    int mine = 0;
                    Instant now = at(1);
                    for (List<Pending> batch = store.claim(now, at(600), 7); !batch.isEmpty(); batch = store.claim(now, at(600), 7)) {
                        for (Pending p : batch) {
                            if (!seen.add(p.event().id())) twice.add(p.event().id());
                            mine++;
                        }
                    }
                    return mine;
                }));
            }
            int total = 0;
            for (Future<Integer> f : futures) total += f.get(60, TimeUnit.SECONDS);

            assertThat(twice).isEmpty();
            assertThat(total).isEqualTo(200);
            assertThat(seen).hasSize(200);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("집는 수의 상한은 실행 계획에 달려 있지 않다 — 줄이 비어 있을 때 선 계획이 연결에 남아 있어도 정한 수만 집는다")
    void claimKeepsItsLimitUnderAPlanMadeForAnEmptyQueue() {
        // 운영에서 줄은 대개 비어 있다. autovacuum 이 통계를 그렇게 적고, 같은 문장을 되풀이한 연결에는 그때 선 계획이 남는다.
        // 그 계획은 고르는 SELECT 를 바깥 줄마다 다시 돌린다 — IN (SELECT … LIMIT n) 이면 때가 된 줄을 전부 집는다.
        // 같은 조건을 만든다: 빈 표의 통계, 서버에 준비된 문장(드라이버는 같은 문장의 다섯 번째 실행부터), 값과 무관한 계획
        SingleConnectionDataSource one = new SingleConnectionDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword(), true);
        try {
            JdbcTemplate single = new JdbcTemplate(one);
            IssuerAuditStore store = new IssuerAuditStore(single);
            single.execute("VACUUM ANALYZE idem_gate.issuer_audit_outbox");
            single.execute("SET plan_cache_mode = force_generic_plan");
            for (int i = 0; i < 6; i++) assertThat(store.claim(at(1), at(600), 3)).isEmpty();
            List<IssuerAuditEvent> events = new ArrayList<>();
            for (int i = 0; i < 10; i++) events.add(event(i));
            for (IssuerAuditEvent event : events) store.insert(event, T0);

            List<Pending> first = store.claim(at(1), at(600), 3);
            List<Pending> second = store.claim(at(1), at(600), 3);
            List<Pending> rest = store.claim(at(1), at(600), 100);

            assertThat(ids(first)).containsExactly(events.get(0).id(), events.get(1).id(), events.get(2).id());
            assertThat(ids(second)).containsExactly(events.get(3).id(), events.get(4).id(), events.get(5).id());
            assertThat(rest).hasSize(4);
            // 이 테스트가 보려는 조건이 맞았는가 — 집는 문장이 서버에 준비돼 있고, 값과 무관한 계획으로 돌았다
            assertThat(single.queryForObject("SELECT COALESCE(SUM(generic_plans), 0) FROM pg_prepared_statements "
                    + "WHERE statement LIKE '%issuer_audit_outbox%SKIP LOCKED%'", Long.class)).isGreaterThanOrEqualTo(3);
        } finally {
            one.destroy();
        }
    }

    @Test
    @DisplayName("표의 제약 — 결과는 SUCCESS · FAILURE 뿐, 주체 유형은 USER · AGENCY · SYSTEM 뿐이다(hub 의 감사가 받는 값)")
    void tableConstraints() {
        IssuerAuditEvent event = event(1);
        store().insert(event, T0);

        assertThatThrownBy(() -> jdbc.update("UPDATE idem_gate.issuer_audit_outbox SET outcome = 'PARTIAL' WHERE id = ?", event.id()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE idem_gate.issuer_audit_outbox SET actor_type = 'ADMIN' WHERE id = ?", event.id()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_indexes WHERE schemaname = 'idem_gate' AND indexname = 'idx_issuer_audit_outbox_due'",
                Integer.class)).isEqualTo(1);
    }

    @Test
    @DisplayName("표의 칸은 정해져 있다 — 토큰 · 코드 · secret 을 넣을 칸이 없다. 적힌 줄의 어디에도 그런 값이 없다")
    void columnsAreFixedAndCarryNoTokens() {
        assertThat(jdbc.queryForList("SELECT column_name FROM information_schema.columns WHERE table_schema = 'idem_gate' "
                + "AND table_name = 'issuer_audit_outbox' ORDER BY ordinal_position", String.class))
                .containsExactly("id", "occurred_at", "action", "outcome", "actor_type", "actor_id", "resource_type", "resource_id", "client_id",
                        "source_ip", "detail", "metadata", "attempts", "next_attempt_at", "last_error", "created_at");

        IssuerAuditEvent event = IssuerAuditEvent.of(IssuerAuditEvent.TOKEN_ISSUED, at(1), KIM).authorization("auth-1").sourceIp("203.0.113.7")
                .with("grant", "authorization_code").with("scope", "openid profile").build();
        store().insert(event, at(1));

        String row = jdbc.queryForObject("SELECT row_to_json(o)::text FROM idem_gate.issuer_audit_outbox o WHERE id = ?", String.class, event.id());
        assertThat(row).contains("\"actor_id\":\"user-kim\"", "\"client_id\":\"svc-a\"", "\"outcome\":\"SUCCESS\"", "sid-1");
        assertThat(row).doesNotContain("pairwise-kim-svc-a");            // 서비스별 가명(sub)은 적지 않는다
        // metadata 는 JSON 글자다 — 그대로 읽힌다
        assertThat(jdbc.queryForObject("SELECT metadata::jsonb ->> 'grant' FROM idem_gate.issuer_audit_outbox WHERE id = ?", String.class, event.id()))
                .isEqualTo("authorization_code");
    }
}
