package io.github.hipstermin.idem.common.json;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Iterator;

/**
 * JSON 트리({@link JsonNode})에서 값을 꺼낼 때의 뜻을 한곳에 못박는다 — 제품 코드는 {@code node.asText()} 대신
 * {@code JsonNodes.asText(node)} 를 쓴다.
 *
 * <p>왜: 같은 이름의 메서드가 Jackson 판마다 다르게 답한다. 3 에서는 JSON null 의 {@code asText()} 가 {@code ""} 이고(2 는 {@code "null"}),
 * 객체·배열의 {@code asText()} 와 바꿀 수 없는 값의 {@code asInt()}·{@code asLong()}·{@code asBoolean()} 이 예외를 던진다(2 는 {@code ""}·0·false).
 * 외부 응답(IdP 토큰·KMS·SCIM·LLM)을 읽는 코드가 이 차이에 걸리면 "값 없음" 이던 경로가 예외로 바뀐다.
 * 여기 정한 뜻은 {@code JsonNodesContractTest} 가 노드 종류마다 고정한다.
 *
 * <p>뜻(= Jackson 2 의 동작):
 * <ul>
 *   <li>문자열로 — 문자열·숫자·불리언은 그 표기, <b>JSON null 은 {@code "null"}</b>, 객체·배열·없는 값은 {@code ""}.
 *       대체값을 주면 JSON null·없는 값에서 대체값(객체·배열은 그래도 {@code ""}).</li>
 *   <li>정수로 — 정수는 좁혀서(넘치면 잘린다), 실수는 소수점 아래를 버리고, 숫자 문자열은 읽어서(앞뒤 공백·{@code +}·소수 허용),
 *       불리언은 1·0, 그 밖(JSON null·없는 값·객체·배열·숫자가 아닌 문자열)은 대체값.</li>
 *   <li>불리언으로 — 불리언은 그 값, 정수는 0 이 아니면 true, 문자열은 정확히 {@code "true"} 일 때만 true,
 *       그 밖(실수·JSON null·없는 값·객체·배열)은 대체값(대체값을 주지 않으면 false).</li>
 * </ul>
 * JSON null 이 {@code "null"} 문자열이 되는 것은 호출부가 바라는 바가 아닐 수 있다 — 바꾸려면 호출부에서 대체값을 주는 쪽으로, 따로 다룬다.
 */
public final class JsonNodes {

    private JsonNodes() {}

    /** 문자열로. JSON null 은 {@code "null"}, 객체·배열·없는 값은 {@code ""}. */
    public static String asText(JsonNode node) {
        return node.asText();
    }

    /** 문자열로. JSON null·없는 값이면 {@code fallback}, 객체·배열은 {@code ""}. */
    public static String asText(JsonNode node, String fallback) {
        return node.asText(fallback);
    }

    /** 정수로. 바꿀 수 없으면 {@code fallback}. */
    public static int asInt(JsonNode node, int fallback) {
        return node.asInt(fallback);
    }

    /** 정수(long)로. 바꿀 수 없으면 {@code fallback}. */
    public static long asLong(JsonNode node, long fallback) {
        return node.asLong(fallback);
    }

    /** 불리언으로. 바꿀 수 없으면 false. */
    public static boolean asBoolean(JsonNode node) {
        return node.asBoolean();
    }

    /** 불리언으로. 바꿀 수 없으면 {@code fallback}. */
    public static boolean asBoolean(JsonNode node, boolean fallback) {
        return node.asBoolean(fallback);
    }

    /** JSON 문자열인가(숫자·불리언은 아니다). */
    public static boolean isTextual(JsonNode node) {
        return node.isTextual();
    }

    /** 객체의 속성 이름들(넣은 순서). 객체가 아니면 비어 있다. */
    public static Iterator<String> fieldNames(JsonNode node) {
        return node.fieldNames();
    }
}
