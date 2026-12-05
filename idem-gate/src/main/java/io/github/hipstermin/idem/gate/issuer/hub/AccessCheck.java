package io.github.hipstermin.idem.gate.issuer.hub;

import java.util.Map;

/**
 * 재판정의 답.
 *
 * @param allowed  지금도 이 서비스를 쓸 수 있는가
 * @param denyCode 거부면 Idem 오류 코드({@code E-IDO-1xx})
 * @param claims   허용이면 userinfo 로 내줄 {@code idem_*} 값(서비스·상태·식별자·역할·할당·세션 정책 — Handoff 검증 응답과 같은 어휘)
 */
public record AccessCheck(boolean allowed, String denyCode, Map<String, Object> claims) {

    public static AccessCheck allowed(Map<String, Object> claims) {
        return new AccessCheck(true, null, Map.copyOf(claims));
    }

    public static AccessCheck denied(String denyCode) {
        return new AccessCheck(false, denyCode, Map.of());
    }
}
