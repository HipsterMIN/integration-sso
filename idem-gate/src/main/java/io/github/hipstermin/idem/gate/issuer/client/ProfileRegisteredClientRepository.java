package io.github.hipstermin.idem.gate.issuer.client;

import io.github.hipstermin.idem.gate.issuer.hub.HubGateway;
import io.github.hipstermin.idem.gate.issuer.hub.OidcClient;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.oidc.OidcScopes;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings;
import org.springframework.security.oauth2.server.authorization.settings.TokenSettings;

/**
 * client = 서비스 프로파일. hub 가 준 것으로 프레임워크의 {@link RegisteredClient} 를 만든다.
 *
 * <p>기관이 정하는 것은 주소(redirect_uri)와 인증 방식 하나, secret, PKCE 를 요구할지뿐이다. 나머지는 고정이다 —
 * 인가 코드만, 동의 화면 없음(동의는 hub 로그인 프런트가 받는다), 수명(설계 문서 §6.3):
 * 코드 60초 · 액세스 토큰 5분 · refresh 토큰 8시간(쓸 때마다 바뀌고, 그때마다 hub 가 세션이 살아 있는지 본다).
 *
 * <p>PKCE(S256)는 기본으로 필수다. 프로파일이 끈 서비스({@code protocol.oidc.requirePkce=false})에서는 {@code code_challenge}
 * 없는 인가 요청도 받는다 — 그때도 RP 가 보낸 PKCE 는 프레임워크가 그대로 검증한다(challenge 를 보냈으면 verifier 가 맞아야 하고,
 * challenge 없이 verifier 만 보낸 코드 교환은 거절된다). {@code plain} 은 어느 쪽에서도 받지 않는다.
 *
 * <p>id 와 client_id 는 같은 값(서비스 코드)이다.
 */
public class ProfileRegisteredClientRepository implements RegisteredClientRepository {

    private static final Logger log = LoggerFactory.getLogger(ProfileRegisteredClientRepository.class);

    static final Duration CODE_TTL = Duration.ofSeconds(60);
    static final Duration ACCESS_TOKEN_TTL = Duration.ofMinutes(5);
    static final Duration REFRESH_TOKEN_TTL = Duration.ofHours(8);

    private final HubGateway hub;

    public ProfileRegisteredClientRepository(HubGateway hub) {
        this.hub = hub;
    }

    @Override
    public void save(RegisteredClient registeredClient) {
        throw new UnsupportedOperationException("client 는 서비스 프로파일로만 만든다");
    }

    @Override
    public RegisteredClient findById(String id) {
        return findByClientId(id);
    }

    @Override
    public RegisteredClient findByClientId(String clientId) {
        if (clientId == null || clientId.isBlank()) return null;
        return hub.findClient(clientId).filter(OidcClient::active).map(ProfileRegisteredClientRepository::registered).orElse(null);
    }

    private static RegisteredClient registered(OidcClient client) {
        if (client.redirectUris() == null || client.redirectUris().isEmpty() || client.secretHashes() == null || client.secretHashes().isEmpty()) {
            // 주소나 secret 이 없는 프로파일로는 인가 코드 흐름을 돌 수 없다 — 없는 client 로 다룬다
            log.warn("redirect_uri 나 secret 이 없는 client 는 쓰지 않는다 (client={})", client.clientId());
            return null;
        }
        RegisteredClient.Builder builder = RegisteredClient.withId(client.clientId()).clientId(client.clientId())
                .clientSecret(ClientSecretHashes.join(client.secretHashes()))
                .clientAuthenticationMethod(OidcClient.POST.equals(client.authMethod())
                        ? ClientAuthenticationMethod.CLIENT_SECRET_POST : ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
                .scope(OidcScopes.OPENID).scope(OidcScopes.PROFILE)
                .clientSettings(ClientSettings.builder().requireProofKey(client.requirePkce()).requireAuthorizationConsent(false).build())
                .tokenSettings(TokenSettings.builder().authorizationCodeTimeToLive(CODE_TTL).accessTokenTimeToLive(ACCESS_TOKEN_TTL)
                        .refreshTokenTimeToLive(REFRESH_TOKEN_TTL).reuseRefreshTokens(false).build());
        client.redirectUris().forEach(builder::redirectUri);
        return builder.build();
    }
}
