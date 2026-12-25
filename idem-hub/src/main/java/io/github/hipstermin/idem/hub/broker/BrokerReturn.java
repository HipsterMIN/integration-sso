package io.github.hipstermin.idem.hub.broker;

import io.github.hipstermin.idem.common.web.PublicUrl;
import io.github.hipstermin.idem.hub.fe.session.FeSessionCookie;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 직접 브로커(플러그인 어댑터 · 비표준 사업자)에서 돌아오는 길 — 브라우저를 어디로 보내고 어떤 쿠키를 심는지를 코어가 정한다
 * (2.0 fix-16 — 4차 적대적 점검 M9).
 *
 * <p>종전에는 그 길에 셋이 있었다:
 * <ul>
 *   <li>요청이 준 {@code returnUrl} 을 대조 없이 {@code Location} 에 넣었다 — 인증을 마친 브라우저를 아무 주소로나 보내는 오픈 리다이렉트.</li>
 *   <li>돌아갈 곳이 없으면 {@code /conversion/complete} 로, 실패하면 {@code /error?…} 로 보냈다 — 2.0.0 의 설치본에 없는 회원 포털의 경로다.
 *       실패의 주소에는 예외의 글이 그대로 실렸다.</li>
 *   <li>플러그인이 세션 쿠키를 제 이름({@code fe_session})으로, {@code Secure} 없이 심었다 — 로그인 프런트는 {@code feSessionId} 를 읽으므로
 *       그 로그인은 프런트에서 끝나지 않았다.</li>
 * </ul>
 *
 * <p><b>받는 {@code returnUrl} 은 hub 로그인 프런트의 주소뿐이다</b>({@code {hub}/api/v1/handoff/login/continue?…}). 브로커는 로그인 프런트가
 * 시작하고, 끝나면 프런트로 돌아온다 — 서비스로 넘기는 일은 프런트가 한다(콜백 화이트리스트 · 정책 · 동의). 그 밖의 주소는 받지 않는다.
 * 돌아갈 곳이 없거나 실패하면 hub 의 안내 화면으로 보낸다. 쿠키의 이름과 속성은 {@link FeSessionCookie} 하나가 정한다.
 */
@Component
public class BrokerReturn {

    /** 브로커 로그인은 끝났는데 돌아갈 서비스가 없을 때의 화면(로그인 프런트). */
    public static final String SIGNED_IN_PATH = "/api/v1/handoff/login/signed-in";
    /** 브로커 로그인을 끝내지 못했을 때의 화면(로그인 프런트). */
    public static final String FAILED_PATH = "/api/v1/handoff/login/failed";
    /** 받지 않는 {@code returnUrl} 로 시작한 요청에 보이는 코드. */
    public static final String CODE_RETURN_URL = "RETURN_URL_NOT_ALLOWED";

    private static final int MAX_URL = 2048;
    /** 화면과 주소에 싣는 코드 · 추적 ID 의 꼴 — 요청이 준 글자를 그대로 싣지 않는다. */
    private static final Pattern TOKEN = Pattern.compile("^[A-Za-z0-9_.-]{1,64}$");

    private final String base;
    private final String continuePrefix;

    public BrokerReturn(@Value("${idem.hub.public-url:http://localhost:8083}") String publicUrl) {
        this.base = PublicUrl.base(publicUrl);
        this.continuePrefix = base + "/api/v1/handoff/login/continue?";
    }

    /** 받는 {@code returnUrl} 인가 — hub 로그인 프런트의 {@code continue} 주소만. 조각 · 공백 · 제어 문자가 있으면 받지 않는다. */
    public boolean accepts(String returnUrl) {
        if (returnUrl == null || returnUrl.length() > MAX_URL || !returnUrl.startsWith(continuePrefix)) return false;
        for (int i = 0; i < returnUrl.length(); i++) {
            char c = returnUrl.charAt(i);
            if (c <= ' ' || c == 0x7f || c == '#' || c == '\\') return false;
        }
        return true;
    }

    /** 요청이 {@code returnUrl} 을 주었는데 받지 않는 주소인가 — 그런 요청은 시작하지 않는다. */
    public boolean refuses(String returnUrl) {
        return returnUrl != null && !returnUrl.isBlank() && !accepts(returnUrl);
    }

    /** 받는 주소면 그 주소, 아니면 null — 세션에 적어 둘 값. */
    public String accepted(String returnUrl) {
        return accepts(returnUrl) ? returnUrl : null;
    }

    /** 인증을 마친 브라우저를 보낼 곳 — 받는 주소면 그 주소, 아니면 hub 의 안내 화면. */
    public String target(String returnUrl) {
        return accepts(returnUrl) ? returnUrl : base + SIGNED_IN_PATH;
    }

    /** 인증을 끝내지 못한 브라우저를 보낼 곳 — hub 의 안내 화면. 코드와 추적 ID 만 싣는다(예외의 글 · 사업자의 오류 글은 싣지 않는다). */
    public String failureUrl(String code, String correlationId) {
        StringBuilder url = new StringBuilder(base).append(FAILED_PATH).append("?code=").append(encode(token(code, "LOGIN_FAILED")));
        String cid = token(correlationId, null);
        if (cid != null) url.append("&cid=").append(encode(cid));
        return url.toString();
    }

    /** FE 세션의 {@code Set-Cookie} 헤더 값 — 로그인 프런트가 읽는 이름과 속성. */
    public String sessionCookie(String feSessionId) {
        return FeSessionCookie.build(feSessionId).toString();
    }

    /** 꼴에 맞으면 그 값, 아니면 대신 쓸 값. */
    public static String token(String value, String fallback) {
        return value != null && TOKEN.matcher(value).matches() ? value : fallback;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
