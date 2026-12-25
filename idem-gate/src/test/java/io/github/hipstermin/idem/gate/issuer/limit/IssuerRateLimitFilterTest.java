package io.github.hipstermin.idem.gate.issuer.limit;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.hipstermin.idem.common.web.ClientAddress;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;

@DisplayName("발급 엔진 엔드포인트의 요청 한도 — 주소마다 초당 · 분당. 세지 못하면 받지 않는다. client 인증 실패는 주소마다 분당 한도까지만 감사에 적는다(막지는 않는다)")
class IssuerRateLimitFilterTest {

    /** 10:00:20 — 분의 가운데(이번 분이 40초 남았다). */
    static final Instant T0 = Instant.parse("2026-12-09T10:00:20Z");

    final MemoryWindowCounter counter = new MemoryWindowCounter();
    Instant now = T0;
    final Clock clock = new Clock() {
        @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    };

    IssuerRateLimitFilter filter(boolean enabled, int perSecond, int perMinute, int failuresPerMinute) {
        IssuerRateLimitProperties props = new IssuerRateLimitProperties(enabled, perSecond, perMinute, failuresPerMinute);
        return new IssuerRateLimitFilter(counter, props, clock);
    }

    ClientAuthFailures failures(int perMinute) {
        return new ClientAuthFailures(counter, clock, perMinute);
    }

    static MockHttpServletRequest request(String path, String address) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        request.setServletPath(path);
        request.setRemoteAddr("10.0.0.5");                                   // 소켓의 주소(프록시)
        if (address != null) request.setAttribute(ClientAddress.ATTRIBUTE, address);
        return request;
    }

    /** @return 응답. 다음 필터로 넘어갔으면 상태가 200 이고 {@code X-Passed} 가 없다 — 넘어갔는지는 체인으로 본다 */
    static MockHttpServletResponse through(IssuerRateLimitFilter filter, MockHttpServletRequest request, boolean[] passed) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        passed[0] = chain.getRequest() != null;
        return response;
    }

    @Test
    @DisplayName("한도 안이면 지나간다 — 열쇠는 요청을 보낸 쪽의 주소(필터가 정해 둔 값)이고 초 · 분의 창이 들어 있다")
    void passesUnderTheLimits() throws Exception {
        boolean[] passed = new boolean[1];
        MockHttpServletResponse response = through(filter(true, 5, 50, 30), request("/oauth2/token", "203.0.113.7"), passed);

        assertThat(passed[0]).isTrue();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(counter.counts).containsOnlyKeys("idem:gate:issuer-rl:sec:203.0.113.7:" + T0.getEpochSecond(),
                "idem:gate:issuer-rl:min:203.0.113.7:" + T0.getEpochSecond() / 60);
        assertThat(counter.ttls.values()).containsExactly(2, 70);            // 창보다 조금 길게 남는다
    }

    @Test
    @DisplayName("초당 한도를 넘기면 429 · Retry-After 1 — 다음 필터(client 인증)에 닿지 않는다. 다음 초에는 다시 받는다. 다른 주소는 따로 센다")
    void perSecond() throws Exception {
        IssuerRateLimitFilter filter = filter(true, 3, 1000, 30);
        boolean[] passed = new boolean[1];
        for (int i = 0; i < 3; i++) {
            through(filter, request("/oauth2/token", "203.0.113.7"), passed);
            assertThat(passed[0]).isTrue();
        }

        MockHttpServletResponse over = through(filter, request("/oauth2/token", "203.0.113.7"), passed);

        assertThat(passed[0]).isFalse();
        assertThat(over.getStatus()).isEqualTo(429);
        assertThat(over.getHeader("Retry-After")).isEqualTo("1");
        assertThat(over.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(over.getContentAsString()).isEqualTo("{\"error\":\"rate_limited\",\"error_description\":\"too many requests\"}");
        through(filter, request("/oauth2/token", "198.51.100.9"), passed);
        assertThat(passed[0]).as("다른 주소").isTrue();
        now = T0.plusSeconds(1);
        through(filter, request("/oauth2/token", "203.0.113.7"), passed);
        assertThat(passed[0]).as("다음 초").isTrue();
    }

    @Test
    @DisplayName("분당 한도를 넘기면 429 — Retry-After 는 이번 분이 끝날 때까지 남은 초다. 다음 분에는 다시 받는다")
    void perMinute() throws Exception {
        IssuerRateLimitFilter filter = filter(true, 1000, 4, 30);
        boolean[] passed = new boolean[1];
        for (int i = 0; i < 4; i++) {
            now = T0.plusSeconds(i);
            through(filter, request("/oauth2/authorize", "203.0.113.7"), passed);
            assertThat(passed[0]).isTrue();
        }

        now = T0.plusSeconds(5);                                             // 10:00:25 — 35초 남았다
        MockHttpServletResponse over = through(filter, request("/userinfo", "203.0.113.7"), passed);

        assertThat(passed[0]).isFalse();
        assertThat(over.getStatus()).isEqualTo(429);
        assertThat(over.getHeader("Retry-After")).isEqualTo("35");
        now = T0.plusSeconds(40);                                            // 10:01:00
        through(filter, request("/userinfo", "203.0.113.7"), passed);
        assertThat(passed[0]).as("다음 분").isTrue();
    }

    @Test
    @DisplayName("세는 곳에 닿지 않으면 503 — 세지 못하는 채로 열어 두지 않는다")
    void counterDown() throws Exception {
        counter.down = true;
        boolean[] passed = new boolean[1];

        MockHttpServletResponse response = through(filter(true, 5, 50, 30), request("/oauth2/token", "203.0.113.7"), passed);

        assertThat(passed[0]).isFalse();
        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getHeader("Retry-After")).isEqualTo("5");
        assertThat(response.getContentAsString()).contains("temporarily_unavailable");
    }

    @Test
    @DisplayName("발급 엔진의 경로만 센다 — 그 밖의 경로와, 한도를 끈 구성은 세지 않고 지나간다. 경로는 컨테이너가 풀어 놓은 것으로 본다(퍼센트 인코딩으로 피해 가지 못한다)")
    void onlyIssuerPaths() throws Exception {
        boolean[] passed = new boolean[1];
        IssuerRateLimitFilter filter = filter(true, 100, 100, 30);
        for (String other : new String[] {"/api/v1/auth/session", "/actuator/health", "/realms/idem/protocol/openid-connect/token", "/oauth2/token/x", "/"}) {
            through(filter, request(other, "203.0.113.7"), passed);
            assertThat(passed[0]).as(other).isTrue();
        }
        through(filter(false, 0, 0, 30), request("/oauth2/token", "203.0.113.7"), passed);
        assertThat(passed[0]).as("끈 구성").isTrue();
        assertThat(counter.counts).isEmpty();

        for (String limited : IssuerRateLimitFilter.LIMITED) {
            through(filter, request(limited, "203.0.113.7"), passed);
            assertThat(passed[0]).as(limited).isTrue();
        }
        assertThat(counter.counts.get("idem:gate:issuer-rl:min:203.0.113.7:" + T0.getEpochSecond() / 60)).isEqualTo(IssuerRateLimitFilter.LIMITED.size());

        MockHttpServletRequest encoded = request("/oauth2/token", "198.51.100.9");
        encoded.setRequestURI("/oauth2/%74oken");
        through(filter, encoded, passed);
        assertThat(counter.counts).containsKey("idem:gate:issuer-rl:min:198.51.100.9:" + T0.getEpochSecond() / 60);
    }

    @Test
    @DisplayName("필터가 주소를 정해 두지 않은 요청은 소켓의 주소로 센다")
    void fallsBackToTheSocketAddress() throws Exception {
        through(filter(true, 5, 50, 30), request("/oauth2/token", null), new boolean[1]);

        assertThat(counter.counts).containsKey("idem:gate:issuer-rl:min:10.0.0.5:" + T0.getEpochSecond() / 60);
    }

    @Test
    @DisplayName("client 인증 실패가 많아도 막지 않는다 — 실패를 한도보다 많이 낸 주소의 토큰 · introspect · revoke 요청도 지나간다"
            + "(같은 주소를 쓰는 다른 기관이 함께 막히지 않는다)")
    void clientAuthFailuresDoNotCloseAnything() throws Exception {
        ClientAuthFailures failures = failures(3);
        for (int i = 0; i < 10; i++) failures.audited("203.0.113.7");
        IssuerRateLimitFilter filter = filter(true, 1000, 1000, 3);
        boolean[] passed = new boolean[1];

        for (String path : new String[] {"/oauth2/token", "/oauth2/introspect", "/oauth2/revoke"}) {
            MockHttpServletResponse response = through(filter, request(path, "203.0.113.7"), passed);
            assertThat(passed[0]).as(path).isTrue();
            assertThat(response.getStatus()).isEqualTo(200);
        }
    }

    @Test
    @DisplayName("감사에 적는 실패의 수 — 한 주소의 인증 실패(invalid_client · OAuth 오류가 아닌 인증 예외)는 분당 한도까지만 적는 처리기로, 넘기면 답만 하는 처리기로 간다. "
            + "요청이 틀린 것(invalid_grant)은 세지 않고 언제나 적는다. 다른 주소는 따로 세고, 다음 분에는 다시 적는다")
    void cappingHandler() throws Exception {
        ClientAuthFailures failures = failures(3);
        int[] recorded = new int[1];
        int[] unrecorded = new int[1];
        AuthenticationFailureHandler handler = failures.capping((request, response, exception) -> recorded[0]++,
                (request, response, exception) -> unrecorded[0]++);
        MockHttpServletRequest request = request("/oauth2/token", "203.0.113.7");
        String key = "idem:gate:issuer-rl:authfail:203.0.113.7:" + T0.getEpochSecond() / 60;

        handler.onAuthenticationFailure(request, new MockHttpServletResponse(), new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_CLIENT));
        handler.onAuthenticationFailure(request, new MockHttpServletResponse(), new BadCredentialsException("x"));
        handler.onAuthenticationFailure(request, new MockHttpServletResponse(), new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_GRANT));
        handler.onAuthenticationFailure(request, new MockHttpServletResponse(), new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_CLIENT));

        assertThat(recorded[0]).as("한도 안의 실패 셋 + 요청이 틀린 것 하나").isEqualTo(4);
        assertThat(unrecorded[0]).isZero();
        assertThat(counter.counts).containsOnlyKeys(key);
        assertThat(counter.counts.get(key)).isEqualTo(3);
        assertThat(counter.ttls.get(key)).isEqualTo(70);

        for (int i = 0; i < 5; i++) {
            handler.onAuthenticationFailure(request, new MockHttpServletResponse(), new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_CLIENT));
        }
        assertThat(recorded[0]).as("넘긴 실패는 적지 않는다").isEqualTo(4);
        assertThat(unrecorded[0]).as("답은 한다").isEqualTo(5);
        handler.onAuthenticationFailure(request, new MockHttpServletResponse(), new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_GRANT));
        assertThat(recorded[0]).as("요청이 틀린 것은 언제나 적는다").isEqualTo(5);

        handler.onAuthenticationFailure(request("/oauth2/token", "198.51.100.9"), new MockHttpServletResponse(),
                new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_CLIENT));
        assertThat(recorded[0]).as("다른 주소").isEqualTo(6);
        now = T0.plusSeconds(40);                                            // 10:01:00
        handler.onAuthenticationFailure(request, new MockHttpServletResponse(), new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_CLIENT));
        assertThat(recorded[0]).as("다음 분").isEqualTo(7);
        assertThat(unrecorded[0]).isEqualTo(5);

        // 2.0 fix-9(4차 점검 M2): 인증 전의 invalid_request(깨진 Basic 헤더 · 빈 secret)도 인증을 마치지 못한 실패다 — 세고, 넘기면 적지 않는다.
        // 종전에는 "secret 은 맞았다" 로 보고 한도 없이 적었다
        for (int i = 0; i < 3; i++) {
            handler.onAuthenticationFailure(request, new MockHttpServletResponse(), new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_REQUEST));
        }
        assertThat(recorded[0]).as("이번 분의 남은 둘만 적는다").isEqualTo(9);
        assertThat(unrecorded[0]).as("셋째는 답만 한다").isEqualTo(6);
    }

    @Test
    @DisplayName("발급 체인이 잡는 경로는 전부 한도 목록에 있다 — 체인에 닿는 경로가 한도 밖에 있으면 그 경로로 client 인증을 제한 없이 두드릴 수 있다(4차 점검 M1)")
    void everyChainEndpointIsLimited() {
        assertThat(IssuerRateLimitFilter.LIMITED).containsAll(io.github.hipstermin.idem.gate.issuer.IssuerSecurityConfiguration.FRAMEWORK_ENDPOINTS);
    }

    @Test
    @DisplayName("세지 못하면 적는다 — 감사를 잃지 않는다. 한도가 0 이면 세지 않고 모두 적는다")
    void cappingFailsOpenForTheAudit() {
        ClientAuthFailures failures = failures(1);
        counter.down = true;
        assertThat(failures.audited("203.0.113.7")).isTrue();
        assertThat(failures.audited("203.0.113.7")).isTrue();
        counter.down = false;

        ClientAuthFailures off = failures(0);
        for (int i = 0; i < 10; i++) assertThat(off.audited("198.51.100.9")).isTrue();
        assertThat(counter.counts).isEmpty();
    }
}
