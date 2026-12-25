package io.github.hipstermin.idem.hub.broker;

import io.github.hipstermin.idem.common.util.CorrelationIdHolder;
import java.net.URI;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * ido — OIDC 브로커 Authorization URL 발급 컨트롤러 (문서 §6)
 *
 * <p>React SPA(onepass-fe)가 간편인증 버튼 클릭 시 이 엔드포인트를 호출.
 * 직접 브로커(플러그인 어댑터 · 비표준) 인증 수단만 처리한다 — 표준 OIDC 사업자의 Keycloak 중계는 2.0 에서 없어졌다.
 *
 * <p>엔드포인트:
 * <ul>
 *   <li>GET /api/v1/broker/{provider}/authorize  — provider = kakao | naver 등</li>
 * </ul>
 * (종전 카카오 전용 별칭 {@code /kakao/authorize} 는 S5b 에서 제거 — 같은 경로가 {@code {provider}} 매핑으로 처리된다)
 *
 * <p>프론트엔드 호출 예시:
 * <pre>
 *   로그인 프런트가 연다: /api/v1/broker/{name}/authorize?returnUrl={hub}/api/v1/handoff/login/continue?req=…
 * </pre>
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/broker")
@RequiredArgsConstructor
public class BrokerController {

    private final BrokerService brokerService;
    private final BrokerReturn brokerReturn;

    /**
     * OIDC 브로커 로그인 시작 — provider 동적 라우팅
     *
     * <p>React에서 window.location.href 로 호출 시 302 리다이렉트.
     * 인증 수단의 경로(플러그인 어댑터 · 비표준)는 BrokerService 가 고른다.
     *
     * @param provider       인증 수단 식별자 (kakao / naver 등)
     * @param returnUrl      인증을 마치고 돌아올 곳 — hub 로그인 프런트의 주소만 받는다({@link BrokerReturn}). 없으면 hub 의 안내 화면
     * @param requestedLevel 요청 인증 수준 (기본 L1)
     * @param correlationId  흐름 추적 ID (optional, 없으면 자동 생성)
     */
    @GetMapping("/{provider}/authorize")
    public ResponseEntity<Void> authorize(
            @PathVariable String provider,
            @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId,
            @RequestParam(required = false) String returnUrl,
            @RequestParam(defaultValue = "L1") String requestedLevel) {

        String cid = (correlationId != null && !correlationId.isBlank())
                ? correlationId : CorrelationIdHolder.get();
        CorrelationIdHolder.set(cid);

        HttpHeaders headers = new HttpHeaders();
        // 받는 returnUrl 은 hub 로그인 프런트의 주소뿐이다(2.0 fix-16 — 4차 점검 M9). 그 밖의 주소로는 시작하지 않는다 —
        // 종전에는 대조 없이 사업자를 거쳐 Location 에 닿았다(인증 뒤의 오픈 리다이렉트). 받지 않는 값은 로그에도 싣지 않는다
        if (brokerReturn.refuses(returnUrl)) {
            log.warn("[BrokerController] 받지 않는 returnUrl 로 시작한 요청을 거절했다: provider={} correlationId={}", provider, cid);
            headers.setLocation(URI.create(brokerReturn.failureUrl(BrokerReturn.CODE_RETURN_URL, cid)));
            return ResponseEntity.status(HttpStatus.FOUND).headers(headers).build();
        }
        log.info("[BrokerController] 인증 시작: provider={} correlationId={} returnUrl={}",
                provider, cid, returnUrl);

        String authUrl = brokerService.buildAuthorizationUrl(provider, cid, returnUrl, requestedLevel);

        headers.setLocation(URI.create(authUrl));
        return ResponseEntity.status(HttpStatus.FOUND).headers(headers).build();
    }
}
