package io.github.hipstermin.idem.hub.fe.session;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;
import org.springframework.http.ResponseCookie;

/**
 * FE 세션 쿠키 — 이름과 속성의 <b>단일 정의</b> (1.1).
 *
 * <p>종전에는 발급 쪽(Keycloak 콜백·NonOidc 콜백·OidcComplete·fe-session API·KR 전환)이 {@code feSessionId} 로 쓰고
 * Handoff 발급({@code HandoffController})·CAST({@code CrossAgencySsoController}) 는 {@code Fe-Session-Id} 를 읽어
 * 브라우저에서 발급이 항상 {@code E-HUB-107} 로 끝났다(단위·통합 테스트는 쿠키를 직접 심어 드러나지 않았다).
 * 이제 모두 이 상수를 쓴다. 속성: HttpOnly · Secure · SameSite=Lax · Path=/ (hub 호스트 전용).
 */
public final class FeSessionCookie {

    public static final String NAME = "feSessionId";

    private FeSessionCookie() {}

    public static ResponseCookie build(String feSessionId) {
        return ResponseCookie.from(NAME, feSessionId)
                .httpOnly(true)
                .secure(true)
                .sameSite("Lax")
                .path("/")
                .build();
    }

    public static ResponseCookie clear() {
        return ResponseCookie.from(NAME, "")
                .httpOnly(true)
                .secure(true)
                .sameSite("Lax")
                .path("/")
                .maxAge(0)
                .build();
    }

    /**
     * 로그에 적는 세션의 표시 — 쿠키의 값이 아니라 그 해시의 앞 12자다(2.0 fix-8 — 4차 점검). 값 자체는 살아 있는 세션의 열쇠라
     * 로그를 읽을 수 있는 쪽이 그대로 쓸 수 있다. 같은 세션은 같은 표시로 찍혀 줄을 이을 수 있다.
     */
    public static String ref(String feSessionId) {
        if (feSessionId == null || feSessionId.isBlank()) return "-";
        return io.github.hipstermin.idem.common.crypto.CryptoProviders.current().sha256Hex(feSessionId).substring(0, 12);
    }

    /** 요청 쿠키에서 값 — 없으면 null. */
    public static String read(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        return Arrays.stream(cookies)
                .filter(c -> NAME.equals(c.getName()))
                .map(Cookie::getValue)
                .filter(v -> v != null && !v.isBlank())
                .findFirst()
                .orElse(null);
    }
}
