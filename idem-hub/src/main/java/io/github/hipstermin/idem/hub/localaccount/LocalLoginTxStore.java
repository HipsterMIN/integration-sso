package io.github.hipstermin.idem.hub.localaccount;

import java.time.Duration;
import java.util.Optional;

/** 아이디 · 비밀번호 로그인의 상태 저장소(2.0 PR-2.0-2f-2). 운영은 Redis({@link RedisLocalLoginTxStore}) — 인스턴스가 여럿이어도 한 곳에 있다. */
public interface LocalLoginTxStore {

    /** 남은 시간({@link LocalLoginTx#expiresAt()})만큼만 살게 둔다. */
    void save(LocalLoginTx tx);

    Optional<LocalLoginTx> find(String txId);

    /** @return 이 호출이 지웠는가 — 이미 없었으면(다른 요청이 먼저 가져갔다) false */
    boolean delete(String txId);

    /**
     * TOTP 스텝 1회 소비(RFC 6238 §5.2) — 이 계정이 이 스텝의 코드로 이미 지났으면 false.
     *
     * @param ttl 소비 표시를 남겨 두는 시간(창이 지나면 어차피 검증이 안 된다)
     */
    boolean consumeTotpStep(String accountId, long step, Duration ttl);

    /**
     * 이 로그인으로 낸 비밀번호 제출을 하나 센다(2.0 fix-13) — 읽고 더해 쓰지 않고 한 번에 올린다(동시에 보낸 제출이 하나로 세어지지 않는다).
     *
     * @return 이번 것까지의 횟수
     */
    long countSubmission(String txId, Duration ttl);
}
