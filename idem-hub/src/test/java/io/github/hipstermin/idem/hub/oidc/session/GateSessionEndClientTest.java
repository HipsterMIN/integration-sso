package io.github.hipstermin.idem.hub.oidc.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import io.github.hipstermin.idem.common.internal.InternalSignature;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

@DisplayName("gate 에 세션 종료를 알리는 호출 (2.0 PR-2.0-2e-1) — 내부 서명, 본문, 실패의 까닭")
class GateSessionEndClientTest {

    static final String SECRET = "unit-test-internal-sig-secret";
    static final String URL = "http://gate.internal:8081/api/v1/internal/oidc/session-end";

    RestTemplate rest;
    MockRestServiceServer gate;
    GateSessionEndClient sut;

    @BeforeEach
    void setUp() {
        rest = new RestTemplate();
        gate = MockRestServiceServer.bindTo(rest).build();
        sut = new GateSessionEndClient(rest);
        ReflectionTestUtils.setField(sut, "gateBaseUrl", "http://gate.internal:8081");
        ReflectionTestUtils.setField(sut, "internalSigSecret", SECRET);
    }

    @Test
    @DisplayName("서명(v2)을 달고 sid 와 까닭을 보낸다 — 받는 쪽(gate) · 메서드 · 경로 · 시각 · 1회용 값 · 본문의 해시 위에. 1회용 값과 상관관계 ID 는 시도마다 새것이다")
    void signedPost() {
        List<String> cids = new ArrayList<>();
        List<String> nonces = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            gate.expect(requestTo(URL)).andExpect(method(HttpMethod.POST))
                    .andExpect(header("X-Internal-Caller", "idem-hub"))
                    .andExpect(content().json("{\"sid\":\"sid-1\",\"reason\":\"LOGOUT\"}", org.springframework.test.json.JsonCompareMode.STRICT))
                    .andExpect(request -> {
                        String cid = request.getHeaders().getFirst("X-Correlation-Id");
                        cids.add(cid);
                        assertThat(cid).matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
                        long now = System.currentTimeMillis() / 1000L;
                        long ts = Long.parseLong(request.getHeaders().getFirst("X-Internal-Ts"));
                        assertThat(ts).isBetween(now - 2, now);
                        String nonce = request.getHeaders().getFirst("X-Internal-Nonce");
                        nonces.add(nonce);
                        byte[] sent = ((org.springframework.mock.http.client.MockClientHttpRequest) request).getBodyAsBytes();
                        assertThat(request.getHeaders().getFirst("X-Internal-Sig")).isEqualTo(InternalSignature.compute(
                                SECRET.getBytes(StandardCharsets.UTF_8), InternalSignature.HUB, InternalSignature.GATE, "POST",
                                "/api/v1/internal/oidc/session-end", ts, nonce, sent));
                    })
                    .andRespond(withSuccess("{\"revoked\":2}", MediaType.APPLICATION_JSON));
        }

        assertThat(sut.notifyEnded("sid-1", "LOGOUT")).isEqualTo(new GateSessionEndClient.Result(true, null));
        assertThat(sut.notifyEnded("sid-1", "LOGOUT").success()).isTrue();

        gate.verify();
        assertThat(cids).doesNotHaveDuplicates();
        assertThat(nonces).hasSize(2).doesNotHaveDuplicates().allMatch(n -> n.matches("[0-9a-f]{32}"));
    }

    @Test
    @DisplayName("gate 가 받지 않으면(401 · 404 · 5xx) 실패다 — 까닭에 상태가 남는다. 닿지 않아도 실패다(예외를 내지 않는다)")
    void failuresAreReported() {
        for (HttpStatus status : List.of(HttpStatus.UNAUTHORIZED, HttpStatus.NOT_FOUND, HttpStatus.BAD_REQUEST, HttpStatus.SERVICE_UNAVAILABLE)) {
            gate.reset();
            gate.expect(requestTo(URL)).andRespond(withStatus(status));
            GateSessionEndClient.Result result = sut.notifyEnded("sid-1", "LOGOUT");
            assertThat(result.success()).as(status.toString()).isFalse();
            assertThat(result.error()).isEqualTo("gate 응답 " + status.value());
        }
        gate.reset();
        gate.expect(requestTo(URL)).andRespond(request -> {
            throw new IOException("Connection refused");
        });
        GateSessionEndClient.Result unreachable = sut.notifyEnded("sid-1", "LOGOUT");
        assertThat(unreachable.success()).isFalse();
        assertThat(unreachable.error()).contains("Connection refused");
    }

    @Test
    @DisplayName("서명 비밀이 없으면 부르지 않는다 — 서명 없는 통지는 gate 가 받지 않는다")
    void noSecretNoCall() {
        ReflectionTestUtils.setField(sut, "internalSigSecret", " ");

        GateSessionEndClient.Result result = sut.notifyEnded("sid-1", "LOGOUT");

        assertThat(result.success()).isFalse();
        assertThat(result.error()).contains("IDEM_HUB_INTERNAL_SIG_SECRET");
        gate.verify();          // 기대한 호출이 없다 = 부르지 않았다
    }
}
