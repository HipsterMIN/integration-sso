package io.github.hipstermin.idem.common.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("밖에서 온 글 — 제어 문자를 빈칸으로(0 바이트가 든 글은 DB 가 받지 않는다)")
class PlainTextTest {

    @Test
    @DisplayName("제어 문자는 빈칸이 된다 — 0 바이트 · BEL · ESC · 줄바꿈 · 탭 · DEL · C1. 길이는 그대로다. 그 밖의 글자(한글 · 기호)는 그대로다")
    void controlCharactersBecomeSpaces() {
        // RP 가 상태 줄에 0 바이트를 보냈을 때 HTTP 클라이언트가 내는 예외 글의 꼴
        String broken = "ProtocolException: Invalid status line: \"H\u0000\u0007\u001b[31m\"\r\n다음\t줄\u007f\u0085끝";

        String plain = PlainText.of(broken);

        assertThat(plain).isEqualTo("ProtocolException: Invalid status line: \"H   [31m\"  다음 줄  끝");
        assertThat(plain).hasSameSizeAs(broken);
        assertThat(plain.chars().noneMatch(Character::isISOControl)).isTrue();
    }

    @Test
    @DisplayName("제어 문자가 없으면 같은 글을 그대로 돌려준다. null 은 null 이다")
    void plainTextIsReturnedAsIs() {
        String text = "RP 응답 500 — 그대로 · !@#$ \\u0000";

        assertThat(PlainText.of(text)).isSameAs(text);
        assertThat(PlainText.of(null)).isNull();
        assertThat(PlainText.of("")).isEmpty();
    }

    @Test
    @DisplayName("자르기 — 제어 문자를 바꾼 뒤 max 자에서 자른다. 짧으면 그대로, null 은 null")
    void cut() {
        assertThat(PlainText.cut("a\u0000b" + "x".repeat(10), 5)).isEqualTo("a bxx");
        assertThat(PlainText.cut("짧다", 5)).isEqualTo("짧다");
        assertThat(PlainText.cut("가".repeat(600), 500)).isEqualTo("가".repeat(500));
        assertThat(PlainText.cut(null, 5)).isNull();
    }

    @Test
    @DisplayName("맵 — 글자 값은 안에 든 맵과 목록까지 바꾼다. 수 · 참거짓 · null 과 순서는 그대로다. 받은 맵은 건드리지 않는다")
    void map() {
        Map<String, Object> given = new LinkedHashMap<>();
        given.put("note", "a\u0000b");
        given.put("count", 3);
        given.put("ok", false);
        given.put("none", null);
        given.put("nested", Map.of("k", List.of("x\u0007y", 7)));

        Map<String, Object> plain = PlainText.map(given);

        assertThat(plain).containsExactly(Map.entry("note", "a b"), Map.entry("count", 3), Map.entry("ok", false),
                new java.util.AbstractMap.SimpleEntry<>("none", null), Map.entry("nested", Map.of("k", List.of("x y", 7))));
        assertThat(given.get("note")).isEqualTo("a\u0000b");
        assertThat(PlainText.map(null)).isNull();
        assertThat(PlainText.map(Map.of())).isEmpty();
    }
}
