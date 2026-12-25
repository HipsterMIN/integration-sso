package io.github.hipstermin.idem.hub.oidc.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.hipstermin.idem.common.error.PlatformErrorCode;
import io.github.hipstermin.idem.common.error.PlatformException;
import io.github.hipstermin.idem.common.internal.InternalSignatureFilter;
import io.github.hipstermin.idem.common.util.UuidV7;
import io.github.hipstermin.idem.hub.audit.AuditLogPublisher;
import io.github.hipstermin.idem.hub.oidc.audit.OidcAuditInternalController.AuditEvent;
import io.github.hipstermin.idem.hub.oidc.audit.OidcAuditInternalController.AuditEventsAnswer;
import io.github.hipstermin.idem.hub.oidc.audit.OidcAuditInternalController.AuditEventsBody;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

@DisplayName("gate 의 감사 사건 받기 — 내부 서명, 사건의 꼴(이름은 OIDC_ · id 는 난 시각의 UUID v7), 묶음은 다 받거나 다 받지 않는다, 적지 못하면 503")
class OidcAuditInternalControllerTest {

    static final Instant NOW = Instant.parse("2026-12-06T09:00:00Z");
    static final Instant T = NOW.minusSeconds(10);

    final AuditLogPublisher audit = mock(AuditLogPublisher.class);
    final OidcAuditInternalController sut = new OidcAuditInternalController(audit, Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void auditAccepts() {
        when(audit.ingest(anyString(), any(), anyString(), any())).thenReturn(true);
    }

    /** 내부 서명의 필터를 지난 요청 — 필터는 서명을 확인한 요청에 표시를 남긴다(2.0 fix-12). */
    static MockHttpServletRequest verified() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/internal/v1/oidc/audit-events");
        request.setAttribute(InternalSignatureFilter.VERIFIED_ATTRIBUTE, "idem-gate");
        return request;
    }

    static AuditEvent event(Instant at) {
        return new AuditEvent(UuidV7.generateAt(at), at.toString(), "OIDC_TOKEN_ISSUED", "SUCCESS", "USER", "qim-1", "OIDC_AUTHORIZATION", "auth-1",
                "svc-a", "203.0.113.7", null, Map.of("sid", "sid-1"));
    }

    /** {@code base} 에서 한 칸만 바꾼 사건. */
    static AuditEvent with(AuditEvent base, String field, String value) {
        return new AuditEvent("id".equals(field) ? value : base.id(), "occurredAt".equals(field) ? value : base.occurredAt(),
                "action".equals(field) ? value : base.action(), "outcome".equals(field) ? value : base.outcome(),
                "actorType".equals(field) ? value : base.actorType(), "actorId".equals(field) ? value : base.actorId(),
                "resourceType".equals(field) ? value : base.resourceType(), "resourceId".equals(field) ? value : base.resourceId(),
                "clientId".equals(field) ? value : base.clientId(), "sourceIp".equals(field) ? value : base.sourceIp(),
                "detail".equals(field) ? value : base.detail(), base.metadata());
    }

    ResponseEntity<AuditEventsAnswer> post(List<AuditEvent> events) {
        return sut.record("cid-1", verified(), new AuditEventsBody(events));
    }

    @Test
    @DisplayName("내부 서명의 필터를 지나지 않은 요청에는 답하지 않는다 — 아무것도 적지 않는다(필터의 경로 맞춤을 비켜 간 요청이 컨트롤러에 닿아도)")
    void signatureRequired() {
        MockHttpServletRequest unverified = new MockHttpServletRequest("POST", "/api/internal/v1/oidc/audit-events");
        unverified.addHeader("X-Internal-Sig", "v2=" + "a".repeat(64));      // 헤더가 있어도 표시가 없으면 확인한 것이 아니다
        assertThatThrownBy(() -> sut.record("cid-1", unverified, new AuditEventsBody(List.of(event(T)))))
                .isInstanceOf(PlatformException.class)
                .satisfies(e -> assertThat(((PlatformException) e).getErrorCode()).isEqualTo(PlatformErrorCode.IDP_SIGNATURE_MISMATCH));
        assertThatThrownBy(() -> sut.record(null, new MockHttpServletRequest(), new AuditEventsBody(List.of(event(T))))).isInstanceOf(PlatformException.class);
        verify(audit, never()).ingest(anyString(), any(), anyString(), any());
    }

    @Test
    @DisplayName("사건은 감사 행이 된다 — id 와 난 시각은 사건의 것, 분류는 OIDC, 출처는 idem-gate, client 는 기관 코드 칸에. 새것과 이미 있던 것을 세어 답한다")
    void eventsAreIngested() {
        AuditEvent first = event(T);
        AuditEvent second = new AuditEvent(UuidV7.generateAt(T.plusSeconds(1)), T.plusSeconds(1).toString(), "OIDC_TOKEN_DENIED", "FAILURE", "AGENCY",
                null, null, null, null, null, "가".repeat(600), null);
        when(audit.ingest(eq(second.id()), any(), anyString(), any())).thenReturn(false);        // 이미 있던 사건

        ResponseEntity<AuditEventsAnswer> answer = post(List.of(first, second));

        assertThat(answer.getStatusCode().value()).isEqualTo(200);
        assertThat(answer.getBody()).isEqualTo(new AuditEventsAnswer(1, 1));
        assertThat(answer.getHeaders().getCacheControl()).isEqualTo("no-store");
        ArgumentCaptor<AuditLogPublisher.AuditEntry> entry = ArgumentCaptor.forClass(AuditLogPublisher.AuditEntry.class);
        verify(audit).ingest(eq(first.id()), eq(T), eq("idem-gate"), entry.capture());
        AuditLogPublisher.AuditEntry one = entry.getValue();
        assertThat(one.eventCategory()).isEqualTo("OIDC");
        assertThat(one.eventAction()).isEqualTo("OIDC_TOKEN_ISSUED");
        assertThat(one.actorType()).isEqualTo("USER");
        assertThat(one.actorId()).isEqualTo("qim-1");
        assertThat(one.resourceType()).isEqualTo("OIDC_AUTHORIZATION");
        assertThat(one.resourceId()).isEqualTo("auth-1");
        assertThat(one.agencyCode()).isEqualTo("svc-a");
        assertThat(one.correlationId()).isNull();
        assertThat(one.sourceIp()).isEqualTo("203.0.113.7");
        assertThat(one.outcome()).isEqualTo("SUCCESS");
        assertThat(one.outcomeDetail()).isNull();
        assertThat(one.metadata()).isEqualTo(Map.of("sid", "sid-1"));
        verify(audit).ingest(eq(second.id()), eq(T.plusSeconds(1)), eq("idem-gate"), entry.capture());
        assertThat(entry.getValue().outcomeDetail()).isEqualTo("가".repeat(500));               // 까닭은 500자까지
        assertThat(entry.getValue().actorId()).isNull();
    }

    @Test
    @DisplayName("사건의 꼴 — 이름은 OIDC_ 로 시작하는 대문자(다른 분류의 감사를 꾸며 넣지 못한다), 결과는 둘, 주체 유형은 셋(ADMIN 은 없다), 칸의 길이")
    void shapeOfAnEvent() {
        AuditEvent good = event(T);
        assertThat(OidcAuditInternalController.problemOf(good)).isNull();
        assertThat(OidcAuditInternalController.problemOf(with(good, "action", "OIDC_" + "A".repeat(74)))).isNull();
        assertThat(OidcAuditInternalController.problemOf(with(good, "actorId", null))).isNull();
        assertThat(OidcAuditInternalController.problemOf(with(good, "clientId", "A".repeat(50)))).isNull();
        for (String actor : List.of("USER", "AGENCY", "SYSTEM")) {
            assertThat(OidcAuditInternalController.problemOf(with(good, "actorType", actor))).isNull();
        }

        assertThat(OidcAuditInternalController.problemOf(null)).isNotNull();
        for (String action : new String[] {"ADMIN_LOGIN_SUCCESS", "AUTH_COMPLETED", "oidc_token_issued", "OIDC_", "OIDC_1", "OIDC_TOKEN ISSUED",
                "OIDC_" + "A".repeat(75), " OIDC_TOKEN_ISSUED", "OIDC_TOKEN_ISSUED\n", null}) {
            assertThat(OidcAuditInternalController.problemOf(with(good, "action", action))).as("action=%s", action).contains("action");
        }
        for (String id : new String[] {UUID.randomUUID().toString(), good.id().substring(0, 35) + "A", good.id().replace("-", ""), "x", "", null}) {
            assertThat(OidcAuditInternalController.problemOf(with(good, "id", id))).as("id=%s", id).contains("UUID v7");
        }
        assertThat(OidcAuditInternalController.problemOf(with(good, "occurredAt", null))).contains("occurredAt");
        for (String outcome : new String[] {"PARTIAL", "success", "", null}) {
            assertThat(OidcAuditInternalController.problemOf(with(good, "outcome", outcome))).as("outcome=%s", outcome).contains("outcome");
        }
        for (String actor : new String[] {"ADMIN", "user", "", null}) {
            assertThat(OidcAuditInternalController.problemOf(with(good, "actorType", actor))).as("actorType=%s", actor).contains("actorType");
        }
        assertThat(OidcAuditInternalController.problemOf(with(good, "actorId", "a".repeat(101)))).contains("actorId");
        assertThat(OidcAuditInternalController.problemOf(with(good, "resourceType", "a".repeat(51)))).contains("resourceType");
        assertThat(OidcAuditInternalController.problemOf(with(good, "resourceId", "a".repeat(101)))).contains("resourceId");
        assertThat(OidcAuditInternalController.problemOf(with(good, "clientId", "a".repeat(51)))).contains("clientId");
        assertThat(OidcAuditInternalController.problemOf(with(good, "sourceIp", "1".repeat(46)))).contains("sourceIp");
    }

    @Test
    @DisplayName("시각 — id 의 시각이 난 시각과 1초 안에서 같아야 한다(감사 행의 id 는 시간 순서다 — 이상 탐지가 그 순서로 읽는다). "
            + "앞날은 5분까지(시계의 어긋남), 옛 사건은 받는다(gate 는 hub 가 돌아올 때까지 쥐고 있다)")
    void timeRules() {
        // id 의 시각
        assertThat(post(List.of(with(event(T), "id", UuidV7.generateAt(T.plusMillis(1000))))).getStatusCode().value()).isEqualTo(200);
        assertThat(post(List.of(with(event(T), "id", UuidV7.generateAt(T.minusMillis(1000))))).getStatusCode().value()).isEqualTo(200);
        assertThat(post(List.of(with(event(T), "id", UuidV7.generateAt(T.plusMillis(1001))))).getStatusCode().value()).isEqualTo(400);
        assertThat(post(List.of(with(event(T), "id", UuidV7.generateAt(T.minusMillis(1001))))).getStatusCode().value()).isEqualTo(400);
        assertThat(post(List.of(with(event(T), "id", UuidV7.generateAt(Instant.parse("2099-01-01T00:00:00Z"))))).getStatusCode().value()).isEqualTo(400);
        // 앞날
        assertThat(post(List.of(event(NOW.plusSeconds(300)))).getStatusCode().value()).isEqualTo(200);
        assertThat(post(List.of(event(NOW.plusSeconds(301)))).getStatusCode().value()).isEqualTo(400);
        // 읽을 수 없는 시각
        assertThat(post(List.of(with(event(T), "occurredAt", "2026-12-06 09:00"))).getStatusCode().value()).isEqualTo(400);
        // 오래된 사건 — 받는다
        assertThat(post(List.of(event(NOW.minusSeconds(30L * 24 * 3600)))).getStatusCode().value()).isEqualTo(200);
        verify(audit, times(4)).ingest(anyString(), any(), anyString(), any());
    }

    @Test
    @DisplayName("묶음은 다 받거나 다 받지 않는다 — 읽지 못하는 사건이 하나라도 있으면 400 이고 아무것도 적지 않는다. 200개까지다")
    void allOrNothing() {
        List<AuditEvent> mixed = List.of(event(T), with(event(T), "action", "ADMIN_LOGIN_SUCCESS"), event(T));
        assertThat(post(mixed).getStatusCode().value()).isEqualTo(400);
        assertThat(post(mixed).getHeaders().getCacheControl()).isEqualTo("no-store");

        List<AuditEvent> many = new ArrayList<>();
        for (int i = 0; i < 201; i++) many.add(event(T.plusMillis(i)));
        assertThat(post(many).getStatusCode().value()).isEqualTo(400);
        verify(audit, never()).ingest(anyString(), any(), anyString(), any());

        assertThat(post(many.subList(0, 200)).getBody()).isEqualTo(new AuditEventsAnswer(200, 0));
        // 빈 묶음 · 본문 없음은 할 일이 없을 뿐이다
        assertThat(post(List.of()).getBody()).isEqualTo(new AuditEventsAnswer(0, 0));
        assertThat(sut.record("cid-1", verified(), new AuditEventsBody(null)).getBody()).isEqualTo(new AuditEventsAnswer(0, 0));
        assertThat(sut.record("cid-1", verified(), null).getBody()).isEqualTo(new AuditEventsAnswer(0, 0));
    }

    @Test
    @DisplayName("적지 못하면 503 이다 — gate 가 나중에 다시 보낸다. 적다 만 것은 다시 올 때 id 로 걸러진다")
    void storageFailureIs503() {
        AuditEvent first = event(T);
        AuditEvent second = event(T.plusSeconds(1));
        when(audit.ingest(eq(second.id()), any(), anyString(), any())).thenThrow(new DataAccessResourceFailureException("대역: DB 에 닿지 않는다"));

        ResponseEntity<AuditEventsAnswer> answer = post(List.of(first, second, event(T.plusSeconds(2))));

        assertThat(answer.getStatusCode().value()).isEqualTo(503);
        assertThat(answer.getBody()).isNull();
        verify(audit).ingest(eq(first.id()), any(), anyString(), any());
        verify(audit, times(2)).ingest(anyString(), any(), anyString(), any());                    // 세 번째는 시도하지 않았다
    }

    @Test
    @DisplayName("DB 가 그 사건을 받지 않으면(데이터 탓) 400 이다 — 503 이면 gate 가 같은 묶음을 영영 다시 보낸다. 400 이면 그 사건만 버린다")
    void unwritableEventIs400() {
        AuditEvent first = event(T);
        AuditEvent second = event(T.plusSeconds(1));
        when(audit.ingest(eq(second.id()), any(), anyString(), any()))
                .thenThrow(new DataIntegrityViolationException("대역: invalid byte sequence for encoding \"UTF8\": 0x00"));

        ResponseEntity<AuditEventsAnswer> answer = post(List.of(first, second, event(T.plusSeconds(2))));

        assertThat(answer.getStatusCode().value()).isEqualTo(400);
        assertThat(answer.getBody()).isNull();
        verify(audit, times(2)).ingest(anyString(), any(), anyString(), any());                    // 세 번째는 시도하지 않았다
    }

    @Test
    @DisplayName("metadata 가 너무 크면 그것만 버리고 사건은 적는다 — 버렸다는 표시를 남긴다")
    void oversizedMetadataIsDropped() {
        AuditEvent big = new AuditEvent(UuidV7.generateAt(T), T.toString(), "OIDC_TOKEN_DENIED", "FAILURE", "AGENCY", "svc-a", null, null, "svc-a",
                null, null, Map.of("big", "x".repeat(5000)));

        assertThat(post(List.of(big)).getBody()).isEqualTo(new AuditEventsAnswer(1, 0));

        ArgumentCaptor<AuditLogPublisher.AuditEntry> entry = ArgumentCaptor.forClass(AuditLogPublisher.AuditEntry.class);
        verify(audit).ingest(eq(big.id()), eq(T), eq("idem-gate"), entry.capture());
        assertThat(entry.getValue().metadata()).isEqualTo(Map.of("metadataDropped", true));
        assertThat(entry.getValue().eventAction()).isEqualTo("OIDC_TOKEN_DENIED");
    }
}
