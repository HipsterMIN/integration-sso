package io.github.hipstermin.idem.gate.issuer.session;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("세션 종료 통지(2.0 PR-2.0-2e-1) — 받은 까닭을 로그에 그대로 찍지 않는다")
class IssuerSessionEndControllerTest {

    @Test
    @DisplayName("이름 꼴인 까닭만 그대로 찍는다 — 줄바꿈 · 공백이 든 것, 긴 것, 글자가 아닌 것, 없는 것은 '-' 다")
    void reasonIsLoggedOnlyWhenShapedLikeAName() {
        for (String name : new String[] {"LOGOUT", "REAUTH_OTHER_USER", "MEMBER_WITHDRAWN", "user.status:SUSPENDED-1", "x".repeat(64)}) {
            assertThat(IssuerSessionEndController.loggable(name)).isEqualTo(name);
        }
        for (Object odd : new Object[] {null, 7, "", " ", "a b", "LOGOUT\n2026-12-05 INFO 지어낸 줄", "LOGOUT\r", "LOGOUT\t", "x".repeat(65), "사유"}) {
            assertThat(IssuerSessionEndController.loggable(odd)).as(String.valueOf(odd)).isEqualTo("-");
        }
    }
}
