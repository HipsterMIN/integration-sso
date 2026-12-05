package io.github.hipstermin.idem.common.json;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 직렬화 계약의 기준 구성 — 제품 코드가 매퍼를 만드는 세 가지 방식이 {@link JsonContractExpectations} 의 어느 기대값에 해당하는지 못박는다.
 * 모듈별 테스트(hub·gate·registry·authz·tenant-sample 의 {@code *JsonContractTest})는 제품의 실제 빈·직렬화기로 같은 기대값을 확인한다.
 *
 * <p>2.0 PR-2.0-1b(Jackson 3 이행)에서 아래 세 구성은 Jackson 3 의 같은 뜻 구성으로 바뀌고, 기대값은 그대로여야 한다.
 */
@DisplayName("직렬화 계약 — 기준 매퍼 구성 세 가지")
class JsonContractReferenceTest {

    /** 앱의 ObjectMapper 빈(hub·gate·tenant-sample)·Handoff 로그인 요청 저장: 시각 ISO, 모르는 속성은 버린다. */
    private final ObjectMapper web = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    /** Redis 직렬화기·Kafka 발행 직렬화기: 시각 ISO, 모르는 속성에서 실패한다. */
    private final ObjectMapper strict = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    /** Kafka 소비 역직렬화기: 읽기만 한다 — 모르는 속성은 버린다. */
    private final ObjectMapper kafkaConsumer = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    @Test
    @DisplayName("web: 쓰기 ISO · 읽기 느슨")
    void web() {
        assertThat(JsonContractProbe.writes(web::writeValueAsString)).containsExactlyEntriesOf(JsonContractExpectations.WRITE_ISO);
        assertThat(JsonContractProbe.reads((json, type) -> web.readValue(json, type))).containsExactlyEntriesOf(JsonContractExpectations.READ_LENIENT);
    }

    @Test
    @DisplayName("strict: 쓰기 ISO · 읽기 엄격")
    void strict() {
        assertThat(JsonContractProbe.writes(strict::writeValueAsString)).containsExactlyEntriesOf(JsonContractExpectations.WRITE_ISO);
        assertThat(JsonContractProbe.reads((json, type) -> strict.readValue(json, type))).containsExactlyEntriesOf(JsonContractExpectations.READ_STRICT);
    }

    @Test
    @DisplayName("kafkaConsumer: 읽기 느슨")
    void kafkaConsumer() {
        assertThat(JsonContractProbe.reads((json, type) -> kafkaConsumer.readValue(json, type))).containsExactlyEntriesOf(JsonContractExpectations.READ_LENIENT);
    }

    @Test
    @DisplayName("엄격과 느슨의 차이는 모르는 속성 여섯 경우뿐이다")
    void strictDiffersOnlyOnUnknownProperties() {
        assertThat(JsonContractExpectations.READ_STRICT.entrySet().stream()
                .filter(e -> !e.getValue().equals(JsonContractExpectations.READ_LENIENT.get(e.getKey())))
                .map(java.util.Map.Entry::getKey))
                .containsExactly("unknown.record", "unknown.bean", "unknown.builder", "unknown.caseMismatch",
                        "unknown.javaNameOfRenamed", "roundtrip.beanWithComputed");
    }
}
