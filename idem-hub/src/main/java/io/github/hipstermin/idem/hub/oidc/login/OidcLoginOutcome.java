package io.github.hipstermin.idem.hub.oidc.login;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;

/**
 * 로그인 프런트가 표준 OIDC 로그인 하나에 내는 결과 — 인증 · 동의 · 정책을 다 지난 로그인이거나, 기관 RP 에 전할 오류다.
 * 1회용 코드에 묶여 Redis 에 60초 있고, gate 가 그 코드를 내고 한 번만 받아 간다({@code docs/oidc-issuer-design.md} §3.1).
 *
 * <p>거절도 결과다. gate 는 브라우저의 주소로 오는 오류를 믿지 않으므로(주소는 브라우저를 쥔 사람이 고칠 수 있다)
 * 거절한 로그인에도 코드를 주고, gate 가 그 코드를 바꿔 오류를 받는다.
 *
 * @param tx               gate 가 로그인 요청을 등록할 때 준 왕복 식별자 — 코드를 낼 때의 것과 같아야 한다
 * @param login            성공이면 로그인 사실, 오류면 null
 * @param error            오류면 OAuth 오류 코드({@code access_denied} · {@code login_required} …)
 * @param errorDescription 첫 낱말이 Idem 오류 코드다({@code E-HUB-120 …} — 1.2 와 같은 규칙)
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record OidcLoginOutcome(String tx, Login login, String error, String errorDescription) {

    public static final String ACCESS_DENIED = "access_denied";
    public static final String LOGIN_REQUIRED = "login_required";
    public static final String CONSENT_REQUIRED = "consent_required";
    public static final String INTERACTION_REQUIRED = "interaction_required";
    public static final String TEMPORARILY_UNAVAILABLE = "temporarily_unavailable";

    /**
     * 로그인 사실 — gate 가 토큰에 싣는 것 전부가 여기서 온다(gate 는 사람을 모른다).
     *
     * @param userId       플랫폼 ID. 토큰에 싣지 않는다 — 재판정을 물을 때의 키다
     * @param subject      이 서비스에 내줄 {@code sub}(서비스별 가명이 기본)
     * @param serviceCode  이 로그인이 통한 서비스 — gate 가 client 와 대조한다
     * @param authLevel    인증 수준(L1~L3) — {@code acr}
     * @param providerCode 인증 수단 코드 — {@code amr}
     * @param authTime     마지막으로 실제 인증한 시각 — {@code auth_time}
     * @param sid          세션 식별자 — {@code sid}
     */
    public record Login(String userId, String subject, String serviceCode, String authLevel, String providerCode,
                        Instant authTime, String sid) {
    }

    public static OidcLoginOutcome success(String tx, Login login) {
        return new OidcLoginOutcome(tx, login, null, null);
    }

    public static OidcLoginOutcome error(String tx, String error, String description) {
        return new OidcLoginOutcome(tx, null, error, description);
    }
}
