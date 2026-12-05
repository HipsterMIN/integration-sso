package io.github.hipstermin.idem.gate.issuer;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code idem.gate.issuer.*} — 자체 발급 엔진(ADR-016, {@code docs/oidc-issuer-design.md}).
 *
 * @param enabled 발급 엔진을 켠다. 기본은 끔 — 설치본이 새 issuer 로 넘어가는 PR(2g)에서 켠다
 * @param issuer  issuer 식별자 = gate 의 공개 주소(경로 없이)
 */
@ConfigurationProperties(prefix = "idem.gate.issuer")
public record IssuerProperties(@DefaultValue("false") boolean enabled, String issuer, @DefaultValue Keys keys,
                               @DefaultValue Authorizations authorizations, @DefaultValue Hub hub) {

    /**
     * 서명 키의 회전.
     *
     * @param rotation 서명 키를 쓰는 기간. 지나면 다음 키를 예고한다
     * @param announce 예고 기간 — 새 키를 JWKS 에 올려 두기만 하는 시간. RP 가 JWKS 를 다시 받아 갈 틈이다
     * @param retire   물린 키를 JWKS 에 남겨 두는 시간. 가장 오래 사는 토큰(ID 토큰 30분)보다 길어야 한다
     * @param refresh  표를 다시 읽고 회전을 살피는 주기 — 다른 인스턴스가 한 회전을 이만큼 늦게 본다
     */
    public record Keys(@DefaultValue("90d") Duration rotation, @DefaultValue("24h") Duration announce,
                       @DefaultValue("24h") Duration retire, @DefaultValue("60s") Duration refresh) {
    }

    /**
     * 인가 상태의 저장소.
     *
     * @param cleanupInterval 만료된 인가 상태를 지우는 주기
     */
    public record Authorizations(@DefaultValue("5m") Duration cleanupInterval) {
    }

    /**
     * hub 연결.
     *
     * @param clientCacheTtl client(서비스 프로파일)를 기억해 두는 시간. 0 이면 요청마다 묻는다. 길게 두지 않는다 —
     *                       secret 을 회전한 뒤 이 시간만큼은 옛 해시로 대조한다
     */
    public record Hub(@DefaultValue("5s") Duration clientCacheTtl) {
    }
}
