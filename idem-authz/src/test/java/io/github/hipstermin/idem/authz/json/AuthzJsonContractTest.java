package io.github.hipstermin.idem.authz.json;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.hipstermin.idem.authz.api.dto.AuthzEventResponse;
import io.github.hipstermin.idem.common.json.JsonContractExpectations;
import io.github.hipstermin.idem.common.json.JsonContractProbe;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson2.autoconfigure.Jackson2AutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * authz 의 직렬화 계약. 이 앱의 ObjectMapper 는 Spring Boot 가 자동 구성한다 — 실제 {@code application.yml} 을 읽힌 자동 구성으로
 * 매퍼를 얻어 탐침을 돌린다. 기대값은 2.0 PR-2.0-1b(Jackson 3 이행) 직전의 Jackson 2.21 동작이다.
 */
@DisplayName("authz 직렬화 계약 — 자동 구성 매퍼와 응답 형식")
class AuthzJsonContractTest {

    /** main 의 application.yml(spring.jackson2.*) + Boot 의 Jackson 자동 구성 — 앱이 쓰는 것과 같은 매퍼. */
    private final ApplicationContextRunner boot = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(Jackson2AutoConfiguration.class));

    @Test
    @DisplayName("자동 구성 ObjectMapper — 쓰기는 기간까지 ISO · 읽기 느슨 · 시간대 UTC")
    void bootMapper() {
        boot.run(ctx -> {
            ObjectMapper om = ctx.getBean(ObjectMapper.class);
            assertThat(JsonContractProbe.writes(om::writeValueAsString)).containsExactlyEntriesOf(JsonContractExpectations.WRITE_BOOT);
            assertThat(JsonContractProbe.reads((json, type) -> om.readValue(json, type))).containsExactlyEntriesOf(JsonContractExpectations.READ_LENIENT);
            assertThat(om.getSerializationConfig().getTimeZone().getID()).isEqualTo("UTC");
        });
    }

    @Test
    @DisplayName("이벤트 피드 응답 — 저장된 payload 를 문자열이 아니라 JSON 그대로 끼워 넣는다")
    void authzEventResponse() {
        boot.run(ctx -> {
            ObjectMapper om = ctx.getBean(ObjectMapper.class);
            AuthzEventResponse response = new AuthzEventResponse("evt-8", "AUTHZ_ASSIGNED", "user-8", 2L, Instant.parse("2026-12-05T06:00:00.120Z"),
                    "{\"eventId\":\"evt-8\",\"roleCode\":\"VIEWER\"}");
            assertThat(om.writeValueAsString(response)).isEqualTo("{\"eventId\":\"evt-8\",\"eventType\":\"AUTHZ_ASSIGNED\",\"aggregateId\":\"user-8\","
                    + "\"eventVersion\":2,\"createdAt\":\"2026-12-05T06:00:00.120Z\",\"payload\":{\"eventId\":\"evt-8\",\"roleCode\":\"VIEWER\"}}");
        });
    }
}
