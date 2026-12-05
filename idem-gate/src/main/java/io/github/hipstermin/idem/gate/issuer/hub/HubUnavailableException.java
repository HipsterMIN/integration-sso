package io.github.hipstermin.idem.gate.issuer.hub;

/** hub 에 닿지 않았다(연결 실패 · 시간 초과 · 5xx). 발급 엔진은 닫힌 쪽으로 실패한다. */
public class HubUnavailableException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public HubUnavailableException(String message) {
        super(message);
    }

    public HubUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
