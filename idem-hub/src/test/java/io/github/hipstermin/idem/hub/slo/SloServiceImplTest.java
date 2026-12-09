package io.github.hipstermin.idem.hub.slo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import io.github.hipstermin.idem.hub.audit.AuditLogPublisher;
import io.github.hipstermin.idem.hub.fe.session.FeSession;
import io.github.hipstermin.idem.hub.qim.sp.domain.InstMbrIdMapping;
import io.github.hipstermin.idem.hub.qim.sp.infrastructure.InstMbrIdMappingRepository;
import io.github.hipstermin.idem.hub.webhook.WebhookDispatcherService;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * 2.0 PR-2.0-2h-2: Keycloak 세션을 끊던 첫 단계가 없어진 뒤의 단일 로그아웃 — 기관 로그아웃 웹훅과 감사, 그리고 서로를 막지 않는다는 것.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("SloServiceImpl — 단일 로그아웃: 기관 로그아웃 웹훅 · 감사 (바깥의 IdP 를 부르지 않는다)")
class SloServiceImplTest {

    @Mock WebhookDispatcherService webhook;
    @Mock AuditLogPublisher audit;
    @Mock InstMbrIdMappingRepository mapping;

    SloServiceImpl sut;

    @BeforeEach
    void setUp() {
        sut = new SloServiceImpl(webhook, audit, mapping);
    }

    private static FeSession session() {
        return FeSession.builder().feSessionId("fe-1").qimUserId("qim-1").authLevel("L2").sid("sid-1").providerCode("MOCK").build();
    }

    @Test
    @DisplayName("기관 식별자가 있으면 로그아웃 웹훅을 적재하고 감사에 SLO_LOGOUT 을 남긴다")
    void webhookAndAudit() {
        given(mapping.findByQimUserId("qim-1")).willReturn(Optional.of(InstMbrIdMapping.builder().instMbrId("inst-1").qimUserId("qim-1").build()));

        sut.executeSlo(session(), "cid-1");

        verify(webhook).enqueueForUserLogout("inst-1", "qim-1", "cid-1");
        ArgumentCaptor<AuditLogPublisher.AuditEntry> entry = ArgumentCaptor.forClass(AuditLogPublisher.AuditEntry.class);
        verify(audit).publish(entry.capture());
        assertThat(entry.getValue().eventCategory()).isEqualTo("SESSION");
        assertThat(entry.getValue().eventAction()).isEqualTo("SLO_LOGOUT");
        assertThat(entry.getValue().actorId()).isEqualTo("qim-1");
        assertThat(entry.getValue().resourceId()).isEqualTo("fe-1");
        assertThat(entry.getValue().correlationId()).isEqualTo("cid-1");
    }

    @Test
    @DisplayName("기관 식별자가 없으면 웹훅은 건너뛰고 감사는 남긴다")
    void noMappingSkipsTheWebhook() {
        given(mapping.findByQimUserId("qim-1")).willReturn(Optional.empty());

        sut.executeSlo(session(), "cid-1");

        verify(webhook, never()).enqueueForUserLogout(any(), any(), any());
        verify(audit).publish(any());
    }

    @Test
    @DisplayName("웹훅 적재가 실패해도 감사는 남고, 감사가 실패해도 로그아웃은 끝난다 — 어느 단계도 밖으로 던지지 않는다")
    void stepsDoNotBlockEachOther() {
        given(mapping.findByQimUserId("qim-1")).willThrow(new IllegalStateException("db down"));
        willThrow(new IllegalStateException("audit down")).given(audit).publish(any());

        assertThatCode(() -> sut.executeSlo(session(), "cid-1")).doesNotThrowAnyException();

        verify(audit).publish(any());
    }
}
