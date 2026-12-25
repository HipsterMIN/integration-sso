package io.github.hipstermin.idem.gate.issuer.login;

import io.github.hipstermin.idem.common.crypto.CryptoProvider;
import io.github.hipstermin.idem.gate.issuer.hub.HubGateway;
import io.github.hipstermin.idem.gate.issuer.hub.HubUnavailableException;
import io.github.hipstermin.idem.gate.issuer.hub.LoginStart;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationToken;
import org.springframework.security.web.AuthenticationEntryPoint;

/**
 * 로그인하지 않은 인가 요청을 hub 로그인 프런트로 보낸다({@code docs/oidc-issuer-design.md} §3.1 의 3).
 *
 * <p>여기까지 온 요청은 프레임워크의 검증(client · {@code redirect_uri} · scope · PKCE)과 우리 규칙({@link AuthorizationRequestRules})을
 * 지났다 — 프레임워크가 검증을 마친 요청을 요청 속성에 둔다. 그것이 없으면 로그인을 시작하지 않는다.
 * gate 는 이 브라우저가 로그인했는지 모른다. {@code prompt=none} 도 hub 에 가서 묻는다.
 */
public class HubLoginEntryPoint implements AuthenticationEntryPoint {

    private static final Logger log = LoggerFactory.getLogger(HubLoginEntryPoint.class);

    private static final String VALIDATED = OAuth2AuthorizationCodeRequestAuthenticationToken.class.getName();

    /**
     * hub 에 넘기는 {@code acr_values} 의 수. 선호 순으로 온 값이라 앞의 것만 넘긴다 — hub 가 받는 수(16)를 넘기면 등록이 거절되고,
     * 그것은 RP 에 "잠시 뒤 다시" 로 보인다(틀린 답이다: 다시 해도 같다).
     */
    static final int MAX_ACR_VALUES = 16;

    private final HubGateway hub;
    private final LoginTxStore txs;
    private final LoginTxCookies cookies;
    private final CryptoProvider crypto;
    private final Clock clock;

    public HubLoginEntryPoint(HubGateway hub, LoginTxStore txs, LoginTxCookies cookies, CryptoProvider crypto, Clock clock) {
        this.hub = hub;
        this.txs = txs;
        this.cookies = cookies;
        this.crypto = crypto;
        this.clock = clock;
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException authException) throws IOException {
        if (!(request.getAttribute(VALIDATED) instanceof OAuth2AuthorizationCodeRequestAuthenticationToken validated)
                || validated.getRedirectUri() == null) {
            response.sendError(HttpServletResponse.SC_BAD_REQUEST);
            return;
        }
        if (request.getAttribute(LoginReturnFilter.STORE_UNAVAILABLE) != null) {
            // 이 요청에서 이미 저장소에 닿지 못했다 — 같은 시간 초과를 한 번 더 기다리지 않고, 쓰이지 않을 로그인 요청을 hub 에 등록하지도 않는다
            AuthorizeErrorRedirect.send(response, validated, "temporarily_unavailable", null);
            return;
        }
        String txId = crypto.randomToken(32);
        String binding = crypto.randomToken(32);
        Map<String, Object> extra = validated.getAdditionalParameters();
        String loginUrl;
        try {
            loginUrl = hub.startLogin(new LoginStart(txId, validated.getClientId(), words(extra.get("prompt")), maxAge(extra.get("max_age")),
                    words(extra.get("acr_values")).stream().limit(MAX_ACR_VALUES).toList()));
        } catch (HubUnavailableException e) {
            log.warn("hub 에 닿지 않아 로그인을 시작하지 못했다 (client={}): {}", validated.getClientId(), e.getMessage());
            AuthorizeErrorRedirect.send(response, validated, "temporarily_unavailable", null);
            return;
        }
        try {
            makeRoom(request, response);
            txs.save(new LoginTx(txId, hash(crypto, binding), validated.getClientId(), AuthorizationQuery.canonical(request.getParameterMap()),
                    clock.instant(), null));
        } catch (LoginStoreUnavailableException e) {
            // 왕복을 적어 둘 수 없으면 보내지 않는다 — 돌아와도 이을 수 없다
            log.warn("로그인 왕복의 저장소에 닿지 않아 로그인을 시작하지 못했다 (client={}): {}", validated.getClientId(), e.getMessage());
            AuthorizeErrorRedirect.send(response, validated, "temporarily_unavailable", null);
            return;
        }
        response.addHeader(HttpHeaders.SET_COOKIE, cookies.issue(txId, binding));
        response.sendRedirect(loginUrl);
    }

    /** 이 브라우저가 열어 둔 왕복이 많으면 오래된 것부터 버린다. 끝난 왕복의 쿠키도 치운다. */
    private void makeRoom(HttpServletRequest request, HttpServletResponse response) {
        List<LoginTx> live = new ArrayList<>();
        for (Map.Entry<String, String> cookie : cookies.read(request).entrySet()) {
            LoginTx tx = txs.find(cookie.getKey()).orElse(null);
            // 쿠키의 값이 그 왕복의 것과 맞아야 이 브라우저의 왕복이다 — 이름(왕복의 id)만 맞는 쿠키로 남의 왕복을 치우게 하지 못한다(4차 점검)
            if (tx != null && crypto.constantTimeEquals(hash(crypto, cookie.getValue()), tx.bindingHash())) {
                live.add(tx);
            } else {
                response.addHeader(HttpHeaders.SET_COOKIE, cookies.expire(cookie.getKey()));
            }
        }
        live.sort(Comparator.comparing(LoginTx::createdAt));
        for (int i = 0; i <= live.size() - LoginTxCookies.MAX_PENDING; i++) {
            txs.take(live.get(i).id());
            response.addHeader(HttpHeaders.SET_COOKIE, cookies.expire(live.get(i).id()));
        }
    }

    static String hash(CryptoProvider crypto, String binding) {
        return crypto.sha256Base64Url(binding.getBytes(StandardCharsets.UTF_8));
    }

    private static Set<String> words(Object value) {
        return value instanceof String s && !s.isBlank() ? new LinkedHashSet<>(Arrays.asList(s.trim().split("\\s+"))) : Set.of();
    }

    private static Long maxAge(Object value) {
        return value instanceof String s && !s.isBlank() ? Long.valueOf(s) : null;      // 숫자인지는 AuthorizationRequestRules 가 봤다
    }
}
