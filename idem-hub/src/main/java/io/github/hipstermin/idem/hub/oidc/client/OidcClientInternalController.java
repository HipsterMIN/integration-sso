package io.github.hipstermin.idem.hub.oidc.client;

import io.github.hipstermin.idem.common.error.PlatformErrorCode;
import io.github.hipstermin.idem.common.error.PlatformException;
import io.github.hipstermin.idem.common.util.CorrelationIdHolder;
import io.github.hipstermin.idem.hub.broker.InternalSigVerifier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * gate → hub 내부 API: 발급 엔진이 client 를 묻는다({@code docs/oidc-issuer-design.md} §4).
 *
 * <p>{@code GET /api/internal/v1/oidc/clients/{clientId}} — 내부 서명({@code X-Internal-Sig})이 맞아야 답한다.
 * 모르는 client(없는 서비스 · 표준 OIDC 가 아닌 서비스)는 404 다. gate 는 404 만 "없는 client" 로 읽고,
 * 그 밖의 실패(서명 · 장애)는 "hub 에 닿지 않음" 으로 읽어 닫힌 쪽으로 실패한다.
 */
@Slf4j
@RestController
@RequestMapping("/api/internal/v1/oidc/clients")
@RequiredArgsConstructor
public class OidcClientInternalController {

    private final InternalSigVerifier internalSigVerifier;
    private final OidcClientDirectory directory;

    @GetMapping("/{clientId}")
    public ResponseEntity<OidcClientView> client(
            @PathVariable String clientId,
            @RequestHeader(value = "X-Internal-Sig", required = false) String internalSig,
            @RequestHeader(value = "X-Internal-Caller", required = false) String caller,
            @RequestHeader(value = "X-Correlation-Id", required = false) String cid) {
        if (cid != null) CorrelationIdHolder.set(cid);
        if (!internalSigVerifier.verify(internalSig, cid)) {
            log.warn("[OidcClient] X-Internal-Sig 검증 실패: caller={} cid={}", caller, cid);
            throw new PlatformException(PlatformErrorCode.IDP_SIGNATURE_MISMATCH, cid);
        }
        return directory.find(clientId)
                .map(view -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(view))
                .orElseGet(() -> ResponseEntity.notFound().cacheControl(CacheControl.noStore()).build());
    }
}
