package io.github.hipstermin.idem.gate.issuer.login;

import io.github.hipstermin.idem.common.json.JsonMappers;
import io.github.hipstermin.idem.gate.issuer.hub.LoginOutcome;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.PoolException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import tools.jackson.databind.ObjectMapper;

/**
 * 로그인 왕복을 Redis 에 둔다(2.0 PR-2.0-2d-3) — 왕복을 시작한 인스턴스와 콜백을 받는 인스턴스가 달라도 로그인이 이어진다.
 *
 * <p>열쇠는 둘이다: 왕복({@code idem:gate:oidc:tx:{id}})과 그 결과({@code …:{id}:outcome}). 결과를 따로 두는 것은
 * "한 번만 붙인다" 를 값을 고쳐 쓰지 않고({@code SET NX}) 지키기 위해서다. 둘 다 왕복의 남은 수명만큼만 산다.
 * 열쇠의 {@code {id}} 는 해시 태그다 — 클러스터에서 두 열쇠가 같은 슬롯에 놓여야 한 스크립트로 다룰 수 있다.
 *
 * <ul>
 *   <li>{@link #attach}: 왕복이 살아 있을 때만, 결과가 없을 때만 — 한 스크립트로(살아 있는지 보고 붙이는 사이에 왕복이 꺼내지지 않게)</li>
 *   <li>{@link #take}: 왕복을 꺼내면서 지운다({@code GETDEL}) — 둘이 같이 꺼내도 한쪽만 받는다</li>
 * </ul>
 */
public class RedisLoginTxStore implements LoginTxStore {

    private static final Logger log = LoggerFactory.getLogger(RedisLoginTxStore.class);
    static final String KEY_PREFIX = "idem:gate:oidc:tx:";
    /** 저장소의 열쇠에 들어가는 값이다 — 꼴이 다른 것은 묻지도 넣지도 않는다 */
    private static final Pattern TX_ID = Pattern.compile("^[A-Za-z0-9_-]{20,64}$");
    private static final ObjectMapper OM = JsonMappers.lenient();

    /** KEYS[1] 왕복, KEYS[2] 결과, ARGV[1] 결과 JSON → 붙였으면 1 */
    private static final DefaultRedisScript<Long> ATTACH = new DefaultRedisScript<>("""
            local ttl = redis.call('PTTL', KEYS[1])
            if ttl <= 0 then return 0 end
            if redis.call('SET', KEYS[2], ARGV[1], 'NX', 'PX', ttl) then return 1 end
            return 0
            """, Long.class);

    private final StringRedisTemplate redis;
    private final Clock clock;

    public RedisLoginTxStore(StringRedisTemplate redis, Clock clock) {
        this.redis = redis;
        this.clock = clock;
    }

    /** 저장되는 왕복 — 결과는 따로 둔다 */
    private record Stored(String id, String bindingHash, String clientId, String query, java.time.Instant createdAt) {
    }

    @Override
    public void save(LoginTx tx) {
        if (!valid(tx.id())) throw new IllegalArgumentException("왕복 id 의 꼴이 올바르지 않다");
        String value = OM.writeValueAsString(new Stored(tx.id(), tx.bindingHash(), tx.clientId(), tx.query(), tx.createdAt()));
        reach(() -> {
            redis.opsForValue().set(key(tx.id()), value, TTL);
            return null;
        });
    }

    @Override
    public Optional<LoginTx> find(String id) {
        if (!valid(id)) return Optional.empty();
        return reach(() -> read(id, redis.opsForValue().get(key(id)), redis.opsForValue().get(outcomeKey(id))));
    }

    @Override
    public boolean attach(String id, LoginOutcome outcome) {
        if (!valid(id) || outcome == null) return false;
        String value = OM.writeValueAsString(outcome);
        Long attached = reach(() -> redis.execute(ATTACH, List.of(key(id), outcomeKey(id)), value));
        return attached != null && attached == 1L;
    }

    @Override
    public Optional<LoginTx> take(String id) {
        if (!valid(id)) return Optional.empty();
        return reach(() -> {
            String tx = redis.opsForValue().getAndDelete(key(id));            // 이긴 쪽만 왕복을 받는다
            if (tx == null) return Optional.empty();
            return read(id, tx, redis.opsForValue().getAndDelete(outcomeKey(id)));
        });
    }

    /** Redis 에 닿지 않은 것(연결 실패 · 시간 초과 · 풀 고갈)은 "없다" 가 아니다 — 부르는 쪽이 닫힌 쪽으로 실패하게 알린다 */
    private static <T> T reach(Supplier<T> call) {
        try {
            return call.get();
        } catch (DataAccessException | PoolException e) {
            throw new LoginStoreUnavailableException("로그인 왕복의 저장소(Redis)에 닿지 않는다 (" + e.getClass().getSimpleName() + ")", e);
        }
    }

    private Optional<LoginTx> read(String id, String tx, String outcome) {
        if (tx == null) return Optional.empty();
        try {
            Stored stored = OM.readValue(tx, Stored.class);
            if (stored.createdAt() == null || stored.createdAt().plus(TTL).isBefore(clock.instant())) return Optional.empty();
            LoginOutcome result = outcome == null ? null : OM.readValue(outcome, LoginOutcome.class);
            return Optional.of(new LoginTx(stored.id(), stored.bindingHash(), stored.clientId(), stored.query(), stored.createdAt(), result));
        } catch (RuntimeException e) {
            log.warn("로그인 왕복을 읽을 수 없어 버린다 ({})", e.getClass().getSimpleName());
            redis.delete(List.of(key(id), outcomeKey(id)));
            return Optional.empty();
        }
    }

    private static boolean valid(String id) {
        return id != null && TX_ID.matcher(id).matches();
    }

    static String key(String id) {
        return KEY_PREFIX + "{" + id + "}";
    }

    static String outcomeKey(String id) {
        return key(id) + ":outcome";
    }
}
