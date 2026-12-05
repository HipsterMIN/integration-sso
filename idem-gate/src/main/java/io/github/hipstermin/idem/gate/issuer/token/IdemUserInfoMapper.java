package io.github.hipstermin.idem.gate.issuer.token;

import io.github.hipstermin.idem.gate.issuer.hub.AccessCheck;
import io.github.hipstermin.idem.gate.issuer.hub.HubGateway;
import io.github.hipstermin.idem.gate.issuer.hub.HubUnavailableException;
import io.github.hipstermin.idem.gate.issuer.login.IdemUserAuthentication;
import java.security.Principal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.oidc.OidcUserInfo;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.oidc.authentication.OidcUserInfoAuthenticationContext;

/**
 * userinfo 의 내용({@code docs/oidc-issuer-design.md} §3.4) — {@code sub} 와 hub 가 지금 답한 {@code idem_*}.
 * 저장해 둔 값을 내주지 않는다: 요청마다 hub 에 다시 묻고, 그사이 막힌 사용자에게는 답하지 않는다({@code invalid_token}).
 */
public class IdemUserInfoMapper implements Function<OidcUserInfoAuthenticationContext, OidcUserInfo> {

    private static final Logger log = LoggerFactory.getLogger(IdemUserInfoMapper.class);

    private final HubGateway hub;

    public IdemUserInfoMapper(HubGateway hub) {
        this.hub = hub;
    }

    @Override
    public OidcUserInfo apply(OidcUserInfoAuthenticationContext context) {
        OAuth2Authorization authorization = context.getAuthorization();
        if (!(authorization.getAttribute(Principal.class.getName()) instanceof IdemUserAuthentication user)) {
            throw new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_TOKEN);
        }
        AccessCheck check;
        try {
            check = hub.checkAccess(authorization.getRegisteredClientId(), user.login(), false);     // userinfo 는 세션을 미루지 않는다
        } catch (HubUnavailableException e) {
            log.warn("hub 에 닿지 않아 userinfo 를 재판정하지 못했다 (client={}): {}", authorization.getRegisteredClientId(), e.getMessage());
            throw new OAuth2AuthenticationException(new OAuth2Error(TemporarilyUnavailable.ERROR_CODE));
        }
        if (!check.allowed()) {
            throw new OAuth2AuthenticationException(new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN, check.denyCode(), null));
        }
        Map<String, Object> claims = new LinkedHashMap<>(check.claims());
        claims.put("sub", authorization.getPrincipalName());            // hub 의 답이 sub 를 덮어쓰지 못한다
        return new OidcUserInfo(claims);
    }
}
