package io.github.hipstermin.idem.hub.serviceprofile;

import io.github.hipstermin.idem.common.error.PlatformErrorCode;
import io.github.hipstermin.idem.common.error.PlatformException;
import io.github.hipstermin.idem.common.event.AuditLogEvent;
import io.github.hipstermin.idem.hub.audit.AuditLogPublisher;
import io.github.hipstermin.idem.hub.domain.IntegrationType;
import io.github.hipstermin.idem.hub.infrastructure.AgencyCredentialStore;
import io.github.hipstermin.idem.hub.infrastructure.jpa.entity.AgencyMetaJpaEntity;
import io.github.hipstermin.idem.hub.infrastructure.jpa.repository.AgencyMetaJpaRepository;
import io.github.hipstermin.idem.hub.oidc.client.OidcClientSecretStore;
import io.github.hipstermin.idem.hub.tenant.TenantJpaRepository;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * Service Profile 서비스 (S2) — 기관 설정의 단일 쓰기 경로.
 *
 * <ul>
 *   <li>{@link #get} — 저장된 프로파일이 있으면 컬럼 값과 합쳐(컬럼 우선) 돌려주고, 없으면 컬럼에서 합성</li>
 *   <li>{@link #put} — 스키마 검증 → 컬럼 투영 → 프로파일 저장 → {@code agency_meta_history} 스냅샷 → 감사.
 *       기관이 없으면 새로 만든다 (프로파일만으로 온보딩)</li>
 * </ul>
 *
 * <p>API 키는 프로파일에 포함하지 않는다 — 발급·회전은 기존 {@code rotate-key} 경로.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ServiceProfileService {

    public static final String AUDIT_PROFILE_CREATED = "TENANT_PROFILE_CREATED";
    public static final String AUDIT_PROFILE_UPDATED = "TENANT_PROFILE_UPDATED";

    private final AgencyMetaJpaRepository jpaRepository;
    private final TenantJpaRepository     tenantRepository;
    private final ServiceProfileMapper     mapper;
    private final ServiceProfileValidator  validator;
    private final JdbcTemplate            jdbcTemplate;
    private final AuditLogPublisher       auditLogPublisher;
    private final OidcClientSecretStore   oidcClientSecrets;

    @Transactional(readOnly = true)
    public ServiceProfile get(String serviceCode) {
        AgencyMetaJpaEntity entity = jpaRepository.findById(serviceCode)
                .orElseThrow(() -> new PlatformException(PlatformErrorCode.AGENCY_NOT_REGISTERED, null,
                        "등록되지 않은 기관: " + serviceCode));
        return mapper.fromEntity(entity, mapper.existingProfile(entity));
    }

    @Transactional(readOnly = true)
    public Optional<ServiceProfile> find(String serviceCode) {
        return jpaRepository.findById(serviceCode).map(e -> mapper.fromEntity(e, mapper.existingProfile(e)));
    }

    /**
     * 프로파일 전체 치환(PUT). 부분 수정은 GET → 수정 → PUT 으로 한다.
     *
     * @param serviceCode 경로의 기관 코드 — 본문의 {@code tenant.code} 와 같아야 한다
     * @return 저장된 프로파일 (컬럼 투영 후 다시 합성한 값)
     */
    @Transactional
    public ServiceProfile put(String serviceCode, JsonNode body, String adminId, String changeReason, String correlationId) {
        validator.validateOrThrow(body, correlationId);
        ServiceProfile requested = mapper.parse(body);
        if (!serviceCode.equals(requested.service().code())) {
            throw new PlatformException(PlatformErrorCode.IDO_INVALID_TENANT_PROFILE, correlationId,
                    "경로의 기관 코드(" + serviceCode + ")와 본문 service.code(" + requested.service().code() + ")가 다릅니다");
        }

        String tenantCode = requested.service().tenantOrDefault();
        if (!tenantRepository.existsById(tenantCode)) {
            throw new PlatformException(PlatformErrorCode.IDO_INVALID_TENANT_PROFILE, correlationId,
                    "등록되지 않은 Tenant: service.tenant=" + tenantCode);
        }

        Optional<AgencyMetaJpaEntity> existing = jpaRepository.findById(serviceCode);
        boolean created = existing.isEmpty();
        if (created) {
            // 2.0 fix-10: 대소문자 · 구분 기호만 다른 코드는 같은 자격증명 환경변수를 읽는다 — 뒤에 만든 서비스가 앞 서비스의 것을 쓰게 된다
            AgencyCredentialStore.collidingCode(serviceCode, jpaRepository.findAllCodes()).ifPresent(other -> {
                throw new PlatformException(PlatformErrorCode.IDO_INVALID_TENANT_PROFILE, correlationId,
                        "서비스 코드가 이미 있는 서비스(" + other + ")와 대소문자 · 구분 기호만 다릅니다 — 다른 코드를 쓰세요");
            });
        }
        AgencyMetaJpaEntity entity = existing.orElseGet(() -> AgencyMetaJpaEntity.builder().agencyCode(serviceCode).build());

        // 변경 전 스냅샷 (신규면 요청 본문 자체)
        String previousSnapshot = created
                ? mapper.toJson(requested)
                : Optional.ofNullable(entity.getProfile())
                          .orElseGet(() -> mapper.toJson(mapper.fromEntity(entity, null)));

        IntegrationType previousType = entity.getIntegrationType();
        mapper.applyToEntity(requested, entity);
        AgencyMetaJpaEntity saved = jpaRepository.save(entity);

        // 표준 OIDC(OIDC_RP)의 client 는 이 프로파일 그 자체다(2.0 PR-2.0-2h-1) — 저장하면서 따로 만들거나 맞출 것이 없다.
        // 표준 OIDC 를 그만 쓰는 서비스의 client secret 은 지운다 — 유형을 되돌렸을 때 옛 secret 이 되살아나지 않게(PR-2.0-2d-1)
        if (previousType == IntegrationType.OIDC_RP && requested.protocol().type() != IntegrationType.OIDC_RP) {
            oidcClientSecrets.deleteAll(serviceCode);
        }

        recordHistory(serviceCode, saved.getPolicyVersion(), previousSnapshot, adminId,
                changeReason != null ? changeReason : (created ? "프로파일 신규 등록" : "프로파일 갱신"));
        audit(created ? AUDIT_PROFILE_CREATED : AUDIT_PROFILE_UPDATED, serviceCode, adminId);
        log.info("[ServiceProfile] {}: serviceCode={} type={} adminId={}", created ? "신규" : "갱신",
                serviceCode, saved.getIntegrationType(), adminId);

        return mapper.fromEntity(saved, mapper.existingProfile(saved));
    }

    // ── internals ──────────────────────────────────────────────────────────

    private void recordHistory(String serviceCode, String policyVersion, String snapshot, String adminId, String reason) {
        try {
            jdbcTemplate.update("""
                    INSERT INTO idem_hub.agency_meta_history
                        (history_id, agency_code, policy_version, snapshot, changed_by, change_reason)
                    VALUES (?, ?, ?, ?::jsonb, ?, ?)
                    """,
                    UUID.randomUUID().toString(), serviceCode,
                    policyVersion != null ? policyVersion : "1.0",
                    snapshot, adminId, reason);
        } catch (RuntimeException e) {
            // 이력은 감사 보조 — 본 저장을 막지 않되 반드시 남긴다 (CC P1 에서 유실 방지 강화)
            log.error("[ServiceProfile] 이력 저장 실패: serviceCode={} err={}", serviceCode, e.getMessage());
        }
    }

    private void audit(String action, String serviceCode, String adminId) {
        try {
            auditLogPublisher.publish(AuditLogPublisher.AuditEntry.builder()
                    .eventCategory(AuditLogEvent.CATEGORY_SYSTEM)
                    .eventAction(action)
                    .actorType(AuditLogEvent.ACTOR_SYSTEM)
                    .actorId(adminId)
                    .resourceType("TENANT_PROFILE")
                    .resourceId(serviceCode)
                    .agencyCode(serviceCode)
                    .outcome(AuditLogEvent.OUTCOME_SUCCESS)
                    .build());
        } catch (RuntimeException e) {
            log.warn("[ServiceProfile] 감사 로그 실패 (비치명적): action={} err={}", action, e.getMessage());
        }
    }
}
