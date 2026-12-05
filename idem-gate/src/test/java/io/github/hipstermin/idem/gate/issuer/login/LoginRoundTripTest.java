package io.github.hipstermin.idem.gate.issuer.login;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

@DisplayName("로그인 왕복의 부품 — 쿠키(왕복마다 하나 · https 면 __Host- · 꼴이 다른 id 는 읽지 않는다), 매개변수의 정해진 순서")
class LoginRoundTripTest {

    @Test
    @DisplayName("쿠키 — https issuer 면 __Host- 와 Secure, http(개발)면 둘 다 없다. 왕복마다 이름이 다르다")
    void cookieForm() {
        LoginTxCookies https = new LoginTxCookies("https://gate.example.org");
        assertThat(https.issue("tx1", "v1")).startsWith("__Host-idem_oidc_tx_tx1=v1;").contains("Secure").contains("HttpOnly")
                .contains("SameSite=Lax").contains("Path=/").contains("Max-Age=600").doesNotContain("Domain");
        assertThat(https.expire("tx1")).startsWith("__Host-idem_oidc_tx_tx1=;").contains("Max-Age=0");

        LoginTxCookies http = new LoginTxCookies("http://localhost:8081");
        assertThat(http.issue("tx1", "v1")).startsWith("idem_oidc_tx_tx1=v1;").doesNotContain("Secure").contains("HttpOnly");

        String a = "A".repeat(43);                                           // 발급 엔진이 만드는 꼴(무작위 32바이트의 base64url)
        String b = "b_-0".repeat(5);                                         // 가장 짧은 것(20자)
        String c = "c".repeat(64);                                           // 가장 긴 것
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(cookie("__Host-idem_oidc_tx_" + a, "va"), cookie("__Host-idem_oidc_tx_" + b, "vb"), cookie("__Host-idem_oidc_tx_" + c, "vc"),
                cookie("idem_oidc_tx_" + "d".repeat(43), "http-이름은-읽지-않는다"), cookie("__Host-idem_oidc_tx_", "이름이-비었다"),
                cookie("__Host-idem_oidc_tx_" + "e".repeat(43), ""), cookie("JSESSIONID", "x"),
                // 쿠키의 이름은 브라우저가 보낸 대로다 — 꼴이 다른 id 는 저장소의 열쇠로도, 응답 머리(만료 쿠키)로도 가지 않는다
                cookie("__Host-idem_oidc_tx_short", "v"), cookie("__Host-idem_oidc_tx_" + "f".repeat(19), "v"),
                cookie("__Host-idem_oidc_tx_" + "g".repeat(65), "v"), cookie("__Host-idem_oidc_tx_" + "h".repeat(42) + ".", "v"),
                cookie("__Host-idem_oidc_tx_" + "i".repeat(21) + "*" + "i".repeat(21), "v"));
        assertThat(https.read(request)).containsExactly(Map.entry(a, "va"), Map.entry(b, "vb"), Map.entry(c, "vc"));
        assertThat(https.read(new MockHttpServletRequest())).isEmpty();
    }

    private static jakarta.servlet.http.Cookie cookie(String name, String value) {
        return new jakarta.servlet.http.Cookie(name, value);
    }

    @Test
    @DisplayName("인가 요청의 매개변수는 이름순으로, 같은 이름은 온 순서대로 잇는다 — 순서만 다른 요청은 같은 요청이다")
    void canonicalQuery() {
        Map<String, String[]> a = new LinkedHashMap<>();
        a.put("state", new String[] {"s t&x=1"});
        a.put("client_id", new String[] {"svc-a"});
        a.put("nonce", new String[] {"n1", "n0"});
        Map<String, String[]> b = new LinkedHashMap<>();
        b.put("nonce", new String[] {"n1", "n0"});
        b.put("client_id", new String[] {"svc-a"});
        b.put("state", new String[] {"s t&x=1"});

        assertThat(AuthorizationQuery.canonical(a)).isEqualTo("client_id=svc-a&nonce=n1&nonce=n0&state=s+t%26x%3D1")
                .isEqualTo(AuthorizationQuery.canonical(b));
        b.put("nonce", new String[] {"n0", "n1"});
        assertThat(AuthorizationQuery.canonical(b)).isNotEqualTo(AuthorizationQuery.canonical(a));
    }
}
