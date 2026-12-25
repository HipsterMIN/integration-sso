package io.github.hipstermin.idem.hub.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("기관별 자격증명의 참조 — 환경변수 이름으로 바뀌는 꼴과 그 겹침(2.0 fix-10, 4차 점검 H4)")
class AgencyCredentialRefTest {

    @Test
    @DisplayName("SCIM 토큰의 참조는 서비스마다 하나다 — 그 참조가 가리키는 환경변수는 SECRETS_AGENCY_{CODE}_SCIM_TOKEN")
    void scimTokenRef() {
        assertThat(AgencyCredentialStore.scimTokenRef("AG1")).isEqualTo("secrets/agency/AG1/scim-token");
        assertThat(AgencyCredentialStore.toEnvVarName(AgencyCredentialStore.scimTokenRef("gov-portal"))).isEqualTo("SECRETS_AGENCY_GOV_PORTAL_SCIM_TOKEN");
    }

    @Test
    @DisplayName("서로 다른 글이 같은 환경변수 이름이 된다 — 그래서 참조의 이름 자리를 고정하고 새 코드의 겹침을 막는다")
    void differentRefsCanNameTheSameVariable() {
        // 코드 GOV 의 서비스가 이름을 PORTAL_scim-token 으로 적으면 코드 GOV_PORTAL 의 토큰과 같은 환경변수다
        assertThat(AgencyCredentialStore.toEnvVarName("secrets/agency/GOV/PORTAL_scim-token"))
                .isEqualTo(AgencyCredentialStore.toEnvVarName(AgencyCredentialStore.scimTokenRef("GOV_PORTAL")));
        assertThat(AgencyCredentialStore.envSegment("gov-portal")).isEqualTo(AgencyCredentialStore.envSegment("GOV_PORTAL")).isEqualTo("GOV_PORTAL");
    }

    @Test
    @DisplayName("새 코드가 있는 코드와 대소문자 · 구분 기호만 다르면 그 코드를 돌려준다. 자기 자신과 다른 코드는 겹치지 않는다")
    void collidingCode() {
        List<String> existing = List.of("AG1", "GOV_PORTAL", "svc-a");
        assertThat(AgencyCredentialStore.collidingCode("gov-portal", existing)).contains("GOV_PORTAL");
        assertThat(AgencyCredentialStore.collidingCode("SVC_A", existing)).contains("svc-a");
        assertThat(AgencyCredentialStore.collidingCode("ag1", existing)).contains("AG1");
        assertThat(AgencyCredentialStore.collidingCode("AG1", existing)).as("자기 자신").isEmpty();
        assertThat(AgencyCredentialStore.collidingCode("GOV", existing)).as("앞머리만 같은 코드").isEmpty();
        assertThat(AgencyCredentialStore.collidingCode("NEW_SVC", existing)).isEmpty();
    }
}
