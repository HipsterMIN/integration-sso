package io.github.hipstermin.idem.common.web;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 요청을 보낸 쪽의 주소를 요청마다 한 번 정해 둔다(2.0 PR-2.0-2e-4b). 요청 한도 · 감사 · 로그가 모두 {@link ClientAddress#of}
 * 로 같은 값을 읽는다. 다른 필터보다 먼저 돈다.
 */
public class ClientAddressFilter implements Filter {

    private static final Logger log = LoggerFactory.getLogger(ClientAddressFilter.class);

    private final int trustedProxies;
    private final boolean hintWhenForwarded;
    private final AtomicBoolean hinted = new AtomicBoolean();

    /** @param trustedProxies 앞단 프록시의 겹 수({@code idem.trusted-proxies}). 0 이면 소켓의 주소를 쓴다 */
    public ClientAddressFilter(int trustedProxies) {
        this(trustedProxies, false);
    }

    /**
     * @param hintWhenForwarded 겹 수가 0 인데 {@code X-Forwarded-For} 가 달린 요청이 오면 한 번 알린다 — 프록시 뒤에 두고 겹 수를 맞추지 않은
     *                          것일 수 있다(그때는 모든 요청이 프록시의 주소로 세어진다). 웹 서버가 전달 헤더를 처리하는 구성에서는 끈다
     */
    public ClientAddressFilter(int trustedProxies, boolean hintWhenForwarded) {
        this.trustedProxies = Math.max(0, trustedProxies);
        this.hintWhenForwarded = hintWhenForwarded && this.trustedProxies == 0;
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain) throws IOException, ServletException {
        if (request instanceof HttpServletRequest http && http.getAttribute(ClientAddress.ATTRIBUTE) == null) {
            http.setAttribute(ClientAddress.ATTRIBUTE, ClientAddress.of(http, trustedProxies));
            if (hintWhenForwarded && http.getHeader(ClientAddress.FORWARDED_FOR) != null && hinted.compareAndSet(false, true)) {
                log.warn("요청 주소: X-Forwarded-For 가 달린 요청이 왔는데 소켓의 주소를 쓰고 있다(IDEM_TRUSTED_PROXIES=0). 앞단에 프록시를 두었다면 "
                        + "그 겹 수로 맞춘다 — 지금은 모든 요청이 프록시의 주소로 세어져 주소당 요청 한도가 전체의 한도가 된다. "
                        + "프록시가 없다면 넘겨도 된다(요청이 스스로 붙인 헤더다). 이 경고는 한 번만 남긴다");
            }
        }
        chain.doFilter(request, response);
    }

    public int trustedProxies() {
        return trustedProxies;
    }

    boolean hinted() {
        return hinted.get();
    }
}
