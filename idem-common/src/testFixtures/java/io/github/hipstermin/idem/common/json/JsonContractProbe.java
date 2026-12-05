package io.github.hipstermin.idem.common.json;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonRawValue;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.Builder;
import lombok.Data;
import lombok.Getter;
import lombok.extern.jackson.Jacksonized;

/**
 * 직렬화 계약 탐침 — 제품이 쓰는 JSON 매퍼(앱의 ObjectMapper 빈, Redis·Kafka 직렬화기, 상태 저장용 매퍼)가
 * <b>무엇을 어떻게 쓰고 읽는지</b>를 매퍼 종류와 무관한 함수({@link Writer}·{@link Reader})로 잰다.
 *
 * <p>왜: 2.0 의 Jackson 2 → 3 이행(PR-2.0-1b)은 기본값이 여럿 바뀐다 — 속성 순서(알파벳 정렬), 날짜·기간 표기,
 * 모르는 속성·원시 타입 null·뒤따르는 토큰의 허용 여부. 매퍼가 쓰이는 곳이 많아 사람이 다 볼 수 없으므로,
 * 지금의 동작을 표본으로 재서 {@link JsonContractExpectations} 의 기대값으로 묶어 두고 이행 앞뒤로 같은 테스트를 통과시킨다.
 * 이 클래스는 Jackson 의 매퍼 타입을 모른다(애너테이션만 쓴다 — Jackson 3 도 같은 패키지다).
 *
 * <p>쓰는 법: 모듈 테스트가 제품 코드와 같은 방법으로 매퍼를 만들고
 * {@code JsonContractProbe.writes(om::writeValueAsString)} · {@code reads((json, type) -> om.readValue(json, type))} 의
 * 결과를 기대값과 비교한다.
 */
public final class JsonContractProbe {

    private JsonContractProbe() {}

    /** 값을 JSON 문자열로. */
    @FunctionalInterface
    public interface Writer {
        String write(Object value) throws Exception;
    }

    /** JSON 문자열을 주어진 타입으로. */
    @FunctionalInterface
    public interface Reader {
        Object read(String json, Class<?> type) throws Exception;
    }

    // ── 표본 타입 ────────────────────────────────────────────────────────────

    public enum Grade { L1, L2 }

    /** API DTO 의 대표형(record). 선언 순서가 알파벳 순서와 다르다 — zeta 가 alpha 앞이다. */
    public record Wide(String zeta, String alpha, Instant instant, Grade grade, boolean active, Boolean enabled,
                       int count, long big, double ratio, UUID uuid, List<String> list, Map<String, Object> map,
                       Inner inner, String nothing, byte[] bytes) {
        @Override
        public String toString() {
            return "Wide[zeta=" + zeta + ", alpha=" + alpha + ", instant=" + instant + ", grade=" + grade + ", active=" + active
                    + ", enabled=" + enabled + ", count=" + count + ", big=" + big + ", ratio=" + ratio + ", uuid=" + uuid
                    + ", list=" + list + ", map=" + map + ", inner=" + inner + ", nothing=" + nothing
                    + ", bytes=" + Arrays.toString(bytes) + "]";
        }
    }

    public record Inner(String name, Instant at) {}

    /** 세터 기반 빈 — 파생 getter 가 둘 있다(하나는 {@code @JsonIgnore}). */
    @Data
    public static class Bean {
        private String zeta;
        private String alpha;
        private boolean active;
        private Instant at;
        private int count;
        private Grade grade;

        public String getComputed() {
            return zeta + "/" + alpha;
        }

        @JsonIgnore
        public boolean isDerived() {
            return true;
        }
    }

    /** 빌더 기반 — 도메인 객체·이벤트의 형태({@code @Builder @Jacksonized}). */
    @Getter
    @Builder
    @Jacksonized
    public static class Built {
        private final String zeta;
        private final String alpha;
        private final Instant at;
        private final Grade grade;
        private final int count;

        @Override
        public String toString() {
            return "Built[zeta=" + zeta + ", alpha=" + alpha + ", at=" + at + ", grade=" + grade + ", count=" + count + "]";
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Sparse(String zeta, String alpha, Instant at) {}

    public record Renamed(@JsonProperty("user_id") String userId, @JsonProperty("displayName") String name) {}

    /** 이벤트 피드 응답의 형태 — 저장된 JSON 을 그대로 끼워 넣는다. */
    public record Raw(Instant createdAt, @JsonRawValue String payload) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Tolerant(String alpha) {}

    @Data
    public static class Formatted {
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        private Instant scheduledAt;
        private String reason;
    }

    public record Times(Instant instant, LocalDateTime localDateTime, LocalDate localDate, Duration duration) {}

    public record Numbers(int i, long l, double d, Integer boxedInt, Long boxedLong, Double boxedDouble) {}

    // ── 표본 값 ──────────────────────────────────────────────────────────────

    public static Wide wide() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("zz", 1);
        map.put("aa", "two");
        map.put("nullValue", null);
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("y", true);
        nested.put("x", List.of(1, 2));
        map.put("nested", nested);
        return new Wide("z", "a", Instant.parse("2026-12-05T06:00:00.123456789Z"), Grade.L2, true, null, 7, 9_000_000_000L, 0.5,
                UUID.fromString("01a2b4b4-0000-7000-8000-00000000b401"), List.of("x", "y"), map,
                new Inner("in", Instant.parse("2026-12-05T06:00:00Z")), null, new byte[] {1, 2, 3});
    }

    public static Bean bean() {
        Bean b = new Bean();
        b.setZeta("z");
        b.setAlpha("a");
        b.setActive(true);
        b.setAt(Instant.parse("2026-12-05T06:00:00.120Z"));
        b.setCount(3);
        b.setGrade(Grade.L1);
        return b;
    }

    public static Built built() {
        return Built.builder().zeta("z").alpha("a").at(Instant.parse("2026-12-05T06:00:00Z")).grade(Grade.L2).count(2).build();
    }

    // ── 쓰기 계약 ────────────────────────────────────────────────────────────

    /** 표본을 직렬화한 결과(경우 이름 → JSON, 못 쓰면 {@code "FAIL"}). 순서는 넣은 순서다. */
    public static Map<String, String> writes(Writer w) {
        Map<String, String> out = new LinkedHashMap<>();
        out.put("record", write(w, wide()));
        out.put("bean", write(w, bean()));
        out.put("builder", write(w, built()));
        out.put("nonNull.someNull", write(w, new Sparse("z", null, null)));
        out.put("nonNull.allSet", write(w, new Sparse("z", "a", Instant.parse("2026-12-05T06:00:00Z"))));
        out.put("renamed", write(w, new Renamed("u-1", "홍길동")));
        out.put("raw.object", write(w, new Raw(Instant.parse("2026-12-05T06:00:00Z"), "{\"b\":1,\"a\":[1,2]}")));
        out.put("raw.null", write(w, new Raw(Instant.parse("2026-12-05T06:00:00Z"), null)));
        Formatted f = new Formatted();
        f.setScheduledAt(Instant.parse("2027-01-04T15:00:00Z"));
        f.setReason("r");
        out.put("format.string", write(w, f));
        out.put("times", write(w, new Times(Instant.parse("2026-12-05T06:00:00Z"), LocalDateTime.of(2026, 12, 5, 15, 0, 0),
                LocalDate.of(2026, 12, 5), Duration.ofSeconds(90))));
        out.put("instant.epoch", write(w, new Inner("e", Instant.EPOCH)));
        out.put("instant.millis", write(w, new Inner("m", Instant.parse("2026-12-05T06:00:00.120Z"))));
        out.put("instant.micros", write(w, new Inner("u", Instant.parse("2026-12-05T06:00:00.000120Z"))));
        out.put("numbers", write(w, new Numbers(1, 2L, 1.0, null, 9_000_000_000L, 1e21)));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("b", Instant.parse("2026-12-05T06:00:00Z"));
        m.put("a", Grade.L1);
        m.put("empty", List.of());
        m.put("emptyMap", Map.of());
        out.put("map", write(w, m));
        out.put("list", write(w, List.of(new Inner("1", null), new Inner("2", null))));
        out.put("string.escapes", write(w, new Tolerant("한글 \" \\ / </script> \t \u0001 é 😀")));
        return out;
    }

    private static String write(Writer w, Object value) {
        try {
            return w.write(value);
        } catch (Exception | LinkageError e) {
            return "FAIL";
        }
    }

    // ── 읽기 계약 ────────────────────────────────────────────────────────────

    /** 입력을 읽은 결과(경우 이름 → {@code "OK <값>"} 또는 {@code "REJECT"}). 예외 종류는 Jackson 판마다 달라 재지 않는다. */
    public static Map<String, String> reads(Reader r) {
        Map<String, String> out = new LinkedHashMap<>();
        // 모르는 속성
        out.put("unknown.record", read(r, "{\"name\":\"n\",\"at\":\"2026-12-05T06:00:00Z\",\"unknown\":1}", Inner.class));
        out.put("unknown.bean", read(r, "{\"zeta\":\"z\",\"unknown\":{\"deep\":[1]}}", Bean.class));
        out.put("unknown.builder", read(r, "{\"zeta\":\"z\",\"unknown\":1}", Built.class));
        out.put("unknown.annotatedTolerant", read(r, "{\"alpha\":\"a\",\"unknown\":1}", Tolerant.class));
        out.put("unknown.caseMismatch", read(r, "{\"Name\":\"n\"}", Inner.class));
        out.put("unknown.javaNameOfRenamed", read(r, "{\"userId\":\"u\"}", Renamed.class));
        // 자기가 쓴 것을 다시 읽기(파생 getter 가 낸 속성 포함)
        out.put("roundtrip.beanWithComputed", read(r, "{\"zeta\":\"z\",\"alpha\":\"a\",\"active\":true,\"at\":\"2026-12-05T06:00:00.120Z\",\"count\":3,\"grade\":\"L1\",\"computed\":\"z/a\"}", Bean.class));
        out.put("roundtrip.builder", read(r, "{\"zeta\":\"z\",\"alpha\":\"a\",\"at\":\"2026-12-05T06:00:00Z\",\"grade\":\"L2\",\"count\":2}", Built.class));
        out.put("roundtrip.renamed", read(r, "{\"user_id\":\"u-1\",\"displayName\":\"홍길동\"}", Renamed.class));
        out.put("roundtrip.record", read(r, "{\"zeta\":\"z\",\"alpha\":\"a\",\"instant\":\"2026-12-05T06:00:00.123456789Z\",\"grade\":\"L2\",\"active\":true,\"enabled\":null,\"count\":7,\"big\":9000000000,\"ratio\":0.5,\"uuid\":\"01a2b4b4-0000-7000-8000-00000000b401\",\"list\":[\"x\",\"y\"],\"map\":{\"zz\":1,\"aa\":\"two\",\"nullValue\":null,\"nested\":{\"y\":true,\"x\":[1,2]}},\"inner\":{\"name\":\"in\",\"at\":\"2026-12-05T06:00:00Z\"},\"nothing\":null,\"bytes\":\"AQID\"}", Wide.class));
        // 빠진 값·null
        out.put("missing.record", read(r, "{}", Wide.class));
        out.put("missing.builder", read(r, "{}", Built.class));
        out.put("null.primitive.record", read(r, "{\"count\":null,\"active\":null,\"ratio\":null}", Wide.class));
        out.put("null.primitive.bean", read(r, "{\"count\":null,\"active\":null}", Bean.class));
        out.put("null.primitive.builder", read(r, "{\"count\":null}", Built.class));
        // enum
        out.put("enum.name", read(r, "{\"grade\":\"L2\"}", Bean.class));
        out.put("enum.unknownName", read(r, "{\"grade\":\"L9\"}", Bean.class));
        out.put("enum.lowercase", read(r, "{\"grade\":\"l2\"}", Bean.class));
        out.put("enum.index", read(r, "{\"grade\":1}", Bean.class));
        out.put("enum.emptyString", read(r, "{\"grade\":\"\"}", Bean.class));
        out.put("enum.null", read(r, "{\"grade\":null}", Bean.class));
        // 스칼라 강제 변환
        out.put("coerce.stringToInt", read(r, "{\"count\":\"7\"}", Bean.class));
        out.put("coerce.floatToInt", read(r, "{\"count\":1.9}", Bean.class));
        out.put("coerce.emptyStringToInt", read(r, "{\"count\":\"\"}", Bean.class));
        out.put("coerce.intToString", read(r, "{\"zeta\":5}", Bean.class));
        out.put("coerce.boolToString", read(r, "{\"zeta\":true}", Bean.class));
        out.put("coerce.stringToBool", read(r, "{\"active\":\"true\"}", Bean.class));
        out.put("coerce.intToBool", read(r, "{\"active\":1}", Bean.class));
        out.put("coerce.objectToString", read(r, "{\"zeta\":{\"a\":1}}", Bean.class));
        out.put("overflow.int", read(r, "{\"count\":99999999999}", Bean.class));
        out.put("number.intToDouble", read(r, "{\"i\":1,\"l\":2,\"d\":3}", Numbers.class));
        // 시각
        out.put("instant.iso", read(r, "{\"at\":\"2026-12-05T06:00:00Z\"}", Bean.class));
        out.put("instant.isoOffset", read(r, "{\"at\":\"2026-12-05T15:00:00+09:00\"}", Bean.class));
        out.put("instant.epochSeconds", read(r, "{\"at\":1796450400}", Bean.class));
        out.put("instant.epochFraction", read(r, "{\"at\":1796450400.5}", Bean.class));
        out.put("instant.numericString", read(r, "{\"at\":\"1796450400\"}", Bean.class));
        out.put("instant.dateOnly", read(r, "{\"at\":\"2026-12-05\"}", Bean.class));
        out.put("instant.emptyString", read(r, "{\"at\":\"\"}", Bean.class));
        out.put("times.iso", read(r, "{\"instant\":\"2026-12-05T06:00:00Z\",\"localDateTime\":\"2026-12-05T15:00:00\",\"localDate\":\"2026-12-05\",\"duration\":\"PT1M30S\"}", Times.class));
        out.put("times.arraysAndNumbers", read(r, "{\"localDateTime\":[2026,12,5,15,0],\"localDate\":[2026,12,5],\"duration\":90.0}", Times.class));
        // 문서 모양
        out.put("doc.trailingGarbage", read(r, "{\"zeta\":\"z\"} x", Bean.class));
        out.put("doc.secondObject", read(r, "{\"zeta\":\"z\"}{\"zeta\":\"y\"}", Bean.class));
        out.put("doc.duplicateProperty", read(r, "{\"zeta\":\"a\",\"zeta\":\"b\"}", Bean.class));
        out.put("doc.nullLiteral", read(r, "null", Bean.class));
        out.put("doc.empty", read(r, "", Bean.class));
        out.put("doc.scalar", read(r, "\"x\"", Bean.class));
        out.put("doc.array", read(r, "[]", Bean.class));
        out.put("doc.emptyStringForObject", read(r, "{\"inner\":\"\"}", Wide.class));
        out.put("list.singleValue", read(r, "{\"list\":\"x\"}", Wide.class));
        out.put("list.null", read(r, "{\"list\":null}", Wide.class));
        // 문법 완화
        out.put("syntax.comment", read(r, "{/* c */\"zeta\":\"z\"}", Bean.class));
        out.put("syntax.singleQuote", read(r, "{'zeta':'z'}", Bean.class));
        out.put("syntax.unquotedName", read(r, "{zeta:\"z\"}", Bean.class));
        out.put("syntax.trailingComma", read(r, "{\"zeta\":\"z\",}", Bean.class));
        out.put("syntax.leadingZero", read(r, "{\"count\":01}", Bean.class));
        out.put("syntax.nan", read(r, "{\"i\":0,\"l\":0,\"d\":NaN}", Numbers.class));
        out.put("syntax.controlCharInString", read(r, "{\"zeta\":\"a\tb\"}", Bean.class));
        // 그 밖
        out.put("uuid.valid", read(r, "{\"uuid\":\"01a2b4b4-0000-7000-8000-00000000b401\"}", Wide.class));
        out.put("uuid.invalid", read(r, "{\"uuid\":\"not-a-uuid\"}", Wide.class));
        out.put("bytes.base64", read(r, "{\"bytes\":\"AQID\"}", Wide.class));
        out.put("raw.objectIntoString", read(r, "{\"createdAt\":\"2026-12-05T06:00:00Z\",\"payload\":{\"a\":1}}", Raw.class));
        out.put("format.string", read(r, "{\"scheduledAt\":\"2027-01-04T15:00:00Z\",\"reason\":\"r\"}", Formatted.class));
        return out;
    }

    private static String read(Reader r, String json, Class<?> type) {
        try {
            return "OK " + r.read(json, type);
        } catch (Exception | LinkageError e) {
            return "REJECT";
        }
    }
}
