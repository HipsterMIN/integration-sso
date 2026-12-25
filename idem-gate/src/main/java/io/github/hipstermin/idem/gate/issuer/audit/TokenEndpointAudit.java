package io.github.hipstermin.idem.gate.issuer.audit;

import io.github.hipstermin.idem.common.web.ClientAddress;
import io.github.hipstermin.idem.gate.issuer.login.IdemUserAuthentication;
import io.github.hipstermin.idem.gate.issuer.login.UserLogin;
import io.github.hipstermin.idem.gate.issuer.token.AccessDeniedByHub;
import io.github.hipstermin.idem.gate.issuer.token.TemporarilyUnavailable;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.util.Base64;
import java.util.regex.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.oauth2.core.http.converter.OAuth2ErrorHttpMessageConverter;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AccessTokenAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2TokenRevocationAuthenticationToken;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;

/**
 * 토큰 · 폐기 엔드포인트와 client 인증에서 난 사건을 적는다(2.0 PR-2.0-2e-4a). 응답은 건드리지 않는다 — 프레임워크의 처리기를 감싸
 * 먼저 적고 넘긴다.
 *
 * <ul>
 *   <li>코드 교환의 성공 → {@link IssuerAuditEvent#TOKEN_ISSUED}. refresh 의 성공은 적지 않는다.</li>
 *   <li>client 인증 실패({@code invalid_client}) → {@link IssuerAuditEvent#CLIENT_AUTH_FAILED}. 요청이 댄 이름으로 적는다.</li>
 *   <li>토큰 요청의 거절 → {@link IssuerAuditEvent#TOKEN_DENIED}. hub 가 거부한 것은 누구의 어느 세션인지까지 적는다.
 *       그 client 에 내준 코드에 관한 거절도 그렇다 — 쓴 코드가 다시 오면 그 코드로 나간 토큰이 폐기되고(프레임워크가 한다),
 *       verifier 가 틀린 것은 코드가 새어 나갔다는 신호다. 누구의 로그인인지 남아야 한다.
 *       hub 에 닿지 못한 것({@code temporarily_unavailable})은 거절이 아니다 — 적지 않는다.</li>
 *   <li>폐기 → {@link IssuerAuditEvent#TOKEN_REVOKED}. 모르는 토큰의 폐기 요청(답은 200 이다)은 적지 않는다.</li>
 * </ul>
 *
 * <p><b>주체</b>: 이용자를 아는 사건은 그 이용자로 적는다(그 사람의 로그인에 일어난 일이다 — 이용자로 찾으면 다 나온다).
 * 요청을 보낸 서비스는 client 칸에 있다. 이용자를 알 수 없는 사건만 주체가 client 다.
 *
 * <p>프레임워크는 코드 교환의 PKCE 검사(모르는 코드 · 틀린 verifier)를 client 인증 단계에서 한다. 그래서 그 거절은 client 인증의
 * 실패 처리기로 온다 — 오류 코드({@code invalid_grant})로 가려 토큰 요청의 거절로 적는다.
 *
 * <p>요청이 온 주소는 {@link ClientAddress} 가 정한 것이다 — 요청 한도의 열쇠와 같은 값이다(2e-4b).
 */
public class TokenEndpointAudit {

    /** 서비스 코드의 꼴 — 밖의 값은 client 로 적지 않는다(요청이 준 아무 글자가 감사에 들어가지 않게). */
    private static final Pattern CLIENT_ID = Pattern.compile("^[A-Za-z0-9_\\-]{2,50}$");

    /** 인가 코드로 찾는다 — refresh 토큰으로는 찾지 않는다(그 조회는 재사용 탐지를 겸한다. 두 번 부르면 두 번 적힌다). */
    private static final OAuth2TokenType CODE = new OAuth2TokenType(OAuth2ParameterNames.CODE);

    private final IssuerAudit audit;
    private final OAuth2AuthorizationService authorizations;
    /** client 인증 실패(Basic)의 401 에 다는 값 — RFC 6749 §5.2. */
    static final String BASIC_CHALLENGE = "Basic realm=\"idem\"";

    private final OAuth2ErrorHttpMessageConverter errors = new OAuth2ErrorHttpMessageConverter();

    public TokenEndpointAudit(IssuerAudit audit, OAuth2AuthorizationService authorizations) {
        this.audit = audit;
        this.authorizations = authorizations;
    }

    /** 토큰 엔드포인트의 성공 — 코드 교환이면 적고, 응답은 {@code next} 가 쓴다. */
    public AuthenticationSuccessHandler issued(AuthenticationSuccessHandler next) {
        return (request, response, authentication) -> {
            if (authentication instanceof OAuth2AccessTokenAuthenticationToken token
                    && AuthorizationGrantType.AUTHORIZATION_CODE.getValue().equals(request.getParameter(OAuth2ParameterNames.GRANT_TYPE))) {
                recordIssued(request, token);
            }
            next.onAuthenticationSuccess(request, response, authentication);
        };
    }

    private void recordIssued(HttpServletRequest request, OAuth2AccessTokenAuthenticationToken token) {
        String clientId = token.getRegisteredClient().getClientId();
        OAuth2Authorization authorization = find(token.getAccessToken().getTokenValue(), OAuth2TokenType.ACCESS_TOKEN);
        UserLogin login = loginOf(authorization);
        IssuerAuditEvent.Builder event = login != null ? IssuerAuditEvent.of(IssuerAuditEvent.TOKEN_ISSUED, audit.now(), login)
                : IssuerAuditEvent.ofClient(IssuerAuditEvent.TOKEN_ISSUED, audit.now(), clientId);
        if (authorization != null) event.authorization(authorization.getId());
        audit.record(event.sourceIp(ClientAddress.of(request)).with("grant", AuthorizationGrantType.AUTHORIZATION_CODE.getValue())
                .with("scope", String.join(" ", token.getAccessToken().getScopes())).build());
    }

    /** 토큰 엔드포인트의 실패 — 적고, 응답은 {@code next} 가 쓴다. */
    public AuthenticationFailureHandler denied(AuthenticationFailureHandler next) {
        return (request, response, exception) -> {
            OAuth2Error error = exception instanceof OAuth2AuthenticationException oauth ? oauth.getError() : null;
            if (error != null && !TemporarilyUnavailable.ERROR_CODE.equals(error.getErrorCode())) {
                IssuerAuditEvent.Builder event;
                if (exception instanceof AccessDeniedByHub denied) {
                    // hub 가 거부했다(세션이 끝났다 · 사용자가 막혔다 · 할당이 풀렸다) — 누구의 어느 세션인지 안다
                    event = IssuerAuditEvent.of(IssuerAuditEvent.TOKEN_DENIED, audit.now(), denied.login()).failure(error.getDescription())
                            .with("deniedBy", "hub");
                    if (denied.authorizationId() != null) event.authorization(denied.authorizationId());
                } else {
                    // 여기 올 때 보안 컨텍스트는 이미 비어 있다(프레임워크가 실패 처리기를 부르기 전에 비운다). client 인증은 끝난 뒤이므로
                    // 요청이 댄 이름이 곧 인증을 마친 client 다
                    event = deniedEvent(request, claimedClient(request), error.getErrorCode());
                }
                audit.record(event.sourceIp(ClientAddress.of(request)).with("error", error.getErrorCode())
                        .with("grant", known(request.getParameter(OAuth2ParameterNames.GRANT_TYPE))).build());
            }
            next.onAuthenticationFailure(request, response, exception);
        };
    }

    /**
     * client 인증의 실패 — 적고, 프레임워크의 기본 처리와 같게 답한다({@code invalid_client} 는 401, 그 밖은 400, 본문은 오류 코드만).
     * 기본 처리는 필터 안에 있어 따로 부를 수 없다.
     */
    public AuthenticationFailureHandler clientRejected() {
        return (request, response, exception) -> {
            SecurityContextHolder.clearContext();
            OAuth2Error error = exception instanceof OAuth2AuthenticationException oauth ? oauth.getError()
                    : new OAuth2Error(OAuth2ErrorCodes.INVALID_CLIENT);
            String code = error.getErrorCode();
            String claimed = claimedClient(request);
            // secret 이 맞은 뒤에만 나는 오류는 invalid_grant 하나다(코드 교환의 PKCE 검사가 여기서 난다) — 그것만 "토큰 요청의 거절" 이다.
            // 그 밖은 인증을 마치기 전의 실패다(invalid_client, 그리고 깨진 Basic 헤더 · 빈 secret 의 invalid_request). 인증한 적 없는 요청을
            // 요청이 댄 client 의 "토큰 요청 거절" 로 적지 않는다(4차 점검 M2)
            IssuerAuditEvent.Builder event = OAuth2ErrorCodes.INVALID_GRANT.equals(code)
                    ? deniedEvent(request, claimed, code)
                    : IssuerAuditEvent.ofClient(IssuerAuditEvent.CLIENT_AUTH_FAILED, audit.now(), claimed).failure(code);
            audit.record(event.sourceIp(ClientAddress.of(request)).with("error", code)
                    .with("grant", known(request.getParameter(OAuth2ParameterNames.GRANT_TYPE))).with("endpoint", request.getRequestURI()).build());
            answerClientError(request, response, code);
        };
    }

    /**
     * client 인증의 실패에 답만 한다 — 적지 않는다. 한 주소의 인증 실패가 분당 한도를 넘긴 뒤에 쓴다(2e-4b, {@code ClientAuthFailures}).
     * 답은 {@link #clientRejected()} 와 같다.
     */
    public AuthenticationFailureHandler clientRejectedUnrecorded() {
        return (request, response, exception) -> {
            SecurityContextHolder.clearContext();
            OAuth2Error error = exception instanceof OAuth2AuthenticationException oauth ? oauth.getError()
                    : new OAuth2Error(OAuth2ErrorCodes.INVALID_CLIENT);
            answerClientError(request, response, error.getErrorCode());
        };
    }

    /**
     * 답은 프레임워크의 기본과 같다 — 하나만 더한다. client 가 {@code Authorization} 헤더(Basic)로 인증을 시도했다가 실패했으면
     * 401 에 같은 방식의 {@code WWW-Authenticate} 를 단다(RFC 6749 §5.2 의 MUST. 프레임워크의 기본 처리는 달지 않는다 — 2i 의 적합성 대조에서 봤다).
     * 폼에 실어 보낸 인증(client_secret_post)의 실패에는 달지 않는다.
     */
    private void answerClientError(HttpServletRequest request, HttpServletResponse response, String code) throws IOException {
        ServletServerHttpResponse out = new ServletServerHttpResponse(response);
        boolean unauthorized = OAuth2ErrorCodes.INVALID_CLIENT.equals(code);
        out.setStatusCode(unauthorized ? HttpStatus.UNAUTHORIZED : HttpStatus.BAD_REQUEST);
        if (unauthorized && triedBasic(request)) {
            out.getHeaders().set(HttpHeaders.WWW_AUTHENTICATE, BASIC_CHALLENGE);
        }
        errors.write(new OAuth2Error(code), null, out);
    }

    private static boolean triedBasic(HttpServletRequest request) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        return header != null && header.regionMatches(true, 0, "Basic ", 0, 6);
    }

    /**
     * 토큰 요청의 거절 — 그 client 에 내준 코드에 관한 것이면 누구의 로그인인지로, 아니면 client 의 이름으로.
     *
     * @param client 인증을 마친 client(또는 secret 이 맞은 뒤의, 요청이 댄 이름)
     */
    private IssuerAuditEvent.Builder deniedEvent(HttpServletRequest request, String client, String errorCode) {
        boolean codeGrant = AuthorizationGrantType.AUTHORIZATION_CODE.getValue().equals(request.getParameter(OAuth2ParameterNames.GRANT_TYPE));
        OAuth2Authorization known = codeGrant && OAuth2ErrorCodes.INVALID_GRANT.equals(errorCode)
                ? find(request.getParameter(OAuth2ParameterNames.CODE), CODE) : null;
        UserLogin login = loginOf(known);
        if (login == null || !login.serviceCode().equals(client)) {
            return IssuerAuditEvent.ofClient(IssuerAuditEvent.TOKEN_DENIED, audit.now(), client).failure(errorCode);
        }
        // 이 client 에 내준 코드다 — 다시 왔거나(쓴 코드), 늦게 왔거나, 다른 값(verifier · redirect_uri)과 함께 왔다.
        // 쓴 코드인가는 그 코드로 이미 토큰이 나갔는가로 본다 — 세션이 끝나 폐기된 코드도 '무효' 지만 쓴 코드는 아니다
        return IssuerAuditEvent.of(IssuerAuditEvent.TOKEN_DENIED, audit.now(), login).authorization(known.getId()).failure(errorCode)
                .with("codeUsed", known.getAccessToken() != null ? Boolean.TRUE : null);
    }

    /** 폐기 엔드포인트의 성공 — 그 토큰이 우리가 내준 것이면 적는다. 답은 프레임워크의 기본과 같다(200, 본문 없음). */
    public AuthenticationSuccessHandler revoked() {
        return (request, response, authentication) -> {
            if (authentication instanceof OAuth2TokenRevocationAuthenticationToken revocation) {
                OAuth2Authorization authorization = find(revocation.getToken(), null);
                UserLogin login = loginOf(authorization);
                if (login != null) {
                    // 폐기를 청한 것은 RP 다 — 누구의 토큰인지로 적고(이용자로 찾으면 나온다), 청한 쪽은 따로 남긴다
                    audit.record(IssuerAuditEvent.of(IssuerAuditEvent.TOKEN_REVOKED, audit.now(), login).authorization(authorization.getId())
                            .sourceIp(ClientAddress.of(request)).with("requestedBy", "client").build());
                }
            }
            response.setStatus(HttpStatus.OK.value());
        };
    }

    private OAuth2Authorization find(String token, OAuth2TokenType type) {
        if (token == null || token.isBlank()) return null;
        try {
            return authorizations.findByToken(token, type);
        } catch (RuntimeException e) {
            return null;                    // 감사를 적으려고 읽다 실패해도 요청은 그대로 간다
        }
    }

    private static UserLogin loginOf(OAuth2Authorization authorization) {
        if (authorization == null) return null;
        Object principal = authorization.getAttribute(Principal.class.getName());
        return principal instanceof IdemUserAuthentication user ? user.login() : null;
    }

    /**
     * 요청이 대는 client — Basic 헤더의 이름이나 {@code client_id}. 서비스 코드의 꼴이 아니면 적지 않는다.
     * 프레임워크가 client 를 읽는 순서와 같다(헤더가 먼저, 그다음 폼) — 인증이 끝난 요청에서는 이것이 인증을 마친 client 다.
     */
    static String claimedClient(HttpServletRequest request) {
        String claimed = null;
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header != null && header.regionMatches(true, 0, "Basic ", 0, 6)) {
            try {
                String decoded = new String(Base64.getDecoder().decode(header.substring(6).trim()), StandardCharsets.UTF_8);
                int colon = decoded.indexOf(':');
                if (colon > 0) claimed = java.net.URLDecoder.decode(decoded.substring(0, colon), StandardCharsets.UTF_8);
            } catch (IllegalArgumentException e) {
                claimed = null;
            }
        }
        if (claimed == null) claimed = request.getParameter(OAuth2ParameterNames.CLIENT_ID);
        return claimed != null && CLIENT_ID.matcher(claimed).matches() ? claimed : null;
    }

    /** 요청 종류 — 우리가 받는 둘만 그대로 적는다. */
    private static String known(String grant) {
        if (AuthorizationGrantType.AUTHORIZATION_CODE.getValue().equals(grant) || AuthorizationGrantType.REFRESH_TOKEN.getValue().equals(grant)) {
            return grant;
        }
        return grant == null ? null : "other";
    }
}
