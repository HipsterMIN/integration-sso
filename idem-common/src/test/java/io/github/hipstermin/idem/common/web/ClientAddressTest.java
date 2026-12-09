package io.github.hipstermin.idem.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

@DisplayName("요청을 보낸 쪽의 주소 — 앞단 프록시의 겹 수만큼 뒤에서 건너뛴 자리다. 요청이 적어 보낸 값은 믿지 않는다")
class ClientAddressTest {

    static final String SOCKET = "10.0.0.5";

    static String resolve(int proxies, String... forwardedFor) {
        return ClientAddress.resolve(SOCKET, List.of(forwardedFor), proxies);
    }

    @Test
    @DisplayName("프록시가 없으면(0) 소켓의 주소다 — 헤더에 무엇이 있든")
    void noProxy() {
        assertThat(resolve(0)).isEqualTo(SOCKET);
        assertThat(resolve(0, "203.0.113.7")).isEqualTo(SOCKET);
        assertThat(resolve(-1, "203.0.113.7")).isEqualTo(SOCKET);
    }

    @Test
    @DisplayName("한 겹이면 마지막 값이다(프록시가 붙인 것) — 요청이 앞에 적어 보낸 값은 쓰이지 않는다")
    void oneProxy() {
        assertThat(resolve(1, "203.0.113.7")).isEqualTo("203.0.113.7");
        assertThat(resolve(1, "1.2.3.4, 203.0.113.7")).isEqualTo("203.0.113.7");           // 1.2.3.4 는 요청이 지어낸 값
        assertThat(resolve(1, "1.2.3.4", "203.0.113.7")).isEqualTo("203.0.113.7");         // 헤더가 두 줄로 와도 같다
        assertThat(resolve(1, " 1.2.3.4 ,203.0.113.7 ")).isEqualTo("203.0.113.7");
    }

    @Test
    @DisplayName("두 겹이면 끝에서 두 번째다 — 마지막 값은 첫째 프록시의 주소다")
    void twoProxies() {
        assertThat(resolve(2, "203.0.113.7, 10.0.0.9")).isEqualTo("203.0.113.7");
        assertThat(resolve(2, "1.2.3.4, 203.0.113.7, 10.0.0.9")).isEqualTo("203.0.113.7");
    }

    @Test
    @DisplayName("헤더의 값이 겹 수보다 모자라면 소켓의 주소다 — 프록시를 거치지 않고 왔거나 설정이 실제와 다르다. 헤더의 값을 믿지 않는다")
    void notEnoughHops() {
        assertThat(resolve(1)).isEqualTo(SOCKET);
        assertThat(resolve(2, "203.0.113.7")).isEqualTo(SOCKET);
        assertThat(resolve(3, "1.2.3.4, 203.0.113.7")).isEqualTo(SOCKET);
        assertThat(ClientAddress.resolve(SOCKET, null, 1)).isEqualTo(SOCKET);
    }

    @Test
    @DisplayName("주소의 꼴이 아닌 값은 쓰지 않는다 — 소켓의 주소로 돌아간다(요청이 준 글자가 한도의 열쇠 · 감사에 들어가지 않는다)")
    void notAnAddress() {
        for (String odd : new String[] {"", "unknown", "evil.example.org", "1.2.3", "1.2.3.4.5", "999.1.1.1", "1.2.3.4\r\nX: y", "<script>", "a".repeat(200),
                "fe80::1%eth0", "::ffff:1.2.3.4:x", "' OR 1=1 --"}) {
            assertThat(resolve(1, odd)).as(odd).isEqualTo(SOCKET);
        }
    }

    @Test
    @DisplayName("주소는 같은 꼴로 맞춘다 — 포트와 대괄호를 떼고 소문자로(같은 주소가 한도의 열쇠 둘이 되지 않게)")
    void normalized() {
        assertThat(resolve(1, "203.0.113.7:51234")).isEqualTo("203.0.113.7");
        assertThat(resolve(1, "2001:DB8::1")).isEqualTo("2001:db8::1");
        assertThat(resolve(1, "[2001:db8::1]")).isEqualTo("2001:db8::1");
        assertThat(resolve(1, "[2001:db8::1]:443")).isEqualTo("2001:db8::1");
        assertThat(resolve(1, "::1")).isEqualTo("::1");
        assertThat(resolve(1, "::ffff:203.0.113.7")).isEqualTo("::ffff:203.0.113.7");
    }

    @Test
    @DisplayName("요청에서 읽는다 — 프록시가 없으면 헤더를 보지도 않는다")
    void fromRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(SOCKET);
        request.addHeader("X-Forwarded-For", "1.2.3.4");
        request.addHeader("X-Forwarded-For", "203.0.113.7");

        assertThat(ClientAddress.of(request, 0)).isEqualTo(SOCKET);
        assertThat(ClientAddress.of(request, 1)).isEqualTo("203.0.113.7");
        assertThat(ClientAddress.of(request, 2)).isEqualTo("1.2.3.4");
        assertThat(ClientAddress.of(request, 3)).isEqualTo(SOCKET);
        assertThat(ClientAddress.of(new MockHttpServletRequest(), 1)).isEqualTo("127.0.0.1");
    }

    @Test
    @DisplayName("쓰는 쪽은 필터가 정해 둔 값을 읽는다 — 필터를 거치지 않은 요청은 소켓의 주소다(헤더를 보지 않는다)")
    void resolvedOncePerRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(SOCKET);
        request.addHeader("X-Forwarded-For", "203.0.113.7");

        assertThat(ClientAddress.of(request)).isEqualTo(SOCKET);

        request.setAttribute(ClientAddress.ATTRIBUTE, "203.0.113.7");
        assertThat(ClientAddress.of(request)).isEqualTo("203.0.113.7");
        request.setAttribute(ClientAddress.ATTRIBUTE, 42);                       // 글자가 아닌 값은 쓰지 않는다
        assertThat(ClientAddress.of(request)).isEqualTo(SOCKET);
    }
}
