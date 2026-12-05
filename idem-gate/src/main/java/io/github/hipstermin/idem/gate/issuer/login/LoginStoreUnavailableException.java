package io.github.hipstermin.idem.gate.issuer.login;

/**
 * 로그인 왕복의 저장소(Redis)에 닿지 않는다. hub 에 닿지 않을 때와 같이 닫힌 쪽으로 실패한다 — 로그인을 시작하지도 잇지도 않고
 * "잠시 뒤 다시"({@code temporarily_unavailable} · 503)로 답한다. 이미 나간 토큰의 갱신과 userinfo 는 이 저장소를 쓰지 않는다.
 */
public class LoginStoreUnavailableException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public LoginStoreUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
