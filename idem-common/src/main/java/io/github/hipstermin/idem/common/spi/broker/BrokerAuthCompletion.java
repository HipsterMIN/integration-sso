package io.github.hipstermin.idem.common.spi.broker;

/**
 * 직접 브로커 인증 완료 포트 — 플러그인이 벤더 인증 결과(식별자·인증 수준)를 확정하면 코어가 뒷일을 맡는다.
 *
 * <p>코어({@code idem-hub})가 구현하고 플러그인이 호출한다. 코어는 AuthResult 저장·감사·이벤트 발행·FE 세션 발급을 하고,
 * 플러그인은 벤더 프로토콜(복호화·서명 검증)만 책임진다. 플러그인은 코어 서비스 클래스를 직접 참조하지 않는다.
 */
public interface BrokerAuthCompletion {

    /**
     * 벤더 인증 결과를 코어 인증 결과로 확정한다.
     *
     * @throws RuntimeException 코어 처리 실패(저장·이벤트) — 플러그인은 그대로 실패 응답으로 바꾼다
     */
    Result complete(Command command);

    /**
     * 인증을 끝내지 못한 브라우저를 보낼 곳 — 코어의 안내 화면(2.0 fix-16). 플러그인이 제 경로로 보내지 않는다:
     * 종전의 {@code /error?code=…&detail=…} 는 설치본에 없는 화면이었고, 주소에 예외의 글이 실렸다.
     *
     * @param code          화면에 보일 코드(영문자 · 숫자 · {@code _.-}). 꼴이 다르면 코어가 일반 코드로 바꾼다
     * @param correlationId 흐름 추적 ID
     */
    String failureUrl(String code, String correlationId);

    /**
     * @param correlationId  흐름 추적 ID
     * @param providerCode   정규화된 provider 코드 (예: {@code MOBILE_ID})
     * @param providerTxId   벤더 거래 ID
     * @param rawIdentifier  벤더가 준 원문 식별자(CI 등). 코어가 해시해 저장하며 평문은 남기지 않는다
     * @param authLevel      정규화된 인증 수준 (L1/L2/L3)
     * @param returnUrl      요청이 준 귀환 주소(null 허용). 그대로 쓰지 않는다 — 코어가 받는 주소인지 보고 {@link Result#returnTo()} 를 정한다
     */
    record Command(String correlationId,
                   String providerCode,
                   String providerTxId,
                   String rawIdentifier,
                   String authLevel,
                   String returnUrl) {
    }

    /**
     * @param authResultId 코어가 저장한 AuthResult ID
     * @param feSessionId  발급된 FE 세션 ID (D2: 세션 발급에 실패하면 임시 ID 대신 예외 — 코어가 503 으로 거부한다)
     * @param returnTo      브라우저를 보낼 곳(2.0 fix-16) — 요청의 귀환 주소가 코어의 로그인 프런트면 그 주소, 아니면 코어의 안내 화면.
     *                      null 이 아니다. 플러그인은 요청이 준 주소가 아니라 이 값으로 보낸다(인증 뒤의 오픈 리다이렉트를 막는다)
     * @param sessionCookie FE 세션의 {@code Set-Cookie} 헤더 값(2.0 fix-16) — 이름과 속성은 코어가 정한다. 플러그인이 쿠키를 짓지 않는다
     */
    record Result(String authResultId, String feSessionId, String returnTo, String sessionCookie) {
    }
}
