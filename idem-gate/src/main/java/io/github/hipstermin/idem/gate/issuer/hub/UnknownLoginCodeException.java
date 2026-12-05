package io.github.hipstermin.idem.gate.issuer.hub;

/**
 * 콜백에 실려 온 1회용 코드를 hub 가 모른다 — 없는 코드, 이미 쓴 코드, 다른 왕복의 코드.
 * hub 가 내려간 것({@link HubUnavailableException})과 다르다: 다시 해도 같은 답이다. 콜백은 400 으로 답하고 왕복은 건드리지 않는다.
 */
public class UnknownLoginCodeException extends RuntimeException {

    public UnknownLoginCodeException(String message) {
        super(message);
    }
}
