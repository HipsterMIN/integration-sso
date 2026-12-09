package io.github.hipstermin.idem.hub.broker;

import io.github.hipstermin.idem.common.error.PlatformErrorCode;
import io.github.hipstermin.idem.common.error.PlatformException;
import io.github.hipstermin.idem.common.spi.broker.DirectBrokerAdapter;
import io.github.hipstermin.idem.hub.broker.provider.ProviderConfigRepository;
import io.github.hipstermin.idem.hub.broker.provider.ProviderRouter;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * 브로커 진입 — 인증 수단의 Authorization URL 을 만든다({@code GET /api/v1/broker/{provider}/authorize}).
 *
 * <p>코어가 브로커로 처리하는 것은 <b>직접 브로커</b>다({@code provider_type = NON_STANDARD}):
 * <ul>
 *   <li>플러그인 {@link DirectBrokerAdapter}(예: KR 에디션의 Any-ID — 모바일신분증 · 간편인증 · 공동인증서 · 금융인증서 · 민간ID).
 *       어댑터는 {@code provider_config.broker_mode == adapter.id()} 로 고르고, 없으면 {@code adapter.supports(code)} 로 고른다</li>
 *   <li>그 밖의 비표준(PASS 등): 코어의 {@code NonOidcBrokerAdapter} 경로({@code …/nonoidc/initiate})</li>
 * </ul>
 *
 * <p><b>표준 OIDC 사업자</b>(카카오 · 네이버 등 — {@code STANDARD_OIDC} · {@code SEMI_STANDARD_OIDC})는 1.2 까지 Keycloak 이 중계했다
 * ({@code idem.hub.broker.mode=qsign|keycloak}). Keycloak 은 2.0 에서 없어졌고(PR-2.0-2h) 중계할 곳이 없다 — 그런 수단을 청하면
 * {@link PlatformErrorCode#IDP_PROVIDER_UNAVAILABLE} 로 거절한다. 외부 OIDC · 소셜 사업자를 hub 의 인증 수단으로 직접 붙이는 일은
 * 2.1 후보다({@code docs/oidc-issuer-design.md} §6.7).
 *
 * @see ProviderRouter
 * @see DirectBrokerAdapter
 * @see io.github.hipstermin.idem.hub.broker.nonoidc.NonOidcBrokerAdapter
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BrokerService {

    /** 플러그인 직접 브로커 어댑터 (S5b) — 없으면 빈 목록 */
    private final List<DirectBrokerAdapter> directBrokerAdapters;
    private final ProviderRouter            providerRouter;
    private final ProviderConfigRepository  providerConfigRepository;

    /**
     * 인증 수단의 Authorization URL.
     *
     * @throws PlatformException 비활성 수단이거나, 중계할 곳이 없는 표준 OIDC 사업자일 때({@code IDP_PROVIDER_UNAVAILABLE})
     */
    public String buildAuthorizationUrl(String provider, String correlationId, String returnUrl, String requestedLevel) {
        log.info("[BrokerService] buildAuthorizationUrl: provider={} correlationId={}", provider, correlationId);
        ProviderRouter.BrokerRoute route = providerRouter.resolve(provider, correlationId);
        if (route.isDirectBroker()) {
            return buildDirectAuthorizationUrl(provider, correlationId, returnUrl, requestedLevel);
        }
        log.warn("[BrokerService] 표준 OIDC 사업자는 중계할 곳이 없다(Keycloak 은 2.0 에서 없어졌다): provider={} correlationId={}",
                provider, correlationId);
        throw new PlatformException(PlatformErrorCode.IDP_PROVIDER_UNAVAILABLE, correlationId,
                "provider " + provider + " 는 외부 OIDC 사업자다 — 2.0 에는 중계 경로가 없다");
    }

    private String buildDirectAuthorizationUrl(String provider, String correlationId, String returnUrl, String requestedLevel) {
        String upper = provider.toUpperCase().replace("-", "_");
        Optional<DirectBrokerAdapter> adapter = resolveDirectBrokerAdapter(upper, correlationId);
        if (adapter.isPresent()) {
            log.info("[BrokerService][nonoidc→{}] 플러그인 직접 브로커: provider={} correlationId={}",
                    adapter.get().id(), provider, correlationId);
            return adapter.get().buildAuthorizationUrl(provider, correlationId, returnUrl, requestedLevel);
        }
        // 그 밖의 비표준(PASS 등) — NonOidcBrokerController 경로의 시작 주소
        log.info("[BrokerService][nonoidc] 비표준 직접 처리: provider={} correlationId={}", provider, correlationId);
        return buildNonOidcInitiateUrl(provider, returnUrl, correlationId, requestedLevel);
    }

    /**
     * 직접 브로커 어댑터 선택 — {@code provider_config.broker_mode} 가 어댑터 id 와 같으면 그 어댑터(먼저), 아니면 {@code supports(code)}.
     */
    Optional<DirectBrokerAdapter> resolveDirectBrokerAdapter(String providerCode, String correlationId) {
        if (directBrokerAdapters == null || directBrokerAdapters.isEmpty()) return Optional.empty();
        String brokerMode = null;
        try {
            brokerMode = providerConfigRepository.findByCode(providerCode)
                    .map(cfg -> cfg.getBrokerMode())
                    .orElse(null);
        } catch (Exception e) {
            log.warn("[BrokerService] provider_config 조회 실패 — 휴리스틱 사용: provider={} correlationId={}",
                    providerCode, correlationId);
        }
        if (brokerMode != null && !brokerMode.isBlank()) {
            String mode = brokerMode.toLowerCase();
            Optional<DirectBrokerAdapter> byMode = directBrokerAdapters.stream()
                    .filter(a -> mode.equals(a.id()))
                    .findFirst();
            if (byMode.isPresent()) return byMode;
        }
        return directBrokerAdapters.stream()
                .filter(a -> a.supports(providerCode))
                .findFirst();
    }

    private String buildNonOidcInitiateUrl(String provider, String returnUrl, String correlationId, String requestedLevel) {
        String path = "/api/v1/broker/" + provider.toLowerCase().replace("_", "-") + "/nonoidc/initiate";
        UriComponentsBuilder builder = UriComponentsBuilder.fromPath(path)
                .queryParam("requestedLevel", requestedLevel != null ? requestedLevel : "L1");
        if (returnUrl != null && !returnUrl.isBlank()) {
            builder.queryParam("returnUrl", returnUrl);
        }
        String url = builder.build(false).toUriString();
        log.info("[BrokerService][nonoidc] 시작 URL: {} correlationId={}", url, correlationId);
        return url;
    }
}
