package io.github.hipstermin.idem.hub.localaccount;

/** 이용자 계정의 상태 — {@code LOCKED} 는 실패 횟수가 걸고(시한이 지나면 풀린다), {@code DISABLED} 는 관리자가 건다. */
public enum LocalAccountStatus {
    ACTIVE,
    LOCKED,
    DISABLED
}
