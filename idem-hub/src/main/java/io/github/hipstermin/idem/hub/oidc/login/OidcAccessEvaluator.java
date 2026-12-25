package io.github.hipstermin.idem.hub.oidc.login;

import io.github.hipstermin.idem.common.domain.AuthResult;
import io.github.hipstermin.idem.common.domain.HandoffPayload;
import io.github.hipstermin.idem.common.error.PlatformErrorCode;
import io.github.hipstermin.idem.common.error.PlatformException;
import io.github.hipstermin.idem.common.identity.SubjectScheme;
import io.github.hipstermin.idem.hub.domain.IntegrationType;
import io.github.hipstermin.idem.hub.identity.SubjectIdentifierResolver;
import io.github.hipstermin.idem.hub.identity.SubjectResolutionContext;
import io.github.hipstermin.idem.hub.infrastructure.QAuthzClient;
import io.github.hipstermin.idem.hub.infrastructure.ServiceAccess;
import io.github.hipstermin.idem.hub.policy.PolicyEngine;
import io.github.hipstermin.idem.hub.policy.rule.AssignmentContext;
import io.github.hipstermin.idem.hub.policy.rule.AssignmentPolicyResolver;
import io.github.hipstermin.idem.hub.policy.rule.PolicyContext;
import io.github.hipstermin.idem.hub.policy.rule.PolicyDecision;
import io.github.hipstermin.idem.hub.ratelimit.AgencyRateLimiter;
import io.github.hipstermin.idem.hub.serviceprofile.ServiceProfile;
import io.github.hipstermin.idem.hub.serviceprofile.ServiceProfileService;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 표준 OIDC 로그인의 판정 — "이 사람이 이 인증으로 이 서비스에 들어가도 되는가"({@code docs/oidc-issuer-design.md} §3.1 · §3.4).
 *
 * <p>Handoff 발급과 <b>같은 정책 엔진</b>을 같은 순서로 부른다(점검 · 인증 수준 · 허용 인증 수단 · 사용자 상태 · 할당).
 * 표준 프로토콜로 붙어도 정책을 돌아갈 수 없고, 답의 어휘({@code idem_state} · {@code idem_subject} · {@code idem_roles} …)도
 * Handoff 검증 응답과 같다. 코드가 나가기 <b>전에</b> 한 번(로그인), refresh · userinfo 때마다 다시(재판정) 불린다.
 *
 * <p>1.2 의 판정(Keycloak 프런트가 토큰 교환 때 묻던 {@code OidcRpAccessService}, 2h-1 에서 없어졌다)과 다른 점: 사람을 Keycloak 의 {@code sub} 로 찾지 않는다 — 플랫폼 ID 를 그대로 받는다.
 * 그리고 {@code sub} 를 여기서 정한다(Keycloak 이 정하던 것).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OidcAccessEvaluator {

    private final ServiceProfileService profiles;
    private final PolicyEngine policyEngine;
    private final QAuthzClient authz;
    private final SubjectIdentifierResolver subjects;
    private final AgencyRateLimiter rateLimiter;

    /**
     * 판정.
     *
     * @param subject      허용이면 이 서비스에 내줄 {@code sub}
     * @param authLevel    판정에 쓴 인증 수준
     * @param providerCode 판정에 쓴 인증 수단
     * @param claims       허용이면 userinfo 로 내줄 {@code idem_*}
     */
    public record Decision(boolean allowed, PlatformErrorCode denyCode, String denyMessage, String rule, String subject,
                           AuthResult.AuthLevel authLevel, String providerCode, Map<String, Object> claims) {

        /** 다시 해 보면 될 수 있는 거부인가(의존 시스템 장애 · 요청 한도) — 이런 거부로 로그인을 끝난 것으로 답하면 안 된다. */
        public boolean temporary() {
            return denyCode != null && (denyCode.getHttpStatus().is5xxServerError() || denyCode.getHttpStatus().value() == 429);
        }

        /** RP 에 전하는 설명 — 첫 낱말이 Idem 오류 코드다(1.2 와 같은 규칙). */
        public String describe() {
            if (denyCode == null) return null;
            String message = denyMessage == null || denyMessage.isBlank() ? denyCode.getDefaultMessage() : denyMessage;
            return denyCode.getCode() + " " + message;
        }
    }

    /**
     * @param countAgainstLimits 서비스의 요청 한도({@code limits.tps/daily})에 넣는가 — 로그인은 넣고(Handoff 발급과 같다),
     *                           재판정은 넣지 않는다(한도는 "로그인 몇 번" 이지 "토큰 갱신 몇 번" 이 아니다)
     */
    public Decision evaluate(String serviceCode, String qimUserId, String sessionAuthLevel, String providerCode,
                             boolean countAgainstLimits, String correlationId) {
        ServiceProfile profile = profiles.find(serviceCode).orElse(null);
        if (profile == null || profile.protocol() == null || profile.protocol().type() != IntegrationType.OIDC_RP) {
            return deny(PlatformErrorCode.IDO_OIDC_CLIENT_UNKNOWN, "표준 OIDC 서비스가 아닙니다: " + serviceCode, "CLIENT", serviceCode, correlationId);
        }
        if (!profile.isActive()) {
            return deny(PlatformErrorCode.AGENCY_NOT_REGISTERED, "비활성 서비스: " + serviceCode, "CLIENT", serviceCode, correlationId);
        }
        if (countAgainstLimits) {
            ServiceProfile.Limits limits = profile.limits();
            if (!rateLimiter.tryAcquire(serviceCode, limits != null ? limits.tps() : null,
                    limits != null && limits.daily() != null ? limits.daily().longValue() : null)) {
                return deny(PlatformErrorCode.AGENCY_RATE_LIMIT_EXCEEDED, "서비스 요청 한도 초과: " + serviceCode, "RATE_LIMIT", serviceCode, correlationId);
            }
        }
        AuthResult.AuthLevel authLevel = AuthResult.AuthLevel.parseOrDefault(sessionAuthLevel, AuthResult.AuthLevel.L1);
        try {
            Supplier<ServiceAccess> access = memoize(() -> authz.getServiceAccess(qimUserId, serviceCode,
                    AssignmentContext.of(authLevel, providerCode), correlationId));
            PolicyContext ctx = PolicyContext.builder()
                    .serviceCode(serviceCode).profile(profile)
                    .authLevel(authLevel).providerCode(providerCode)
                    .userStatus(() -> policyEngine.resolveUserStatus(qimUserId, correlationId))
                    .serviceAccess(access)
                    .correlationId(correlationId)
                    .build();
            Optional<PolicyDecision> denial = policyEngine.evaluate(ctx, true).firstDenial();
            if (denial.isPresent()) {
                PolicyDecision d = denial.get();
                return deny(d.errorCode() != null ? d.errorCode() : PlatformErrorCode.IDO_POLICY_REJECTED, d.reason(), d.rule(), serviceCode, correlationId);
            }

            // 주체 — 프로파일이 고른 값(idem_subject)과 OIDC 의 sub
            SubjectScheme scheme = profile.identity() != null ? profile.identity().subjectSchemeOrDefault() : SubjectScheme.DEFAULT;
            String chosen = policyEngine.resolveAgencySubjectId(profile, qimUserId, serviceCode, correlationId);
            String sub = scheme.isDerived() ? chosen : pairwise(qimUserId, serviceCode, correlationId);
            if (sub == null || sub.isBlank()) {
                return deny(PlatformErrorCode.IDO_IDENTITY_UNRESOLVED, "sub 를 정할 수 없습니다", "IDENTITY", serviceCode, correlationId);
            }

            ServiceAccess sa = access.get();
            HandoffPayload.HandoffState state;
            if (AssignmentPolicyResolver.resolve(profile).required()) {
                if (!sa.authzEnabled()) {
                    return deny(PlatformErrorCode.IDO_AUTHZ_UNAVAILABLE, "할당 필수 프로파일인데 idem-authz 가 비활성", "ASSIGNMENT", serviceCode, correlationId);
                }
                state = sa.assigned() ? HandoffPayload.HandoffState.APPROVED : HandoffPayload.HandoffState.GUEST;
            } else {
                state = chosen == null ? HandoffPayload.HandoffState.GUEST : HandoffPayload.HandoffState.APPROVED;
            }

            Map<String, Object> claims = new LinkedHashMap<>();
            claims.put("idem_service", serviceCode);
            claims.put("idem_state", state.name());
            if (chosen != null) {
                claims.put("idem_subject", chosen);
                claims.put("idem_subject_scheme", scheme.name());
            }
            claims.put("idem_roles", sa.roles());
            if (sa.authzEnabled()) claims.put("idem_assigned", sa.assigned());
            claims.put("idem_user_id", qimUserId);
            Map<String, Object> sessionPolicy = sessionPolicy(profile);
            if (!sessionPolicy.isEmpty()) claims.put("idem_session_policy", sessionPolicy);

            log.info("[OidcAccess] 허용: service={} state={} provider={} level={} roles={} cid={}",
                    serviceCode, state, providerCode, authLevel, sa.roles().size(), correlationId);
            return new Decision(true, null, null, null, sub, authLevel, providerCode, claims);
        } catch (PlatformException e) {
            // 규칙 평가·주체 해석 중의 의존 장애(authz · registry) — 닫힌 쪽으로.
            // 예외의 글은 HTTP 클라이언트의 오류 글이다 — 내부 주소와 플랫폼 ID 가 들어 있다. 로그에만 남기고, 밖으로 나가는 설명
            // (RP 의 error_description)에는 오류 코드의 기본 글을 쓴다(2.0 fix-8 — 4차 점검)
            log.warn("[OidcAccess] 의존 장애: service={} code={} cid={} — {}", serviceCode, e.getErrorCode().getCode(), correlationId, e.getMessage());
            return deny(e.getErrorCode(), e.getErrorCode().getDefaultMessage(), "DEPENDENCY", serviceCode, correlationId);
        } catch (RuntimeException e) {
            log.error("[OidcAccess] 판정 중 예상하지 못한 예외 → 거부: service={} cid={}", serviceCode, correlationId, e);
            return deny(PlatformErrorCode.IDO_DEPENDENCY_UNAVAILABLE, "판정 실패", "DEPENDENCY", serviceCode, correlationId);
        }
    }

    /**
     * OIDC 의 {@code sub} 는 바뀌거나 다른 사람에게 다시 쓰이면 안 된다 — 프로파일이 저장 스킴(이메일 · 전화 …)을 골랐어도
     * {@code sub} 는 서비스별 가명이다(설계 문서 §6.2). 고른 값은 {@code idem_subject} 로 나간다.
     */
    private String pairwise(String qimUserId, String serviceCode, String correlationId) {
        return subjects.resolve(SubjectScheme.PAIRWISE_HMAC, SubjectResolutionContext.builder()
                .qimUserId(qimUserId).serviceCode(serviceCode).correlationId(correlationId).build()).orElse(null);
    }

    private static Map<String, Object> sessionPolicy(ServiceProfile profile) {
        Map<String, Object> out = new LinkedHashMap<>();
        ServiceProfile.Session s = profile.policy() != null ? profile.policy().session() : null;
        if (s == null) return out;
        if (s.idleMinutes() != null) out.put("idleMinutes", s.idleMinutes());
        if (s.absoluteMinutes() != null) out.put("absoluteMinutes", s.absoluteMinutes());
        if (s.concurrent() != null) out.put("concurrent", s.concurrent());
        return out;
    }

    private static Decision deny(PlatformErrorCode code, String message, String rule, String serviceCode, String cid) {
        log.warn("[OidcAccess] 거부: service={} rule={} code={} cid={} — {}", serviceCode, rule, code.getCode(), cid, message);
        return new Decision(false, code, message, rule, null, null, null, Map.of());
    }

    private static <T> Supplier<T> memoize(Supplier<T> delegate) {
        return new Supplier<>() {
            private T value;
            private boolean done;

            @Override
            public synchronized T get() {
                if (!done) {
                    value = delegate.get();
                    done = true;
                }
                return value;
            }
        };
    }
}
