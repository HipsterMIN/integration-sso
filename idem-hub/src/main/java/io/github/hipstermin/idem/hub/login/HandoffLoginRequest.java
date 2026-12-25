package io.github.hipstermin.idem.hub.login;

import java.time.Instant;
import lombok.Builder;

/**
 * 1.1 코어 로그인 프런트 — 브라우저 진입 한 건의 상태 (Redis, 10분).
 *
 * @param requestId    진입 식별자 (쿼리 {@code req})
 * @param agencyCode   대상 Service
 * @param callbackUrl  기관 콜백 (화이트리스트 검증 완료)
 * @param requestedLevel 기관이 요구한 인증수준 (L1~L3)
 * @param providerCode 고른 제공자 — SPI 코드, 또는 {@code broker:<name>}
 * @param txId         SPI initiate 가 준 트랜잭션 id (broker 경로는 null)
 * @param state        기관이 준 불투명 값 — 콜백에 그대로 되돌린다
 * @param correlationId 이 진입의 상관관계 ID
 * @param oidc         2.0: gate(자체 발급 엔진)가 등록한 표준 OIDC 로그인이면 그 조건. Handoff 진입이면 null —
 *                     이 값이 결과를 어디로 어떻게 돌려줄지를 가른다(Handoff 티켓 → 기관 콜백 / 1회용 결과 코드 → gate 콜백)
 * @param bindingHash  2.0 fix-8: 이 요청을 시작한 브라우저의 묶음 값의 해시({@link LoginBrowserBinding}). 뒤 걸음은 그 브라우저에서 온 것만 받는다.
 *                     Handoff 진입은 만들 때, 표준 OIDC 는 gate 가 등록한 뒤 처음 연 브라우저에 묶인다(그 전에는 null)
 * @param consentAskedOf 2.0 fix-8: 동의 화면을 그려 준 세션의 해시. 동의의 답은 그 화면을 본 세션에서 온 것만 받는다 —
 *                     화면에 이르지 않은 요청(재인증이 필요한데 하지 않은 요청)에 답만 보내 결과 전달로 건너뛰지 못한다
 */
@Builder(toBuilder = true)
public record HandoffLoginRequest(
        String requestId,
        String agencyCode,
        String callbackUrl,
        String requestedLevel,
        String providerCode,
        String txId,
        String state,
        String correlationId,
        Instant createdAt,
        Oidc oidc,
        String bindingHash,
        String consentAskedOf) {

    public static final String BROKER_PREFIX = "broker:";

    /**
     * 표준 OIDC 로그인의 조건(2.0 PR-2.0-2d-2). 이때 {@code callbackUrl} 은 gate 의 콜백이고(hub 설정에서 온다), {@code state} 는 쓰지 않는다.
     *
     * @param tx            gate 가 준 왕복 식별자 — 결과와 함께 gate 콜백으로 그대로 돌려준다
     * @param promptNone    {@code prompt=none} — 화면을 보이지 않는다. 화면이 필요하면 오류로 답한다
     * @param authNotBefore 이 시각보다 앞서 인증한 세션으로는 답하지 않는다({@code prompt=login} · {@code max_age}). 조건이 없으면 null
     */
    public record Oidc(String tx, boolean promptNone, Instant authNotBefore) {
    }

    /** 표준 OIDC 로그인인가(gate 가 등록한 요청). 이름이 {@code isOidc} 가 아닌 것은 직렬화에서 구성요소 {@code oidc} 와 부딪히지 않기 위해서다. */
    public boolean usesOidc() {
        return oidc != null;
    }

    public boolean isBrokerProvider() {
        return providerCode != null && providerCode.startsWith(BROKER_PREFIX);
    }

    public String brokerName() {
        return isBrokerProvider() ? providerCode.substring(BROKER_PREFIX.length()) : null;
    }
}
