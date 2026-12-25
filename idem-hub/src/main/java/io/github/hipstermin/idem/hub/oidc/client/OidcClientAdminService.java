package io.github.hipstermin.idem.hub.oidc.client;

import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import io.github.hipstermin.idem.common.error.PlatformErrorCode;
import io.github.hipstermin.idem.common.error.PlatformException;
import io.github.hipstermin.idem.common.event.AuditLogEvent;
import io.github.hipstermin.idem.common.web.PublicUrl;
import io.github.hipstermin.idem.hub.audit.AuditLogPublisher;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 관리 API 가 보는 표준 OIDC client — 상태 조회와 secret 발급(회전).
 *
 * <p>2.0 (PR-2.0-2h-1): 1.2 까지는 Keycloak 에 client {@code idem-svc-{code}} 를 만들어 두고 secret 도 Keycloak 이 만들었다.
 * 이제 client 는 서비스 프로파일 그 자체이고({@link OidcClientDirectory}) secret 은 hub 가 만든다 — 원문은 응답에서 한 번 보이고
 * hub 에는 SHA-256 해시만 남는다({@link OidcClientSecretStore}). 프로파일을 저장할 때 바깥 시스템을 부르지 않으므로
 * 저장이 바깥 장애로 되돌려지는 일({@code E-HUB-122})도 없다.
 */
@Slf4j
@Service
public class OidcClientAdminService {

    public static final String AUDIT_SECRET_ROTATED = "OIDC_CLIENT_SECRET_ROTATED";

    /** secret 의 엔트로피(바이트). base64url 로 43자가 된다 — 추측할 수 없고, 느린 해시 없이 SHA-256 으로 대조해도 되는 길이다. */
    static final int SECRET_BYTES = 32;

    private final OidcClientDirectory directory;
    private final OidcClientSecretStore secrets;
    private final AuditLogPublisher auditLogPublisher;
    private final String issuer;

    public OidcClientAdminService(OidcClientDirectory directory, OidcClientSecretStore secrets, AuditLogPublisher auditLogPublisher,
                                  @Value("${idem.hub.oidc.issuer:http://localhost:8081}") String issuer) {
        this.directory = directory;
        this.secrets = secrets;
        this.auditLogPublisher = auditLogPublisher;
        this.issuer = PublicUrl.base(issuer);
    }

    /** 이 서비스의 client 상태. 표준 OIDC 가 아닌 서비스면 {@code provisioned=false} 다. */
    public OidcClientStatus status(String serviceCode) {
        Optional<OidcClientView> client = directory.find(serviceCode);
        if (client.isEmpty()) return OidcClientStatus.absent(serviceCode, issuer);
        OidcClientView view = client.get();
        Instant rotatedAt = secrets.currentIssuedAt(serviceCode).orElse(null);
        return new OidcClientStatus(serviceCode, view.clientId(), issuer, OidcClientStatus.discoveryUrl(issuer), true, view.active(),
                view.redirectUris(), rotatedAt != null, rotatedAt);
    }

    /**
     * secret 을 새로 발급한다(첫 발급도 회전도 같은 일이다) — 새 값은 이 응답에서만 한 번 보인다.
     *
     * @param overlap 바로 앞의 secret 을 더 받을 기간(0 이면 그 자리에서 끝낸다) — 기관이 새 secret 으로 바꿀 시간을 준다
     * @throws PlatformException {@code E-HUB-121} 표준 OIDC 서비스가 아닐 때
     */
    public OidcClientSecret rotateSecret(String serviceCode, Duration overlap, String adminId, String correlationId) {
        OidcClientView client = directory.find(serviceCode)
                .orElseThrow(() -> new PlatformException(PlatformErrorCode.IDO_PROTOCOL_MISMATCH, correlationId,
                        "표준 OIDC(OIDC_RP) 서비스가 아닙니다: " + serviceCode + " — 프로파일의 protocol.type 을 OIDC_RP 로 먼저 저장하세요"));
        String secret = CryptoProviders.current().randomToken(SECRET_BYTES);
        secrets.replace(serviceCode, OidcClientSecretStore.hash(secret), overlap, adminId, Instant.now());
        audit(serviceCode, adminId);
        log.info("[OidcClient] secret 발급: service={} overlap={} adminId={} cid={}", serviceCode, overlap, adminId, correlationId);
        return new OidcClientSecret(serviceCode, client.clientId(), secret, issuer, OidcClientStatus.discoveryUrl(issuer));
    }

    private void audit(String serviceCode, String adminId) {
        try {
            auditLogPublisher.publish(AuditLogPublisher.AuditEntry.builder()
                    .eventCategory(AuditLogEvent.CATEGORY_SYSTEM)
                    .eventAction(AUDIT_SECRET_ROTATED)
                    .actorType(AuditLogEvent.ACTOR_SYSTEM)
                    .actorId(adminId)
                    .resourceType("OIDC_CLIENT")
                    .resourceId(serviceCode)
                    .agencyCode(serviceCode)
                    .outcome(AuditLogEvent.OUTCOME_SUCCESS)
                    .build());
        } catch (RuntimeException e) {
            log.warn("[OidcClient] 감사 로그 실패 (비치명적): action={} err={}", AUDIT_SECRET_ROTATED, e.getMessage());
        }
    }
}
