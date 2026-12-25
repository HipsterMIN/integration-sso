package io.github.hipstermin.idem.plugin.anyid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.hipstermin.idem.common.error.PlatformErrorCode;
import io.github.hipstermin.idem.common.error.PlatformException;
import io.github.hipstermin.idem.common.spi.broker.BrokerAuthCompletion;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

@DisplayName("AnyIdController — /api/v1/anyid/* (플러그인)")
class AnyIdControllerTest {

    private AnyIdBrokerAdapter adapter;
    private BrokerAuthCompletion completion;
    private SsobDecryptor decryptor;
    private ObjectProvider<SsobDecryptor> decryptorProvider;
    private AnyIdProperties props;
    private MockMvc mvc;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        adapter = mock(AnyIdBrokerAdapter.class);
        completion = mock(BrokerAuthCompletion.class);
        decryptor = mock(SsobDecryptor.class);
        decryptorProvider = mock(ObjectProvider.class);
        when(decryptorProvider.getIfAvailable()).thenReturn(decryptor);
        props = new AnyIdProperties();
        props.setSrvcNo("SRVC-TEST");
        props.setAgencyCode("AG-TEST");
        props.setAgencyName("테스트기관");
        // 실패의 화면은 코어가 준다 — 코드와 추적 ID 만 싣는다
        when(completion.failureUrl(any(), any())).thenAnswer(inv ->
                "https://hub.example.test/api/v1/handoff/login/failed?code=" + inv.getArgument(0));
        mvc = MockMvcBuilders.standaloneSetup(
                new AnyIdController(adapter, decryptorProvider, completion, props, new ObjectMapper())).build();
    }

    /** 코어가 돌려주는 결과 — 돌아갈 곳과 세션 쿠키({@code feSessionId}, Secure)는 코어가 짓는다. */
    static BrokerAuthCompletion.Result result(String authResultId, String feSessionId, String returnTo) {
        return new BrokerAuthCompletion.Result(authResultId, feSessionId, returnTo,
                "feSessionId=" + feSessionId + "; Path=/; Secure; HttpOnly; SameSite=Lax");
    }

    @Test
    @DisplayName("POST /txId → yyyyMMddHHmmss-{8자리}")
    void issueTxId() throws Exception {
        mvc.perform(post("/api/v1/anyid/txId"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.txId").value(matchesPattern("\\d{14}-[0-9a-f]{8}")));
    }

    @Test
    @DisplayName("GET /{provider}/initiate → 어댑터가 준 URL 로 302")
    void initiate() throws Exception {
        when(adapter.initiateAuth(any(), any(), any(), any())).thenReturn("https://ui.example.test/mid");

        mvc.perform(get("/api/v1/anyid/mobile-id/initiate").param("returnUrl", "https://svc/done"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "https://ui.example.test/mid"));
    }

    @Test
    @DisplayName("GET /config·/health 는 비밀값을 내보내지 않는다")
    void configAndHealthExposeNoSecrets() throws Exception {
        props.getSso().setSecretCode("s3cr3t");
        props.getKms().setAppKey("appk3y");
        props.getPid().setClientSecret("pids3cr3t");

        String config = mvc.perform(get("/api/v1/anyid/config")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String health = mvc.perform(get("/api/v1/anyid/health")).andExpect(status().isOk())
                .andExpect(jsonPath("$.sdk").value("present"))
                .andReturn().getResponse().getContentAsString();

        assertThat(config + health).doesNotContain("s3cr3t").doesNotContain("appk3y").doesNotContain("pids3cr3t");
    }

    @Nested
    @DisplayName("POST /ssob (FE 호환 통합 엔드포인트)")
    class UnifiedSsob {

        @Test
        @DisplayName("복호화 성공 → 코어 완료 포트 호출, 2000 + 코어가 지은 세션 쿠키(feSessionId · Secure), ci 는 authResultId")
        void success() throws Exception {
            when(decryptor.decrypt("SSOB", "TX-1")).thenReturn(Map.of("ci", "CI-RAW", "authLvl", "2", "name", "홍길동"));
            when(completion.complete(any())).thenReturn(result("AR-1", "FS-1", "https://hub.example.test/api/v1/handoff/login/signed-in"));

            mvc.perform(post("/api/v1/anyid/ssob").contentType(MediaType.APPLICATION_JSON)
                            .header("X-Correlation-Id", "cid-9")
                            .content("{\"ssob\":\"SSOB\",\"tag\":\"TX-1\",\"userSeCd\":\"01\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.resultCode").value("2000"))
                    .andExpect(jsonPath("$.ci").value("AR-1"))
                    .andExpect(jsonPath("$.authLevel").value("L2"))
                    .andExpect(jsonPath("$.name").value("홍길동"))
                    .andExpect(header().string("Set-Cookie", containsString("feSessionId=FS-1")))
                    .andExpect(header().string("Set-Cookie", containsString("Secure")))
                    .andExpect(header().string("Set-Cookie", not(containsString("fe_session"))));

            ArgumentCaptor<BrokerAuthCompletion.Command> cmd = ArgumentCaptor.forClass(BrokerAuthCompletion.Command.class);
            verify(completion).complete(cmd.capture());
            assertThat(cmd.getValue().correlationId()).isEqualTo("cid-9");
            assertThat(cmd.getValue().providerCode()).isEqualTo("MOBILE_ID");   // userSeCd 01
            assertThat(cmd.getValue().providerTxId()).isEqualTo("TX-1");
            assertThat(cmd.getValue().rawIdentifier()).isEqualTo("CI-RAW");
            assertThat(cmd.getValue().authLevel()).isEqualTo("L2");
        }

        @Test
        @DisplayName("ssob 없음 → 400 / 5001")
        void missingSsob() throws Exception {
            mvc.perform(post("/api/v1/anyid/ssob").contentType(MediaType.APPLICATION_JSON).content("{\"tag\":\"TX-1\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.resultCode").value("5001"))
                    .andExpect(jsonPath("$.errorCode").value("MISSING_SSOB"));
        }

        @Test
        @DisplayName("SDK 미탑재(SsobDecryptor 빈 없음) → 503 / ANYID_SDK_UNAVAILABLE")
        void sdkUnavailable() throws Exception {
            when(decryptorProvider.getIfAvailable()).thenReturn(null);

            mvc.perform(post("/api/v1/anyid/ssob").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"ssob\":\"SSOB\",\"tag\":\"TX-1\"}"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.errorCode").value("ANYID_SDK_UNAVAILABLE"));
        }

        @Test
        @DisplayName("복호화 실패(PlatformException) → 400 / 5000 + 오류 코드")
        void decryptFails() throws Exception {
            when(decryptor.decrypt(any(), any()))
                    .thenThrow(new PlatformException(PlatformErrorCode.IDP_RESPONSE_INVALID, "cid", "복호화 실패"));

            mvc.perform(post("/api/v1/anyid/ssob").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"ssob\":\"SSOB\",\"tag\":\"TX-1\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.resultCode").value("5000"))
                    .andExpect(jsonPath("$.errorCode").value("IDP_RESPONSE_INVALID"));
        }
    }

    @Test
    @DisplayName("POST /{provider}/ssob → status=success, provider 정규화, 쿠키")
    void providerSsob() throws Exception {
        when(decryptor.decrypt("SSOB", "TX-2")).thenReturn(Map.of("ci", "CI-RAW", "authLvl", "3"));
        when(completion.complete(any())).thenReturn(result("AR-2", "FS-2", "https://hub.example.test/api/v1/handoff/login/signed-in"));

        mvc.perform(post("/api/v1/anyid/financial-cert/ssob").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ssob\":\"SSOB\",\"tag\":\"TX-2\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.provider").value("FINANCIAL_CERT"))
                .andExpect(jsonPath("$.authLevel").value("L3"))
                .andExpect(jsonPath("$.authResultId").value("AR-2"))
                .andExpect(cookie().value("feSessionId", "FS-2"))
                .andExpect(cookie().secure("feSessionId", true));
    }

    @Test
    @DisplayName("GET /{provider}/callback: txId 없음 · error 파라미터 → 코어의 안내 화면으로 302(2.0 fix-16). 사업자가 준 오류 글은 주소에 싣지 않는다")
    void callbackErrors() throws Exception {
        mvc.perform(get("/api/v1/anyid/easy-sign/callback"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "https://hub.example.test/api/v1/handoff/login/failed?code=MISSING_TX_ID"));
        mvc.perform(get("/api/v1/anyid/easy-sign/callback").param("error", "denied<script>").param("error_description", "비밀스러운 글"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "https://hub.example.test/api/v1/handoff/login/failed?code=ANYID_AUTH_FAILED"));
    }

    @Test
    @DisplayName("2.0 fix-16 (4차 점검 M9) — 콜백은 요청이 준 returnUrl 이 아니라 코어가 정한 곳으로 보낸다: 남의 주소를 대도 Location 에 닿지 않는다. "
            + "쿠키는 코어가 지은 것이다(로그인 프런트가 읽는 이름 · Secure)")
    void callbackGoesWhereTheCoreSays() throws Exception {
        when(adapter.verifySsoToken(eq("TX-9"), any())).thenReturn(new ObjectMapper().readTree("{\"userId\":\"u-1\",\"authLevel\":\"L2\"}"));
        when(completion.complete(any())).thenReturn(result("AR-9", "FS-9", "https://hub.example.test/api/v1/handoff/login/signed-in"));

        mvc.perform(get("/api/v1/anyid/easy-sign/callback").param("txId", "TX-9").param("returnUrl", "https://evil.example.org/phish"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "https://hub.example.test/api/v1/handoff/login/signed-in"))
                .andExpect(cookie().value("feSessionId", "FS-9"))
                .andExpect(cookie().secure("feSessionId", true));

        // 요청이 준 주소는 코어에 넘긴다 — 받을지는 코어가 본다
        ArgumentCaptor<BrokerAuthCompletion.Command> cmd = ArgumentCaptor.forClass(BrokerAuthCompletion.Command.class);
        verify(completion).complete(cmd.capture());
        assertThat(cmd.getValue().returnUrl()).isEqualTo("https://evil.example.org/phish");
    }

    @Test
    @DisplayName("2.0 fix-16 — SSO 로그인(귀환 주소가 없는 길)도 코어가 정한 곳으로 보낸다. 종전의 /conversion/complete 는 설치본에 없는 회원 포털의 경로였다")
    void ssoLoginGoesWhereTheCoreSays() throws Exception {
        when(decryptor.decrypt("SSOB", "TX-7")).thenReturn(Map.of("ci", "CI-RAW", "authLvl", "2"));
        when(completion.complete(any())).thenReturn(result("AR-7", "FS-7", "https://hub.example.test/api/v1/handoff/login/signed-in"));
        String data = java.util.Base64.getEncoder().encodeToString("{\"txId\":\"TX-7\",\"ssob\":\"SSOB\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8));

        mvc.perform(get("/api/v1/anyid/oidc/ssoLogin").param("data", data))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "https://hub.example.test/api/v1/handoff/login/signed-in"))
                .andExpect(cookie().value("feSessionId", "FS-7"));
    }
}
