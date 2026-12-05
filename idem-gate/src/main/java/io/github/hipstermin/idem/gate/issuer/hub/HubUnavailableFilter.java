package io.github.hipstermin.idem.gate.issuer.hub;

import io.github.hipstermin.idem.gate.issuer.token.TemporarilyUnavailable;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 발급 엔드포인트를 처리하다 hub 에 닿지 못한 요청은 <b>503</b> 으로 답한다 — client 를 조회하지 못한 인가 · 토큰 요청이 여기로 온다.
 *
 * <p>잡지 않으면 500 이다. "모르는 client"(400 · 401)로 답하는 것은 틀린 답이다 — client 가 없는 것이 아니라 지금 확인하지 못한 것이다.
 * 발급 체인의 맨 앞에 둔다.
 */
public class HubUnavailableFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(HubUnavailableFilter.class);

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            chain.doFilter(request, response);
        } catch (HubUnavailableException e) {
            unavailable(request, response, e);
        } catch (ServletException e) {
            if (!(e.getCause() instanceof HubUnavailableException cause)) throw e;
            unavailable(request, response, cause);
        }
    }

    private static void unavailable(HttpServletRequest request, HttpServletResponse response, HubUnavailableException e)
            throws IOException, ServletException {
        log.warn("hub 에 닿지 않아 요청을 처리하지 못했다 ({} {}): {}", request.getMethod(), request.getRequestURI(), e.getMessage());
        if (response.isCommitted()) throw new ServletException(e);
        response.resetBuffer();
        TemporarilyUnavailable.write(response);
    }
}
