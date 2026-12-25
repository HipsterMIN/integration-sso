package io.github.hipstermin.idem.gate.issuer.limit;

import io.github.hipstermin.idem.common.web.ClientAddress;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;

/**
 * client 인증 실패를 주소별로 세어, 감사에 적는 수를 묶는다(2.0 PR-2.0-2e-4b).
 *
 * <p>client 인증은 인증 없이 시도할 수 있고, 실패 하나가 감사 행 하나가 된다(2e-4a) — 누구나 감사 표를 불릴 수 있다. 그래서 한 주소의
 * 실패는 분당 한도까지만 적는다. 넘긴 실패에도 답은 같다(401) — 적지만 않는다.
 *
 * <p><b>실패가 많다고 요청을 막지는 않는다.</b> 주소로 막으면 같은 주소(NAT)를 쓰는 다른 기관의 토큰 발급이 함께 막힌다 — 한 기관이
 * secret 을 잘못 넣은 것만으로. client 로 막으면 아무나 틀린 secret 을 보내 그 기관의 토큰 발급을 막을 수 있다(client 의 이름은 요청이
 * 적어 보내는 값이다). secret 은 서버가 만든 무작위 값이라 맞혀 보는 것으로는 닿지 않고, 요청의 수는 주소당 한도
 * ({@link IssuerRateLimitFilter})가 묶는다. 한 client 를 두드리는 것은 감사의 기관 실패 버스트 규칙이 본다.
 */
public class ClientAuthFailures {

    private static final Logger log = LoggerFactory.getLogger(ClientAuthFailures.class);

    static final String PREFIX = "idem:gate:issuer-rl:authfail:";

    private final WindowCounter counter;
    private final Clock clock;
    private final int auditedPerMinute;

    /** @param auditedPerMinute 한 주소의 실패를 분당 몇 건까지 감사에 적는가. 0 이하면 세지 않고 모두 적는다 */
    public ClientAuthFailures(WindowCounter counter, Clock clock, int auditedPerMinute) {
        this.counter = counter;
        this.clock = clock;
        this.auditedPerMinute = auditedPerMinute;
    }

    /**
     * 실패 하나를 세고, 이것을 감사에 적을지 답한다. 세지 못하면 적는다 — 감사를 잃는 쪽보다 행이 느는 쪽이 낫다
     * (세는 곳에 닿지 않는 동안은 요청 한도가 요청을 받지 않아, 여기까지 오는 요청이 드물다).
     */
    public boolean audited(String address) {
        if (auditedPerMinute <= 0) return true;
        long count;
        try {
            count = counter.increment(PREFIX + address + ":" + clock.instant().getEpochSecond() / 60, 70);
        } catch (RuntimeException e) {
            log.warn("client 인증 실패를 세지 못했다 — 감사에는 적는다(적는 수가 그만큼 묶이지 않는다) — {}", e.getMessage());
            return true;
        }
        if (count == auditedPerMinute + 1L) {
            log.warn("발급 엔진: 한 주소의 client 인증 실패가 분당 {}건을 넘겼다 — 이번 분의 나머지 실패는 감사에 적지 않는다(답은 그대로다) (address={})",
                    auditedPerMinute, address);
        }
        return count <= auditedPerMinute;
    }

    /**
     * client 인증의 실패 처리기를 고른다 — 인증을 마치지 못한 실패가 이번 분의 한도 안이면 적는 처리기, 넘겼으면 적지 않는 처리기.
     *
     * <p>세지 않고 언제나 적는 것은 {@code invalid_grant} 하나다 — secret 이 맞은 뒤에만 나는 오류다(코드 교환의 PKCE 검사. 프레임워크는
     * secret 을 본 다음에 한다). 그 밖은 전부 인증 전의 실패다: {@code invalid_client} 뿐 아니라 깨진 Basic 헤더 · 빈 secret · 두 번 온
     * {@code client_id} 의 {@code invalid_request} 도. 종전에는 {@code invalid_client} 만 세어, 인증 없이 보낸 깨진 헤더가 한도 없이
     * 감사 행을 만들었다(4차 점검 M2).
     *
     * @param recorded   적고 답하는 처리기
     * @param unrecorded 답만 하는 처리기(답은 같아야 한다)
     */
    public AuthenticationFailureHandler capping(AuthenticationFailureHandler recorded, AuthenticationFailureHandler unrecorded) {
        return (request, response, exception) -> {
            boolean authenticated = exception instanceof OAuth2AuthenticationException oauth
                    && OAuth2ErrorCodes.INVALID_GRANT.equals(oauth.getError().getErrorCode());
            AuthenticationFailureHandler handler = authenticated || audited(ClientAddress.of(request)) ? recorded : unrecorded;
            handler.onAuthenticationFailure(request, response, exception);
        };
    }
}
