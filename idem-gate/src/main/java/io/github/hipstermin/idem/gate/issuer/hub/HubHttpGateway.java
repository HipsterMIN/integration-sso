package io.github.hipstermin.idem.gate.issuer.hub;

import io.github.hipstermin.idem.common.internal.InternalSignature;
import io.github.hipstermin.idem.common.json.JsonNodes;
import io.github.hipstermin.idem.gate.issuer.audit.IssuerAuditEvent;
import io.github.hipstermin.idem.gate.issuer.login.UserLogin;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestOperations;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 발급 엔진이 hub 에 묻는 것의 실제 구현 — 내부 서명을 단 내부 API 호출({@code docs/oidc-issuer-design.md} §4, 2.0 PR-2.0-2d-3).
 *
 * <p><b>닫힌 쪽으로 실패한다.</b> hub 에 닿지 않거나, 서명이 거절되거나, 알 수 없는 답이 오면 {@link HubUnavailableException} 이다 —
 * "그런 client 는 없다" · "로그인이 끝났다" 로 읽지 않는다. hub 가 그렇게 말한 것만 그렇게 읽는다(client 없음 = 404, 코드 모름 = 404,
 * 재판정 거부 = {@code allowed=false} 이고 {@code temporary} 가 아님).
 *
 * <p>client 는 짧게 기억한다({@code idem.gate.issuer.hub.client-cache-ttl}, 기본 5초). 인가 요청과 토큰 요청은 client 를 여러 번 묻는다.
 * 길게 두지 않는 이유: secret 을 회전한 직후 RP 가 새 secret 을 쓰면, 옛 해시를 기억하는 동안은 거절된다.
 */
public class HubHttpGateway implements HubGateway {

    private static final Logger log = LoggerFactory.getLogger(HubHttpGateway.class);
    /** 서비스 코드의 꼴(프로파일 스키마) — 밖의 값은 hub 에 묻지 않는다. 주소의 경로에 들어가는 값이다 */
    private static final Pattern CLIENT_ID = Pattern.compile("^[A-Za-z0-9_\\-]{2,50}$");
    private static final int CACHE_MAX = 1_000;

    private final RestOperations http;
    private final ObjectMapper json;
    private final Clock clock;
    private final String baseUrl;
    private final byte[] secret;
    private final Duration clientCacheTtl;
    private final Map<String, CachedClient> clients = new ConcurrentHashMap<>();

    private record CachedClient(Optional<OidcClient> client, Instant until) {
    }

    public HubHttpGateway(RestOperations http, ObjectMapper json, Clock clock, String baseUrl, String internalSigSecret,
                          Duration clientCacheTtl) {
        if (internalSigSecret == null || internalSigSecret.isBlank()) {
            throw new IllegalStateException("발급 엔진을 켰는데 hub 와 나누는 내부 서명 비밀(idem.gate.hub.internal-sig-secret — "
                    + "환경변수 IDEM_HUB_INTERNAL_SIG_SECRET)이 비어 있다. hub 가 모든 요청을 거절한다");
        }
        this.http = http;
        this.json = json;
        this.clock = clock;
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.secret = internalSigSecret.getBytes(StandardCharsets.UTF_8);
        this.clientCacheTtl = clientCacheTtl == null || clientCacheTtl.isNegative() ? Duration.ZERO : clientCacheTtl;
    }

    // ── client ──────────────────────────────────────────────────────────────────

    @Override
    public Optional<OidcClient> findClient(String clientId) {
        if (clientId == null || !CLIENT_ID.matcher(clientId).matches()) return Optional.empty();
        Instant now = clock.instant();
        CachedClient cached = clients.get(clientId);
        if (cached != null && now.isBefore(cached.until())) return cached.client();

        Optional<OidcClient> found = fetchClient(clientId);
        if (!clientCacheTtl.isZero()) {
            if (clients.size() >= CACHE_MAX) {
                clients.values().removeIf(c -> !now.isBefore(c.until()));
                if (clients.size() >= CACHE_MAX) clients.clear();       // 없는 client_id 를 쏟아 붓는 요청이 기억을 채우지 못한다
            }
            clients.put(clientId, new CachedClient(found, now.plus(clientCacheTtl)));
        }
        return found;
    }

    private Optional<OidcClient> fetchClient(String clientId) {
        Answer answer = call(HttpMethod.GET, "/api/internal/v1/oidc/clients/" + clientId, null);
        if (answer.status() == 404) return Optional.empty();
        JsonNode body = answer.okBody("client 조회");
        if (!clientId.equals(text(body, "clientId"))) {
            throw new HubUnavailableException("client 조회: 물은 것과 다른 client 가 왔다");
        }
        JsonNode active = body.path("active");
        // PKCE 는 hub 가 끈다고 말한 서비스에서만 꺼진다 — 값이 없거나 불 값이 아니면 요구한다(닫힌 쪽)
        JsonNode pkce = body.path("requirePkce");
        boolean requirePkce = !(pkce.isBoolean() && !pkce.booleanValue());
        return Optional.of(new OidcClient(clientId, active.isBoolean() && active.booleanValue(), texts(body.path("secretHashes")),
                new LinkedHashSet<>(texts(body.path("redirectUris"))), text(body, "clientAuthMethod"), text(body, "backchannelLogoutUri"),
                new LinkedHashSet<>(texts(body.path("postLogoutRedirectUris"))), requirePkce));
    }

    // ── 로그인 ──────────────────────────────────────────────────────────────────

    @Override
    public String startLogin(LoginStart start) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("tx", start.tx());
        request.put("clientId", start.clientId());
        request.put("prompt", new ArrayList<>(start.prompt()));
        if (start.maxAge() != null) request.put("maxAge", start.maxAge());
        request.put("acrValues", start.acrValues());
        JsonNode body = call(HttpMethod.POST, "/api/internal/v1/oidc/login-requests", request).okBody("로그인 요청 등록");
        String loginUrl = text(body, "loginUrl");
        if (loginUrl == null || !(loginUrl.startsWith("https://") || loginUrl.startsWith("http://"))) {
            throw new HubUnavailableException("로그인 요청 등록: 로그인 프런트의 주소가 오지 않았다");
        }
        return loginUrl;
    }

    @Override
    public LoginOutcome consumeLogin(String tx, String code) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("tx", tx);
        request.put("code", code);
        Answer answer = call(HttpMethod.POST, "/api/internal/v1/oidc/login-results", request);
        if (answer.status() == 404) throw new UnknownLoginCodeException("hub 가 모르는 코드다(없거나 이미 썼거나 다른 왕복의 것)");
        JsonNode body = answer.okBody("로그인 결과 수령");
        JsonNode login = body.path("login");
        String error = text(body, "error");
        if (login.isObject() == (error != null)) {
            throw new HubUnavailableException("로그인 결과 수령: 로그인 사실과 오류 가운데 하나만 와야 한다");
        }
        if (error != null) return LoginOutcome.error(error, text(body, "errorDescription"));
        try {
            return LoginOutcome.success(new UserLogin(text(login, "userId"), text(login, "subject"),
                    text(login, "serviceCode"), text(login, "authLevel"), text(login, "providerCode"),
                    Instant.parse(String.valueOf(text(login, "authTime"))), text(login, "sid")));
        } catch (RuntimeException e) {       // 빠진 항목 · 읽을 수 없는 시각 — 반쪽짜리 로그인 사실로 토큰을 만들지 않는다
            throw new HubUnavailableException("로그인 결과 수령: 로그인 사실이 온전하지 않다 (" + e.getClass().getSimpleName() + ")");
        }
    }

    // ── 재판정 ──────────────────────────────────────────────────────────────────

    @Override
    public AccessCheck checkAccess(String clientId, UserLogin login, boolean touch) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("clientId", clientId);
        request.put("userId", login.userId());
        request.put("sid", login.sid());
        request.put("touch", touch);
        JsonNode body = call(HttpMethod.POST, "/api/internal/v1/oidc/access", request).okBody("재판정");
        if (!body.path("allowed").isBoolean()) throw new HubUnavailableException("재판정: 답을 읽을 수 없다");
        if (body.path("allowed").booleanValue()) {
            Map<String, Object> claims = new LinkedHashMap<>();
            JsonNode node = body.path("claims");
            if (node.isObject()) {
                for (String name : node.propertyNames()) claims.put(name, json.convertValue(node.get(name), Object.class));
            }
            return AccessCheck.allowed(claims);
        }
        String denyCode = text(body, "denyCode");
        if (JsonNodes.asBoolean(body.path("temporary"), false)) {
            // 의존 시스템 장애 같은 "다시 해 보면 될 수 있는" 거부 — 로그인이 끝났다고 답하면 RP 가 세션을 버린다
            throw new HubUnavailableException("재판정: hub 가 지금은 판정하지 못한다 (" + denyCode + ")");
        }
        return AccessCheck.denied(denyCode);
    }

    // ── 로그아웃 ────────────────────────────────────────────────────────────────

    @Override
    public String startLogout(LogoutStart start) {
        Map<String, Object> request = new LinkedHashMap<>();
        if (start.clientId() != null) request.put("clientId", start.clientId());
        if (start.sid() != null) request.put("sid", start.sid());
        if (start.postLogoutRedirectUri() != null) request.put("postLogoutRedirectUri", start.postLogoutRedirectUri());
        if (start.state() != null) request.put("state", start.state());
        Answer answer = call(HttpMethod.POST, "/api/internal/v1/oidc/logout-requests", request);
        if (answer.status() == 400) throw new LogoutRefusedException("hub 가 로그아웃 요청을 받아들이지 않았다");
        String logoutUrl = text(answer.okBody("로그아웃 요청 등록"), "logoutUrl");
        if (logoutUrl == null || !(logoutUrl.startsWith("https://") || logoutUrl.startsWith("http://"))) {
            throw new HubUnavailableException("로그아웃 요청 등록: 로그아웃 프런트의 주소가 오지 않았다");
        }
        return logoutUrl;
    }

    // ── 감사 ─────────────────────────────────────────────────────────────

    @Override
    public void recordAudit(List<IssuerAuditEvent> events) {
        if (events.isEmpty()) return;
        List<Map<String, Object>> items = new ArrayList<>();
        for (IssuerAuditEvent event : events) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", event.id());
            item.put("occurredAt", event.occurredAt().toString());
            item.put("action", event.action());
            item.put("outcome", event.success() ? "SUCCESS" : "FAILURE");
            item.put("actorType", event.actorType());
            if (event.actorId() != null) item.put("actorId", event.actorId());
            if (event.resourceType() != null) item.put("resourceType", event.resourceType());
            if (event.resourceId() != null) item.put("resourceId", event.resourceId());
            if (event.clientId() != null) item.put("clientId", event.clientId());
            if (event.sourceIp() != null) item.put("sourceIp", event.sourceIp());
            if (event.detail() != null) item.put("detail", event.detail());
            if (!event.metadata().isEmpty()) item.put("metadata", event.metadata());
            items.add(item);
        }
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("events", items);
        Answer answer = call(HttpMethod.POST, "/api/internal/v1/oidc/audit-events", request);
        if (answer.status() == 400) throw new AuditRejectedException("hub 가 감사 사건의 묶음을 읽지 못했다");
        if (answer.status() != 200) throw new HubUnavailableException("감사 전달: hub 의 답이 이상하다 (" + answer.status() + ")");
    }

    // ── 호출 ────────────────────────────────────────────────────────────────────

    /** hub 의 답 — 상태와 본문. 2xx · 400 · 404 만 여기까지 온다(그 밖은 {@link HubUnavailableException}). */
    private record Answer(int status, JsonNode body) {
        JsonNode okBody(String what) {
            if (status != 200 || body == null || !body.isObject()) throw new HubUnavailableException(what + ": hub 의 답이 이상하다 (" + status + ")");
            return body;
        }
    }

    private Answer call(HttpMethod method, String path, Map<String, Object> request) {
        // 상관관계 ID 는 추적에만 쓴다 — 서명(2.0 fix-12)은 요청 그 자체를 묶는다: 받는 쪽 · 메서드 · 경로 · 시각 · 1회용 값 · 본문의 해시
        String cid = UUID.randomUUID().toString();
        URI target = URI.create(baseUrl + path);
        byte[] payload = request == null ? null : json.writeValueAsBytes(request);          // 서명한 바이트 그대로 보낸다
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Correlation-Id", cid);
        String query = target.getRawQuery();
        InternalSignature.headers(secret, InternalSignature.GATE, InternalSignature.HUB, method.name(),
                target.getRawPath() + (query == null ? "" : "?" + query), payload, clock.instant()).forEach(headers::set);
        headers.setAccept(List.of(MediaType.APPLICATION_JSON));
        if (payload != null) headers.setContentType(MediaType.APPLICATION_JSON);
        try {
            ResponseEntity<String> res = http.exchange(target, method, new HttpEntity<>(payload, headers), String.class);
            requireHub(res.getHeaders(), method, path, res.getStatusCode().value(), cid);
            return new Answer(res.getStatusCode().value(), parse(res.getBody()));
        } catch (HttpStatusCodeException e) {
            int status = e.getStatusCode().value();
            if (status == 404 || status == 400) {
                // 404 · 400 은 부른 쪽이 뜻을 안다(client 없음 · 코드 모름 · 로그아웃 요청의 거절 · 읽지 못한 감사 묶음). hub 가 그렇게 말했을 때만
                // 그 뜻으로 읽는다 — 사이의 다른 것(잘못 가리킨 주소 · 인그레스의 기본 백엔드)이 낸 404 를 "그런 client 는 없다" 로 읽으면
                // 배달할 줄을 지우고, 400 을 "읽지 못했다" 로 읽으면 감사 사건을 지운다
                requireHub(e.getResponseHeaders(), method, path, status, cid);
                if (status == 400) log.warn("hub 가 요청을 받지 않았다: {} {} → 400 (cid={})", method, path, cid);
                return new Answer(status, null);
            }
            log.warn("hub 가 요청을 받지 않았다: {} {} → {} (cid={})", method, path, status, cid);
            throw new HubUnavailableException("hub 가 요청을 받지 않았다 (" + status + ")");
        } catch (RestClientException e) {
            log.warn("hub 에 닿지 않는다: {} {} (cid={}): {}", method, path, cid, e.getMessage());
            throw new HubUnavailableException("hub 에 닿지 않는다");
        }
    }

    /** 답한 것이 hub 인가 — hub 는 서명을 확인한 요청의 답에 제 이름을 붙인다({@link InternalSignature#HEADER_RESPONDER}). */
    private static void requireHub(HttpHeaders answered, HttpMethod method, String path, int status, String cid) {
        if (answered != null && InternalSignature.HUB.equals(answered.getFirst(InternalSignature.HEADER_RESPONDER))) return;
        log.warn("hub 가 아닌 것이 답했다: {} {} → {} (cid={}) — idem.gate.hub.base-url 이 hub 를 바로 가리키는지 본다", method, path, status, cid);
        throw new HubUnavailableException("hub 가 아닌 것이 답했다 (" + status + ")");
    }

    private JsonNode parse(String body) {
        if (body == null || body.isBlank()) return null;
        try {
            return json.readTree(body);
        } catch (RuntimeException e) {
            throw new HubUnavailableException("hub 의 답을 읽을 수 없다");
        }
    }

    /** 글자 값만 — 없거나 null 이거나 글자가 아니면 null */
    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return JsonNodes.isTextual(value) ? JsonNodes.asText(value) : null;
    }

    private static List<String> texts(JsonNode array) {
        List<String> values = new ArrayList<>();
        if (array.isArray()) array.forEach(node -> { if (JsonNodes.isTextual(node)) values.add(JsonNodes.asText(node)); });
        return values;
    }

    /** 살아 있는 기억의 수(시험용). */
    int cachedClients() {
        return clients.size();
    }
}
