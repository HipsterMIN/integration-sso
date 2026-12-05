package io.github.hipstermin.idem.hub.fe.session;

import java.util.Optional;

/**
 * FE 세션 관리 서비스 인터페이스 (IdO 담당)
 * 설계서 §12.3 / §12.4 / §12.6 참조
 *
 * <p>onepass-fe Spring Boot BFF 제거에 따라
 * FE 세션 책임이 IdO(정책 오케스트레이터)로 이관.
 */
public interface FeSessionService {

    /**
     * FE 세션 생성 (Q-Sign 인증 완료 후 호출)
     *
     * @param qimUserId    Q-IM 사용자 ID
     * @param authResultId 인증 결과 ID
     * @param authLevel    인증 수준 (L1/L2/L3)
     * @param returnUrl    화이트리스트 검증된 복귀 URL
     * @return 생성된 FE 세션 (feSessionId 포함)
     */
    FeSession create(String qimUserId, String authResultId,
                     String authLevel, String returnUrl);

    /** S6 PR-2: Keycloak 로그인에서 만든 세션 — {@code idpSub}/{@code idpSid} 를 같이 저장해 SLO·Back-Channel Logout 이 찾는다. */
    FeSession create(String qimUserId, String authResultId, String authLevel, String returnUrl,
                     String idpSub, String idpSid);

    /**
     * 2.0 (PR-2.0-2d-2): 인증 수단을 함께 남기는 세션 — 로그인 프런트가 쓴다. {@code providerCode} 는 토큰의 {@code amr} 이 되고,
     * 이 세션을 다른 서비스가 이어 쓸 때(SSO)도 "어떤 수단으로 인증했는가" 를 정책이 볼 수 있다.
     */
    FeSession create(String qimUserId, String authResultId, String authLevel, String returnUrl,
                     String idpSub, String idpSid, String providerCode);

    /**
     * 2.0: 같은 사람이 이 세션에서 다시 인증했다 — 인증 시각·수준·수단을 새 것으로 바꾼다. {@code sid} 와 만료는 그대로다
     * (세션은 이어지고, 이미 나간 토큰도 같은 세션의 것이다).
     *
     * @return 바뀐 세션 (세션이 그사이 끝났으면 empty)
     */
    Optional<FeSession> reauthenticated(String feSessionId, String authResultId, String authLevel, String providerCode);

    /** 2.0: {@code sid} 로 세션을 찾는다 — 살아 있는 세션만 */
    Optional<FeSession> findBySid(String sid);

    /**
     * S6 PR-2: IdP(Keycloak) 세션이 끝났다는 통지 — {@code idpSid} 가 있으면 그 세션만, 없으면 {@code idpSub} 의 세션 전부 만료.
     *
     * @return 만료된 FE 세션 수
     */
    int invalidateByIdpSession(String idpSub, String idpSid, String reason);

    /**
     * feSessionId 로 세션 조회
     *
     * @param feSessionId 쿠키에서 읽은 세션 ID
     * @return 유효한 세션 (절대 만료된 경우 empty)
     */
    Optional<FeSession> findById(String feSessionId);

    /**
     * Sliding TTL 갱신
     *
     * @param feSessionId 갱신할 세션 ID
     * @return 갱신된 세션 (lastActivityAt 업데이트)
     */
    FeSession refresh(String feSessionId);

    /**
     * 세션 만료 (외부 채널 로그아웃 요청)
     *
     * @param feSessionId 만료할 세션 ID
     */
    void expire(String feSessionId);

    /**
     * 2.0 (PR-2.0-2e-1): 까닭과 함께 끝낸다. 세션이 있었으면 {@link FeSessionEnded} 가 난다 — 표준 OIDC 로그인이 나간 세션이면
     * 그것을 듣고 gate 에 알린다.
     *
     * @param reason {@link FeSessionEnded} 의 상수
     */
    void expire(String feSessionId, String reason);

    /**
     * 2.0 (PR-2.0-2e-1): 이 세션으로 표준 OIDC 로그인이 나갔다고 적는다 — gate 가 이 세션의 {@code sid} 로 토큰을 냈을 수 있다.
     * 그런 세션이 끝나면 gate 에 알린다. Handoff 로만 쓴 세션은 gate 가 모르므로 알리지 않는다.
     *
     * <p>표시는 세션 값과 따로 둔다 — 세션 값도 유휴 시간도 건드리지 않는다. 없는 세션에는 적지 않는다. 몇 번을 적어도 같다.
     */
    void markOidcLogin(String feSessionId);

    /**
     * returnUrl 화이트리스트 검증 (설계서 §12.6)
     * agency_meta.callback_whitelist 와 idem.hub.fe.allowed-return-urls 에서 확인.
     *
     * @param returnUrl 검증할 URL
     * @return 허용된 URL 이면 true
     */
    boolean isValidReturnUrl(String returnUrl);

    /**
     * D3: 프로파일 세션 정책 적용 — 유휴(sliding)·절대 만료는 현재 값보다 짧을 때만 줄이고,
     * {@code concurrent} 를 넘는 같은 사용자의 오래된 세션은 만료한다(이 세션은 남긴다). null 항목은 건드리지 않는다.
     *
     * @return 적용된 세션 (없으면 empty)
     */
    Optional<FeSession> applySessionPolicy(String feSessionId, Integer idleMinutes, Integer absoluteMinutes, Integer concurrent);

    /**
     * qimUserId 기준 FE 세션 일괄 무효화 (§12.5 MANDATORY 처리)
     * SessionAdvisoryEvent.TYPE_MANDATORY_SECURITY_TERMINATE 수신 시 호출.
     *
     * @param qimUserId 무효화할 사용자 ID
     * @param reason    무효화 사유
     */
    void invalidateByQimUserId(String qimUserId, String reason);

    /**
     * qimUserId 기준 Advisory 플래그 설정 (§12.5 Advisory 처리)
     * 다음 요청 시 로그아웃 안내 표시용.
     *
     * @param qimUserId 플래그 설정할 사용자 ID
     * @param reason    Advisory 사유
     */
    void markAdvisoryFlag(String qimUserId, String reason);
}
