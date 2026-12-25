package io.github.hipstermin.idem.hub.integration;

import io.github.hipstermin.idem.common.internal.InternalSignature;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.client.RestTemplate;

/**
 * gate 노릇 — 내부 서명(v2, 2.0 fix-12)을 단다. 서명은 <b>실제로 나가는</b> 메서드 · 경로 · 본문 위에 있어야 하므로 보내는 순간에 만든다.
 *
 * <p>테스트는 종전처럼 헤더만 만든다({@link #mark} — "이 비밀로 서명해 달라" 는 표시). 이 인터셉터가 표시를 떼고 서명 헤더 넷을 붙인다.
 * 테스트가 미리 적어 둔 서명 헤더는 덮어쓰지 않는다 — 틀린 서명 · 틀린 시각을 보내 볼 수 있다.
 */
final class GateSigner implements ClientHttpRequestInterceptor {

    /** "이 비밀로 서명해 달라" — 값이 비밀이다. 밖으로 나가지 않는다. */
    static final String MARK = "X-Test-Sign-As-Gate";

    static HttpHeaders mark(HttpHeaders headers, String secret) {
        headers.set(MARK, secret);
        return headers;
    }

    /** 인터셉터를 붙인다(이미 붙어 있으면 그대로) — 같은 RestTemplate 을 여러 테스트가 나눠 쓴다. */
    static <T extends RestTemplate> T attach(T rest) {
        List<ClientHttpRequestInterceptor> interceptors = rest.getInterceptors();
        if (interceptors.stream().noneMatch(GateSigner.class::isInstance)) interceptors.add(new GateSigner());
        return rest;
    }

    /** 서명 헤더 넷을 미리 만든다 — 같은 요청을 그대로 두 번 보내 볼 때. */
    static HttpHeaders signedFor(String secret, HttpMethod method, String pathAndQuery, String body) {
        HttpHeaders headers = new HttpHeaders();
        InternalSignature.headers(secret.getBytes(StandardCharsets.UTF_8), InternalSignature.GATE, InternalSignature.HUB, method.name(), pathAndQuery,
                body == null ? null : body.getBytes(StandardCharsets.UTF_8), Instant.now()).forEach(headers::set);
        return headers;
    }

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution) throws IOException {
        String secret = request.getHeaders().getFirst(MARK);
        if (secret != null) {
            request.getHeaders().remove(MARK);
            URI uri = request.getURI();
            String pathAndQuery = uri.getRawPath() + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
            Map<String, String> signature = InternalSignature.headers(secret.getBytes(StandardCharsets.UTF_8), InternalSignature.GATE, InternalSignature.HUB,
                    request.getMethod().name(), pathAndQuery, body, Instant.now());
            signature.forEach((name, value) -> {
                if (!request.getHeaders().containsHeader(name)) request.getHeaders().set(name, value);
            });
        }
        return execution.execute(request, body);
    }
}
