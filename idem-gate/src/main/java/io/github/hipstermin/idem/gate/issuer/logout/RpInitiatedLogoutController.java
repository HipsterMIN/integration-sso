package io.github.hipstermin.idem.gate.issuer.logout;

import io.github.hipstermin.idem.gate.issuer.IssuerProperties;
import io.github.hipstermin.idem.gate.issuer.hub.HubGateway;
import io.github.hipstermin.idem.gate.issuer.hub.HubUnavailableException;
import io.github.hipstermin.idem.gate.issuer.hub.LogoutRefusedException;
import io.github.hipstermin.idem.gate.issuer.hub.LogoutStart;
import io.github.hipstermin.idem.gate.issuer.hub.OidcClient;
import io.github.hipstermin.idem.gate.issuer.key.IdemJwtDecoder;
import io.github.hipstermin.idem.gate.issuer.key.SigningKeyRegistry;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

/**
 * RP 가 시작하는 로그아웃(2.0 PR-2.0-2e-3, {@code docs/oidc-issuer-design.md} §3.5 — OpenID Connect RP-Initiated Logout 1.0).
 * Discovery 의 {@code end_session_endpoint} 다. GET 과 POST 를 받는다.
 *
 * <p><b>gate 는 검증하고 넘긴다. 세션을 끝내는 것은 hub 다.</b> 세션은 hub 의 것이고 그 쿠키도 hub 의 것이다 — gate 는 이 브라우저가
 * 어느 세션인지 모른다. 그래서 검증을 지난 요청을 hub 에 등록하고 브라우저를 hub 의 로그아웃 프런트로 보낸다. 거기서 그 브라우저의
 * 세션을 끝내면(ID 토큰이 없거나 다른 세션의 것이면 먼저 묻는다) hub 의 세션 종료 통지가 이리로 돌아와 토큰을 폐기하고 RP 들에 알린다
 * (2e-1 · 2e-2). gate 가 먼저 폐기하지 않는다 — hub 에 닿지 않으면 아무것도 끝나지 않는다(반쯤 끝난 로그아웃이 없다).
 *
 * <p><b>검증</b> — 틀리면 이 화면에서 끝난다(400). 어디로도 보내지 않는다:
 * <ul>
 *   <li>{@code id_token_hint}: 우리 키로 한 서명 · {@code iss}. <b>만료된 것도 받는다</b>(RP 는 오래전에 받은 것을 낸다). ID 토큰이어야 한다 —
 *       같은 키로 서명한 액세스 토큰 · 로그아웃 토큰은 받지 않는다. 프레임워크의 로그아웃은 "저장된 마지막 ID 토큰과 글자가 같은 것" 만
 *       받는다 — refresh 로 ID 토큰이 바뀐 뒤 처음 것을 내는 RP 가 거절된다. 그래서 서명으로 본다.</li>
 *   <li>{@code client_id}: 등록된 client 여야 하고, ID 토큰이 같이 오면 그 {@code aud} 와 같아야 한다.</li>
 *   <li>{@code post_logout_redirect_uri}: 그 client 에 등록된 값과 글자까지 같아야 한다. client 를 모르면(ID 토큰도 {@code client_id} 도
 *       없으면) 대조할 것이 없다 — 돌려보내지 않고 hub 의 "로그아웃되었습니다" 화면에서 끝난다.</li>
 * </ul>
 * 주소로 온 값은 로그에 찍지 않는다(ID 토큰 · {@code state} · 돌아갈 주소).
 */
@RestController
@ConditionalOnProperty(name = "idem.gate.issuer.enabled", havingValue = "true")
public class RpInitiatedLogoutController {

    public static final String PATH = "/connect/logout";

    private static final Logger log = LoggerFactory.getLogger(RpInitiatedLogoutController.class);
    /** 서비스 코드의 꼴(프로파일 스키마) */
    private static final Pattern CLIENT_ID = Pattern.compile("^[A-Za-z0-9_\\-]{2,50}$");
    static final int MAX_HINT = 8192;
    static final int MAX_URI = 2000;
    static final int MAX_STATE = 512;

    private final HubGateway hub;
    private final IdemJwtDecoder hints;

    public RpInitiatedLogoutController(HubGateway hub, SigningKeyRegistry keys, IssuerProperties props) {
        this.hub = hub;
        this.hints = IdemJwtDecoder.forIdTokenHint(keys, props.issuer());
    }

    @RequestMapping(path = PATH, method = {RequestMethod.GET, RequestMethod.POST})
    public ResponseEntity<String> logout(HttpServletRequest request) {
        LogoutStart start;
        try {
            start = validated(request);
        } catch (Refusal refusal) {
            log.info("로그아웃 요청을 거절했다: {}", refusal.getMessage());
            return page(HttpStatus.BAD_REQUEST, refusal.getMessage());
        } catch (HubUnavailableException e) {
            return unavailable(e);
        }
        String logoutUrl;
        try {
            logoutUrl = hub.startLogout(start);
        } catch (LogoutRefusedException e) {
            log.warn("hub 가 로그아웃 요청을 받아들이지 않았다 (client={})", start.clientId() != null ? start.clientId() : "-");
            return page(HttpStatus.BAD_REQUEST, "로그아웃 요청을 받아들일 수 없습니다. 서비스에서 다시 시도하세요.");
        } catch (HubUnavailableException e) {
            return unavailable(e);
        }
        log.info("로그아웃 요청을 hub 로 넘긴다 (client={}, id_token_hint={}, 돌아갈 곳={})", start.clientId() != null ? start.clientId() : "-",
                start.sid() != null, start.postLogoutRedirectUri() != null);
        // POST 로 왔으면 303 — 브라우저가 다음 주소를 GET 으로 연다
        HttpStatus status = "POST".equalsIgnoreCase(request.getMethod()) ? HttpStatus.SEE_OTHER : HttpStatus.FOUND;
        return ResponseEntity.status(status).location(URI.create(logoutUrl)).header(HttpHeaders.CACHE_CONTROL, "no-store").build();
    }

    private LogoutStart validated(HttpServletRequest request) {
        String hint = single(request, "id_token_hint", MAX_HINT);
        String clientIdParam = single(request, "client_id", 50);
        String uri = single(request, "post_logout_redirect_uri", MAX_URI);
        String state = single(request, "state", MAX_STATE);

        String clientId = null;
        String sid = null;
        if (hint != null) {
            Jwt idToken = idToken(hint);
            clientId = idToken.getAudience().get(0);
            sid = idToken.getClaimAsString("sid");
            if (clientIdParam != null && !clientIdParam.equals(clientId)) {
                throw new Refusal("client_id 가 id_token_hint 의 것과 다릅니다.");
            }
        } else if (clientIdParam != null) {
            if (!CLIENT_ID.matcher(clientIdParam).matches()) throw new Refusal("등록되지 않은 client_id 입니다.");
            clientId = clientIdParam;
        }
        Optional<OidcClient> client = clientId == null ? Optional.empty() : hub.findClient(clientId).filter(OidcClient::active);
        if (clientIdParam != null && client.isEmpty()) throw new Refusal("등록되지 않은 client_id 입니다.");

        if (uri != null) {
            if (clientId == null) {
                uri = null;             // 어느 서비스의 것인지 모른다 — 대조할 것이 없으므로 돌려보내지 않는다
            } else if (client.isEmpty() || !client.get().postLogoutRedirectUris().contains(uri)) {
                throw new Refusal("post_logout_redirect_uri 가 서비스에 등록된 값과 다릅니다.");
            }
        }
        return new LogoutStart(client.map(OidcClient::clientId).orElse(null), sid, uri, uri == null ? null : state);
    }

    /** 우리가 낸 ID 토큰인가. 만료는 보지 않는다. */
    private Jwt idToken(String hint) {
        Jwt jwt;
        try {
            jwt = hints.decode(hint);
        } catch (JwtException e) {
            throw new Refusal("id_token_hint 를 확인할 수 없습니다.");
        }
        List<String> audience = jwt.getAudience();
        String sid = jwt.getClaims().get("sid") instanceof String s ? s : null;
        // 같은 키로 서명하는 것이 셋이다 — ID 토큰 · 액세스 토큰 · 로그아웃 토큰. azp 는 ID 토큰에만 있고, events 는 로그아웃 토큰에만 있다
        boolean isIdToken = jwt.hasClaim("azp") && !jwt.hasClaim("events") && !LogoutTokenFactory.TYPE.equals(jwt.getHeaders().get("typ"));
        if (!isIdToken || audience == null || audience.size() != 1 || sid == null || sid.isBlank()
                || !CLIENT_ID.matcher(audience.get(0)).matches()) {
            throw new Refusal("id_token_hint 를 확인할 수 없습니다.");
        }
        return jwt;
    }

    /** 한 번만 온 값. 없거나 비었으면 null. 두 번 오거나 너무 길면 거절한다. */
    private static String single(HttpServletRequest request, String name, int max) {
        String[] values = request.getParameterValues(name);
        if (values == null) return null;
        if (values.length != 1) throw new Refusal(name + " 가 여러 번 왔습니다.");
        if (values[0].isEmpty()) return null;
        if (values[0].length() > max) throw new Refusal(name + " 가 너무 깁니다.");
        return values[0];
    }

    private static ResponseEntity<String> unavailable(HubUnavailableException e) {
        log.warn("hub 에 닿지 않아 로그아웃 요청을 처리하지 못했다: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header(HttpHeaders.RETRY_AFTER, "5")
                .contentType(new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8)).header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(html("지금은 로그아웃을 처리할 수 없습니다. 잠시 뒤 다시 시도하세요.", "temporarily_unavailable"));
    }

    private static ResponseEntity<String> page(HttpStatus status, String message) {
        return ResponseEntity.status(status).contentType(new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8))
                .header(HttpHeaders.CACHE_CONTROL, "no-store").body(html(message, "invalid_request"));
    }

    /** 최소 HTML — 인라인 스타일 · 스크립트 없음. 넣는 글자는 전부 우리 것이다(요청의 값을 그리지 않는다). */
    private static String html(String message, String error) {
        return "<!doctype html><html lang=\"ko\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
                + "<title>Idem 로그아웃 오류</title></head><body>"
                + "<h1>로그아웃을 진행할 수 없습니다</h1>"
                + "<p>" + message + "</p>"
                + "<p><small>" + error + "</small></p>"
                + "</body></html>";
    }

    /** 요청이 올바르지 않다 — 이 화면에서 끝낸다. */
    private static final class Refusal extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Refusal(String message) {
            super(message, null, false, false);
        }
    }
}
