package io.github.hipstermin.idem.gate.issuer.login;

import java.io.Serializable;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * 로그인 사실 — hub 의 로그인 프런트가 인증·동의·정책을 마치고 돌려준 것 가운데 gate 가 토큰을 만들 때 쓰는 것.
 * gate 는 사람을 모른다. 이용자에 관해 아는 것은 이것이 전부다({@code docs/oidc-issuer-design.md} §3.1).
 *
 * @param userId       플랫폼 ID. 토큰에는 싣지 않는다 — refresh·userinfo 때 hub 에 다시 묻는 키다
 * @param subject      이 서비스에 내주는 {@code sub}. 프로파일의 subjectScheme 에 따라 hub 가 계산한다(§6.2)
 * @param serviceCode  서비스 코드(= client_id)
 * @param authLevel    인증 수준 L1~L3 → {@code acr}
 * @param providerCode 인증 수단 코드 → {@code amr}
 * @param authTime     인증한 시각 → {@code auth_time}. claim 이 초 단위라 초 아래는 버린다
 * @param sid          hub FE 세션에 붙은 세션 식별자 → {@code sid}. 세션 쿠키의 값이 아니다(§6.3)
 */
public record UserLogin(String userId, String subject, String serviceCode, String authLevel, String providerCode,
                        Instant authTime, String sid) implements Serializable {

    public UserLogin {
        required(userId, "userId");
        required(subject, "subject");
        required(serviceCode, "serviceCode");
        required(authLevel, "authLevel");
        required(providerCode, "providerCode");
        required(sid, "sid");
        if (authTime == null) throw new IllegalArgumentException("authTime 이 없다");
        authTime = authTime.truncatedTo(ChronoUnit.SECONDS);
    }

    private static void required(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " 이 없다");
    }
}
