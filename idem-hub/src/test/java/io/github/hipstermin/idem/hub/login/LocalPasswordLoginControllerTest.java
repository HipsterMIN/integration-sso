package io.github.hipstermin.idem.hub.login;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import io.github.hipstermin.idem.hub.localaccount.LocalLoginService;
import io.github.hipstermin.idem.hub.localaccount.LocalLoginService.Page;
import io.github.hipstermin.idem.hub.localaccount.LocalLoginTx.Step;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

@DisplayName("아이디 · 비밀번호 화면의 쿠키 — 공개 주소가 https 면 __Host- 접두와 Secure, http(개발 · CI)면 둘 다 없다(2.0 fix-13)")
class LocalPasswordLoginControllerTest {

    final LocalLoginService logins = mock(LocalLoginService.class);

    static Page form(String tx) {
        return new Page(Page.Kind.FORM, Step.PASSWORD, tx, null, null, null, null);
    }

    @Test
    @DisplayName("https: __Host-idemLocalLogin — Secure · HttpOnly · SameSite=Lax · Path=/ · Domain 없음. 형제 하위 도메인이 이 쿠키를 심지 못한다")
    void hostPrefixedOnHttps() {
        given(logins.open(eq("lp-1"), anyString())).willReturn(form("lp-1"));
        LocalPasswordLoginController sut = new LocalPasswordLoginController(logins, "https://hub.example.org/");

        ResponseEntity<String> opened = sut.page("lp-1", new MockHttpServletRequest());

        String setCookie = opened.getHeaders().getFirst(HttpHeaders.SET_COOKIE);
        assertThat(setCookie).startsWith("__Host-idemLocalLogin=").contains("Secure", "HttpOnly", "SameSite=Lax", "Path=/").doesNotContain("Domain");
        assertThat(opened.getBody()).contains("action=\"https://hub.example.org/api/v1/handoff/login/local/password\"");

        // 돌아온 요청은 그 이름의 쿠키로만 읽는다 — 접두 없는 이름(다른 호스트가 심을 수 있는 쿠키)은 이 브라우저의 것으로 보지 않는다
        String value = setCookie.substring(setCookie.indexOf('=') + 1, setCookie.indexOf(';'));
        given(logins.submitPassword(eq("lp-1"), eq(value), eq("kim"), eq("pw"), anyString())).willReturn(form("lp-1"));
        MockHttpServletRequest back = new MockHttpServletRequest();
        back.setCookies(new Cookie("idemLocalLogin", "planted-by-a-sibling"), new Cookie("__Host-idemLocalLogin", value));
        sut.password("lp-1", "kim", "pw", back);
        verify(logins).submitPassword(eq("lp-1"), eq(value), eq("kim"), eq("pw"), anyString());

        MockHttpServletRequest planted = new MockHttpServletRequest();
        planted.setCookies(new Cookie("idemLocalLogin", "planted-by-a-sibling"));
        given(logins.submitPassword(eq("lp-1"), eq(null), eq("kim"), eq("pw"), anyString())).willReturn(form("lp-1"));
        sut.password("lp-1", "kim", "pw", planted);
        verify(logins).submitPassword(eq("lp-1"), eq(null), eq("kim"), eq("pw"), anyString());
    }

    @Test
    @DisplayName("http(개발 · CI): 접두도 Secure 도 없다 — 브라우저는 평문 주소에서 Secure 쿠키를 받지 않는다")
    void plainOnHttp() {
        given(logins.open(eq("lp-1"), anyString())).willReturn(form("lp-1"));
        LocalPasswordLoginController sut = new LocalPasswordLoginController(logins, "http://localhost:8083");

        String setCookie = sut.page("lp-1", new MockHttpServletRequest()).getHeaders().getFirst(HttpHeaders.SET_COOKIE);

        assertThat(setCookie).startsWith("idemLocalLogin=").contains("HttpOnly", "SameSite=Lax", "Path=/").doesNotContain("Secure");
    }
}
