package io.github.hipstermin.idem.hub.localaccount;

import io.github.hipstermin.idem.hub.credential.Lockout;
import java.time.Instant;

/**
 * 로그인 길에서 계정에 적는 것(2.0 PR-2.0-2f-2) — 실패 수 · 잠금 · 마지막 로그인 · TOTP 등록 · registry 사용자와의 연결.
 * 관리 화면이 고치는 것({@link LocalAccountService})과 따로 둔다: 여기는 누구나 두드릴 수 있는 길이라 한 문장으로 고친다.
 */
public interface LocalAccountLogins {

    /**
     * 실패 하나를 센다. 읽고 더해 쓰지 않고 한 문장으로 올린다 — 동시에 온 시도가 하나로 세어지지 않는다. 횟수가 규칙에 닿으면 잠근다.
     *
     * @return 센 뒤의 실패 수
     */
    int registerFailure(String accountId, Lockout lockout, Instant now);

    /** 잠금 시한이 지난 계정을 다시 쓰게 한다(실패 수도 지운다). 시한이 남았거나 잠기지 않았으면 아무것도 하지 않는다. */
    void releaseExpiredLock(String accountId, Instant now);

    /**
     * 로그인이 끝났다 — 실패 수를 지우고 마지막 로그인을 적는다.
     *
     * @return 적었으면 true. 그사이 계정이 쓸 수 없게 됐으면(비활성 · 잠금) false
     */
    boolean recordSuccess(String accountId, String ip, Instant now);

    void enrollTotp(String accountId, String sealedSecret);

    /** registry 의 사용자 ID 를 적는다 — 이 계정으로 처음 로그인했을 때. */
    void linkMember(String accountId, String memberId);
}
