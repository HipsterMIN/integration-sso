package io.github.hipstermin.idem.gate.issuer.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.hipstermin.idem.common.util.UuidV7;
import io.github.hipstermin.idem.gate.issuer.login.UserLogin;
import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("감사 사건 — id 는 난 시각의 UUID v7, 시각은 밀리초까지, 주체는 셋(이용자 · client · gate), 토큰을 싣는 칸이 없다")
class IssuerAuditEventTest {

    static final Instant T = Instant.parse("2026-12-06T08:30:15.123456789Z");
    static final UserLogin KIM = new UserLogin("user-kim", "pairwise-kim-svc-a", "svc-a", "L2", "LOCAL_PASSWORD", T.minusSeconds(20), "sid-1");

    @Test
    @DisplayName("id 는 사건이 난 시각으로 만든 UUID v7 이다 — hub 의 감사 행은 id 가 시간 순서다. 시각은 밀리초까지로 맞춘다(id 의 시각과 같게)")
    void idIsUuidV7OfOccurredAt() {
        IssuerAuditEvent event = IssuerAuditEvent.of(IssuerAuditEvent.TOKEN_ISSUED, T, KIM).build();

        assertThat(event.occurredAt()).isEqualTo(Instant.parse("2026-12-06T08:30:15.123Z"));
        assertThat(UuidV7.epochMillisOf(event.id())).isEqualTo(event.occurredAt().toEpochMilli());
        // 먼저 난 사건의 id 가 사전순으로도 앞이다 — 나중에 만들어도
        IssuerAuditEvent earlier = IssuerAuditEvent.of(IssuerAuditEvent.TOKEN_ISSUED, T.minusMillis(1), KIM).build();
        assertThat(earlier.id().compareTo(event.id())).isNegative();
        // 같은 조립기로 두 번 만들면 다른 사건이다
        IssuerAuditEvent.Builder builder = IssuerAuditEvent.ofClient(IssuerAuditEvent.TOKEN_DENIED, T, "svc-a");
        assertThat(builder.build().id()).isNotEqualTo(builder.build().id());
    }

    @Test
    @DisplayName("이용자의 사건 — 주체는 플랫폼 ID, 서비스는 로그인의 서비스, sid 는 metadata 에. 서비스별 가명(sub)은 싣지 않는다")
    void userEvent() {
        IssuerAuditEvent event = IssuerAuditEvent.of(IssuerAuditEvent.TOKEN_ISSUED, T, KIM).authorization("auth-1").sourceIp("203.0.113.7")
                .with("grant", "authorization_code").with("nothing", null).build();

        assertThat(event.action()).isEqualTo("OIDC_TOKEN_ISSUED");
        assertThat(event.success()).isTrue();
        assertThat(event.actorType()).isEqualTo("USER");
        assertThat(event.actorId()).isEqualTo("user-kim");
        assertThat(event.clientId()).isEqualTo("svc-a");
        assertThat(event.resourceType()).isEqualTo("OIDC_AUTHORIZATION");
        assertThat(event.resourceId()).isEqualTo("auth-1");
        assertThat(event.sourceIp()).isEqualTo("203.0.113.7");
        assertThat(event.detail()).isNull();
        assertThat(event.metadata()).isEqualTo(Map.of("sid", "sid-1", "grant", "authorization_code"));       // null 은 넣지 않는다
        assertThat(String.valueOf(event)).doesNotContain("pairwise-kim-svc-a");
    }

    @Test
    @DisplayName("client 의 사건 — 주체가 client 다(hub 감사의 주체 유형 AGENCY). 실패는 까닭과 함께. client 를 모르면 비워 둔다")
    void clientEvent() {
        IssuerAuditEvent denied = IssuerAuditEvent.ofClient(IssuerAuditEvent.TOKEN_DENIED, T, "svc-a").failure("invalid_client").build();

        assertThat(denied.actorType()).isEqualTo("AGENCY");
        assertThat(denied.actorId()).isEqualTo("svc-a");
        assertThat(denied.clientId()).isEqualTo("svc-a");
        assertThat(denied.success()).isFalse();
        assertThat(denied.detail()).isEqualTo("invalid_client");
        assertThat(denied.resourceType()).isNull();
        assertThat(denied.metadata()).isEmpty();

        IssuerAuditEvent unknown = IssuerAuditEvent.ofClient(IssuerAuditEvent.TOKEN_DENIED, T, null).failure("invalid_client").build();
        assertThat(unknown.actorType()).isEqualTo("AGENCY");
        assertThat(unknown.actorId()).isNull();
        assertThat(unknown.clientId()).isNull();
    }

    @Test
    @DisplayName("gate 가 스스로 한 일 — 주체는 SYSTEM · idem-gate, 대상은 세션(sid)")
    void systemEvent() {
        IssuerAuditEvent event = IssuerAuditEvent.ofSystem(IssuerAuditEvent.BACKCHANNEL_LOGOUT, T, "svc-a").session("sid-1")
                .failure("RP 가 받지 않는다 (503)").with("attempts", 9).build();

        assertThat(event.actorType()).isEqualTo("SYSTEM");
        assertThat(event.actorId()).isEqualTo("idem-gate");
        assertThat(event.clientId()).isEqualTo("svc-a");
        assertThat(event.resourceType()).isEqualTo("SESSION");
        assertThat(event.resourceId()).isEqualTo("sid-1");
        assertThat(event.success()).isFalse();
        assertThat(event.detail()).isEqualTo("RP 가 받지 않는다 (503)");
        assertThat(event.metadata()).isEqualTo(Map.of("attempts", 9));
    }

    @Test
    @DisplayName("만든 사건은 바뀌지 않는다 — metadata 를 고칠 수 없고, 조립기를 더 만져도 이미 만든 사건은 그대로다")
    void eventIsImmutable() {
        IssuerAuditEvent.Builder builder = IssuerAuditEvent.ofClient(IssuerAuditEvent.TOKEN_DENIED, T, "svc-a").with("error", "invalid_grant");
        IssuerAuditEvent event = builder.build();
        builder.with("later", "x").failure("나중에");

        assertThat(event.metadata()).isEqualTo(Map.of("error", "invalid_grant"));
        assertThat(event.success()).isTrue();
        assertThatThrownBy(() -> event.metadata().put("k", "v")).isInstanceOf(UnsupportedOperationException.class);

        // 넘겨준 Map 을 나중에 고쳐도 사건은 그대로다
        Map<String, Object> given = new LinkedHashMap<>(Map.of("a", 1));
        IssuerAuditEvent direct = new IssuerAuditEvent(UuidV7.generateAt(T), T, "OIDC_X", true, "SYSTEM", null, null, null, null, null, null, given);
        given.put("b", 2);
        assertThat(direct.metadata()).isEqualTo(Map.of("a", 1));
        assertThat(new IssuerAuditEvent(UuidV7.generateAt(T), T, "OIDC_X", true, "SYSTEM", null, null, null, null, null, null, null).metadata()).isEmpty();
    }

    @Test
    @DisplayName("id · 시각 · 사건 이름 · 주체 유형이 없으면 만들지 않는다")
    void requiredParts() {
        String id = UuidV7.generateAt(T);
        assertThatThrownBy(() -> new IssuerAuditEvent(" ", T, "OIDC_X", true, "SYSTEM", null, null, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new IssuerAuditEvent(id, null, "OIDC_X", true, "SYSTEM", null, null, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new IssuerAuditEvent(id, T, "", true, "SYSTEM", null, null, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new IssuerAuditEvent(id, T, "OIDC_X", true, null, null, null, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("사건의 칸은 정해져 있다 — 토큰 · 코드 · secret 을 싣는 칸이 없다(칸을 늘리면 이 테스트를 고치면서 무엇을 싣는지 다시 본다)")
    void componentsAreFixed() {
        assertThat(Arrays.stream(IssuerAuditEvent.class.getRecordComponents()).map(RecordComponent::getName))
                .containsExactly("id", "occurredAt", "action", "success", "actorType", "actorId", "resourceType", "resourceId", "clientId",
                        "sourceIp", "detail", "metadata");
    }
}
