package io.github.hipstermin.idem.common.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

@DisplayName("내부 서명(v2)과 그 문 — 받는 쪽 · 메서드 · 경로 · 시각 · 1회용 값 · 본문을 묶는다. 묶인 것 하나만 달라도, 두 번째로 와도 받지 않는다(4차 점검 M5)")
class InternalSignatureFilterTest {

    static final String SECRET = "unit-test-internal-sig-secret-of-32+";
    static final byte[] KEY = SECRET.getBytes(StandardCharsets.UTF_8);
    static final Instant T0 = Instant.parse("2026-12-25T10:00:00Z");
    static final String PATH = "/api/internal/v1/oidc/login-requests";
    static final String BODY = "{\"tx\":\"abc\",\"clientId\":\"svc-a\"}";

    final AtomicReference<Instant> now = new AtomicReference<>(T0);
    final Clock clock = new Clock() {
        @Override public Instant instant() { return now.get(); }
        @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
    };
    final InternalNonceStore nonces = InternalNonceStore.inMemory(clock);
    final InternalSignatureFilter hub = filter(InternalSignature.HUB, InternalSignature.GATE, SECRET, nonces);

    InternalSignatureFilter filter(String self, String caller, String secret, InternalNonceStore store) {
        return new InternalSignatureFilter(self, Set.of(caller), secret, Duration.ofSeconds(60), store, clock, 4096);
    }

    /** gate 가 hub 에 보내는 요청 — 서명한 그대로. */
    MockHttpServletRequest fromGate(String method, String path, String query, String body) {
        Map<String, String> headers = InternalSignature.headers(KEY, InternalSignature.GATE, InternalSignature.HUB, method,
                path + (query == null ? "" : "?" + query), body == null ? null : body.getBytes(StandardCharsets.UTF_8), now.get());
        return request(method, path, query, body, headers);
    }

    static MockHttpServletRequest request(String method, String path, String query, String body, Map<String, String> headers) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        if (query != null) request.setQueryString(query);
        if (body != null) {
            request.setContent(body.getBytes(StandardCharsets.UTF_8));
            request.setContentType("application/json");
        }
        headers.forEach(request::addHeader);
        return request;
    }

    /** 문을 지난다 — 지났으면 컨트롤러가 받은 요청, 아니면 null. */
    record Outcome(int status, HttpServletRequest passed, MockHttpServletResponse response) {
    }

    Outcome through(InternalSignatureFilter filter, MockHttpServletRequest request) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        return new Outcome(response.getStatus(), (HttpServletRequest) chain.getRequest(), response);
    }

    @Test
    @DisplayName("서명이 맞는 요청은 지난다 — 표시가 남고, 본문은 컨트롤러가 다시 읽을 수 있고, 답에는 답한 쪽의 이름이 붙는다")
    void aSignedRequestPasses() throws Exception {
        Outcome post = through(hub, fromGate("POST", PATH, null, BODY));

        assertThat(post.status()).isEqualTo(200);
        assertThat(InternalSignatureFilter.verified(post.passed())).isTrue();
        assertThat(post.passed().getAttribute(InternalSignatureFilter.VERIFIED_ATTRIBUTE)).isEqualTo(InternalSignature.GATE);
        assertThat(new String(post.passed().getInputStream().readAllBytes(), StandardCharsets.UTF_8)).isEqualTo(BODY);
        assertThat(post.passed().getContentLength()).isEqualTo(BODY.getBytes(StandardCharsets.UTF_8).length);
        assertThat(post.response().getHeader(InternalSignature.HEADER_RESPONDER)).isEqualTo(InternalSignature.HUB);

        // 본문이 없는 요청(GET)과 쿼리가 있는 요청
        assertThat(through(hub, fromGate("GET", "/api/internal/v1/oidc/clients/svc-a", null, null)).status()).isEqualTo(200);
        assertThat(through(hub, fromGate("GET", "/api/internal/v1/oidc/clients/svc-a", "x=1&y=%2F", null)).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("묶인 것 하나만 달라도 받지 않는다(401) — 받는 쪽 · 메서드 · 경로 · 쿼리 · 본문 · 시각 · 1회용 값 · 보낸 쪽. 답에 까닭도, 답한 쪽의 이름도 없다")
    void anythingBoundThatDiffersIsRefused() throws Exception {
        Map<String, String> good = InternalSignature.headers(KEY, InternalSignature.GATE, InternalSignature.HUB, "POST", PATH,
                BODY.getBytes(StandardCharsets.UTF_8), T0);
        Map<String, MockHttpServletRequest> tampered = new LinkedHashMap<>();
        tampered.put("다른 경로로 옮겼다", request("POST", "/api/internal/v1/oidc/access", null, BODY, good));
        tampered.put("다른 메서드", request("PUT", PATH, null, BODY, good));
        tampered.put("쿼리를 붙였다", request("POST", PATH, "admin=true", BODY, good));
        tampered.put("본문을 바꿨다", request("POST", PATH, null, BODY.replace("svc-a", "svc-b"), good));
        tampered.put("본문을 뺐다", request("POST", PATH, null, null, good));
        tampered.put("시각을 고쳤다", request("POST", PATH, null, BODY, with(good, InternalSignature.HEADER_TS, Long.toString(T0.getEpochSecond() + 1))));
        tampered.put("1회용 값을 고쳤다", request("POST", PATH, null, BODY, with(good, InternalSignature.HEADER_NONCE, "0".repeat(32))));
        tampered.put("다른 비밀", request("POST", PATH, null, BODY, InternalSignature.headers("another-secret-another-secret-32ch".getBytes(StandardCharsets.UTF_8),
                InternalSignature.GATE, InternalSignature.HUB, "POST", PATH, BODY.getBytes(StandardCharsets.UTF_8), T0)));
        // hub 가 gate 에 보내는 서명(받는 쪽이 gate 다)을 hub 에 되돌려 보낸다 — 두 방향의 비밀이 같아도 통하지 않는다
        tampered.put("gate 로 가는 서명", request("POST", PATH, null, BODY, InternalSignature.headers(KEY, InternalSignature.HUB, InternalSignature.GATE,
                "POST", PATH, BODY.getBytes(StandardCharsets.UTF_8), T0)));
        tampered.put("보낸 쪽의 이름만 고쳤다", request("POST", PATH, null, BODY, with(with(InternalSignature.headers(KEY, InternalSignature.HUB,
                InternalSignature.GATE, "POST", PATH, BODY.getBytes(StandardCharsets.UTF_8), T0), InternalSignature.HEADER_CALLER, InternalSignature.GATE),
                "X-Ignored", "1")));

        for (Map.Entry<String, MockHttpServletRequest> t : tampered.entrySet()) {
            Outcome outcome = through(hub, t.getValue());
            assertThat(outcome.status()).as(t.getKey()).isEqualTo(401);
            assertThat(outcome.passed()).as(t.getKey() + " — 컨트롤러에 닿지 않는다").isNull();
            assertThat(outcome.response().getContentAsString()).as(t.getKey()).isEmpty();
            assertThat(outcome.response().getHeader(InternalSignature.HEADER_RESPONDER)).as(t.getKey()).isNull();
        }
        // 고치지 않은 것은 그 뒤에도 지난다 — 위의 시도들이 1회용 값을 쓰지 않았다(서명이 맞은 요청의 값만 적는다)
        assertThat(through(hub, request("POST", PATH, null, BODY, good)).status()).isEqualTo(200);
    }

    static Map<String, String> with(Map<String, String> headers, String name, String value) {
        Map<String, String> copy = new LinkedHashMap<>(headers);
        copy.put(name, value);
        return copy;
    }

    @Test
    @DisplayName("같은 요청은 한 번만 받는다 — 서명을 본 쪽이 그대로 다시 보내도 401. 다른 모듈의 저장소 칸과는 섞이지 않는다")
    void aReplayIsRefused() throws Exception {
        Map<String, String> headers = InternalSignature.headers(KEY, InternalSignature.GATE, InternalSignature.HUB, "POST", PATH,
                BODY.getBytes(StandardCharsets.UTF_8), T0);

        assertThat(through(hub, request("POST", PATH, null, BODY, headers)).status()).isEqualTo(200);
        assertThat(through(hub, request("POST", PATH, null, BODY, headers)).status()).as("두 번째").isEqualTo(401);
        now.set(T0.plusSeconds(59));
        assertThat(through(hub, request("POST", PATH, null, BODY, headers)).status()).as("서명이 통하는 시간 안에서는 계속").isEqualTo(401);
        now.set(T0.plusSeconds(61));
        assertThat(through(hub, request("POST", PATH, null, BODY, headers)).status()).as("그 뒤에는 시각으로 떨어진다").isEqualTo(401);

        // 같은 저장소를 쓰는 다른 모듈(gate)이 같은 값을 받아도 서로 막지 않는다
        now.set(T0);
        assertThat(nonces.firstUse(InternalSignature.GATE, headers.get(InternalSignature.HEADER_NONCE), Duration.ofSeconds(130))).isTrue();
        assertThat(nonces.firstUse(InternalSignature.HUB, headers.get(InternalSignature.HEADER_NONCE), Duration.ofSeconds(130))).isFalse();
    }

    @Test
    @DisplayName("시각이 60초 넘게 어긋난 서명은 받지 않는다 — 앞으로든 뒤로든. 그 요청의 본문은 읽지 않는다")
    void staleOrFutureSignaturesAreRefused() throws Exception {
        for (long skew : new long[] {-61, 61, -3600, 86_400}) {
            Map<String, String> headers = InternalSignature.headers(KEY, InternalSignature.GATE, InternalSignature.HUB, "POST", PATH,
                    BODY.getBytes(StandardCharsets.UTF_8), T0.plusSeconds(skew));
            MockHttpServletRequest request = request("POST", PATH, null, BODY, headers);
            assertThat(through(hub, request).status()).as(skew + "초").isEqualTo(401);
            assertThat(request.getInputStream().readAllBytes()).as("본문을 읽지 않았다").hasSize(BODY.length());
        }
        for (long skew : new long[] {-60, 60, 0}) {
            Map<String, String> headers = InternalSignature.headers(KEY, InternalSignature.GATE, InternalSignature.HUB, "POST", PATH,
                    BODY.getBytes(StandardCharsets.UTF_8), T0.plusSeconds(skew));
            assertThat(through(hub, request("POST", PATH, null, BODY, headers)).status()).as(skew + "초").isEqualTo(200);
        }
    }

    @Test
    @DisplayName("헤더가 없거나 꼴이 다르면 받지 않는다 — 종전 꼴(v1: HMAC(상관관계 ID:시각))의 서명, 모르는 보낸 쪽, 대문자 hex, 숫자가 아닌 시각")
    void malformedHeadersAreRefused() throws Exception {
        Map<String, String> good = InternalSignature.headers(KEY, InternalSignature.GATE, InternalSignature.HUB, "POST", PATH,
                BODY.getBytes(StandardCharsets.UTF_8), T0);
        Map<String, Map<String, String>> bad = new LinkedHashMap<>();
        bad.put("헤더가 하나도 없다", Map.of());
        bad.put("종전 꼴의 서명(접두가 없는 hex 64자)", with(good, InternalSignature.HEADER_SIG, "a".repeat(64)));
        bad.put("대문자 hex", with(good, InternalSignature.HEADER_SIG, good.get(InternalSignature.HEADER_SIG).toUpperCase()));
        bad.put("서명이 비었다", with(good, InternalSignature.HEADER_SIG, ""));
        bad.put("시각이 숫자가 아니다", with(good, InternalSignature.HEADER_TS, "now"));
        bad.put("시각이 음수다", with(good, InternalSignature.HEADER_TS, "-1"));
        bad.put("1회용 값이 짧다", with(good, InternalSignature.HEADER_NONCE, "abcd"));
        bad.put("모르는 보낸 쪽", with(good, InternalSignature.HEADER_CALLER, "idem-relay"));
        for (String missing : new String[] {InternalSignature.HEADER_SIG, InternalSignature.HEADER_TS, InternalSignature.HEADER_NONCE, InternalSignature.HEADER_CALLER}) {
            Map<String, String> without = new LinkedHashMap<>(good);
            without.remove(missing);
            bad.put(missing + " 가 없다", without);
        }
        for (Map.Entry<String, Map<String, String>> b : bad.entrySet()) {
            Outcome outcome = through(hub, request("POST", PATH, null, BODY, b.getValue()));
            assertThat(outcome.status()).as(b.getKey()).isEqualTo(401);
            assertThat(outcome.passed()).as(b.getKey()).isNull();
        }
    }

    @Test
    @DisplayName("본문은 상한까지만 읽는다 — 넘으면 413 이고 서명을 계산하지 않는다. 비밀이 없으면 모든 요청을 거절한다. 저장소에 닿지 않으면 받지 않는다(503)")
    void limitsAndFailures() throws Exception {
        String big = "{\"x\":\"" + "a".repeat(5000) + "\"}";
        assertThat(through(hub, fromGate("POST", PATH, null, big)).status()).as("상한(이 테스트는 4096바이트)을 넘는 본문").isEqualTo(413);
        assertThat(through(hub, fromGate("POST", PATH, null, "{\"x\":\"" + "a".repeat(4000) + "\"}")).status()).isEqualTo(200);

        for (String empty : new String[] {null, "", }) {
            assertThat(through(filter(InternalSignature.HUB, InternalSignature.GATE, empty, nonces), fromGate("POST", PATH, null, BODY)).status())
                    .as("비밀이 없는 문").isEqualTo(401);
        }

        InternalNonceStore down = (receiver, nonce, ttl) -> {
            throw new IllegalStateException("redis down");
        };
        Outcome outcome = through(filter(InternalSignature.HUB, InternalSignature.GATE, SECRET, down), fromGate("POST", PATH, null, BODY));
        assertThat(outcome.status()).isEqualTo(503);
        assertThat(outcome.passed()).as("한 번만 받는다는 것을 지킬 수 없으면 받지 않는다").isNull();
    }

    @Test
    @DisplayName("문을 지나지 않은 요청에는 표시가 없다 — 밖에서 같은 이름의 속성을 실어 올 수 없고(요청의 속성은 서버 안의 것이다), 문이 먼저 지운다")
    void unverifiedRequestsCarryNoMark() throws Exception {
        assertThat(InternalSignatureFilter.verified(new MockHttpServletRequest("POST", PATH))).isFalse();

        MockHttpServletRequest forged = request("POST", PATH, null, BODY, Map.of());
        forged.setAttribute(InternalSignatureFilter.VERIFIED_ATTRIBUTE, InternalSignature.GATE);       // 앞의 필터가 남겼다고 치자
        assertThat(through(hub, forged).status()).isEqualTo(401);
        assertThat(InternalSignatureFilter.verified(forged)).as("서명이 맞지 않으면 표시를 지운다").isFalse();
    }

    @Test
    @DisplayName("서명의 값 — 같은 입력이면 같고, 1회용 값은 부를 때마다 다르다. 꼴이 다른 이름 · 값으로는 만들지 않는다")
    void signatureValues() {
        String a = InternalSignature.compute(KEY, InternalSignature.GATE, InternalSignature.HUB, "post", PATH, 1_765_000_000L, "0".repeat(32), null);
        String b = InternalSignature.compute(KEY, InternalSignature.GATE, InternalSignature.HUB, "POST", PATH, 1_765_000_000L, "0".repeat(32), new byte[0]);
        assertThat(a).isEqualTo(b).matches("^v2=[0-9a-f]{64}$");
        Map<String, String> first = InternalSignature.headers(KEY, InternalSignature.GATE, InternalSignature.HUB, "GET", PATH, null, T0);
        Map<String, String> second = InternalSignature.headers(KEY, InternalSignature.GATE, InternalSignature.HUB, "GET", PATH, null, T0);
        assertThat(first.get(InternalSignature.HEADER_NONCE)).matches("^[0-9a-f]{32}$").isNotEqualTo(second.get(InternalSignature.HEADER_NONCE));
        assertThat(first.get(InternalSignature.HEADER_SIG)).isNotEqualTo(second.get(InternalSignature.HEADER_SIG));
        assertThat(first).containsOnlyKeys(InternalSignature.HEADER_CALLER, InternalSignature.HEADER_TS, InternalSignature.HEADER_NONCE, InternalSignature.HEADER_SIG);

        assertThatThrownBy(() -> InternalSignature.compute(new byte[0], InternalSignature.GATE, InternalSignature.HUB, "GET", PATH, 1L, "0".repeat(32), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> InternalSignature.compute(KEY, "gate\nidem-hub", InternalSignature.HUB, "GET", PATH, 1L, "0".repeat(32), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> InternalSignature.compute(KEY, InternalSignature.GATE, InternalSignature.HUB, "GET", PATH, 1L, "not-a-nonce", null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
