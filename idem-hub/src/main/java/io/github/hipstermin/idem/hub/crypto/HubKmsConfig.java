package io.github.hipstermin.idem.hub.crypto;

import io.github.hipstermin.idem.common.crypto.kms.KmsClientConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/** hub 는 KMS 를 쓴다(Handoff 키 재료·웹훅 서명 비밀의 봉인) — 클라이언트는 idem-common 에 있다(2.0 PR-2.0-2c-1). */
@Configuration(proxyBeanMethods = false)
@Import(KmsClientConfiguration.class)
public class HubKmsConfig {
}
