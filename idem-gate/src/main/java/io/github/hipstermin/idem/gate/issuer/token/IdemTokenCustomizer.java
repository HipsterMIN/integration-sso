package io.github.hipstermin.idem.gate.issuer.token;

import io.github.hipstermin.idem.gate.issuer.hub.AccessCheck;
import io.github.hipstermin.idem.gate.issuer.hub.HubGateway;
import io.github.hipstermin.idem.gate.issuer.hub.HubUnavailableException;
import io.github.hipstermin.idem.gate.issuer.login.IdemUserAuthentication;
import io.github.hipstermin.idem.gate.issuer.login.UserLogin;
import java.util.Date;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.oidc.endpoint.OidcParameterNames;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenCustomizer;

/**
 * 토큰의 claim({@code docs/oidc-issuer-design.md} §3.1 · §3.4). 이용자에 관한 것은 전부 hub 가 준 로그인 사실에서 온다.
 *
 * <ul>
 *   <li>액세스 토큰 · ID 토큰: {@code sid} · {@code idem_service}</li>
 *   <li>ID 토큰: {@code acr}(인증 수준) · {@code amr}(인증 수단) · {@code auth_time}</li>
 * </ul>
 *
 * <p><b>토큰을 내줄 때마다 hub 에 다시 묻는다</b> — 코드 교환 때도 refresh 때도. 그사이 세션이 끝났거나 사용자가 막혔거나 할당이
 * 풀렸으면 {@code invalid_grant} 다 — 세션이 끝나면 토큰도 끝난다. hub 에 닿지 않으면 토큰을 내주지 않되 "다시 해 보라" 고 답한다
 * ({@code temporarily_unavailable} → 503. {@code invalid_grant} 로 답하면 RP 는 로그인이 끝난 줄 알고 세션을 버린다).
 *
 * <p>코드 교환 때 묻는 까닭(2e-3): hub 가 로그인을 승인한 뒤 gate 가 인가 상태를 적기 전에 세션이 끝나면, 세션 종료의 폐기는 아직 없는
 * 줄을 지나친다. 그 코드를 토큰으로 바꿀 때 다시 물으면 끝난 세션으로는 토큰이 나가지 않는다. 묻고 난 뒤에 끝난 세션은 폐기가 잡는다 —
 * 줄이 이미 있으므로 저장이 버전에서 지거나, 저장된 토큰이 곧바로 폐기된다.
 *
 * <p>{@code auth_time} 은 코드 교환 때만 넣는다. refresh 때는 프레임워크가 앞선 ID 토큰의 것을 잇는다. 프레임워크가 스스로 넣는 길
 * (HTTP 세션 추적)은 쓰지 않는다 — gate 는 세션을 만들지 않는다.
 */
public class IdemTokenCustomizer implements OAuth2TokenCustomizer<JwtEncodingContext> {

    private static final Logger log = LoggerFactory.getLogger(IdemTokenCustomizer.class);

    private final HubGateway hub;

    public IdemTokenCustomizer(HubGateway hub) {
        this.hub = hub;
    }

    @Override
    public void customize(JwtEncodingContext context) {
        if (!(context.getPrincipal() instanceof IdemUserAuthentication user)) {
            // 로그인 사실 없이 토큰을 만들 길은 없다 — client_credentials 같은 흐름이 켜졌다는 뜻이다
            throw new OAuth2AuthenticationException(new OAuth2Error(OAuth2ErrorCodes.SERVER_ERROR, "No login is bound to this token.", null));
        }
        UserLogin login = user.login();
        boolean idToken = OidcParameterNames.ID_TOKEN.equals(context.getTokenType().getValue());
        boolean refresh = AuthorizationGrantType.REFRESH_TOKEN.equals(context.getAuthorizationGrantType());
        if (OAuth2TokenType.ACCESS_TOKEN.equals(context.getTokenType())) {
            // 요청 하나에 한 번 — 액세스 토큰이 먼저 만들어진다. refresh 는 활동이다(세션의 유휴 시간을 미룬다). 코드 교환은 아니다
            recheck(context.getRegisteredClient().getClientId(), login, refresh,
                    context.getAuthorization() != null ? context.getAuthorization().getId() : null);
        }
        context.getClaims().claim("sid", login.sid()).claim("idem_service", login.serviceCode());
        if (idToken) {
            context.getClaims().claim("acr", login.authLevel()).claim("amr", List.of(login.providerCode()));
            if (!refresh) context.getClaims().claim("auth_time", Date.from(login.authTime()));
        }
    }

    private void recheck(String clientId, UserLogin login, boolean touch, String authorizationId) {
        AccessCheck check;
        try {
            check = hub.checkAccess(clientId, login, touch);
        } catch (HubUnavailableException e) {
            log.warn("hub 에 닿지 않아 토큰 요청을 재판정하지 못했다 (client={}): {}", clientId, e.getMessage());
            throw new OAuth2AuthenticationException(new OAuth2Error(TemporarilyUnavailable.ERROR_CODE));
        }
        if (!check.allowed()) {
            // 누구의 어느 세션인지를 싣고 간다 — 토큰 엔드포인트의 실패 처리가 감사에 적는다(2e-4a). RP 가 받는 답은 그대로다
            throw new AccessDeniedByHub(new OAuth2Error(OAuth2ErrorCodes.INVALID_GRANT, check.denyCode(), null), login, authorizationId);
        }
    }
}
