package io.github.hipstermin.idem.gate.issuer.hub;

import com.github.tomakehurst.wiremock.extension.ResponseTransformerV2;
import com.github.tomakehurst.wiremock.http.HttpHeader;
import com.github.tomakehurst.wiremock.http.Response;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import io.github.hipstermin.idem.common.internal.InternalSignature;

/**
 * hub 노릇을 하는 WireMock 이 답마다 제 이름을 붙이게 한다 — 진짜 hub 는 서명을 확인한 요청의 답에 {@code X-Internal-Responder: idem-hub} 를
 * 붙이고, gate 는 그것이 있는 답만 hub 의 답으로 읽는다(2.0 fix-12).
 *
 * <p>"hub 가 아닌 것이 답했다" 를 흉내 내려면 스텁의 답에 {@link #NOT_HUB} 헤더를 둔다 — 그 답에는 이름을 붙이지 않는다.
 */
public class AnswersAsHub implements ResponseTransformerV2 {

    public static final String NOT_HUB = "X-Test-Not-Hub";

    @Override
    public Response transform(Response response, ServeEvent serveEvent) {
        if (response.getHeaders() != null && response.getHeaders().getHeader(NOT_HUB).isPresent()) return response;
        com.github.tomakehurst.wiremock.http.HttpHeaders headers = response.getHeaders() == null
                ? new com.github.tomakehurst.wiremock.http.HttpHeaders() : response.getHeaders();
        return Response.Builder.like(response).but().headers(headers.plus(new HttpHeader(InternalSignature.HEADER_RESPONDER, InternalSignature.HUB))).build();
    }

    @Override
    public boolean applyGlobally() {
        return true;
    }

    @Override
    public String getName() {
        return "answers-as-hub";
    }
}
