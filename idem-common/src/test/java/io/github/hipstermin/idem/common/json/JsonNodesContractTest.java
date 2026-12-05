package io.github.hipstermin.idem.common.json;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link JsonNodes} 의 계약 — 노드 종류마다 "꺼내면 무엇이 나오는가" 를 글자 단위로 고정한다.
 *
 * <p>기대값은 2.0 PR-2.0-1b(Jackson 3 이행) 직전의 Jackson 2.21 동작을 그대로 잰 것이다. Jackson 3 의 같은 이름 메서드는
 * 이 표의 여러 칸에서 다르게 답하거나 예외를 던진다({@code docs/analysis/spring-boot-4-assessment.md} §9) —
 * 이행 뒤에도 이 테스트가 그대로 통과해야 호출부의 동작이 같다.
 */
@DisplayName("JsonNodes 계약 — JSON 트리에서 값을 꺼낼 때의 뜻(노드 종류마다)")
class JsonNodesContractTest {

    /** 노드 종류를 다 담은 문서 — 문자열 14가지, 숫자 10가지, 불리언, null, 객체·배열(빈 것 포함). 없는 값은 {@code missing} 으로 따로 본다. */
    private static final String DOC = "{\"string\":\"str\",\"emptyString\":\"\",\"blankString\":\"  \",\"intString\":\"17\",\"paddedIntString\":\" 17 \",\"plusIntString\":\"+17\","
            + "\"floatString\":\"1.5\",\"hugeIntString\":\"9000000000\",\"trueString\":\"true\",\"TrueString\":\"True\",\"paddedTrueString\":\" true \",\"falseString\":\"false\",\"nullString\":\"null\",\"exponentString\":\"1e3\","
            + "\"int\":42,\"zero\":0,\"negative\":-3,\"long\":9000000000,\"bigInteger\":123456789012345678901234567890,"
            + "\"float\":1.5,\"floatWhole\":2.0,\"floatSmall\":1.0E-7,\"floatLarge\":1.0E10,\"floatTrailingZero\":1.50,"
            + "\"true\":true,\"false\":false,\"null\":null,\"object\":{\"k\":\"v\"},\"emptyObject\":{},\"array\":[1,\"two\"],\"emptyArray\":[]}";

    /** 열: asText() | asText("d") | asText(null) | asInt(-1) | asLong(-1) | asBoolean() | asBoolean(true) | isTextual | fieldNames */
    private static final Map<String, String> EXPECTED = table(
            "string",            "'str' | 'str' | 'str' | -1 | -1 | false | true | true | []",
            "emptyString",       "'' | '' | '' | -1 | -1 | false | true | true | []",
            "blankString",       "'  ' | '  ' | '  ' | -1 | -1 | false | true | true | []",
            "intString",         "'17' | '17' | '17' | 17 | 17 | false | true | true | []",
            "paddedIntString",   "' 17 ' | ' 17 ' | ' 17 ' | 17 | 17 | false | true | true | []",
            "plusIntString",     "'+17' | '+17' | '+17' | 17 | 17 | false | true | true | []",
            "floatString",       "'1.5' | '1.5' | '1.5' | 1 | 1 | false | true | true | []",
            "hugeIntString",     "'9000000000' | '9000000000' | '9000000000' | -1 | 9000000000 | false | true | true | []",
            "trueString",        "'true' | 'true' | 'true' | -1 | -1 | true | true | true | []",
            "TrueString",        "'True' | 'True' | 'True' | -1 | -1 | false | true | true | []",
            "paddedTrueString",  "' true ' | ' true ' | ' true ' | -1 | -1 | true | true | true | []",
            "falseString",       "'false' | 'false' | 'false' | -1 | -1 | false | false | true | []",
            "nullString",        "'null' | 'null' | 'null' | -1 | -1 | false | true | true | []",
            "exponentString",    "'1e3' | '1e3' | '1e3' | 1000 | 1000 | false | true | true | []",
            "int",               "'42' | '42' | '42' | 42 | 42 | true | true | false | []",
            "zero",              "'0' | '0' | '0' | 0 | 0 | false | false | false | []",
            "negative",          "'-3' | '-3' | '-3' | -3 | -3 | true | true | false | []",
            "long",              "'9000000000' | '9000000000' | '9000000000' | 410065408 | 9000000000 | true | true | false | []",
            "bigInteger",        "'123456789012345678901234567890' | '123456789012345678901234567890' | '123456789012345678901234567890' | 1312754386 | -4362896299872285998 | true | true | false | []",
            "float",             "'1.5' | '1.5' | '1.5' | 1 | 1 | false | true | false | []",
            "floatWhole",        "'2.0' | '2.0' | '2.0' | 2 | 2 | false | true | false | []",
            "floatSmall",        "'1.0E-7' | '1.0E-7' | '1.0E-7' | 0 | 0 | false | true | false | []",
            "floatLarge",        "'1.0E10' | '1.0E10' | '1.0E10' | 2147483647 | 10000000000 | false | true | false | []",
            "floatTrailingZero", "'1.5' | '1.5' | '1.5' | 1 | 1 | false | true | false | []",
            "true",              "'true' | 'true' | 'true' | 1 | 1 | true | true | false | []",
            "false",             "'false' | 'false' | 'false' | 0 | 0 | false | false | false | []",
            "null",              "'null' | 'd' | null | -1 | -1 | false | true | false | []",
            "object",            "'' | '' | '' | -1 | -1 | false | true | false | [k]",
            "emptyObject",       "'' | '' | '' | -1 | -1 | false | true | false | []",
            "array",             "'' | '' | '' | -1 | -1 | false | true | false | []",
            "emptyArray",        "'' | '' | '' | -1 | -1 | false | true | false | []",
            "missing",           "'' | 'd' | null | -1 | -1 | false | true | false | []");

    @Test
    @DisplayName("노드 종류 32가지 × 접근자 9가지 — Jackson 2.21 에서 잰 값과 같다")
    void contract() throws Exception {
        JsonNode root = JsonMappers.plain().readTree(DOC);
        List<String> keys = new ArrayList<>();
        JsonNodes.fieldNames(root).forEachRemaining(keys::add);
        keys.add("missing");

        Map<String, String> actual = new LinkedHashMap<>();
        for (String key : keys) {
            JsonNode n = root.path(key);
            actual.put(key, String.join(" | ",
                    show(() -> JsonNodes.asText(n)), show(() -> JsonNodes.asText(n, "d")), show(() -> JsonNodes.asText(n, null)),
                    show(() -> JsonNodes.asInt(n, -1)), show(() -> JsonNodes.asLong(n, -1L)),
                    show(() -> JsonNodes.asBoolean(n)), show(() -> JsonNodes.asBoolean(n, true)), show(() -> JsonNodes.isTextual(n)),
                    show(() -> {
                        List<String> names = new ArrayList<>();
                        JsonNodes.fieldNames(n).forEachRemaining(names::add);
                        return names;
                    })));
        }
        assertThat(actual).containsExactlyEntriesOf(EXPECTED);
    }

    @Test
    @DisplayName("없는 속성을 path() 로 따라가도 예외가 없다 — 깊이와 무관하게 '없는 값' 이다")
    void missingChain() throws Exception {
        JsonNode root = JsonMappers.plain().readTree(DOC);
        JsonNode deep = root.path("nope").path("deeper").path(3).path("x");
        assertThat(deep.isMissingNode()).isTrue();
        assertThat(JsonNodes.asText(deep)).isEmpty();
        assertThat(JsonNodes.asText(deep, null)).isNull();
        assertThat(JsonNodes.asLong(deep, 7L)).isEqualTo(7L);
        assertThat(JsonNodes.asBoolean(deep, false)).isFalse();
        assertThat(root.get("nope")).isNull();
        assertThat(root.hasNonNull("null")).isFalse();
        assertThat(root.has("null")).isTrue();
    }

    private static String show(Callable<Object> call) {
        try {
            Object value = call.call();
            return value == null ? "null" : (value instanceof String s ? "'" + s + "'" : String.valueOf(value));
        } catch (Exception e) {
            return "throws " + e.getClass().getSimpleName();
        }
    }

    private static Map<String, String> table(String... keysAndRows) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < keysAndRows.length; i += 2) m.put(keysAndRows[i], keysAndRows[i + 1]);
        return m;
    }
}
