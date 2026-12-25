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

    @Test
    @DisplayName("읽는 왕복 쿠키의 수에 상한이 있다 — 쿠키마다 저장소를 읽으므로, 지어낸 쿠키 수백 개가 그만큼 읽게 하지 못한다(2.0 fix-9)")
    void readsABoundedNumberOfCookies() {
        LoginTxCookies cookies = new LoginTxCookies("http://localhost:8081");
        MockHttpServletRequest request = new MockHttpServletRequest();
        jakarta.servlet.http.Cookie[] many = new jakarta.servlet.http.Cookie[200];
        for (int i = 0; i < many.length; i++) many[i] = cookie("idem_oidc_tx_" + String.format("%043d", i), "v" + i);
        request.setCookies(many);

        assertThat(cookies.read(request)).hasSize(LoginTxCookies.MAX_READ);
    }

    @Test
    @DisplayName("인가 요청의 크기 — 이름과 값을 퍼센트 인코딩해 이은 길이로 본다(저장되는 것이 그 글이다). 상한은 요청 줄에 실리는 크기보다 작다")
    void requestSizeIsMeasuredAsStored() {
        assertThat(AuthorizeRequestGuard.tooLarge(Map.of("state", new String[] {"s".repeat(5000)}))).isFalse();
        assertThat(AuthorizeRequestGuard.tooLarge(Map.of("state", new String[] {"s".repeat(AuthorizeRequestGuard.MAX_QUERY)}))).isTrue();
        assertThat(AuthorizeRequestGuard.tooLarge(Map.of("state", new String[] {"(".repeat(2500)}))).as("%28 로 적히면 세 배다").isTrue();
        assertThat(AuthorizeRequestGuard.tooLarge(Map.of("state", new String[] {"가".repeat(700)}))).as("한글 한 자는 아홉 글자가 된다").isTrue();
        String[] repeated = new String[1600];
        java.util.Arrays.fill(repeated, "1");
        assertThat(AuthorizeRequestGuard.tooLarge(Map.of("a", repeated))).as("작은 값이 많아도").isTrue();
        assertThat(AuthorizeRequestGuard.tooLarge(Map.of())).isFalse();
        assertThat(AuthorizeRequestGuard.MAX_QUERY).as("Tomcat 의 요청 줄 한도(8KB)보다 작아야 로그인 뒤에 돌아올 수 있다").isLessThan(7000);
    }
}
