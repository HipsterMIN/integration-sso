package io.github.hipstermin.idem.hub.integration;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.hipstermin.idem.common.util.ApiKeyHashUtil;
import java.util.Map;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 2.0 PR-2.0-2f-1 끝-끝: 실제 PostgreSQL(Flyway V36 · JPA 대조) 위에서 관리 API 로 이용자 계정을 만들고 다룬다.
 */
@DisplayName("이용자 계정 관리 통합 — hub 전체 + 실제 PostgreSQL: 만들기 · 임시 비밀번호 · 상태 · 잠금 해제 · 2단계 초기화, 그리고 감사")
class LocalAccountIntegrationTest extends IntegrationTestBase {

    @LocalServerPort int port;
    @Autowired TestRestTemplate rest;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;

    private String url(String p) { return "http://localhost:" + port + p; }

    private ResponseEntity<String> call(HttpMethod m, String path, String body, HttpHeaders h) {
        return rest.exchange(url(path), m, new HttpEntity<>(body, h), String.class);
    }

    private HttpHeaders json(HttpHeaders base) {
        HttpHeaders h = new HttpHeaders();
        if (base != null) h.addAll(base);
        h.setContentType(MediaType.APPLICATION_JSON);
        h.set(AdminTestSupport.CSRF, "it");
        return h;
    }

    private JsonNode read(String s) throws Exception { return mapper.readTree(s); }

    @Test
    @DisplayName("관리자 세션 없이는 401 이다. 만들면 임시 비밀번호가 한 번 나가고 표에는 해시만 있다. 같은 이름은 409, 꼴이 아닌 이름은 400")
    void createStoresOnlyTheHash() throws Exception {
        assertThat(call(HttpMethod.GET, "/api/v1/admin/local-accounts", null, new HttpHeaders()).getStatusCode().value()).isEqualTo(401);
        assertThat(call(HttpMethod.POST, "/api/v1/admin/local-accounts", "{\"username\":\"it-nobody\"}", json(null)).getStatusCode().value()).isEqualTo(401);
        HttpHeaders admin = json(adminHeaders(rest, url("")));

        ResponseEntity<String> created = call(HttpMethod.POST, "/api/v1/admin/local-accounts",
                "{\"username\":\"it-user-create\",\"displayName\":\"통합 시험\"}", admin);

        assertThat(created.getStatusCode().value()).as(created.getBody()).isEqualTo(201);
        JsonNode body = read(created.getBody());
        String temp = body.path("temporaryPassword").asText();
        String accountId = body.path("account").path("accountId").asText();
        assertThat(temp).isNotBlank();
        assertThat(body.path("account").path("mustChangePassword").asBoolean()).isTrue();
        assertThat(body.path("account").has("passwordHash")).isFalse();
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM idem_hub.local_account WHERE account_id = ?", accountId);
        assertThat(row.get("username")).isEqualTo("it-user-create");
        assertThat(row.get("display_name")).isEqualTo("통합 시험");
        assertThat(row.get("status")).isEqualTo("ACTIVE");
        assertThat(row.get("created_by")).isEqualTo("admin");
        assertThat((String) row.get("password_hash")).isNotEqualTo(temp).doesNotContain(temp);
        assertThat(ApiKeyHashUtil.verify(temp, (String) row.get("password_hash"))).isTrue();

        ResponseEntity<String> again = call(HttpMethod.POST, "/api/v1/admin/local-accounts", "{\"username\":\"it-user-create\"}", admin);
        assertThat(again.getStatusCode().value()).isEqualTo(409);
        assertThat(read(again.getBody()).path("code").asText()).isEqualTo("E-HUB-151");
        ResponseEntity<String> bad = call(HttpMethod.POST, "/api/v1/admin/local-accounts", "{\"username\":\"Not A Name\"}", admin);
        assertThat(bad.getStatusCode().value()).isEqualTo(400);
        assertThat(read(bad.getBody()).path("code").asText()).isEqualTo("E-HUB-152");
        assertThat(call(HttpMethod.GET, "/api/v1/admin/local-accounts/" + accountId, null, admin).getBody()).contains("it-user-create")
                .doesNotContain((String) row.get("password_hash"));
        assertThat(call(HttpMethod.GET, "/api/v1/admin/local-accounts", null, admin).getBody()).contains("it-user-create");
        ResponseEntity<String> missing = call(HttpMethod.GET, "/api/v1/admin/local-accounts/no-such-account", null, admin);
        assertThat(missing.getStatusCode().value()).isEqualTo(404);
        assertThat(read(missing.getBody()).path("code").asText()).isEqualTo("E-HUB-150");
    }

    @Test
    @DisplayName("임시 비밀번호를 다시 내면 쓰던 해시가 이력으로 가고 새 값이 통한다. 비활성 · 다시 살리기 · 잠금 해제 · 2단계 초기화가 표에 반영되고 감사에 남는다")
    void lifecycleIsStoredAndAudited() throws Exception {
        HttpHeaders admin = json(adminHeaders(rest, url("")));
        JsonNode created = read(call(HttpMethod.POST, "/api/v1/admin/local-accounts", "{\"username\":\"it-user-life\"}", admin).getBody());
        String accountId = created.path("account").path("accountId").asText();
        String firstTemp = created.path("temporaryPassword").asText();
        String path = "/api/v1/admin/local-accounts/" + accountId;

        ResponseEntity<String> reset = call(HttpMethod.POST, path + "/reset-password", null, admin);

        assertThat(reset.getStatusCode().value()).as(reset.getBody()).isEqualTo(200);
        String secondTemp = read(reset.getBody()).path("temporaryPassword").asText();
        String hash = jdbc.queryForObject("SELECT password_hash FROM idem_hub.local_account WHERE account_id = ?", String.class, accountId);
        assertThat(secondTemp).isNotEqualTo(firstTemp);
        assertThat(ApiKeyHashUtil.verify(secondTemp, hash)).isTrue();
        assertThat(ApiKeyHashUtil.verify(firstTemp, hash)).isFalse();
        String kept = jdbc.queryForObject("SELECT password_hash FROM idem_hub.local_account_password_history WHERE account_id = ?", String.class, accountId);
        assertThat(ApiKeyHashUtil.verify(firstTemp, kept)).as("쓰던 해시는 이력으로 간다").isTrue();

        assertThat(read(call(HttpMethod.PUT, path, "{\"status\":\"DISABLED\",\"displayName\":\"이름\"}", admin).getBody()).path("status").asText()).isEqualTo("DISABLED");
        assertThat(call(HttpMethod.PUT, path, "{\"status\":\"LOCKED\"}", admin).getStatusCode().value()).isEqualTo(400);
        jdbc.update("UPDATE idem_hub.local_account SET status = 'LOCKED', failed_attempts = 5, locked_until = NOW() + INTERVAL '15 minutes', "
                + "totp_enrolled = TRUE, totp_secret_enc = 'v1:iv:ct' WHERE account_id = ?", accountId);
        assertThat(read(call(HttpMethod.POST, path + "/unlock", null, admin).getBody()).path("status").asText()).isEqualTo("ACTIVE");
        assertThat(read(call(HttpMethod.POST, path + "/reset-mfa", null, admin).getBody()).path("totpEnrolled").asBoolean()).isFalse();
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM idem_hub.local_account WHERE account_id = ?", accountId);
        assertThat(row.get("status")).isEqualTo("ACTIVE");
        assertThat(((Number) row.get("failed_attempts")).intValue()).isZero();
        assertThat(row.get("locked_until")).isNull();
        assertThat(row.get("totp_secret_enc")).isNull();
        assertThat(row.get("display_name")).isEqualTo("이름");

        Thread.sleep(800);                                                      // 감사는 비동기로 적힌다
        String audit = call(HttpMethod.GET, "/api/v1/admin/audit?category=ADMIN&size=100", null, admin).getBody();
        assertThat(audit).contains("LOCAL_ACCOUNT_CREATED", "LOCAL_ACCOUNT_PASSWORD_RESET", "LOCAL_ACCOUNT_UPDATED", "LOCAL_ACCOUNT_UNLOCKED",
                "LOCAL_ACCOUNT_MFA_RESET");
        assertThat(audit).doesNotContain(firstTemp).doesNotContain(secondTemp);
    }
}
