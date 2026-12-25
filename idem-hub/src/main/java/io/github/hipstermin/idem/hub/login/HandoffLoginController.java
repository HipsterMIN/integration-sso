package io.github.hipstermin.idem.hub.login;

import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import io.github.hipstermin.idem.common.domain.AuthResult;
import io.github.hipstermin.idem.common.domain.HandoffTicket;
import io.github.hipstermin.idem.common.error.PlatformErrorCode;
import io.github.hipstermin.idem.common.error.PlatformException;
import io.github.hipstermin.idem.common.event.AuditLogEvent;
import io.github.hipstermin.idem.common.spi.identity.IdentityProviderRegistry;
import io.github.hipstermin.idem.common.spi.identity.IdentityVerificationProvider;
import io.github.hipstermin.idem.common.spi.identity.VerificationStart;
import io.github.hipstermin.idem.common.util.CorrelationIdHolder;
import io.github.hipstermin.idem.common.web.PublicUrl;
import io.github.hipstermin.idem.hub.admin.auth.AdminAuthFilter;
import io.github.hipstermin.idem.hub.audit.AuditLogPublisher;
import io.github.hipstermin.idem.hub.broker.BrokerReturn;
import io.github.hipstermin.idem.hub.config.SecurityHeadersFilter;
import io.github.hipstermin.idem.hub.consent.ConsentItem;
import io.github.hipstermin.idem.hub.consent.ConsentRegistryClient;
import io.github.hipstermin.idem.hub.domain.AgencyMeta;
import io.github.hipstermin.idem.hub.fe.session.FeSession;
import io.github.hipstermin.idem.hub.fe.session.FeSessionCookie;
import io.github.hipstermin.idem.hub.fe.session.FeSessionEnded;
import io.github.hipstermin.idem.hub.fe.session.FeSessionPolicyEnforcer;
import io.github.hipstermin.idem.hub.fe.session.FeSessionService;
import io.github.hipstermin.idem.hub.handoff.HandoffIssueCommand;
import io.github.hipstermin.idem.hub.handoff.HandoffService;
import io.github.hipstermin.idem.hub.handoff.validate.CallbackUrlValidator;
import io.github.hipstermin.idem.hub.identity.spi.IdentityLoginService;
import io.github.hipstermin.idem.hub.infrastructure.AgencyMetaRepository;
import io.github.hipstermin.idem.hub.infrastructure.RegisteredUrl;
import io.github.hipstermin.idem.hub.localaccount.LocalPasswordProvider;
import io.github.hipstermin.idem.hub.oidc.login.OidcLoginOutcome;
import io.github.hipstermin.idem.hub.oidc.login.OidcLoginService;
import io.github.hipstermin.idem.hub.serviceprofile.ServiceProfile;
import io.github.hipstermin.idem.hub.serviceprofile.ServiceProfileService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 1.1 <b>코어 로그인 프런트</b> — Handoff 유형 서비스의 브라우저 진입 (로그인 → 발급 → 콜백).
 *
 * <pre>
 *   기관 화면 "Idem 으로 로그인"
 *     → GET {hub}/api/v1/handoff/login?service=AG1&callback=https://agency/cb[&provider=MOCK][&level=L2][&state=xyz]   ①
 *         · 기관 존재·활성·Handoff 유형, callback 은 프로파일 callbackWhitelist 안 — 아니면 오류 화면(콜백으로 보내지 않는다)
 *         · 이미 FE 세션 쿠키가 있으면 바로 ④
 *         · 제공자: provider 파라미터 / 등록 제공자가 하나면 자동 / 여럿이면 선택 화면
 *     → GET …/login/start?req=&provider=                                                                             ②
 *         · SPI 제공자: initiate(returnUrl = …/login/continue?req=) → 제공자 화면으로 302
 *         · broker:&lt;name&gt;: {hub}/api/v1/broker/&lt;name&gt;/authorize?returnUrl=…/login/continue?req= 로 302 (직접 브로커 — 플러그인 어댑터 · NonOidc)
 *     → GET …/login/continue?req=&amp;…제공자 콜백 파라미터                                                             ③
 *         · FE 세션 쿠키가 있으면(브로커 경로) 그대로, 없으면 SPI complete → registry 확정 → FE 세션 + 쿠키
 *     → (1.1 동의 카탈로그) 프로파일 consent.enabled 이고 registry 카탈로그에 <b>필수</b> 미동의 항목이 있으면 동의 화면 200    ③′
 *         · POST …/login/consent (req, agree=&lt;versionId&gt;…, decline) — 같은 경로로 form POST (CSP form-action 'self')
 *         · 동의 → registry 에 기록(감사 MEMBER/CONSENT_AGREED) 후 ④, 거부 → 302 callback?error=E-HUB-125 (감사 CONSENT_DECLINED)
 *     → 발급(HandoffService.issue — 정책·레이트리밋·화이트리스트·감사는 API 발급과 같다)                                     ④
 *     → 302 callback?ticketId=…[&amp;state=…]  /  정책 거부는 302 callback?error=E-HUB-120&amp;error_description=…[&amp;state=…]
 * </pre>
 *
 * <p><b>2.0 (PR-2.0-2d-2) — 표준 OIDC 로그인도 이 프런트를 지난다.</b> 진입과 마지막 걸음만 다르다:
 * <pre>
 *   gate(자체 발급 엔진)가 내부 API 로 로그인 요청을 등록 → 브라우저가 GET …/login/oidc?req=   ①′
 *     · 세션이 조건(prompt · max_age · 인증 수준)에 맞으면 화면 없이, 아니면 ②③ 으로 (다시) 인증
 *   → (동의 ③′ 는 같다)
 *   → 정책 평가 → 결과를 1회용 코드에 묶어 302 {gate}/oidc/login/callback?tx=&amp;code=           ④′
 *     · 거절(정책 · 동의 거부 · prompt=none 인데 화면이 필요)도 코드로 돌려준다 — gate 는 주소로 오는 오류를 믿지 않는다
 * </pre>
 * 로그인 · 동의 · 세션은 Handoff 와 같은 것이다 — 한 번 로그인하면 두 방식의 서비스를 다 쓴다(SSO).
 *
 * <p>기관 API 키는 어디에도 없다 — 발급은 hub 안에서 FE 세션(로그인 사실)과 화이트리스트로 정당화된다. 기관은 종전대로
 * 서버 간 {@code POST /api/v1/handoff/verify} 만 한다. 진입 상태는 Redis 에만 있어 쿼리로 콜백·기관을 바꿀 수 없다.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/handoff/login")
public class HandoffLoginController {

    static final String PARAM_REQ = "req";
    static final String AUDIT_CONSENT_AGREED = "CONSENT_AGREED";
    static final String AUDIT_CONSENT_DECLINED = "CONSENT_DECLINED";
    private static final List<String> LEVELS = List.of("L1", "L2", "L3");

    private final HandoffLoginRequestStore store;
    private final AgencyMetaRepository agencyMetaRepository;
    private final CallbackUrlValidator callbackUrlValidator;
    private final IdentityProviderRegistry providerRegistry;
    private final IdentityLoginService identityLoginService;
    private final FeSessionService feSessionService;
    private final FeSessionPolicyEnforcer feSessionPolicyEnforcer;
    private final HandoffService handoffService;
    private final ServiceProfileService serviceProfileService;
    private final ConsentRegistryClient consentClient;
    private final AuditLogPublisher auditLogPublisher;
    private final OidcLoginService oidcLogin;
    private final LoginBrowserBinding binding;
    private final String publicUrl;
    private final List<String> brokerProviders;

    public HandoffLoginController(HandoffLoginRequestStore store,
                                  AgencyMetaRepository agencyMetaRepository,
                                  CallbackUrlValidator callbackUrlValidator,
                                  IdentityProviderRegistry providerRegistry,
                                  IdentityLoginService identityLoginService,
                                  FeSessionService feSessionService,
                                  FeSessionPolicyEnforcer feSessionPolicyEnforcer,
                                  HandoffService handoffService,
                                  ServiceProfileService serviceProfileService,
                                  ConsentRegistryClient consentClient,
                                  AuditLogPublisher auditLogPublisher,
                                  OidcLoginService oidcLogin,
                                  LoginBrowserBinding binding,
                                  @Value("${idem.hub.public-url:http://localhost:8083}") String publicUrl,
                                  @Value("${idem.hub.handoff.login.broker-providers:}") String brokerProviders) {
        this.store = store;
        this.agencyMetaRepository = agencyMetaRepository;
        this.callbackUrlValidator = callbackUrlValidator;
        this.providerRegistry = providerRegistry;
        this.identityLoginService = identityLoginService;
        this.feSessionService = feSessionService;
        this.feSessionPolicyEnforcer = feSessionPolicyEnforcer;
        this.handoffService = handoffService;
        this.serviceProfileService = serviceProfileService;
        this.consentClient = consentClient;
        this.auditLogPublisher = auditLogPublisher;
        this.oidcLogin = oidcLogin;
        this.binding = binding;
        this.publicUrl = PublicUrl.base(publicUrl);
        this.brokerProviders = Arrays.stream(brokerProviders.split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    // ── ① 진입 ──────────────────────────────────────────────────────────────

    @GetMapping
    public ResponseEntity<String> entry(@RequestParam("service") String service,
                                        @RequestParam("callback") String callback,
                                        @RequestParam(value = "provider", required = false) String provider,
                                        @RequestParam(value = "level", required = false) String level,
                                        @RequestParam(value = "state", required = false) String state,
                                        HttpServletRequest request) {
        // 2.0 fix-8: 이 로그인을 시작한 브라우저에 묶는다 — 뒤 걸음(start · continue · consent)은 이 브라우저에서 온 것만 받는다
        LoginBrowserBinding.Issued browser = binding.ensure(request);
        return browser.attach(enter(service, callback, provider, level, state, request, browser.value()));
    }

    private ResponseEntity<String> enter(String service, String callback, String provider, String level, String state,
                                         HttpServletRequest request, String browserValue) {
        String cid = CorrelationIdHolder.generate();
        CorrelationIdHolder.set(cid);

        Optional<AgencyMeta> agency = agencyMetaRepository.findByCode(service);
        if (agency.isEmpty() || !agency.get().isActive()) {
            return errorPage(HttpStatus.NOT_FOUND, PlatformErrorCode.AGENCY_NOT_FOUND.getCode(),
                    "등록되지 않았거나 비활성인 서비스입니다.", cid);
        }
        if (agency.get().getIntegrationType() != null && !agency.get().getIntegrationType().usesHandoff()) {
            return errorPage(HttpStatus.BAD_REQUEST, PlatformErrorCode.IDO_PROTOCOL_MISMATCH.getCode(),
                    "이 서비스는 표준 OIDC 로 로그인합니다 — 서비스의 OIDC 로그인 주소를 쓰세요.", cid);
        }
        try {
            callbackUrlValidator.validate(callback, agency.get().getCallbackWhitelist(), cid);
        } catch (PlatformException e) {
            // 콜백이 화이트리스트 밖이면 그 콜백으로 되돌리지 않는다 (open redirect 방지)
            return errorPage(HttpStatus.FORBIDDEN, e.getErrorCode().getCode(),
                    "허용되지 않은 콜백 주소입니다. 서비스 프로파일의 callbackWhitelist 를 확인하세요.", cid);
        }
        String requestedLevel = level == null || level.isBlank() ? "L1" : level.trim().toUpperCase(Locale.ROOT);
        if (!LEVELS.contains(requestedLevel)) {
            return errorPage(HttpStatus.BAD_REQUEST, "E-HUB-400", "level 은 L1·L2·L3 중 하나여야 합니다.", cid);
        }
        // 2.0 fix-17: 서비스의 최소 인증 수준이 요청이 청한 것보다 높으면 그 수준을 청한다 — 표준 OIDC 의 길과 같다(OidcLoginService.requiredLevel).
        // 종전에는 요청의 level 만 봤다: L2 를 요구하는 서비스에 level 없이 들어오면 인증 수단에 L1 을 청했고(아이디 · 비밀번호는 2단계를 묻지 않았다),
        // 인증을 마친 뒤 발급에서 E-HUB-105 로 거절됐다 — 이용자가 그 서비스에 들어갈 길이 없었다
        AuthResult.AuthLevel serviceMin = agency.get().getMinAuthLevel();
        if (serviceMin != null && rank(serviceMin.name()) > rank(requestedLevel)) {
            requestedLevel = serviceMin.name();
        }
        if (state != null && state.length() > 512) {
            return errorPage(HttpStatus.BAD_REQUEST, "E-HUB-400", "state 가 너무 깁니다(최대 512자).", cid);
        }

        HandoffLoginRequest req = HandoffLoginRequest.builder()
                .requestId(HandoffLoginRequestStore.newRequestId())
                .agencyCode(service)
                .callbackUrl(callback)
                .requestedLevel(requestedLevel)
                .state(state)
                .correlationId(cid)
                .createdAt(Instant.now())
                .bindingHash(LoginBrowserBinding.hash(browserValue))
                .build();
        store.save(req);
        log.info("[HandoffLogin] 진입: req={} service={} level={} cid={}", req.requestId(), service, requestedLevel, cid);

        // 이미 로그인돼 있으면 바로 발급
        // 그 서비스가 정한 시간(policy.session 의 절대 만료)보다 오래된 인증이면 화면 없이 넘기지 않는다 — 다시 인증한다(2.0 fix-14)
        // 세션의 인증 수준이 이 로그인이 청하는 수준에 못 미치면 화면 없이 넘기지 않는다 — 거절 대신 더 강한 인증을 받게 한다(2.0 fix-17)
        Optional<FeSession> existing = currentSession(request);
        if (existing.isPresent() && usable(req, existing.get())) {
            return complete(req.toBuilder().providerCode("SESSION").build(), existing.get(), cid, request);
        }

        List<LoginPages.ProviderLink> links = providerLinks(req.requestId(), true);
        if (provider != null && !provider.isBlank()) {
            return start(req, provider.trim(), cid);
        }
        if (links.size() == 1) {
            return start(req, links.get(0).code(), cid);
        }
        if (links.isEmpty()) {
            return errorPage(HttpStatus.SERVICE_UNAVAILABLE, "E-HUB-109",
                    "이 설치본에 사용할 수 있는 인증 방법이 없습니다 (본인인증 제공자 플러그인 또는 브로커 설정).", cid);
        }
        return html(HttpStatus.OK, LoginPages.chooser(agency.get().getOfficialName(), links));
    }

    // ── ①′ 표준 OIDC 진입 (2.0 PR-2.0-2d-2) ─────────────────────────────────────

    /**
     * gate(자체 발급 엔진)가 등록한 로그인 요청으로 들어온다. 서비스 · 돌아갈 곳 · 조건은 전부 등록된 요청에 있고 주소에는 요청의 id 뿐이다 —
     * 주소를 고쳐 다른 서비스나 다른 콜백으로 바꿀 수 없다. Handoff 진입으로 만든 요청의 id 로는 이 문이 열리지 않는다.
     */
    @GetMapping("/oidc")
    public ResponseEntity<String> oidcEntry(@RequestParam(PARAM_REQ) String requestId, HttpServletRequest request) {
        Optional<HandoffLoginRequest> found = store.find(requestId).filter(HandoffLoginRequest::usesOidc);
        if (found.isEmpty()) {
            return expiredPage(null);
        }
        HandoffLoginRequest req = found.get();
        String cid = req.correlationId();
        CorrelationIdHolder.set(cid);

        // 2.0 fix-8: 요청은 gate 가 서버 사이에서 등록한다 — 브라우저가 처음 닿는 곳이 여기다. 처음 연 브라우저에 묶고,
        // 이미 묶였으면 그 브라우저만 다시 열 수 있다
        if (req.bindingHash() != null) {
            return binding.owns(request, req) ? oidcEnter(req, request, cid) : otherBrowserPage(cid);
        }
        LoginBrowserBinding.Issued browser = binding.ensure(request);
        req = req.toBuilder().bindingHash(LoginBrowserBinding.hash(browser.value())).build();
        store.save(req);
        return browser.attach(oidcEnter(req, request, cid));
    }

    /**
     * 지금 있는 세션으로 이 요청에 답해도 되는가 — 표준 OIDC 는 그 조건(prompt · max_age · 수준 · 그 서비스의 절대 만료)으로,
     * Handoff 는 그 서비스의 절대 만료(2.0 fix-14: 서비스의 세션 한도는 hub 의 세션을 조이지 않고 그 서비스의 판정에만 쓴다)와
     * 이 로그인이 청하는 인증 수준(2.0 fix-17 — 요청의 {@code level} 과 서비스의 최소 수준 가운데 높은 쪽)으로 본다.
     *
     * <p>브로커로 인증한 요청은 수준을 견주지 않는다 — 그 세션이 곧 방금 끝난 인증의 결과다. 수준이 모자라면 발급의 정책이 거절해
     * 서비스의 콜백에 그 오류가 간다(여기서 막으면 "로그인이 끝나지 않았다" 는 화면에서 멈춘다).
     */
    private boolean usable(HandoffLoginRequest req, FeSession fe) {
        if (req.usesOidc()) return oidcLogin.satisfies(req, fe);
        return feSessionPolicyEnforcer.fresh(fe, req.agencyCode())
                && (req.isBrokerProvider() || rank(fe.getAuthLevel()) >= rank(req.requestedLevel()));
    }

    /** 인증 수준의 높낮이 — 모르는 값 · 없는 값은 가장 낮은 수준(L1)으로 본다. */
    private static int rank(String level) {
        return level == null ? 0 : Math.max(0, LEVELS.indexOf(level.trim().toUpperCase(Locale.ROOT)));
    }

    private ResponseEntity<String> oidcEnter(HandoffLoginRequest req, HttpServletRequest request, String cid) {
        // 살아 있는 세션이 조건에 맞으면 화면 없이 넘어간다(SSO). 조건: prompt=login · max_age · 인증 수준
        Optional<FeSession> existing = currentSession(request);
        if (existing.isPresent() && oidcLogin.satisfies(req, existing.get())) {
            return complete(req, existing.get(), cid, request);
        }
        if (req.oidc().promptNone()) {
            // 화면을 보일 수 없다 — 왜 화면이 필요한지를 오류로 돌려준다
            return redirect(oidcLogin.refuse(req, oidcLogin.errorWhenSilent(req, existing), null, cid));
        }
        List<LoginPages.ProviderLink> links = providerLinks(req.requestId(), false);
        if (links.size() == 1) {
            return start(req, links.get(0).code(), cid);
        }
        if (links.isEmpty()) {
            return errorPage(HttpStatus.SERVICE_UNAVAILABLE, "E-HUB-109",
                    "이 설치본에 사용할 수 있는 인증 방법이 없습니다 (본인인증 제공자 플러그인).", cid);
        }
        String serviceName = agencyMetaRepository.findByCode(req.agencyCode()).map(AgencyMeta::getOfficialName).orElse(req.agencyCode());
        log.info("[HandoffLogin] OIDC 진입 → 인증 수단 선택: req={} service={} cid={}", req.requestId(), req.agencyCode(), cid);
        return html(HttpStatus.OK, LoginPages.chooser(serviceName, links));
    }

    // ── ② 제공자 시작 ─────────────────────────────────────────────────────────

    @GetMapping("/start")
    public ResponseEntity<String> start(@RequestParam(PARAM_REQ) String requestId,
                                        @RequestParam("provider") String provider,
                                        HttpServletRequest request) {
        Optional<HandoffLoginRequest> req = store.find(requestId);
        if (req.isEmpty()) {
            return expiredPage(null);
        }
        CorrelationIdHolder.set(req.get().correlationId());
        if (!binding.owns(request, req.get())) {
            return otherBrowserPage(req.get().correlationId());
        }
        return start(req.get(), provider.trim(), req.get().correlationId());
    }

    private ResponseEntity<String> start(HandoffLoginRequest req, String provider, String cid) {
        String continueUrl = publicUrl + "/api/v1/handoff/login/continue?" + PARAM_REQ + "=" + req.requestId();

        if (provider.startsWith(HandoffLoginRequest.BROKER_PREFIX)) {
            if (req.usesOidc()) {
                // 2.0: 브로커(외부 IdP 중계)가 만든 세션에는 인증 수단이 남지 않는다 — 토큰의 amr 을 채울 수 없다(설계 문서 §6.7)
                return errorPage(HttpStatus.BAD_REQUEST, "E-HUB-109", "표준 OIDC 로그인에는 브로커 인증 수단을 쓸 수 없습니다.", cid);
            }
            String name = provider.substring(HandoffLoginRequest.BROKER_PREFIX.length());
            if (!brokerProviders.contains(name)) {
                return errorPage(HttpStatus.BAD_REQUEST, "E-HUB-109", "허용되지 않은 브로커 제공자입니다: " + name, cid);
            }
            store.save(req.toBuilder().providerCode(provider).build());
            String url = publicUrl + "/api/v1/broker/" + java.net.URLEncoder.encode(name, StandardCharsets.UTF_8) + "/authorize"
                    + "?returnUrl=" + java.net.URLEncoder.encode(continueUrl, StandardCharsets.UTF_8)
                    + "&requestedLevel=" + req.requestedLevel();
            log.info("[HandoffLogin] 브로커 시작: req={} broker={} cid={}", req.requestId(), name, cid);
            return redirect(url);
        }

        Optional<IdentityVerificationProvider> spi = providerRegistry.find(provider);
        if (spi.isEmpty()) {
            return errorPage(HttpStatus.BAD_REQUEST, "E-HUB-109", "등록되지 않은 인증 제공자입니다: " + provider, cid);
        }
        VerificationStart startResult;
        try {
            // 2.0 (2f-2): 서비스가 청한 인증 수준을 인증 수단에 알린다 — 수준에 따라 걸음이 달라지는 수단이 있다(아이디 · 비밀번호의 2단계)
            Map<String, String> params = req.requestedLevel() == null ? Map.of()
                    : Map.of(LocalPasswordProvider.PARAM_REQUESTED_LEVEL, req.requestedLevel());
            startResult = identityLoginService.initiate(spi.get().code(), continueUrl, params, cid);
        } catch (PlatformException e) {
            return errorPage(e.getErrorCode().getHttpStatus(), e.getErrorCode().getCode(), "인증을 시작할 수 없습니다.", cid);
        }
        store.save(req.toBuilder().providerCode(spi.get().code()).txId(startResult.txId()).build());
        if (startResult.redirectUrl() == null || startResult.redirectUrl().isBlank()) {
            // 위젯형 제공자(브라우저 안에서 벤더 모듈을 띄우는 유형)는 코어 최소 프런트가 그리지 않는다 — 운영기관 프런트의 몫
            return errorPage(HttpStatus.NOT_IMPLEMENTED, "E-HUB-109",
                    "이 인증 제공자(" + spi.get().code() + ")는 리다이렉트형이 아니라 코어 로그인 프런트가 지원하지 않습니다.", cid);
        }
        log.info("[HandoffLogin] 제공자 시작: req={} provider={} tx={} cid={}", req.requestId(), spi.get().code(), startResult.txId(), cid);
        return redirect(startResult.redirectUrl());
    }

    // ── ③ 제공자에서 복귀 ─────────────────────────────────────────────────────

    @GetMapping("/continue")
    public ResponseEntity<String> resume(@RequestParam(PARAM_REQ) String requestId,
                                         @RequestParam Map<String, String> allParams,
                                         HttpServletRequest request,
                                         HttpServletResponse response) {
        Optional<HandoffLoginRequest> found = store.find(requestId);
        if (found.isEmpty()) {
            return expiredPage(null);
        }
        HandoffLoginRequest req = found.get();
        String cid = req.correlationId();
        CorrelationIdHolder.set(cid);

        // 2.0 fix-8: 다른 브라우저가 연 복귀 주소로는 세션을 만들지도, 있던 세션을 끝내지도 않는다(4차 점검 H2 — 로그인 CSRF).
        // 인증 수단의 결과(1회용 값)도 꺼내지 않는다 — 시작한 브라우저가 뒤에 올 수 있다
        if (!binding.owns(request, req)) {
            log.warn("[HandoffLogin] 다른 브라우저의 복귀 — 거절: req={} cid={}", req.requestId(), cid);
            return otherBrowserPage(cid);
        }

        Optional<FeSession> session = currentSession(request);
        if (session.isPresent() && usable(req, session.get())) {
            return complete(req, session.get(), cid, request);
        }
        if (req.isBrokerProvider()) {
            // 브로커 콜백이 쿠키를 심었어야 한다 — 없으면 로그인이 완료되지 않은 것
            return errorPage(HttpStatus.UNAUTHORIZED, PlatformErrorCode.IDO_SESSION_NOT_FOUND.getCode(),
                    "로그인이 완료되지 않았습니다. 처음부터 다시 시도하세요.", cid);
        }
        if (req.providerCode() == null || req.txId() == null) {
            return errorPage(HttpStatus.BAD_REQUEST, "E-HUB-400", "인증이 시작되지 않은 요청입니다.", cid);
        }
        Map<String, String> params = new LinkedHashMap<>(allParams);
        params.remove(PARAM_REQ);
        IdentityLoginService.Completed done;
        try {
            done = identityLoginService.complete(req.providerCode(), req.txId(), params, cid);
        } catch (PlatformException e) {
            log.warn("[HandoffLogin] 인증 실패: req={} provider={} code={} cid={}", req.requestId(), req.providerCode(), e.getErrorCode(), cid);
            return errorPage(e.getErrorCode().getHttpStatus(), e.getErrorCode().getCode(), "본인인증에 실패했습니다.", cid);
        }
        // 수준을 말하지 않는 인증 수단의 결과는 가장 낮은 수준으로 본다(2.0 fix-17). 종전에는 요청이 청한 수준을 대신 적었다 —
        // 청한 수준은 요청의 level 과 서비스의 최소 수준에서 나오므로, 수단이 말하지 않은 수준을 세션에 적게 된다
        String level = done.identity().level() != null ? done.identity().level().name() : AuthResult.AuthLevel.L1.name();
        FeSession fe = null;
        if (session.isPresent()) {
            // 여기까지 왔다면 표준 OIDC 의 재인증이다(세션이 조건에 맞지 않았다). 같은 사람이면 세션을 잇고(sid 유지 · 인증 시각 갱신),
            // 다른 사람이 인증했거나 이어 쓸 수 없는 세션이면 그 세션을 끝내고 새로 만든다 — 앞 사람의 세션을 이어 쓰지 않는다
            FeSession old = session.get();
            if (old.getSid() != null && done.qimUserId().equals(old.getQimUserId())) {
                fe = feSessionService.reauthenticated(old.getFeSessionId(), done.identity().txId(), level, req.providerCode()).orElse(null);
            }
            if (fe == null) {
                feSessionService.expire(old.getFeSessionId(), FeSessionEnded.REAUTH_OTHER_USER);
            }
        }
        if (fe == null) {
            // 2.0: 인증 수단을 세션에 남긴다 — 이 세션을 다른 서비스가 이어 쓸 때(SSO)도 어떤 수단으로 인증했는지 안다
            fe = feSessionService.create(done.qimUserId(), done.identity().txId(), level, null, req.providerCode());
            response.addHeader(HttpHeaders.SET_COOKIE, FeSessionCookie.build(fe.getFeSessionId()).toString());
        }
        log.info("[HandoffLogin] 로그인 완료 → FE 세션: req={} provider={} newUser={} cid={}",
                req.requestId(), req.providerCode(), done.newUser(), cid);
        return complete(req, fe, cid, request);
    }

    // ── ③′ 동의 (1.1 동의 카탈로그, 플랜 §5 #8) ──────────────────────────────────

    /**
     * 동의 화면의 form POST — {@code req}, {@code agree=<versionId>}(여러 개), {@code decline=1}.
     * 기록 대상은 서버가 다시 계산한 미동의 목록 안의 항목만이다(브라우저가 임의 versionId 를 보내도 기록되지 않는다).
     */
    @PostMapping(value = "/consent", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<String> consent(@RequestParam(PARAM_REQ) String requestId,
                                          @RequestParam(value = "agree", required = false) List<String> agree,
                                          @RequestParam(value = "decline", required = false) String decline,
                                          HttpServletRequest request) {
        Optional<HandoffLoginRequest> found = store.find(requestId);
        if (found.isEmpty()) {
            return expiredPage(null);
        }
        HandoffLoginRequest req = found.get();
        String cid = req.correlationId();
        CorrelationIdHolder.set(cid);
        if (!binding.owns(request, req)) {
            return otherBrowserPage(cid);
        }

        Optional<FeSession> session = currentSession(request);
        if (session.isEmpty()) {
            return errorPage(HttpStatus.UNAUTHORIZED, PlatformErrorCode.IDO_SESSION_NOT_FOUND.getCode(),
                    "로그인 세션이 없습니다. 처음부터 다시 시도하세요.", cid);
        }
        FeSession fe = session.get();
        // 2.0 fix-8: 동의의 답은 동의 화면을 본 세션에서 온 것만 받는다(4차 점검 M6). 화면은 세션이 조건(prompt · max_age · 인증 수준)에
        // 맞은 뒤에만 그려진다 — 인증 화면에 서 있는 요청에 답만 보내 결과 전달로 건너뛰지 못한다
        if (req.consentAskedOf() == null
                || !CryptoProviders.current().constantTimeEquals(req.consentAskedOf(), LoginBrowserBinding.hash(fe.getFeSessionId()))) {
            log.warn("[HandoffLogin] 동의 화면을 거치지 않은 제출 — 거절: req={} cid={}", req.requestId(), cid);
            return errorPage(HttpStatus.FORBIDDEN, "E-HUB-400", "동의 화면을 거치지 않은 제출입니다. 서비스에서 처음부터 다시 시도하세요.", cid);
        }
        List<ConsentItem> missing;
        try {
            missing = missingConsents(req, fe, cid);
        } catch (PlatformException e) {
            return consentUnavailable(req, e, cid, true);
        }

        if (decline != null && !decline.isBlank()) {
            store.delete(req.requestId());
            auditConsent(AUDIT_CONSENT_DECLINED, req, fe, missing, AdminAuthFilter.clientIp(request), cid);
            log.info("[HandoffLogin] 동의 거부 → 콜백: req={} service={} cid={}", req.requestId(), req.agencyCode(), cid);
            if (req.usesOidc()) {
                return proceed(oidcLogin.refuse(req, OidcLoginOutcome.ACCESS_DENIED, PlatformErrorCode.IDO_CONSENT_DECLINED, cid));
            }
            Map<String, String> q = new LinkedHashMap<>();
            q.put("error", PlatformErrorCode.IDO_CONSENT_DECLINED.getCode());
            q.put("error_description", PlatformErrorCode.IDO_CONSENT_DECLINED.getDefaultMessage());
            return redirect(appendQuery(req.callbackUrl(), q, req.state()));
        }

        Set<String> agreed = agree == null ? Set.of() : new HashSet<>(agree);
        boolean requiredLeft = missing.stream().anyMatch(i -> i.required() && !agreed.contains(i.versionId()));
        if (requiredLeft) {
            return consentPage(req, fe, missing, "필수 항목에 모두 동의해야 계속할 수 있습니다.");
        }
        List<ConsentItem> toRecord = missing.stream().filter(i -> agreed.contains(i.versionId())).toList();
        String ip = AdminAuthFilter.clientIp(request);
        try {
            for (ConsentItem it : toRecord) {
                consentClient.agree(fe.getQimUserId(), it.versionId(), it.consentType(), "LOGIN_FRONT:" + req.agencyCode(), ip, cid);
            }
        } catch (PlatformException e) {
            log.warn("[HandoffLogin] 동의 기록 실패: req={} service={} code={} cid={}", req.requestId(), req.agencyCode(), e.getErrorCode().getCode(), cid);
            return errorPage(e.getErrorCode().getHttpStatus(), e.getErrorCode().getCode(),
                    "동의를 기록하지 못해 로그인을 진행할 수 없습니다. 잠시 후 다시 시도하세요.", cid);
        }
        if (!toRecord.isEmpty()) {
            auditConsent(AUDIT_CONSENT_AGREED, req, fe, toRecord, ip, cid);
        }
        log.info("[HandoffLogin] 동의 기록 → 발급: req={} service={} agreed={} cid={}", req.requestId(), req.agencyCode(), toRecord.size(), cid);
        return issue(req, fe, cid, ip, true);
    }

    /**
     * 프로파일 {@code consent.enabled} 인 서비스의 미동의 카탈로그 항목(플랫폼 공통 포함 여부는 {@code includePlatform}).
     * 꺼져 있으면 빈 목록. registry 장애는 {@link PlatformException}(E-HUB-106) 으로 올라온다.
     */
    private List<ConsentItem> missingConsents(HandoffLoginRequest req, FeSession fe, String cid) {
        ServiceProfile.Consent consent = serviceProfileService.find(req.agencyCode()).map(ServiceProfile::consent).orElse(null);
        if (consent == null || !consent.enabledOrFalse()) {
            return List.of();
        }
        List<ConsentItem> missing = consentClient.missing(fe.getQimUserId(), req.agencyCode(), cid);
        if (!consent.includePlatformOrTrue()) {
            missing = missing.stream().filter(i -> !i.platformItem()).toList();
        }
        return missing;
    }

    private ResponseEntity<String> consentPage(HandoffLoginRequest req, FeSession fe, List<ConsentItem> missing, String error) {
        // 이 화면을 본 세션을 요청에 적는다 — 답은 이 세션에서 온 것만 받는다(consent)
        String askedOf = LoginBrowserBinding.hash(fe.getFeSessionId());
        if (!askedOf.equals(req.consentAskedOf())) {
            store.save(req.toBuilder().consentAskedOf(askedOf).build());
        }
        String serviceName = agencyMetaRepository.findByCode(req.agencyCode()).map(AgencyMeta::getOfficialName).orElse(req.agencyCode());
        String action = publicUrl + "/api/v1/handoff/login/consent";
        if (!req.usesOidc()) {
            allowCallbackFormAction(req.callbackUrl());   // 표준 OIDC 는 form 제출 뒤 중간 화면으로 사슬을 끊는다(LoginPages.proceed) — 출처를 더하지 않는다
        }
        return html(HttpStatus.OK, LoginPages.consent(serviceName, action, req.requestId(), missing, error));
    }

    /**
     * 1.1.1 G2-4 — 동의 화면의 CSP {@code form-action} 에 기관 콜백 출처를 더한다. Chromium 은 form POST 뒤의 302 대상에도
     * {@code form-action} 을 적용해서, {@code 'self'} 만으로는 "동의하고 계속"·"동의하지 않음" 뒤 콜백 복귀가 막혔다(화면이 그대로 남는다).
     * {@link SecurityHeadersFilter} 가 체인 앞에서 넣은 헤더를 덮어쓴다(필터가 꺼져 있으면 헤더가 없으니 아무것도 하지 않는다).
     */
    private static void allowCallbackFormAction(String callbackUrl) {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (!(attrs instanceof ServletRequestAttributes sra) || sra.getResponse() == null) return;
        HttpServletResponse response = sra.getResponse();
        String updated = SecurityHeadersFilter.allowFormActionOrigin(response.getHeader("Content-Security-Policy"), callbackUrl);
        if (updated != null) response.setHeader("Content-Security-Policy", updated);
    }

    /**
     * 동의 상태를 확인할 수 없으면 발급하지 않는다(fail-secure). Handoff 는 콜백으로 보내지도 않는다(오류 화면).
     * 표준 OIDC 는 RP 에 "잠시 뒤 다시" 로 돌려준다 — {@code prompt=none} 처럼 화면을 보일 수 없는 요청도 답을 받아야 한다.
     */
    private ResponseEntity<String> consentUnavailable(HandoffLoginRequest req, PlatformException e, String cid, boolean afterFormPost) {
        log.warn("[HandoffLogin] 동의 확인 실패: req={} service={} code={} cid={}", req.requestId(), req.agencyCode(), e.getErrorCode().getCode(), cid);
        if (req.usesOidc()) {
            String back = oidcLogin.refuse(req, OidcLoginOutcome.TEMPORARILY_UNAVAILABLE, e.getErrorCode(), cid);
            return afterFormPost ? proceed(back) : redirect(back);
        }
        return errorPage(e.getErrorCode().getHttpStatus(), e.getErrorCode().getCode(),
                "동의 상태를 확인할 수 없어 로그인을 진행할 수 없습니다. 잠시 후 다시 시도하세요.", cid);
    }

    private void auditConsent(String action, HandoffLoginRequest req, FeSession fe, List<ConsentItem> items, String ip, String cid) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("via", "LOGIN_FRONT");
        meta.put("versionIds", items.stream().map(ConsentItem::versionId).toList());
        meta.put("consentTypes", items.stream().map(ConsentItem::consentType).toList());
        auditLogPublisher.publish(AuditLogPublisher.AuditEntry.builder()
                .eventCategory(AuditLogEvent.CATEGORY_MEMBER)
                .eventAction(action)
                .actorType(AuditLogEvent.ACTOR_USER)
                .actorId(fe.getQimUserId())
                .resourceType("CONSENT")
                .resourceId(req.agencyCode())
                .agencyCode(req.agencyCode())
                .correlationId(cid)
                .sourceIp(ip)
                .outcome(AuditLogEvent.OUTCOME_SUCCESS)
                .metadata(meta)
                .build());
    }

    // ── ④ 발급 → 콜백 ─────────────────────────────────────────────────────────

    /** 발급 전 동의 관문 — 필수 미동의 항목이 있으면 동의 화면(요청 상태는 유지), 아니면 발급 */
    private ResponseEntity<String> complete(HandoffLoginRequest req, FeSession fe, String cid, HttpServletRequest request) {
        List<ConsentItem> missing;
        try {
            missing = missingConsents(req, fe, cid);
        } catch (PlatformException e) {
            return consentUnavailable(req, e, cid, false);
        }
        if (missing.stream().anyMatch(ConsentItem::required)) {
            if (req.usesOidc() && req.oidc().promptNone()) {
                return redirect(oidcLogin.refuse(req, OidcLoginOutcome.CONSENT_REQUIRED, null, cid));   // 화면을 보일 수 없다
            }
            log.info("[HandoffLogin] 동의 필요: req={} service={} missing={} cid={}", req.requestId(), req.agencyCode(), missing.size(), cid);
            return consentPage(req, fe, missing, null);
        }
        return issue(req, fe, cid, AdminAuthFilter.clientIp(request), false);
    }

    /**
     * 마지막 걸음 — 결과를 요청한 쪽으로 돌려보낸다. Handoff: 티켓을 만들어 기관 콜백으로. 표준 OIDC: 정책을 평가한 결과를 1회용 코드에 묶어 gate 콜백으로.
     *
     * @param afterFormPost 동의 화면의 form 제출에서 왔는가 — 표준 OIDC 는 그때 302 대신 중간 화면으로 넘긴다({@link LoginPages#proceed})
     */
    private ResponseEntity<String> issue(HandoffLoginRequest req, FeSession fe, String cid, String sourceIp, boolean afterFormPost) {
        if (req.usesOidc()) {
            String back = oidcLogin.approve(req, fe, sourceIp, cid);
            return afterFormPost ? proceed(back) : redirect(back);
        }
        store.delete(req.requestId());   // 1회 — 새로고침으로 두 번 발급하지 않는다
        AuthResult.AuthLevel level = AuthResult.AuthLevel.parseOrDefault(fe.getAuthLevel(), AuthResult.AuthLevel.L1);
        String providerCode = req.providerCode() == null ? "SESSION"
                : req.isBrokerProvider() ? req.brokerName().toUpperCase(Locale.ROOT) : req.providerCode();
        HandoffIssueCommand cmd = HandoffIssueCommand.builder()
                .correlationId(cid)
                .agencyCode(req.agencyCode())
                .qimUserId(fe.getQimUserId())
                .authResultId(fe.getAuthResultId() != null ? fe.getAuthResultId() : "fe:" + fe.getFeSessionId())
                .authLevel(level)
                .providerCode(providerCode)
                .callbackUrl(req.callbackUrl())
                .redirectUri(req.callbackUrl())
                .build();
        try {
            HandoffTicket ticket = handoffService.issue(cmd);
            feSessionPolicyEnforcer.loggedIn(fe, req.agencyCode(), cid);     // 그 서비스의 유휴 시계 · 동시 세션(2.0 fix-14)
            log.info("[HandoffLogin] 발급 → 콜백: req={} service={} ticket={} cid={}", req.requestId(), req.agencyCode(), ticket.getTicketId(), cid);
            return redirect(appendQuery(req.callbackUrl(), Map.of("ticketId", ticket.getTicketId()), req.state()));
        } catch (PlatformException e) {
            // 정책 거부(E-HUB-120 등)는 기관이 처리할 수 있게 콜백으로 돌려준다 — 콜백은 화이트리스트 검증을 이미 지났다
            log.info("[HandoffLogin] 발급 거부 → 콜백: req={} service={} code={} cid={}", req.requestId(), req.agencyCode(), e.getErrorCode().getCode(), cid);
            Map<String, String> q = new LinkedHashMap<>();
            q.put("error", e.getErrorCode().getCode());
            q.put("error_description", e.getErrorCode().getDefaultMessage());
            return redirect(appendQuery(req.callbackUrl(), q, req.state()));
        }
    }

    // ── helpers ─────────────────────────────────────────────────────────────

    private Optional<FeSession> currentSession(HttpServletRequest request) {
        String id = FeSessionCookie.read(request);
        return id == null ? Optional.empty() : feSessionService.findById(id);
    }

    /** @param brokers 브로커(외부 IdP 중계)도 넣는가 — 표준 OIDC 로그인에는 넣지 않는다 */
    private List<LoginPages.ProviderLink> providerLinks(String requestId, boolean brokers) {
        List<LoginPages.ProviderLink> links = new ArrayList<>();
        String base = publicUrl + "/api/v1/handoff/login/start?" + PARAM_REQ + "=" + requestId + "&provider=";
        for (IdentityVerificationProvider p : providerRegistry.all()) {
            String label = LocalPasswordProvider.CODE.equals(p.code()) ? "아이디 · 비밀번호" : p.code() + " (" + p.level() + ")";
            links.add(new LoginPages.ProviderLink(p.code(), label, base + p.code()));
        }
        for (String b : brokers ? brokerProviders : List.<String>of()) {
            String code = HandoffLoginRequest.BROKER_PREFIX + b;
            links.add(new LoginPages.ProviderLink(code, b, base + code));
        }
        return links;
    }

    /**
     * 기관 콜백에 결과와 {@code state} 를 붙인다. {@code state} 는 기관이 준 불투명 값이다 — 무슨 글자가 들었든 받는 쪽에서 그대로 읽혀야 한다
     * (더하기 · 중괄호 · 한글). 화이트리스트를 지난 콜백 주소는 다시 인코딩하지 않는다({@link RegisteredUrl}).
     */
    static String appendQuery(String url, Map<String, String> params, String state) {
        Map<String, String> query = new LinkedHashMap<>(params);
        if (state != null && !state.isBlank()) query.put("state", state);
        return RegisteredUrl.withQuery(url, query);
    }

    // ── 브로커에서 돌아오는 길의 안내 화면 (2.0 fix-16 — 4차 점검 M9, BrokerReturn) ─────────────────

    /**
     * 브로커 로그인은 끝났는데 돌아갈 서비스가 없다 — 로그인 프런트를 거치지 않고 브로커를 바로 열었거나, 받지 않는 귀환 주소를 댔다.
     * 종전에는 {@code /conversion/complete}(설치본에 없는 회원 포털의 경로)로 보냈다.
     */
    @GetMapping("/signed-in")
    public ResponseEntity<String> signedIn() {
        return html(HttpStatus.OK, LoginPages.signedIn());
    }

    /**
     * 브로커 로그인을 끝내지 못했다. 코드와 추적 ID 는 꼴이 맞을 때만 보인다 — 주소에 적힌 글자를 화면에 그대로 싣지 않는다
     * (이 주소는 누구나 지어 열 수 있다).
     */
    @GetMapping("/failed")
    public ResponseEntity<String> failed(@RequestParam(value = "code", required = false) String code,
                                         @RequestParam(value = "cid", required = false) String cid) {
        return errorPage(HttpStatus.BAD_REQUEST, BrokerReturn.token(code, "LOGIN_FAILED"),
                "로그인을 끝내지 못했습니다. 이용하려던 서비스에서 처음부터 다시 시도하세요.", BrokerReturn.token(cid, null));
    }

    private static ResponseEntity<String> redirect(String url) {
        HttpHeaders h = new HttpHeaders();
        h.setLocation(URI.create(url));
        h.setCacheControl("no-store");
        return ResponseEntity.status(HttpStatus.FOUND).headers(h).build();
    }

    /** form 제출 뒤 다른 출처로 — 302 가 아니라 중간 화면으로 넘긴다({@link LoginPages#proceed}) */
    private static ResponseEntity<String> proceed(String url) {
        return html(HttpStatus.OK, LoginPages.proceed(url));
    }

    private static ResponseEntity<String> html(HttpStatus status, String body) {
        return ResponseEntity.status(status).contentType(new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8))
                .header(HttpHeaders.CACHE_CONTROL, "no-store").body(body);
    }

    private static ResponseEntity<String> errorPage(HttpStatus status, String code, String message, String cid) {
        return html(status, LoginPages.error(code, message, cid));
    }

    /** 요청을 시작한 브라우저가 아니다 — 무엇도 바꾸지 않고 끝낸다(요청은 그대로 둔다. 시작한 브라우저가 이어 갈 수 있다). */
    private static ResponseEntity<String> otherBrowserPage(String cid) {
        return errorPage(HttpStatus.GONE, "E-HUB-400", "이 브라우저에서 시작한 로그인이 아닙니다. 서비스에서 처음부터 다시 시도하세요.", cid);
    }

    private static ResponseEntity<String> expiredPage(String cid) {
        return errorPage(HttpStatus.GONE, "E-HUB-400", "로그인 요청이 만료됐거나 이미 처리됐습니다. 처음부터 다시 시도하세요.", cid);
    }
}
