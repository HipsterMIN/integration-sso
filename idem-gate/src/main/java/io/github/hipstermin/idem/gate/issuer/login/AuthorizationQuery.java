package io.github.hipstermin.idem.gate.issuer.login;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;

/** 인가 요청의 매개변수를 정해진 순서로 이은 것 — 로그인을 다녀온 요청이 떠날 때의 그 요청인지 견주고, 돌아갈 주소를 만든다. */
final class AuthorizationQuery {

    private AuthorizationQuery() { }

    /** 이름순, 같은 이름의 값은 온 순서대로. */
    static String canonical(Map<String, String[]> parameters) {
        StringBuilder query = new StringBuilder();
        new TreeMap<>(parameters).forEach((name, values) -> {
            for (String value : values) {
                if (!query.isEmpty()) query.append('&');
                query.append(URLEncoder.encode(name, StandardCharsets.UTF_8)).append('=').append(URLEncoder.encode(value, StandardCharsets.UTF_8));
            }
        });
        return query.toString();
    }
}
