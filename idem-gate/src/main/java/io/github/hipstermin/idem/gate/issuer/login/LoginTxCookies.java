package io.github.hipstermin.idem.gate.issuer.login;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.ResponseCookie;

/**
 * 로그인 왕복을 시작한 브라우저에 심는 쿠키. 왕복마다 하나다 — 이름에 왕복의 id 가, 값에 그 브라우저만 아는 무작위 값이 들어간다.
 *
 * <p>쿠키 하나를 돌려 쓰지 않는 이유: 한 브라우저가 로그인을 둘 시작하면(탭 둘, 창 복원) 뒤의 것이 앞의 것을 덮어써 앞의 콜백이 거절된다.
 * issuer 가 https 면 이름에 {@code __Host-} 를 붙인다 — 형제 하위 도메인이 이 쿠키를 심을 수 없다.
 */
public class LoginTxCookies {

    /** 한 브라우저가 동시에 열어 둘 수 있는 로그인 왕복의 수. 넘으면 오래된 것부터 버린다(쿠키가 쌓여 요청 머리가 넘치지 않게). */
    static final int MAX_PENDING = 5;

    private final String prefix;
    private final boolean secure;

    public LoginTxCookies(String issuer) {
        this.secure = issuer != null && issuer.startsWith("https://");
        this.prefix = (secure ? "__Host-" : "") + "idem_oidc_tx_";
    }

    String issue(String txId, String binding) {
        return cookie(txId, binding, LoginTxStore.TTL.toSeconds());
    }

    String expire(String txId) {
        return cookie(txId, "", 0);
    }

    /** 이 요청이 들고 온 왕복들 — id → 쿠키 값. */
    Map<String, String> read(HttpServletRequest request) {
        Map<String, String> pending = new LinkedHashMap<>();
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return pending;
        for (Cookie cookie : cookies) {
            if (cookie.getName().startsWith(prefix) && cookie.getName().length() > prefix.length() && cookie.getValue() != null
                    && !cookie.getValue().isEmpty()) {
                pending.put(cookie.getName().substring(prefix.length()), cookie.getValue());
            }
        }
        return pending;
    }

    private String cookie(String txId, String value, long maxAgeSeconds) {
        return ResponseCookie.from(prefix + txId, value).httpOnly(true).secure(secure).sameSite("Lax").path("/").maxAge(maxAgeSeconds)
                .build().toString();
    }
}
