package io.github.hipstermin.idem.common.util;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 밖에서 온 글을 DB 와 로그에 적기 전에 — 제어 문자를 빈칸으로 바꾼다(2.0 PR-2.0-fix-4).
 *
 * <p>PostgreSQL 은 0 바이트가 든 글을 받지 않는다(JSONB 는 그 이스케이프도 받지 않는다). 그대로 두면 그 글을 적는 문장이 실패한다 —
 * 다시 할 시각을 적는 문장이면 줄이 그대로 남아 영영 다시 하고, 감사면 그 항목을 잃는다. 기관 서버가 깨진 응답을 보내면 HTTP
 * 클라이언트의 예외 글과 응답 본문에 그 바이트가 그대로 들어온다. 줄바꿈과 ESC 는 로그를 꾸미는 데 쓰인다.
 */
public final class PlainText {

    private PlainText() {
    }

    /** 제어 문자(0 바이트 · 줄바꿈 · ESC 같은 것)를 빈칸으로 바꾼 글. null 은 null 이다. */
    public static String of(String text) {
        if (text == null) return null;
        StringBuilder out = null;
        for (int i = 0; i < text.length(); i++) {
            if (Character.isISOControl(text.charAt(i))) {
                if (out == null) out = new StringBuilder(text);
                out.setCharAt(i, ' ');
            }
        }
        return out == null ? text : out.toString();
    }

    /** 제어 문자를 빈칸으로 바꾸고 {@code max} 자에서 자른 글. null 은 null 이다. */
    public static String cut(String text, int max) {
        String plain = of(text);
        return plain == null || plain.length() <= max ? plain : plain.substring(0, max);
    }

    /** 맵의 글자 값 전부에서 제어 문자를 빈칸으로 — 안에 든 맵과 목록까지 본다. 그 밖의 값과 순서는 그대로다. null 은 null 이다. */
    public static Map<String, Object> map(Map<String, Object> map) {
        if (map == null) return null;
        Map<String, Object> out = new LinkedHashMap<>();
        map.forEach((key, value) -> out.put(of(key), deep(value)));
        return out;
    }

    private static Object deep(Object value) {
        if (value instanceof String text) return of(text);
        if (value instanceof Map<?, ?> inner) {
            Map<Object, Object> out = new LinkedHashMap<>();
            inner.forEach((key, each) -> out.put(key instanceof String text ? of(text) : key, deep(each)));
            return out;
        }
        if (value instanceof List<?> items) {
            List<Object> out = new ArrayList<>(items.size());
            for (Object each : items) out.add(deep(each));
            return out;
        }
        return value;
    }
}
