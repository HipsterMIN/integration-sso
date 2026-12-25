package io.github.hipstermin.idem.hub.oidc.login;

import io.github.hipstermin.idem.common.domain.AuthResult;
import io.github.hipstermin.idem.common.error.PlatformErrorCode;
import io.github.hipstermin.idem.common.event.AuditLogEvent;
import io.github.hipstermin.idem.common.web.PublicUrl;
import io.github.hipstermin.idem.hub.audit.AuditLogPublisher;
import io.github.hipstermin.idem.hub.fe.session.FeSession;
import io.github.hipstermin.idem.hub.fe.session.FeSessionPolicyEnforcer;
import io.github.hipstermin.idem.hub.fe.session.FeSessionService;
import io.github.hipstermin.idem.hub.login.HandoffLoginRequest;
import io.github.hipstermin.idem.hub.login.HandoffLoginRequestStore;
import io.github.hipstermin.idem.hub.oidc.client.OidcClientDirectory;
import io.github.hipstermin.idem.hub.serviceprofile.ServiceProfile;
import io.github.hipstermin.idem.hub.serviceprofile.ServiceProfileService;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * 표준 OIDC 로그인의 hub 쪽 — gate(자체 발급 엔진)가 로그인을 맡기고, 로그인 프런트가 결과를 돌려준다
 * ({@code docs/oidc-issuer-design.md} §3.1 · §3.2 · §4).
 *
 * <pre>
 *   gate ── 로그인 요청 등록 {@link #register} ──▶ 요청(Redis 10분) ──▶ 브라우저가 로그인 프런트로
 *   로그인 프런트: 세션 확인({@link #satisfies}) · 인증 · 동의 ──▶ {@link #approve}(정책) 또는 {@link #refuse}
 *        ──▶ 결과를 1회용 코드에 묶어 gate 콜백으로(브라우저) ──▶ gate 가 {@link #exchange} 로 한 번 받아 간다
 *   그 뒤 refresh · userinfo 때마다 gate 가 {@link #recheck} 로 다시 묻는다
 * </pre>
 *
 * <p>gate 콜백의 주소는 <b>hub 의 설정</b>에서 온다(요청 본문으로 받지 않는다) — 로그인 요청을 꾸며 넣을 수 있는 쪽이 있더라도
 * 로그인 결과는 진짜 gate 로만 간다.
 */
@Slf4j
@Service
public class OidcLoginService {

    public static final String AUDIT_APPROVED = "OIDC_LOGIN_APPROVED";
    public static final String AUDIT_DENIED = "OIDC_LOGIN_DENIED";
    /** gate 의 콜백 경로 — gate 의 {@code OidcLoginCallbackController.PATH} 와 같아야 한다 */
    public static final String CALLBACK_PATH = "/oidc/login/callback";
    /** 로그인 프런트의 OIDC 진입 경로 */
    public static final String ENTRY_PATH = "/api/v1/handoff/login/oidc";

    private static final Pattern TX = Pattern.compile("^[A-Za-z0-9_-]{20,128}$");
    private static final Set<String> PROMPTS = Set.of("none", "login", "consent", "select_account");
    private static final List<String> LEVELS = List.of("L1", "L2", "L3");
    private static final int MAX_ACR_VALUES = 16;

    private final HandoffLoginRequestStore requests;
    private final OidcLoginResultStore results;
    private final OidcClientDirectory clients;
    private final ServiceProfileService profiles;
    private final OidcAccessEvaluator evaluator;
    private final FeSessionService sessions;
    private final FeSessionPolicyEnforcer sessionPolicy;
    private final AuditLogPublisher audit;
    private final String hubPublicUrl;
    private final String issuer;

    public OidcLoginService(HandoffLoginRequestStore requests, OidcLoginResultStore results, OidcClientDirectory clients,
                            ServiceProfileService profiles, OidcAccessEvaluator evaluator, FeSessionService sessions,
                            FeSessionPolicyEnforcer sessionPolicy, AuditLogPublisher audit,
                            @Value("${idem.hub.public-url:http://localhost:8083}") String hubPublicUrl,
                            @Value("${idem.hub.oidc.issuer:http://localhost:8081}") String issuer) {
        this.requests = requests;
        this.results = results;
        this.clients = clients;
        this.profiles = profiles;
        this.evaluator = evaluator;
        this.sessions = sessions;
        this.sessionPolicy = sessionPolicy;
        this.audit = audit;
        this.hubPublicUrl = trimSlash(hubPublicUrl);
        this.issuer = trimSlash(issuer);
    }

    // ── gate → hub: 로그인 요청 등록 ─────────────────────────────────────────────

    /**
     * @return 브라우저를 보낼 로그인 프런트의 주소
     * @throws IllegalArgumentException 요청이 올바르지 않을 때(400)
     * @throws NoSuchElementException   그런 client 가 없거나 꺼져 있을 때(404)
     */
    public String register(String tx, String clientId, List<String> prompt, Long maxAge, List<String> acrValues, String correlationId) {
        if (tx == null || !TX.matcher(tx).matches()) throw new IllegalArgumentException("tx 의 꼴이 올바르지 않다");
        Set<String> prompts = prompt == null ? Set.of() : Set.copyOf(prompt);
        if (!PROMPTS.containsAll(prompts)) throw new IllegalArgumentException("모르는 prompt 값");
        if (prompts.contains("none") && prompts.size() > 1) throw new IllegalArgumentException("prompt=none 은 다른 값과 함께 쓸 수 없다");
        if (maxAge != null && maxAge < 0) throw new IllegalArgumentException("max_age 는 0 이상이어야 한다");
        if (acrValues != null && acrValues.size() > MAX_ACR_VALUES) throw new IllegalArgumentException("acr_values 가 너무 많다");
        if (clients.find(clientId).filter(c -> c.active()).isEmpty()) throw new NoSuchElementException("client 없음: " + clientId);
        ServiceProfile profile = profiles.find(clientId).orElseThrow(() -> new NoSuchElementException("client 없음: " + clientId));

        Instant now = Instant.now();
        // 이 시각보다 앞서 인증한 세션으로는 답하지 않는다 — prompt=login 은 "지금부터", max_age 는 "지금에서 그만큼 앞부터"
        Instant authNotBefore = null;
        if (prompts.contains("login") || prompts.contains("select_account")) authNotBefore = now;
        if (maxAge != null) {
            Instant byAge = now.minusSeconds(maxAge);
            if (authNotBefore == null || byAge.isAfter(authNotBefore)) authNotBefore = byAge;
        }

        HandoffLoginRequest req = HandoffLoginRequest.builder()
                .requestId(HandoffLoginRequestStore.newRequestId())
                .agencyCode(clientId)
                .callbackUrl(issuer + CALLBACK_PATH)
                .requestedLevel(requiredLevel(acrValues, profile).name())
                .correlationId(correlationId)
                .createdAt(now)
                .oidc(new HandoffLoginRequest.Oidc(tx, prompts.contains("none"), authNotBefore))
                .build();
        requests.save(req);
        log.info("[OidcLogin] 로그인 요청 등록: req={} service={} level={} promptNone={} reauth={} cid={}",
                req.requestId(), clientId, req.requestedLevel(), req.oidc().promptNone(), authNotBefore != null, correlationId);
        return hubPublicUrl + ENTRY_PATH + "?req=" + req.requestId();
    }

    /**
     * 이 로그인이 갖춰야 할 인증 수준 — RP 가 청한 것({@code acr_values} 의 첫 아는 값)과 서비스의 최소 수준 가운데 높은 쪽.
     * 세션의 수준이 이보다 낮으면 화면 없이 넘어가지 않고 더 강한 인증을 받게 한다(낮은 수준으로 로그인한 사람이
     * 높은 수준을 요구하는 서비스로 갈 때 거부 대신 인증).
     */
    private static AuthResult.AuthLevel requiredLevel(List<String> acrValues, ServiceProfile profile) {
        AuthResult.AuthLevel level = AuthResult.AuthLevel.L1;
        if (acrValues != null) {
            for (String v : acrValues) {
                if (v != null && LEVELS.contains(v.trim().toUpperCase(Locale.ROOT))) {
                    level = AuthResult.AuthLevel.valueOf(v.trim().toUpperCase(Locale.ROOT));
                    break;
                }
            }
        }
        AuthResult.AuthLevel min = profile.policy() != null ? profile.policy().minAuthLevel() : null;
        return min != null && min.ordinal() > level.ordinal() ? min : level;
    }

    // ── 로그인 프런트: 세션으로 답해도 되는가 ─────────────────────────────────────

    /**
     * 지금 있는 세션으로 이 로그인 요청에 답해도 되는가. 아니면 (다시) 인증한다.
     *
     * <p>토큰에 실을 것({@code sid} · 인증 수단 · 인증 시각)을 모르는 세션은 쓰지 않는다 — 인증 수단을 남기지 않는 길로 만든 세션이다.
     */
    public boolean satisfies(HandoffLoginRequest req, FeSession fe) {
        if (fe.getSid() == null || fe.getAuthTime() == null || fe.getProviderCode() == null || fe.getProviderCode().isBlank()) return false;
        Instant notBefore = req.oidc().authNotBefore();
        if (notBefore != null && fe.getAuthTime().isBefore(notBefore)) return false;
        // 그 서비스의 절대 만료(policy.session) — 서비스가 정한 시간보다 오래된 인증이면 그 서비스에는 다시 인증하고 들어간다(2.0 fix-14)
        if (!sessionPolicy.fresh(fe, req.agencyCode())) return false;
        return level(fe.getAuthLevel()).ordinal() >= level(req.requestedLevel()).ordinal();
    }

    /**
     * {@code prompt=none} 인데 화면이 있어야 할 때 RP 에 돌려줄 오류 — 세션이 없거나 오래됐으면 {@code login_required},
     * 세션은 있는데 인증 수준이 모자라면 {@code interaction_required}.
     */
    public String errorWhenSilent(HandoffLoginRequest req, Optional<FeSession> session) {
        if (session.isEmpty()) return OidcLoginOutcome.LOGIN_REQUIRED;
        FeSession fe = session.get();
        Instant notBefore = req.oidc().authNotBefore();
        boolean usable = fe.getSid() != null && fe.getAuthTime() != null && fe.getProviderCode() != null
                && (notBefore == null || !fe.getAuthTime().isBefore(notBefore)) && sessionPolicy.fresh(fe, req.agencyCode());
        return usable ? OidcLoginOutcome.INTERACTION_REQUIRED : OidcLoginOutcome.LOGIN_REQUIRED;
    }

    private static AuthResult.AuthLevel level(String raw) {
        return AuthResult.AuthLevel.parseOrDefault(raw, AuthResult.AuthLevel.L1);
    }

    // ── 로그인 프런트: 결과 ───────────────────────────────────────────────────────

    /**
     * 인증과 동의를 지난 로그인 — 정책을 평가하고 결과를 낸다(정책이 거부하면 결과는 오류다. 코드는 그래도 나간다).
     *
     * @return 브라우저를 돌려보낼 gate 콜백의 주소({@code tx} 와 1회용 코드가 실려 있다)
     */
    public String approve(HandoffLoginRequest req, FeSession fe, String sourceIp, String correlationId) {
        requests.delete(req.requestId());      // 1회 — 새로고침으로 결과를 두 번 내지 않는다
        String service = req.agencyCode();
        String tx = req.oidc().tx();
        OidcAccessEvaluator.Decision d = evaluator.evaluate(service, fe.getQimUserId(), fe.getAuthLevel(), fe.getProviderCode(), true, correlationId);
        OidcLoginOutcome outcome;
        if (d.allowed()) {
            sessionPolicy.loggedIn(fe, service, correlationId);       // 그 서비스의 유휴 시계 · 동시 세션 — hub 의 세션은 건드리지 않는다(2.0 fix-14)
            sessions.markOidcLogin(fe.getFeSessionId());     // 이 세션의 sid 가 gate 로 나간다 — 세션이 끝나면 gate 에 알릴 세션이다(2e-1)
            outcome = OidcLoginOutcome.success(tx, new OidcLoginOutcome.Login(fe.getQimUserId(), d.subject(), service,
                    d.authLevel().name(), d.providerCode(), fe.getAuthTime(), fe.getSid()));
            audit(AUDIT_APPROVED, service, fe, AuditLogEvent.OUTCOME_SUCCESS, null, sourceIp, correlationId);
            log.info("[OidcLogin] 결과 → gate: req={} service={} level={} provider={} cid={}", req.requestId(), service, d.authLevel(), d.providerCode(), correlationId);
        } else {
            outcome = OidcLoginOutcome.error(tx, d.temporary() ? OidcLoginOutcome.TEMPORARILY_UNAVAILABLE : OidcLoginOutcome.ACCESS_DENIED, d.describe());
            audit(AUDIT_DENIED, service, fe, AuditLogEvent.OUTCOME_FAILURE, d.denyCode().getCode() + (d.rule() != null ? " " + d.rule() : ""), sourceIp, correlationId);
            log.info("[OidcLogin] 거부 → gate: req={} service={} code={} cid={}", req.requestId(), service, d.denyCode().getCode(), correlationId);
        }
        return callback(req, results.put(outcome));
    }

    /**
     * 정책을 보기 전에 끝난 로그인 — {@code prompt=none} 인데 화면이 필요했거나, 동의를 거부했거나, 동의 상태를 알 수 없었다.
     * 거절도 1회용 코드로 돌려준다.
     *
     * @param code 설명의 첫 낱말이 될 Idem 오류 코드(없으면 설명 없이)
     */
    public String refuse(HandoffLoginRequest req, String error, PlatformErrorCode code, String correlationId) {
        requests.delete(req.requestId());
        String description = code == null ? null : code.getCode() + " " + code.getDefaultMessage();
        log.info("[OidcLogin] 거절 → gate: req={} service={} error={} code={} cid={}", req.requestId(), req.agencyCode(), error,
                code != null ? code.getCode() : "-", correlationId);
        return callback(req, results.put(OidcLoginOutcome.error(req.oidc().tx(), error, description)));
    }

    private static String callback(HandoffLoginRequest req, String code) {
        return UriComponentsBuilder.fromUriString(req.callbackUrl())
                .queryParam("tx", req.oidc().tx()).queryParam("code", code)
                .encode(StandardCharsets.UTF_8).build().toUriString();
    }

    // ── gate → hub: 결과 수령 · 재판정 ───────────────────────────────────────────

    /** 1회용 코드를 로그인 결과와 바꾼다. 한 번만 된다. */
    public Optional<OidcLoginOutcome> exchange(String tx, String code) {
        return results.take(tx, code);
    }

    /**
     * 재판정의 답.
     *
     * @param temporary 다시 해 보면 될 수 있는 거부 — gate 는 이것을 "로그인이 끝났다" 로 답하지 않는다
     * @param claims    허용이면 userinfo 로 내줄 {@code idem_*}
     */
    public record Recheck(boolean allowed, String denyCode, boolean temporary, Map<String, Object> claims) {
    }

    /**
     * refresh · userinfo 때의 재판정 — <b>세션이 끝나면 토큰도 끝난다.</b> 세션이 살아 있고 그 사람의 것인지 보고,
     * 정책을 지금의 값으로 다시 평가한다(그사이 사용자가 막혔거나 할당이 풀렸을 수 있다).
     *
     * @param touch 세션의 유휴 시간을 미루는가 — refresh 는 활동이고(미룬다), userinfo 는 아니다
     */
    public Recheck recheck(String clientId, String userId, String sid, boolean touch, String correlationId) {
        Optional<FeSession> session = sessions.findBySid(sid).filter(s -> s.getQimUserId() != null && s.getQimUserId().equals(userId));
        if (session.isEmpty()) {
            log.info("[OidcAccess] 재판정 거부 — 세션이 끝났다: service={} cid={}", clientId, correlationId);
            return new Recheck(false, PlatformErrorCode.IDO_SESSION_NOT_FOUND.getCode(), false, Map.of());
        }
        FeSession fe = session.get();
        OidcAccessEvaluator.Decision d = evaluator.evaluate(clientId, fe.getQimUserId(), fe.getAuthLevel(), fe.getProviderCode(), false, correlationId);
        if (!d.allowed()) return new Recheck(false, d.denyCode().getCode(), d.temporary(), Map.of());
        // 그 서비스의 세션 한도(policy.session) — 절대 만료 · 유휴 · 동시 세션. hub 의 세션은 살아 있어도 그 서비스의 토큰은 여기서 끝난다.
        // RP 는 인가 요청을 다시 보낸다(2.0 fix-14 — 종전에는 이 한도로 hub 의 세션 자체를 조였다)
        FeSessionPolicyEnforcer.Verdict within = sessionPolicy.check(fe, clientId, touch);
        if (within != FeSessionPolicyEnforcer.Verdict.OK) {
            log.info("[OidcAccess] 재판정 거부 — 그 서비스의 세션 한도({}): service={} cid={}", within, clientId, correlationId);
            return new Recheck(false, PlatformErrorCode.IDO_SESSION_NOT_FOUND.getCode(), false, Map.of());
        }
        if (touch) {
            try {
                sessions.refresh(fe.getFeSessionId());
            } catch (NoSuchElementException gone) {       // 판정하는 사이에 끝났다
                return new Recheck(false, PlatformErrorCode.IDO_SESSION_NOT_FOUND.getCode(), false, Map.of());
            }
        }
        return new Recheck(true, null, false, d.claims());
    }

    private void audit(String action, String service, FeSession fe, String outcome, String detail, String sourceIp, String correlationId) {
        try {
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("via", "LOGIN_FRONT");
            meta.put("authLevel", fe.getAuthLevel());
            if (fe.getProviderCode() != null) meta.put("providerCode", fe.getProviderCode());
            audit.publish(AuditLogPublisher.AuditEntry.builder()
                    .eventCategory(AuditLogEvent.CATEGORY_AUTH)
                    .eventAction(action)
                    .actorType(AuditLogEvent.ACTOR_USER)
                    .actorId(fe.getQimUserId())
                    .resourceType("OIDC_CLIENT")
                    .resourceId(service)
                    .agencyCode(service)
                    .correlationId(correlationId)
                    .sourceIp(sourceIp)
                    .outcome(outcome)
                    .outcomeDetail(detail)
                    .metadata(meta)
                    .build());
        } catch (RuntimeException e) {
            log.warn("[OidcLogin] 감사 기록 실패(로그인 결과는 그대로 낸다): action={} err={}", action, e.getMessage());
        }
    }

    private static String trimSlash(String url) {
        return PublicUrl.base(url);
    }
}
