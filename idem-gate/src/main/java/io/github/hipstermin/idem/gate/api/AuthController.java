package io.github.hipstermin.idem.gate.api;

import io.github.hipstermin.idem.common.domain.AuthResult;
import io.github.hipstermin.idem.common.domain.IdOAuthInput;
import io.github.hipstermin.idem.common.error.PlatformErrorCode;
import io.github.hipstermin.idem.common.error.PlatformException;
import io.github.hipstermin.idem.common.internal.InternalSignatureFilter;
import io.github.hipstermin.idem.common.util.CorrelationIdHolder;
import io.github.hipstermin.idem.gate.api.dto.IdOAuthInputRequest;
import io.github.hipstermin.idem.gate.application.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * Q-Sign 인증 API
 * 설계서 17.1 / 9.7절 참조
 *
 * <p>2.0 PR-2.0-2b: {@code POST /api/v1/auth/oidc} 를 지웠다. 내부 서명도 ID 토큰 서명 검증도 없이 "인증 성공" 기록을 만들던,
 * 부르는 곳이 없는 경로였다({@code GateExistingPathsGuardTest} 가 되살아나지 않게 지킨다).
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService          authService;

    /**
     * GAP-QS-04: IdO → Q-Sign 비OIDC/반표준 인증 정규화 입력
     * POST /api/v1/auth/broker-input
     * 설계서 11.7절 — 내부 전용 (mTLS 보호 구간)
     *
     * <p>내부 서명은 필터가 본다({@code InternalSignatureFilter} — 2.0 fix-12). 필터를 거치지 않은 요청은 받지 않는다.
     */
    @PostMapping("/broker-input")
    public ResponseEntity<AuthResult> authenticateFromBroker(
            @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId,
            @RequestHeader(value = "X-Internal-Sig", required = true) String internalSig,
            HttpServletRequest servletRequest,
            @Valid @RequestBody IdOAuthInputRequest request) {

        String cid = correlationId != null ? correlationId : CorrelationIdHolder.generate();
        CorrelationIdHolder.set(cid);

        // 내부 서명(받는 쪽 · 메서드 · 경로 · 시각 · 1회용 값 · 본문의 해시)은 필터가 확인했다 — 그 표시가 없는 요청은 거절한다
        if (!InternalSignatureFilter.verified(servletRequest)) {
            log.warn("[AuthController] 내부 서명을 확인하지 않은 요청을 거절했다: correlationId={}", cid);
            throw new PlatformException(PlatformErrorCode.IDP_SIGNATURE_MISMATCH, cid);
        }

        IdOAuthInput input = IdOAuthInput.builder()
                .correlationId(cid)
                .providerCode(request.getProviderCode())
                .providerTxId(request.getProviderTxId())
                .requestedAuthLevel(AuthResult.AuthLevel.valueOf(request.getRequestedAuthLevel()))
                .identifierHash(request.getIdentifierHash())
                .providerVerified(request.isProviderVerified())
                .claims(request.getClaims())
                .internalSignature(internalSig)
                .createdAt(Instant.now())
                .build();

        AuthResult result = authService.issueFromIdOAuthInput(input);
        return ResponseEntity.ok(result);
    }

    /**
     * AuthResult 조회
     * GET /api/v1/auth/{authResultId}
     */
    @GetMapping("/{authResultId}")
    public ResponseEntity<AuthResult> getAuthResult(
            @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId,
            @PathVariable String authResultId) {

        String cid = correlationId != null ? correlationId : CorrelationIdHolder.generate();
        AuthResult result = authService.findById(authResultId, cid);
        return ResponseEntity.ok(result);
    }
}
