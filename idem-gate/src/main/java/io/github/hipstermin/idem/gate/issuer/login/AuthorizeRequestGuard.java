package io.github.hipstermin.idem.gate.issuer.login;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 인가 요청을 프레임워크에 넘기기 전에 본다 — 크기, 그리고 내놓지 않는 {@code request_uri} (2.0 fix-9 — 4차 점검 H3).
 *
 * <p><b>크기.</b> 로그인하지 않은 인가 요청은 통째로 Redis 에 놓인다(로그인 왕복 — 10분). 종전에는 길이를 보는 것이 {@code nonce} 뿐이어서
 * 익명 요청 하나가 {@code state} 나 모르는 매개변수로 수 MB 를 올릴 수 있었다 — 요청 한도는 건수만 센다. 요청 전체(이름과 값을 퍼센트
 * 인코딩해 이은 길이)에 상한을 둔다. 로그인을 다녀온 요청은 같은 매개변수의 GET 으로 돌아오므로({@code OidcLoginCallbackController}),
 * 요청 줄에 실리지 못할 만큼 큰 요청은 어차피 끝나지 못한다 — 상한이 막는 정상 요청은 없다.
 *
 * <p><b>{@code request_uri}.</b> 프레임워크는 이 매개변수를 PAR 의 것으로 읽어 오류 화면(400)으로 끝낸다. 값이 여럿이면 글자로 캐스팅하다
 * 500 이 났다 — 있기만 하면 여기서 400 으로 끝낸다.
 *
 * <p>둘 다 어디로도 돌려보내지 않는다(400). client 도 {@code redirect_uri} 도 아직 확인하지 않은 요청이다.
 */
public class AuthorizeRequestGuard extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(AuthorizeRequestGuard.class);

    /**
     * 인가 요청 전체의 상한(글자). Tomcat 의 요청 줄 한도(8KB)보다 작게 — 로그인 뒤에 {@code /oauth2/authorize?…} 로 돌아갈 수 있어야 한다.
     * 흔한 요청은 수백 자다({@code state} · {@code nonce} · PKCE 를 다 실어도 1KB 안팎).
     */
    public static final int MAX_QUERY = 6000;

    private final RequestMatcher authorize;

    public AuthorizeRequestGuard(RequestMatcher authorize) {
        this.authorize = authorize;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !authorize.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Map<String, String[]> parameters = request.getParameterMap();
        if (parameters.containsKey("request_uri")) {
            response.sendError(HttpServletResponse.SC_BAD_REQUEST);
            return;
        }
        if (tooLarge(parameters)) {
            log.warn("인가 요청이 너무 크다 — 받지 않는다(400). 상한 {}자", MAX_QUERY);
            response.sendError(HttpServletResponse.SC_BAD_REQUEST);
            return;
        }
        chain.doFilter(request, response);
    }

    /** {@link AuthorizationQuery#canonical} 이 만들 글의 길이가 상한을 넘는가 — 넘는 것이 분명해지면 더 세지 않는다. */
    static boolean tooLarge(Map<String, String[]> parameters) {
        long raw = 0;
        for (Map.Entry<String, String[]> parameter : parameters.entrySet()) {
            for (String value : parameter.getValue()) {
                raw += parameter.getKey().length() + value.length() + 2L;       // 이름 = 값 &
                if (raw > MAX_QUERY) return true;                                 // 인코딩하면 더 길어질 뿐이다
            }
        }
        long encoded = 0;
        for (Map.Entry<String, String[]> parameter : parameters.entrySet()) {
            int name = URLEncoder.encode(parameter.getKey(), StandardCharsets.UTF_8).length();
            for (String value : parameter.getValue()) {
                encoded += name + URLEncoder.encode(value, StandardCharsets.UTF_8).length() + 2L;
                if (encoded > MAX_QUERY) return true;
            }
        }
        return false;
    }
}
