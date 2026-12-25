package io.github.hipstermin.idem.gate.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.hipstermin.idem.common.internal.InternalNonceStore;
import io.github.hipstermin.idem.common.internal.InternalSignatureFilter;
import java.time.Clock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.mock.env.MockEnvironment;

@DisplayName("gate 의 내부 API 의 문 — 어느 경로에 서는가, 운영에서 비밀이 없으면 뜨지 않는다")
class GateInternalApiConfigurationTest {

    final GateInternalApiConfiguration sut = new GateInternalApiConfiguration();

    @Test
    @DisplayName("문은 hub 가 부르는 경로에 선다 — 세션 종료 통지(/api/v1/internal/**)와 1.x 의 인증 정규화 입력")
    void filterCoversTheInternalPaths() {
        FilterRegistrationBean<InternalSignatureFilter> registration = sut.internalSignatureFilter("a-secret-of-at-least-32-characters!", 60,
                InternalNonceStore.inMemory(Clock.systemUTC()), new MockEnvironment());

        assertThat(registration.getUrlPatterns()).containsExactlyInAnyOrder("/api/v1/internal/*", "/api/v1/auth/broker-input");
        assertThat(registration.getFilter()).isNotNull();
    }

    @Test
    @DisplayName("운영 · 스테이지에서는 내부 서명의 비밀이 없거나 공개된 기본값이면 기동을 거부한다. 개발에서는 뜬다(모든 내부 요청을 거절할 뿐이다)")
    void productionRefusesToStartWithoutASecret() {
        for (String bad : new String[] {null, "", "  ", GateInternalApiConfiguration.INSECURE_DEFAULT}) {
            assertThatThrownBy(() -> GateInternalApiConfiguration.requireSecretInProduction(bad, true)).as("운영: [%s]", bad)
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("IDEM_HUB_INTERNAL_SIG_SECRET");
            assertThatCode(() -> GateInternalApiConfiguration.requireSecretInProduction(bad, false)).as("개발: [%s]", bad).doesNotThrowAnyException();
        }
        assertThatCode(() -> GateInternalApiConfiguration.requireSecretInProduction("a-secret-of-at-least-32-characters!", true)).doesNotThrowAnyException();

        MockEnvironment prod = new MockEnvironment();
        prod.setActiveProfiles("prod");
        assertThatThrownBy(() -> sut.internalSignatureFilter("", 60, InternalNonceStore.inMemory(Clock.systemUTC()), prod))
                .isInstanceOf(IllegalStateException.class);
    }
}
