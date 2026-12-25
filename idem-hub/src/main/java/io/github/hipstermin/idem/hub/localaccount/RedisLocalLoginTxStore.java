package io.github.hipstermin.idem.hub.localaccount;

import io.github.hipstermin.idem.common.json.JsonMappers;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * 아이디 · 비밀번호 로그인의 상태 — {@code idem:hub:local-login:tx:{txId}}, 2단계 코드의 소비 표시 —
 * {@code idem:hub:local-login:totp:{accountId}:{step}}(2.0 PR-2.0-2f-2). Redis 오류는 예외로 올라간다(닫는 쪽: 로그인이 되지 않는다).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RedisLocalLoginTxStore implements LocalLoginTxStore {

    static final String TX_PREFIX = "idem:hub:local-login:tx:";
    static final String TOTP_PREFIX = "idem:hub:local-login:totp:";
    private static final ObjectMapper OM = JsonMappers.lenient();

    private final StringRedisTemplate redis;

    @Override
    public void save(LocalLoginTx tx) {
        Duration left = Duration.between(Instant.now(), tx.expiresAt());
        if (left.isNegative() || left.isZero()) {
            redis.delete(TX_PREFIX + tx.txId());
            return;
        }
        try {
            redis.opsForValue().set(TX_PREFIX + tx.txId(), OM.writeValueAsString(tx), left);
        } catch (RuntimeException e) {
            throw new IllegalStateException("로그인 상태 저장 실패", e);
        }
    }

    @Override
    public Optional<LocalLoginTx> find(String txId) {
        if (txId == null || txId.isBlank() || txId.length() > 80) return Optional.empty();
        String json = redis.opsForValue().get(TX_PREFIX + txId);
        if (json == null) return Optional.empty();
        try {
            return Optional.of(OM.readValue(json, LocalLoginTx.class));
        } catch (RuntimeException e) {
            log.warn("[LocalLogin] 로그인 상태 해석 실패 — 폐기: tx={} err={}", txId, e.getMessage());
            redis.delete(TX_PREFIX + txId);
            return Optional.empty();
        }
    }

    @Override
    public boolean delete(String txId) {
        return Boolean.TRUE.equals(redis.delete(TX_PREFIX + txId));
    }

    @Override
    public boolean consumeTotpStep(String accountId, long step, Duration ttl) {
        return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(TOTP_PREFIX + accountId + ":" + step, "1", ttl));
    }
}
