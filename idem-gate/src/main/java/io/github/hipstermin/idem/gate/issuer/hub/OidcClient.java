package io.github.hipstermin.idem.gate.issuer.hub;

import java.util.List;
import java.util.Set;

/**
 * 서비스 프로파일에서 온 client(설계 문서 §6.5).
 *
 * @param clientId     서비스 코드
 * @param active       꺼진 서비스는 없는 client 로 다룬다
 * @param secretHashes client secret 의 SHA-256(소문자 hex). gate 는 해시만 받는다. 회전 중에는 옛 것과 새 것 둘이 온다
 * @param redirectUris 등록된 주소 — 인가 요청의 것과 글자까지 같아야 한다
 * @param authMethod   {@code client_secret_basic} 또는 {@code client_secret_post} — 프로파일이 고른 하나
 * @param backchannelLogoutUri 세션이 끝난 것을 알릴 주소(Back-Channel Logout). 없으면 null — 그 client 에는 알리지 않는다
 * @param postLogoutRedirectUris 로그아웃 뒤 돌아갈 주소 — 로그아웃 요청의 {@code post_logout_redirect_uri} 와 글자까지 같아야 한다
 * @param requirePkce  PKCE(S256)를 요구하는가. 프로파일이 끈 서비스만 false 다({@code protocol.oidc.requirePkce}) — 그때도 RP 가 보낸 PKCE 는 검증한다
 */
public record OidcClient(String clientId, boolean active, List<String> secretHashes, Set<String> redirectUris, String authMethod,
                         String backchannelLogoutUri, Set<String> postLogoutRedirectUris, boolean requirePkce) {

    /** PKCE 를 요구하는 client(기본). */
    public OidcClient(String clientId, boolean active, List<String> secretHashes, Set<String> redirectUris, String authMethod,
                      String backchannelLogoutUri, Set<String> postLogoutRedirectUris) {
        this(clientId, active, secretHashes, redirectUris, authMethod, backchannelLogoutUri, postLogoutRedirectUris, true);
    }

    /** 로그아웃 뒤 돌아갈 곳이 없는 client. */
    public OidcClient(String clientId, boolean active, List<String> secretHashes, Set<String> redirectUris, String authMethod,
                      String backchannelLogoutUri) {
        this(clientId, active, secretHashes, redirectUris, authMethod, backchannelLogoutUri, Set.of());
    }

    /** 세션 종료를 받지 않는 client. */
    public OidcClient(String clientId, boolean active, List<String> secretHashes, Set<String> redirectUris, String authMethod) {
        this(clientId, active, secretHashes, redirectUris, authMethod, null, Set.of());
    }

    public static final String BASIC = "client_secret_basic";
    public static final String POST = "client_secret_post";
}
