package io.github.hipstermin.idem.common.web;

/**
 * 설치 입력값의 공개 주소({@code IDEM_PUBLIC_URL_HUB} · {@code IDEM_PUBLIC_URL_GATE})를 쓰는 꼴 — 앞뒤 공백과 끝의 {@code /} 를 뗀다
 * (2.0 fix-15 — 4차 적대적 점검).
 *
 * <p>issuer 는 글자 그대로 견주는 값이고, 공개 주소에는 경로를 이어 붙인다. gate 와 hub 가 같은 입력값을 서로 다른 꼴로 쓰면
 * (한쪽은 {@code /} 를 떼고 한쪽은 그대로) 기관이 받은 issuer 와 토큰의 {@code iss} 가 달라진다. 읽는 곳은 전부 이 꼴로 읽는다.
 */
public final class PublicUrl {

    private PublicUrl() { }

    /** @return 앞뒤 공백과 끝의 {@code /}(여러 개여도)를 뗀 주소. null 은 null */
    public static String base(String url) {
        if (url == null) return null;
        String trimmed = url.trim();
        while (trimmed.endsWith("/")) trimmed = trimmed.substring(0, trimmed.length() - 1);
        return trimmed;
    }
}
