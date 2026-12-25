package io.github.hipstermin.idem.hub.localaccount;

import java.time.Instant;
import lombok.Builder;

/**
 * 아이디 · 비밀번호 로그인 한 건의 상태(2.0 PR-2.0-2f-2) — Redis 에 두고, 브라우저에는 {@code txId} 만 오간다.
 *
 * @param txId                  식별자. 인증 수단의 트랜잭션 ID 이기도 하다
 * @param returnUrl             끝나면 돌아갈 주소(로그인 프런트의 {@code continue})
 * @param secondFactorRequested 서비스가 L2 이상을 청했는가 — 그러면 2단계(TOTP)까지 간다
 * @param bindingHash           이 로그인을 연 브라우저에 심은 쿠키 값의 SHA-256. 화면을 처음 열 때 정해진다 — 다른 브라우저는 이어 가지 못한다
 * @param step                  지금 걸음
 * @param accountId             비밀번호가 맞은 계정. 그 전에는 null
 * @param pendingTotpSecret     등록 중인 TOTP 비밀(봉인). 코드가 맞으면 계정으로 옮긴다
 * @param secondFactorDone      이 로그인에서 2단계를 지났는가 — 인증 수준 L2 의 근거
 * @param proofHash             끝났을 때 브라우저에 준 1회용 값의 SHA-256. 돌아온 요청이 이 값을 대야 인증 결과가 나간다
 * @param credentialVersion     비밀번호 걸음에서 본 계정의 자격 증명 판(2.0 fix-13). 이 로그인이 바꿨으면(비밀번호 바꾸기 · TOTP 등록) 바꾼 뒤의 판.
 *                              뒤 걸음과 끝에서 계정의 지금 판과 대조한다 — 그사이 다시 낸 임시 비밀번호 · 초기화한 2단계 · 주인이 바꾼 비밀번호 뒤에는
 *                              이 로그인이 끝까지 가지 못한다
 * @param expiresAt             이 시각까지만 산다
 */
@Builder(toBuilder = true)
public record LocalLoginTx(String txId, String returnUrl, boolean secondFactorRequested, String bindingHash, Step step, String accountId,
                           String pendingTotpSecret, boolean secondFactorDone, String proofHash, Instant expiresAt, Integer credentialVersion) {

    public enum Step { PASSWORD, CHANGE_PASSWORD, TOTP_ENROLL, TOTP_VERIFY, DONE }
}
