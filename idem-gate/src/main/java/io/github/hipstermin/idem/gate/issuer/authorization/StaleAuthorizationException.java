package io.github.hipstermin.idem.gate.issuer.authorization;

import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;

/**
 * 인가 상태가 읽은 뒤에 바뀌었다 — 같은 코드나 refresh 토큰이 동시에 두 번 쓰였거나, 그사이 세션이 끝났다.
 *
 * <p>프레임워크의 엔드포인트는 {@link OAuth2AuthenticationException} 을 오류 응답으로 바꾼다. client 가 보는 것은
 * {@code invalid_grant} 다 — "그 코드(또는 refresh 토큰)는 이미 쓰였다" 와 같은 답이다.
 */
public class StaleAuthorizationException extends OAuth2AuthenticationException {

    private static final long serialVersionUID = 1L;

    private final String authorizationId;

    public StaleAuthorizationException(String authorizationId) {
        super(OAuth2ErrorCodes.INVALID_GRANT);
        this.authorizationId = authorizationId;
    }

    public String authorizationId() {
        return authorizationId;
    }
}
