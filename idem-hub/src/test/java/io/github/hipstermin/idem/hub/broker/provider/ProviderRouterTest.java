package io.github.hipstermin.idem.hub.broker.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import io.github.hipstermin.idem.common.error.PlatformErrorCode;
import io.github.hipstermin.idem.common.error.PlatformException;
import io.github.hipstermin.idem.hub.broker.provider.ProviderRouter.BrokerRoute;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@DisplayName("ProviderRouter — 인증 수단의 브로커 경로: 직접 브로커이거나, 중계할 곳이 없는 외부 OIDC 사업자다 (2.0 PR-2.0-2h-2)")
class ProviderRouterTest {

    private final ProviderConfigRepository repo = mock(ProviderConfigRepository.class);
    private final ProviderRouter sut = new ProviderRouter(repo);

    private static ProviderConfig config(String code, ProviderConfig.ProviderType type, boolean active) {
        return ProviderConfig.builder().providerCode(code).displayName(code).authLevel("L1").providerType(type).active(active).build();
    }

    @ParameterizedTest(name = "provider_type={1} → {2}")
    @CsvSource({"KAKAO_OIDC,STANDARD_OIDC,EXTERNAL_OIDC", "EASY_SIGN,SEMI_STANDARD_OIDC,EXTERNAL_OIDC", "MOBILE_ID,NON_STANDARD,DIRECT_BROKER"})
    @DisplayName("provider_config 가 있으면 그 유형이 정한다")
    void byProviderType(String code, ProviderConfig.ProviderType type, BrokerRoute expected) {
        given(repo.findByCode(code)).willReturn(Optional.of(config(code, type, true)));

        assertThat(sut.resolve(code, "cid")).isEqualTo(expected);
    }

    @Test
    @DisplayName("유형이 비어 있으면 외부 OIDC 로 본다 — 직접 브로커로 흘려보내지 않는다")
    void nullTypeIsExternal() {
        assertThat(sut.fromProviderType(null)).isEqualTo(BrokerRoute.EXTERNAL_OIDC);
    }

    @Test
    @DisplayName("꺼진 인증 수단은 경로를 정하기 전에 거절한다")
    void inactiveProviderIsRefused() {
        given(repo.findByCode("MOBILE_ID")).willReturn(Optional.of(config("MOBILE_ID", ProviderConfig.ProviderType.NON_STANDARD, false)));

        assertThatThrownBy(() -> sut.resolve("MOBILE_ID", "cid")).isInstanceOf(PlatformException.class)
                .extracting(e -> ((PlatformException) e).getErrorCode()).isEqualTo(PlatformErrorCode.IDP_PROVIDER_UNAVAILABLE);
    }

    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({"KAKAO_OIDC,EXTERNAL_OIDC", "naver_oidc,EXTERNAL_OIDC", "MOBILE_ID,DIRECT_BROKER", "PASS,DIRECT_BROKER",
            // 1.2 까지는 이름에 KEYCLOAK 이 들었거나 Keycloak 의 IdP 별칭 목록에 있으면 중계로 보았다 — 그 목록이 없어졌다
            "KEYCLOAK,DIRECT_BROKER", "kakao,DIRECT_BROKER"})
    @DisplayName("provider_config 가 없으면 이름으로 짐작한다 — _OIDC 로 끝나면 외부 OIDC, 아니면 직접 브로커")
    void heuristicWhenNoConfig(String code, BrokerRoute expected) {
        given(repo.findByCode(code)).willReturn(Optional.empty());

        assertThat(sut.resolve(code, "cid")).isEqualTo(expected);
    }

    @Test
    @DisplayName("경로는 둘뿐이다 — Keycloak 중계는 없다")
    void routes() {
        assertThat(BrokerRoute.values()).containsExactly(BrokerRoute.EXTERNAL_OIDC, BrokerRoute.DIRECT_BROKER);
        assertThat(BrokerRoute.EXTERNAL_OIDC.isExternalOidc()).isTrue();
        assertThat(BrokerRoute.EXTERNAL_OIDC.isDirectBroker()).isFalse();
        assertThat(BrokerRoute.DIRECT_BROKER.isDirectBroker()).isTrue();
    }
}
