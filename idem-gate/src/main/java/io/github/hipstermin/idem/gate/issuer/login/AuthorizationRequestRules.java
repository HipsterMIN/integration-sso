package io.github.hipstermin.idem.gate.issuer.login;

import io.github.hipstermin.idem.gate.issuer.hub.LoginOutcome;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.oidc.OidcScopes;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationContext;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationException;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationToken;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * 인가 요청에 우리가 더하는 규칙. <b>프레임워크의 기본 검증({@code redirect_uri} · scope) 뒤에 붙여 쓴다</b> — 검증기를 넣는 설정은
 * 기본 검증기를 대체하므로, 이것만 넣으면 등록되지 않은 {@code redirect_uri} 가 통과한다(설계 문서 §8).
 *
 * <ul>
 *   <li>약속하지 않은 것은 받지 않는다 — {@code openid} 없는 요청, {@code request} 객체, {@code query} 가 아닌 {@code response_mode}.</li>
 *   <li>hub 에 넘길 값의 모양 — {@code nonce}(하나 · 제어 글자 없음 · 512자 이하), {@code max_age}(숫자), {@code prompt}(표준 값).
 *       프레임워크는 {@code nonce} 가 두 번 온 요청을 막지 않고 토큰을 만들 때 500 을 낸다.</li>
 *   <li>hub 가 로그인을 거절했으면 그 오류를 RP 에 그대로 돌려보낸다. 코드는 나가지 않는다.</li>
 *   <li>로그인 결과가 이 client 의 서비스 것이 아니면 거절한다.</li>
 * </ul>
 *
 * 여기서 던진 오류는 프레임워크가 검증된 {@code redirect_uri} 로 돌려보낸다({@code state} 포함).
 */
public class AuthorizationRequestRules implements Consumer<OAuth2AuthorizationCodeRequestAuthenticationContext> {

    /** {@link LoginReturnFilter} 가 두는 요청 속성 — hub 가 돌려준 오류({@link LoginOutcome}). */
    static final String LOGIN_ERROR = AuthorizationRequestRules.class.getName() + ".loginError";

    static final int NONCE_MAX = 512;
    static final int ACR_VALUES_MAX = 256;

    /** RFC 7636 §4.2 — 43~128자의 unreserved 글자. S256 의 값은 43자다. 길이 제한 없이 받으면 그대로 저장소에 들어간다(4차 점검 H3). */
    private static final Pattern CODE_CHALLENGE = Pattern.compile("^[A-Za-z0-9._~-]{43,128}$");

    /**
     * 글자 하나로만 와야 하는 값. 같은 이름이 "빈 값 + 값" 으로 두 번 오면 프레임워크의 중복 검사를 지나 배열로 들어오고,
     * 뒤의 검증(PKCE · prompt)이 글자로 캐스팅하다 500 을 냈다(4차 점검) — 여기서 {@code invalid_request} 로 끝낸다.
     */
    private static final List<String> SINGLE_VALUED = List.of("code_challenge", "code_challenge_method", "prompt", "acr_values",
            "response_mode", "display", "ui_locales", "login_hint", "id_token_hint", "claims");

    /** hub 의 오류 가운데 RP 에 그대로 전하는 것. 그 밖의 값은 {@code server_error} 로 바꾼다. */
    private static final Set<String> PASSED_ERRORS = Set.of("access_denied", "login_required", "consent_required", "interaction_required",
            "account_selection_required", "temporarily_unavailable", "server_error");

    private static final Set<String> PROMPTS = Set.of("none", "login", "consent", "select_account");

    @Override
    public void accept(OAuth2AuthorizationCodeRequestAuthenticationContext context) {
        OAuth2AuthorizationCodeRequestAuthenticationToken request = context.getAuthentication();
        Map<String, Object> extra = request.getAdditionalParameters();

        if (!request.getScopes().contains(OidcScopes.OPENID)) {
            throw rejected(request, OAuth2ErrorCodes.INVALID_SCOPE, parameter("scope"));
        }
        if (extra.containsKey("request")) {
            throw rejected(request, "request_not_supported", parameter("request"));
        }
        if (extra.containsKey("response_mode") && !"query".equals(extra.get("response_mode"))) {
            throw rejected(request, OAuth2ErrorCodes.INVALID_REQUEST, parameter("response_mode"));
        }
        for (String name : SINGLE_VALUED) {
            if (extra.containsKey(name) && !(extra.get(name) instanceof String)) {
                throw rejected(request, OAuth2ErrorCodes.INVALID_REQUEST, parameter(name));
            }
        }
        if (extra.get("code_challenge") instanceof String challenge && !CODE_CHALLENGE.matcher(challenge).matches()) {
            throw rejected(request, OAuth2ErrorCodes.INVALID_REQUEST, parameter("code_challenge"));
        }
        if (extra.get("acr_values") instanceof String acr && acr.length() > ACR_VALUES_MAX) {
            throw rejected(request, OAuth2ErrorCodes.INVALID_REQUEST, parameter("acr_values"));
        }
        if (extra.containsKey("nonce") && !(extra.get("nonce") instanceof String nonce && nonce.length() <= NONCE_MAX && printable(nonce))) {
            throw rejected(request, OAuth2ErrorCodes.INVALID_REQUEST, parameter("nonce"));
        }
        if (extra.containsKey("max_age") && !(extra.get("max_age") instanceof String maxAge && maxAge.matches("[0-9]{1,9}"))) {
            throw rejected(request, OAuth2ErrorCodes.INVALID_REQUEST, parameter("max_age"));
        }
        if (extra.get("prompt") instanceof String prompt && !prompt.isBlank()) {
            for (String value : prompt.trim().split("\\s+")) {
                if (!PROMPTS.contains(value)) throw rejected(request, OAuth2ErrorCodes.INVALID_REQUEST, parameter("prompt"));
            }
        }

        LoginOutcome failed = loginError();
        if (failed != null) {
            throw rejected(request, PASSED_ERRORS.contains(failed.error()) ? failed.error() : OAuth2ErrorCodes.SERVER_ERROR,
                    failed.errorDescription());
        }
        if (request.getPrincipal() instanceof IdemUserAuthentication user
                && !user.login().serviceCode().equals(context.getRegisteredClient().getClientId())) {
            throw rejected(request, OAuth2ErrorCodes.ACCESS_DENIED, "The login result belongs to another service.");
        }
    }

    private static LoginOutcome loginError() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        return attributes != null && attributes.getAttribute(LOGIN_ERROR, RequestAttributes.SCOPE_REQUEST) instanceof LoginOutcome outcome
                ? outcome : null;
    }

    private static boolean printable(String value) {
        return value.chars().noneMatch(Character::isISOControl);
    }

    private static String parameter(String name) {
        return "OAuth 2.0 Parameter: " + name;       // 프레임워크가 쓰는 문구와 같게
    }

    private static OAuth2AuthorizationCodeRequestAuthenticationException rejected(OAuth2AuthorizationCodeRequestAuthenticationToken request,
                                                                                  String errorCode, String description) {
        return new OAuth2AuthorizationCodeRequestAuthenticationException(new OAuth2Error(errorCode, description, null), request);
    }
}
