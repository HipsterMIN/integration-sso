package io.github.hipstermin.idem.hub.oidc.client;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * gate(발급 엔진)가 보는 client — 서비스 프로파일에서 온 것({@code docs/oidc-issuer-design.md} §4 · §6.5).
 *
 * @param clientId               서비스 코드({@code client_id} 가 곧 서비스 코드다)
 * @param serviceCode            서비스 코드
 * @param active                 꺼진 서비스면 false — gate 는 없는 client 로 다룬다
 * @param clientAuthMethod       {@code client_secret_basic} 또는 {@code client_secret_post} — 프로파일이 고른 하나
 * @param secretHashes           지금 받는 secret 의 SHA-256(hex). 지금의 것이 먼저, 겹침 중인 옛 것이 뒤. 발급 전이면 비어 있다
 * @param redirectUris           등록된 {@code redirect_uri}(글자까지 같아야 한다)
 * @param postLogoutRedirectUris 로그아웃 뒤 돌아갈 주소
 * @param backchannelLogoutUri   Back-Channel Logout 을 받을 주소(없을 수 있다)
 * @param sessionPolicy          프로파일의 세션 정책({@code policy.session}). 정한 것이 없으면 null
 * @param requirePkce            PKCE(S256)를 요구하는가 — 프로파일이 끄지 않았으면 true({@code protocol.oidc.requirePkce})
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record OidcClientView(String clientId, String serviceCode, boolean active, String clientAuthMethod,
                             List<String> secretHashes, List<String> redirectUris, List<String> postLogoutRedirectUris,
                             String backchannelLogoutUri, SessionPolicy sessionPolicy, boolean requirePkce) {

    /** PKCE 를 요구하는 client(기본). */
    public OidcClientView(String clientId, String serviceCode, boolean active, String clientAuthMethod,
                          List<String> secretHashes, List<String> redirectUris, List<String> postLogoutRedirectUris,
                          String backchannelLogoutUri, SessionPolicy sessionPolicy) {
        this(clientId, serviceCode, active, clientAuthMethod, secretHashes, redirectUris, postLogoutRedirectUris,
                backchannelLogoutUri, sessionPolicy, true);
    }

    public static final String AUTH_BASIC = "client_secret_basic";
    public static final String AUTH_POST = "client_secret_post";

    /** 세션 상한 — 분 단위 유휴 · 절대 만료와 동시 세션 수. 없는 항목(null)은 설치본 기본값을 따른다. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SessionPolicy(Integer idleMinutes, Integer absoluteMinutes, Integer concurrent) {
    }
}
