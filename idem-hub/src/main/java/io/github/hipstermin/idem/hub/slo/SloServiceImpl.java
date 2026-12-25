package io.github.hipstermin.idem.hub.slo;

import io.github.hipstermin.idem.hub.audit.AuditLogPublisher;
import io.github.hipstermin.idem.hub.fe.session.FeSession;
import io.github.hipstermin.idem.hub.fe.session.FeSessionCookie;
import io.github.hipstermin.idem.hub.qim.sp.domain.InstMbrIdMapping;
import io.github.hipstermin.idem.hub.qim.sp.infrastructure.InstMbrIdMappingRepository;
import io.github.hipstermin.idem.hub.webhook.WebhookDispatcherService;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * SLO (Single Logout) 오케스트레이션 서비스 구현체
 * 설계서 §13.3 / Sprint 2 P1-01~03
 *
 * <p><b>실행 순서</b>:
 * <ol>
 *   <li>기관 로그아웃 Webhook Outbox 적재 (비치명적)</li>
 *   <li>감사 로그 기록 (비치명적)</li>
 * </ol>
 *
 * <p><b>비치명적 원칙</b>:
 * 각 단계 실패가 전체 SLO 흐름을 중단하지 않는다.
 * feSession 만료는 SloController에서 이미 완료된 상태로 이 메서드 진입.
 *
 * <p>2.0 (PR-2.0-2h-2): Keycloak 세션을 끊던 첫 단계와 그 재시도 큐는 Keycloak 과 함께 없어졌다. 표준 OIDC 로 나간 토큰은
 * 세션이 끝났다는 사건({@code FeSessionEnded})을 {@code OidcSessionEndNotifier} 가 받아 gate 에 알려 폐기한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SloServiceImpl implements SloService {

    private static final String EVENT_CATEGORY_SESSION = "SESSION";
    private static final String EVENT_ACTION_LOGOUT    = "SLO_LOGOUT";
    private static final String ACTOR_TYPE_USER        = "USER";
    private static final String RESOURCE_TYPE_SESSION  = "FE_SESSION";

    private final WebhookDispatcherService     webhookDispatcherService;
    private final AuditLogPublisher            auditLogPublisher;
    private final InstMbrIdMappingRepository   instMbrIdMappingRepository;

    // ════════════════════════════════════════════════════════════════════════

    @Override
    public void executeSlo(FeSession session, String correlationId) {
        String qimUserId    = session.getQimUserId();
        String feSessionId  = session.getFeSessionId();

        log.info("[SLO] SLO 시작: qimUserId={} session={} correlationId={}",
                qimUserId, FeSessionCookie.ref(feSessionId), correlationId);

        // ① 기관 로그아웃 Webhook Outbox 적재 (비치명적)
        enqueueLogoutWebhookSafely(qimUserId, correlationId);

        // ② 감사 로그 기록 (비치명적)
        publishAuditLogSafely(qimUserId, feSessionId, correlationId);

        log.info("[SLO] SLO 완료: qimUserId={} correlationId={}", qimUserId, correlationId);
    }

    // ── private: ① 기관 로그아웃 Webhook ────────────────────────────────────

    /**
     * instMbrId 조회 후 기관 로그아웃 Webhook Outbox 적재
     *
     * <p>WebhookDispatcherService.enqueueForUserLogout() 위임.
     * instMbrId 조회 실패 시 qimUserId 기반으로 폴백하지 않고 경고 로그만 출력.
     */
    private void enqueueLogoutWebhookSafely(String qimUserId, String correlationId) {
        try {
            Optional<InstMbrIdMapping> mappingOpt =
                    instMbrIdMappingRepository.findByQimUserId(qimUserId);

            if (mappingOpt.isEmpty()) {
                log.warn("[SLO] instMbrId 매핑 없음 — Webhook 스킵: qimUserId={} correlationId={}",
                        qimUserId, correlationId);
                return;
            }

            String instMbrId = mappingOpt.get().getInstMbrId();
            webhookDispatcherService.enqueueForUserLogout(instMbrId, qimUserId, correlationId);
            log.info("[SLO] 기관 로그아웃 Webhook Outbox 적재 완료: qimUserId={} instMbrId={} correlationId={}",
                    qimUserId, instMbrId, correlationId);
        } catch (Exception e) {
            log.error("[SLO] 기관 로그아웃 Webhook 적재 실패 (비치명적): qimUserId={} correlationId={} cause={}",
                    qimUserId, correlationId, e.getMessage());
        }
    }

    // ── private: ② 감사 로그 ────────────────────────────────────────────────

    private void publishAuditLogSafely(String qimUserId, String feSessionId, String correlationId) {
        try {
            auditLogPublisher.publish(
                    AuditLogPublisher.AuditEntry.builder()
                            .eventCategory(EVENT_CATEGORY_SESSION)
                            .eventAction(EVENT_ACTION_LOGOUT)
                            .actorType(ACTOR_TYPE_USER)
                            .actorId(qimUserId)
                            .resourceType(RESOURCE_TYPE_SESSION)
                            .resourceId(feSessionId)
                            .correlationId(correlationId)
                            .build());
        } catch (Exception e) {
            log.warn("[SLO] 감사 로그 기록 실패 (비치명적): qimUserId={} cause={}", qimUserId, e.getMessage());
        }
    }

}
