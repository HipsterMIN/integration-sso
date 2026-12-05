package io.github.hipstermin.idem.hub.fe.session;

import java.time.Instant;
import lombok.Builder;
import lombok.Getter;

/**
 * Onepass FE 세션 객체 (IdO 관리)
 * 설계서 §12.5 참조
 *
 * <p>onepass-fe 가 순수 React SPA 로 전환됨에 따라
 * FE 세션 생명주기를 IdO(정책 오케스트레이터)가 담당.
 *
 * <p>Redis 저장 구조:
 * <ul>
 *   <li>key  : fe:session:{feSessionId}</li>
 *   <li>TTL  : sliding 30min / absolute 8h</li>
 * </ul>
 */
@Getter
@Builder(toBuilder = true)
public class FeSession {

    /** 외부 채널 세션 ID (충분 엔트로피 ≥128bit, SecureRandom) */
    private final String feSessionId;

    /** Q-IM 사용자 ID (인증 완료 후 설정) */
    private final String qimUserId;

    /** 최종 인증 결과 ID */
    private final String authResultId;

    /** 인증 수준 (L1 / L2 / L3) */
    private final String authLevel;

    /** 세션 생성 시각 */
    private final Instant createdAt;

    /** 마지막 활동 시각 (sliding TTL 기준) */
    private final Instant lastActivityAt;

    /** 절대 만료 시각 (설계서 §12.4 — 기본 8h) */
    private final Instant absoluteExpiresAt;

    /** 딥링크 진입 시 복귀할 returnUrl (화이트리스트 검증 완료) */
    private final String returnUrl;

    /** S6 PR-2: 이 FE 세션을 만든 Keycloak 로그인의 sub(사용자 UUID)·sid(세션 ID). SLO 가 정확히 그 세션만 끊고,
     *  Back-Channel Logout 이 sid 로 이 세션을 찾는다. 본인확인 SPI 경로 등 Keycloak 을 거치지 않으면 null. */
    private final String idpSub;
    private final String idpSid;

    /**
     * 2.0 (PR-2.0-2d-2): 이 세션의 식별자 — 자체 발급 엔진(gate)이 토큰의 {@code sid} 로 싣고, 로그아웃 통지가 이 값으로 세션을 가리킨다.
     * 쿠키 값({@link #feSessionId})이 아니다 — 토큰에 실려 나가는 값으로는 세션을 쓸 수 없어야 한다.
     */
    private final String sid;

    /** 2.0: 이 세션을 만든(마지막으로 다시 인증한) 인증 수단의 코드 — 토큰의 {@code amr}. 인증 수단을 모르는 길로 만든 세션은 null */
    private final String providerCode;

    /** 2.0: 마지막으로 실제 인증한 시각 — 토큰의 {@code auth_time}. 세션을 이어 쓰는 동안에는 바뀌지 않고, 다시 인증하면 바뀐다 */
    private final Instant authTime;

    /**
     * Advisory 플래그: 다음 요청 시 로그아웃 안내 여부
     * SessionAdvisoryEvent.TYPE_SESSION_LOGOUT_HINT 수신 시 true
     */
    private boolean advisoryFlag;

    /** 절대 만료 여부 */
    public boolean isAbsoluteExpired() {
        return Instant.now().isAfter(absoluteExpiresAt);
    }

    /** Advisory 플래그 설정 (immutable 대신 단일 변경 허용) */
    public FeSession withAdvisoryFlag(boolean flag) {
        return toBuilder().advisoryFlag(flag).build();
    }
}
