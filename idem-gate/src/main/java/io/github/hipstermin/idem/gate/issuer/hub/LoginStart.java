package io.github.hipstermin.idem.gate.issuer.hub;

import java.util.List;
import java.util.Set;

/**
 * hub 에 등록하는 로그인 요청. 재인증·세션 확인은 hub 가 판단한다 — gate 는 세션을 모른다(설계 문서 §3.2).
 *
 * @param tx        이 로그인 왕복의 식별자. hub 가 콜백에 그대로 돌려준다
 * @param prompt    인가 요청의 {@code prompt}({@code none}·{@code login}·{@code consent}·{@code select_account})
 * @param maxAge    인가 요청의 {@code max_age}(초). 없으면 null
 * @param acrValues 인가 요청의 {@code acr_values}
 */
public record LoginStart(String tx, String clientId, Set<String> prompt, Long maxAge, List<String> acrValues) {
}
