package io.github.hipstermin.idem.gate.issuer.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import io.github.hipstermin.idem.gate.issuer.HubStub;
import io.github.hipstermin.idem.gate.issuer.hub.OidcClient;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;

@DisplayName("client = 서비스 프로파일 — 기관이 정하는 것은 주소 · 인증 방식 · secret 뿐이고 나머지는 고정이다. secret 은 해시로만 대조한다")
class ProfileClientTest {

    final HubStub hub = new HubStub();
    final ProfileRegisteredClientRepository clients = new ProfileRegisteredClientRepository(hub);
    final ClientSecretHashes secrets = new ClientSecretHashes(CryptoProviders.current());

    static String hash(String secret) {
        return CryptoProviders.current().sha256Hex(secret);
    }

    @Test
    @DisplayName("고정 규칙 — 인가 코드와 refresh 만, PKCE 필수, 동의 화면 없음, 코드 60초 · 액세스 토큰 5분 · refresh 8시간(회전)")
    void fixedRules() {
        hub.clients.put("svc-a", new OidcClient("svc-a", true, List.of(hash("s1")), Set.of("https://rp.example.org/cb"), OidcClient.POST));

        RegisteredClient client = clients.findByClientId("svc-a");

        assertThat(client.getId()).isEqualTo("svc-a").isEqualTo(client.getClientId());
        assertThat(client.getAuthorizationGrantTypes()).containsExactlyInAnyOrder(AuthorizationGrantType.AUTHORIZATION_CODE, AuthorizationGrantType.REFRESH_TOKEN);
        assertThat(client.getClientAuthenticationMethods()).containsExactly(ClientAuthenticationMethod.CLIENT_SECRET_POST);
        assertThat(client.getRedirectUris()).containsExactly("https://rp.example.org/cb");
        assertThat(client.getScopes()).containsExactlyInAnyOrder("openid", "profile");
        assertThat(client.getClientSettings().isRequireProofKey()).isTrue();
        assertThat(client.getClientSettings().isRequireAuthorizationConsent()).isFalse();
        assertThat(client.getTokenSettings().getAuthorizationCodeTimeToLive()).isEqualTo(Duration.ofSeconds(60));
        assertThat(client.getTokenSettings().getAccessTokenTimeToLive()).isEqualTo(Duration.ofMinutes(5));
        assertThat(client.getTokenSettings().getRefreshTokenTimeToLive()).isEqualTo(Duration.ofHours(8));
        assertThat(client.getTokenSettings().isReuseRefreshTokens()).isFalse();
        assertThat(clients.findById("svc-a").getClientId()).isEqualTo("svc-a");
        assertThatThrownBy(() -> clients.save(client)).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("PKCE — 프로파일이 끈 서비스만 요구하지 않는다. 나머지 규칙은 같다")
    void pkceFollowsTheProfile() {
        hub.clients.put("svc-nopkce", new OidcClient("svc-nopkce", true, List.of(hash("s1")), Set.of("https://rp.example.org/cb"), OidcClient.BASIC,
                null, Set.of(), false));
        hub.clients.put("svc-pkce", new OidcClient("svc-pkce", true, List.of(hash("s1")), Set.of("https://rp.example.org/cb"), OidcClient.BASIC,
                null, Set.of(), true));

        RegisteredClient off = clients.findByClientId("svc-nopkce");
        assertThat(off.getClientSettings().isRequireProofKey()).isFalse();
        assertThat(off.getClientSettings().isRequireAuthorizationConsent()).isFalse();
        assertThat(off.getAuthorizationGrantTypes()).containsExactlyInAnyOrder(AuthorizationGrantType.AUTHORIZATION_CODE, AuthorizationGrantType.REFRESH_TOKEN);
        assertThat(clients.findByClientId("svc-pkce").getClientSettings().isRequireProofKey()).isTrue();
    }

    @Test
    @DisplayName("없는 client 로 다루는 것 — 모르는 서비스, 꺼진 서비스, 주소나 secret 이 없는 프로파일, 빈 client_id")
    void treatedAsUnknown() {
        hub.clients.put("off", new OidcClient("off", false, List.of(hash("s")), Set.of("https://rp.example.org/cb"), OidcClient.BASIC));
        hub.clients.put("no-uri", new OidcClient("no-uri", true, List.of(hash("s")), Set.of(), OidcClient.BASIC));
        hub.clients.put("no-secret", new OidcClient("no-secret", true, List.of(), Set.of("https://rp.example.org/cb"), OidcClient.BASIC));

        for (String id : new String[] {"nobody", "off", "no-uri", "no-secret", "", " "}) {
            assertThat(clients.findByClientId(id)).as(id).isNull();
        }
        assertThat(clients.findByClientId(null)).isNull();
    }

    @Test
    @DisplayName("secret 대조 — 해시 여럿 가운데 하나와 맞으면 된다(회전). 해시를 secret 으로 내는 것은 통하지 않는다")
    void secretMatching() {
        String stored = ClientSecretHashes.join(List.of(hash("new-secret"), hash("old-secret")));

        assertThat(secrets.matches("new-secret", stored)).isTrue();
        assertThat(secrets.matches("old-secret", stored)).isTrue();
        assertThat(secrets.matches("other", stored)).isFalse();
        assertThat(secrets.matches(hash("new-secret"), stored)).isFalse();
        assertThat(secrets.matches("", stored)).isFalse();
        assertThat(secrets.matches("new-secret", "")).isFalse();
        assertThat(secrets.matches("new-secret", null)).isFalse();
        assertThat(secrets.matches(null, stored)).isFalse();
        assertThat(secrets.upgradeEncoding(stored)).isFalse();               // 프레임워크가 secret 을 "다시 인코딩해 저장" 하지 않게
    }
}
