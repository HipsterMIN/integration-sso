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
}
