package io.github.hipstermin.idem.hub.oidc.logout;

import io.github.hipstermin.idem.common.json.JsonMappers;
import java.time.Duration;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * 로그아웃 요청의 저장소 — {@code idem:oidc:logout:{requestId}} (10분). 확인 화면을 보는 동안 남아 있고, 답하면 지운다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OidcLogoutRequestStore {

    static final String KEY_PREFIX = "idem:oidc:logout:";
    public static final Duration TTL = Duration.ofMinutes(10);
    private static final ObjectMapper OM = JsonMappers.lenient();

    private final StringRedisTemplate redis;

    public void save(OidcLogoutRequest request) {
        try {
            redis.opsForValue().set(KEY_PREFIX + request.requestId(), OM.writeValueAsString(request), TTL);
        } catch (RuntimeException e) {
            throw new IllegalStateException("로그아웃 요청 저장 실패", e);
        }
    }

    /**
     * 남아 있는 요청만 고쳐 쓴다 — 그사이 꺼내 간(답한) 요청을 되살리지 않는다.
     *
     * @return 고쳐 썼으면 true
     */
    public boolean update(OidcLogoutRequest request) {
        try {
            return Boolean.TRUE.equals(redis.opsForValue().setIfPresent(KEY_PREFIX + request.requestId(), OM.writeValueAsString(request), TTL));
        } catch (RuntimeException e) {
            throw new IllegalStateException("로그아웃 요청 저장 실패", e);
        }
    }

    /** 읽기만 한다 — 확인 화면을 그릴 때. */
    public Optional<OidcLogoutRequest> find(String requestId) {
        if (!usable(requestId)) return Optional.empty();
        return read(redis.opsForValue().get(KEY_PREFIX + requestId));
    }

    /** 꺼내면서 지운다 — <b>한 번만</b>. 같은 요청으로 두 번 답하지 못한다(새로고침 · 두 번 누르기). */
    public Optional<OidcLogoutRequest> take(String requestId) {
        if (!usable(requestId)) return Optional.empty();
        return read(redis.opsForValue().getAndDelete(KEY_PREFIX + requestId));
    }

    private static boolean usable(String requestId) {
        return requestId != null && !requestId.isBlank() && requestId.length() <= 64;
    }

    private static Optional<OidcLogoutRequest> read(String json) {
        if (json == null) return Optional.empty();
        try {
            return Optional.of(OM.readValue(json, OidcLogoutRequest.class));
        } catch (RuntimeException e) {
            log.warn("[OidcLogout] 로그아웃 요청 해석 실패 — 없는 것으로 본다: err={}", e.getMessage());
            return Optional.empty();
        }
    }
}
