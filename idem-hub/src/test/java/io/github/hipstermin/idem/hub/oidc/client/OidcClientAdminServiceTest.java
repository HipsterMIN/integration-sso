package io.github.hipstermin.idem.hub.oidc.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import io.github.hipstermin.idem.common.error.PlatformErrorCode;
import io.github.hipstermin.idem.common.error.PlatformException;
import io.github.hipstermin.idem.hub.audit.AuditLogPublisher;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
@DisplayName("OidcClientAdminService — 관리 API 가 보는 표준 OIDC client: 상태와 secret 발급 (2.0 PR-2.0-2h-1)")
class OidcClientAdminServiceTest {

    static final String ISSUER = "https://sso.agency.example";

    @Mock OidcClientDirectory directory;
    @Mock OidcClientSecretStore secrets;
    @Mock AuditLogPublisher audit;

    OidcClientAdminService sut;

    @BeforeEach
    void setUp() {
        sut = new OidcClientAdminService(directory, secrets, audit, ISSUER);
    }

    private static OidcClientView view(String code, boolean active) {
        return new OidcClientView(code, code, active, OidcClientView.AUTH_BASIC, List.of(),
                List.of("https://rp.example.org/cb"), List.of(), null, null);
    }

    @Test
    @DisplayName("상태: 표준 OIDC 프로파일이 곧 client 다 — client_id 는 서비스 코드, issuer 와 Discovery 는 gate 의 공개 주소")
    void status_ofAnOidcService() {
        Instant issuedAt = Instant.parse("2026-12-09T01:02:03Z");
        given(directory.find("AG1")).willReturn(Optional.of(view("AG1", true)));
        given(secrets.currentIssuedAt("AG1")).willReturn(Optional.of(issuedAt));

        OidcClientStatus status = sut.status("AG1");

        assertThat(status).isEqualTo(new OidcClientStatus("AG1", "AG1", ISSUER, ISSUER + "/.well-known/openid-configuration",
                true, true, List.of("https://rp.example.org/cb"), true, issuedAt));
    }

    @Test
    @DisplayName("상태: secret 을 발급하기 전이면 secretIssued=false — 꺼진 서비스는 enabled=false")
    void status_beforeTheFirstSecretAndWhenInactive() {
        given(directory.find("AG2")).willReturn(Optional.of(view("AG2", false)));
        given(secrets.currentIssuedAt("AG2")).willReturn(Optional.empty());

        OidcClientStatus status = sut.status("AG2");

        assertThat(status.provisioned()).isTrue();
        assertThat(status.enabled()).isFalse();
        assertThat(status.secretIssued()).isFalse();
        assertThat(status.secretRotatedAt()).isNull();
    }

    @Test
    @DisplayName("상태: 표준 OIDC 가 아닌 서비스는 client 가 아니다 — secret 저장소를 보지도 않는다")
    void status_ofANonOidcService() {
        given(directory.find("AG3")).willReturn(Optional.empty());

        OidcClientStatus status = sut.status("AG3");

        assertThat(status).isEqualTo(new OidcClientStatus("AG3", "AG3", ISSUER, ISSUER + "/.well-known/openid-configuration",
                false, false, List.of(), false, null));
        verifyNoInteractions(secrets);
    }

    @Test
    @DisplayName("issuer 끝의 / 는 뗀다 — Discovery 주소에 // 가 생기지 않는다")
    void issuer_trailingSlashIsTrimmed() {
        given(directory.find("AG3")).willReturn(Optional.empty());

        OidcClientStatus status = new OidcClientAdminService(directory, secrets, audit, ISSUER + "/").status("AG3");

        assertThat(status.issuer()).isEqualTo(ISSUER);
        assertThat(status.discoveryUrl()).isEqualTo(ISSUER + "/.well-known/openid-configuration");
    }

    @Test
    @DisplayName("발급: hub 가 43자(32바이트 base64url) secret 을 만들어 해시만 저장소에 두고, 원문은 응답으로만 내준다")
    void rotate_generatesStoresTheHashAndReturnsThePlaintextOnce() {
        given(directory.find("AG1")).willReturn(Optional.of(view("AG1", true)));

        OidcClientSecret issued = sut.rotateSecret("AG1", Duration.ofHours(24), "admin1", "cid");

        assertThat(issued.clientSecret()).matches("^[A-Za-z0-9_-]{43}$");
        assertThat(issued.serviceCode()).isEqualTo("AG1");
        assertThat(issued.clientId()).isEqualTo("AG1");
        assertThat(issued.issuer()).isEqualTo(ISSUER);
        assertThat(issued.discoveryUrl()).isEqualTo(ISSUER + "/.well-known/openid-configuration");
        ArgumentCaptor<String> hash = ArgumentCaptor.forClass(String.class);
        verify(secrets).replace(eq("AG1"), hash.capture(), eq(Duration.ofHours(24)), eq("admin1"), any(Instant.class));
        assertThat(hash.getValue()).isEqualTo(OidcClientSecretStore.hash(issued.clientSecret())).isNotEqualTo(issued.clientSecret());

        ArgumentCaptor<AuditLogPublisher.AuditEntry> entry = ArgumentCaptor.forClass(AuditLogPublisher.AuditEntry.class);
        verify(audit).publish(entry.capture());
        assertThat(entry.getValue().toString()).as("감사에 secret 도 해시도 남지 않는다")
                .contains(OidcClientAdminService.AUDIT_SECRET_ROTATED).contains("AG1").contains("admin1")
                .doesNotContain(issued.clientSecret()).doesNotContain(hash.getValue());
    }

    @Test
    @DisplayName("발급: 부를 때마다 다른 secret 이다")
    void rotate_neverRepeats() {
        given(directory.find("AG1")).willReturn(Optional.of(view("AG1", true)));
        Set<String> seen = new HashSet<>();

        for (int i = 0; i < 200; i++) seen.add(sut.rotateSecret("AG1", Duration.ZERO, "admin1", "cid").clientSecret());

        assertThat(seen).hasSize(200);
    }

    @Test
    @DisplayName("발급: 표준 OIDC 가 아닌 서비스면 E-HUB-121 — 아무것도 저장하지 않고 감사도 남기지 않는다")
    void rotate_refusesNonOidcServices() {
        given(directory.find("AG3")).willReturn(Optional.empty());

        assertThatThrownBy(() -> sut.rotateSecret("AG3", Duration.ZERO, "admin1", "cid"))
                .isInstanceOf(PlatformException.class)
                .extracting(e -> ((PlatformException) e).getErrorCode()).isEqualTo(PlatformErrorCode.IDO_PROTOCOL_MISMATCH);

        verifyNoInteractions(secrets, audit);
    }

    @Test
    @DisplayName("발급: 저장이 실패하면 감사를 남기지 않고 실패가 그대로 나간다 — 저장되지 않은 secret 이 응답으로 나가지 않는다")
    void rotate_storeFailurePropagates() {
        given(directory.find("AG1")).willReturn(Optional.of(view("AG1", true)));
        willThrow(new IllegalStateException("db down")).given(secrets).replace(anyString(), anyString(), any(), anyString(), any());

        assertThatThrownBy(() -> sut.rotateSecret("AG1", Duration.ZERO, "admin1", "cid")).isInstanceOf(IllegalStateException.class);

        verify(audit, never()).publish(any());
    }

    @Test
    @DisplayName("발급: 감사 기록이 실패해도 발급은 끝난 것이다 — secret 은 이미 저장됐고 응답으로 나간다")
    void rotate_auditFailureDoesNotUndoTheRotation() {
        given(directory.find("AG1")).willReturn(Optional.of(view("AG1", true)));
        willThrow(new IllegalStateException("audit down")).given(audit).publish(any());

        OidcClientSecret issued = sut.rotateSecret("AG1", Duration.ZERO, "admin1", "cid");

        assertThat(issued.clientSecret()).matches("^[A-Za-z0-9_-]{43}$");
        verify(secrets).replace(eq("AG1"), eq(OidcClientSecretStore.hash(issued.clientSecret())), eq(Duration.ZERO), eq("admin1"), any(Instant.class));
    }
}
