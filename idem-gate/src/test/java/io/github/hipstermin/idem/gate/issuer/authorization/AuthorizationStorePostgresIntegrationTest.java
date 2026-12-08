package io.github.hipstermin.idem.gate.issuer.authorization;

import static io.github.hipstermin.idem.gate.issuer.authorization.AuthorizationTestSupport.login;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.hipstermin.idem.gate.issuer.login.UserLogin;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AccessTokenAuthenticationToken;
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
 * 인가 상태 저장소를 <b>실제 PostgreSQL</b>(Flyway V8 적용)에서 검사한다.
 * <ul>
 *   <li>메모리 대역과 같은 약속 전부({@link AuthorizationServiceContract}) — SQL·JSONB·타임스탬프를 거쳐도 프레임워크 흐름이 돈다.</li>
 *   <li>메모리로는 볼 수 없는 것 — 여러 gate 인스턴스가 같은 줄을 두고 다투는 경합(스레드로 만든다), 유일 인덱스, 정리의 {@code SKIP LOCKED}.</li>
 * </ul>
 * {@code @Tag("integration")} — {@code ./gradlew :idem-gate:integrationTest}(Docker 필요).
 */
@Tag("integration")
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)     // 스레드들이 서로의 커밋을 봐야 한다 — 테스트 트랜잭션으로 감싸지 않는다
@DisplayName("인가 상태 저장소 — PostgreSQL: 프레임워크 흐름, 동시 교환·동시 회전·세션 종료와의 경합, 유일 인덱스, 동시 정리")
class AuthorizationStorePostgresIntegrationTest extends AuthorizationServiceContract {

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

    static final int THREADS = 6;

    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactionManager;

    private ReadTogetherStore store;

    @Override
    ReadTogetherStore store() {
        if (store == null) store = new ReadTogetherStore(jdbc, new TransactionTemplate(transactionManager));
        return store;
    }

    /**
     * 실제 저장소 그대로다. 하나만 더 한다 — refresh 토큰으로 줄을 읽은 요청들을 <b>모두가 읽을 때까지</b> 세워 둘 수 있다.
     * 이긴 쪽이 저장을 마친 뒤에 읽은 요청은 줄을 찾지 못해 재사용으로 읽힌다(2e-1 — 그 인가 상태가 끝난다).
     * "같은 순간" 을 보려면 읽기가 겹쳐야 하는데, 스레드를 같이 풀어 주는 것만으로는 그것이 보장되지 않는다.
     */
    static final class ReadTogetherStore extends AuthorizationStore {

        private volatile CyclicBarrier refreshReaders;

        ReadTogetherStore(JdbcTemplate jdbc, TransactionTemplate tx) {
            super(jdbc, tx);
        }

        /** 지금부터 refresh 토큰으로 읽는 요청 {@code parties} 개는 서로를 기다렸다가 함께 나간다. */
        void holdRefreshReaders(int parties) {
            refreshReaders = new CyclicBarrier(parties);
        }

        void release() {
            refreshReaders = null;
        }

        @Override
        AuthorizationRow findByTokenHash(String hash, TokenKind kind) {
            AuthorizationRow row = super.findByTokenHash(hash, kind);
            CyclicBarrier barrier = refreshReaders;
            if (barrier != null && kind == TokenKind.REFRESH) {
                try {
                    barrier.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException | BrokenBarrierException | TimeoutException e) {
                    throw new IllegalStateException("refresh 요청들의 읽기를 맞추지 못했다", e);
                }
            }
            return row;
        }
    }

    @Override
    String dump() {
        List<String> lines = new ArrayList<>(jdbc.queryForList("SELECT row_to_json(a)::text FROM idem_gate.oidc_authorization a", String.class));
        lines.addAll(jdbc.queryForList("SELECT row_to_json(c)::text FROM idem_gate.oidc_refresh_consumed c", String.class));
        return String.join("\n", lines);
    }

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM idem_gate.oidc_authorization");            // 물러난 refresh 해시는 외래 키가 함께 지운다
        assertThat(jdbc.queryForObject("SELECT count(*) FROM idem_gate.oidc_refresh_consumed", Integer.class)).isZero();
    }

    /** 스레드 여럿이 같은 순간에 같은 일을 한다. 거절(OAuth 오류)은 null 로, 그 밖의 예외는 그대로 던진다. */
    private <T> List<T> race(int threads, Callable<T> work) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CyclicBarrier start = new CyclicBarrier(threads);
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    AuthorizationTestSupport.bindIssuer();
                    try {
                        start.await();
                        return work.call();
                    } catch (OAuth2AuthenticationException rejected) {
                        assertThat(rejected.getError().getErrorCode()).isEqualTo("invalid_grant");
                        return null;
                    } finally {
                        AuthorizationTestSupport.unbindIssuer();
                    }
                }));
            }
            List<T> results = new ArrayList<>();
            for (Future<T> f : futures) results.add(f.get());
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("같은 코드를 여러 인스턴스가 동시에 교환해도 토큰 묶음은 하나만 나간다 — 나머지는 invalid_grant")
    void concurrentCodeExchangeIssuesOneTokenSet() throws Exception {
        for (int round = 0; round < 15; round++) {
            String code = flow.authorize(flow.clientA, login("u" + round, "svc-a", "sid-" + round), "n", VERIFIER);

            List<OAuth2AccessTokenAuthenticationToken> results = race(THREADS, () -> flow.exchange(flow.clientA, code, VERIFIER));

            List<OAuth2AccessTokenAuthenticationToken> winners = results.stream().filter(Objects::nonNull).toList();
            assertThat(winners).as("round %d", round).hasSize(1);
            AuthorizationRow row = store().findByTokenHash(AuthorizationMapping.hash(code), TokenKind.CODE);
            // 줄에 있는 것은 이긴 쪽의 토큰이다 — 진 쪽이 만든 토큰은 어디에도 남지 않았다
            assertThat(row.access().hash()).isEqualTo(AuthorizationMapping.hash(winners.get(0).getAccessToken().getTokenValue()));
            assertThat(row.refresh().hash()).isEqualTo(AuthorizationMapping.hash(winners.get(0).getRefreshToken().getTokenValue()));
            assertThat(row.code().invalidated()).isTrue();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM idem_gate.oidc_authorization", Integer.class)).isEqualTo(15);
    }

    @Test
    @DisplayName("같은 refresh 토큰을 같은 순간에 써도 다음 토큰은 하나만 나간다 — 물러난 해시는 한 번만 기록되고, 진 쪽은 거절될 뿐 재사용으로 읽히지 않는다")
    void concurrentRefreshIssuesOneSuccessor() throws Exception {
        for (int round = 0; round < 15; round++) {
            Issued issued = issue(flow.clientA, login("u" + round, "svc-a", "sid-" + round), "n");

            // 모두가 같은 줄을 읽은 뒤에 저장을 겨룬다. 이긴 쪽이 끝난 뒤에 읽은 요청은 재사용이다 — 그쪽은 약속 테스트가 본다
            // (reusedRefreshTokenRevokesTheWholeAuthorization). 읽기를 맞추지 않으면 어느 쪽이 될지가 스레드가 도는 순서에 달린다
            store().holdRefreshReaders(THREADS);
            List<OAuth2AccessTokenAuthenticationToken> results;
            try {
                results = race(THREADS, () -> flow.refresh(flow.clientA, issued.refresh()));
            } finally {
                store().release();
            }

            List<OAuth2AccessTokenAuthenticationToken> winners = results.stream().filter(Objects::nonNull).toList();
            assertThat(winners).as("round %d", round).hasSize(1);
            AuthorizationRow row = store().findById(issued.authorizationId());
            assertThat(row.refresh().hash()).isEqualTo(AuthorizationMapping.hash(winners.get(0).getRefreshToken().getTokenValue()));
            assertThat(row.version()).as("round %d", round).isEqualTo(3);        // 인가 → 교환 → 회전 한 번. 폐기는 없었다
            assertThat(row.refresh().invalidated()).as("round %d", round).isFalse();
            assertThat(jdbc.queryForList("SELECT token_hash FROM idem_gate.oidc_refresh_consumed WHERE authorization_id = ?",
                    String.class, issued.authorizationId())).containsExactly(AuthorizationMapping.hash(issued.refresh()));
            // 이긴 쪽의 토큰은 쓸 수 있다
            assertThat(flow.refresh(flow.clientA, winners.get(0).getRefreshToken().getTokenValue()).getRefreshToken()).isNotNull();
        }
    }

    @Test
    @DisplayName("세션 종료와 refresh 가 겹쳐도 끝난 세션의 토큰이 되살아나지 않는다 — 어느 쪽이 먼저든 줄은 폐기된 채로 남는다")
    void sessionRevocationIsNeverUndoneByAConcurrentRefresh() throws Exception {
        for (int round = 0; round < 25; round++) {
            String sid = "sid-" + round;
            Issued issued = issue(flow.clientA, login("u" + round, "svc-a", sid), "n");
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                CyclicBarrier start = new CyclicBarrier(2);
                Future<OAuth2AccessTokenAuthenticationToken> refreshing = pool.submit(() -> {
                    AuthorizationTestSupport.bindIssuer();
                    try {
                        start.await();
                        return flow.refresh(flow.clientA, issued.refresh());
                    } catch (OAuth2AuthenticationException rejected) {
                        return null;
                    } finally {
                        AuthorizationTestSupport.unbindIssuer();
                    }
                });
                Future<Integer> revoking = pool.submit(() -> {
                    start.await();
                    return service.revokeSession(sid);
                });
                OAuth2AccessTokenAuthenticationToken refreshed = refreshing.get();
                assertThat(revoking.get()).as("round %d", round).isEqualTo(1);

                AuthorizationRow row = store().findById(issued.authorizationId());
                assertThat(row.refresh().invalidated()).as("round %d refresh", round).isTrue();
                assertThat(row.access().invalidated()).as("round %d access", round).isTrue();
                if (refreshed != null) {                                         // refresh 가 먼저 끝났다 — 그때 받은 토큰도 이제 죽었다
                    String newRefresh = refreshed.getRefreshToken().getTokenValue();
                    assertOAuthError("invalid_grant", () -> flow.refresh(flow.clientA, newRefresh));
                    assertThat(flow.introspect(flow.clientA, refreshed.getAccessToken().getTokenValue()).isActive()).isFalse();
                }
                assertOAuthError("invalid_grant", () -> flow.refresh(flow.clientA, issued.refresh()));
            } finally {
                pool.shutdownNow();
            }
        }
    }

    @Test
    @DisplayName("같은 토큰 해시가 두 줄에 들어가지 못한다 — 유일 인덱스")
    void sameTokenHashCannotLiveInTwoRows() {
        String code = flow.authorize(flow.clientA, login("kim", "svc-a", "sid-1"), "n", VERIFIER);
        AuthorizationRow row = store().findByTokenHash(AuthorizationMapping.hash(code), TokenKind.CODE);
        AuthorizationRow copy = new AuthorizationRow("another-id", 0, row.registeredClientId(), row.clientId(), row.login(),
                row.authorizationUri(), row.redirectUri(), row.requestScopes(), row.nonce(), row.codeChallenge(), row.codeChallengeMethod(),
                row.authorizedScopes(), row.code(), null, null, null, row.expiresAt());

        assertThat(store().insert(copy, Instant.now())).isFalse();
        assertThat(store().insert(row, Instant.now())).isFalse();                // 같은 id
        assertThat(jdbc.queryForObject("SELECT count(*) FROM idem_gate.oidc_authorization", Integer.class)).isEqualTo(1);
    }

    @Test
    @DisplayName("여러 인스턴스가 동시에 정리해도 서로 기다리지 않고, 만료된 줄을 정확히 한 번씩 지운다")
    void concurrentCleanupsDeleteEachExpiredRowOnce() throws Exception {
        int expired = 120;
        for (int i = 0; i < expired; i++) {
            flow.authorize(flow.clientA, login("u" + i, "svc-a", "sid-" + i), "n", VERIFIER);     // 교환하지 않은 코드(60초)
        }
        Issued kept = issue(flow.clientA, login("kim", "svc-a", "sid-kept"), "n");
        Clock later = Clock.fixed(Instant.now().plus(Duration.ofMinutes(2)), ZoneOffset.UTC);

        List<Integer> deleted = race(4, () -> new AuthorizationCleanup(store(), later, 10).run());

        assertThat(deleted.stream().mapToInt(Integer::intValue).sum()).isEqualTo(expired);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM idem_gate.oidc_authorization", Integer.class)).isEqualTo(1);
        assertThat(service.findById(kept.authorizationId())).isNotNull();
    }

    @Test
    @DisplayName("정리의 묶음 상한은 실행 계획에 달려 있지 않다 — 표가 비어 있을 때 선 계획이 연결에 남아 있어도 정한 수만 지운다")
    void cleanupKeepsItsBatchLimitUnderAPlanMadeForAnEmptyTable() {
        // 감사 줄의 집기와 같은 조건이다(IssuerAuditStorePostgresIntegrationTest) — 빈 표의 통계, 서버에 준비된 문장(드라이버는 같은 문장의
        // 다섯 번째 실행부터), 값과 무관한 계획. 그 계획은 고르는 SELECT 를 바깥 줄마다 다시 돌린다
        SingleConnectionDataSource one = new SingleConnectionDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword(), true);
        try {
            JdbcTemplate single = new JdbcTemplate(one);
            AuthorizationStore cleaner = new AuthorizationStore(single, new TransactionTemplate(new DataSourceTransactionManager(one)));
            single.execute("VACUUM ANALYZE idem_gate.oidc_authorization");
            single.execute("SET plan_cache_mode = force_generic_plan");
            for (int i = 0; i < 6; i++) assertThat(cleaner.deleteExpired(Instant.now(), 3)).isZero();
            for (int i = 0; i < 10; i++) {
                flow.authorize(flow.clientA, login("u" + i, "svc-a", "sid-" + i), "n", VERIFIER);     // 교환하지 않은 코드(60초)
            }
            Instant later = Instant.now().plus(Duration.ofMinutes(2));

            assertThat(cleaner.deleteExpired(later, 3)).isEqualTo(3);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM idem_gate.oidc_authorization", Integer.class)).isEqualTo(7);
            assertThat(cleaner.deleteExpired(later, 100)).isEqualTo(7);
            // 이 테스트가 보려는 조건이 맞았는가 — 지우는 문장이 서버에 준비돼 있고, 값과 무관한 계획으로 돌았다
            assertThat(single.queryForObject("SELECT COALESCE(SUM(generic_plans), 0) FROM pg_prepared_statements "
                    + "WHERE statement LIKE '%oidc_authorization%SKIP LOCKED%'", Long.class)).isGreaterThanOrEqualTo(2);
        } finally {
            one.destroy();
        }
    }

    @Test
    @DisplayName("줄의 모양 — 해시는 43자, claim 은 JSONB, 시각은 타임스탬프. 주체는 열에 있다")
    void rowShapeInTheDatabase() {
        UserLogin login = login("kim", "svc-a", "sid-1");
        Issued t = issue(flow.clientA, login, "nonce-1");

        var row = jdbc.queryForMap("SELECT length(code_hash) AS code_len, length(access_hash) AS access_len, "
                + "length(refresh_hash) AS refresh_len, length(id_token_hash) AS id_len, "
                + "jsonb_typeof(access_claims) AS access_type, access_claims ->> 'sub' AS access_sub, "
                + "jsonb_typeof(access_claims -> 'exp') AS exp_type, id_token_claims ->> 'sid' AS id_sid, "
                + "jsonb_typeof(id_token_claims -> 'auth_time') AS auth_time_type, "
                + "principal_name, user_id, service_code, sid, auth_level, provider_code, "
                + "extract(epoch FROM auth_time)::bigint AS auth_time, request_scopes, authorized_scopes, access_scopes, "
                + "expires_at = refresh_expires_at AS expires_with_refresh, created_at <= updated_at AS ordered "
                + "FROM idem_gate.oidc_authorization WHERE id = ?", t.authorizationId());

        assertThat(row).containsEntry("code_len", 43).containsEntry("access_len", 43).containsEntry("refresh_len", 43).containsEntry("id_len", 43)
                .containsEntry("access_type", "object").containsEntry("access_sub", login.subject()).containsEntry("exp_type", "number")
                .containsEntry("id_sid", "sid-1").containsEntry("auth_time_type", "number")
                .containsEntry("principal_name", login.subject()).containsEntry("user_id", login.userId())
                .containsEntry("service_code", "svc-a").containsEntry("sid", "sid-1").containsEntry("auth_level", "L2")
                .containsEntry("provider_code", "LOCAL_PASSWORD").containsEntry("auth_time", login.authTime().getEpochSecond())
                .containsEntry("request_scopes", "openid profile").containsEntry("authorized_scopes", "openid profile")
                .containsEntry("access_scopes", "openid profile").containsEntry("expires_with_refresh", true).containsEntry("ordered", true);
    }
}
