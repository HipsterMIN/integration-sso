package io.github.hipstermin.idem.gate.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.hipstermin.idem.common.event.UserEvent;
import io.github.hipstermin.idem.common.json.JsonContractExpectations;
import io.github.hipstermin.idem.common.json.JsonContractProbe;
import io.github.hipstermin.idem.gate.config.GateRedisConfig;
import io.github.hipstermin.idem.gate.config.KafkaConsumerConfig;
import io.github.hipstermin.idem.gate.config.KafkaProducerConfig;
import io.github.hipstermin.idem.gate.config.QSignWebConfig;
import io.github.hipstermin.idem.gate.keycloak.KeycloakStateEntry;
import io.github.hipstermin.idem.gate.oidcfront.AccessDecision;
import io.github.hipstermin.idem.gate.oidcfront.AccessDecisionCache;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.test.util.ReflectionTestUtils;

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
    @DisplayName("OIDC state — Redis 에 남는 JSON 과 콜백에서의 복원(null 도 쓴다, 모르는 속성은 버린다)")
    void keycloakStateEntry() {
        KeycloakStateEntry entry = KeycloakStateEntry.builder().state("st-1").nonce("n-1").correlationId("cid-1")
                .returnUrl("https://gate.example.org/r").requestedLevel("L2").provider("keycloak").codeVerifier("cv-1").build();
        String json = "{\"state\":\"st-1\",\"nonce\":\"n-1\",\"correlationId\":\"cid-1\",\"returnUrl\":\"https://gate.example.org/r\","
                + "\"requestedLevel\":\"L2\",\"provider\":\"keycloak\",\"codeVerifier\":\"cv-1\"}";
        assertThat(entry.toJson()).isEqualTo(json);
        assertThat(KeycloakStateEntry.fromJson(json).toJson()).isEqualTo(json);
        assertThat(KeycloakStateEntry.builder().state("s").build().toJson())
                .isEqualTo("{\"state\":\"s\",\"nonce\":null,\"correlationId\":null,\"returnUrl\":null,\"requestedLevel\":null,\"provider\":null,\"codeVerifier\":null}");
        KeycloakStateEntry tolerant = KeycloakStateEntry.fromJson("{\"state\":\"s\",\"codeVerifier\":\"cv\",\"addedLater\":1}");
        assertThat(tolerant.getState()).isEqualTo("s");
        assertThat(tolerant.getCodeVerifier()).isEqualTo("cv");
        assertThat(tolerant.getNonce()).isNull();
    }

    @Test
    @DisplayName("접근 판정 — Redis 캐시에 남는 JSON 과 왕복(null 은 빠진다)")
    @SuppressWarnings("unchecked")
    void accessDecision() throws Exception {
        AccessDecision allowed = new AccessDecision(true, null, null, "ALLOW", "SVC1", "user-1", "APPROVED", "sub-1", "PAIRWISE_HMAC",
                List.of("VIEWER", "EDITOR"), true, "L2", "MOCK", new AccessDecision.SessionPolicy(20, 240, null));
        String allowedJson = "{\"allowed\":true,\"rule\":\"ALLOW\",\"serviceCode\":\"SVC1\",\"qimUserId\":\"user-1\",\"state\":\"APPROVED\","
                + "\"agencySubjectId\":\"sub-1\",\"subjectScheme\":\"PAIRWISE_HMAC\",\"roles\":[\"VIEWER\",\"EDITOR\"],\"assigned\":true,"
                + "\"authLevel\":\"L2\",\"providerCode\":\"MOCK\",\"sessionPolicy\":{\"idleMinutes\":20,\"absoluteMinutes\":240}}";
        assertThat(web.writeValueAsString(allowed)).isEqualTo(allowedJson);
        assertThat(web.readValue(allowedJson, AccessDecision.class)).isEqualTo(allowed);
        assertThat(web.writeValueAsString(AccessDecision.denied("E-IDO-120", "할당 없음")))
                .isEqualTo("{\"allowed\":false,\"denyCode\":\"E-IDO-120\",\"denyMessage\":\"할당 없음\"}");
        assertThat(web.readValue("{\"allowed\":true,\"addedLater\":{\"x\":1},\"sessionPolicy\":{\"idleMinutes\":5,\"zzz\":1}}", AccessDecision.class)
                .sessionPolicy().idleMinutes()).isEqualTo(5);

        // 캐시 컴포넌트를 거쳐도 같은 글자가 저장되고 그대로 읽힌다
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        AtomicReference<String> stored = new AtomicReference<>();
        doAnswer(inv -> { stored.set(inv.getArgument(1)); return null; }).when(ops).set(anyString(), anyString(), any(Duration.class));
        AccessDecisionCache cache = new AccessDecisionCache(redis, web);
        cache.put("client-1", "sub-1", allowed, 60);
        assertThat(stored.get()).isEqualTo(allowedJson);
        when(ops.get(anyString())).thenReturn(allowedJson);
        assertThat(cache.get("client-1", "sub-1")).contains(allowed);
    }

    @Test
    @DisplayName("RedisTemplate 값 직렬화기 — 타입 정보(@class)를 넣는 기본 직렬화기: 문자열은 JSON 문자열 그대로, 객체는 @class 와 함께 왕복한다")
    @SuppressWarnings("unchecked")
    void redisTemplateSerializer() {
        // gate 의 RedisTemplate<String, Object> 는 hub·registry 와 달리 매퍼를 넘기지 않는다 — Spring 의 기본(타입 정보 포함)이다
        RedisSerializer<Object> values = (RedisSerializer<Object>) new GateRedisConfig()
                .redisTemplate(mock(RedisConnectionFactory.class)).getValueSerializer();

        // PkceService 가 저장하는 값은 문자열이다("S256:<challenge>") — 따옴표가 붙은 JSON 문자열로 남는다
        assertThat(new String(values.serialize("S256:abc"), StandardCharsets.UTF_8)).isEqualTo("\"S256:abc\"");
        assertThat(values.deserialize("\"S256:abc\"".getBytes(StandardCharsets.UTF_8))).isEqualTo("S256:abc");

        // 객체는 @class 를 달고 나가고, 읽을 때 그 타입으로 돌아온다(넣은 순서 그대로)
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("zz", 1);
        map.put("aa", "two");
        String typed = "{\"@class\":\"java.util.LinkedHashMap\",\"zz\":1,\"aa\":\"two\"}";
        assertThat(new String(values.serialize(map), StandardCharsets.UTF_8)).isEqualTo(typed);
        assertThat(values.deserialize(typed.getBytes(StandardCharsets.UTF_8))).isInstanceOf(LinkedHashMap.class).isEqualTo(map);

        // 키가 없을 때의 모양
        assertThat(values.deserialize(null)).isNull();
        assertThat(values.deserialize(new byte[0])).isNull();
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
