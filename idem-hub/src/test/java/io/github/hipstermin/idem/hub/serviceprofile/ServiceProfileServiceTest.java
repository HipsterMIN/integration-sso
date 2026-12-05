package io.github.hipstermin.idem.hub.serviceprofile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import io.github.hipstermin.idem.common.error.PlatformErrorCode;
import io.github.hipstermin.idem.common.error.PlatformException;
import io.github.hipstermin.idem.hub.audit.AuditLogPublisher;
import io.github.hipstermin.idem.hub.domain.IntegrationType;
import io.github.hipstermin.idem.hub.infrastructure.jpa.entity.AgencyMetaJpaEntity;
import io.github.hipstermin.idem.hub.infrastructure.jpa.repository.AgencyMetaJpaRepository;
import io.github.hipstermin.idem.hub.tenant.TenantJpaRepository;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
@DisplayName("ServiceProfileService — 검증·투영·이력")
class ServiceProfileServiceTest {

    @Mock AgencyMetaJpaRepository jpaRepository;
    @Mock TenantJpaRepository     tenantRepository;
    @Mock JdbcTemplate            jdbcTemplate;
    @Mock AuditLogPublisher       auditLogPublisher;
    @Mock io.github.hipstermin.idem.hub.protocol.oidcrp.OidcRpClientProvisioner oidcRpProvisioner;
    @Mock io.github.hipstermin.idem.hub.oidc.client.OidcClientSecretStore oidcClientSecrets;

    private final ObjectMapper om = new ObjectMapper();
    private ServiceProfileService service;

    @BeforeEach
    void setUp() {
        lenient().when(tenantRepository.existsById("DEFAULT")).thenReturn(true);
        service = new ServiceProfileService(jpaRepository, tenantRepository, new ServiceProfileMapper(om), new ServiceProfileValidator(),
                jdbcTemplate, auditLogPublisher, oidcRpProvisioner, oidcClientSecrets);
        lenient().when(jpaRepository.save(any(AgencyMetaJpaEntity.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private JsonNode body(String code, String extra) throws Exception {
        return om.readTree("{\"schemaVersion\":1,\"service\":{\"code\":\"" + code + "\",\"name\":\"기관\"},"
                + "\"protocol\":{\"type\":\"BRIDGE\",\"endpoints\":{\"bridge\":\"https://b.example.org/push\"}},"
                + "\"policy\":{\"minAuthLevel\":\"L2\",\"policyVersion\":\"1.1\"}" + extra + "}");
    }

    @Test
    @DisplayName("S6: OIDC_RP 프로파일 저장은 같은 흐름에서 Keycloak client 를 프로비저닝하고, DIRECT 는 Keycloak 을 부르지 않는다")
    void put_oidcRp_provisions_direct_doesNot() throws Exception {
        given(jpaRepository.findById("AG_OIDC")).willReturn(Optional.empty());
        given(jpaRepository.save(org.mockito.ArgumentMatchers.any())).willAnswer(inv -> inv.getArgument(0));
        String oidc = """
                {"schemaVersion":1,"service":{"code":"AG_OIDC","name":"OIDC 기관"},
                 "protocol":{"type":"OIDC_RP","oidc":{"redirectUris":["https://rp.example.org/cb"]}},
                 "policy":{"minAuthLevel":"L1"}}
                """;
        service.put("AG_OIDC", om.readTree(oidc), "admin", null, "cid");
        org.mockito.Mockito.verify(oidcRpProvisioner).sync(org.mockito.ArgumentMatchers.argThat(p ->
                p.protocol().type() == io.github.hipstermin.idem.hub.domain.IntegrationType.OIDC_RP
                        && p.protocol().oidc().redirectUris().contains("https://rp.example.org/cb")), eq("admin"), eq("cid"));

        given(jpaRepository.findById("AG_DIRECT")).willReturn(Optional.empty());
        service.put("AG_DIRECT", om.readTree("""
                {"schemaVersion":1,"service":{"code":"AG_DIRECT","name":"기관"},"protocol":{"type":"DIRECT"},"policy":{"minAuthLevel":"L1"}}
                """), "admin", null, "cid");
        org.mockito.Mockito.verify(oidcRpProvisioner, org.mockito.Mockito.times(1)).sync(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("2.0: 표준 OIDC 를 그만 쓰는 서비스의 client secret 은 지운다 — 유형이 그대로면 건드리지 않는다")
    void put_leavingOidcRp_deletesClientSecrets() throws Exception {
        AgencyMetaJpaEntity oidcService = AgencyMetaJpaEntity.builder()
                .agencyCode("AG_WAS_OIDC").officialName("옛 OIDC 기관").minAuthLevel("L1").policyVersion("1.0")
                .integrationType(IntegrationType.OIDC_RP).active(true).build();
        given(jpaRepository.findById("AG_WAS_OIDC")).willReturn(Optional.of(oidcService));

        service.put("AG_WAS_OIDC", om.readTree("""
                {"schemaVersion":1,"service":{"code":"AG_WAS_OIDC","name":"기관"},
                 "protocol":{"type":"OIDC_RP","oidc":{"redirectUris":["https://rp.example.org/cb2"]}},"policy":{"minAuthLevel":"L1"}}
                """), "admin", null, "cid");
        org.mockito.Mockito.verify(oidcClientSecrets, org.mockito.Mockito.never()).deleteAll(anyString());

        service.put("AG_WAS_OIDC", om.readTree("""
                {"schemaVersion":1,"service":{"code":"AG_WAS_OIDC","name":"기관"},"protocol":{"type":"DIRECT"},"policy":{"minAuthLevel":"L1"}}
                """), "admin", null, "cid");
        org.mockito.Mockito.verify(oidcClientSecrets).deleteAll("AG_WAS_OIDC");

        // 처음부터 표준 OIDC 가 아니던 서비스는 건드리지 않는다
        service.put("AG_WAS_OIDC", om.readTree("""
                {"schemaVersion":1,"service":{"code":"AG_WAS_OIDC","name":"기관"},"protocol":{"type":"DIRECT"},"policy":{"minAuthLevel":"L2"}}
                """), "admin", null, "cid");
        org.mockito.Mockito.verify(oidcClientSecrets, org.mockito.Mockito.times(1)).deleteAll(anyString());
    }

    @Test
    @DisplayName("S6: 프로비저닝 실패(E-IDO-122)는 put 밖으로 나간다 — 트랜잭션이 저장을 되돌린다")
    void put_oidcRp_provisionFailure_propagates() throws Exception {
        given(jpaRepository.findById("AG_OIDC2")).willReturn(Optional.empty());
        given(jpaRepository.save(org.mockito.ArgumentMatchers.any())).willAnswer(inv -> inv.getArgument(0));
        given(oidcRpProvisioner.sync(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .willThrow(new PlatformException(PlatformErrorCode.IDO_OIDC_PROVISION_FAILED, "cid", "kc down"));
        assertThatThrownBy(() -> service.put("AG_OIDC2", om.readTree("""
                {"schemaVersion":1,"service":{"code":"AG_OIDC2","name":"x"},
                 "protocol":{"type":"OIDC_RP","oidc":{"redirectUris":["https://rp.example.org/cb"]}},"policy":{"minAuthLevel":"L1"}}
                """), "admin", null, "cid"))
                .isInstanceOf(PlatformException.class)
                .extracting(e -> ((PlatformException) e).getErrorCode())
                .isEqualTo(PlatformErrorCode.IDO_OIDC_PROVISION_FAILED);
    }

    @Test
    @DisplayName("스키마 위반이면 저장하지 않고 400(E-IDO-113)")
    void put_invalid_rejected() throws Exception {
        JsonNode bad = om.readTree("{\"schemaVersion\":1,\"service\":{\"code\":\"AG\"}}");

        assertThatThrownBy(() -> service.put("AG", bad, "admin", null, "cid"))
                .isInstanceOf(PlatformException.class)
                .satisfies(ex -> assertThat(((PlatformException) ex).getErrorCode())
                        .isEqualTo(PlatformErrorCode.IDO_INVALID_TENANT_PROFILE));
        verify(jpaRepository, never()).save(any());
        verify(jdbcTemplate, never()).update(anyString(), any(Object[].class));
    }

    @Test
    @DisplayName("경로 코드와 본문 service.code 가 다르면 400")
    void put_codeMismatch_rejected() throws Exception {
        assertThatThrownBy(() -> service.put("AG_A", body("AG_B", ""), "admin", null, "cid"))
                .isInstanceOf(PlatformException.class)
                .hasMessageContaining("AG_A").hasMessageContaining("AG_B");
        verify(jpaRepository, never()).save(any());
    }

    @Test
    @DisplayName("신규 기관: 프로파일만으로 생성되고 컬럼이 투영되며 이력 1건이 남는다")
    void put_newTenant_createsAndProjects() throws Exception {
        given(jpaRepository.findById("AG_NEW")).willReturn(Optional.empty());

        ServiceProfile result = service.put("AG_NEW", body("AG_NEW", ",\"ui\":{\"brandName\":\"신규\"}"), "admin", "onboard", "cid");

        ArgumentCaptor<AgencyMetaJpaEntity> saved = ArgumentCaptor.forClass(AgencyMetaJpaEntity.class);
        verify(jpaRepository).save(saved.capture());
        AgencyMetaJpaEntity e = saved.getValue();
        assertThat(e.getAgencyCode()).isEqualTo("AG_NEW");
        assertThat(e.getIntegrationType()).isEqualTo(IntegrationType.BRIDGE);
        assertThat(e.getBridgeEndpoint()).isEqualTo("https://b.example.org/push");
        assertThat(e.getMinAuthLevel()).isEqualTo("L2");
        assertThat(e.getPolicyVersion()).isEqualTo("1.1");
        assertThat(e.getProfile()).contains("\"brandName\":\"신규\"");
        assertThat(e.getProfileSchemaVersion()).isEqualTo(1);

        verify(jdbcTemplate).update(anyString(), any(), eq("AG_NEW"), eq("1.1"), anyString(), eq("admin"), eq("onboard"));
        verify(auditLogPublisher).publish(any(AuditLogPublisher.AuditEntry.class));
        assertThat(result.service().code()).isEqualTo("AG_NEW");
        assertThat(result.ui().brandName()).isEqualTo("신규");
    }

    @Test
    @DisplayName("기존 기관: 변경 전 프로파일이 이력 스냅샷으로 남는다")
    void put_existingTenant_recordsPreviousSnapshot() throws Exception {
        AgencyMetaJpaEntity existing = AgencyMetaJpaEntity.builder()
                .agencyCode("AG_OLD").officialName("옛 기관").minAuthLevel("L1").policyVersion("1.0")
                .integrationType(IntegrationType.DIRECT).active(true)
                .profile("{\"schemaVersion\":1,\"service\":{\"code\":\"AG_OLD\",\"name\":\"옛 기관\"},\"protocol\":{\"type\":\"DIRECT\"},\"policy\":{\"minAuthLevel\":\"L1\"}}")
                .build();
        given(jpaRepository.findById("AG_OLD")).willReturn(Optional.of(existing));

        service.put("AG_OLD", body("AG_OLD", ""), "admin", null, "cid");

        ArgumentCaptor<Object> snapshot = ArgumentCaptor.forClass(Object.class);
        verify(jdbcTemplate).update(anyString(), any(), eq("AG_OLD"), eq("1.1"), snapshot.capture(), eq("admin"), eq("프로파일 갱신"));
        assertThat(snapshot.getValue().toString()).contains("\"name\":\"옛 기관\"").contains("\"type\":\"DIRECT\"");
        assertThat(existing.getIntegrationType()).isEqualTo(IntegrationType.BRIDGE);
        assertThat(existing.getOfficialName()).isEqualTo("기관");
    }

    @Test
    @DisplayName("없는 기관 조회는 AGENCY_NOT_REGISTERED")
    void get_missing_throws() {
        given(jpaRepository.findById("NOPE")).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.get("NOPE"))
                .isInstanceOf(PlatformException.class)
                .satisfies(ex -> assertThat(((PlatformException) ex).getErrorCode())
                        .isEqualTo(PlatformErrorCode.AGENCY_NOT_REGISTERED));
    }

    @Test
    @DisplayName("S4b: service.tenant 가 등록되지 않은 Tenant 면 400(E-IDO-113) 으로 거부한다")
    void unknownTenant_rejected() throws Exception {
        given(tenantRepository.existsById("NOPE_T")).willReturn(false);
        JsonNode body = om.readTree("""
                {"schemaVersion":1,"service":{"code":"AG_T","name":"x","tenant":"NOPE_T"},
                 "protocol":{"type":"DIRECT"},"policy":{"minAuthLevel":"L1"}}
                """);
        assertThatThrownBy(() -> service.put("AG_T", body, "admin", null, "cid-t"))
                .isInstanceOf(PlatformException.class)
                .hasMessageContaining("NOPE_T");
        verify(jpaRepository, never()).save(any());
    }
}
