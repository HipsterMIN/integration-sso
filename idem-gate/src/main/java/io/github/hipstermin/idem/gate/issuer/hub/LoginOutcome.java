package io.github.hipstermin.idem.gate.issuer.hub;

import io.github.hipstermin.idem.gate.issuer.login.UserLogin;

/**
 * hub 로그인 프런트의 결과 — 인증 · 동의 · 정책을 다 지난 로그인이거나, RP 에 그대로 전할 오류다.
 *
 * @param login            성공이면 로그인 사실. 오류면 null
 * @param error            오류면 OAuth 오류 코드({@code access_denied} · {@code login_required} …)
 * @param errorDescription 첫 낱말이 Idem 오류 코드다({@code E-HUB-120 …} — 1.2 와 같은 규칙)
 */
public record LoginOutcome(UserLogin login, String error, String errorDescription) {

    public LoginOutcome {
        if ((login == null) == (error == null)) throw new IllegalArgumentException("로그인 사실과 오류 가운데 하나만 있어야 한다");
    }

    public static LoginOutcome success(UserLogin login) {
        return new LoginOutcome(login, null, null);
    }

    public static LoginOutcome error(String error, String description) {
        return new LoginOutcome(null, error, description);
    }

    public boolean succeeded() {
        return login != null;
    }
}
