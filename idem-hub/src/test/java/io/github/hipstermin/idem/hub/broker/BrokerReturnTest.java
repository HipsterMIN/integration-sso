package io.github.hipstermin.idem.hub.broker;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("2.0 fix-16 (4차 점검 M9) — 브로커에서 돌아오는 길: 받는 귀환 주소는 hub 로그인 프런트뿐이고, 그 밖에는 hub 의 안내 화면으로 보낸다")
class BrokerReturnTest {

    static final String HUB = "https://hub.example.org";
    final BrokerReturn sut = new BrokerReturn(HUB + "/");

    @Test
    @DisplayName("받는 주소 — 로그인 프런트의 continue 주소만. 공개 주소 끝의 / 는 뗀다")
    void acceptsOnlyTheLoginFront() {
        assertThat(sut.accepts(HUB + "/api/v1/handoff/login/continue?req=abc")).isTrue();
        assertThat(sut.accepts(HUB + "/api/v1/handoff/login/continue?req=abc&x=1")).isTrue();
        assertThat(sut.target(HUB + "/api/v1/handoff/login/continue?req=abc")).isEqualTo(HUB + "/api/v1/handoff/login/continue?req=abc");
        assertThat(sut.accepted(HUB + "/api/v1/handoff/login/continue?req=abc")).isNotNull();
    }

    @Test
    @DisplayName("받지 않는 주소 — 남의 출처 · 같은 출처의 다른 경로 · 출처를 속이는 꼴 · 상대 경로 · 조각 · 공백과 제어 문자 · 너무 긴 값")
    void refusesEverythingElse() {
        for (String url : new String[] {
                "https://evil.example.org/phish",
                "https://evil.example.org/api/v1/handoff/login/continue?req=abc",
                HUB + ".evil.example.org/api/v1/handoff/login/continue?req=abc",
                HUB + "@evil.example.org/api/v1/handoff/login/continue?req=abc",
                "http://hub.example.org/api/v1/handoff/login/continue?req=abc",          // scheme 이 다르다
                HUB + "/api/v1/handoff/login/continue",                                  // 쿼리가 없다 — 프런트가 만든 주소가 아니다
                HUB + "/api/v1/handoff/login/continuex?req=abc",
                HUB + "/api/v1/admin/services",
                HUB + "/conversion/complete",
                "/conversion/complete", "//evil.example.org/x", "javascript:alert(1)",
                HUB + "/api/v1/handoff/login/continue?req=abc#frag",
                HUB + "/api/v1/handoff/login/continue?req=a b",
                HUB + "/api/v1/handoff/login/continue?req=a\r\nSet-Cookie: x=1",
                HUB + "/api/v1/handoff/login/continue?req=a\\b",
                HUB + "/api/v1/handoff/login/continue?req=" + "a".repeat(2100)}) {
            assertThat(sut.accepts(url)).as(url.length() > 90 ? url.substring(0, 90) : url).isFalse();
            assertThat(sut.refuses(url)).isTrue();
            assertThat(sut.accepted(url)).isNull();
            assertThat(sut.target(url)).as("안내 화면으로").isEqualTo(HUB + BrokerReturn.SIGNED_IN_PATH);
        }
    }

    @Test
    @DisplayName("귀환 주소가 없으면 거절은 아니다 — 끝나면 안내 화면으로 간다")
    void absentIsNotARefusal() {
        for (String url : new String[] {null, "", "  "}) {
            assertThat(sut.refuses(url)).isFalse();
            assertThat(sut.accepts(url)).isFalse();
            assertThat(sut.target(url)).isEqualTo(HUB + BrokerReturn.SIGNED_IN_PATH);
        }
    }

    @Test
    @DisplayName("실패의 화면 — 코드와 추적 ID 만 싣는다. 꼴이 다른 값(요청 · 예외의 글)은 싣지 않는다")
    void failureUrlCarriesOnlyTokens() {
        assertThat(sut.failureUrl("MISSING_TX_ID", "cid-1")).isEqualTo(HUB + "/api/v1/handoff/login/failed?code=MISSING_TX_ID&cid=cid-1");
        assertThat(sut.failureUrl("E-HUB-116", null)).isEqualTo(HUB + "/api/v1/handoff/login/failed?code=E-HUB-116");
        assertThat(sut.failureUrl("<script>alert(1)</script>", "a b\r\nc")).isEqualTo(HUB + "/api/v1/handoff/login/failed?code=LOGIN_FAILED");
        assertThat(sut.failureUrl(null, null)).isEqualTo(HUB + "/api/v1/handoff/login/failed?code=LOGIN_FAILED");
        assertThat(BrokerReturn.token("x".repeat(65), "F")).isEqualTo("F");
    }

    @Test
    @DisplayName("세션 쿠키 — 로그인 프런트가 읽는 이름(feSessionId)과 속성(HttpOnly · Secure · SameSite=Lax · Path=/). 종전에 플러그인이 짓던 fe_session 이 아니다")
    void sessionCookieIsTheCoresCookie() {
        String cookie = sut.sessionCookie("FS-1");
        assertThat(cookie).startsWith("feSessionId=FS-1").contains("HttpOnly").contains("Secure").contains("SameSite=Lax").contains("Path=/");
    }
}
