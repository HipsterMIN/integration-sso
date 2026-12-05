package io.github.hipstermin.idem.gate.issuer.login;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.hipstermin.idem.gate.issuer.hub.LoginOutcome;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

@DisplayName("로그인 왕복의 부품 — 저장소(10분 · 결과는 한 번만 붙고 한 번만 꺼낸다), 쿠키(왕복마다 하나 · https 면 __Host-), 매개변수의 정해진 순서")
class LoginRoundTripTest {

    static final Instant T0 = Instant.parse("2027-01-01T00:00:00Z");
    static final UserLogin LOGIN = new UserLogin("user-1", "sub-1", "svc-a", "L2", "LOCAL_PASSWORD", T0, "sid-1");

    final AtomicReference<Instant> now = new AtomicReference<>(T0);
    final Clock clock = new Clock() {
        @Override public Instant instant() { return now.get(); }

        @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }

        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
    };
    final InMemoryLoginTxStore store = new InMemoryLoginTxStore(clock);

    private LoginTx tx(String id) {
        return new LoginTx(id, "binding-hash", "svc-a", "a=1", now.get(), null);
    }

    @Test
    @DisplayName("hub 의 결과는 한 번만 붙는다 — 같은 콜백이 다시 와도 먼저 붙은 결과가 남는다")
    void outcomeIsAttachedOnce() {
        store.save(tx("t1"));

        assertThat(store.attach("t1", LoginOutcome.success(LOGIN))).isTrue();
        assertThat(store.attach("t1", LoginOutcome.error("access_denied", "나중 것"))).isFalse();
        assertThat(store.attach("no-such-tx", LoginOutcome.success(LOGIN))).isFalse();
        assertThat(store.attach(null, LoginOutcome.success(LOGIN))).isFalse();

        assertThat(store.find("t1")).get().extracting(LoginTx::outcome).isEqualTo(LoginOutcome.success(LOGIN));
    }

    @Test
    @DisplayName("꺼내면 없어진다 — 로그인 결과는 한 번만 쓰인다")
    void takenOnce() {
        store.save(tx("t1"));
        store.attach("t1", LoginOutcome.success(LOGIN));

        assertThat(store.take("t1")).get().extracting(t -> t.outcome().login()).isEqualTo(LOGIN);
        assertThat(store.take("t1")).isEmpty();
        assertThat(store.find("t1")).isEmpty();
        assertThat(store.take(null)).isEmpty();
    }

    @Test
    @DisplayName("10분이 지난 왕복은 없는 것이다 — 찾지도, 결과를 붙이지도, 꺼내지도 못한다. 돌아오지 않은 왕복은 쌓이지 않는다")
    void expiresAfterTenMinutes() {
        store.save(tx("old"));
        now.set(T0.plus(LoginTxStore.TTL).minusSeconds(1));
        assertThat(store.find("old")).isPresent();

        now.set(T0.plus(LoginTxStore.TTL).plusSeconds(1));
        assertThat(store.find("old")).isEmpty();
        assertThat(store.attach("old", LoginOutcome.success(LOGIN))).isFalse();
        assertThat(store.take("old")).isEmpty();

        for (int i = 0; i < 300; i++) store.save(tx("abandoned-" + i));     // 버려진 왕복들
        now.set(now.get().plus(Duration.ofMinutes(11)));
        for (int i = 0; i < 300; i++) store.save(tx("fresh-" + i));
        assertThat(store.size()).isLessThan(400);                            // 만료된 것은 저장하다가 치운다
    }

    @Test
    @DisplayName("쿠키 — https issuer 면 __Host- 와 Secure, http(개발)면 둘 다 없다. 왕복마다 이름이 다르다")
    void cookieForm() {
        LoginTxCookies https = new LoginTxCookies("https://gate.example.org");
        assertThat(https.issue("tx1", "v1")).startsWith("__Host-idem_oidc_tx_tx1=v1;").contains("Secure").contains("HttpOnly")
                .contains("SameSite=Lax").contains("Path=/").contains("Max-Age=600").doesNotContain("Domain");
        assertThat(https.expire("tx1")).startsWith("__Host-idem_oidc_tx_tx1=;").contains("Max-Age=0");

        LoginTxCookies http = new LoginTxCookies("http://localhost:8081");
        assertThat(http.issue("tx1", "v1")).startsWith("idem_oidc_tx_tx1=v1;").doesNotContain("Secure").contains("HttpOnly");

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new jakarta.servlet.http.Cookie("__Host-idem_oidc_tx_a", "va"), new jakarta.servlet.http.Cookie("__Host-idem_oidc_tx_b", "vb"),
                new jakarta.servlet.http.Cookie("idem_oidc_tx_c", "http-이름은-읽지-않는다"), new jakarta.servlet.http.Cookie("__Host-idem_oidc_tx_", "이름이-비었다"),
                new jakarta.servlet.http.Cookie("__Host-idem_oidc_tx_d", ""), new jakarta.servlet.http.Cookie("JSESSIONID", "x"));
        assertThat(https.read(request)).containsExactly(Map.entry("a", "va"), Map.entry("b", "vb"));
        assertThat(https.read(new MockHttpServletRequest())).isEmpty();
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
