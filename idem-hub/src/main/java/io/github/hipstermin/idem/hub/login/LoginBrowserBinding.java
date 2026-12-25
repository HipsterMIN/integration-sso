package io.github.hipstermin.idem.hub.login;

import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

/**
 * 로그인 프런트의 요청({@link HandoffLoginRequest})을 <b>그것을 시작한 브라우저</b>에 묶는다 (2.0 fix-8 — 4차 점검 H2).
 *
 * <p>묶기 전에는 요청의 id({@code req})만 알면 누구의 브라우저에서든 걸음을 이어 갈 수 있었다. 공격자가 제 계정으로 인증만 마치고
 * 마지막 걸음의 주소({@code …/login/continue?req=…})를 남에게 열게 하면, 그 사람의 브라우저에 공격자 계정의 세션이 심기고
 * 있던 세션은 끝났다(로그인 CSRF). gate 가 로그인 왕복을 {@code tx} 쿠키로 묶는 것과 같은 일을 hub 의 로그인 프런트에도 한다.
 *
 * <ul>
 *   <li>브라우저마다 무작위 값 하나를 쿠키로 둔다(HttpOnly · SameSite=Lax). 요청에는 그 값의 해시만 적는다.</li>
 *   <li>공개 주소가 https 면 이름에 {@code __Host-} 를 붙이고 {@code Secure} 로 낸다 — 형제 하위 도메인이 이 쿠키를 심지 못한다.
 *       http(개발 · CI)면 둘 다 뺀다. 브라우저는 평문 주소에서 {@code Secure} 쿠키를 받지 않는다.</li>
 *   <li>값은 로그인마다가 아니라 브라우저마다 하나다. 한 브라우저가 로그인을 여럿 열어도(탭 둘) 서로를 덮어쓰지 않는다.</li>
 * </ul>
 */
@Component
public class LoginBrowserBinding {

    private static final Pattern VALUE = Pattern.compile("^[0-9a-f]{64}$");

    private final String cookieName;
    private final boolean secure;

    public LoginBrowserBinding(@Value("${idem.hub.public-url:http://localhost:8083}") String publicUrl) {
        this.secure = publicUrl != null && publicUrl.trim().toLowerCase(Locale.ROOT).startsWith("https://");
        this.cookieName = (secure ? "__Host-" : "") + "idemLoginBind";
    }

    /**
     * 이 브라우저의 값. 없으면 새로 만든다 — 그때는 응답에 쿠키를 실어야 한다({@link Issued#attach}).
     */
    public Issued ensure(HttpServletRequest request) {
        String existing = read(request);
        if (existing != null) return new Issued(existing, null);
        String value = CryptoProviders.current().randomHex(32);
        String cookie = ResponseCookie.from(cookieName, value).httpOnly(true).secure(secure).sameSite("Lax").path("/").build().toString();
        return new Issued(value, cookie);
    }

    /** 이 요청을 보낸 브라우저가 그 로그인을 시작한 브라우저인가. 묶이지 않은 요청은 누구의 것도 아니다. */
    public boolean owns(HttpServletRequest request, HandoffLoginRequest req) {
        String value = read(request);
        return value != null && req.bindingHash() != null
                && CryptoProviders.current().constantTimeEquals(req.bindingHash(), hash(value));
    }

    /** 요청에 적는 것은 값이 아니라 해시다 — 저장소를 읽을 수 있는 쪽이 브라우저 행세를 하지 못한다. */
    public static String hash(String value) {
        return CryptoProviders.current().sha256Hex(value);
    }

    public String cookieName() {
        return cookieName;
    }

    private String read(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        for (Cookie cookie : cookies) {
            if (cookieName.equals(cookie.getName()) && cookie.getValue() != null && VALUE.matcher(cookie.getValue()).matches()) {
                return cookie.getValue();
            }
        }
        return null;
    }

    /**
     * @param value     이 브라우저의 값
     * @param setCookie 새로 만든 값이면 응답에 실을 {@code Set-Cookie}. 브라우저가 이미 갖고 있었으면 null
     */
    public record Issued(String value, String setCookie) {

        /** 새로 만든 값이면 응답에 쿠키를 싣는다. */
        public <T> ResponseEntity<T> attach(ResponseEntity<T> response) {
            if (setCookie == null) return response;
            HttpHeaders headers = new HttpHeaders();
            headers.addAll(response.getHeaders());
            headers.add(HttpHeaders.SET_COOKIE, setCookie);
            return ResponseEntity.status(response.getStatusCode()).headers(headers).body(response.getBody());
        }
    }
}
