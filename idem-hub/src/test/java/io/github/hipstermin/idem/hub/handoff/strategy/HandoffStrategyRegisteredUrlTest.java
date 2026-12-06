package io.github.hipstermin.idem.hub.handoff.strategy;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import io.github.hipstermin.idem.common.domain.AuthResult;
import io.github.hipstermin.idem.common.domain.HandoffTicket;
import io.github.hipstermin.idem.common.http.HttpClientJson;
import io.github.hipstermin.idem.common.json.JsonMappers;
import io.github.hipstermin.idem.hub.domain.AgencyMeta;
import io.github.hipstermin.idem.hub.infrastructure.AgencyMetaRepository;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

/**
 * Handoff 전략(Bridge · Apache 게이트 · 내부 SSO)이 기관이 등록한 주소로 보내는 요청. 실제 {@link RestTemplate} 으로 본다 —
 * 주소를 문자열로 넘기면 URI 템플릿이 되어 {@code %XX} 가 한 번 더 인코딩되고 중괄호는 URI 변수로 읽힌다(그러면 예외인데 전략은
 * 예외를 삼키므로 푸시가 조용히 빠진다).
 */
@DisplayName("Handoff 전략 — 기관이 등록한 주소 그대로 보낸다")
class HandoffStrategyRegisteredUrlTest {

    private static final String AG = "AG1";

    private final AgencyMetaRepository agencies = mock(AgencyMetaRepository.class);
    private final RestTemplate rest = HttpClientJson.pin(new RestTemplate());
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(rest).build();
    private final HandoffTicket ticket = HandoffTicket.builder().ticketId("t-1").agencyCode(AG).qimUserId("u1")
            .authLevel(AuthResult.AuthLevel.L2).expiresAt(Instant.parse("2026-12-06T00:05:00Z")).build();

    private void registered(AgencyMeta.AgencyMetaBuilder meta) {
        given(agencies.findByCode(AG)).willReturn(Optional.of(meta.agencyCode(AG).active(true).build()));
    }

    @Test
    @DisplayName("Bridge: 등록한 주소 + /api/handoff/push — 주소의 %2F 가 %252F 가 되지 않는다")
    void bridge() {
        registered(AgencyMeta.builder().bridgeEndpoint("https://bridge.agency.example/tenant%2Fa"));
        server.expect(requestTo("https://bridge.agency.example/tenant%2Fa/api/handoff/push")).andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Agency-Code", AG)).andExpect(jsonPath("$.ticketId").value("t-1"))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        new BridgeHandoffStrategy(agencies, rest, JsonMappers.lenient()).postIssue(ticket, null, "cid-1");

        server.verify();
    }

    @Test
    @DisplayName("Apache 게이트: 등록한 주소 그대로 — 쿼리의 %3D 가 %253D 가 되지 않는다")
    void apacheGate() {
        registered(AgencyMeta.builder().apacheGateEndpoint("https://gw.agency.example/idem/session?key=abc%3D%3D&zone=a%2Fb"));
        server.expect(requestTo("https://gw.agency.example/idem/session?key=abc%3D%3D&zone=a%2Fb")).andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Handoff-Token", "t-1")).andExpect(header("X-Remote-User", "u1"))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        new ApacheGateHandoffStrategy(agencies, rest).postIssue(ticket, null, "cid-1");

        server.verify();
    }

    @Test
    @DisplayName("내부 SSO: 등록한 주소 + /internal/sso-session — 주소의 %20 이 %2520 이 되지 않는다")
    void internalSso() {
        registered(AgencyMeta.builder().ssoDomain("https://sso.agency.example/realm%20a"));
        server.expect(requestTo("https://sso.agency.example/realm%20a/internal/sso-session")).andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.ticketId").value("t-1"))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        new InternalSsoHandoffStrategy(agencies, rest).postIssue(ticket, null, "cid-1");

        server.verify();
    }

    @Test
    @DisplayName("주소에 중괄호가 있어도 나간다 — 종전에는 URI 변수로 읽혀 예외가 났고, 전략이 예외를 삼켜 푸시가 조용히 빠졌다")
    void bracesDoNotSilentlyDropThePush() {
        registered(AgencyMeta.builder().apacheGateEndpoint("https://gw.agency.example/idem/session?filter={all}"));
        server.expect(requestTo("https://gw.agency.example/idem/session?filter=%7Ball%7D")).andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        new ApacheGateHandoffStrategy(agencies, rest).postIssue(ticket, null, "cid-1");

        server.verify();
    }
}
