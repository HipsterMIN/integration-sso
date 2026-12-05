package io.github.hipstermin.idem.hub.oidc.login;

import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import io.github.hipstermin.idem.common.json.JsonMappers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * 표준 OIDC 로그인의 결과를 1회용 코드에 묶어 둔다 — {@code idem:oidc:login-result:{코드의 해시}} (60초).
 *
 * <p>코드는 브라우저의 주소에 실려 gate 로 간다. 그래서 짧게 살고, 한 번만 꺼내지고(꺼내는 것과 지우는 것이 한 동작이다),
 * 저장소에는 코드가 아니라 그 해시가 열쇠로 남는다(저장소를 본 쪽이 살아 있는 코드를 얻지 못한다).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OidcLoginResultStore {

    static final String KEY_PREFIX = "idem:oidc:login-result:";
    public static final Duration TTL = Duration.ofSeconds(60);
    private static final ObjectMapper OM = JsonMappers.lenient();

    private final StringRedisTemplate redis;

    /** 결과를 넣고 그것과 바꿀 1회용 코드를 돌려준다. */
    public String put(OidcLoginOutcome outcome) {
        String code = CryptoProviders.current().randomToken(32);
        try {
            redis.opsForValue().set(key(code), OM.writeValueAsString(outcome), TTL);
        } catch (RuntimeException e) {
            throw new IllegalStateException("로그인 결과 저장 실패", e);
        }
        return code;
    }

    /**
     * 코드를 결과와 바꾼다 — <b>한 번만</b>. 꺼낸 결과의 {@code tx} 가 낸 것과 다르면 주지 않는다(그 코드는 이미 지워졌다 —
     * 다른 왕복의 코드를 끼워 넣어 본 것이므로 다시 쓸 수 없게 둔다).
     */
    public Optional<OidcLoginOutcome> take(String tx, String code) {
        if (tx == null || code == null || code.isBlank() || code.length() > 128) return Optional.empty();
        String json = redis.opsForValue().getAndDelete(key(code));
        if (json == null) return Optional.empty();
        OidcLoginOutcome outcome;
        try {
            outcome = OM.readValue(json, OidcLoginOutcome.class);
        } catch (RuntimeException e) {
            log.warn("[OidcLogin] 로그인 결과 해석 실패 — 폐기: err={}", e.getMessage());
            return Optional.empty();
        }
        if (!CryptoProviders.current().constantTimeEquals(tx, outcome.tx())) {
            log.warn("[OidcLogin] 코드와 왕복 식별자가 맞지 않는다 — 코드를 폐기했다");
            return Optional.empty();
        }
        return Optional.of(outcome);
    }

    private static String key(String code) {
        return KEY_PREFIX + CryptoProviders.current().sha256Base64Url(code.getBytes(StandardCharsets.UTF_8));
    }
}
