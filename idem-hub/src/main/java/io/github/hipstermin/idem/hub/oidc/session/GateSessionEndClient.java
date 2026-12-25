package io.github.hipstermin.idem.hub.oidc.session;

import io.github.hipstermin.idem.common.internal.InternalSignature;
import io.github.hipstermin.idem.common.json.JsonMappers;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;

/**
 * gate 의 발급 엔진에 "이 세션이 끝났다" 를 알린다(2.0 PR-2.0-2e-1) — {@code POST {gate}/api/v1/internal/oidc/session-end}.
 * gate 는 그 {@code sid} 로 나간 코드 · 토큰을 폐기한다. 몇 번을 알려도 같다.
 *
 * <p>Keycloak 세션을 끊는 종전 호출({@code IdpSessionRevoker} — {@code …/internal/session/logout})과는 다른 길이다. 그쪽의 {@code sid} 는
 * Keycloak 의 세션 id 이고 여기의 것은 hub 세션의 것이다. 종전 호출은 Keycloak 과 함께 없어졌다(2h-2).
 */
@Component
public class GateSessionEndClient {

    static final String PATH = "/api/v1/internal/oidc/session-end";

    /** @param error 실패의 까닭(로그 · 큐에 남는다). 성공이면 null */
    public record Result(boolean success, String error) {
        static Result ok() { return new Result(true, null); }

        static Result fail(String error) { return new Result(false, error); }
    }

    /** 본문은 여기서 바이트로 만든다 — 서명이 그 바이트의 해시를 묶는다 */
    private static final tools.jackson.databind.json.JsonMapper JSON = JsonMappers.httpClient();

    private final RestTemplate restTemplate;

    @Value("${idem.hub.gate.base-url:http://localhost:8081}")
    private String gateBaseUrl = "http://localhost:8081";

    @Value("${idem.hub.gate.internal-sig-secret:}")
    private String internalSigSecret = "";

    public GateSessionEndClient(RestTemplate restTemplate) {
        this.restTemplate = restTemplate;
    }

    public Result notifyEnded(String sid, String reason) {
        if (internalSigSecret == null || internalSigSecret.isBlank()) {
            return Result.fail("내부 서명 비밀(IDEM_HUB_INTERNAL_SIG_SECRET)이 비어 있다");
        }
        try {
            // 상관관계 ID 는 추적에만 쓴다 — 서명(2.0 fix-12)은 요청 그 자체를 묶는다: 받는 쪽(gate) · 메서드 · 경로 · 시각 · 1회용 값 · 본문의 해시
            Map<String, String> body = new LinkedHashMap<>();
            body.put("sid", sid);
            body.put("reason", reason);
            byte[] payload = JSON.writeValueAsBytes(body);                    // 서명한 바이트 그대로 보낸다
            URI target = URI.create(gateBaseUrl + PATH);
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("X-Correlation-Id", UUID.randomUUID().toString());
            InternalSignature.headers(internalSigSecret.getBytes(StandardCharsets.UTF_8), InternalSignature.HUB, InternalSignature.GATE, "POST",
                    target.getRawPath(), payload, Instant.now()).forEach(headers::set);
            ResponseEntity<Void> response = restTemplate.exchange(target, HttpMethod.POST, new HttpEntity<>(payload, headers), Void.class);
            return response.getStatusCode().is2xxSuccessful() ? Result.ok() : Result.fail("gate 응답 " + response.getStatusCode().value());
        } catch (HttpStatusCodeException e) {
            return Result.fail("gate 응답 " + e.getStatusCode().value());
        } catch (RuntimeException e) {
            return Result.fail(e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }
}
