package io.github.hipstermin.idem.gate.issuer.limit;

import io.github.hipstermin.idem.common.web.ClientAddress;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 발급 엔진 엔드포인트의 요청 한도(2.0 PR-2.0-2e-4b, {@code docs/oidc-issuer-design.md} §7.2).
 *
 * <ul>
 *   <li>요청을 보낸 쪽의 주소({@link ClientAddress})마다 초당 · 분당 수를 센다. 넘기면 429 와 {@code Retry-After} 다.</li>
 *   <li>세는 곳(Redis)에 닿지 않으면 503 이다 — 세지 못하는 채로 열어 두지 않는다(로그인 왕복의 저장소와 같은 쪽).</li>
 * </ul>
 *
 * <p>보안 필터 체인보다 먼저 돈다 — 한도를 넘긴 요청은 client 인증(secret 해시 비교)과 서명에 닿지 않는다.
 * client 인증 실패가 많다고 막지는 않는다 — 까닭은 {@link ClientAuthFailures}.
 */
public class IssuerRateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(IssuerRateLimitFilter.class);

    static final String SEC_PREFIX = "idem:gate:issuer-rl:sec:";
    static final String MIN_PREFIX = "idem:gate:issuer-rl:min:";

    /** 발급 엔진이 밖에 여는 경로 — 프레임워크의 기본 경로, 우리 로그아웃 엔드포인트, 로그인에서 돌아오는 경로. */
    static final Set<String> LIMITED = Set.of("/oauth2/authorize", "/oauth2/token", "/oauth2/introspect", "/oauth2/revoke", "/oauth2/jwks",
            "/userinfo", "/connect/logout", "/oidc/login/callback", "/.well-known/openid-configuration");

    private final WindowCounter counter;
    private final IssuerRateLimitProperties props;
    private final Clock clock;

    public IssuerRateLimitFilter(WindowCounter counter, IssuerRateLimitProperties props, Clock clock) {
        this.counter = counter;
        this.props = props;
        this.clock = clock;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !props.enabled() || !LIMITED.contains(path(request));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = path(request);
        String address = ClientAddress.of(request);
        long now = clock.instant().getEpochSecond();
        try {
            // 넘긴 것은 창마다 한 번만 적는다 — 거절한 요청마다 적으면 로그가 요청의 수만큼 는다
            long second = counter.increment(SEC_PREFIX + address + ":" + now, 2);
            if (second > props.perSecond()) {
                if (second == props.perSecond() + 1L) {
                    log.warn("발급 엔진 한도: 초당 {}건을 넘겼다 (address={}, path={})", props.perSecond(), address, path);
                }
                reject(response, 1);
                return;
            }
            long minute = counter.increment(MIN_PREFIX + address + ":" + now / 60, 70);
            if (minute > props.perMinute()) {
                if (minute == props.perMinute() + 1L) {
                    log.warn("발급 엔진 한도: 분당 {}건을 넘겼다 — 이번 분의 나머지 요청을 받지 않는다 (address={}, path={})", props.perMinute(), address, path);
                }
                reject(response, (int) (60 - now % 60));
                return;
            }
        } catch (RuntimeException e) {
            log.error("발급 엔진 한도: 수를 세는 곳에 닿지 않는다 — 요청을 받지 않는다(503) (address={}, path={}, 까닭={})", address, path, e.getMessage());
            answer(response, HttpStatus.SERVICE_UNAVAILABLE, 5, "temporarily_unavailable", "rate limit backend unavailable");
            return;
        }
        chain.doFilter(request, response);
    }

    private static void reject(HttpServletResponse response, int retryAfterSeconds) throws IOException {
        answer(response, HttpStatus.TOO_MANY_REQUESTS, retryAfterSeconds, "rate_limited", "too many requests");
    }

    private static void answer(HttpServletResponse response, HttpStatus status, int retryAfterSeconds, String error, String description)
            throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Retry-After", String.valueOf(Math.max(1, retryAfterSeconds)));
        response.setHeader("Cache-Control", "no-store");
        response.getWriter().write("{\"error\":\"" + error + "\",\"error_description\":\"" + description + "\"}");
    }

    /** 컨테이너가 풀어 놓은 경로 — 퍼센트 인코딩으로 적은 경로도 같은 자리로 본다(보안 체인의 경로 대조와 같게). */
    private static String path(HttpServletRequest request) {
        String servletPath = request.getServletPath();
        String pathInfo = request.getPathInfo();
        return pathInfo == null ? servletPath : servletPath + pathInfo;
    }
}
