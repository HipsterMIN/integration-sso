package io.github.hipstermin.idem.hub.localaccount;

import io.github.hipstermin.idem.common.domain.AuthResult;
import io.github.hipstermin.idem.common.identity.SubjectScheme;
import io.github.hipstermin.idem.common.spi.identity.IdentityVerificationException;
import io.github.hipstermin.idem.common.spi.identity.IdentityVerificationProvider;
import io.github.hipstermin.idem.common.spi.identity.VerificationCallback;
import io.github.hipstermin.idem.common.spi.identity.VerificationRequest;
import io.github.hipstermin.idem.common.spi.identity.VerificationStart;
import io.github.hipstermin.idem.common.spi.identity.VerifiedIdentity;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 인증 수단 {@code LOCAL_PASSWORD} — 이용자용 아이디 · 비밀번호(2.0 PR-2.0-2f-2, {@code docs/oidc-issuer-design.md} §6.6).
 * 코어에 있다(플러그인이 아니다). {@code idem.hub.local-account.login.enabled=true} 일 때만 등록된다.
 *
 * <p>화면은 hub 의 로그인 프런트 아래에 있다({@link #PAGE_PATH}). registry 와는 다른 인증 수단처럼 잇는다 — 동일인 판정 키는
 * 계정 ID 이고 스킴은 {@link SubjectScheme#EXTERNAL_SUB} 다. 인증 수준은 비밀번호만이면 L1, TOTP 까지 지나면 L2 다.
 */
@Component
@ConditionalOnProperty(name = "idem.hub.local-account.login.enabled", havingValue = "true")
public class LocalPasswordProvider implements IdentityVerificationProvider {

    public static final String CODE = "LOCAL_PASSWORD";
    /** 화면의 경로 — 로그인 프런트의 아래다(같은 CSP · 같은 요청 한도가 걸린다). */
    public static final String PAGE_PATH = "/api/v1/handoff/login/local";
    /** 끝난 로그인이 돌아갈 때 붙는 1회용 값의 이름. */
    public static final String PARAM_PROOF = "lp";
    /** 로그인 프런트가 넘기는, 서비스가 청한 인증 수준. */
    public static final String PARAM_REQUESTED_LEVEL = "requestedLevel";

    private final LocalLoginService logins;
    private final String publicUrl;
    /** 돌아갈 수 있는 곳 — hub 로그인 프런트의 {@code continue} 뿐이다. */
    private final String continuePrefix;

    public LocalPasswordProvider(LocalLoginService logins, @Value("${idem.hub.public-url:http://localhost:8083}") String publicUrl) {
        this.logins = logins;
        this.publicUrl = publicUrl.endsWith("/") ? publicUrl.substring(0, publicUrl.length() - 1) : publicUrl;
        this.continuePrefix = this.publicUrl + "/api/v1/handoff/login/continue?";
    }

    @Override
    public String code() {
        return CODE;
    }

    /** 이 수단이 낼 수 있는 가장 높은 수준 — TOTP 까지 지났을 때다. 로그인마다의 수준은 결과({@link VerifiedIdentity#level()})에 있다. */
    @Override
    public AuthResult.AuthLevel level() {
        return AuthResult.AuthLevel.L2;
    }

    @Override
    public VerificationStart initiate(VerificationRequest request) {
        if (request.returnUrl() == null || request.returnUrl().isBlank()) {
            throw new IdentityVerificationException(CODE, "RETURN_URL_REQUIRED", "아이디 · 비밀번호 로그인은 브라우저 화면으로만 한다 — 돌아갈 주소가 없다");
        }
        // 로그인이 끝나면 1회용 값을 붙여 이 주소로 보낸다 — 남의 주소를 받으면 hub 의 화면에서 인증한 이용자를 그 값과 함께 밖으로 보내게 된다.
        // 인증 수단의 API 로 시작한 요청도 여기서 걸린다
        // 조각(#)이 든 주소도 받지 않는다 — 1회용 값이 조각 뒤에 붙으면 서버로 오지 않고 브라우저에만 남는다
        if (!request.returnUrl().startsWith(continuePrefix) || request.returnUrl().indexOf('#') >= 0) {
            throw new IdentityVerificationException(CODE, "RETURN_URL_NOT_ALLOWED", "아이디 · 비밀번호 로그인은 hub 의 로그인 프런트로만 돌아간다");
        }
        AuthResult.AuthLevel requested = AuthResult.AuthLevel.parseOrDefault(request.param(PARAM_REQUESTED_LEVEL), AuthResult.AuthLevel.L1);
        String txId = logins.start(request.returnUrl(), requested != AuthResult.AuthLevel.L1);
        return new VerificationStart(CODE, txId, publicUrl + PAGE_PATH + "?tx=" + txId, Map.of());
    }

    @Override
    public VerifiedIdentity complete(VerificationCallback callback) {
        LocalLoginService.Verified verified = logins.finish(callback.txId(), callback.param(PARAM_PROOF))
                .orElseThrow(() -> new IdentityVerificationException(CODE, "NOT_VERIFIED", "끝나지 않았거나 이미 쓰인 로그인이다"));
        return new VerifiedIdentity(CODE, callback.txId(), verified.accountId(), verified.name(), null, null, null, null,
                verified.level(), verified.verifiedAt(), Map.of(), SubjectScheme.EXTERNAL_SUB);
    }
}
