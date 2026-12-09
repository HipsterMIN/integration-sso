package io.github.hipstermin.idem.gate.issuer.limit;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 발급 엔진 엔드포인트의 요청 한도({@code idem.gate.issuer.rate-limit.*}, 2.0 PR-2.0-2e-4b).
 *
 * <p>열쇠는 요청을 보낸 쪽의 주소다. 기본값은 넉넉하다 — 토큰 엔드포인트를 부르는 것은 기관의 서버이고(한 기관이 한 주소),
 * 인가 · 로그아웃 엔드포인트에는 한 기관의 이용자가 같은 주소(NAT)로 몰려온다.
 *
 * @param enabled                            끄면 세지 않는다(감사에 적는 인증 실패의 수도 묶지 않는다)
 * @param perSecond                          한 주소의 초당 요청 수
 * @param perMinute                          한 주소의 분당 요청 수
 * @param auditedClientAuthFailuresPerMinute 한 주소의 client 인증 실패를 분당 몇 건까지 감사에 적는가 — 넘긴 실패에는 답만 하고 적지 않는다.
 *                                           요청을 막지는 않는다. 0 이하면 모두 적는다
 */
@ConfigurationProperties("idem.gate.issuer.rate-limit")
public record IssuerRateLimitProperties(@DefaultValue("true") boolean enabled, @DefaultValue("100") int perSecond,
                                        @DefaultValue("3000") int perMinute, @DefaultValue("30") int auditedClientAuthFailuresPerMinute) {
}
