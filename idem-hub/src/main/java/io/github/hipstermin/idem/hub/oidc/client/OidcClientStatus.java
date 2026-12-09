package io.github.hipstermin.idem.hub.oidc.client;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;

/**
 * 관리자가 보는 표준 OIDC client 의 상태 — secret 은 발급(회전) 응답에서만 한 번 보인다.
 *
 * <p>client 는 서비스 프로파일 그 자체다({@code docs/oidc-issuer-design.md} §6.5). 따로 만들어 두는 것이 없으므로
 * "프로파일은 저장됐는데 client 는 없다" 같은 어긋남이 없다.
 *
 * @param clientId        {@code client_id} — 서비스 코드
 * @param issuer          기관에 알려 줄 issuer(gate 의 공개 주소, 경로 없이)
 * @param provisioned     이 서비스가 표준 OIDC client 인가(프로파일의 유형이 {@code OIDC_RP} 인가)
 * @param enabled         client 가 켜져 있는가(서비스가 {@code ACTIVE} 인가) — 꺼진 서비스는 gate 가 없는 client 로 다룬다
 * @param redirectUris    프로파일에 등록된 {@code redirect_uri}
 * @param secretIssued    지금 받는 secret 이 있는가 — 없으면 토큰 요청이 전부 거절된다(프로파일을 저장한 뒤 한 번 발급해야 한다)
 * @param secretRotatedAt 지금의 secret 을 발급한 때. 발급 전이면 없다
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record OidcClientStatus(String serviceCode, String clientId, String issuer, String discoveryUrl,
                               boolean provisioned, boolean enabled, List<String> redirectUris,
                               boolean secretIssued, Instant secretRotatedAt) {

    /** 표준 OIDC 가 아닌 서비스 — client 가 아니다. */
    public static OidcClientStatus absent(String serviceCode, String issuer) {
        return new OidcClientStatus(serviceCode, serviceCode, issuer, discoveryUrl(issuer), false, false, List.of(), false, null);
    }

    public static String discoveryUrl(String issuer) {
        return issuer + "/.well-known/openid-configuration";
    }
}
