package io.github.hipstermin.idem.gate.issuer.hub;

import io.github.hipstermin.idem.gate.issuer.login.UserLogin;
import java.util.Optional;

/**
 * hub 연결이 아직 없는 동안의 자리(2.0 PR-2.0-2c-4). 실제 구현(내부 API 호출)은 2d 에서 이것을 대신한다.
 *
 * <p>닫힌 쪽이다: client 가 하나도 없다. 그래서 발급 엔진을 켜도 Discovery 와 JWKS 만 답하고, 인가 요청은 전부
 * "모르는 client" 로 400 이다. 코드도 토큰도 나가지 않는다.
 */
public class UnavailableHubGateway implements HubGateway {

    @Override
    public Optional<OidcClient> findClient(String clientId) {
        return Optional.empty();
    }

    @Override
    public String startLogin(LoginStart start) {
        throw new HubUnavailableException("hub 연결이 없다");
    }

    @Override
    public LoginOutcome consumeLogin(String tx, String code) {
        throw new HubUnavailableException("hub 연결이 없다");
    }

    @Override
    public AccessCheck checkAccess(String clientId, UserLogin login) {
        throw new HubUnavailableException("hub 연결이 없다");
    }
}
