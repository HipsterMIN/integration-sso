package io.github.hipstermin.idem.gate.issuer.token;

import io.github.hipstermin.idem.gate.issuer.login.UserLogin;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;

/**
 * hub 가 토큰 요청을 거부했다 — 그사이 세션이 끝났거나 사용자가 막혔거나 할당이 풀렸다. RP 에는 종전대로 {@code invalid_grant} 다.
 * 누구의 어느 세션인지를 싣고 간다 — 토큰 엔드포인트의 실패 처리가 감사에 적는다(2.0 PR-2.0-2e-4a).
 */
public class AccessDeniedByHub extends OAuth2AuthenticationException {

    private static final long serialVersionUID = 1L;

    private final UserLogin login;
    private final String authorizationId;

    public AccessDeniedByHub(OAuth2Error error, UserLogin login, String authorizationId) {
        super(error);
        this.login = login;
        this.authorizationId = authorizationId;
    }

    public UserLogin login() {
        return login;
    }

    /** 그 요청의 인가 상태. 모르면 null. */
    public String authorizationId() {
        return authorizationId;
    }
}
