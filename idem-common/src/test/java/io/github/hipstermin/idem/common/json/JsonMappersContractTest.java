package io.github.hipstermin.idem.common.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link JsonMappers} 의 계약 — 공장이 주는 세 구성이 {@link JsonContractExpectations} 의 어느 기대값에 해당하는지 못박는다.
 * 모듈별 테스트(hub·gate·registry·authz·tenant-sample 의 {@code *JsonContractTest})는 제품의 실제 빈·직렬화기로 같은 기대값을 확인한다.
 *
 * <p>2.0 PR-2.0-1b(Jackson 3 이행)에서 공장의 안쪽은 Jackson 3 의 같은 뜻 구성으로 바뀌고, 이 테스트는 그대로 통과해야 한다.
 */
@DisplayName("JsonMappers 계약 — 공장의 매퍼 구성 셋")
class JsonMappersContractTest {

    private final ObjectMapper lenient = JsonMappers.lenient();
    private final ObjectMapper strict = JsonMappers.strict();
    private final ObjectMapper plain = JsonMappers.plain();

    /** 시간 타입이 없는 값 — 기본 매퍼(plain)가 다루는 범위. 선언 순서가 알파벳 순서와 다르다. */
    record Plain(String zeta, String alpha, int count, boolean active, Integer nothing) {}

    @Test
    @DisplayName("lenient: 쓰기 ISO · 읽기 느슨 — HTTP 본문, Kafka 소비")
    void lenient() {
        assertThat(JsonContractProbe.writes(lenient::writeValueAsString)).containsExactlyEntriesOf(JsonContractExpectations.WRITE_ISO);
        assertThat(JsonContractProbe.reads((json, type) -> lenient.readValue(json, type))).containsExactlyEntriesOf(JsonContractExpectations.READ_LENIENT);
    }

    @Test
    @DisplayName("strict: 쓰기 ISO · 읽기 엄격 — Redis 직렬화기, Kafka 발행")
    void strict() {
        assertThat(JsonContractProbe.writes(strict::writeValueAsString)).containsExactlyEntriesOf(JsonContractExpectations.WRITE_ISO);
        assertThat(JsonContractProbe.reads((json, type) -> strict.readValue(json, type))).containsExactlyEntriesOf(JsonContractExpectations.READ_STRICT);
    }

    @Test
    @DisplayName("엄격과 느슨의 차이는 모르는 속성 여섯 경우뿐이다")
    void strictDiffersOnlyOnUnknownProperties() {
        assertThat(JsonContractExpectations.READ_STRICT.entrySet().stream()
                .filter(e -> !e.getValue().equals(JsonContractExpectations.READ_LENIENT.get(e.getKey())))
                .map(Map.Entry::getKey))
                .containsExactly("unknown.record", "unknown.bean", "unknown.builder", "unknown.caseMismatch",
                        "unknown.javaNameOfRenamed", "roundtrip.beanWithComputed");
    }

    @Test
    @DisplayName("plain: 선언 순서로 쓰고 null 도 쓴다 · 모르는 속성에서 실패 · 원시 타입의 null 은 0·false")
    void plain() throws Exception {
        assertThat(plain.writeValueAsString(new Plain("z", "a", 3, true, null)))
                .isEqualTo("{\"zeta\":\"z\",\"alpha\":\"a\",\"count\":3,\"active\":true,\"nothing\":null}");
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("zz", 1);
        map.put("aa", null);
        assertThat(plain.writeValueAsString(map)).isEqualTo("{\"zz\":1,\"aa\":null}");

        assertThat(plain.readValue("{\"alpha\":\"a\",\"zeta\":\"z\",\"count\":null,\"active\":null}", Plain.class))
                .isEqualTo(new Plain("z", "a", 0, false, null));
        assertThatThrownBy(() -> plain.readValue("{\"zeta\":\"z\",\"unknown\":1}", Plain.class)).isInstanceOf(Exception.class);
    }

    @Test
    @DisplayName("트리 읽기 — 세 구성 모두: 문서 뒤의 토큰은 무시, 빈 입력은 '없는 값', JSON null 은 null 노드, 깨진 문서는 예외")
    void readTree() throws Exception {
        for (ObjectMapper om : new ObjectMapper[] {lenient, strict, plain}) {
            assertThat(om.readTree("{\"b\":1,\"a\":[true,null]} trailing").toString()).isEqualTo("{\"b\":1,\"a\":[true,null]}");
            assertThat(om.readTree("").isMissingNode()).isTrue();
            assertThat(om.readTree("   ").isMissingNode()).isTrue();
            assertThat(om.readTree("null").isNull()).isTrue();
            assertThatThrownBy(() -> om.readTree("{\"a\":")).isInstanceOf(Exception.class);
            assertThatThrownBy(() -> om.readTree("not json")).isInstanceOf(Exception.class);

            // 트리를 만들어 쓰면 넣은 순서 그대로다
            JsonNode built = om.createObjectNode().put("zz", 1).put("aa", "two").putNull("nn");
            assertThat(om.writeValueAsString(built)).isEqualTo("{\"zz\":1,\"aa\":\"two\",\"nn\":null}");
            assertThat(om.valueToTree(Map.of("k", 1)).toString()).isEqualTo("{\"k\":1}");
        }
    }

    @Test
    @DisplayName("부를 때마다 새 매퍼다 — 한쪽의 설정 변경이 다른 쪽에 번지지 않는다")
    void freshInstances() {
        assertThat(JsonMappers.lenient()).isNotSameAs(JsonMappers.lenient());
        assertThat(JsonMappers.strict()).isNotSameAs(JsonMappers.strict());
        assertThat(JsonMappers.plain()).isNotSameAs(JsonMappers.plain());
    }
}
