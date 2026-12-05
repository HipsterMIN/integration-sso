package io.github.hipstermin.idem.common.json;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * {@link JsonContractProbe} 의 기대값 — <b>2.0 PR-2.0-1b(Jackson 3 이행) 직전의 Jackson 2.21 동작을 그대로 재서 굳힌 것</b>이다.
 * 사람이 쓴 값이 아니라 제품의 매퍼 구성으로 탐침을 돌린 출력을 옮긴 것이다.
 *
 * <p>이 값이 바뀌어야 한다면 그것은 연동 계약이나 저장 형식이 바뀐다는 뜻이다 — 테스트를 맞추기 전에 왜 바뀌는지부터 적는다.
 *
 * <ul>
 *   <li>{@link #WRITE_ISO} — 시각을 ISO-8601 문자열로 쓰는 매퍼 전부(앱의 ObjectMapper 빈, Redis·Kafka 직렬화기). 속성은 선언 순서,
 *       기간(Duration)은 초 단위 숫자, enum 은 이름, null 은 그대로 쓴다.</li>
 *   <li>{@link #READ_LENIENT} — 모르는 속성을 버리는 매퍼(앱의 ObjectMapper 빈, Kafka 소비자).</li>
 *   <li>{@link #READ_STRICT} — 모르는 속성에서 실패하는 매퍼(Redis 직렬화기). 느슨한 쪽과 다른 것만 적었다.</li>
 *   <li>{@link #WRITE_BOOT} — Spring Boot 가 자동 구성한 매퍼(registry·authz). 읽기는 {@link #READ_LENIENT} 와 같다.</li>
 *   <li>{@link #WRITE_ISO_UTF8_BYTES} · {@link #READ_STRICT_REDIS} — 바이트를 직접 다루는 Redis·Kafka 직렬화기의 차이 두 가지.</li>
 *   <li>{@link #WRITE_HTTP_CLIENT} — 외부 호출의 변환기(RestTemplate·WebClient). 읽기는 {@link #READ_LENIENT} 와 같다.</li>
 * </ul>
 */
public final class JsonContractExpectations {

    private JsonContractExpectations() {}

    /** 쓰기 — 시각 ISO 문자열, 선언 순서. */
    public static final Map<String, String> WRITE_ISO = of(
            "record", "{\"zeta\":\"z\",\"alpha\":\"a\",\"instant\":\"2026-12-05T06:00:00.123456789Z\",\"grade\":\"L2\",\"active\":true,\"enabled\":null,\"count\":7,\"big\":9000000000,\"ratio\":0.5,\"uuid\":\"01a2b4b4-0000-7000-8000-00000000b401\",\"list\":[\"x\",\"y\"],\"map\":{\"zz\":1,\"aa\":\"two\",\"nullValue\":null,\"nested\":{\"y\":true,\"x\":[1,2]}},\"inner\":{\"name\":\"in\",\"at\":\"2026-12-05T06:00:00Z\"},\"nothing\":null,\"bytes\":\"AQID\"}",
            "bean", "{\"zeta\":\"z\",\"alpha\":\"a\",\"active\":true,\"at\":\"2026-12-05T06:00:00.120Z\",\"count\":3,\"grade\":\"L1\",\"computed\":\"z/a\"}",
            "builder", "{\"zeta\":\"z\",\"alpha\":\"a\",\"at\":\"2026-12-05T06:00:00Z\",\"grade\":\"L2\",\"count\":2}",
            "nonNull.someNull", "{\"zeta\":\"z\"}",
            "nonNull.allSet", "{\"zeta\":\"z\",\"alpha\":\"a\",\"at\":\"2026-12-05T06:00:00Z\"}",
            "renamed", "{\"user_id\":\"u-1\",\"displayName\":\"홍길동\"}",
            "raw.object", "{\"createdAt\":\"2026-12-05T06:00:00Z\",\"payload\":{\"b\":1,\"a\":[1,2]}}",
            "raw.null", "{\"createdAt\":\"2026-12-05T06:00:00Z\",\"payload\":null}",
            "format.string", "{\"scheduledAt\":\"2027-01-04T15:00:00Z\",\"reason\":\"r\"}",
            "times", "{\"instant\":\"2026-12-05T06:00:00Z\",\"localDateTime\":\"2026-12-05T15:00:00\",\"localDate\":\"2026-12-05\",\"duration\":90.000000000}",
            "instant.epoch", "{\"name\":\"e\",\"at\":\"1970-01-01T00:00:00Z\"}",
            "instant.millis", "{\"name\":\"m\",\"at\":\"2026-12-05T06:00:00.120Z\"}",
            "instant.micros", "{\"name\":\"u\",\"at\":\"2026-12-05T06:00:00.000120Z\"}",
            "numbers", "{\"i\":1,\"l\":2,\"d\":1.0,\"boxedInt\":null,\"boxedLong\":9000000000,\"boxedDouble\":1.0E21}",
            "map", "{\"b\":\"2026-12-05T06:00:00Z\",\"a\":\"L1\",\"empty\":[],\"emptyMap\":{}}",
            "list", "[{\"name\":\"1\",\"at\":null},{\"name\":\"2\",\"at\":null}]",
            "string.escapes", "{\"alpha\":\"한글 \\\" \\\\ / </script> \\t \\u0001 é 😀\"}"
    );

    /** 읽기 — 모르는 속성은 버린다. */
    public static final Map<String, String> READ_LENIENT = of(
            "unknown.record", "OK Inner[name=n, at=2026-12-05T06:00:00Z]",
            "unknown.bean", "OK JsonContractProbe.Bean(zeta=z, alpha=null, active=false, at=null, count=0, grade=null)",
            "unknown.builder", "OK Built[zeta=z, alpha=null, at=null, grade=null, count=0]",
            "unknown.annotatedTolerant", "OK Tolerant[alpha=a]",
            "unknown.caseMismatch", "OK Inner[name=null, at=null]",
            "unknown.javaNameOfRenamed", "OK Renamed[userId=null, name=null]",
            "roundtrip.beanWithComputed", "OK JsonContractProbe.Bean(zeta=z, alpha=a, active=true, at=2026-12-05T06:00:00.120Z, count=3, grade=L1)",
            "roundtrip.builder", "OK Built[zeta=z, alpha=a, at=2026-12-05T06:00:00Z, grade=L2, count=2]",
            "roundtrip.renamed", "OK Renamed[userId=u-1, name=홍길동]",
            "roundtrip.record", "OK Wide[zeta=z, alpha=a, instant=2026-12-05T06:00:00.123456789Z, grade=L2, active=true, enabled=null, count=7, big=9000000000, ratio=0.5, uuid=01a2b4b4-0000-7000-8000-00000000b401, list=[x, y], map={zz=1, aa=two, nullValue=null, nested={y=true, x=[1, 2]}}, inner=Inner[name=in, at=2026-12-05T06:00:00Z], nothing=null, bytes=[1, 2, 3]]",
            "missing.record", "OK Wide[zeta=null, alpha=null, instant=null, grade=null, active=false, enabled=null, count=0, big=0, ratio=0.0, uuid=null, list=null, map=null, inner=null, nothing=null, bytes=null]",
            "missing.builder", "OK Built[zeta=null, alpha=null, at=null, grade=null, count=0]",
            "null.primitive.record", "OK Wide[zeta=null, alpha=null, instant=null, grade=null, active=false, enabled=null, count=0, big=0, ratio=0.0, uuid=null, list=null, map=null, inner=null, nothing=null, bytes=null]",
            "null.primitive.bean", "OK JsonContractProbe.Bean(zeta=null, alpha=null, active=false, at=null, count=0, grade=null)",
            "null.primitive.builder", "OK Built[zeta=null, alpha=null, at=null, grade=null, count=0]",
            "enum.name", "OK JsonContractProbe.Bean(zeta=null, alpha=null, active=false, at=null, count=0, grade=L2)",
            "enum.unknownName", "REJECT",
            "enum.lowercase", "REJECT",
            "enum.index", "OK JsonContractProbe.Bean(zeta=null, alpha=null, active=false, at=null, count=0, grade=L2)",
            "enum.emptyString", "REJECT",
            "enum.null", "OK JsonContractProbe.Bean(zeta=null, alpha=null, active=false, at=null, count=0, grade=null)",
            "coerce.stringToInt", "OK JsonContractProbe.Bean(zeta=null, alpha=null, active=false, at=null, count=7, grade=null)",
            "coerce.floatToInt", "OK JsonContractProbe.Bean(zeta=null, alpha=null, active=false, at=null, count=1, grade=null)",
            "coerce.emptyStringToInt", "OK JsonContractProbe.Bean(zeta=null, alpha=null, active=false, at=null, count=0, grade=null)",
            "coerce.intToString", "OK JsonContractProbe.Bean(zeta=5, alpha=null, active=false, at=null, count=0, grade=null)",
            "coerce.boolToString", "OK JsonContractProbe.Bean(zeta=true, alpha=null, active=false, at=null, count=0, grade=null)",
            "coerce.stringToBool", "OK JsonContractProbe.Bean(zeta=null, alpha=null, active=true, at=null, count=0, grade=null)",
            "coerce.intToBool", "OK JsonContractProbe.Bean(zeta=null, alpha=null, active=true, at=null, count=0, grade=null)",
            "coerce.objectToString", "REJECT",
            "overflow.int", "REJECT",
            "number.intToDouble", "OK Numbers[i=1, l=2, d=3.0, boxedInt=null, boxedLong=null, boxedDouble=null]",
            "instant.iso", "OK JsonContractProbe.Bean(zeta=null, alpha=null, active=false, at=2026-12-05T06:00:00Z, count=0, grade=null)",
            "instant.isoOffset", "OK JsonContractProbe.Bean(zeta=null, alpha=null, active=false, at=2026-12-05T06:00:00Z, count=0, grade=null)",
            "instant.epochSeconds", "OK JsonContractProbe.Bean(zeta=null, alpha=null, active=false, at=2026-12-05T06:00:00Z, count=0, grade=null)",
            "instant.epochFraction", "OK JsonContractProbe.Bean(zeta=null, alpha=null, active=false, at=2026-12-05T06:00:00.500Z, count=0, grade=null)",
            "instant.numericString", "OK JsonContractProbe.Bean(zeta=null, alpha=null, active=false, at=2026-12-05T06:00:00Z, count=0, grade=null)",
            "instant.dateOnly", "REJECT",
            "instant.emptyString", "OK JsonContractProbe.Bean(zeta=null, alpha=null, active=false, at=null, count=0, grade=null)",
            "times.iso", "OK Times[instant=2026-12-05T06:00:00Z, localDateTime=2026-12-05T15:00, localDate=2026-12-05, duration=PT1M30S]",
            "times.arraysAndNumbers", "OK Times[instant=null, localDateTime=2026-12-05T15:00, localDate=2026-12-05, duration=PT1M30S]",
            "doc.trailingGarbage", "OK JsonContractProbe.Bean(zeta=z, alpha=null, active=false, at=null, count=0, grade=null)",
            "doc.secondObject", "OK JsonContractProbe.Bean(zeta=z, alpha=null, active=false, at=null, count=0, grade=null)",
            "doc.duplicateProperty", "OK JsonContractProbe.Bean(zeta=b, alpha=null, active=false, at=null, count=0, grade=null)",
            "doc.nullLiteral", "OK null",
            "doc.empty", "REJECT",
            "doc.scalar", "REJECT",
            "doc.array", "REJECT",
            "doc.emptyStringForObject", "REJECT",
            "list.singleValue", "REJECT",
            "list.null", "OK Wide[zeta=null, alpha=null, instant=null, grade=null, active=false, enabled=null, count=0, big=0, ratio=0.0, uuid=null, list=null, map=null, inner=null, nothing=null, bytes=null]",
            "syntax.comment", "REJECT",
            "syntax.singleQuote", "REJECT",
            "syntax.unquotedName", "REJECT",
            "syntax.trailingComma", "REJECT",
            "syntax.leadingZero", "REJECT",
            "syntax.nan", "REJECT",
            "syntax.controlCharInString", "REJECT",
            "uuid.valid", "OK Wide[zeta=null, alpha=null, instant=null, grade=null, active=false, enabled=null, count=0, big=0, ratio=0.0, uuid=01a2b4b4-0000-7000-8000-00000000b401, list=null, map=null, inner=null, nothing=null, bytes=null]",
            "uuid.invalid", "REJECT",
            "bytes.base64", "OK Wide[zeta=null, alpha=null, instant=null, grade=null, active=false, enabled=null, count=0, big=0, ratio=0.0, uuid=null, list=null, map=null, inner=null, nothing=null, bytes=[1, 2, 3]]",
            "raw.objectIntoString", "REJECT",
            "format.string", "OK JsonContractProbe.Formatted(scheduledAt=2027-01-04T15:00:00Z, reason=r)"
    );

    /** 읽기 — 모르는 속성에서 실패한다. {@link #READ_LENIENT} 와 다른 경우만. */
    public static final Map<String, String> READ_STRICT = with(READ_LENIENT,
            "unknown.record", "REJECT",
            "unknown.bean", "REJECT",
            "unknown.builder", "REJECT",
            "unknown.caseMismatch", "REJECT",
            "unknown.javaNameOfRenamed", "REJECT",
            "roundtrip.beanWithComputed", "REJECT"
    );

    /** 쓰기 — Spring Boot 자동 구성 매퍼(registry·authz). {@link #WRITE_ISO} 와 다른 경우만: 기간을 ISO-8601 로 쓴다(Boot 의 기본값). */
    public static final Map<String, String> WRITE_BOOT = with(WRITE_ISO,
            "times", "{\"instant\":\"2026-12-05T06:00:00Z\",\"localDateTime\":\"2026-12-05T15:00:00\",\"localDate\":\"2026-12-05\",\"duration\":\"PT1M30S\"}"
    );

    /** 쓰기 — 바이트로 바로 쓰는 직렬화기(Redis·Kafka). {@link #WRITE_ISO} 와 다른 경우만: BMP 밖 문자를 대리 쌍 이스케이프로 쓴다(읽으면 같은 문자다). */
    public static final Map<String, String> WRITE_ISO_UTF8_BYTES = with(WRITE_ISO,
            "string.escapes", "{\"alpha\":\"한글 \\\" \\\\ / </script> \\t \\u0001 é \\uD83D\\uDE00\"}"
    );

    /** 읽기 — Redis 직렬화기. {@link #READ_STRICT} 와 다른 경우만: 빈 바이트는 null 이다(키가 없을 때의 모양). */
    public static final Map<String, String> READ_STRICT_REDIS = with(READ_STRICT,
            "doc.empty", "OK null"
    );

    /**
     * 쓰기 — 외부 호출(HTTP 클라이언트)의 변환기({@code HttpClientJson}). {@link #WRITE_ISO_UTF8_BYTES} 와 다른 경우만:
     * <b>시각을 숫자(초.나노)로, 날짜·일시를 배열로</b> 쓴다 — 1.x 가 쓰던 Spring 기본 변환기의 동작이다. 속성 순서·null·enum 은 같다.
     */
    public static final Map<String, String> WRITE_HTTP_CLIENT = with(WRITE_ISO_UTF8_BYTES,
            "record", "{\"zeta\":\"z\",\"alpha\":\"a\",\"instant\":1796450400.123456789,\"grade\":\"L2\",\"active\":true,\"enabled\":null,\"count\":7,\"big\":9000000000,\"ratio\":0.5,\"uuid\":\"01a2b4b4-0000-7000-8000-00000000b401\",\"list\":[\"x\",\"y\"],\"map\":{\"zz\":1,\"aa\":\"two\",\"nullValue\":null,\"nested\":{\"y\":true,\"x\":[1,2]}},\"inner\":{\"name\":\"in\",\"at\":1796450400.000000000},\"nothing\":null,\"bytes\":\"AQID\"}",
            "bean", "{\"zeta\":\"z\",\"alpha\":\"a\",\"active\":true,\"at\":1796450400.120000000,\"count\":3,\"grade\":\"L1\",\"computed\":\"z/a\"}",
            "builder", "{\"zeta\":\"z\",\"alpha\":\"a\",\"at\":1796450400.000000000,\"grade\":\"L2\",\"count\":2}",
            "nonNull.allSet", "{\"zeta\":\"z\",\"alpha\":\"a\",\"at\":1796450400.000000000}",
            "raw.object", "{\"createdAt\":1796450400.000000000,\"payload\":{\"b\":1,\"a\":[1,2]}}",
            "raw.null", "{\"createdAt\":1796450400.000000000,\"payload\":null}",
            "times", "{\"instant\":1796450400.000000000,\"localDateTime\":[2026,12,5,15,0],\"localDate\":[2026,12,5],\"duration\":90.000000000}",
            "instant.epoch", "{\"name\":\"e\",\"at\":0.0}",
            "instant.millis", "{\"name\":\"m\",\"at\":1796450400.120000000}",
            "instant.micros", "{\"name\":\"u\",\"at\":1796450400.000120000}",
            "map", "{\"b\":1796450400.000000000,\"a\":\"L1\",\"empty\":[],\"emptyMap\":{}}");

    private static Map<String, String> of(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            if (m.put(kv[i], kv[i + 1]) != null) throw new IllegalStateException("중복 경우 이름: " + kv[i]);
        }
        return Collections.unmodifiableMap(m);
    }

    private static Map<String, String> with(Map<String, String> base, String... kv) {
        Map<String, String> m = new LinkedHashMap<>(base);
        for (int i = 0; i < kv.length; i += 2) {
            if (!m.containsKey(kv[i])) throw new IllegalStateException("바탕에 없는 경우 이름: " + kv[i]);
            m.put(kv[i], kv[i + 1]);
        }
        return Collections.unmodifiableMap(m);
    }
}
