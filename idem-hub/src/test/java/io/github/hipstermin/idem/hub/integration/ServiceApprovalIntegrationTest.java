package io.github.hipstermin.idem.hub.integration;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 시험 항목 C-7 "승인" (G2-14, 2026-10-16 — 수동(콘솔) → 자동).
 *
 * <p>콘솔에서 SYSTEM_ADMIN 이 하는 일을 API 로 그대로 밟는다: 표준 OIDC(OIDC_RP) 서비스를 {@code INACTIVE} 로 등록(승인 전) →
 * 발급 엔진(gate)이 묻는 것에 "꺼진 client" 로 답하고 로그인 요청을 받지 않는다 → 변경 사유를 달아 {@code ACTIVE} 로 저장(승인) →
 * 같은 물음에 켜진 client 로 답하고 로그인 요청을 받는다. 감사 {@code TENANT_PROFILE_UPDATED} 와 프로파일 이력의
 * {@code change_reason} 에 사유가 남는다.
 *
 * <p>2.0 PR-2.0-2h-1: 1.2 까지는 Keycloak client 의 {@code enabled} 와 토큰 교환 때의 판정({@code /api/internal/v1/oidc-rp/access})을
 * 보았다. 이제 client 는 프로파일 그 자체라 Keycloak 대역이 없다 — gate 가 실제로 부르는 내부 API 둘(client 조회 · 로그인 요청 등록)을 본다.
 */
@DisplayName("C-7 승인 — INACTIVE 등록 → 표준 OIDC 로그인 요청 거부, ACTIVE 저장(사유) → 허용·감사·이력 통합 테스트")
class ServiceApprovalIntegrationTest extends IntegrationTestBase {

    private static final String SIG_SECRET = "integration-test-internal-sig-secret";
    private static final String CODE       = "IT_C7_APPROVE";
    private static final String REASON_ONBOARD = "C-7 onboarding (inactive until approval)";
    private static final String REASON_APPROVE = "C-7 approval: SYSTEM_ADMIN activated the service";

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("idem.hub.gate.internal-sig-secret", () -> SIG_SECRET);
    }

    @LocalServerPort int port;
    @Autowired TestRestTemplate rest;
    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired ObjectMapper om;

    private String url(String p) { return "http://localhost:" + port + p; }

    @BeforeEach
    void setUp() {
        wireMockServer.resetAll();     // 이 테스트는 바깥을 부르지 않는다 — 다른 클래스가 남긴 대역만 치운다
        jdbcTemplate.update("DELETE FROM idem_hub.agency_meta_history WHERE agency_code = ?", CODE);
        jdbcTemplate.update("DELETE FROM idem_hub.agency_webhook_config WHERE agency_code = ?", CODE);
        jdbcTemplate.update("DELETE FROM idem_hub.agency_meta WHERE agency_code = ?", CODE);
    }

    private static String profile(String status) {
        return "{\"schemaVersion\":1,"
                + "\"service\":{\"code\":\"" + CODE + "\",\"name\":\"C-7 승인 기관\",\"status\":\"" + status + "\"},"
                + "\"protocol\":{\"type\":\"OIDC_RP\",\"oidc\":{\"redirectUris\":[\"https://rp.example.org/login/oauth2/code/idem\"],"
                + "\"backchannelLogoutUri\":\"https://rp.example.org/bc\"}},"
                + "\"policy\":{\"minAuthLevel\":\"L1\"}}";
    }

    private ResponseEntity<String> putProfile(String body, String reason) {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        withAdmin(h, rest, url(""));
        h.set("X-Change-Reason", reason);
        return rest.exchange(url("/api/v1/admin/services/" + CODE + "/profile"), HttpMethod.PUT, new HttpEntity<>(body, h), String.class);
    }

    private JsonNode adminGet(String path) throws Exception {
        ResponseEntity<String> r = rest.exchange(url(path), HttpMethod.GET, new HttpEntity<>(adminHeaders(rest, url(""))), String.class);
        assertThat(r.getStatusCode().value()).as("GET %s body=%s", path, r.getBody()).isEqualTo(200);
        return om.readTree(r.getBody());
    }

    /** gate 와 같은 규격의 내부 서명 — HMAC("{cid}:{epoch}") */
    private static HttpHeaders signed() {
        String cid = UUID.randomUUID().toString();
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        h.set("X-Correlation-Id", cid);
        h.set("X-Internal-Caller", "idem-gate");
        h.set("X-Internal-Sig", CryptoProviders.current().hmacSha256Hex(SIG_SECRET.getBytes(StandardCharsets.UTF_8),
                cid + ":" + (System.currentTimeMillis() / 1000L)));
        return h;
    }

    /** gate 가 인가 요청을 받을 때 묻는 것 — 이 client 가 있는가, 켜져 있는가 */
    private JsonNode clientView() throws Exception {
        ResponseEntity<String> r = rest.exchange(url("/api/internal/v1/oidc/clients/" + CODE), HttpMethod.GET, new HttpEntity<>(signed()), String.class);
        assertThat(r.getStatusCode().value()).as("client body=%s", r.getBody()).isEqualTo(200);
        return om.readTree(r.getBody());
    }

    /** gate 가 로그인을 hub 에 맡길 때 부르는 것 — 꺼진 client 의 로그인 요청은 받지 않는다(404) */
    private ResponseEntity<String> loginRequest() {
        String body = "{\"tx\":\"c7-" + UUID.randomUUID().toString().replace("-", "") + "\",\"clientId\":\"" + CODE + "\"}";
        return rest.exchange(url("/api/internal/v1/oidc/login-requests"), HttpMethod.POST, new HttpEntity<>(body, signed()), String.class);
    }

    /** 감사는 비동기(@Async) 적재 — 잠깐 기다린다 */
    private JsonNode auditPage(String action, int minTotal) throws Exception {
        JsonNode page = null;
        for (int i = 0; i < 50; i++) {
            page = adminGet("/api/v1/admin/audit?agencyCode=" + CODE + "&action=" + action + "&size=5");
            if (page.path("total").asLong() >= minTotal) return page;
            Thread.sleep(100);
        }
        return page;
    }

    @Test
    @DisplayName("INACTIVE 등록 → 꺼진 client · 로그인 요청 404; 사유를 달아 ACTIVE 저장 → 켜진 client · 로그인 요청 200 · 감사 · 이력 사유")
    void approvalActivatesService() throws Exception {
        // ① 승인 전: INACTIVE 로 등록 — 프로파일이 곧 client 이고, 꺼져 있다
        ResponseEntity<String> created = putProfile(profile("INACTIVE"), REASON_ONBOARD);
        assertThat(created.getStatusCode().value()).as(created.getBody()).isEqualTo(200);
        assertThat(adminGet("/api/v1/admin/services/" + CODE + "/profile").path("service").path("status").asText()).isEqualTo("INACTIVE");
        JsonNode before = adminGet("/api/v1/admin/services/" + CODE + "/oidc-client");
        assertThat(before.path("provisioned").asBoolean()).isTrue();
        assertThat(before.path("enabled").asBoolean()).isFalse();

        // ② gate 의 물음: 꺼진 client 다 — 로그인 요청을 받지 않는다
        assertThat(clientView().path("active").asBoolean()).isFalse();
        ResponseEntity<String> refused = loginRequest();
        assertThat(refused.getStatusCode().value()).as(refused.getBody()).isEqualTo(404);

        // ③ 승인: SYSTEM_ADMIN 이 사유를 달아 ACTIVE 저장
        ResponseEntity<String> approved = putProfile(profile("ACTIVE"), REASON_APPROVE);
        assertThat(approved.getStatusCode().value()).as(approved.getBody()).isEqualTo(200);
        assertThat(adminGet("/api/v1/admin/services/" + CODE + "/profile").path("service").path("status").asText()).isEqualTo("ACTIVE");
        JsonNode client = adminGet("/api/v1/admin/services/" + CODE + "/oidc-client");
        assertThat(client.path("provisioned").asBoolean()).isTrue();
        assertThat(client.path("enabled").asBoolean()).isTrue();
        assertThat(client.path("clientId").asText()).isEqualTo(CODE);

        // ④ 같은 물음에 켜진 client 로 답하고, 로그인 요청을 받아 로그인 프런트의 주소를 내준다
        assertThat(clientView().path("active").asBoolean()).isTrue();
        ResponseEntity<String> accepted = loginRequest();
        assertThat(accepted.getStatusCode().value()).as(accepted.getBody()).isEqualTo(200);
        assertThat(om.readTree(accepted.getBody()).path("loginUrl").asText()).contains("/api/v1/handoff/login/oidc?req=");

        // ⑤ 감사: 생성·갱신이 SYSTEM 범주로 남는다(행위자 = 관리자 계정, 자원 = 서비스)
        JsonNode updated = auditPage("TENANT_PROFILE_UPDATED", 1);
        assertThat(updated.path("total").asLong()).as(updated.toString()).isGreaterThanOrEqualTo(1);
        JsonNode row = updated.path("items").get(0);
        assertThat(row.path("actorId").asText()).isEqualTo(AdminTestSupport.USERNAME);
        assertThat(row.path("resourceType").asText()).isEqualTo("TENANT_PROFILE");
        assertThat(row.path("resourceId").asText()).isEqualTo(CODE);
        assertThat(row.path("outcome").asText()).isEqualTo("SUCCESS");
        assertThat(auditPage("TENANT_PROFILE_CREATED", 1).path("total").asLong()).isGreaterThanOrEqualTo(1);

        // ⑥ 이력: 변경 사유가 원문 그대로 — 최신 행이 승인 사유, 그 앞이 등록 사유
        assertThat(jdbcTemplate.queryForList("SELECT change_reason FROM idem_hub.agency_meta_history WHERE agency_code = ? ORDER BY changed_at DESC", String.class, CODE))
                .containsExactly(REASON_APPROVE, REASON_ONBOARD);
    }
}
