package io.github.hipstermin.idem.common.json;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.github.hipstermin.idem.common.domain.AuthResult;
import io.github.hipstermin.idem.common.domain.HandoffTicket;
import io.github.hipstermin.idem.common.event.AuditLogEvent;
import io.github.hipstermin.idem.common.event.AuthEvent;
import io.github.hipstermin.idem.common.event.AuthorizationEvent;
import io.github.hipstermin.idem.common.event.HandoffEvent;
import io.github.hipstermin.idem.common.event.SessionAdvisoryEvent;
import io.github.hipstermin.idem.common.event.UserEvent;
import io.github.hipstermin.idem.common.event.WebhookDispatchEvent;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 도메인 이벤트 7종과 Handoff 티켓의 JSON 을 글자 그대로 못박는다 — 아웃박스 payload·Kafka 메시지·Redis 의 티켓이 이 모양이다.
 *
 * <p>기대값은 2.0 PR-2.0-1b(Jackson 3 이행) 직전의 Jackson 2.21 출력이다. 속성 순서는 부모({@code DomainEvent}) 먼저, 그다음 선언 순서이고
 * null 은 뺀다({@code @JsonInclude(NON_NULL)}). {@code AuditLogEvent} 는 {@code sourceSystem} 을 다시 선언하지만 자리는 부모의 것을 따른다.
 * 엄격한 매퍼(Redis 직렬화기와 같은 구성)로 읽어 다시 써도 같은 글자가 나와야 한다 — 쓴 것을 스스로 읽지 못하면 티켓 조회·소비가 깨진다.
 */
@DisplayName("도메인 이벤트·Handoff 티켓 JSON — 글자 단위 기대값")
class DomainEventJsonGoldenTest {

    private final ObjectMapper web = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    private final ObjectMapper strict = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    static final Instant T = Instant.parse("2026-12-05T06:00:00.120Z");
    static Map<String, Object> samples() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("AuthEvent", AuthEvent.builder().eventId("evt-1").eventType(AuthEvent.TYPE_AUTH_COMPLETED).sourceSystem("idem-gate").correlationId("cid-1").qimUserId("user-1").eventVersion(3L).occurredAt(T)
                .authResultId("ar-1").authLevel(AuthResult.AuthLevel.L2).providerCode("MOCK").providerTxId("tx-1").verificationResult(AuthResult.VerificationResult.SUCCESS).build());
        m.put("AuthEvent.nulls", AuthEvent.builder().eventId("evt-2").eventType(AuthEvent.TYPE_AUTH_FAILED).occurredAt(T).build());
        m.put("UserEvent", UserEvent.builder().eventId("evt-3").eventType(UserEvent.TYPE_MERGED).sourceSystem("idem-registry").correlationId("cid-3").qimUserId("user-3").eventVersion(7L).occurredAt(T)
                .userStatus("ACTIVE").changeReason("merge").needsSync(true).mergedIntoQimUserId("user-9").build());
        m.put("UserEvent.defaults", UserEvent.builder().eventId("evt-4").eventType(UserEvent.TYPE_UPDATED).qimUserId("user-4").occurredAt(T).build());
        m.put("HandoffEvent", HandoffEvent.builder().eventId("evt-5").eventType(HandoffEvent.TYPE_HANDOFF_REVOKED).sourceSystem("idem-hub").correlationId("cid-5").qimUserId("user-5").eventVersion(1L).occurredAt(T)
                .ticketId("ticket-5").agencyCode("AGENCY001").authResultId("ar-5").ticketState("REVOKED").revokeReason("compromise").build());
        m.put("AuditLogEvent", AuditLogEvent.builder().eventId("evt-6").eventType("AUDIT_LOG").correlationId("cid-6").qimUserId("user-6").eventVersion(1L).occurredAt(T)
                .eventCategory("ADMIN").eventAction("ADMIN_LOGIN_SUCCESS").actorType("ADMIN").actorId("admin").resourceType("SESSION").resourceId("sid-1").agencyCode("AGENCY001")
                .sourceSystem("idem-hub").sourceIp("10.0.0.1").outcome("SUCCESS").outcomeDetail("ok").metadataJson("{\"k\":\"v\"}").build());
        m.put("WebhookDispatchEvent", WebhookDispatchEvent.builder().eventId("evt-7").eventType(WebhookDispatchEvent.TYPE_HANDOFF_ISSUED).sourceSystem("idem-hub").correlationId("cid-7").qimUserId("user-7").eventVersion(1L).occurredAt(T)
                .agencyCode("AGENCY001").endpointUrl("https://agency.example.org/hook").webhookPayloadJson("{\"type\":\"HANDOFF_ISSUED\"}").sourceEventId("evt-5").sourceTopic("idem.hub.handoff.events").maxRetry(5).build());
        m.put("AuthorizationEvent", AuthorizationEvent.builder().eventId("evt-8").eventType(AuthorizationEvent.TYPE_ASSIGNED).sourceSystem("idem-authz").correlationId("cid-8").qimUserId("user-8").eventVersion(2L).occurredAt(T)
                .agencyCode("AGENCY001").roleCode("VIEWER").actor("admin").expiresAt(Instant.parse("2027-01-01T00:00:00Z")).source("RULE").reason("r").build());
        m.put("SessionAdvisoryEvent", SessionAdvisoryEvent.builder().eventId("evt-9").eventType(SessionAdvisoryEvent.TYPE_MANDATORY_SECURITY).sourceSystem("idem-hub").correlationId("cid-9").qimUserId("user-9").eventVersion(1L).occurredAt(T)
                .severity("MANDATORY").agencyCode("AGENCY001").reason("AUTH_LOCKED").authResultId("ar-9").build());
        m.put("HandoffTicket", HandoffTicket.builder().ticketId("ticket-1").correlationId("cid-1").agencyCode("AGENCY001").qimUserId("user-1").authResultId("ar-1")
                .authLevel(AuthResult.AuthLevel.L2).state(HandoffTicket.TicketState.ISSUED).issuedAt(T).expiresAt(T.plusSeconds(60)).encryptedPayload("ZW5j").signature("c2ln").build());
        m.put("HandoffTicket.nulls", HandoffTicket.builder().ticketId("ticket-2").state(HandoffTicket.TicketState.CONSUMED).expiresAt(T).build());
        return m;
    }

    private static final Map<String, String> GOLDEN = golden(
            "AuthEvent",
                    "{\"eventId\":\"evt-1\",\"eventType\":\"AUTH_COMPLETED\",\"sourceSystem\":\"idem-gate\",\"correlationId\":\"cid-1\",\"qimUserId\":\"user-1\",\"eventVersion\":3,\"occurredAt\":\"2026-12-05T06:00:00.120Z\",\"authResultId\":\"ar-1\",\"authLevel\":\"L2\",\"providerCode\":\"MOCK\",\"providerTxId\":\"tx-1\",\"verificationResult\":\"SUCCESS\"}",
            "AuthEvent.nulls",
                    "{\"eventId\":\"evt-2\",\"eventType\":\"AUTH_FAILED\",\"occurredAt\":\"2026-12-05T06:00:00.120Z\"}",
            "UserEvent",
                    "{\"eventId\":\"evt-3\",\"eventType\":\"USER_MERGED\",\"sourceSystem\":\"idem-registry\",\"correlationId\":\"cid-3\",\"qimUserId\":\"user-3\",\"eventVersion\":7,\"occurredAt\":\"2026-12-05T06:00:00.120Z\",\"userStatus\":\"ACTIVE\",\"changeReason\":\"merge\",\"needsSync\":true,\"mergedIntoQimUserId\":\"user-9\"}",
            "UserEvent.defaults",
                    "{\"eventId\":\"evt-4\",\"eventType\":\"USER_UPDATED\",\"qimUserId\":\"user-4\",\"occurredAt\":\"2026-12-05T06:00:00.120Z\",\"needsSync\":false}",
            "HandoffEvent",
                    "{\"eventId\":\"evt-5\",\"eventType\":\"HANDOFF_REVOKED\",\"sourceSystem\":\"idem-hub\",\"correlationId\":\"cid-5\",\"qimUserId\":\"user-5\",\"eventVersion\":1,\"occurredAt\":\"2026-12-05T06:00:00.120Z\",\"ticketId\":\"ticket-5\",\"agencyCode\":\"AGENCY001\",\"authResultId\":\"ar-5\",\"ticketState\":\"REVOKED\",\"revokeReason\":\"compromise\"}",
            "AuditLogEvent",
                    "{\"eventId\":\"evt-6\",\"eventType\":\"AUDIT_LOG\",\"sourceSystem\":\"idem-hub\",\"correlationId\":\"cid-6\",\"qimUserId\":\"user-6\",\"eventVersion\":1,\"occurredAt\":\"2026-12-05T06:00:00.120Z\",\"eventCategory\":\"ADMIN\",\"eventAction\":\"ADMIN_LOGIN_SUCCESS\",\"actorType\":\"ADMIN\",\"actorId\":\"admin\",\"resourceType\":\"SESSION\",\"resourceId\":\"sid-1\",\"agencyCode\":\"AGENCY001\",\"sourceIp\":\"10.0.0.1\",\"outcome\":\"SUCCESS\",\"outcomeDetail\":\"ok\",\"metadataJson\":\"{\\\"k\\\":\\\"v\\\"}\"}",
            "WebhookDispatchEvent",
                    "{\"eventId\":\"evt-7\",\"eventType\":\"HANDOFF_ISSUED\",\"sourceSystem\":\"idem-hub\",\"correlationId\":\"cid-7\",\"qimUserId\":\"user-7\",\"eventVersion\":1,\"occurredAt\":\"2026-12-05T06:00:00.120Z\",\"agencyCode\":\"AGENCY001\",\"endpointUrl\":\"https://agency.example.org/hook\",\"webhookPayloadJson\":\"{\\\"type\\\":\\\"HANDOFF_ISSUED\\\"}\",\"sourceEventId\":\"evt-5\",\"sourceTopic\":\"idem.hub.handoff.events\",\"maxRetry\":5}",
            "AuthorizationEvent",
                    "{\"eventId\":\"evt-8\",\"eventType\":\"AUTHZ_ASSIGNED\",\"sourceSystem\":\"idem-authz\",\"correlationId\":\"cid-8\",\"qimUserId\":\"user-8\",\"eventVersion\":2,\"occurredAt\":\"2026-12-05T06:00:00.120Z\",\"agencyCode\":\"AGENCY001\",\"roleCode\":\"VIEWER\",\"actor\":\"admin\",\"expiresAt\":\"2027-01-01T00:00:00Z\",\"source\":\"RULE\",\"reason\":\"r\"}",
            "SessionAdvisoryEvent",
                    "{\"eventId\":\"evt-9\",\"eventType\":\"MANDATORY_SECURITY_TERMINATE\",\"sourceSystem\":\"idem-hub\",\"correlationId\":\"cid-9\",\"qimUserId\":\"user-9\",\"eventVersion\":1,\"occurredAt\":\"2026-12-05T06:00:00.120Z\",\"severity\":\"MANDATORY\",\"agencyCode\":\"AGENCY001\",\"reason\":\"AUTH_LOCKED\",\"authResultId\":\"ar-9\"}",
            "HandoffTicket",
                    "{\"ticketId\":\"ticket-1\",\"correlationId\":\"cid-1\",\"agencyCode\":\"AGENCY001\",\"qimUserId\":\"user-1\",\"authResultId\":\"ar-1\",\"authLevel\":\"L2\",\"state\":\"ISSUED\",\"issuedAt\":\"2026-12-05T06:00:00.120Z\",\"expiresAt\":\"2026-12-05T06:01:00.120Z\",\"encryptedPayload\":\"ZW5j\",\"signature\":\"c2ln\"}",
            "HandoffTicket.nulls",
                    "{\"ticketId\":\"ticket-2\",\"state\":\"CONSUMED\",\"expiresAt\":\"2026-12-05T06:00:00.120Z\"}"
    );

    private static Map<String, String> golden(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    @Test
    @DisplayName("쓰기 — 표본 11개의 JSON 이 기대값과 글자까지 같다")
    void writesExactly() throws Exception {
        Map<String, String> actual = new LinkedHashMap<>();
        for (var e : samples().entrySet()) actual.put(e.getKey(), web.writeValueAsString(e.getValue()));
        assertThat(actual).containsExactlyEntriesOf(GOLDEN);
    }

    @Test
    @DisplayName("왕복 — 엄격한 매퍼로 읽어 다시 쓰면 같은 글자다(쓴 것을 스스로 읽는다)")
    void strictRoundTrip() throws Exception {
        for (var e : samples().entrySet()) {
            Object back = strict.readValue(GOLDEN.get(e.getKey()), e.getValue().getClass());
            assertThat(strict.writeValueAsString(back)).as(e.getKey()).isEqualTo(GOLDEN.get(e.getKey()));
        }
    }

    @Test
    @DisplayName("티켓 — 파생 판정(isExpired·isUsable)은 JSON 에 나가지 않는다")
    void ticketHelpersAreNotSerialized() throws Exception {
        assertThat(GOLDEN.get("HandoffTicket")).doesNotContain("expired").doesNotContain("usable");
        HandoffTicket back = strict.readValue(GOLDEN.get("HandoffTicket"), HandoffTicket.class);
        assertThat(back.getState()).isEqualTo(HandoffTicket.TicketState.ISSUED);
        assertThat(back.getIssuedAt()).isEqualTo(T);
        assertThat(back.getAuthLevel()).isEqualTo(AuthResult.AuthLevel.L2);
    }
}
