package io.github.hipstermin.idem.hub.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

/**
 * 등록된 주소와 거기에 붙이는 값. 받는 쪽이 읽는 값은 서블릿 컨테이너가 쿼리를 읽는 방식({@code +} 는 빈칸, {@code %XX} 는 풀기)으로 본다 —
 * 붙인 값이 받는 쪽에서 그대로 읽히는가가 이 테스트의 물음이다.
 */
@DisplayName("RegisteredUrl — 등록된 주소는 다시 인코딩하지 않고, 붙이는 값은 엄격히 인코딩한다")
class RegisteredUrlTest {

    /** 무슨 글자가 들었든 그대로 돌아가야 하는 값들 */
    static final List<String> OPAQUE = List.of("a+b", "a b", " 앞뒤 빈칸 ", "{\"n\":1}", "{n}", "한글/값?", "a&b=c#d", "100%", "a%2Bb", "%", "+",
            "AbC-_.~*'()!$,;:@", "YWJj+/8=", "줄\n바꿈\t탭", "\"따옴표\"<꺾쇠>", "😀");

    /** 받는 쪽(서블릿 컨테이너)이 읽는 값 — 없으면 null */
    static String received(String url, String name) {
        String query = URI.create(url).getRawQuery();
        if (query == null) return null;
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            String key = eq < 0 ? pair : pair.substring(0, eq);
            if (URLDecoder.decode(key, StandardCharsets.UTF_8).equals(name)) {
                return eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    private static Map<String, String> one(String name, String value) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put(name, value);
        return m;
    }

    @Test
    @DisplayName("붙인 값은 받는 쪽에서 그대로 읽힌다 — 더하기 · 빈칸 · 중괄호 · 한글 · & = # % · 줄바꿈. 결과는 언제나 쓸 수 있는 주소다")
    void valuesComeBackAsGiven() {
        for (String value : OPAQUE) {
            String url = RegisteredUrl.withQuery("https://agency.example.org/cb", one("state", value));
            assertThat(received(url, "state")).as(url).isEqualTo(value);
            assertThat(url).as("인코딩한 값에는 영숫자와 -._~% 만 남는다").matches("https://agency\\.example\\.org/cb\\?state=[A-Za-z0-9\\-._~%]*");
        }
    }

    @Test
    @DisplayName("더하기는 %2B, 빈칸은 %20 이다 — 더하기를 그대로 두면 받는 쪽이 빈칸으로 읽는다")
    void plusAndSpace() {
        assertThat(RegisteredUrl.encode("a+b c")).isEqualTo("a%2Bb%20c");
        assertThat(RegisteredUrl.encode("AbC019-._~")).isEqualTo("AbC019-._~");
        assertThat(RegisteredUrl.encode("{\"n\":1}")).isEqualTo("%7B%22n%22%3A1%7D");
        assertThat(RegisteredUrl.encode("")).isEmpty();
    }

    @Test
    @DisplayName("이미 있는 쿼리 뒤, 조각(#) 앞에 붙인다. 순서대로 붙이고 null 값은 건너뛴다")
    void appendsAfterQueryBeforeFragment() {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("ticketId", "t-1");
        params.put("skipped", null);
        params.put("state", "s t");

        assertThat(RegisteredUrl.withQuery("https://a.example/cb", params)).isEqualTo("https://a.example/cb?ticketId=t-1&state=s%20t");
        assertThat(RegisteredUrl.withQuery("https://a.example/cb?x=1", params)).isEqualTo("https://a.example/cb?x=1&ticketId=t-1&state=s%20t");
        assertThat(RegisteredUrl.withQuery("https://a.example/cb#frag", params)).isEqualTo("https://a.example/cb?ticketId=t-1&state=s%20t#frag");
        assertThat(RegisteredUrl.withQuery("https://a.example/cb?x=1#frag", params)).isEqualTo("https://a.example/cb?x=1&ticketId=t-1&state=s%20t#frag");
        assertThat(RegisteredUrl.withQuery("https://a.example/cb?", params)).isEqualTo("https://a.example/cb?ticketId=t-1&state=s%20t");
        assertThat(RegisteredUrl.withQuery("https://a.example/cb?x=1&", params)).isEqualTo("https://a.example/cb?x=1&ticketId=t-1&state=s%20t");
        assertThat(RegisteredUrl.withQuery("https://a.example:8443/cb/", params)).isEqualTo("https://a.example:8443/cb/?ticketId=t-1&state=s%20t");
        assertThat(RegisteredUrl.withQuery("/api/v1/internal/x", params)).isEqualTo("/api/v1/internal/x?ticketId=t-1&state=s%20t");
        assertThat(RegisteredUrl.withQuery("https://a.example/cb?x=1", Map.of())).isEqualTo("https://a.example/cb?x=1");
        assertThat(RegisteredUrl.withQuery("https://a.example/cb", one("only", null))).isEqualTo("https://a.example/cb");
    }

    @Test
    @DisplayName("등록된 주소는 글자 하나 바꾸지 않는다 — 이미 인코딩된 %2F 가 %252F 가 되지 않고, 쿼리의 순서 · 더하기 · 값 없는 이름도 그대로다")
    void registeredAddressIsKeptAsIs() {
        for (String registered : List.of(
                "https://a.example/cb?next=%2Fhome%3Fa%3D1",
                "https://a.example/cb?key=abc%3D%3D&next=%2Fa",
                "https://a.example/cb?b=2&a=1&b=3",
                "https://a.example/cb?x=a+b",
                "https://a.example/cb?flag",
                "https://a.example/cb?x=",
                "https://a.example/p%20q/cb;v=1",
                "https://user:pw@a.example:8443/cb",
                "http://127.0.0.1:9922/rp/cb",
                "http://[::1]:8080/cb")) {
            assertThat(RegisteredUrl.toUri(registered)).as(registered).hasToString(registered);
            assertThat(RegisteredUrl.withQuery(registered, one("ticketId", "t"))).as(registered).startsWith(registered).endsWith("ticketId=t");
        }
    }

    @Test
    @DisplayName("주소에 쓸 수 없는 글자가 있을 때만 인코딩한다 — 빈칸 · 한글 · 중괄호 · 짝 없는 %. 줄바꿈은 주소에 남지 않는다")
    void encodesOnlyWhatCannotBeUsed() {
        assertThat(RegisteredUrl.toUri("https://a.example/c b?x=한")).hasToString("https://a.example/c%20b?x=%ED%95%9C");
        assertThat(RegisteredUrl.toUri("https://a.example/cb?x={y}")).hasToString("https://a.example/cb?x=%7By%7D");
        assertThat(RegisteredUrl.toUri("https://a.example/cb?x=100%")).hasToString("https://a.example/cb?x=100%25");
        assertThat(RegisteredUrl.withQuery("https://a.example/cb?x={y}", one("state", "{z}"))).isEqualTo("https://a.example/cb?x=%7By%7D&state=%7Bz%7D");

        String withNewline = RegisteredUrl.withQuery("https://a.example/cb/\r\nSet-Cookie: x=1", one("state", "s"));
        assertThat(withNewline).doesNotContain("\r").doesNotContain("\n").doesNotContain(" ");
        assertThat(URI.create(withNewline).getHost()).isEqualTo("a.example");
    }

    @Test
    @DisplayName("주소로 읽히지 않는 값은 예외다 — 조용히 다른 주소가 되지 않는다")
    void unparsableIsAnError() {
        assertThatThrownBy(() -> RegisteredUrl.toUri("http://")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("RestTemplate 에 URI 로 넘기면 등록된 주소 그대로 나간다. 문자열로 넘기면 URI 템플릿이 되어 %XX 가 한 번 더 인코딩된다(이 도우미를 둔 까닭)")
    void restTemplateTreatsStringsAsTemplates() {
        String registered = "https://agency.example.org/hook?key=abc%3D%3D&next=%2Fa";
        RestTemplate rest = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.bindTo(rest).build();

        server.expect(requestTo(registered)).andRespond(withSuccess());
        rest.exchange(RegisteredUrl.toUri(registered), HttpMethod.POST, null, String.class);
        server.verify();

        server.reset();
        server.expect(requestTo("https://agency.example.org/hook?key=abc%253D%253D&next=%252Fa")).andRespond(withSuccess());
        rest.exchange(registered, HttpMethod.POST, null, String.class);
        server.verify();
    }
}
