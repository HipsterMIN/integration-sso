package io.github.hipstermin.idem.hub.broker.nonoidc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.hipstermin.idem.common.domain.AuthResult;
import io.github.hipstermin.idem.common.domain.IdOAuthInput;
import io.github.hipstermin.idem.common.error.PlatformErrorCode;
import io.github.hipstermin.idem.common.error.PlatformException;
import io.github.hipstermin.idem.common.spi.broker.BrokerAuthCompletion;
import io.github.hipstermin.idem.hub.broker.BrokerController;
import io.github.hipstermin.idem.hub.broker.BrokerReturn;
import io.github.hipstermin.idem.hub.broker.BrokerService;
import io.github.hipstermin.idem.hub.broker.IdpBrokerService;
import io.github.hipstermin.idem.hub.fe.session.FeSession;
import io.github.hipstermin.idem.hub.fe.session.FeSessionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 2.0 fix-16 (4차 적대적 점검 M9) — 브로커에서 돌아오는 길의 세 자리(브로커 진입 · 비표준 사업자의 시작과 콜백 · 플러그인의 완료 포트)가
 * 모두 {@link BrokerReturn} 하나를 본다.
 */
@DisplayName("2.0 fix-16 — 브로커에서 돌아오는 길: 남의 귀환 주소로는 시작하지 않고, 끝나면 코어가 정한 곳으로 보내고, 쿠키는 코어가 짓는다")
class BrokerReturnPathTest {

    static final String HUB = "https://hub.example.org";
    static final String FRONT = HUB + "/api/v1/handoff/login/continue?req=r-1";
    static final String EVIL = "https://evil.example.org/phish";

    final BrokerReturn brokerReturn = new BrokerReturn(HUB);
    final BrokerService brokerService = mock(BrokerService.class);
    final IdpBrokerService idp = mock(IdpBrokerService.class);
    final FeSessionService sessions = mock(FeSessionService.class);
    final NonOidcAuthService auth = mock(NonOidcAuthService.class);

    MockMvc broker;
    MockMvc nonOidc;

    @BeforeEach
    void setUp() {
        broker = MockMvcBuilders.standaloneSetup(new BrokerController(brokerService, brokerReturn)).build();
        nonOidc = MockMvcBuilders.standaloneSetup(new NonOidcBrokerController(idp, brokerReturn, sessions, auth)).build();
        when(idp.normalizeResponse(anyString(), anyString(), anyString(), any())).thenReturn(IdOAuthInput.builder()
                .correlationId("cid").providerCode("PASS").providerTxId("TX-1").requestedAuthLevel(AuthResult.AuthLevel.L2)
                .identifierHash("hash-1").internalSignature("AR-1").build());
        when(sessions.create(anyString(), anyString(), anyString(), any()))
                .thenReturn(FeSession.builder().feSessionId("FS-1234567890").qimUserId("hash-1").build());
    }

    // ── 브로커 진입 ───────────────────────────────────────────────────────

    @Test
    @DisplayName("브로커 진입 — 남의 귀환 주소로는 시작하지 않는다(사업자로 넘기지 않고 hub 의 안내 화면으로). 로그인 프런트의 주소와 주소 없음은 그대로 간다")
    void brokerEntryRefusesAForeignReturnUrl() throws Exception {
        broker.perform(get("/api/v1/broker/pass/authorize").param("returnUrl", EVIL).header("X-Correlation-Id", "cid-1"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", HUB + "/api/v1/handoff/login/failed?code=RETURN_URL_NOT_ALLOWED&cid=cid-1"));
        verifyNoInteractions(brokerService);

        when(brokerService.buildAuthorizationUrl(eq("pass"), anyString(), eq(FRONT), eq("L1"))).thenReturn("https://idp.example.org/start");
        broker.perform(get("/api/v1/broker/pass/authorize").param("returnUrl", FRONT).header("X-Correlation-Id", "cid-2"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "https://idp.example.org/start"));

        when(brokerService.buildAuthorizationUrl(eq("pass"), anyString(), isNull(), eq("L1"))).thenReturn("https://idp.example.org/start2");
        broker.perform(get("/api/v1/broker/pass/authorize").header("X-Correlation-Id", "cid-3"))
                .andExpect(header().string("Location", "https://idp.example.org/start2"));
    }

    // ── 비표준 사업자 ─────────────────────────────────────────────────────

    @Test
    @DisplayName("비표준 사업자의 시작 — 남의 귀환 주소로는 시작하지 않는다")
    void nonOidcInitiateRefusesAForeignReturnUrl() throws Exception {
        nonOidc.perform(get("/api/v1/broker/pass/nonoidc/initiate").param("returnUrl", EVIL).header("X-Correlation-Id", "cid-1"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", HUB + "/api/v1/handoff/login/failed?code=RETURN_URL_NOT_ALLOWED&cid=cid-1"));
        verifyNoInteractions(idp);
    }

    @Test
    @DisplayName("비표준 사업자의 콜백 — 콜백의 returnUrl 은 요청이 고쳐 쓸 수 있는 쿼리 값이다: 남의 주소면 hub 의 안내 화면으로 보내고 세션에도 적지 않는다. "
            + "로그인 프런트의 주소면 그리로 보낸다. 쿠키는 코어의 것이다")
    void nonOidcCallbackGoesWhereTheCoreSays() throws Exception {
        nonOidc.perform(get("/api/v1/broker/pass/nonoidc/callback").param("txId", "TX-1").param("identifier", "id-1").param("returnUrl", EVIL))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", HUB + BrokerReturn.SIGNED_IN_PATH))
                .andExpect(cookie().value("feSessionId", "FS-1234567890"))
                .andExpect(cookie().secure("feSessionId", true))
                .andExpect(cookie().httpOnly("feSessionId", true));
        verify(sessions).create("hash-1", "AR-1", "L2", null);
        verify(sessions, never()).create(anyString(), anyString(), anyString(), eq(EVIL));

        nonOidc.perform(get("/api/v1/broker/pass/nonoidc/callback").param("txId", "TX-1").param("identifier", "id-1").param("returnUrl", FRONT))
                .andExpect(header().string("Location", FRONT));
        verify(sessions).create("hash-1", "AR-1", "L2", FRONT);

        // 귀환 주소가 없다 — 종전에는 /conversion/complete(설치본에 없는 회원 포털의 경로)로 보냈다
        nonOidc.perform(get("/api/v1/broker/pass/nonoidc/callback").param("txId", "TX-1").param("identifier", "id-1"))
                .andExpect(header().string("Location", HUB + BrokerReturn.SIGNED_IN_PATH));
    }

    @Test
    @DisplayName("실패 — hub 의 안내 화면으로 보낸다. 사업자가 준 오류 글과 예외의 글은 주소에 싣지 않는다(종전: /error?code=…&detail=…)")
    void failuresGoToTheHubsPageWithoutDetails() throws Exception {
        nonOidc.perform(get("/api/v1/broker/pass/nonoidc/callback").param("error", "access_denied").param("error_description", "<b>글</b>")
                        .header("X-Correlation-Id", "cid-9"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", HUB + "/api/v1/handoff/login/failed?code=NONOIDC_AUTH_FAILED&cid=cid-9"));
        nonOidc.perform(get("/api/v1/broker/pass/nonoidc/callback").param("identifier", "id-1").header("X-Correlation-Id", "cid-9"))
                .andExpect(header().string("Location", HUB + "/api/v1/handoff/login/failed?code=MISSING_TX_ID&cid=cid-9"));

        when(idp.normalizeResponse(anyString(), anyString(), anyString(), any()))
                .thenThrow(new PlatformException(PlatformErrorCode.IDO_PROVIDER_NOT_CONFIGURED, "cid-9", "내부 사정이 담긴 글 http://10.0.0.5:8082"));
        nonOidc.perform(get("/api/v1/broker/pass/nonoidc/callback").param("txId", "TX-1").param("identifier", "id-1").header("X-Correlation-Id", "cid-9"))
                .andExpect(header().string("Location", HUB + "/api/v1/handoff/login/failed?code="
                        + PlatformErrorCode.IDO_PROVIDER_NOT_CONFIGURED.getCode() + "&cid=cid-9"));
    }

    // ── 플러그인의 완료 포트 ───────────────────────────────────────────────

    @Test
    @DisplayName("플러그인의 완료 포트 — 돌아갈 곳과 쿠키를 코어가 정해 준다: 남의 주소는 안내 화면으로 바뀌고 세션에 적히지 않는다. 실패의 화면도 코어가 준다")
    void completionPortDecidesTheReturn() {
        when(auth.processAuth(any())).thenReturn("AR-7");
        when(sessions.create(eq("AR-7"), eq("AR-7"), eq("L2"), any())).thenReturn(FeSession.builder().feSessionId("FS-7").build());
        DirectBrokerAuthCompletion completion = new DirectBrokerAuthCompletion(auth, sessions, brokerReturn);

        BrokerAuthCompletion.Result foreign = completion.complete(new BrokerAuthCompletion.Command("cid", "EASY_SIGN", "TX-7", "CI", "L2", EVIL));
        assertThat(foreign.returnTo()).isEqualTo(HUB + BrokerReturn.SIGNED_IN_PATH);
        assertThat(foreign.sessionCookie()).startsWith("feSessionId=FS-7").contains("Secure").contains("HttpOnly");
        verify(sessions).create("AR-7", "AR-7", "L2", null);

        BrokerAuthCompletion.Result front = completion.complete(new BrokerAuthCompletion.Command("cid", "EASY_SIGN", "TX-7", "CI", "L2", FRONT));
        assertThat(front.returnTo()).isEqualTo(FRONT);
        verify(sessions).create("AR-7", "AR-7", "L2", FRONT);

        assertThat(completion.failureUrl("ANYID_CALLBACK_ERROR", "cid-1")).isEqualTo(HUB + "/api/v1/handoff/login/failed?code=ANYID_CALLBACK_ERROR&cid=cid-1");
    }
}
