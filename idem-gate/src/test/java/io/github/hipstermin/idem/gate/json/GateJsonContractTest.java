package io.github.hipstermin.idem.gate.json;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.hipstermin.idem.common.event.UserEvent;
import io.github.hipstermin.idem.common.json.JsonContractExpectations;
import io.github.hipstermin.idem.common.json.JsonContractProbe;
import io.github.hipstermin.idem.gate.config.KafkaConsumerConfig;
import io.github.hipstermin.idem.gate.config.KafkaProducerConfig;
import io.github.hipstermin.idem.gate.config.QSignWebConfig;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

/**
 * gate 의 직렬화 계약 — 제품 코드가 만드는 그대로의 매퍼·직렬화기로 탐침을 돌리고, Redis 에 남는 형식(OIDC state·접근 판정 캐시)을
 * 글자 단위로 못박는다. 기대값은 2.0 PR-2.0-1b(Jackson 3 이행) 직전의 Jackson 2.21 동작이다.
 */
@DisplayName("gate 직렬화 계약 — 제품의 매퍼·직렬화기와 저장 형식")
class GateJsonContractTest {

    private static final Instant T = Instant.parse("2026-12-05T06:00:00.120Z");

    /** 앱의 ObjectMapper 빈 — MVC 응답·아웃박스 payload·판정 캐시가 이것으로 쓰인다. */
    private final ObjectMapper web = new QSignWebConfig().objectMapper();

    @Test
    @DisplayName("ObjectMapper 빈 — 쓰기 ISO · 읽기 느슨")
    void webMapper() {
        assertThat(JsonContractProbe.writes(web::writeValueAsString)).containsExactlyEntriesOf(JsonContractExpectations.WRITE_ISO);
        assertThat(JsonContractProbe.reads((json, type) -> web.readValue(json, type))).containsExactlyEntriesOf(JsonContractExpectations.READ_LENIENT);
    }

    @Test
    @DisplayName("Kafka — 발행 직렬화기가 쓰는 이벤트와 소비 역직렬화기가 읽는 이벤트(설치본 기본값은 Kafka 를 끈다)")
    @SuppressWarnings("unchecked")
    void kafkaSerializers() {
        KafkaProducerConfig producerConfig = new KafkaProducerConfig();
        ReflectionTestUtils.setField(producerConfig, "bootstrapServers", "localhost:9092");
        ReflectionTestUtils.setField(producerConfig, "clientId", "c");
        var valueSerializer = ((DefaultKafkaProducerFactory<String, Object>) producerConfig.producerFactory()).getValueSerializer();
        assertThat(JsonContractProbe.writes(v -> new String(valueSerializer.serialize("t", v), StandardCharsets.UTF_8)))
                .containsExactlyEntriesOf(JsonContractExpectations.WRITE_ISO_UTF8_BYTES);

        KafkaConsumerConfig consumerConfig = new KafkaConsumerConfig();
        ReflectionTestUtils.setField(consumerConfig, "bootstrapServers", "localhost:9092");
        ReflectionTestUtils.setField(consumerConfig, "qimConsumerGroup", "g");
        var valueDeserializer = ((DefaultKafkaConsumerFactory<String, UserEvent>) consumerConfig.qsignQimConsumerFactory()).getValueDeserializer();
        UserEvent back = valueDeserializer.deserialize("t", ("{\"eventId\":\"evt-3\",\"eventType\":\"USER_SUSPENDED\",\"qimUserId\":\"user-3\","
                + "\"occurredAt\":\"2026-12-05T06:00:00.120Z\",\"userStatus\":\"SUSPENDED\",\"needsSync\":true,\"brandNew\":1}").getBytes(StandardCharsets.UTF_8));
        assertThat(back.getEventId()).isEqualTo("evt-3");
        assertThat(back.getEventType()).isEqualTo(UserEvent.TYPE_SUSPENDED);
        assertThat(back.getOccurredAt()).isEqualTo(T);
        assertThat(back.getUserStatus()).isEqualTo("SUSPENDED");
        assertThat(back.isNeedsSync()).isTrue();
    }
}
