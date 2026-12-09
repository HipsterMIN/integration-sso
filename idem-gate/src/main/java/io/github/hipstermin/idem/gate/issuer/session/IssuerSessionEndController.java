package io.github.hipstermin.idem.gate.issuer.session;

import io.github.hipstermin.idem.gate.api.InternalSigVerifier;
import io.github.hipstermin.idem.gate.issuer.logout.BackchannelLogoutSender;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * hub 가 "이 세션이 끝났다" 를 알려 오는 곳(2.0 PR-2.0-2e-1, {@code docs/oidc-issuer-design.md} §3.5).
 *
 * <p>그 {@code sid} 로 나간 코드 · 액세스 토큰 · refresh 토큰을 전부 폐기한다. 몇 번을 불러도 같다(hub 는 실패하면 다시 부른다).
 * 폐기하지 않아도 토큰은 다음 재판정(refresh · userinfo)에서 끝난다 — 세션이 없기 때문이다. 여기서 폐기하는 것은 그 전에도,
 * hub 에 묻지 않는 introspect 에서도 끝나게 하려는 것이다. 같은 트랜잭션에서 그 세션으로 토큰을 받아 간 RP 에 알릴 줄을 만들고
 * (Back-Channel Logout, 2e-2), 보내는 쪽을 깨운다 — 이 요청은 RP 를 기다리지 않는다.
 *
 * <p>Keycloak 세션을 끊는 종전 API({@code POST /api/v1/internal/session/logout})와는 다른 길이다 — 그쪽의 {@code sid} 는 Keycloak 의
 * 세션 id 다. 종전 API 는 Keycloak 과 함께 없어졌다(2h-2).
 */
@RestController
@ConditionalOnProperty(name = "idem.gate.issuer.enabled", havingValue = "true")
public class IssuerSessionEndController {

    public static final String PATH = "/api/v1/internal/oidc/session-end";

    private static final Logger log = LoggerFactory.getLogger(IssuerSessionEndController.class);
    /** hub 세션의 sid(무작위 24바이트의 base64url = 32자). 저장소의 조건에 들어가는 값이다 — 꼴이 다른 것은 받지 않는다 */
    private static final Pattern SID = Pattern.compile("^[A-Za-z0-9_-]{16,128}$");
    /** 로그에 찍는 까닭의 꼴 — hub 의 상수나 사건 이름이다. 내부 서명은 본문을 묶지 않으므로 받은 글자를 그대로 찍지 않는다 */
    private static final Pattern REASON = Pattern.compile("^[A-Za-z0-9_.:-]{1,64}$");

    private final InternalSigVerifier internalSigVerifier;
    private final IssuerSessionEnd sessionEnd;
    private final BackchannelLogoutSender logoutSender;

    public IssuerSessionEndController(InternalSigVerifier internalSigVerifier, IssuerSessionEnd sessionEnd, BackchannelLogoutSender logoutSender) {
        this.internalSigVerifier = internalSigVerifier;
        this.sessionEnd = sessionEnd;
        this.logoutSender = logoutSender;
    }

    @PostMapping(PATH)
    public ResponseEntity<Map<String, Object>> sessionEnded(
            @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId,
            @RequestHeader(value = "X-Internal-Sig", required = false) String internalSig,
            @RequestBody(required = false) Map<String, Object> body) {
        if (correlationId == null || !internalSigVerifier.verify(internalSig, correlationId)) {
            log.warn("[issuer-session] 내부 서명이 맞지 않는 세션 종료 통지를 거절했다 (cid={})", correlationId);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).cacheControl(CacheControl.noStore()).build();
        }
        Object sid = body == null ? null : body.get("sid");
        if (!(sid instanceof String s) || !SID.matcher(s).matches()) {
            return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).build();
        }
        String reason = loggable(body.get("reason"));
        IssuerSessionEnd.Result ended = sessionEnd.end(s, "-".equals(reason) ? null : reason);
        if (ended.queued() > 0) logoutSender.wake();
        // sid 는 찍지 않는다 — 토큰에 실려 나가는 값이다
        log.info("[issuer-session] 세션 종료 — 인가 상태 {}건 폐기, RP 에 알릴 것 {}건 (reason={}, cid={})", ended.revoked(), ended.queued(),
                reason, correlationId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("revoked", ended.revoked()));
    }

    /** 꼴이 맞는 까닭만 그대로, 나머지(없음 · 글자가 아님 · 줄바꿈이나 공백이 든 것 · 긴 것)는 "-" */
    static String loggable(Object reason) {
        return reason instanceof String r && REASON.matcher(r).matches() ? r : "-";
    }
}
