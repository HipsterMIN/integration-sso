package io.github.hipstermin.idem.gate.issuer.token;

import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenIntrospection;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2TokenIntrospectionAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;

/**
 * introspect 는 <b>호출한 client 의 토큰</b>에만 답한다. 프레임워크의 처리기는 누구의 토큰인지 보지 않는다 — 다른 서비스의 토큰을
 * 넣어도 그 claim(그 서비스에 내준 {@code sub} 포함)을 준다. 남의 토큰이면 "모르는 토큰" 과 같은 답({@code active: false})을 준다.
 */
public class OwnTokenIntrospection implements AuthenticationProvider {

    private final AuthenticationProvider delegate;

    public OwnTokenIntrospection(AuthenticationProvider delegate) {
        this.delegate = delegate;
    }

    @Override
    public Authentication authenticate(Authentication authentication) {
        Authentication result = delegate.authenticate(authentication);
        if (result instanceof OAuth2TokenIntrospectionAuthenticationToken introspected && introspected.getTokenClaims().isActive()
                && introspected.getPrincipal() instanceof OAuth2ClientAuthenticationToken caller) {
            RegisteredClient client = caller.getRegisteredClient();
            if (client == null || !client.getClientId().equals(introspected.getTokenClaims().getClientId())) {
                return new OAuth2TokenIntrospectionAuthenticationToken(introspected.getToken(), caller,
                        OAuth2TokenIntrospection.builder().build());
            }
        }
        return result;
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return delegate.supports(authentication);
    }
}
