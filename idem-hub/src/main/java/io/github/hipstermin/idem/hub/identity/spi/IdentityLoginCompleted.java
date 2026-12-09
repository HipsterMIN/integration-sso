package io.github.hipstermin.idem.hub.identity.spi;

/**
 * 인증 수단으로 한 로그인이 registry 등록까지 끝났다(2.0 PR-2.0-2f-2) — {@link IdentityLoginService#complete} 가 낸다.
 * 인증 수단 쪽이 registry 의 사용자 ID 를 알아야 할 때 듣는다(이용자 계정: 계정을 끌 때 그 사람의 세션을 끝낸다).
 *
 * @param providerCode 인증 수단의 코드
 * @param subjectKey   그 수단이 준 동일인 판정 키
 * @param qimUserId    registry 의 사용자 ID
 */
public record IdentityLoginCompleted(String providerCode, String subjectKey, String qimUserId) {
}
