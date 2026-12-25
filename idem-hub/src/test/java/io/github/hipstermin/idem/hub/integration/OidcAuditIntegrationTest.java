package io.github.hipstermin.idem.hub.integration;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.hipstermin.idem.common.util.UuidV7;
import io.github.hipstermin.idem.hub.audit.anomaly.AnomalyRules;
import io.github.hipstermin.idem.hub.audit.anomaly.AuditAnomalyScorer;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
 * 2.0 PR-2.0-2e-4a — gate 의 발급 엔진에서 난 사건을 hub 의 감사로 받는다({@code POST /api/internal/v1/oidc/audit-events}).
 * 실제 HTTP · 실제 PostgreSQL 이다. gate 는 이 테스트다.
 */
@DisplayName("2.0 — gate 의 사건을 감사로 받는다: 내부 서명, 사건의 id 로 한 번만, 발생 시각 그대로, 분류 OIDC · 출처 idem-gate, "
        + "읽지 못하는 묶음은 통째로 400, 이상 탐지의 커서를 깨지 않는다")
class OidcAuditIntegrationTest extends IntegrationTestBase {

    private static final String SIG_SECRET = "integration-test-internal-sig-secret";
    private static final String PATH = "/api/internal/v1/oidc/audit-events";

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("idem.hub.gate.internal-sig-secret", () -> SIG_SECRET);
    }

    @LocalServerPort int port;
    @Autowired TestRestTemplate rest;
    @Autowired JdbcTemplate jdbc;
    @Autowired AuditAnomalyScorer scorer;
    @Autowired ObjectMapper om;

    private String url(String p) {
        return "http://localhost:" + port + p;
    }

    @org.junit.jupiter.api.BeforeEach
    void actAsGate() {
        GateSigner.attach(rest.getRestTemplate());
    }

    /** gate 가 다는 내부 서명(v2) — 실제 서명은 보내는 순간에 GateSigner 가 한다(메서드 · 경로 · 본문을 묶는다). */
    private static HttpHeaders signed(String secret) {
        String cid = UUID.randomUUID().toString();
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        h.set("X-Correlation-Id", cid);
        if (secret != null) GateSigner.mark(h, secret);      // 보내는 순간에 서명한다 — 메서드 · 경로 · 본문 위에
        return h;
    }

    /** gate 가 보내는 것과 같은 꼴의 사건 — id 는 난 시각의 UUID v7 이다. */
    private static Map<String, Object> event(Instant at, String action, String outcome, String actorType, String actorId, String clientId) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("id", UuidV7.generateAt(at));
        e.put("occurredAt", at.truncatedTo(ChronoUnit.MILLIS).toString());
        e.put("action", action);
        e.put("outcome", outcome);
        e.put("actorType", actorType);
        if (actorId != null) e.put("actorId", actorId);
        if (clientId != null) e.put("clientId", clientId);
        return e;
    }

    private ResponseEntity<String> send(List<Map<String, Object>> events) {
        return send(events, signed(SIG_SECRET));
    }

    private ResponseEntity<String> send(List<Map<String, Object>> events, HttpHeaders headers) {
        return rest.exchange(url(PATH), HttpMethod.POST, new HttpEntity<>(om.writeValueAsString(Map.of("events", events)), headers), String.class);
    }

    private Map<String, Object> row(Object auditId) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT audit_id, event_category, event_action, actor_type, actor_id, resource_type, "
                + "resource_id, agency_code, correlation_id, source_system, source_ip, outcome, outcome_detail, metadata::text AS metadata, "
                + "kafka_published, occurred_at FROM idem_hub.audit_log WHERE audit_id = ?", auditId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private long rowsOf(String agency) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM idem_hub.audit_log WHERE agency_code = ?", Long.class, agency);
    }

    @Test
    @DisplayName("받은 사건은 감사 행이 된다 — 행의 id 는 사건의 id, 시각은 사건이 난 시각, 분류는 OIDC, 출처는 idem-gate. 같은 사건이 다시 와도 한 번만 들어간다. "
            + "관리 콘솔의 감사 조회에 그대로 보인다")
    void eventsBecomeAuditRows() throws Exception {
        String agency = "AG_OIDC_AUDIT_IT";
        Instant t1 = Instant.now().minusSeconds(90).truncatedTo(ChronoUnit.MILLIS);
        Instant t2 = t1.plusSeconds(30);
        Map<String, Object> issued = event(t1, "OIDC_TOKEN_ISSUED", "SUCCESS", "USER", "qim-2e4-0001", agency);
        issued.put("resourceType", "OIDC_AUTHORIZATION");
        issued.put("resourceId", "auth-2e4-0001");
        issued.put("sourceIp", "203.0.113.7");
        issued.put("metadata", Map.of("sid", "sid-2e4-0001", "grant", "authorization_code", "scope", "openid profile"));
        Map<String, Object> denied = event(t2, "OIDC_TOKEN_DENIED", "FAILURE", "USER", "qim-2e4-0001", agency);
        denied.put("detail", "hub 가 거부했다 — E-HUB-120");
        denied.put("metadata", Map.of("deniedBy", "hub", "revoked", true, "count", 3));

        ResponseEntity<String> first = send(List.of(issued, denied));

        assertThat(first.getStatusCode().value()).as(first.getBody()).isEqualTo(200);
        assertThat(om.readTree(first.getBody())).isEqualTo(om.readTree("{\"accepted\":2,\"duplicates\":0}"));
        assertThat(first.getHeaders().getCacheControl()).isEqualTo("no-store");
        Map<String, Object> row = row(issued.get("id"));
        assertThat(row).containsEntry("event_category", "OIDC").containsEntry("event_action", "OIDC_TOKEN_ISSUED")
                .containsEntry("actor_type", "USER").containsEntry("actor_id", "qim-2e4-0001")
                .containsEntry("resource_type", "OIDC_AUTHORIZATION").containsEntry("resource_id", "auth-2e4-0001")
                .containsEntry("agency_code", agency).containsEntry("source_system", "idem-gate").containsEntry("source_ip", "203.0.113.7")
                .containsEntry("outcome", "SUCCESS").containsEntry("kafka_published", false);
        assertThat(row.get("correlation_id")).isNull();
        assertThat(row.get("outcome_detail")).isNull();
        assertThat(((Timestamp) row.get("occurred_at")).toInstant()).isEqualTo(t1);              // 받은 시각이 아니라 난 시각
        assertThat(om.readTree((String) row.get("metadata")).path("sid").asText()).isEqualTo("sid-2e4-0001");
        Map<String, Object> second = row(denied.get("id"));
        assertThat(second).containsEntry("outcome", "FAILURE").containsEntry("outcome_detail", "hub 가 거부했다 — E-HUB-120");
        assertThat(om.readTree((String) second.get("metadata")).path("revoked").asBoolean()).isTrue();
        assertThat(om.readTree((String) second.get("metadata")).path("count").asInt()).isEqualTo(3);

        // 같은 묶음이 다시 왔다(gate 는 "적어도 한 번" 보낸다) — 한 번만 들어가 있다
        ResponseEntity<String> again = send(List.of(issued, denied));
        assertThat(again.getStatusCode().value()).isEqualTo(200);
        assertThat(om.readTree(again.getBody())).isEqualTo(om.readTree("{\"accepted\":0,\"duplicates\":2}"));
        // 새것과 섞여 와도 새것만 들어간다. 다시 온 사건이 내용을 바꿔 와도 처음 것이 남는다
        Map<String, Object> revoked = event(t2.plusSeconds(1), "OIDC_TOKEN_REVOKED", "SUCCESS", "USER", "qim-2e4-0001", agency);
        Map<String, Object> altered = new LinkedHashMap<>(issued);
        altered.put("actorId", "qim-someone-else");
        ResponseEntity<String> mixed = send(List.of(altered, revoked));
        assertThat(om.readTree(mixed.getBody())).isEqualTo(om.readTree("{\"accepted\":1,\"duplicates\":1}"));
        assertThat(rowsOf(agency)).isEqualTo(3);
        assertThat(row(issued.get("id"))).containsEntry("actor_id", "qim-2e4-0001");

        // 관리 콘솔의 감사 조회 — 분류 OIDC 로 걸러 본다
        HttpHeaders admin = withAdmin(new HttpHeaders(), rest, url(""));
        JsonNode page = om.readTree(rest.exchange(url("/api/v1/admin/audit?category=OIDC&agencyCode=" + agency), HttpMethod.GET,
                new HttpEntity<>(admin), String.class).getBody());
        assertThat(page.path("total").asLong()).isEqualTo(3);
        List<String> actions = new ArrayList<>();
        page.path("items").forEach(item -> actions.add(item.path("action").asText()));
        assertThat(actions).containsExactly("OIDC_TOKEN_REVOKED", "OIDC_TOKEN_DENIED", "OIDC_TOKEN_ISSUED");      // 난 시각의 역순
        assertThat(page.path("items").get(2).path("sourceSystem").asText()).isEqualTo("idem-gate");
        assertThat(page.path("items").get(2).path("occurredAt").asText()).isEqualTo(t1.toString());
    }

    @Test
    @DisplayName("2.0 fix-12(4차 점검 M5): 서명은 그 묶음의 것이다 — 다른 묶음에 달린 서명을 붙이면 받지 않고, 받은 요청을 그대로 다시 보내도 받지 않는다. "
            + "종전의 서명은 본문을 묶지 않아, 서명 하나로 감사 행을 꾸며 넣을 수 있었다")
    void signatureBindsTheBatch() throws Exception {
        String agency = "AG_OIDC_AUDIT_BOUND";
        Instant t = Instant.now().minusSeconds(30).truncatedTo(ChronoUnit.MILLIS);
        Map<String, Object> good = event(t, "OIDC_TOKEN_ISSUED", "SUCCESS", "USER", "qim-2e4-0003", agency);
        String body = om.writeValueAsString(Map.of("events", List.of(good)));
        String otherBody = om.writeValueAsString(Map.of("events", List.of(event(t, "OIDC_TOKEN_REVOKED", "SUCCESS", "USER", "qim-2e4-0003", agency))));
        HttpHeaders forOther = GateSigner.signedFor(SIG_SECRET, HttpMethod.POST, PATH, otherBody);
        forOther.setContentType(MediaType.APPLICATION_JSON);
        assertThat(rest.exchange(url(PATH), HttpMethod.POST, new HttpEntity<>(body, forOther), String.class).getStatusCode().value())
                .as("다른 본문의 서명").isEqualTo(401);
        HttpHeaders once = GateSigner.signedFor(SIG_SECRET, HttpMethod.POST, PATH, body);
        once.setContentType(MediaType.APPLICATION_JSON);
        assertThat(rest.exchange(url(PATH), HttpMethod.POST, new HttpEntity<>(body, once), String.class).getStatusCode().value()).isEqualTo(200);
        assertThat(rest.exchange(url(PATH), HttpMethod.POST, new HttpEntity<>(body, once), String.class).getStatusCode().value())
                .as("같은 요청을 다시(1회용 값)").isEqualTo(401);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM idem_hub.audit_log WHERE agency_code = ?", Long.class, agency))
                .as("한 번 받은 묶음의 한 줄뿐이다").isEqualTo(1L);
    }

    @Test
    @DisplayName("내부 서명이 없거나 틀리면 받지 않는다(401). 읽지 못하는 사건이 하나라도 있으면 묶음을 통째로 받지 않는다(400) — 아무것도 적히지 않는다. "
            + "이 길로 다른 분류의 감사를 꾸며 넣지 못하고, 시각과 무관한 id · 앞날의 시각을 넣지 못한다")
    void refusals() throws Exception {
        String agency = "AG_OIDC_AUDIT_BAD";
        Instant t = Instant.now().minusSeconds(30).truncatedTo(ChronoUnit.MILLIS);
        Map<String, Object> good = event(t, "OIDC_TOKEN_ISSUED", "SUCCESS", "USER", "qim-2e4-0002", agency);

        assertThat(send(List.of(good), signed(null)).getStatusCode().value()).isEqualTo(401);
        assertThat(send(List.of(good), signed("not-the-secret")).getStatusCode().value()).isEqualTo(401);

        List<Map<String, Object>> bad = new ArrayList<>();
        bad.add(with(good, "action", "ADMIN_LOGIN_SUCCESS"));                       // 다른 분류의 사건 이름
        bad.add(with(good, "action", "oidc_token_issued"));
        bad.add(with(good, "action", "OIDC_"));
        bad.add(with(good, "id", UUID.randomUUID().toString()));                    // 시각이 없는 id(v4) — 이상 탐지의 커서를 건너뛰게 한다
        bad.add(with(good, "id", UuidV7.generateAt(t.plusSeconds(3600))));          // id 의 시각이 난 시각과 다르다
        bad.add(with(good, "id", UuidV7.generateAt(t).substring(0, 35) + "A"));              // 대문자 — 감사 행의 id 는 소문자다(순서 비교)
        bad.add(with(good, "id", null));
        bad.add(with(good, "occurredAt", "어제"));
        bad.add(with(good, "occurredAt", null));
        Instant future = Instant.now().plusSeconds(600).truncatedTo(ChronoUnit.MILLIS);
        bad.add(with(with(good, "occurredAt", future.toString()), "id", UuidV7.generateAt(future)));        // 앞날의 사건
        bad.add(with(good, "outcome", "PARTIAL"));
        bad.add(with(good, "actorType", "ADMIN"));                                  // 관리자의 행위를 꾸며 넣지 못한다
        bad.add(with(good, "clientId", "A".repeat(51)));
        bad.add(with(good, "actorId", "a".repeat(101)));
        for (Map<String, Object> one : bad) {
            // 읽을 수 있는 사건과 같이 와도 묶음 전체가 400 이다
            ResponseEntity<String> refused = send(List.of(event(t, "OIDC_TOKEN_REVOKED", "SUCCESS", "USER", "qim-2e4-0002", agency), one));
            assertThat(refused.getStatusCode().value()).as("%s", one).isEqualTo(400);
        }
        List<Map<String, Object>> tooMany = new ArrayList<>();
        for (int i = 0; i < 201; i++) tooMany.add(event(t.plusMillis(i), "OIDC_TOKEN_ISSUED", "SUCCESS", "USER", "qim-2e4-0002", agency));
        assertThat(send(tooMany).getStatusCode().value()).isEqualTo(400);
        assertThat(rowsOf(agency)).as("거절된 묶음에서는 아무것도 적히지 않는다").isZero();

        // 받는 것 — 빈 묶음, 한도까지, 주체 없는 사건, 긴 까닭(잘라 적는다), 큰 metadata(그것만 버리고 사건은 적는다)
        assertThat(om.readTree(send(List.of()).getBody())).isEqualTo(om.readTree("{\"accepted\":0,\"duplicates\":0}"));
        assertThat(om.readTree(send(tooMany.subList(0, 200)).getBody()).path("accepted").asInt()).isEqualTo(200);
        Map<String, Object> wide = event(t.plusSeconds(5), "OIDC_CLIENT_AUTH_FAILED", "FAILURE", "AGENCY", null, agency);
        wide.put("detail", "가".repeat(600));
        wide.put("metadata", Map.of("big", "x".repeat(5000)));
        assertThat(send(List.of(wide)).getStatusCode().value()).isEqualTo(200);
        Map<String, Object> stored = row(wide.get("id"));
        assertThat(stored.get("actor_id")).isNull();
        assertThat((String) stored.get("outcome_detail")).isEqualTo("가".repeat(500));
        assertThat(om.readTree((String) stored.get("metadata"))).isEqualTo(om.readTree("{\"metadataDropped\":true}"));
        assertThat(rowsOf(agency)).isEqualTo(201);
    }

    @Test
    @DisplayName("DB 가 받지 않는 글(0 바이트)이 든 사건은 400 이다 — 503 이 아니다. gate 가 하나씩 다시 보내면 그 사건만 빠지고 나머지는 한 번씩 들어간다")
    void unwritableEventIsRefusedNotRetried() throws Exception {
        String agency = "AG_OIDC_AUDIT_NUL";
        Instant t = Instant.now().minusSeconds(30).truncatedTo(ChronoUnit.MILLIS);
        Map<String, Object> before = event(t, "OIDC_BACKCHANNEL_LOGOUT", "SUCCESS", "SYSTEM", null, agency);
        Map<String, Object> inText = with(event(t.plusMillis(1), "OIDC_BACKCHANNEL_LOGOUT", "FAILURE", "SYSTEM", null, agency),
                "detail", "ProtocolException: Invalid status line: \"H\u0000\"");
        Map<String, Object> inMetadata = with(event(t.plusMillis(2), "OIDC_BACKCHANNEL_LOGOUT", "FAILURE", "SYSTEM", null, agency),
                "metadata", Map.of("note", "a\u0000b"));
        Map<String, Object> after = event(t.plusMillis(3), "OIDC_BACKCHANNEL_LOGOUT", "SUCCESS", "SYSTEM", null, agency);

        assertThat(send(List.of(before, inText, inMetadata, after)).getStatusCode().value()).isEqualTo(400);

        // gate 가 하는 대로 하나씩 — 먼저 적힌 것은 이미 있던 것으로, 받지 않는 둘은 400 으로, 나머지는 새로
        assertThat(om.readTree(send(List.of(before)).getBody())).isEqualTo(om.readTree("{\"accepted\":0,\"duplicates\":1}"));
        assertThat(send(List.of(inText)).getStatusCode().value()).isEqualTo(400);
        assertThat(send(List.of(inMetadata)).getStatusCode().value()).isEqualTo(400);
        assertThat(om.readTree(send(List.of(after)).getBody())).isEqualTo(om.readTree("{\"accepted\":1,\"duplicates\":0}"));
        assertThat(rowsOf(agency)).isEqualTo(2);
    }

    private static Map<String, Object> with(Map<String, Object> base, String key, Object value) {
        Map<String, Object> copy = new LinkedHashMap<>(base);
        if (value == null) copy.remove(key);
        else copy.put(key, value);
        return copy;
    }

    @Test
    @DisplayName("gate 의 사건이 들어와도 이상 탐지는 건너뛰지 않는다 — 사건의 id 가 난 시각의 것이라 감사 행의 id 순서가 그대로다. "
            + "gate 의 실패 사건도 기관 실패 버스트 규칙에 들고, 그 뒤의 hub 행도 읽힌다. 늦게 닿은 사건은 방아쇠가 되지 못한다(조회에는 보인다)")
    void anomalyScoringKeepsItsOrder() throws Exception {
        // 커서를 지금까지 끌어온다 — 앞선 테스트들이 남긴 감사 행을 다 읽게 한다(이 구성에서 이상 탐지는 테스트가 직접 돌리고, 지연 창은 0 이다)
        for (int i = 0; i < 500 && scorer.scoreOnce() >= 200; i++) { /* 밀린 만큼 */ }
        jdbc.update("DELETE FROM idem_hub.audit_anomaly_flag");
        String burst = "AG_OIDC_BURST_IT";
        String late = "AG_OIDC_LATE_IT";
        Thread.sleep(100);                                    // 아래 사건들의 시각(= id 의 시각)이 커서보다 확실히 뒤가 되게

        // ① 방금 난 사건 25개 — 한 client 의 인증 실패가 몰렸다
        Instant base = Instant.now().minusMillis(50).truncatedTo(ChronoUnit.MILLIS);
        List<Map<String, Object>> failures = new ArrayList<>();
        for (int i = 0; i < 25; i++) failures.add(event(base.plusMillis(i), "OIDC_CLIENT_AUTH_FAILED", "FAILURE", "AGENCY", burst, burst));
        assertThat(send(failures).getStatusCode().value()).isEqualTo(200);
        // ② 한 시간 전에 난 사건 25개가 이제야 닿았다(gate 가 hub 에 닿지 못하다가 보낸 것) — id 가 커서보다 앞이다
        Instant hourAgo = base.minusSeconds(3600);
        List<Map<String, Object>> lateOnes = new ArrayList<>();
        for (int i = 0; i < 25; i++) lateOnes.add(event(hourAgo.plusMillis(i), "OIDC_CLIENT_AUTH_FAILED", "FAILURE", "AGENCY", late, late));
        assertThat(send(lateOnes).getStatusCode().value()).isEqualTo(200);
        // ③ 그 뒤에 hub 가 적은 행 — 관리자 로그인 실패 5건
        for (int i = 0; i < 5; i++) {
            jdbc.update("INSERT INTO idem_hub.audit_log (audit_id, event_category, event_action, actor_type, actor_id, source_ip, correlation_id, "
                            + "source_system, outcome, outcome_detail, metadata, kafka_published, occurred_at) VALUES (?,?,?,?,?,?,?,?,?,?,NULL,false,?)",
                    UuidV7.generate(), "ADMIN", "ADMIN_LOGIN_FAILED", "ADMIN", "it-oidc-order", "10.9.9.8", "it-oidc-order", "idem-hub", "FAILURE",
                    "bad password", Timestamp.from(base.minusSeconds(1).plusMillis(i)));
        }

        int scanned = scorer.scoreOnce();

        assertThat(scanned).isGreaterThanOrEqualTo(30);
        List<Map<String, Object>> flags = jdbc.queryForList("SELECT rule, subject FROM idem_hub.audit_anomaly_flag WHERE subject IN (?, ?, ?)",
                burst, late, "it-oidc-order");
        assertThat(flags).extracting(f -> f.get("rule") + ":" + f.get("subject"))
                .containsExactlyInAnyOrder(AnomalyRules.R_AGENCY_BURST + ":" + burst, AnomalyRules.R_LOGIN_BURST + ":it-oidc-order");
        // 커서는 앞날로 넘어가지 않았다 — 지금 만든 id 가 커서보다 뒤다
        String cursor = jdbc.queryForObject("SELECT last_audit_id FROM idem_hub.audit_anomaly_cursor WHERE id = 1", String.class);
        assertThat(UuidV7.generate().compareTo(cursor)).isPositive();
        assertThat(UuidV7.epochMillisOf(cursor)).isLessThanOrEqualTo(System.currentTimeMillis());
        // 늦게 닿은 사건은 방아쇠가 되지 못했다 — 감사에는 다 있다
        assertThat(rowsOf(late)).isEqualTo(25);
        assertThat(rowsOf(burst)).isEqualTo(25);
    }
}
