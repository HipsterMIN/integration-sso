package io.github.hipstermin.idem.hub.oidc.logout;

import io.github.hipstermin.idem.common.error.PlatformErrorCode;
import io.github.hipstermin.idem.common.error.PlatformException;
import io.github.hipstermin.idem.common.internal.InternalSignatureFilter;
import io.github.hipstermin.idem.common.util.CorrelationIdHolder;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * gate → hub 내부 API: RP 가 시작한 로그아웃의 등록({@code docs/oidc-issuer-design.md} §4). 내부 서명({@code X-Internal-Sig})이 맞아야 답한다.
 *
 * <p>{@code POST /api/internal/v1/oidc/logout-requests} — {@code {clientId?, sid?, postLogoutRedirectUri?, state?}} →
 * {@code {logoutUrl}}(브라우저를 보낼 로그아웃 프런트의 주소). 올바르지 않으면 400 — 돌아갈 곳이 프로파일에 없을 때도 400 이다.
 */
@Slf4j
@RestController
@RequestMapping("/api/internal/v1/oidc")
@RequiredArgsConstructor
public class OidcLogoutInternalController {

    private final OidcLogoutService logouts;

    public record LogoutRequestBody(String clientId, String sid, String postLogoutRedirectUri, String state) {
    }

    public record LogoutRequestAnswer(String logoutUrl) {
    }

    @PostMapping("/logout-requests")
    public ResponseEntity<LogoutRequestAnswer> register(
            @RequestHeader(value = "X-Correlation-Id", required = false) String cid,
            HttpServletRequest request,
            @RequestBody LogoutRequestBody body) {
        if (cid != null) CorrelationIdHolder.set(cid);
        // 내부 서명은 필터가 본다(본문을 읽기 전에). 필터를 거치지 않은 요청은 받지 않는다
        if (!InternalSignatureFilter.verified(request)) {
            log.warn("[OidcLogout] 내부 서명을 확인하지 않은 요청을 거절했다: cid={}", cid);
            throw new PlatformException(PlatformErrorCode.IDP_SIGNATURE_MISMATCH, cid);
        }
        try {
            String logoutUrl = logouts.register(blankToNull(body.clientId()), blankToNull(body.sid()),
                    blankToNull(body.postLogoutRedirectUri()), body.state(), cid);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new LogoutRequestAnswer(logoutUrl));
        } catch (IllegalArgumentException e) {
            log.warn("[OidcLogout] 로그아웃 요청 거절(400): client={} cid={} — {}", body.clientId(), cid, e.getMessage());
            return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).build();
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
