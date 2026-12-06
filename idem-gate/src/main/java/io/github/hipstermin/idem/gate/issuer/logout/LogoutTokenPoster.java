package io.github.hipstermin.idem.gate.issuer.logout;

import java.io.IOException;
import java.net.URI;

/** 로그아웃 토큰을 RP 에 보낸다 — {@code POST application/x-www-form-urlencoded}, 본문은 {@code logout_token=…}. */
public interface LogoutTokenPoster {

    /**
     * @return RP 의 응답 상태 코드
     * @throws IOException 연결하지 못했거나 시간 안에 답이 없다
     */
    int post(URI uri, String logoutToken) throws IOException, InterruptedException;
}
