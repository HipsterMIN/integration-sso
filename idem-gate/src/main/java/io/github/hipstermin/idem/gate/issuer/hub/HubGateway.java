package io.github.hipstermin.idem.gate.issuer.hub;

import io.github.hipstermin.idem.gate.issuer.audit.IssuerAuditEvent;
import io.github.hipstermin.idem.gate.issuer.login.UserLogin;
import java.util.List;
import java.util.Optional;

/**
 * 발급 엔진이 hub 에 묻는 것 전부({@code docs/oidc-issuer-design.md} §4). gate 는 사람도 서비스도 모른다 —
 * client(서비스 프로파일) · 로그인 · 정책 판정은 hub 의 것이다.
 *
 * <p>실제 구현은 내부 서명(HMAC)을 쓰는 내부 API 호출이다({@link HubHttpGateway} — 2d-3). hub 에 닿지 않으면
 * {@link HubUnavailableException} 을 던진다 — 부르는 쪽은 닫힌 쪽으로 실패한다(코드도 토큰도 내주지 않는다).
 */
public interface HubGateway {

    /** client = 서비스 프로파일(OIDC RP). 모르는 client 면 빈 값. */
    Optional<OidcClient> findClient(String clientId);

    /**
     * 로그인 요청을 hub 에 등록한다.
     *
     * @return 브라우저를 보낼 hub 로그인 프런트의 주소
     */
    String startLogin(LoginStart start);

    /**
     * hub 가 콜백에 실어 준 1회용 코드를 로그인 결과로 바꾼다. 한 번만 된다.
     *
     * @throws UnknownLoginCodeException hub 가 모르는 코드(없거나 이미 썼거나 다른 왕복의 것)
     */
    LoginOutcome consumeLogin(String tx, String code);

    /**
     * refresh · userinfo 때의 재판정 — 그사이 세션이 끝났거나 사용자가 막혔거나 할당이 풀렸을 수 있다.
     * userinfo 로 내줄 {@code idem_*} 값도 이 답에 실려 온다.
     *
     * @param touch 세션의 유휴 시간을 미루는가 — refresh 는 활동이고(미룬다), userinfo 는 아니다
     */
    AccessCheck checkAccess(String clientId, UserLogin login, boolean touch);

    /**
     * RP 가 시작한 로그아웃을 hub 에 등록한다. 세션을 끝내는 것은 hub 의 로그아웃 프런트다 — 그 브라우저의 세션을 보고,
     * 필요하면 먼저 묻는다.
     *
     * @return 브라우저를 보낼 hub 로그아웃 프런트의 주소
     * @throws LogoutRefusedException hub 가 요청을 받아들이지 않았다(돌아갈 곳이 프로파일과 맞지 않는다 등)
     */
    String startLogout(LogoutStart start);

    /**
     * 발급 엔진에서 난 사건을 hub 의 감사로 넘긴다(2.0 PR-2.0-2e-4a). hub 는 사건의 id 로 한 번만 적는다 — 같은 묶음을 다시 보내도 된다.
     *
     * @throws AuditRejectedException  hub 가 묶음을 읽지 못했다(400) — 다시 보내도 같다
     * @throws HubUnavailableException hub 에 닿지 않았다 — 나중에 다시 보낸다
     */
    void recordAudit(List<IssuerAuditEvent> events);
}
