package io.github.hipstermin.idem.hub.login;

import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import io.github.hipstermin.idem.common.event.AuditLogEvent;
import io.github.hipstermin.idem.common.util.CorrelationIdHolder;
import io.github.hipstermin.idem.hub.admin.auth.AdminAuthFilter;
import io.github.hipstermin.idem.hub.audit.AuditLogPublisher;
import io.github.hipstermin.idem.hub.domain.AgencyMeta;
import io.github.hipstermin.idem.hub.fe.session.FeSession;
import io.github.hipstermin.idem.hub.fe.session.FeSessionCookie;
import io.github.hipstermin.idem.hub.fe.session.FeSessionService;
import io.github.hipstermin.idem.hub.infrastructure.AgencyMetaRepository;
import io.github.hipstermin.idem.hub.metrics.SloMetrics;
import io.github.hipstermin.idem.hub.oidc.logout.OidcLogoutRequest;
import io.github.hipstermin.idem.hub.oidc.logout.OidcLogoutService;
import io.github.hipstermin.idem.hub.slo.SloService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 2.0 (PR-2.0-2e-3) <b>로그아웃 프런트</b> — RP 가 시작한 로그아웃이 브라우저로 닿는 곳({@code docs/oidc-issuer-design.md} §3.5).
 *
 * <pre>
 *   gate 가 로그아웃 요청을 등록(내부 API) → 브라우저가 GET {hub}/api/v1/handoff/logout?req=
 *     · 이 브라우저에 세션이 없다                          → 끝낼 것이 없다 → 마무리
 *     · 세션이 있고 요청의 sid(ID 토큰의 것)와 같다        → 묻지 않고 로그아웃 → 마무리
 *     · 세션이 있는데 sid 가 없거나 다르다                 → "로그아웃하시겠습니까?" 화면
 *         → POST 같은 경로 (req[, decline=1])             → 로그아웃 → 마무리 / 거절이면 그대로 둔다
 *           (답은 그 화면을 본 세션의 브라우저에서 온 것만 받는다 — 쿠키의 SameSite 에만 기대지 않는다)
 *   마무리: 돌아갈 곳(등록된 post_logout_redirect_uri + state)이 있으면 그리로, 없으면 "로그아웃되었습니다" 화면
 * </pre>
 *
 * <p><b>끝나는 것은 이 브라우저의 세션뿐이다.</b> ID 토큰은 묻는 화면을 건너뛰게 할 뿐이다 — 쿠키 없이 ID 토큰만 들고 온 요청은
 * 아무 세션도 끝내지 못한다(새어 나간 ID 토큰으로 남을 로그아웃시킬 수 없다).
 *
 * <p>요청의 id 는 로그에 찍지 않는다(확인 화면에 답할 수 있는 값이다 — 흐름은 상관관계 ID 로 잇는다). {@code sid} 도 찍지 않는다.
 *
 * <p>로그아웃은 포털의 로그아웃({@code SloController})과 같은 일이다: 세션을 끝내고(→ gate 가 그 세션의 토큰을 폐기하고 RP 들에 알린다 —
 * 2e-1 · 2e-2), 기관 로그아웃 webhook 과 감사를 남기고, 쿠키를 지운다. 로그아웃을 청한 RP 도 Back-Channel Logout 을 받는다.
 */
@Slf4j
@RestController
@RequestMapping(OidcLogoutService.FRONT_PATH)
@RequiredArgsConstructor
public class LogoutFrontController {

    static final String AUDIT_RP_LOGOUT = "OIDC_RP_LOGOUT";

    private final OidcLogoutService logouts;
    private final FeSessionService feSessionService;
    private final SloService sloService;
    private final SloMetrics sloMetrics;
    private final AgencyMetaRepository agencyMetaRepository;
    private final AuditLogPublisher auditLogPublisher;

    @GetMapping
    public ResponseEntity<String> entry(@RequestParam(HandoffLoginController.PARAM_REQ) String requestId,
                                        HttpServletRequest request, HttpServletResponse response) {
        Optional<OidcLogoutRequest> found = logouts.find(requestId);
        if (found.isEmpty()) return expiredPage();
        OidcLogoutRequest req = found.get();
        String cid = req.correlationId();
        CorrelationIdHolder.set(cid);

        Optional<FeSession> session = currentSession(request);
        boolean sameSession = session.isPresent() && req.sid() != null && session.get().getSid() != null
                && CryptoProviders.current().constantTimeEquals(req.sid(), session.get().getSid());
        if (session.isPresent() && !sameSession) {
            // ID 토큰이 없거나 이 브라우저의 세션 것이 아니다 — 묻는다(명세: 그럴 때는 반드시 묻는다)
            log.info("[OidcLogout] 확인 화면: service={} hint={} cid={}", service(req), req.sid() != null, cid);
            logouts.asked(req, session.get().getFeSessionId());          // 답은 이 화면을 본 세션에서 온 것만 받는다
            return html(HttpStatus.OK, LoginPages.logoutConfirm(serviceName(req), OidcLogoutService.FRONT_PATH, req.requestId()));
        }
        if (logouts.take(requestId).isEmpty()) return expiredPage();      // 그사이 다른 요청이 답했다
        if (session.isPresent()) {
            logout(session.get(), req, false, request, response, cid);
        } else {
            noSession(req, request, response, cid);
        }
        return finish(req, false);
    }

    @PostMapping(consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<String> answer(@RequestParam(HandoffLoginController.PARAM_REQ) String requestId,
                                         @RequestParam(value = "decline", required = false) String decline,
                                         HttpServletRequest request, HttpServletResponse response) {
        Optional<OidcLogoutRequest> taken = logouts.take(requestId);          // 한 번만 — 두 번 눌러도 한 번이다
        if (taken.isEmpty()) return expiredPage();
        OidcLogoutRequest req = taken.get();
        String cid = req.correlationId();
        CorrelationIdHolder.set(cid);

        if (decline != null) {
            log.info("[OidcLogout] 로그아웃하지 않기로 했다: service={} cid={}", service(req), cid);
            return html(HttpStatus.OK, LoginPages.logoutDeclined());
        }
        Optional<FeSession> session = currentSession(request);
        if (session.isPresent()) {
            if (!logouts.wasAskedOf(req, session.get().getFeSessionId())) {
                // 이 요청의 확인 화면을 이 세션에 보여 준 적이 없다 — 남이 얻은 요청으로 꾸민 답이거나, 그사이 다른 세션이 됐다
                log.warn("[OidcLogout] 확인 화면을 보지 않은 세션에서 답이 왔다 — 받지 않는다: service={} cid={}", service(req), cid);
                return expiredPage();
            }
            logout(session.get(), req, true, request, response, cid);
        } else {
            noSession(req, request, response, cid);                                    // 화면을 보는 사이에 세션이 끝났다
        }
        return finish(req, true);
    }

    // ── 로그아웃 ─────────────────────────────────────────────────────────────

    /** 포털의 로그아웃({@code SloController#initiateSlo})과 같은 순서다. */
    private void logout(FeSession session, OidcLogoutRequest req, boolean asked, HttpServletRequest request,
                        HttpServletResponse response, String cid) {
        long startMs = System.currentTimeMillis();
        sloMetrics.incrementSloInitiate();
        feSessionService.expire(session.getFeSessionId());          // 여기서 세션 종료 사건이 난다 — gate 로 가는 통지(큐)
        sloMetrics.incrementSloCompleted();
        sloService.executeSlo(session, cid);                         // 기관 로그아웃 webhook · 감사(SLO_LOGOUT)
        sloMetrics.recordSloDuration(System.currentTimeMillis() - startMs);
        response.addHeader(HttpHeaders.SET_COOKIE, FeSessionCookie.clear().toString());
        audit(session, req, asked, AdminAuthFilter.clientIp(request), cid);
        log.info("[OidcLogout] 로그아웃: service={} asked={} cid={}", service(req), asked, cid);
    }

    /**
     * 쿠키는 <b>요청이 내민 것만</b> 지운다(끝난 세션의 쿠키다). 쿠키 없이 온 요청에는 지우는 헤더를 내지 않는다 — 다른 사이트가 낸
     * form 제출에는 브라우저가 세션 쿠키를 싣지 않는다(SameSite). 그런 요청의 답이 쿠키를 지우면, 세션을 끝내지 못하는 요청으로
     * 그 브라우저의 로그인을 풀 수 있게 된다.
     */
    private void noSession(OidcLogoutRequest req, HttpServletRequest request, HttpServletResponse response, String cid) {
        sloMetrics.incrementSloSkipped();
        if (FeSessionCookie.read(request) != null) response.addHeader(HttpHeaders.SET_COOKIE, FeSessionCookie.clear().toString());
        log.info("[OidcLogout] 이 브라우저에는 세션이 없다 — 끝낸 것이 없다: service={} hint={} cid={}", service(req), req.sid() != null, cid);
    }

    /** @param afterForm 확인 화면의 form 제출 뒤인가 — 그러면 302 가 아니라 중간 화면으로 넘긴다({@link LoginPages#proceed}) */
    private static ResponseEntity<String> finish(OidcLogoutRequest req, boolean afterForm) {
        if (req.returnTo() == null) return html(HttpStatus.OK, LoginPages.loggedOut());
        if (afterForm) return html(HttpStatus.OK, LoginPages.proceed(req.returnTo()));
        HttpHeaders headers = new HttpHeaders();
        headers.setLocation(URI.create(req.returnTo()));
        headers.setCacheControl("no-store");
        return ResponseEntity.status(HttpStatus.FOUND).headers(headers).build();
    }

    private void audit(FeSession session, OidcLogoutRequest req, boolean asked, String sourceIp, String cid) {
        try {
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("via", "RP_INITIATED");
            meta.put("asked", asked);                       // 묻고 끝냈는가(ID 토큰이 없거나 다른 세션의 것이었다)
            auditLogPublisher.publish(AuditLogPublisher.AuditEntry.builder()
                    .eventCategory(AuditLogEvent.CATEGORY_SESSION)
                    .eventAction(AUDIT_RP_LOGOUT)
                    .actorType(AuditLogEvent.ACTOR_USER)
                    .actorId(session.getQimUserId())
                    .resourceType("OIDC_CLIENT")
                    .resourceId(service(req))
                    .agencyCode(req.clientId())
                    .correlationId(cid)
                    .sourceIp(sourceIp)
                    .outcome(AuditLogEvent.OUTCOME_SUCCESS)
                    .metadata(meta)
                    .build());
        } catch (RuntimeException e) {
            log.warn("[OidcLogout] 감사 기록 실패(로그아웃은 끝났다): err={}", e.getMessage());
        }
    }

    // ── helpers ─────────────────────────────────────────────────────────────

    private Optional<FeSession> currentSession(HttpServletRequest request) {
        String id = FeSessionCookie.read(request);
        return id == null ? Optional.empty() : feSessionService.findById(id);
    }

    private static String service(OidcLogoutRequest req) {
        return req.clientId() != null ? req.clientId() : "-";
    }

    /** 확인 화면에 보일 서비스 이름 — 모르면 null(화면은 서비스를 말하지 않는다) */
    private String serviceName(OidcLogoutRequest req) {
        if (req.clientId() == null) return null;
        return agencyMetaRepository.findByCode(req.clientId()).map(AgencyMeta::getOfficialName).orElse(req.clientId());
    }

    private static ResponseEntity<String> html(HttpStatus status, String body) {
        return ResponseEntity.status(status).contentType(new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8))
                .header(HttpHeaders.CACHE_CONTROL, "no-store").body(body);
    }

    private static ResponseEntity<String> expiredPage() {
        return html(HttpStatus.GONE, LoginPages.logoutError("E-HUB-400", "로그아웃 요청이 만료됐거나 이미 처리됐습니다. 서비스에서 다시 시도하세요.", null));
    }
}
