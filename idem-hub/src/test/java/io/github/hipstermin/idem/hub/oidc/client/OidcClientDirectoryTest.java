package io.github.hipstermin.idem.hub.oidc.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import io.github.hipstermin.idem.common.domain.AuthResult;
import io.github.hipstermin.idem.hub.domain.IntegrationType;
import io.github.hipstermin.idem.hub.serviceprofile.ServiceProfile;
import io.github.hipstermin.idem.hub.serviceprofile.ServiceProfileService;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
@DisplayName("OidcClientDirectory — client 는 서비스 프로파일 그 자체다 (2.0 PR-2.0-2d-1)")
class OidcClientDirectoryTest {

    @Mock ServiceProfileService profiles;
    @Mock OidcClientSecretStore secrets;
    @InjectMocks OidcClientDirectory directory;

    private static ServiceProfile profile(String code, IntegrationType type, ServiceProfile.Oidc oidc,
                                          ServiceProfile.ServiceStatus status, ServiceProfile.Session session) {
        return ServiceProfile.builder()
                .schemaVersion(1)
                .service(new ServiceProfile.Service(code, "기관", status))
                .protocol(ServiceProfile.Protocol.builder().type(type).oidc(oidc).build())
                .policy(new ServiceProfile.Policy(AuthResult.AuthLevel.L1, null, null, session, null, null, null))
                .build();
    }

    private static ServiceProfile.Oidc oidc(String authMethod) {
        return new ServiceProfile.Oidc(List.of("https://rp.example.org/cb", "https://rp.example.org/cb2"),
                List.of("https://rp.example.org/bye"), "https://rp.example.org/bc", authMethod);
    }

    @Test
    @DisplayName("표준 OIDC 프로파일 → client: 코드가 client_id, 등록 주소와 secret 해시가 그대로 나간다")
    void oidcProfileIsTheClient() {
        given(profiles.find("AG1")).willReturn(Optional.of(profile("AG1", IntegrationType.OIDC_RP, oidc(null),
                ServiceProfile.ServiceStatus.ACTIVE, new ServiceProfile.Session(15, 240, null))));
        given(secrets.liveHashes(eq("AG1"), any())).willReturn(List.of("aa", "bb"));

        OidcClientView view = directory.find("AG1").orElseThrow();

        assertThat(view.clientId()).isEqualTo("AG1");
        assertThat(view.serviceCode()).isEqualTo("AG1");
        assertThat(view.active()).isTrue();
        assertThat(view.clientAuthMethod()).isEqualTo("client_secret_basic");      // 프로파일이 정하지 않으면 basic
        assertThat(view.secretHashes()).containsExactly("aa", "bb");
        assertThat(view.redirectUris()).containsExactly("https://rp.example.org/cb", "https://rp.example.org/cb2");
        assertThat(view.postLogoutRedirectUris()).containsExactly("https://rp.example.org/bye");
        assertThat(view.backchannelLogoutUri()).isEqualTo("https://rp.example.org/bc");
        assertThat(view.sessionPolicy()).isEqualTo(new OidcClientView.SessionPolicy(15, 240, null));
        assertThat(view.requirePkce()).as("프로파일이 정하지 않으면 PKCE 는 필수다").isTrue();
    }

    @Test
    @DisplayName("PKCE 는 프로파일이 끈 서비스에서만 꺼진다 — requirePkce=false 만 false 로 나간다")
    void pkceIsRequiredUnlessTheProfileTurnsItOff() {
        ServiceProfile.Oidc off = new ServiceProfile.Oidc(List.of("https://rp.example.org/cb"), null, null, null, false);
        ServiceProfile.Oidc on = new ServiceProfile.Oidc(List.of("https://rp.example.org/cb"), null, null, null, true);
        given(profiles.find("OFF")).willReturn(Optional.of(profile("OFF", IntegrationType.OIDC_RP, off, ServiceProfile.ServiceStatus.ACTIVE, null)));
        given(profiles.find("ON")).willReturn(Optional.of(profile("ON", IntegrationType.OIDC_RP, on, ServiceProfile.ServiceStatus.ACTIVE, null)));

        assertThat(directory.find("OFF").orElseThrow().requirePkce()).isFalse();
        assertThat(directory.find("ON").orElseThrow().requirePkce()).isTrue();
    }

    @Test
    @DisplayName("프로파일이 고른 인증 방식 하나만 나간다 — CLIENT_SECRET_POST → client_secret_post")
    void authMethodFollowsProfile() {
        given(profiles.find("AG2")).willReturn(Optional.of(profile("AG2", IntegrationType.OIDC_RP,
                oidc(ServiceProfile.Oidc.AUTH_POST), ServiceProfile.ServiceStatus.ACTIVE, null)));
        given(secrets.liveHashes(eq("AG2"), any())).willReturn(List.of());

        OidcClientView view = directory.find("AG2").orElseThrow();

        assertThat(view.clientAuthMethod()).isEqualTo("client_secret_post");
        assertThat(view.secretHashes()).isEmpty();          // secret 을 아직 발급하지 않은 client — gate 는 인증할 수 없는 client 로 다룬다
        assertThat(view.sessionPolicy()).isNull();
    }

    @Test
    @DisplayName("꺼진 서비스는 active=false 로 답한다 — 없는 것과 구별된다(gate 는 둘 다 받지 않는다)")
    void inactiveServiceIsMarked() {
        given(profiles.find("AG3")).willReturn(Optional.of(profile("AG3", IntegrationType.OIDC_RP, oidc(null),
                ServiceProfile.ServiceStatus.INACTIVE, null)));
        given(secrets.liveHashes(eq("AG3"), any())).willReturn(List.of("aa"));

        assertThat(directory.find("AG3").orElseThrow().active()).isFalse();
    }

    @Test
    @DisplayName("Handoff 로 붙는 서비스는 client 가 아니다 — 표준 OIDC 로 열리지 않는다")
    void handoffServiceIsNotAClient() {
        given(profiles.find("AG4")).willReturn(Optional.of(profile("AG4", IntegrationType.DIRECT, null,
                ServiceProfile.ServiceStatus.ACTIVE, null)));

        assertThat(directory.find("AG4")).isEmpty();
        verify(secrets, never()).liveHashes(anyString(), any());
    }

    @Test
    @DisplayName("없는 서비스는 client 가 아니다")
    void unknownServiceIsNotAClient() {
        given(profiles.find("NOPE")).willReturn(Optional.empty());

        assertThat(directory.find("NOPE")).isEmpty();
    }

    @ParameterizedTest(name = "[{index}] \"{0}\"")
    @ValueSource(strings = {"", " ", "A", "AG 1", "AG/1", "AG%2F1", "../AG1", "AG1\n", "idem-svc-AG1;x",
            "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"})
    @DisplayName("서비스 코드 꼴이 아닌 client_id 는 조회하지 않는다")
    void malformedClientIdIsNotLookedUp(String clientId) {
        assertThat(directory.find(clientId)).isEmpty();
        verify(profiles, never()).find(anyString());
    }

    @Test
    @DisplayName("null client_id 도 조회하지 않는다")
    void nullClientId() {
        assertThat(directory.find(null)).isEmpty();
        verify(profiles, never()).find(anyString());
    }
}
