package io.github.hipstermin.idem.hub.localaccount;

import io.github.hipstermin.idem.hub.identity.spi.IdentityLoginCompleted;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 이용자 계정과 registry 사용자를 잇는다(2.0 PR-2.0-2f-2) — 아이디 · 비밀번호 로그인이 registry 등록까지 끝나면 그 사용자 ID 를 계정에 적는다.
 * 계정을 끄거나 비밀번호 · 2단계를 다시 낼 때 그 사람의 세션을 끝내는 데 쓴다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LocalAccountMemberLink {

    private final LocalAccountLogins logins;

    @EventListener
    public void on(IdentityLoginCompleted completed) {
        if (!LocalPasswordProvider.CODE.equals(completed.providerCode())) return;
        try {
            logins.linkMember(completed.subjectKey(), completed.qimUserId());
        } catch (RuntimeException e) {
            // 로그인은 끝났다 — 연결을 적지 못한 것으로 로그인을 되돌리지 않는다. 다음 로그인에서 다시 적는다
            log.warn("[LocalLogin] registry 사용자와의 연결을 적지 못했다 account={} — {}", completed.subjectKey(), e.getMessage());
        }
    }
}
