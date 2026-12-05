package io.github.hipstermin.idem.gate.issuer.token;

import io.github.hipstermin.idem.common.json.JsonMappers;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.http.converter.OAuth2ErrorHttpMessageConverter;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import tools.jackson.databind.json.JsonMapper;

/**
 * hub 에 닿지 않아 판정하지 못한 요청의 답 — <b>503</b> 과 {@code temporarily_unavailable}. 토큰 · userinfo 엔드포인트에 쓴다.
 *
 * <p>프레임워크의 기본 오류 처리는 모든 OAuth 오류를 400(또는 401)으로 답한다. 그대로 두면 hub 가 잠깐 끊긴 사이의 refresh 가
 * "이 토큰은 끝났다" 로 읽혀 RP 들이 세션을 버린다. 503 은 "지금은 모른다 — 다시 해 보라" 다. 그 밖의 오류는 기본 처리에 맡긴다.
 */
public class TemporarilyUnavailable implements AuthenticationFailureHandler {

    public static final String ERROR_CODE = "temporarily_unavailable";

    private static final int RETRY_AFTER_SECONDS = 5;

    private static final JsonMapper JSON = JsonMappers.strict();

    private final AuthenticationFailureHandler otherwise;

    public TemporarilyUnavailable(AuthenticationFailureHandler otherwise) {
        this.otherwise = otherwise;
    }

    /**
     * userinfo 의 그 밖의 오류 — 프레임워크의 기본 처리와 같게 답한다({@code invalid_token} 401 · {@code insufficient_scope} 403 · 그 밖은 400).
     * 기본 처리는 필터 안에 있어 따로 부를 수 없다.
     */
    public static AuthenticationFailureHandler userInfoDefault() {
        OAuth2ErrorHttpMessageConverter converter = new OAuth2ErrorHttpMessageConverter();
        return (request, response, exception) -> {
            OAuth2Error error = exception instanceof OAuth2AuthenticationException oauth ? oauth.getError()
                    : new OAuth2Error(OAuth2ErrorCodes.SERVER_ERROR);
            HttpStatus status = OAuth2ErrorCodes.INVALID_TOKEN.equals(error.getErrorCode()) ? HttpStatus.UNAUTHORIZED
                    : OAuth2ErrorCodes.INSUFFICIENT_SCOPE.equals(error.getErrorCode()) ? HttpStatus.FORBIDDEN : HttpStatus.BAD_REQUEST;
            ServletServerHttpResponse out = new ServletServerHttpResponse(response);
            out.setStatusCode(status);
            converter.write(error, null, out);
        };
    }

    @Override
    public void onAuthenticationFailure(HttpServletRequest request, HttpServletResponse response, AuthenticationException exception)
            throws IOException, jakarta.servlet.ServletException {
        if (exception instanceof OAuth2AuthenticationException oauth && ERROR_CODE.equals(oauth.getError().getErrorCode())) {
            write(response);
            return;
        }
        otherwise.onAuthenticationFailure(request, response, exception);
    }

    /** 503 · {@code Retry-After} · {@code {"error":"temporarily_unavailable"}}. */
    public static void write(HttpServletResponse response) throws IOException {
        response.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
        response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(RETRY_AFTER_SECONDS));
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(JSON.writeValueAsString(Map.of("error", ERROR_CODE)));
    }
}
