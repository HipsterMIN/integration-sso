package io.github.hipstermin.idem.hub.oidc.logout;

import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import io.github.hipstermin.idem.hub.login.HandoffLoginRequestStore;
import io.github.hipstermin.idem.hub.oidc.client.OidcClientDirectory;
import io.github.hipstermin.idem.hub.oidc.client.OidcClientView;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * RP 가 시작한 로그아웃의 hub 쪽({@code docs/oidc-issuer-design.md} §3.5 — OpenID Connect RP-Initiated Logout 1.0).
 *
 * <pre>
 *   RP ── 브라우저 ──▶ gate {@code /connect/logout}: {@code id_token_hint} · {@code post_logout_redirect_uri} 를 검증
 *   gate ── 로그아웃 요청 등록 {@link #register} ──▶ 요청(Redis 10분) ──▶ 브라우저가 로그아웃 프런트로
 *   로그아웃 프런트: 이 브라우저의 세션을 본다(쿠키) ──▶ 끝낸다(필요하면 먼저 묻는다) ──▶ 돌아갈 곳으로
 * </pre>
 *
 * <p><b>세션을 끝내는 것은 그 세션의 쿠키를 가진 브라우저다.</b> gate 는 세션을 모르고(쿠키는 hub 의 것이다), ID 토큰은
 * "이 세션을 끝내려는 것이 맞다" 는 표시일 뿐이다 — 묻는 화면을 건너뛰게 한다. ID 토큰만 가진 쪽이 남의 세션을 끝내지는 못한다.
 *
 * <p>돌아갈 곳은 gate 가 이미 검증했다. hub 는 프로파일과 <b>다시</b> 대조한다 — 브라우저를 보낼 곳을 정하는 것은 프로파일을 가진 쪽이다.
 */
@Slf4j
@Service
public class OidcLogoutService {

    /** 로그아웃 프런트의 경로 */
    public static final String FRONT_PATH = "/api/v1/handoff/logout";
    static final int MAX_STATE = 512;
    /** {@code sid} 의 꼴 — gate 가 세션 종료 통지에서 받는 것과 같다 */
    private static final Pattern SID = Pattern.compile("^[A-Za-z0-9_-]{16,128}$");

    private final OidcLogoutRequestStore requests;
    private final OidcClientDirectory clients;
    private final String hubPublicUrl;

    public OidcLogoutService(OidcLogoutRequestStore requests, OidcClientDirectory clients,
                             @Value("${idem.hub.public-url:http://localhost:8083}") String hubPublicUrl) {
        this.requests = requests;
        this.clients = clients;
        this.hubPublicUrl = hubPublicUrl.endsWith("/") ? hubPublicUrl.substring(0, hubPublicUrl.length() - 1) : hubPublicUrl;
    }

    /**
     * @param clientId              로그아웃을 청한 서비스(ID 토큰의 {@code aud} 또는 {@code client_id}). 없을 수 있다
     * @param sid                   ID 토큰의 {@code sid}. ID 토큰 없이 왔으면 null
     * @param postLogoutRedirectUri 로그아웃 뒤 돌아갈 곳. 없을 수 있다. 있으면 그 서비스의 프로파일에 글자까지 같은 값이 있어야 한다
     * @param state                 돌아갈 때 그대로 붙여 줄 값. 돌아갈 곳이 없으면 쓰지 않는다
     * @return 브라우저를 보낼 로그아웃 프런트의 주소
     * @throws IllegalArgumentException 요청이 올바르지 않을 때(400)
     */
    public String register(String clientId, String sid, String postLogoutRedirectUri, String state, String correlationId) {
        if (sid != null && !SID.matcher(sid).matches()) throw new IllegalArgumentException("sid 의 꼴이 올바르지 않다");
        if (state != null && state.length() > MAX_STATE) throw new IllegalArgumentException("state 가 너무 길다");
        Optional<OidcClientView> client = clientId == null ? Optional.empty() : clients.find(clientId).filter(OidcClientView::active);

        String returnTo = null;
        if (postLogoutRedirectUri != null) {
            // 서비스를 모르면 대조할 것이 없다 — 보내지 않는다. 꺼진 서비스로도 보내지 않는다
            if (client.isEmpty() || !client.get().postLogoutRedirectUris().contains(postLogoutRedirectUri)) {
                throw new IllegalArgumentException("등록되지 않은 post_logout_redirect_uri");
            }
            returnTo = withState(postLogoutRedirectUri, state);
            // 프로파일 검증은 주소의 앞머리만 본다. 주소로 읽히지 않는 것(빈칸 · 제어 글자 · 호스트 없음)은 여기서 거절한다 —
            // 세션을 끝낸 뒤에야 "보낼 수 없다" 를 알게 되면 늦다
            if (!usable(returnTo)) throw new IllegalArgumentException("돌아갈 주소를 주소로 읽을 수 없다");
        }
        OidcLogoutRequest request = new OidcLogoutRequest(HandoffLoginRequestStore.newRequestId(),
                client.map(OidcClientView::clientId).orElse(null), sid, returnTo, correlationId, Instant.now(), null);
        requests.save(request);
        // sid 도 요청의 id 도 찍지 않는다 — 요청의 id 는 확인 화면에 답할 수 있는 값이다. 흐름은 cid 로 잇는다
        log.info("[OidcLogout] 로그아웃 요청 등록: service={} hint={} return={} cid={}",
                request.clientId() != null ? request.clientId() : "-", sid != null, returnTo != null, correlationId);
        return hubPublicUrl + FRONT_PATH + "?req=" + request.requestId();
    }

    /** 확인 화면을 그릴 때 — 읽기만 한다. */
    public Optional<OidcLogoutRequest> find(String requestId) {
        return requests.find(requestId);
    }

    /** 답할 때 — 한 번만 꺼낸다. */
    public Optional<OidcLogoutRequest> take(String requestId) {
        return requests.take(requestId);
    }

    /**
     * 이 요청의 확인 화면을 이 세션에 보여 줬다고 적는다. 답은 그 세션의 브라우저에서 온 것만 받는다({@link #wasAskedOf}) —
     * 요청의 id 는 gate 의 {@code /connect/logout} 을 부르면 누구나 하나 얻는다. 남이 얻은 id 로 꾸민 답을 받지 않는다.
     * 저장소에는 세션 id 가 아니라 그 해시를 둔다.
     */
    public void asked(OidcLogoutRequest request, String feSessionId) {
        requests.update(new OidcLogoutRequest(request.requestId(), request.clientId(), request.sid(), request.returnTo(), request.correlationId(),
                request.createdAt(), fingerprint(feSessionId)));
    }

    /** 이 요청의 확인 화면을 이 세션에 보여 준 적이 있는가. */
    public boolean wasAskedOf(OidcLogoutRequest request, String feSessionId) {
        return request.askedOf() != null && feSessionId != null
                && CryptoProviders.current().constantTimeEquals(request.askedOf(), fingerprint(feSessionId));
    }

    private static String fingerprint(String feSessionId) {
        return CryptoProviders.current().sha256Base64Url(feSessionId.getBytes(StandardCharsets.UTF_8));
    }

    /** 브라우저를 보낼 수 있는 주소인가 — 절대 http(s) 주소이고 호스트가 있다. */
    static boolean usable(String url) {
        try {
            URI uri = new URI(url);
            return uri.getHost() != null && ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()));
        } catch (URISyntaxException e) {
            return false;
        }
    }

    /**
     * 등록된 주소 그대로에 {@code state} 만 붙인다 — 주소를 다시 풀어 조립하지 않는다(등록된 글자가 바뀌지 않게).
     * {@code state} 는 글자 · 숫자 · {@code -_.*} 밖의 것을 전부 퍼센트로 적는다. 빈칸은 {@code %20}, 더하기는 {@code %2B} 다 —
     * 받는 쪽이 더하기를 빈칸으로 읽든 그대로 읽든 RP 가 보낸 값이 그대로 돌아간다(RP 는 이 값을 제 것과 대조한다).
     */
    static String withState(String uri, String state) {
        if (state == null || state.isEmpty()) return uri;
        return uri + (uri.contains("?") ? "&" : "?") + "state=" + URLEncoder.encode(state, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
