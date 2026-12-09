package io.github.hipstermin.idem.hub.broker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.hipstermin.idem.common.error.PlatformErrorCode;
import io.github.hipstermin.idem.common.error.PlatformException;
import io.github.hipstermin.idem.common.spi.broker.DirectBrokerAdapter;
import io.github.hipstermin.idem.hub.broker.provider.ProviderConfig;
import io.github.hipstermin.idem.hub.broker.provider.ProviderConfigRepository;
import io.github.hipstermin.idem.hub.broker.provider.ProviderRouter;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** S5b — 코어 BrokerService 가 플러그인 {@link DirectBrokerAdapter} 를 broker_mode·휴리스틱으로 고르는지. 2.0(2h-2): 외부 OIDC 사업자는 거절한다. */
@DisplayName("BrokerService — 플러그인 직접 브로커 어댑터 선택 · 외부 OIDC 사업자 거절")
class BrokerServiceDirectAdapterTest {

    private final ProviderConfigRepository repo = mock(ProviderConfigRepository.class);
    private final ProviderRouter router = mock(ProviderRouter.class);

    private static DirectBrokerAdapter adapter(String id, String... supported) {
        DirectBrokerAdapter a = mock(DirectBrokerAdapter.class);
        when(a.id()).thenReturn(id);
        when(a.supports(any())).thenAnswer(inv -> List.of(supported).contains(inv.<String>getArgument(0)));
        return a;
    }

    private BrokerService service(List<DirectBrokerAdapter> adapters) {
        return new BrokerService(adapters, router, repo);
    }

    @Test
    @DisplayName("provider_config.broker_mode 가 어댑터 id 와 같으면 그 어댑터 (휴리스틱보다 우선)")
    void byBrokerMode() {
        ProviderConfig cfg = mock(ProviderConfig.class);
        when(cfg.getBrokerMode()).thenReturn("VENDOR_B");
        when(repo.findByCode("X_METHOD")).thenReturn(Optional.of(cfg));
        DirectBrokerAdapter a = adapter("vendor_a", "X_METHOD");
        DirectBrokerAdapter b = adapter("vendor_b");

        assertThat(service(List.of(a, b)).resolveDirectBrokerAdapter("X_METHOD", "cid")).contains(b);
    }

    @Test
    @DisplayName("DB 설정이 없거나 조회가 실패하면 supports() 휴리스틱")
    void byHeuristic() {
        when(repo.findByCode("MOBILE_ID")).thenReturn(Optional.empty());
        when(repo.findByCode("PASS")).thenThrow(new IllegalStateException("db down"));
        DirectBrokerAdapter a = adapter("vendor_a", "MOBILE_ID");
        BrokerService svc = service(List.of(a));

        assertThat(svc.resolveDirectBrokerAdapter("MOBILE_ID", "cid")).contains(a);
        assertThat(svc.resolveDirectBrokerAdapter("PASS", "cid")).isEmpty();
    }

    @Test
    @DisplayName("플러그인이 없으면(코어 에디션) 항상 비어 있다 — DB 조회도 하지 않는다")
    void noAdapters() {
        assertThat(service(List.of()).resolveDirectBrokerAdapter("MOBILE_ID", "cid")).isEmpty();
        assertThat(service(null).resolveDirectBrokerAdapter("MOBILE_ID", "cid")).isEmpty();
    }

    @Test
    @DisplayName("직접 브로커 경로: 플러그인 어댑터가 있으면 그 어댑터의 주소, 없으면 코어의 비표준 시작 주소")
    void directRoute() {
        when(router.resolve(any(), any())).thenReturn(ProviderRouter.BrokerRoute.DIRECT_BROKER);
        when(repo.findByCode(any())).thenReturn(Optional.empty());
        DirectBrokerAdapter a = adapter("vendor_a", "MOBILE_ID");
        when(a.buildAuthorizationUrl("mobile-id", "cid", "https://hub.example.org/back", "L2")).thenReturn("https://vendor.example.org/start");
        BrokerService svc = service(List.of(a));

        assertThat(svc.buildAuthorizationUrl("mobile-id", "cid", "https://hub.example.org/back", "L2")).isEqualTo("https://vendor.example.org/start");
        assertThat(svc.buildAuthorizationUrl("PASS", "cid", "https://hub.example.org/back", null))
                .isEqualTo("/api/v1/broker/pass/nonoidc/initiate?requestedLevel=L1&returnUrl=https://hub.example.org/back");
    }

    @Test
    @DisplayName("외부 OIDC 사업자(카카오 · 네이버 등)는 거절한다 — Keycloak 중계가 없어졌고, 직접 브로커로 흘려보내지도 않는다")
    void externalOidcIsRefused() {
        when(router.resolve(any(), any())).thenReturn(ProviderRouter.BrokerRoute.EXTERNAL_OIDC);
        DirectBrokerAdapter greedy = adapter("vendor_a", "KAKAO_OIDC");     // 그 코드를 받겠다는 어댑터가 있어도 묻지 않는다

        assertThatThrownBy(() -> service(List.of(greedy)).buildAuthorizationUrl("KAKAO_OIDC", "cid", "https://hub.example.org/back", "L1"))
                .isInstanceOf(PlatformException.class)
                .extracting(e -> ((PlatformException) e).getErrorCode()).isEqualTo(PlatformErrorCode.IDP_PROVIDER_UNAVAILABLE);

        verify(greedy, never()).buildAuthorizationUrl(any(), any(), any(), any());
    }
}
