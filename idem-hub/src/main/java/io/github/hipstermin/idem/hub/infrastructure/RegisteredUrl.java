package io.github.hipstermin.idem.hub.infrastructure;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

/**
 * 등록된 주소(기관 콜백 · webhook · 엔드포인트)와 거기에 붙이는 값을 다루는 한 가지 방법.
 *
 * <ul>
 *   <li><b>등록된 주소는 다시 인코딩하지 않는다.</b> 주소로 쓸 수 있으면 글자 하나 바꾸지 않는다 — 이미 인코딩된 {@code %2F} 가
 *       {@code %252F} 가 되지 않는다. 주소에 쓸 수 없는 글자(빈칸 · 한글 · 중괄호 · 짝 없는 {@code %})가 있을 때만 인코딩한다.</li>
 *   <li><b>붙이는 값은 엄격히 인코딩한다.</b> 영숫자와 {@code - . _ ~} 밖은 전부 {@code %XX} 다 — 더하기는 {@code %2B}, 빈칸은 {@code %20}.
 *       받는 쪽이 쿼리의 더하기를 빈칸으로 읽어도(서블릿 컨테이너가 그렇게 한다) 값이 그대로 돌아간다.</li>
 * </ul>
 *
 * <p>왜 따로 두는가(2.0, 1.1 부터 있던 결함 3종): Spring 의 {@code UriComponentsBuilder#encode()} 는 값의 더하기를 그대로 두고
 * {@code {…}} 를 URI 변수로 남기며 주소에 이미 있던 {@code %} 를 한 번 더 인코딩한다. {@code RestTemplate} 에 주소를 <b>문자열</b>로
 * 넘기면 그 문자열은 URI 템플릿이다 — 같은 일이 한 번 더 일어난다. 그래서 값은 여기서 인코딩하고, {@code RestTemplate} 에는
 * {@link #toUri} 로 만든 {@link URI} 를 넘긴다.
 */
public final class RegisteredUrl {

    private RegisteredUrl() { }

    /** 등록된 주소 그대로의 {@link URI}. {@code RestTemplate} 에는 문자열이 아니라 이것을 넘긴다. */
    public static URI toUri(String url) {
        return URI.create(usable(url));
    }

    /**
     * 등록된 주소에 매개변수를 붙인다 — 이미 있는 쿼리 뒤, 조각({@code #}) 앞에. 주소의 나머지는 건드리지 않는다.
     *
     * @param params 붙일 것(순서대로). 값이 null 이면 건너뛴다
     */
    public static String withQuery(String url, Map<String, String> params) {
        String base = usable(url);
        int hash = base.indexOf('#');
        StringBuilder out = new StringBuilder(hash < 0 ? base : base.substring(0, hash));
        boolean hasQuery = out.indexOf("?") >= 0;
        for (Map.Entry<String, String> param : params.entrySet()) {
            if (param.getValue() == null) continue;
            if (!hasQuery) {
                out.append('?');
                hasQuery = true;
            } else {
                char last = out.charAt(out.length() - 1);
                if (last != '?' && last != '&') out.append('&');
            }
            out.append(encode(param.getKey())).append('=').append(encode(param.getValue()));
        }
        if (hash >= 0) out.append(base, hash, base.length());
        return out.toString();
    }

    /** 주소에 넣을 값 하나 — 영숫자와 {@code - . _ ~} 밖은 전부 {@code %XX}. */
    public static String encode(String value) {
        return UriUtils.encode(value, StandardCharsets.UTF_8);
    }

    /** 주소로 쓸 수 있으면 그대로, 아니면 인코딩한 것. */
    private static String usable(String url) {
        try {
            UriComponentsBuilder.fromUriString(url).build(true);        // 검사만 한다 — 지나면 글자 하나 바꾸지 않는다
            return url;
        } catch (IllegalArgumentException notEncoded) {
            return UriComponentsBuilder.fromUriString(url).build().encode(StandardCharsets.UTF_8).toUriString();
        }
    }
}
