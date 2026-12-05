package io.github.hipstermin.idem.common.crypto.kms;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * KMS 클라이언트 등록 — KMS 를 쓰는 앱이 {@code @Import(KmsClientConfiguration.class)} 로 고른다(자동 구성이 아니다).
 *
 * <p>구현 다섯은 {@code idem.kms.enabled}·{@code idem.kms.provider} 로 하나만 켜진다(각 클래스의 조건). 설정 키는 앱과 무관한
 * {@code idem.kms.*} 이고, 어느 환경변수에서 값을 받을지는 앱의 {@code application.yml} 이 정한다 — hub 는 {@code IDEM_HUB_KMS_*}.
 *
 * <p>2.0 PR-2.0-2c-1: hub 의 {@code hub.crypto.kms} 에서 옮겨 왔다. gate 가 서명 키를 봉인할 때 같은 것을 쓴다
 * ({@code docs/oidc-issuer-design.md} §6.4). 옮기기 전에는 hub 의 컴포넌트 스캔이 등록했다.
 */
@Configuration(proxyBeanMethods = false)
@Import({LocalKmsClient.class, LocalMasterKeyKmsClient.class, NhnKmsClient.class, NoOpKmsClient.class, VaultKmsClient.class})
public class KmsClientConfiguration {
}
