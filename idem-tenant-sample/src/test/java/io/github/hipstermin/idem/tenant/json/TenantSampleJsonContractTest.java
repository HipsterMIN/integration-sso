package io.github.hipstermin.idem.tenant.json;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.hipstermin.idem.common.event.HandoffEvent;
import io.github.hipstermin.idem.common.json.JsonContractExpectations;
import io.github.hipstermin.idem.common.json.JsonContractProbe;
import io.github.hipstermin.idem.tenant.config.AgencyWebConfig;
import io.github.hipstermin.idem.tenant.config.KafkaConsumerConfig;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 기관 샘플 앱의 직렬화 계약 — 제품 코드가 만드는 그대로의 매퍼·역직렬화기로 탐침을 돌린다.
 * 기대값은 2.0 PR-2.0-1b(Jackson 3 이행) 직전의 Jackson 2.21 동작이다.
 */
@DisplayName("tenant-sample 직렬화 계약 — 제품의 매퍼·역직렬화기")
class TenantSampleJsonContractTest {

    /** 앱의 ObjectMapper 빈(인터셉터는 매퍼를 만드는 데 쓰이지 않는다). */
    private final ObjectMapper web = new AgencyWebConfig(null).objectMapper();

    @Test
    @DisplayName("ObjectMapper 빈 — 쓰기 ISO · 읽기 느슨")
    void webMapper() {
        assertThat(JsonContractProbe.writes(web::writeValueAsString)).containsExactlyEntriesOf(JsonContractExpectations.WRITE_ISO);
        assertThat(JsonContractProbe.reads((json, type) -> web.readValue(json, type))).containsExactlyEntriesOf(JsonContractExpectations.READ_LENIENT);
    }

    @Test
    @DisplayName("Kafka — 소비 역직렬화기가 Handoff 이벤트를 읽는다(모르는 속성은 버린다)")
    @SuppressWarnings("unchecked")
    void kafkaConsumer() {
        KafkaConsumerConfig config = new KafkaConsumerConfig();
        ReflectionTestUtils.setField(config, "bootstrapServers", "localhost:9092");
        ReflectionTestUtils.setField(config, "consumerGroup", "g");
        var valueDeserializer = ((DefaultKafkaConsumerFactory<String, HandoffEvent>) config.agencyHandoffConsumerFactory()).getValueDeserializer();
        HandoffEvent back = valueDeserializer.deserialize("t", ("{\"eventId\":\"evt-5\",\"eventType\":\"HANDOFF_REVOKED\",\"sourceSystem\":\"idem-hub\","
                + "\"correlationId\":\"cid-5\",\"qimUserId\":\"user-5\",\"eventVersion\":1,\"occurredAt\":\"2026-12-05T06:00:00.120Z\",\"ticketId\":\"ticket-5\","
                + "\"agencyCode\":\"AGENCY001\",\"authResultId\":\"ar-5\",\"ticketState\":\"REVOKED\",\"revokeReason\":\"compromise\",\"brandNew\":1}")
                .getBytes(StandardCharsets.UTF_8));
        assertThat(back.getEventId()).isEqualTo("evt-5");
        assertThat(back.getOccurredAt()).isEqualTo(Instant.parse("2026-12-05T06:00:00.120Z"));
        assertThat(back.getTicketId()).isEqualTo("ticket-5");
        assertThat(back.getRevokeReason()).isEqualTo("compromise");
    }
}
