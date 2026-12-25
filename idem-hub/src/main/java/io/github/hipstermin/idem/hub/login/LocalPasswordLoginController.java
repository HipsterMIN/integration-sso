package io.github.hipstermin.idem.hub.login;

import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import io.github.hipstermin.idem.common.web.ClientAddress;
import io.github.hipstermin.idem.hub.localaccount.LocalLoginService;
import io.github.hipstermin.idem.hub.localaccount.LocalLoginService.Page;
import io.github.hipstermin.idem.hub.localaccount.LocalLoginTx.Step;
import io.github.hipstermin.idem.hub.localaccount.LocalPasswordProvider;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 아이디 · 비밀번호 로그인의 화면(2.0 PR-2.0-2f-2) — 로그인 프런트의 아래에 있다({@code /api/v1/handoff/login/local}): 같은 CSP 와
 * 같은 주소당 요청 한도가 걸린다. 인증 수단 {@link LocalPasswordProvider} 가 브라우저를 여기로 보내고, 끝나면 로그인 프런트의
 * {@code continue} 로 돌려보낸다.
 *
 * <p>브라우저에 쿠키 하나({@value #COOKIE})를 심어 로그인을 그 브라우저에 묶는다 — HttpOnly · SameSite=Lax 다. 공개 주소가 https 면 이름에
 * {@code __Host-} 를 붙이고 {@code Secure} 로 낸다(형제 하위 도메인이 이 쿠키를 심지 못한다 — 2.0 fix-13). http(개발 · CI)면 둘 다 뺀다 —
 * 브라우저는 평문 주소에서 {@code Secure} 쿠키를 받지 않는다. 경로는 FE 세션 쿠키처럼 {@code /} 다(hub 가 프록시의 경로 접두 아래에 있어도
 * 브라우저가 보내게).
 * 끝난 뒤에는 302 가 아니라 중간 화면으로 넘긴다({@link LoginPages#proceed}) — form 제출 뒤의 리다이렉트 사슬에는 이 화면의
 * {@code form-action} 이 적용되어 서비스로 돌아가는 길이 막힌다.
 */
@RestController
@RequestMapping(LocalPasswordProvider.PAGE_PATH)
@ConditionalOnProperty(name = "idem.hub.local-account.login.enabled", havingValue = "true")
public class LocalPasswordLoginController {

    static final String COOKIE = "idemLocalLogin";

    private final LocalLoginService logins;
    private final String base;
    private final boolean secure;
    private final String cookieName;

    public LocalPasswordLoginController(LocalLoginService logins, @Value("${idem.hub.public-url:http://localhost:8083}") String publicUrl) {
        this.logins = logins;
        this.base = (publicUrl.endsWith("/") ? publicUrl.substring(0, publicUrl.length() - 1) : publicUrl) + LocalPasswordProvider.PAGE_PATH;
        this.secure = publicUrl.trim().toLowerCase(java.util.Locale.ROOT).startsWith("https://");
        this.cookieName = (secure ? "__Host-" : "") + COOKIE;
    }

    @GetMapping
    public ResponseEntity<String> page(@RequestParam("tx") String tx, HttpServletRequest request) {
        String binding = binding(request);
        String fresh = binding == null ? CryptoProviders.current().randomHex(32) : null;
        return respond(logins.open(tx, fresh != null ? fresh : binding), fresh);
    }

    @PostMapping(value = "/password", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<String> password(@RequestParam("tx") String tx,
                                           @RequestParam(value = "username", required = false) String username,
                                           @RequestParam(value = "password", required = false) String password,
                                           HttpServletRequest request) {
        return respond(logins.submitPassword(tx, binding(request), username, password, ClientAddress.of(request)), null);
    }

    @PostMapping(value = "/change-password", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<String> changePassword(@RequestParam("tx") String tx,
                                                 @RequestParam(value = "newPassword", required = false) String newPassword,
                                                 @RequestParam(value = "confirmPassword", required = false) String confirmPassword,
                                                 HttpServletRequest request) {
        return respond(logins.submitNewPassword(tx, binding(request), newPassword, confirmPassword, ClientAddress.of(request)), null);
    }

    @PostMapping(value = "/totp", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<String> totp(@RequestParam("tx") String tx, @RequestParam(value = "code", required = false) String code,
                                       HttpServletRequest request) {
        return respond(logins.submitTotp(tx, binding(request), code, ClientAddress.of(request)), null);
    }

    /** @param freshBinding 이번에 새로 정한 쿠키 값(화면을 처음 연 브라우저) — 있으면 심는다 */
    private ResponseEntity<String> respond(Page page, String freshBinding) {
        HttpStatus status = page.kind() == Page.Kind.GONE ? HttpStatus.GONE : HttpStatus.OK;
        ResponseEntity.BodyBuilder response = ResponseEntity.status(status)
                .contentType(new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8))
                .header(HttpHeaders.CACHE_CONTROL, "no-store");
        if (freshBinding != null && page.kind() != Page.Kind.GONE) {
            response.header(HttpHeaders.SET_COOKIE, ResponseCookie.from(cookieName, freshBinding).httpOnly(true).secure(secure).sameSite("Lax")
                    .path("/").maxAge(Duration.ofMinutes(30)).build().toString());
        }
        return response.body(body(page));
    }

    private String body(Page page) {
        if (page.kind() == Page.Kind.PROCEED) return LoginPages.proceed(page.url());
        if (page.kind() == Page.Kind.GONE) return LocalLoginPages.gone(page.message());
        if (page.step() == Step.CHANGE_PASSWORD) return LocalLoginPages.changePassword(base + "/change-password", page.txId(), page.message());
        if (page.step() == Step.TOTP_ENROLL || page.step() == Step.TOTP_VERIFY) {
            return LocalLoginPages.totp(base + "/totp", page.txId(), page.totpSecret(), page.otpauthUri(), page.message());
        }
        return LocalLoginPages.password(base + "/password", page.txId(), page.message());
    }

    private String binding(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        for (Cookie cookie : cookies) {
            if (cookieName.equals(cookie.getName()) && cookie.getValue() != null && !cookie.getValue().isBlank()) return cookie.getValue();
        }
        return null;
    }
}
