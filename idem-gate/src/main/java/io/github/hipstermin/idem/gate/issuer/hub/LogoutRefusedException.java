package io.github.hipstermin.idem.gate.issuer.hub;

/**
 * hub 가 로그아웃 요청을 받아들이지 않았다(400) — gate 의 검증은 지났는데 hub 의 프로파일과 맞지 않는다
 * (gate 가 client 를 기억하는 몇 초 사이에 프로파일이 바뀌었을 때). hub 에 닿지 못한 것({@link HubUnavailableException})과는 다르다 —
 * 다시 해 봐도 같다.
 */
public class LogoutRefusedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public LogoutRefusedException(String message) {
        super(message);
    }
}
