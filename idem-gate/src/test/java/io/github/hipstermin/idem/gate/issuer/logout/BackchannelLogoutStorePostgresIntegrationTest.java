package io.github.hipstermin.idem.gate.issuer.logout;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.hipstermin.idem.gate.issuer.authorization.SessionClient;
import io.github.hipstermin.idem.gate.issuer.logout.BackchannelLogoutStore.Delivery;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * 배달 표를 <b>실제 PostgreSQL</b>(Flyway V9 적용)에서 검사한다 — 메모리 대역과 같은 약속 전부, 그리고 메모리로는 볼 수 없는 것:
 * 여러 인스턴스가 같이 집어도 한 줄은 한 곳만 집는다({@code SKIP LOCKED}).
 */
@Tag("integration")
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)     // 스레드들이 서로의 커밋을 봐야 한다 — 테스트 트랜잭션으로 감싸지 않는다
@DisplayName("Back-Channel Logout 배달 표 — PostgreSQL: 같은 약속, 그리고 여럿이 같이 집어도 한 줄은 한 번")
class BackchannelLogoutStorePostgresIntegrationTest extends BackchannelLogoutStoreContract {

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
        jdbc.update("DELETE FROM idem_gate.backchannel_logout_delivery");
    }

    @Override
    BackchannelLogoutStore store() {
        return new BackchannelLogoutStore(jdbc);
    }

    @Override
    String state(String sid, String clientId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT status, attempts, last_error FROM idem_gate.backchannel_logout_delivery WHERE sid = ? AND client_id = ?", sid, clientId);
        return rows.isEmpty() ? null : rows.get(0).get("status") + ":" + rows.get(0).get("attempts") + ":" + rows.get(0).get("last_error");
    }

    @Override
    int count() {
        return jdbc.queryForObject("SELECT count(*) FROM idem_gate.backchannel_logout_delivery", Integer.class);
    }

    @Test
    @DisplayName("여섯이 같이 집는다 — 줄 200개가 한 번씩만 집힌다. 서로 기다리지도 않는다")
    void concurrentClaimsNeverShareARow() throws Exception {
        BackchannelLogoutStore store = store();
        for (int i = 0; i < 200; i++) store.enqueue("sid-" + i, List.of(new SessionClient("svc-a", "sub-" + i)), T0);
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
                    for (Delivery d = store.claim(now, at(600)); d != null; d = store.claim(now, at(600))) {
                        if (!seen.add(d.id())) twice.add(d.id());
                        mine++;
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
    @DisplayName("표의 제약 — 세션 · client 는 하나뿐이고(유일 제약), 상태는 정한 셋뿐이다")
    void tableConstraints() {
        store().enqueue("sid-1", List.of(A), T0);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_constraint WHERE conname = 'uq_backchannel_logout_delivery'", Integer.class)).isEqualTo(1);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update(
                "UPDATE idem_gate.backchannel_logout_delivery SET status = 'SENT' WHERE sid = 'sid-1'"))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }
}
