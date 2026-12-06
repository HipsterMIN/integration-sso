package io.github.hipstermin.idem.hub.webhook;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.BDDMockito.*;

import io.github.hipstermin.idem.hub.audit.AuditLogPublisher;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.match.MockRestRequestMatchers;
import org.springframework.test.web.client.response.MockRestResponseCreators;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

/**
 * WebhookDispatchOutboxRelay 단위 테스트
 *
 * <p>테스트 전략: Observable behavior 기반 — DB 내부 SQL 대신
 * 감사 로그(auditLogPublisher) + HTTP 호출(restTemplate)을 통해 검증.
 *
 * <p>검증 범위:
 * <ul>
 *   <li>HTTP 200 성공 → WEBHOOK_DISPATCHED 감사 로그 발행, WEBHOOK_DISPATCH_FAILED 미발행</li>
 *   <li>HTTP 5xx / 네트워크 오류 → maxRetry 미초과 시 WEBHOOK_DISPATCH_FAILED 감사 로그 미발행</li>
 *   <li>maxRetry 초과 → WEBHOOK_DISPATCH_FAILED 감사 로그 발행</li>
 *   <li>HTTP 404/410 → 즉시 WEBHOOK_DISPATCH_FAILED 발행 (재시도 없음)</li>
 *   <li>PENDING 레코드 없으면 HTTP 요청 없음</li>
 *   <li>HMAC 서명 — computeHmacSignature() 호출 및 "timestamp.payload" 형식 검증</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("WebhookDispatchOutboxRelay 단위 테스트")
class WebhookDispatchOutboxRelayTest {

    @Mock JdbcTemplate               jdbcTemplate;
    @Mock RestTemplate               restTemplate;
    @Mock WebhookDispatcherService   webhookDispatcherService;
    @Mock AuditLogPublisher          auditLogPublisher;
    @Mock WebhookSigningSecrets      signingSecrets;

    WebhookDispatchOutboxRelay sut;

    private static final String DISPATCH_ID     = "dispatch-001";
    private static final String AGENCY_CODE     = "AGENCY-001";
    private static final String ENDPOINT_URL    = "https://agency.example.org/webhook";
    private static final String PAYLOAD_JSON    = "{\"eventType\":\"HANDOFF_ISSUED\"}";
    private static final String CORRELATION_ID  = "corr-001";
    private static final String SOURCE_EVENT_ID = "src-evt-001";
    private static final String EVENT_TYPE      = "HANDOFF_ISSUED";

    @BeforeEach
    void setUp() {
        sut = new WebhookDispatchOutboxRelay(
                jdbcTemplate, restTemplate, webhookDispatcherService, auditLogPublisher, signingSecrets);
        // 1.1.1 G1-4: 봉인값이 없으면 종전 컬럼(signing_secret_hash)의 원문을 돌려주는 실제 규칙과 같게
        given(signingSecrets.resolve(any(), any()))
                .willAnswer(inv -> inv.getArgument(0) != null ? "unsealed:" + inv.getArgument(0) : inv.getArgument(1));
        ReflectionTestUtils.setField(sut, "relayEnabled",       true);   // @Value 주입 없이 boolean 기본값=false → 명시 활성화
        ReflectionTestUtils.setField(sut, "relayIntervalMs",   500L);
        ReflectionTestUtils.setField(sut, "relayBatchSize",    50);
        ReflectionTestUtils.setField(sut, "defaultMaxRetry",   3);
        ReflectionTestUtils.setField(sut, "connectTimeoutMs",  3000);
        ReflectionTestUtils.setField(sut, "readTimeoutMs",     8000);
        ReflectionTestUtils.setField(sut, "platformVersion",   "1.0");

        given(webhookDispatcherService.computeHmacSignature(any(), any()))
                .willReturn("sha256=aabbccdd");
        willDoNothing().given(auditLogPublisher).publish(any());

        // jdbcTemplate.update() — varargs 모두 허용, 리턴 1
        given(jdbcTemplate.update(anyString(), (Object[]) any())).willReturn(1);
    }

    // ── 픽스처 헬퍼 ─────────────────────────────────────────────────────────

    /**
     * fetchPendingBatch() 결과 Mock 데이터 생성
     * retry_count와 max_retry를 주입하여 재시도 상태를 시뮬레이션
     */
    private Map<String, Object> buildRow(int retryCount, int maxRetry) {
        return Map.of(
                "dispatch_id",       DISPATCH_ID,
                "agency_code",       AGENCY_CODE,
                "endpoint_url",      ENDPOINT_URL,
                "source_event_id",   SOURCE_EVENT_ID,
                "source_event_type", EVENT_TYPE,
                "correlation_id",    CORRELATION_ID,
                "payload",           PAYLOAD_JSON,
                "retry_count",       retryCount,
                "max_retry",         maxRetry,
                "signing_secret_hash", "signing-secret"
        );
    }

    /** fetchPendingBatch() queryForList stub 설정 헬퍼 */
    private void stubPendingBatch(int retryCount, int maxRetry) {
        given(jdbcTemplate.queryForList(anyString(), (Object[]) any()))
                .willReturn(List.of(buildRow(retryCount, maxRetry)));
    }

    /** fetchPendingBatch() 빈 결과 stub */
    private void stubEmptyBatch() {
        given(jdbcTemplate.queryForList(anyString(), (Object[]) any()))
                .willReturn(List.of());
    }

    // ════════════════════════════════════════════════════════════════════════
    // 정상 발송 성공
    // ════════════════════════════════════════════════════════════════════════
    @Nested
    @DisplayName("HTTP 2xx 발송 성공")
    class SuccessTests {

        @Test
        @DisplayName("HTTP 200 응답 → WEBHOOK_DISPATCHED 감사 로그 발행")
        void http200_publishesAuditDispatched() {
            stubPendingBatch(0, 3);
            given(restTemplate.exchange(any(URI.class), any(), any(), eq(String.class)))
                    .willReturn(ResponseEntity.ok("OK"));

            sut.relay();

            then(auditLogPublisher).should(times(1)).publish(argThat(entry ->
                    "WEBHOOK_DISPATCHED".equals(entry.eventAction())
                    && AGENCY_CODE.equals(entry.agencyCode())
                    && "WEBHOOK".equals(entry.resourceType())
            ));
        }

        @Test
        @DisplayName("HTTP 200 성공 시 WEBHOOK_DISPATCH_FAILED 감사 로그 미발행")
        void http200_doesNotPublishFailureAudit() {
            stubPendingBatch(0, 3);
            given(restTemplate.exchange(any(URI.class), any(), any(), eq(String.class)))
                    .willReturn(ResponseEntity.ok("OK"));

            sut.relay();

            then(auditLogPublisher).should(never()).publish(argThat(entry ->
                    "WEBHOOK_DISPATCH_FAILED".equals(entry.eventAction())
            ));
        }

        @Test
        @DisplayName("PENDING 레코드 없으면 HTTP 요청 없음")
        void noPendingRecords_skipsHttpCall() {
            stubEmptyBatch();

            sut.relay();

            then(restTemplate).shouldHaveNoInteractions();
        }

        @Test
        @DisplayName("PENDING 레코드 없으면 감사 로그 발행 없음")
        void noPendingRecords_noAuditLog() {
            stubEmptyBatch();

            sut.relay();

            then(auditLogPublisher).should(never()).publish(any());
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    // 재시도 로직 (retry_count < maxRetry)
    // ════════════════════════════════════════════════════════════════════════
    @Nested
    @DisplayName("재시도 로직 — maxRetry 미초과 시 FAILED 미전환")
    class RetryTests {

        @Test
        @DisplayName("HTTP 5xx (retry_count=0, max=3) → WEBHOOK_DISPATCH_FAILED 미발행 (RETRYING)")
        void http5xx_firstAttempt_doesNotPublishFailureAudit() {
            stubPendingBatch(0, 3);  // retry_count=0 < maxRetry=3
            given(restTemplate.exchange(any(URI.class), any(), any(), eq(String.class)))
                    .willThrow(new HttpServerErrorException(HttpStatus.INTERNAL_SERVER_ERROR));

            sut.relay();

            // RETRYING 상태 → FAILED 감사 로그 미발행
            then(auditLogPublisher).should(never()).publish(argThat(entry ->
                    "WEBHOOK_DISPATCH_FAILED".equals(entry.eventAction())
            ));
        }

        @Test
        @DisplayName("HTTP 5xx (retry_count=2, max=3) → WEBHOOK_DISPATCH_FAILED 미발행 (RETRYING)")
        void http5xx_secondToLastAttempt_doesNotPublishFailureAudit() {
            stubPendingBatch(2, 3);  // retry_count=2 < maxRetry=3
            given(restTemplate.exchange(any(URI.class), any(), any(), eq(String.class)))
                    .willThrow(new HttpServerErrorException(HttpStatus.BAD_GATEWAY));

            sut.relay();

            then(auditLogPublisher).should(never()).publish(argThat(entry ->
                    "WEBHOOK_DISPATCH_FAILED".equals(entry.eventAction())
            ));
        }

        @Test
        @DisplayName("네트워크 타임아웃(ResourceAccessException, retry_count=0) → RETRYING")
        void networkTimeout_firstAttempt_doesNotPublishFailureAudit() {
            stubPendingBatch(0, 3);
            given(restTemplate.exchange(any(URI.class), any(), any(), eq(String.class)))
                    .willThrow(new ResourceAccessException("Connection timed out"));

            sut.relay();

            then(auditLogPublisher).should(never()).publish(argThat(entry ->
                    "WEBHOOK_DISPATCH_FAILED".equals(entry.eventAction())
            ));
        }

        @Test
        @DisplayName("HTTP 5xx → HTTP 요청 1회만 시도 (동일 relay() 내 재시도 없음)")
        void http5xx_onlyOneHttpAttemptPerRelay() {
            stubPendingBatch(0, 3);
            given(restTemplate.exchange(any(URI.class), any(), any(), eq(String.class)))
                    .willThrow(new HttpServerErrorException(HttpStatus.INTERNAL_SERVER_ERROR));

            sut.relay();

            // relay()는 1건당 1회 HTTP 시도 — next_retry_at 예약 후 종료
            then(restTemplate).should(times(1))
                    .exchange(any(URI.class), any(), any(), eq(String.class));
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    // DEAD_LETTER 전환 (retry_count >= maxRetry)
    // ════════════════════════════════════════════════════════════════════════
    @Nested
    @DisplayName("FAILED(DEAD_LETTER) 전환 — 최대 재시도 초과")
    class DeadLetterTests {

        @Test
        @DisplayName("retry_count=3 == maxRetry(3) 에서 5xx → WEBHOOK_DISPATCH_FAILED 발행")
        void retryExhausted_publishesAuditFailure() {
            stubPendingBatch(3, 3);  // retry_count == maxRetry → 즉시 FAILED
            given(restTemplate.exchange(any(URI.class), any(), any(), eq(String.class)))
                    .willThrow(new HttpServerErrorException(HttpStatus.SERVICE_UNAVAILABLE));

            sut.relay();

            then(auditLogPublisher).should(times(1)).publish(argThat(entry ->
                    "WEBHOOK_DISPATCH_FAILED".equals(entry.eventAction())
                    && AGENCY_CODE.equals(entry.agencyCode())
            ));
        }

        @Test
        @DisplayName("retry_count=3 == maxRetry(3) 에서 5xx → WEBHOOK_DISPATCHED 미발행")
        void retryExhausted_doesNotPublishSuccess() {
            stubPendingBatch(3, 3);
            given(restTemplate.exchange(any(URI.class), any(), any(), eq(String.class)))
                    .willThrow(new HttpServerErrorException(HttpStatus.SERVICE_UNAVAILABLE));

            sut.relay();

            then(auditLogPublisher).should(never()).publish(argThat(entry ->
                    "WEBHOOK_DISPATCHED".equals(entry.eventAction())
            ));
        }

        @Test
        @DisplayName("HTTP 404 → retry_count=0이어도 즉시 WEBHOOK_DISPATCH_FAILED 발행")
        void http404_immediatelyFails_publishesAuditFailure() {
            stubPendingBatch(0, 3);  // retry_count=0 이어도 404는 즉시 FAILED
            given(restTemplate.exchange(any(URI.class), any(), any(), eq(String.class)))
                    .willThrow(HttpClientErrorException.create(
                            HttpStatus.NOT_FOUND, "Not Found", null, null, null));

            sut.relay();

            then(auditLogPublisher).should(times(1)).publish(argThat(entry ->
                    "WEBHOOK_DISPATCH_FAILED".equals(entry.eventAction())
                    && AGENCY_CODE.equals(entry.agencyCode())
            ));
        }

        @Test
        @DisplayName("HTTP 410 → retry_count=0이어도 즉시 WEBHOOK_DISPATCH_FAILED 발행")
        void http410_immediatelyFails_publishesAuditFailure() {
            stubPendingBatch(0, 3);
            given(restTemplate.exchange(any(URI.class), any(), any(), eq(String.class)))
                    .willThrow(HttpClientErrorException.create(
                            HttpStatus.GONE, "Gone", null, null, null));

            sut.relay();

            then(auditLogPublisher).should(times(1)).publish(argThat(entry ->
                    "WEBHOOK_DISPATCH_FAILED".equals(entry.eventAction())
            ));
        }

        @Test
        @DisplayName("3회 relay() 시나리오: retry_count=0→2→3, 3번째에서 FAILED 감사 로그 발행")
        void threeConsecutiveRelays_thirdPublishesFailure() {
            // relay 1: retry_count=0 (< 3) → RETRYING
            stubPendingBatch(0, 3);
            given(restTemplate.exchange(any(URI.class), any(), any(), eq(String.class)))
                    .willThrow(new HttpServerErrorException(HttpStatus.INTERNAL_SERVER_ERROR));
            sut.relay();
            then(auditLogPublisher).should(never()).publish(argThat(entry ->
                    "WEBHOOK_DISPATCH_FAILED".equals(entry.eventAction())));

            // relay 2: retry_count=2 (< 3) → RETRYING
            reset(restTemplate, auditLogPublisher);
            willDoNothing().given(auditLogPublisher).publish(any());
            given(webhookDispatcherService.computeHmacSignature(any(), any()))
                    .willReturn("sha256=aabbccdd");
            given(jdbcTemplate.queryForList(anyString(), (Object[]) any()))
                    .willReturn(List.of(buildRow(2, 3)));
            given(restTemplate.exchange(any(URI.class), any(), any(), eq(String.class)))
                    .willThrow(new HttpServerErrorException(HttpStatus.INTERNAL_SERVER_ERROR));
            sut.relay();
            then(auditLogPublisher).should(never()).publish(argThat(entry ->
                    "WEBHOOK_DISPATCH_FAILED".equals(entry.eventAction())));

            // relay 3: retry_count=3 (== 3) → FAILED
            reset(restTemplate, auditLogPublisher);
            willDoNothing().given(auditLogPublisher).publish(any());
            given(webhookDispatcherService.computeHmacSignature(any(), any()))
                    .willReturn("sha256=aabbccdd");
            given(jdbcTemplate.queryForList(anyString(), (Object[]) any()))
                    .willReturn(List.of(buildRow(3, 3)));
            given(restTemplate.exchange(any(URI.class), any(), any(), eq(String.class)))
                    .willThrow(new HttpServerErrorException(HttpStatus.INTERNAL_SERVER_ERROR));
            sut.relay();

            then(auditLogPublisher).should(times(1)).publish(argThat(entry ->
                    "WEBHOOK_DISPATCH_FAILED".equals(entry.eventAction())
                    && AGENCY_CODE.equals(entry.agencyCode())
            ));
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    // HMAC 서명 헤더 첨부 검증
    // ════════════════════════════════════════════════════════════════════════
    @Nested
    @DisplayName("X-Webhook-Signature 헤더 — HMAC-SHA256 서명")
    class SignatureHeaderTests {

        @Test
        @DisplayName("relay()가 단건당 computeHmacSignature() 1회 호출")
        void relay_callsComputeHmacSignatureOnce() {
            stubPendingBatch(0, 3);
            given(restTemplate.exchange(any(URI.class), any(), any(), eq(String.class)))
                    .willReturn(ResponseEntity.ok("OK"));

            sut.relay();

            then(webhookDispatcherService).should(times(1))
                    .computeHmacSignature(any(), eq("signing-secret"));
        }

        @Test
        @DisplayName("서명 대상은 'epochSec.payloadJson' 형식 — 재사용 공격 방지")
        void relay_signsTimestampDotPayload() {
            stubPendingBatch(0, 3);
            given(restTemplate.exchange(any(URI.class), any(), any(), eq(String.class)))
                    .willReturn(ResponseEntity.ok("OK"));

            sut.relay();

            // computeHmacSignature(signTarget, secret) — signTarget = "{epochSec}.{payloadJson}"
            ArgumentCaptor<String> signTargetCaptor = ArgumentCaptor.forClass(String.class);
            then(webhookDispatcherService).should(times(1))
                    .computeHmacSignature(signTargetCaptor.capture(), any());

            String signTarget = signTargetCaptor.getValue();
            // "{epochSec}.{payloadJson}" 형식
            assertThat(signTarget).contains("." + PAYLOAD_JSON);
            // 앞부분은 숫자 (Unix epoch 초)
            String[] parts = signTarget.split("\\.", 2);
            assertThat(parts[0]).matches("\\d+");
        }

        @Test
        @DisplayName("서명 실패(computeHmacSignature 예외)해도 relay()가 예외 전파하지 않음")
        void signatureFailure_doesNotPropagateException() {
            stubPendingBatch(0, 3);
            given(webhookDispatcherService.computeHmacSignature(any(), any()))
                    .willThrow(new RuntimeException("HMAC key error"));

            assertThatNoException().isThrownBy(() -> sut.relay());
        }
    }

    // ═════════════════════════════════════════════════════════════
    // 2.0 — 등록된 주소는 다시 인코딩하지 않는다
    // ═════════════════════════════════════════════════════════════
    @Nested
    @DisplayName("기관이 등록한 주소")
    class RegisteredAddressTests {

        private void pending(String endpointUrl) {
            Map<String, Object> row = new java.util.HashMap<>(buildRow(0, 3));
            row.put("endpoint_url", endpointUrl);
            given(jdbcTemplate.queryForList(anyString(), (Object[]) any())).willReturn(List.of(row));
        }

        @Test
        @DisplayName("주소 그대로 나간다 — 주소의 %XX 를 다시 인코딩하지 않는다(종전: 문자열로 넘겨 %3D 가 %253D 가 됐다). 실제 RestTemplate 으로 본다")
        void registeredUrlIsSentAsRegistered() {
            String registered = "https://agency.example.org/webhook?key=abc%3D%3D&next=%2Fa";
            RestTemplate real = new RestTemplate();
            MockRestServiceServer server = MockRestServiceServer.bindTo(real).build();
            server.expect(MockRestRequestMatchers.requestTo(registered))
                    .andExpect(MockRestRequestMatchers.method(HttpMethod.POST))
                    .andExpect(MockRestRequestMatchers.content().string(PAYLOAD_JSON))
                    .andRespond(MockRestResponseCreators.withSuccess());
            WebhookDispatchOutboxRelay withRealClient = new WebhookDispatchOutboxRelay(jdbcTemplate, real, webhookDispatcherService, auditLogPublisher, signingSecrets);
            ReflectionTestUtils.setField(withRealClient, "relayEnabled", true);
            ReflectionTestUtils.setField(withRealClient, "relayBatchSize", 50);
            ReflectionTestUtils.setField(withRealClient, "defaultMaxRetry", 3);
            ReflectionTestUtils.setField(withRealClient, "platformVersion", "1.0");
            pending(registered);

            withRealClient.relay();

            server.verify();
            then(auditLogPublisher).should().publish(argThat(entry -> "WEBHOOK_DISPATCHED".equals(entry.eventAction())));
        }

        @Test
        @DisplayName("주소에 중괄호가 있어도 나간다(종전: URI 변수로 읽혀 발송이 실패했다). 쓸 수 없는 글자만 인코딩한다")
        void bracesInRegisteredUrl() {
            pending("https://agency.example.org/webhook?filter={all}&name=가 나");
            given(restTemplate.exchange(any(URI.class), any(), any(), eq(String.class))).willReturn(ResponseEntity.ok("OK"));

            sut.relay();

            ArgumentCaptor<URI> sent = ArgumentCaptor.forClass(URI.class);
            then(restTemplate).should().exchange(sent.capture(), any(), any(), eq(String.class));
            assertThat(sent.getValue()).hasToString("https://agency.example.org/webhook?filter=%7Ball%7D&name=%EA%B0%80%20%EB%82%98");
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // 2.0 fix-3 — 본문은 바이트로 보내고 Content-Length 는 그 길이다
    // ═══════════════════════════════════════════════════════════════════════
    @Nested
    @DisplayName("본문과 Content-Length")
    class BodyTests {

        private static final String KOREAN_PAYLOAD = "{\"eventType\":\"HANDOFF_REVOKED\",\"revokeReason\":\"관리자 회수 — 분실 신고\"}";

        private void pendingPayload(String endpointUrl, String payload) {
            Map<String, Object> row = new java.util.HashMap<>(buildRow(0, 3));
            row.put("endpoint_url", endpointUrl);
            row.put("payload", payload);
            given(jdbcTemplate.queryForList(anyString(), (Object[]) any())).willReturn(List.of(row));
        }

        @Test
        @DisplayName("본문에 한글이 있어도 나간다 — Content-Length 는 바이트 수다(종전: 글자 수를 적어 요청이 나가지 못했다). 운영과 같은 요청 공장 · 실제 소켓")
        void nonAsciiPayloadIsSentWhole() throws Exception {
            List<String> lengths = new java.util.concurrent.CopyOnWriteArrayList<>();
            List<byte[]> bodies = new java.util.concurrent.CopyOnWriteArrayList<>();
            com.sun.net.httpserver.HttpServer agency = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
            agency.createContext("/hook", exchange -> {
                lengths.add(exchange.getRequestHeaders().getFirst("Content-Length"));
                bodies.add(exchange.getRequestBody().readAllBytes());
                exchange.sendResponseHeaders(200, -1);
                exchange.close();
            });
            agency.start();
            try {
                // IdoWebConfig#webhookRestTemplate 과 같은 요청 공장 — 적은 길이와 본문이 다르면 이 공장이 요청을 끊는다("too many bytes written")
                org.springframework.http.client.SimpleClientHttpRequestFactory factory = new org.springframework.http.client.SimpleClientHttpRequestFactory();
                factory.setConnectTimeout(java.time.Duration.ofSeconds(3));
                factory.setReadTimeout(java.time.Duration.ofSeconds(5));
                RestTemplate real = io.github.hipstermin.idem.common.http.HttpClientJson.pin(new RestTemplate(factory));
                WebhookDispatchOutboxRelay withRealClient = new WebhookDispatchOutboxRelay(jdbcTemplate, real, webhookDispatcherService, auditLogPublisher, signingSecrets);
                ReflectionTestUtils.setField(withRealClient, "relayEnabled", true);
                ReflectionTestUtils.setField(withRealClient, "relayBatchSize", 50);
                ReflectionTestUtils.setField(withRealClient, "defaultMaxRetry", 3);
                ReflectionTestUtils.setField(withRealClient, "platformVersion", "1.0");
                pendingPayload("http://127.0.0.1:" + agency.getAddress().getPort() + "/hook", KOREAN_PAYLOAD);

                withRealClient.relay();

                byte[] expected = KOREAN_PAYLOAD.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                assertThat(expected.length).as("이 본문은 글자 수와 바이트 수가 다르다").isGreaterThan(KOREAN_PAYLOAD.length());
                assertThat(bodies).as("기관이 받은 요청").hasSize(1);
                assertThat(bodies.get(0)).isEqualTo(expected);
                assertThat(lengths).containsExactly(String.valueOf(expected.length));
                then(auditLogPublisher).should().publish(argThat(entry -> "WEBHOOK_DISPATCHED".equals(entry.eventAction())));
            } finally {
                agency.stop(0);
            }
        }

        @Test
        @DisplayName("서명한 글과 보내는 바이트가 같다 — 서명 대상은 'epochSec.본문' 이고, 보내는 본문은 그 본문의 UTF-8 바이트이며 Content-Length 가 그 길이다")
        void signedTextEqualsSentBytes() {
            pendingPayload(ENDPOINT_URL, KOREAN_PAYLOAD);
            given(restTemplate.exchange(any(URI.class), any(), any(), eq(String.class))).willReturn(ResponseEntity.ok("OK"));

            sut.relay();

            ArgumentCaptor<String> signed = ArgumentCaptor.forClass(String.class);
            then(webhookDispatcherService).should().computeHmacSignature(signed.capture(), any());
            @SuppressWarnings({"unchecked", "rawtypes"})
            ArgumentCaptor<org.springframework.http.HttpEntity<?>> sent = (ArgumentCaptor) ArgumentCaptor.forClass(org.springframework.http.HttpEntity.class);
            then(restTemplate).should().exchange(any(URI.class), eq(HttpMethod.POST), sent.capture(), eq(String.class));
            assertThat(sent.getValue().getBody()).isInstanceOf(byte[].class);
            byte[] body = (byte[]) sent.getValue().getBody();
            assertThat(new String(body, java.nio.charset.StandardCharsets.UTF_8)).isEqualTo(KOREAN_PAYLOAD);
            assertThat(signed.getValue()).endsWith("." + KOREAN_PAYLOAD);
            assertThat(sent.getValue().getHeaders().getContentLength()).isEqualTo(body.length);
            assertThat(sent.getValue().getHeaders().getContentType()).isEqualTo(org.springframework.http.MediaType.APPLICATION_JSON);
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // 1.1.1 G1-4 — 서명 비밀 봉인
    // ═══════════════════════════════════════════════════════════════════════
    @Nested
    @DisplayName("서명 비밀 (KMS 봉인)")
    class SigningSecretTests {

        @Test
        @DisplayName("봉인값(signing_secret_sealed)이 있으면 복호화한 원문으로 서명한다")
        void sealedSecretIsUnsealedForSigning() {
            Map<String, Object> row = new java.util.HashMap<>(buildRow(0, 3));
            row.put("signing_secret_sealed", "local:v1:abc");
            given(jdbcTemplate.queryForList(anyString(), (Object[]) any())).willReturn(List.of(row));
            given(restTemplate.exchange(any(URI.class), any(), any(), eq(String.class)))
                    .willReturn(ResponseEntity.ok("ok"));

            sut.relay();

            verify(webhookDispatcherService).computeHmacSignature(any(), eq("unsealed:local:v1:abc"));
        }

        @Test
        @DisplayName("서명 비밀이 없는 기관(엔드포인트만 등록)은 HTTP 를 부르지 않고 즉시 FAILED + WEBHOOK_DISPATCH_FAILED(NO_SIGNING_SECRET)")
        void noSecretFailsImmediately() {
            Map<String, Object> row = new java.util.HashMap<>(buildRow(0, 3));
            row.put("signing_secret_hash", null);
            given(jdbcTemplate.queryForList(anyString(), (Object[]) any())).willReturn(List.of(row));

            sut.relay();

            verifyNoInteractions(restTemplate);
            verify(webhookDispatcherService, never()).computeHmacSignature(any(), any());
            ArgumentCaptor<AuditLogPublisher.AuditEntry> entry = ArgumentCaptor.forClass(AuditLogPublisher.AuditEntry.class);
            verify(auditLogPublisher).publish(entry.capture());
            assertThat(entry.getValue().eventAction()).isEqualTo("WEBHOOK_DISPATCH_FAILED");
            assertThat(entry.getValue().outcomeDetail()).contains("NO_SIGNING_SECRET");
        }
    }
}
