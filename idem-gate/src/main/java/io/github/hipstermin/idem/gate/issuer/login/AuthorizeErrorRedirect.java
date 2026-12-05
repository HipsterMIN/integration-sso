package io.github.hipstermin.idem.gate.issuer.login;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationToken;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

/**
 * 인가 요청의 오류를 RP 로 돌려보낸다 — 로그인을 시작하다 실패했을 때(hub 에 닿지 않음) 쓴다. 그 밖의 오류는 프레임워크가 돌려보낸다.
 *
 * <p>주소는 <b>프레임워크의 검증을 지난 요청</b>에서만 꺼낸다(등록된 {@code redirect_uri} 와 글자까지 같다고 확인된 것).
 * 요청의 매개변수를 직접 읽어 보내지 않는다.
 */
final class AuthorizeErrorRedirect {

    private AuthorizeErrorRedirect() { }

    static void send(HttpServletResponse response, OAuth2AuthorizationCodeRequestAuthenticationToken validated, String error,
                     String description) throws IOException {
        UriComponentsBuilder uri = UriComponentsBuilder.fromUriString(validated.getRedirectUri())
                .queryParam(OAuth2ParameterNames.ERROR, encode(error));
        if (description != null && !description.isBlank()) uri.queryParam(OAuth2ParameterNames.ERROR_DESCRIPTION, encode(description));
        if (validated.getState() != null && !validated.getState().isBlank()) uri.queryParam(OAuth2ParameterNames.STATE, encode(validated.getState()));
        response.sendRedirect(uri.build(true).toUriString());
    }

    private static String encode(String value) {
        return UriUtils.encode(value, StandardCharsets.UTF_8);
    }
}
