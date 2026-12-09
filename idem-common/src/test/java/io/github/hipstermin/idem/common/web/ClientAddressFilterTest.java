package io.github.hipstermin.idem.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

@DisplayName("요청 주소를 정하는 필터 — 요청마다 한 번 정해 요청 속성에 둔다. 쓰는 쪽은 그 값을 읽는다")
class ClientAddressFilterTest {

    static MockHttpServletRequest request() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.5");
        request.addHeader("X-Forwarded-For", "1.2.3.4, 203.0.113.7");
        return request;
    }

    static String through(int trustedProxies, MockHttpServletRequest request) throws Exception {
        MockFilterChain chain = new MockFilterChain();
        new ClientAddressFilter(trustedProxies).doFilter(request, new MockHttpServletResponse(), chain);
        assertThat(chain.getRequest()).as("다음 필터로 넘긴다").isSameAs(request);
        return ClientAddress.of(request);
    }

    @Test
    @DisplayName("프록시가 없으면(0 — 기본) 소켓의 주소다. 한 겹이면 프록시가 붙인 마지막 값이고, 요청이 앞에 적어 보낸 값은 쓰이지 않는다")
    void resolvesByTrustedProxies() throws Exception {
        assertThat(through(0, request())).isEqualTo("10.0.0.5");
        assertThat(through(1, request())).isEqualTo("203.0.113.7");
        assertThat(through(2, request())).isEqualTo("1.2.3.4");
        assertThat(through(3, request())).isEqualTo("10.0.0.5");          // 헤더의 값이 모자란다 — 믿지 않는다
        assertThat(through(-4, request())).isEqualTo("10.0.0.5");         // 음수는 0 으로 본다
        assertThat(new ClientAddressFilter(-4).trustedProxies()).isZero();
    }

    @Test
    @DisplayName("이미 정해 둔 값은 덮어쓰지 않는다 — 같은 요청이 필터를 다시 지나도(오류 · 전달) 주소가 바뀌지 않는다")
    void resolvedOnce() throws Exception {
        MockHttpServletRequest request = request();
        assertThat(through(1, request)).isEqualTo("203.0.113.7");

        request.removeHeader("X-Forwarded-For");
        request.addHeader("X-Forwarded-For", "198.51.100.9");
        assertThat(through(1, request)).isEqualTo("203.0.113.7");
    }

    @Test
    @DisplayName("소켓의 주소를 쓰는데(0) X-Forwarded-For 가 달린 요청이 오면 한 번 알린다 — 프록시 뒤에 두고 겹 수를 맞추지 않은 것일 수 있다. 주소는 그대로 소켓의 주소다")
    void hintsWhenAForwardedRequestArrivesUnconfigured() throws Exception {
        ClientAddressFilter filter = new ClientAddressFilter(0, true);
        MockHttpServletRequest plain = new MockHttpServletRequest();
        plain.setRemoteAddr("10.0.0.5");
        filter.doFilter(plain, new MockHttpServletResponse(), new MockFilterChain());
        assertThat(filter.hinted()).isFalse();

        MockHttpServletRequest forwarded = request();
        filter.doFilter(forwarded, new MockHttpServletResponse(), new MockFilterChain());

        assertThat(filter.hinted()).isTrue();
        assertThat(ClientAddress.of(forwarded)).isEqualTo("10.0.0.5");
        ClientAddressFilter webServerDecides = new ClientAddressFilter(0, false);
        webServerDecides.doFilter(request(), new MockHttpServletResponse(), new MockFilterChain());
        assertThat(webServerDecides.hinted()).isFalse();
        ClientAddressFilter counted = new ClientAddressFilter(1, true);
        counted.doFilter(request(), new MockHttpServletResponse(), new MockFilterChain());
        assertThat(counted.hinted()).as("겹 수를 적었으면 알릴 것이 없다").isFalse();
    }
}
