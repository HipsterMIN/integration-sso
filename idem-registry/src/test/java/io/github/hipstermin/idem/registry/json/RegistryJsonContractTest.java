package io.github.hipstermin.idem.registry.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.github.hipstermin.idem.common.event.UserEvent;
import io.github.hipstermin.idem.common.json.JsonContractExpectations;
import io.github.hipstermin.idem.common.json.JsonContractProbe;
import io.github.hipstermin.idem.registry.api.dto.OutboxEventResponse;
import io.github.hipstermin.idem.registry.config.KafkaConsumerConfig;
import io.github.hipstermin.idem.registry.config.KafkaProducerConfig;
import io.github.hipstermin.idem.registry.config.RedisConfig;
import io.github.hipstermin.idem.registry.withdrawal.WithdrawalRequest;
import io.github.hipstermin.idem.registry.withdrawal.WithdrawalType;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.GenericJacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.support.serializer.JacksonJsonDeserializer;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

/**
 * registry 의 직렬화 계약. 이 앱의 ObjectMapper 는 직접 만들지 않고 <b>Spring Boot 가 자동 구성한다</b> — 그래서 실제
 * {@code application.yml} 을 읽힌 자동 구성으로 매퍼를 얻는다(설정 키가 바뀌거나 묶이지 않으면 여기서 드러난다).
 * 기대값은 2.0 PR-2.0-1b(Jackson 3 이행) 직전의 Jackson 2.21 동작이다.
 */
@DisplayName("registry 직렬화 계약 — 자동 구성 매퍼·직렬화기와 응답 형식")
class RegistryJsonContractTest {

    private static final Instant T = Instant.parse("2026-12-05T06:00:00.120Z");

    /** main 의 application.yml(spring.jackson.*) + Boot 의 Jackson 자동 구성 — 앱이 쓰는 것과 같은 매퍼. */
    private final ApplicationContextRunner boot = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class));

    @Test
    @DisplayName("자동 구성 ObjectMapper — 쓰기는 기간까지 ISO · 읽기 느슨 · 시간대 UTC")
    void bootMapper() {
        boot.run(ctx -> {
            ObjectMapper om = ctx.getBean(ObjectMapper.class);
            assertThat(JsonContractProbe.writes(om::writeValueAsString)).containsExactlyEntriesOf(JsonContractExpectations.WRITE_BOOT);
            assertThat(JsonContractProbe.reads((json, type) -> om.readValue(json, type))).containsExactlyEntriesOf(JsonContractExpectations.READ_LENIENT);
            assertThat(om.serializationConfig().getTimeZone().getID()).isEqualTo("UTC");
        });
    }

    @Test
    @DisplayName("이벤트 피드 응답 — 저장된 payload 를 문자열이 아니라 JSON 그대로 끼워 넣는다")
    void outboxEventResponse() {
        boot.run(ctx -> {
            ObjectMapper om = ctx.getBean(ObjectMapper.class);
            OutboxEventResponse response = new OutboxEventResponse("evt-1", "USER_UPDATED", "user-1", 3L, T,
                    "{\"eventId\":\"evt-1\",\"needsSync\":false}");
            assertThat(om.writeValueAsString(response)).isEqualTo("{\"eventId\":\"evt-1\",\"eventType\":\"USER_UPDATED\",\"aggregateId\":\"user-1\","
                    + "\"eventVersion\":3,\"createdAt\":\"2026-12-05T06:00:00.120Z\",\"payload\":{\"eventId\":\"evt-1\",\"needsSync\":false}}");
        });
    }

    @Test
    @DisplayName("탈퇴 요청 — 예약 시각은 ISO 문자열로 쓰고 읽는다(@JsonFormat STRING)")
    void withdrawalRequest() {
        boot.run(ctx -> {
            ObjectMapper om = ctx.getBean(ObjectMapper.class);
            String json = "{\"type\":\"SCHEDULED\",\"reason\":\"r\",\"scheduledAt\":\"2027-01-04T15:00:00Z\",\"requestedBy\":\"user-1\",\"correlationId\":\"cid-1\"}";
            WithdrawalRequest request = om.readValue(json, WithdrawalRequest.class);
            assertThat(request.getType()).isEqualTo(WithdrawalType.SCHEDULED);
            assertThat(request.getScheduledAt()).isEqualTo(Instant.parse("2027-01-04T15:00:00Z"));
            assertThat(om.writeValueAsString(request)).isEqualTo(json);
            assertThat(om.readValue("{\"type\":\"IMMEDIATE\",\"reason\":\"r\",\"addedLater\":1}", WithdrawalRequest.class).getScheduledAt()).isNull();
        });
    }

    @Test
    @DisplayName("RedisTemplate 값 직렬화기 — 쓰기 ISO · 타입을 주면 엄격하게 읽는다")
    @SuppressWarnings({"unchecked", "rawtypes"})
    void redisTemplateSerializer() {
        RedisTemplate<String, Object> template = new RedisConfig().qimRedisTemplate(mock(RedisConnectionFactory.class));
        RedisSerializer<Object> serializer = (RedisSerializer<Object>) template.getValueSerializer();
        GenericJacksonJsonRedisSerializer typed = (GenericJacksonJsonRedisSerializer) (RedisSerializer) serializer;
        assertThat(JsonContractProbe.writes(v -> new String(serializer.serialize(v), StandardCharsets.UTF_8)))
                .containsExactlyEntriesOf(JsonContractExpectations.WRITE_ISO_UTF8_BYTES);
        assertThat(JsonContractProbe.reads((json, type) -> typed.deserialize(json.getBytes(StandardCharsets.UTF_8), type)))
                .containsExactlyEntriesOf(JsonContractExpectations.READ_STRICT_REDIS);
        assertThat(template.getHashValueSerializer()).isSameAs(template.getValueSerializer());
    }

    @Test
    @DisplayName("Kafka — 발행 직렬화기가 쓰는 이벤트, 소비 쪽은 Map 으로 읽는다(설치본 기본값은 Kafka 를 끈다)")
    @SuppressWarnings("unchecked")
    void kafkaSerializers() {
        KafkaProducerConfig producerConfig = new KafkaProducerConfig();
        ReflectionTestUtils.setField(producerConfig, "bootstrapServers", "localhost:9092");
        ReflectionTestUtils.setField(producerConfig, "clientId", "c");
        var valueSerializer = ((DefaultKafkaProducerFactory<String, Object>) producerConfig.qimProducerFactory()).getValueSerializer();
        assertThat(JsonContractProbe.writes(v -> new String(valueSerializer.serialize("t", v), StandardCharsets.UTF_8)))
                .containsExactlyEntriesOf(JsonContractExpectations.WRITE_ISO_UTF8_BYTES);
        UserEvent event = UserEvent.builder().eventId("evt-3").eventType(UserEvent.TYPE_UPDATED).qimUserId("user-3").eventVersion(7L)
                .occurredAt(T).userStatus("ACTIVE").build();
        String json = "{\"eventId\":\"evt-3\",\"eventType\":\"USER_UPDATED\",\"qimUserId\":\"user-3\",\"eventVersion\":7,"
                + "\"occurredAt\":\"2026-12-05T06:00:00.120Z\",\"userStatus\":\"ACTIVE\",\"needsSync\":false}";
        assertThat(new String(valueSerializer.serialize("t", event), StandardCharsets.UTF_8)).isEqualTo(json);

        // 소비 쪽은 설정(클래스 이름·기본 타입 Map)만 넘기고 Kafka 가 역직렬화기를 만든다 — 같은 설정으로 직접 만들어 본다
        KafkaConsumerConfig consumerConfig = new KafkaConsumerConfig();
        ReflectionTestUtils.setField(consumerConfig, "bootstrapServers", "localhost:9092");
        ReflectionTestUtils.setField(consumerConfig, "groupId", "g");
        Map<String, Object> props = consumerConfig.qimConsumerFactory().getConfigurationProperties();
        assertThat(props.get("value.deserializer")).isEqualTo(JacksonJsonDeserializer.class);
        try (JacksonJsonDeserializer<Object> deserializer = new JacksonJsonDeserializer<>()) {
            deserializer.configure(props, false);
            Object read = deserializer.deserialize("t", json.getBytes(StandardCharsets.UTF_8));
            assertThat(read).isInstanceOf(Map.class);
            assertThat((Map<String, Object>) read).containsEntry("eventId", "evt-3").containsEntry("eventVersion", 7)
                    .containsEntry("occurredAt", "2026-12-05T06:00:00.120Z").containsEntry("needsSync", false);
        }
    }
}
