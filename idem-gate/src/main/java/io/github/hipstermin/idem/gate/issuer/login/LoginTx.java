package io.github.hipstermin.idem.gate.issuer.login;

import io.github.hipstermin.idem.gate.issuer.hub.LoginOutcome;
import java.time.Instant;

/**
 * 인가 요청이 hub 로그인 프런트를 다녀오는 동안의 짧은 상태(10분).
 *
 * @param id          왕복의 식별자. 주소에 실린다(hub 로, 콜백으로)
 * @param bindingHash 이 왕복을 시작한 브라우저에 심은 쿠키 값의 SHA-256. 주소의 {@code id} 를 아는 것만으로는 이어받지 못한다
 * @param query       인가 요청의 매개변수 전부(정해진 순서로 이은 것). 돌아온 요청이 이것과 같아야 로그인 결과를 쓴다
 * @param outcome     hub 가 돌려준 결과. 돌아오기 전에는 null
 */
public record LoginTx(String id, String bindingHash, String clientId, String query, Instant createdAt, LoginOutcome outcome) {

    LoginTx with(LoginOutcome result) {
        return new LoginTx(id, bindingHash, clientId, query, createdAt, result);
    }
}
