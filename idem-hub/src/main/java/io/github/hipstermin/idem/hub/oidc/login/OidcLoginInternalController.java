package io.github.hipstermin.idem.hub.oidc.login;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.hipstermin.idem.common.error.PlatformErrorCode;
import io.github.hipstermin.idem.common.error.PlatformException;
import io.github.hipstermin.idem.common.util.CorrelationIdHolder;
import io.github.hipstermin.idem.hub.broker.InternalSigVerifier;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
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
 * gate → hub 내부 API: 표준 OIDC 로그인의 위임({@code docs/oidc-issuer-design.md} §4). 전부 내부 서명({@code X-Internal-Sig})이 맞아야 답한다.
 *
 * <ul>
 *   <li>{@code POST /api/internal/v1/oidc/login-requests} — 로그인 요청 등록 → 브라우저를 보낼 로그인 프런트의 주소</li>
 *   <li>{@code POST /api/internal/v1/oidc/login-results} — 1회용 코드 → 로그인 결과(성공이든 거절이든). 한 번만. 모르는 코드는 404</li>
 *   <li>{@code POST /api/internal/v1/oidc/access} — refresh · userinfo 때의 재판정. 거부도 200 이다({@code allowed=false})</li>
 * </ul>
 */
@Slf4j
@RestController
@RequestMapping("/api/internal/v1/oidc")
@RequiredArgsConstructor
public class OidcLoginInternalController {

    private final InternalSigVerifier internalSigVerifier;
    private final OidcLoginService logins;

    /** @param prompt 인가 요청의 {@code prompt}(없으면 빈 목록) · {@code maxAge} 초(없으면 null) · {@code acrValues} 선호 순 */
    public record LoginRequestBody(@NotBlank String tx, @NotBlank String clientId, List<String> prompt, Long maxAge, List<String> acrValues) {
    }

    public record LoginRequestAnswer(String loginUrl) {
    }

    public record LoginResultBody(@NotBlank String tx, @NotBlank String code) {
    }

    /** 성공이면 {@code login}, 거절이면 {@code error}(+ {@code errorDescription}) — 둘 가운데 하나만 있다. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record LoginResultAnswer(OidcLoginOutcome.Login login, String error, String errorDescription) {
    }

    public record AccessBody(@NotBlank String clientId, @NotBlank String userId, @NotBlank String sid, boolean touch) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AccessAnswer(boolean allowed, String denyCode, Boolean temporary, Map<String, Object> claims) {
    }

    @PostMapping("/login-requests")
    public ResponseEntity<LoginRequestAnswer> register(
            @RequestHeader(value = "X-Internal-Sig", required = false) String internalSig,
            @RequestHeader(value = "X-Internal-Caller", required = false) String caller,
            @RequestHeader(value = "X-Correlation-Id", required = false) String cid,
            @Valid @RequestBody LoginRequestBody body) {
        verify(internalSig, caller, cid);
        try {
            String loginUrl = logins.register(body.tx(), body.clientId(), body.prompt(), body.maxAge(), body.acrValues(), cid);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new LoginRequestAnswer(loginUrl));
        } catch (IllegalArgumentException e) {
            log.warn("[OidcLogin] 로그인 요청 거절(400): client={} cid={} — {}", body.clientId(), cid, e.getMessage());
            return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).build();
        } catch (NoSuchElementException e) {
            return ResponseEntity.notFound().cacheControl(CacheControl.noStore()).build();
        }
    }

    @PostMapping("/login-results")
    public ResponseEntity<LoginResultAnswer> result(
            @RequestHeader(value = "X-Internal-Sig", required = false) String internalSig,
            @RequestHeader(value = "X-Internal-Caller", required = false) String caller,
            @RequestHeader(value = "X-Correlation-Id", required = false) String cid,
            @Valid @RequestBody LoginResultBody body) {
        verify(internalSig, caller, cid);
        return logins.exchange(body.tx(), body.code())
                .map(o -> ResponseEntity.ok().cacheControl(CacheControl.noStore())
                        .body(new LoginResultAnswer(o.login(), o.error(), o.errorDescription())))
                .orElseGet(() -> ResponseEntity.notFound().cacheControl(CacheControl.noStore()).build());
    }

    @PostMapping("/access")
    public ResponseEntity<AccessAnswer> access(
            @RequestHeader(value = "X-Internal-Sig", required = false) String internalSig,
            @RequestHeader(value = "X-Internal-Caller", required = false) String caller,
            @RequestHeader(value = "X-Correlation-Id", required = false) String cid,
            @Valid @RequestBody AccessBody body) {
        verify(internalSig, caller, cid);
        OidcLoginService.Recheck r = logins.recheck(body.clientId(), body.userId(), body.sid(), body.touch(), cid);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new AccessAnswer(r.allowed(), r.denyCode(), r.allowed() ? null : r.temporary(), r.allowed() ? r.claims() : null));
    }

    private void verify(String internalSig, String caller, String cid) {
        if (cid != null) CorrelationIdHolder.set(cid);
        if (!internalSigVerifier.verify(internalSig, cid)) {
            log.warn("[OidcLogin] X-Internal-Sig 검증 실패: caller={} cid={}", caller, cid);
            throw new PlatformException(PlatformErrorCode.IDP_SIGNATURE_MISMATCH, cid);
        }
    }
}
