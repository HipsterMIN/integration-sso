package io.github.hipstermin.idem.gate.issuer.logout;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 실제 HTTP 로 보낸다(2.0 PR-2.0-2e-2).
 *
 * <p>리다이렉트를 따라가지 않는다 — 검사한 주소가 아닌 곳(내부 주소일 수 있다)으로 토큰을 들고 가지 않는다.
 * 기관의 서버는 느릴 수 있다 — 제한 시간을 짧게 두고, 안 되면 보내는 쪽이 다음에 다시 한다.
 *
 * <p><b>응답의 본문을 기다리지 않는다</b>(2.0 fix-11 — 4차 점검 M4). 필요한 것은 상태 코드뿐이다. JDK 클라이언트의 요청 제한 시간은 응답의
 * 머리까지만 잰다 — 본문을 끝까지 읽는 처리기(종전의 {@code discarding()})는 본문을 끝내지 않는 RP 에 영영 묶였고, 보내는 스레드는 하나라
 * 그 RP 하나가 모든 RP 의 통지를 멈췄다. 머리를 받으면 상태 코드를 들고 돌아오고 연결을 닫는다. 그리고 <b>보내기 전체에 기한</b>이 있다
 * (연결 제한 시간 + 응답 제한 시간) — 무엇이 늦든 그 뒤에는 돌아온다.
 */
public class HttpLogoutTokenPoster implements LogoutTokenPoster {

    private final HttpClient http;
    private final Duration readTimeout;
    private final Duration total;

    public HttpLogoutTokenPoster(Duration connectTimeout, Duration readTimeout) {
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        this.readTimeout = readTimeout;
        this.total = connectTimeout.plus(readTimeout);
    }

    @Override
    public int post(URI uri, String logoutToken) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(readTimeout)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("logout_token=" + URLEncoder.encode(logoutToken, StandardCharsets.UTF_8)))
                .build();
        // 본문은 스트림으로 받는다 — 머리가 오면 응답이 돌아오고, 스트림을 닫으면 읽지 않은 본문과 함께 연결이 닫힌다
        CompletableFuture<HttpResponse<InputStream>> pending = http.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream());
        try {
            HttpResponse<InputStream> response = pending.get(total.toMillis(), TimeUnit.MILLISECONDS);
            closeQuietly(response);
            return response.statusCode();
        } catch (TimeoutException e) {
            abandon(pending);
            throw new HttpTimeoutException("RP 가 " + total.toMillis() + "ms 안에 답하지 않았다");
        } catch (InterruptedException e) {
            abandon(pending);
            throw e;
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException io) throw io;
            if (cause instanceof RuntimeException runtime) throw runtime;
            throw new IOException(cause);
        }
    }

    /** 기다리기를 그만둔다 — 교환을 끊고, 그 사이에 응답이 와 있었다면 그 연결도 닫는다. */
    private static void abandon(CompletableFuture<HttpResponse<InputStream>> pending) {
        pending.cancel(true);
        pending.thenAccept(HttpLogoutTokenPoster::closeQuietly);
    }

    private static void closeQuietly(HttpResponse<InputStream> response) {
        try {
            response.body().close();
        } catch (IOException | RuntimeException ignored) {
            // 닫다가 난 오류는 결과가 아니다 — 상태 코드는 이미 받았다
        }
    }
}
