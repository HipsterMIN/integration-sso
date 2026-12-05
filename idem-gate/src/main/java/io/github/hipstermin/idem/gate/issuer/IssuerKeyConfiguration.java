package io.github.hipstermin.idem.gate.issuer;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import io.github.hipstermin.idem.common.crypto.kms.KmsClient;
import io.github.hipstermin.idem.common.crypto.kms.KmsClientConfiguration;
import io.github.hipstermin.idem.gate.issuer.key.IdemJwtEncoder;
import io.github.hipstermin.idem.gate.issuer.key.SigningKeyRegistry;
import io.github.hipstermin.idem.gate.issuer.key.SigningKeyStore;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 발급 엔진의 서명 키 — {@code idem.gate.issuer.enabled=true} 일 때만 뜬다(2.0 PR-2.0-2c-2. 기본은 끔).
 *
 * <p>KMS 클라이언트도 이때만 들인다: 꺼져 있는 동안 gate 는 KMS 설정({@code idem.kms.*})을 요구하지 않는다.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "idem.gate.issuer.enabled", havingValue = "true")
@EnableConfigurationProperties(IssuerProperties.class)
@Import(KmsClientConfiguration.class)
public class IssuerKeyConfiguration {

    @Bean
    SigningKeyStore signingKeyStore(JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
        return new SigningKeyStore(jdbc, new TransactionTemplate(transactionManager));
    }

    @Bean(initMethod = "start")
    SigningKeyRegistry signingKeyRegistry(SigningKeyStore store, ObjectProvider<KmsClient> kms, IssuerProperties props) {
        KmsClient client = kms.getIfAvailable();
        if (client == null) {
            // 서명 키를 봉인할 곳 없이는 뜨지 않는다 — "빈이 없다" 는 스프링의 말 대신 무엇을 넣어야 하는지 말한다
            throw new IllegalStateException("발급 엔진(idem.gate.issuer.enabled=true)에는 KMS 가 필요하다 — IDEM_GATE_KMS_ENABLED=true 와 "
                    + "IDEM_GATE_KMS_PROVIDER(local|vault|nhn)를 주고, local 이면 IDEM_GATE_KMS_MASTER_KEY(base64 32바이트)를 준다. "
                    + "운영 프로파일에서는 KMS 를 끌 수 없다");
        }
        return new SigningKeyRegistry(store, client, CryptoProviders.current(), props.keys(), Clock.systemUTC());
    }

    @Bean
    JwtEncoder issuerJwtEncoder(SigningKeyRegistry keys) {
        return new IdemJwtEncoder(keys);
    }

    /** JWKS — 표에 있는 키의 공개키만. 요청마다 레지스트리의 지금 목록에서 고른다(회전이 재기동 없이 보인다). */
    @Bean
    JWKSource<SecurityContext> issuerJwkSource(SigningKeyRegistry keys) {
        return (selector, context) -> selector.select(new JWKSet(keys.publicJwks()));
    }

    @Bean
    SigningKeyRotation signingKeyRotation(SigningKeyRegistry keys) {
        return new SigningKeyRotation(keys);
    }

    /** 회전 주기 — {@code idem.gate.issuer.keys.refresh}. */
    public static class SigningKeyRotation {

        private final SigningKeyRegistry keys;

        SigningKeyRotation(SigningKeyRegistry keys) { this.keys = keys; }

        @Scheduled(fixedDelayString = "${idem.gate.issuer.keys.refresh:60s}", initialDelayString = "${idem.gate.issuer.keys.refresh:60s}")
        public void tick() {
            keys.tick();
        }
    }
}
