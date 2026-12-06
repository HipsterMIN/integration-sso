package io.github.hipstermin.idem.gate.issuer.logout;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * 실제 HTTP 로 보낸다(2.0 PR-2.0-2e-2).
 *
 * <p>리다이렉트를 따라가지 않는다 — 검사한 주소가 아닌 곳(내부 주소일 수 있다)으로 토큰을 들고 가지 않는다. 응답의 본문은 읽지 않는다.
 * 기관의 서버는 느릴 수 있다 — 제한 시간을 짧게 두고, 안 되면 보내는 쪽이 다음에 다시 한다.
 */
public class HttpLogoutTokenPoster implements LogoutTokenPoster {

    private final HttpClient http;
    private final Duration readTimeout;

    public HttpLogoutTokenPoster(Duration connectTimeout, Duration readTimeout) {
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        this.readTimeout = readTimeout;
    }

    @Override
    public int post(URI uri, String logoutToken) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(readTimeout)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("logout_token=" + URLEncoder.encode(logoutToken, StandardCharsets.UTF_8)))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }
}
