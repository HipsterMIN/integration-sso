package io.github.hipstermin.idem.hub.localaccount;

import io.github.hipstermin.idem.hub.credential.Lockout;
import java.time.Instant;

/**
 * 로그인 길에서 계정에 적는 것(2.0 PR-2.0-2f-2) — 실패 수 · 잠금 · 마지막 로그인 · TOTP 등록 · 자격 증명의 판 · registry 사용자와의 연결.
 * 관리 화면이 고치는 것({@link LocalAccountService})과 따로 둔다: 여기는 누구나 두드릴 수 있는 길이라 한 문장으로 고친다.
 */
public interface LocalAccountLogins {

    /**
     * 시도 하나를 <b>검증보다 먼저</b> 센다(2.0 fix-13). 읽고 더해 쓰지 않고 한 문장으로 올린다.
     *
     * <p>종전에는 틀린 것을 확인한 뒤에 셌다 — 동시에 보낸 시도는 잠기기 전에 모두 검증됐다(15분에 5번이라던 것이 연결 풀의 크기만큼).
     * 먼저 세면 한도를 넘긴 시도는 검증하지 않는다.
     *
     * @return 센 뒤의 수. 지금 쓸 수 없는 계정(잠김 · 꺼짐 · 없음)이면 0
     */
    int reserveAttempt(String accountId, Instant now);

    /** 맞은 시도였다 — 올린 것 하나를 되돌린다. 0 으로 지우지 않는다(다른 걸음의 실패가 남아 있어야 한다 — 지우는 것은 로그인이 끝났을 때다). */
    void releaseAttempt(String accountId, Instant now);

    /** 실패 수가 규칙에 닿았으면 잠근다. @return 이 호출이 잠갔는가 */
    boolean lockIfReached(String accountId, int attempts, Lockout lockout, Instant now);

    /** 잠금 시한이 지난 계정을 다시 쓰게 한다(실패 수도 지운다). 시한이 남았거나 잠기지 않았으면 아무것도 하지 않는다. */
    void releaseExpiredLock(String accountId, Instant now);

    /**
     * 로그인이 끝났다 — 실패 수를 지우고 마지막 로그인을 적는다.
     *
     * @param credentialVersion 이 로그인이 비밀번호 걸음에서 본 자격 증명의 판(이 로그인이 바꿨으면 바꾼 뒤의 판)
     * @return 적었으면 true. 그사이 계정이 쓸 수 없게 됐거나(비활성 · 잠금) 자격 증명이 바뀌었으면 false
     */
    boolean recordSuccess(String accountId, String ip, Instant now, int credentialVersion);

    /**
     * 자격 증명의 판을 올린다 — 비밀번호나 2단계를 바꾸는 쪽이 부른다. 같은 트랜잭션에서 그 행을 쥔다(동시에 바꾸려는 쪽은 기다렸다가 진다).
     *
     * @param expected 이 판일 때만 올린다(로그인 길 — 세워 둔 사이에 바뀌었으면 지지 않는다). null 이면 무조건(관리자가 다시 낼 때)
     * @return 올린 뒤의 판. 올리지 못했으면 null
     */
    Integer bumpCredentialVersion(String accountId, Integer expected, Instant now);

    /**
     * TOTP 를 등록한다 — 판이 그대로이고, 아직 등록이 없고, 관리자가 연 등록 기간 안일 때만. 등록하면 기간을 닫고 판을 올린다.
     *
     * @return 등록한 뒤의 판. 등록하지 못했으면 null
     */
    Integer enrollTotp(String accountId, String sealedSecret, int expectedVersion, Instant now);

    /** registry 의 사용자 ID 를 적는다 — 이 계정으로 처음 로그인했을 때. */
    void linkMember(String accountId, String memberId);
}
