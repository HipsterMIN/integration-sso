package io.github.hipstermin.idem.gate.issuer.key;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import io.github.hipstermin.idem.common.crypto.kms.LocalMasterKeyKmsClient;
import io.github.hipstermin.idem.gate.issuer.key.IssuerKeyTestSupport.TestClock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * 서명 키 표를 <b>실제 PostgreSQL</b>(Flyway V7 적용)에서 검사한다 — "ACTIVE 하나·PENDING 하나" 의 부분 유일 인덱스와
 * 승격의 행 잠금은 H2·메모리 대역으로 볼 수 없다. 여러 gate 인스턴스가 같은 표를 보는 상황을 스레드 둘로 만든다.
 * {@code @Tag("integration")} — {@code ./gradlew :idem-gate:integrationTest}(Docker 필요).
 */
@Tag("integration")
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)     // 스레드 둘이 서로의 커밋을 봐야 한다 — 테스트 트랜잭션으로 감싸지 않는다
@DisplayName("서명 키 표 — PostgreSQL: 유일 인덱스, 승격의 원자성, 동시 기동, 로컬 마스터 키 봉인")
class SigningKeyStorePostgresIntegrationTest {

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
    @Autowired PlatformTransactionManager transactionManager;

    SigningKeyStore store;
    Instant t0 = Instant.parse("2027-01-01T00:00:00Z");

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM idem_gate.signing_key");
        store = new SigningKeyStore(jdbc, new TransactionTemplate(transactionManager));
    }

    static SigningKey key(String kid, SigningKey.Status status, Instant createdAt) {
        return new SigningKey(kid, "RS256", "pub-" + kid, "sealed-" + kid, status, createdAt, status == SigningKey.Status.ACTIVE ? createdAt : null, null);
    }

    @Test
    @DisplayName("ACTIVE 는 하나, PENDING 도 하나 — 둘째 insert 는 false 이고 표는 그대로다")
    void onlyOneActiveAndOnePending() {
        assertThat(store.insert(key("a1", SigningKey.Status.ACTIVE, t0))).isTrue();
        assertThat(store.insert(key("a2", SigningKey.Status.ACTIVE, t0.plusSeconds(1)))).isFalse();
        assertThat(store.insert(key("p1", SigningKey.Status.PENDING, t0.plusSeconds(2)))).isTrue();
        assertThat(store.insert(key("p2", SigningKey.Status.PENDING, t0.plusSeconds(3)))).isFalse();

        assertThat(store.findAll()).extracting(SigningKey::kid).containsExactly("a1", "p1");
        assertThat(store.findAll().get(0).activatedAt()).isEqualTo(t0);
    }

    @Test
    @DisplayName("모르는 상태는 DB 가 거부한다(CHECK)")
    void unknownStatusIsRejected() {
        assertThatThrownBy(() -> jdbc.update("INSERT INTO idem_gate.signing_key (kid, algorithm, public_key, private_key_sealed, status, created_at) "
                + "VALUES ('x', 'RS256', 'p', 's', 'REVOKED', now())")).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("승격 — 예고 키가 서명 키가 되고 종전 키는 물린다. 두 번째 호출은 아무것도 하지 않는다")
    void promoteSwapsAtomically() {
        store.insert(key("old", SigningKey.Status.ACTIVE, t0));
        store.insert(key("next", SigningKey.Status.PENDING, t0.plusSeconds(10)));
        Instant at = t0.plusSeconds(100);

        assertThat(store.promote("next", at)).isTrue();
        assertThat(store.promote("next", at.plusSeconds(5))).isFalse();
        assertThat(store.promote("nope", at)).isFalse();

        List<SigningKey> rows = store.findAll();
        assertThat(rows).extracting(SigningKey::kid, SigningKey::status)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("old", SigningKey.Status.RETIRED), org.assertj.core.groups.Tuple.tuple("next", SigningKey.Status.ACTIVE));
        assertThat(rows.get(0).retiredAt()).isEqualTo(at);
        assertThat(rows.get(1).activatedAt()).isEqualTo(at);
    }

    @Test
    @DisplayName("두 인스턴스가 동시에 승격 — 하나만 이기고, 서명 키는 정확히 하나 남는다(늦은 쪽이 방금 올라간 키를 물리지 않는다)")
    void concurrentPromoteHasOneWinner() throws Exception {
        for (int round = 0; round < 20; round++) {
            jdbc.update("DELETE FROM idem_gate.signing_key");
            store.insert(key("old", SigningKey.Status.ACTIVE, t0));
            store.insert(key("next", SigningKey.Status.PENDING, t0.plusSeconds(10)));

            List<Boolean> results = inParallel(() -> store.promote("next", t0.plusSeconds(100)), () -> store.promote("next", t0.plusSeconds(101)));

            assertThat(results).as("round " + round).containsExactlyInAnyOrder(true, false);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM idem_gate.signing_key WHERE status = 'ACTIVE'", Integer.class)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT kid FROM idem_gate.signing_key WHERE status = 'ACTIVE'", String.class)).isEqualTo("next");
            assertThat(jdbc.queryForObject("SELECT status FROM idem_gate.signing_key WHERE kid = 'old'", String.class)).isEqualTo("RETIRED");
        }
    }

    @Test
    @DisplayName("두 인스턴스가 동시에 첫 기동 — 키는 하나만 생기고 둘 다 그 키로 서명한다. 개인키는 로컬 마스터 키로 봉인돼 있다")
    void concurrentFirstStartCreatesOneKey() throws Exception {
        String masterKey = Base64.getEncoder().encodeToString(CryptoProviders.current().randomBytes(32));
        TestClock clock = new TestClock(t0);
        for (int round = 0; round < 5; round++) {
            jdbc.update("DELETE FROM idem_gate.signing_key");
            SigningKeyRegistry a = new SigningKeyRegistry(store, new LocalMasterKeyKmsClient(masterKey, false), CryptoProviders.current(), IssuerKeyTestSupport.POLICY, clock);
            SigningKeyRegistry b = new SigningKeyRegistry(store, new LocalMasterKeyKmsClient(masterKey, false), CryptoProviders.current(), IssuerKeyTestSupport.POLICY, clock);

            inParallel(() -> { a.start(); return true; }, () -> { b.start(); return true; });

            List<SigningKey> rows = store.findAll();
            assertThat(rows).as("round " + round).hasSize(1);
            assertThat(a.current().kid()).isEqualTo(b.current().kid()).isEqualTo(rows.get(0).kid());
            String plain = Base64.getEncoder().encodeToString(a.current().privateKey().getEncoded());
            assertThat(rows.get(0).privateKeySealed()).startsWith("local:v1:").doesNotContain(plain.substring(0, 40));
        }
    }

    @Test
    @DisplayName("회전 한 바퀴를 실제 표에서 — 예고 → 전환 → 삭제. 물린 지 오래된 키만 지운다")
    void fullRotationOnRealTable() {
        String masterKey = Base64.getEncoder().encodeToString(CryptoProviders.current().randomBytes(32));
        TestClock clock = new TestClock(t0);
        SigningKeyRegistry registry = new SigningKeyRegistry(store, new LocalMasterKeyKmsClient(masterKey, false), CryptoProviders.current(), IssuerKeyTestSupport.POLICY, clock);
        registry.start();
        String first = registry.current().kid();

        clock.advance(Duration.ofDays(90));
        registry.tick();
        assertThat(store.findAll()).extracting(SigningKey::status).containsExactly(SigningKey.Status.ACTIVE, SigningKey.Status.PENDING);
        clock.advance(Duration.ofHours(24));
        registry.tick();
        String second = registry.current().kid();
        assertThat(second).isNotEqualTo(first);
        assertThat(store.findAll()).extracting(SigningKey::kid, SigningKey::status).containsExactly(
                org.assertj.core.groups.Tuple.tuple(first, SigningKey.Status.RETIRED), org.assertj.core.groups.Tuple.tuple(second, SigningKey.Status.ACTIVE));
        clock.advance(Duration.ofHours(23));
        registry.tick();
        assertThat(store.findAll()).hasSize(2);
        clock.advance(Duration.ofHours(2));
        registry.tick();
        assertThat(store.findAll()).extracting(SigningKey::kid).containsExactly(second);

        // 다시 기동한 인스턴스가 같은 마스터 키로 개인키를 푼다
        SigningKeyRegistry restarted = new SigningKeyRegistry(store, new LocalMasterKeyKmsClient(masterKey, false), CryptoProviders.current(), IssuerKeyTestSupport.POLICY, clock);
        restarted.start();
        assertThat(restarted.current().kid()).isEqualTo(second);
        assertThat(restarted.current().privateKey().getEncoded()).isEqualTo(registry.current().privateKey().getEncoded());
    }

    @SafeVarargs
    private static <T> List<T> inParallel(Callable<T>... tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.length);
        try {
            CyclicBarrier gate = new CyclicBarrier(tasks.length);
            List<Future<T>> futures = new java.util.ArrayList<>();
            for (Callable<T> t : tasks) futures.add(pool.submit(() -> { gate.await(); return t.call(); }));
            List<T> out = new java.util.ArrayList<>();
            for (Future<T> f : futures) out.add(f.get());
            return out;
        } finally {
            pool.shutdownNow();
        }
    }
}
