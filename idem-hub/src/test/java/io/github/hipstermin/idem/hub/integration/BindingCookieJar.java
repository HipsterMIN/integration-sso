package io.github.hipstermin.idem.hub.integration;

import java.io.IOException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.client.RestTemplate;

/**
 * 로그인 프런트의 묶음 쿠키({@code idemLoginBind} — 2.0 fix-8)만 기억하는 브라우저 흉내. 테스트의 {@link RestTemplate} 에 단다.
 *
 * <p>로그인 프런트의 요청은 그것을 시작한 브라우저에 묶인다 — 진입에서 받은 쿠키를 뒤 걸음에 싣지 않으면 410 이다.
 * 통합 테스트의 클라이언트는 쿠키를 기억하지 않으므로(세션 쿠키는 테스트가 직접 꺼내 싣는다) 이 쿠키 하나만 대신 들고 다닌다.
 */
final class BindingCookieJar implements ClientHttpRequestInterceptor {

    private static final String NAME = "idemLoginBind";
    private volatile String cookie;

    RestTemplate attach(RestTemplate template) {
        template.getInterceptors().add(this);
        return template;
    }

    /** 쿠키를 버린다 — 다른 브라우저가 된다. */
    void forget() {
        cookie = null;
    }

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution) throws IOException {
        String mine = cookie;
        if (mine != null) {
            String existing = request.getHeaders().getFirst(HttpHeaders.COOKIE);
            if (existing == null) {
                request.getHeaders().set(HttpHeaders.COOKIE, mine);
            } else if (!existing.contains(NAME + "=")) {
                request.getHeaders().set(HttpHeaders.COOKIE, existing + "; " + mine);
            }
        }
        ClientHttpResponse response = execution.execute(request, body);
        for (String set : response.getHeaders().getOrEmpty(HttpHeaders.SET_COOKIE)) {
            String pair = set.contains(";") ? set.substring(0, set.indexOf(';')) : set;
            if (pair.startsWith(NAME + "=") || pair.startsWith("__Host-" + NAME + "=")) cookie = pair;
        }
        return response;
    }
}
