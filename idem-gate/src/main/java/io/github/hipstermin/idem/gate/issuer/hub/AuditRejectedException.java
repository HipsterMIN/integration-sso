package io.github.hipstermin.idem.gate.issuer.hub;

/**
 * hub 가 감사 사건의 묶음을 읽지 못했다(400). hub 에 닿지 못한 것({@link HubUnavailableException})과는 다르다 — 같은 묶음을 다시
 * 보내도 같다. 보내는 쪽은 하나씩 나눠 보내 읽지 못하는 줄만 버린다.
 */
public class AuditRejectedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public AuditRejectedException(String message) {
        super(message);
    }
}
