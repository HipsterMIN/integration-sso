package io.github.hipstermin.idem.gate.issuer.logout;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("로그아웃 토큰의 HTTP 송신 — 폼 본문으로 POST, 리다이렉트를 따라가지 않는다, 느린 RP 를 오래 기다리지 않는다")
class HttpLogoutTokenPosterTest {

    static final WireMockServer RP = new WireMockServer(WireMockConfiguration.options().dynamicPort());

    final HttpLogoutTokenPoster sut = new HttpLogoutTokenPoster(Duration.ofSeconds(2), Duration.ofMillis(600));

    @BeforeAll
    static void start() {
        RP.start();
    }

    @AfterAll
    static void stop() {
        RP.stop();
    }

    @BeforeEach
    void reset() {
        RP.resetAll();
    }

    static URI at(String path) {
        return URI.create("http://127.0.0.1:" + RP.port() + path);
    }

    @Test
    @DisplayName("POST application/x-www-form-urlencoded, 본문은 logout_token=… 하나다(명세 §2.5). RP 의 상태 코드를 그대로 돌려준다")
    void postsTheTokenAsAForm() throws Exception {
        RP.stubFor(post(urlEqualTo("/oidc/backchannel-logout?tenant=a")).willReturn(aResponse().withStatus(200)));
        RP.stubFor(post(urlEqualTo("/gone")).willReturn(aResponse().withStatus(404).withBody("no such endpoint")));

        assertThat(sut.post(at("/oidc/backchannel-logout?tenant=a"), "aaa.bbb-_.ccc")).isEqualTo(200);
        assertThat(sut.post(at("/gone"), "aaa.bbb.ccc")).isEqualTo(404);

        RP.verify(postRequestedFor(urlEqualTo("/oidc/backchannel-logout?tenant=a"))
                .withHeader("Content-Type", equalTo("application/x-www-form-urlencoded"))
                .withRequestBody(equalTo("logout_token=aaa.bbb-_.ccc")));
    }

    @Test
    @DisplayName("리다이렉트를 따라가지 않는다 — 302 를 그대로 돌려주고, 가리킨 곳은 부르지 않는다(검사하지 않은 주소로 토큰을 들고 가지 않는다)")
    void doesNotFollowRedirects() throws Exception {
        RP.stubFor(post(urlEqualTo("/moved")).willReturn(aResponse().withStatus(302).withHeader("Location", at("/elsewhere").toString())));
        RP.stubFor(post(urlEqualTo("/elsewhere")).willReturn(aResponse().withStatus(200)));

        assertThat(sut.post(at("/moved"), "t")).isEqualTo(302);

        RP.verify(0, anyRequestedFor(urlEqualTo("/elsewhere")));
        RP.verify(1, anyRequestedFor(anyUrl()));
    }

    @Test
    @DisplayName("답이 늦으면 제한 시간에서 끊는다(예외) — 보내는 쪽이 다음에 다시 한다")
    void slowRpTimesOut() {
        RP.stubFor(post(urlEqualTo("/slow")).willReturn(aResponse().withStatus(200).withFixedDelay(3_000)));

        long started = System.nanoTime();
        assertThatThrownBy(() -> sut.post(at("/slow"), "t")).isInstanceOf(IOException.class);

        assertThat((System.nanoTime() - started) / 1_000_000).isLessThan(2_500);
    }

    @Test
    @DisplayName("아무도 듣지 않는 주소면 예외다")
    void nobodyListening() throws Exception {
        int closed;
        try (ServerSocket socket = new ServerSocket(0)) {
            closed = socket.getLocalPort();
        }

        assertThatThrownBy(() -> sut.post(URI.create("http://127.0.0.1:" + closed + "/logout"), "t")).isInstanceOf(IOException.class);
    }

    /** 요청을 받으면 정해 둔 바이트를 쓰고, 그 뒤로는 연결을 쥔 채 아무것도 하지 않는 RP. 상대가 연결을 닫으면 안다. */
    static final class StubbornRp implements AutoCloseable {
        final ServerSocket server;
        final java.util.concurrent.CountDownLatch peerClosed = new java.util.concurrent.CountDownLatch(1);
        final java.util.concurrent.atomic.AtomicReference<String> request = new java.util.concurrent.atomic.AtomicReference<>("");
        private final Thread thread;

        /** @param trickle 그 뒤로 200ms 마다 한 바이트씩 영영 쓴다(머리를 끝내지 않는 RP). null 이면 쓰지 않는다 */
        StubbornRp(String firstBytes, String trickle) throws IOException {
            server = new ServerSocket(0, 10, java.net.InetAddress.getLoopbackAddress());
            thread = new Thread(() -> {
                try (java.net.Socket socket = server.accept()) {
                    java.io.InputStream in = socket.getInputStream();
                    java.io.OutputStream out = socket.getOutputStream();
                    StringBuilder seen = new StringBuilder();
                    while (seen.indexOf("\r\n\r\n") < 0) {                    // 머리 끝까지
                        int b = in.read();
                        if (b < 0) return;
                        seen.append((char) b);
                    }
                    java.util.regex.Matcher length = java.util.regex.Pattern.compile("(?i)content-length: (\\d+)").matcher(seen);
                    for (int left = length.find() ? Integer.parseInt(length.group(1)) : 0; left > 0; left--) {      // 본문 끝까지
                        int b = in.read();
                        if (b < 0) return;
                        seen.append((char) b);
                    }
                    request.set(seen.toString());
                    out.write(firstBytes.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                    out.flush();
                    if (trickle != null) {
                        socket.setSoTimeout(200);
                        for (int i = 0; ; i++) {
                            try {
                                if (in.read() < 0) break;
                            } catch (java.net.SocketTimeoutException quiet) {
                                out.write(trickle.charAt(i % trickle.length()));
                                out.flush();
                            }
                        }
                    } else {
                        while (in.read() >= 0) { }                             // 상대가 닫을 때까지 쥐고 있다
                    }
                } catch (IOException closed) {
                    // 상대가 연결을 끊었다(RST) — 닫힌 것이다
                } finally {
                    peerClosed.countDown();
                }
            }, "stubborn-rp");
            thread.setDaemon(true);
            thread.start();
        }

        URI uri() {
            return URI.create("http://127.0.0.1:" + server.getLocalPort() + "/logout");
        }

        @Override
        public void close() throws IOException {
            server.close();
            thread.interrupt();
        }
    }

    @Test
    @DisplayName("2.0 fix-11(4차 점검 M4): 본문을 끝내지 않는 RP 에 묶이지 않는다 — 머리를 받으면 상태 코드를 들고 돌아오고 연결을 닫는다. 종전에는 본문이 끝나기를 영영 기다렸다")
    void doesNotWaitForTheBody() throws Exception {
        String[] neverEnding = {
                "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 1000000\r\n\r\nonly the beginning",
                "HTTP/1.1 202 Accepted\r\nTransfer-Encoding: chunked\r\n\r\n5\r\nhello\r\n",
                "HTTP/1.1 500 Internal Server Error\r\nContent-Length: 999999\r\n\r\n"};
        int[] expected = {200, 202, 500};
        for (int i = 0; i < neverEnding.length; i++) {
            try (StubbornRp rp = new StubbornRp(neverEnding[i], null)) {
                long started = System.nanoTime();

                assertThat(sut.post(rp.uri(), "aaa.bbb.ccc")).isEqualTo(expected[i]);

                assertThat((System.nanoTime() - started) / 1_000_000).as("본문을 기다리지 않는다").isLessThan(1_500);
                assertThat(rp.peerClosed.await(3, java.util.concurrent.TimeUnit.SECONDS)).as("읽지 않은 본문과 함께 연결을 닫는다 — 쥐고 있지 않는다").isTrue();
                assertThat(rp.request.get()).startsWith("POST /logout HTTP/1.1").contains("logout_token=aaa.bbb.ccc");
            }
        }
    }

    @Test
    @DisplayName("2.0 fix-11: 머리를 한 바이트씩 흘리는 RP 도 제한 시간에서 끊는다 — 바이트가 올 때마다 시계가 다시 가지 않는다")
    void tricklingHeadersTimeOut() throws Exception {
        try (StubbornRp rp = new StubbornRp("HTTP/1.1 200 OK\r\nX-Slow: ", "a")) {
            long started = System.nanoTime();

            assertThatThrownBy(() -> sut.post(rp.uri(), "t")).isInstanceOf(IOException.class);

            assertThat((System.nanoTime() - started) / 1_000_000).as("응답 제한 시간(600ms) 언저리 — 보내기 전체의 기한(2.6초) 안").isLessThan(2_600);
            assertThat(rp.peerClosed.await(3, java.util.concurrent.TimeUnit.SECONDS)).as("연결을 닫는다").isTrue();
        }
    }
}
