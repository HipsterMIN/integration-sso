package io.github.hipstermin.idem.gate.issuer;

import io.github.hipstermin.idem.common.web.PublicUrl;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code idem.gate.issuer.*} — 자체 발급 엔진(ADR-016, {@code docs/oidc-issuer-design.md}).
 *
 * @param enabled 발급 엔진을 켠다. 기본은 끔 — 설치본이 새 issuer 로 넘어가는 PR(2g)에서 켠다
 * @param issuer  issuer 식별자 = gate 의 공개 주소(경로 없이). 끝의 {@code /} 는 뗀다 — 아래
 */
@ConfigurationProperties(prefix = "idem.gate.issuer")
public record IssuerProperties(@DefaultValue("false") boolean enabled, String issuer, @DefaultValue Keys keys,
                               @DefaultValue Authorizations authorizations, @DefaultValue Hub hub,
                               @DefaultValue BackchannelLogout backchannelLogout, @DefaultValue Audit audit) {

    /**
     * issuer 끝의 {@code /} 를 뗀다(2.0 fix-15 — 4차 적대적 점검). issuer 는 글자 그대로 견주는 값이다: 설치 입력값
     * ({@code IDEM_PUBLIC_URL_GATE})에 {@code https://sso.example.org/} 로 적으면 gate 는 그대로 토큰의 {@code iss} 와 Discovery 에 싣고
     * (엔드포인트는 {@code …org//oauth2/authorize} 가 된다), hub 는 끝의 {@code /} 를 떼고 기관에 알려 준다 — 기관이 받은 issuer 와 토큰의
     * {@code iss} 가 달라 RP 가 토큰을 받지 않는다. 두 쪽이 같은 꼴({@link PublicUrl#base})을 쓴다.
     */
    public IssuerProperties {
        issuer = PublicUrl.base(issuer);
    }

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

    /**
     * Back-Channel Logout 송신(2e-2). 주기({@code interval} 5초)와 정리 주기({@code cleanup-interval} 1시간)는 스케줄 표기에서 바로 읽는다.
     *
     * @param tokenTtl          로그아웃 토큰의 수명. 보낼 때마다 새로 만들므로 짧게 둔다
     * @param connectTimeout    RP 에 연결하는 제한 시간
     * @param readTimeout       RP 의 답을 기다리는 제한 시간
     * @param giveUpAfter       줄이 생긴 지 이만큼 지나도록 못 보냈으면 포기한다
     * @param retention         끝난 줄(보냈거나 포기한 줄)을 남겨 두는 시간 — 그동안 같은 세션 종료가 다시 와도 또 보내지 않는다
     * @param allowPrivateHosts 사설망 주소로 풀리는 RP 에도 보낸다. 기관의 RP 가 내부망에 있는 설치본만 켠다. 루프백은 열리지 않는다
     * @param batchSize         한 차례에 다루는 줄의 상한(보내 보지 않고 미룬 줄은 세지 않는다)
     * @param allowLoopback     루프백으로 풀리는 RP 에도 보낸다 — <b>개발 · 테스트 전용</b>(RP 를 같은 기계에 띄울 때). 운영에서는 켜지 않는다:
     *                          gate 자신과 같은 파드의 사이드카가 루프백에 있다(2.0 fix-11)
     */
    public record BackchannelLogout(@DefaultValue("2m") Duration tokenTtl, @DefaultValue("3s") Duration connectTimeout,
                                    @DefaultValue("5s") Duration readTimeout, @DefaultValue("24h") Duration giveUpAfter,
                                    @DefaultValue("7d") Duration retention, @DefaultValue("false") boolean allowPrivateHosts,
                                    @DefaultValue("50") int batchSize, @DefaultValue("false") boolean allowLoopback) {
    }

    /**
     * 사건을 hub 의 감사로 넘기기(2e-4a). 주기({@code interval} 5초)는 스케줄 표기에서 바로 읽는다.
     *
     * @param batchSize  한 번에 hub 로 보내는 사건의 상한(hub 는 한 요청에 200개까지 받는다)
     * @param alarmAfter 가장 오래된 사건이 이만큼 지나도록 hub 로 가지 못했으면 ERROR 로 알린다
     */
    public record Audit(@DefaultValue("100") int batchSize, @DefaultValue("15m") Duration alarmAfter) {
    }
}
