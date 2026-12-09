package io.github.hipstermin.idem.common.web;

import static io.github.hipstermin.idem.common.web.ClientAddressAutoConfiguration.Forwarded.FRAMEWORK;
import static io.github.hipstermin.idem.common.web.ClientAddressAutoConfiguration.Forwarded.NONE;
import static io.github.hipstermin.idem.common.web.ClientAddressAutoConfiguration.Forwarded.WEB_SERVER;
import static io.github.hipstermin.idem.common.web.ClientAddressAutoConfiguration.check;
import static io.github.hipstermin.idem.common.web.ClientAddressAutoConfiguration.forwarded;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.core.Ordered;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.filter.ForwardedHeaderFilter;

@DisplayName("요청 주소의 자동 구성 — 겹 수(IDEM_TRUSTED_PROXIES)와 웹 서버의 전달 헤더 처리는 함께 쓰지 못한다. 첫 값을 믿는 전략(framework)으로는 기동하지 않는다")
class ClientAddressAutoConfigurationTest {

    static MockEnvironment env(String... pairs) {
        MockEnvironment environment = new MockEnvironment();
        for (int i = 0; i < pairs.length; i += 2) environment.setProperty(pairs[i], pairs[i + 1]);
        return environment;
    }

    @Test
    @DisplayName("전달 헤더를 누가 처리하는가 — 설정이 없으면 아무도 하지 않고, Kubernetes 위에서는 웹 서버가 한다(Spring Boot 의 기본). 적어 둔 전략이 먼저다(새 이름 · 옛 이름)")
    void whoHandlesForwardedHeaders() {
        assertThat(forwarded(env())).isEqualTo(NONE);
        assertThat(forwarded(env("spring.main.cloud-platform", "kubernetes"))).isEqualTo(WEB_SERVER);
        assertThat(forwarded(env("spring.main.cloud-platform", "kubernetes", "server.forward-headers-strategy", "none"))).isEqualTo(NONE);
        assertThat(forwarded(env("server.forward-headers-strategy", "native"))).isEqualTo(WEB_SERVER);
        assertThat(forwarded(env("server.forward-headers-strategy", "FRAMEWORK"))).isEqualTo(FRAMEWORK);
        assertThat(forwarded(env("server.request.header.forwarded.strategy", "web-server"))).isEqualTo(WEB_SERVER);
        assertThat(forwarded(env("server.request.header.forwarded.strategy", "WEB_SERVER"))).isEqualTo(WEB_SERVER);
        assertThat(forwarded(env("spring.main.cloud-platform", "kubernetes", "server.request.header.forwarded.strategy", "none"))).isEqualTo(NONE);
    }

    @Test
    @DisplayName("기동하지 않는 구성 — 웹 서버가 전달 헤더를 처리하는데 겹 수도 적었다(Tomcat 이 헤더를 먼저 고쳐 써서 겹 수로 고른 값이 요청이 적어 보낸 값이 된다), "
            + "또는 첫 값을 믿는 전략이다. 그 밖은 기동한다")
    void refusesConfigurationsThatLetTheRequestForgeItsAddress() {
        assertThatCode(() -> check(0, NONE)).doesNotThrowAnyException();
        assertThatCode(() -> check(2, NONE)).doesNotThrowAnyException();
        assertThatCode(() -> check(0, WEB_SERVER)).doesNotThrowAnyException();
        assertThatThrownBy(() -> check(1, WEB_SERVER)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("IDEM_TRUSTED_PROXIES=1").hasMessageContaining("SERVER_FORWARD_HEADERS_STRATEGY=none");
        assertThatThrownBy(() -> check(0, FRAMEWORK)).isInstanceOf(IllegalStateException.class).hasMessageContaining("framework");
        assertThatThrownBy(() -> check(1, FRAMEWORK)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("필터는 맨 앞에 걸린다 — 겹 수는 설정에서 온다. Kubernetes 위에서 겹 수를 적으면 필터를 만들지 않고 던진다")
    void registersTheFilterFirst() {
        ClientAddressAutoConfiguration configuration = new ClientAddressAutoConfiguration();

        FilterRegistrationBean<ClientAddressFilter> registration = configuration.clientAddressFilter(1, env());

        assertThat(registration.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE);
        assertThat(registration.getFilter().trustedProxies()).isEqualTo(1);
        assertThat(configuration.clientAddressFilter(0, env("spring.main.cloud-platform", "kubernetes")).getFilter().trustedProxies()).isZero();
        assertThatThrownBy(() -> configuration.clientAddressFilter(1, env("spring.main.cloud-platform", "kubernetes")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("framework 전략을 막는 까닭 — Spring 의 ForwardedHeaderFilter 는 전달 헤더의 첫 값을 요청 주소로 삼는다(X-Forwarded-For 든 RFC 7239 의 Forwarded 든). "
            + "요청이 적어 보낸 값이다")
    void frameworkStrategyTrustsTheFirstValue() throws Exception {
        // Spring Boot 는 헤더의 이름 규칙에 따라 이 필터를 만든다(인자: RFC 7239 의 Forwarded 만 쓰는가)
        assertThat(remoteAddrThrough(new ForwardedHeaderFilter(false), "X-Forwarded-For", "6.6.6.6, 203.0.113.7")).isEqualTo("6.6.6.6");
        assertThat(remoteAddrThrough(new ForwardedHeaderFilter(true), "Forwarded", "for=6.6.6.6, for=203.0.113.7")).isEqualTo("6.6.6.6");
    }

    static String remoteAddrThrough(ForwardedHeaderFilter filter, String header, String value) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/");
        request.setRemoteAddr("10.0.0.5");
        request.addHeader(header, value);
        String[] seen = new String[1];
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> seen[0] = req.getRemoteAddr());
        return seen[0];
    }
}
