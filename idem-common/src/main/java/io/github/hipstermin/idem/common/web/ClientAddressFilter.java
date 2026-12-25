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
    private final boolean hintWhenMissing;
    private final AtomicBoolean hinted = new AtomicBoolean();
    private final AtomicBoolean missingHinted = new AtomicBoolean();

    /** @param trustedProxies 앞단 프록시의 겹 수({@code idem.trusted-proxies}). 0 이면 소켓의 주소를 쓴다 */
    public ClientAddressFilter(int trustedProxies) {
        this(trustedProxies, false);
    }

    /**
     * @param hintWhenForwarded 겹 수가 0 인데 {@code X-Forwarded-For} 가 달린 요청이 오면 한 번 알린다 — 프록시 뒤에 두고 겹 수를 맞추지 않은
     *                          것일 수 있다(그때는 모든 요청이 프록시의 주소로 세어진다). 웹 서버가 전달 헤더를 처리하는 구성에서는 끈다
     */
    public ClientAddressFilter(int trustedProxies, boolean hintWhenForwarded) {
        this(trustedProxies, hintWhenForwarded, false);
    }

    /**
     * @param hintWhenMissing 겹 수를 적었는데 {@code X-Forwarded-For} 가 없는 요청이 공개 경로로 오면 한 번 알린다(2.0 fix-15) — 프록시가 헤더를
     *                        붙이지 않는 것일 수 있다. 그런 프록시는 요청이 적어 보낸 헤더를 그대로 넘기므로 겹 수로 고른 값이 요청이 지어낸 값이
     *                        된다. 바깥 요청을 받는 앱(hub · gate)에서만 켠다 — 안쪽 앱은 헤더 없는 요청이 정상이다
     */
    public ClientAddressFilter(int trustedProxies, boolean hintWhenForwarded, boolean hintWhenMissing) {
        this.trustedProxies = Math.max(0, trustedProxies);
        this.hintWhenForwarded = hintWhenForwarded && this.trustedProxies == 0;
        this.hintWhenMissing = hintWhenMissing && this.trustedProxies > 0;
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain) throws IOException, ServletException {
        if (request instanceof HttpServletRequest http && http.getAttribute(ClientAddress.ATTRIBUTE) == null) {
            http.setAttribute(ClientAddress.ATTRIBUTE, ClientAddress.of(http, trustedProxies));
            if (hintWhenMissing && http.getHeader(ClientAddress.FORWARDED_FOR) == null && !loopback(http.getRemoteAddr())
                    && !internal(http.getRequestURI()) && missingHinted.compareAndSet(false, true)) {
                // 제 컨테이너의 헬스체크(루프백)와 다른 앱이 부르는 내부 경로는 세지 않는다 — 거기는 헤더가 없는 것이 정상이다
                log.warn("요청 주소: IDEM_TRUSTED_PROXIES={} 인데 X-Forwarded-For 가 없는 요청이 왔다(소켓의 주소 {}). 앞단 프록시가 이 헤더에 "
                        + "요청을 보낸 쪽의 주소를 붙이는지 확인한다(nginx: proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for) — 붙이지 않는 "
                        + "프록시는 요청이 적어 보낸 값을 그대로 넘겨, 요청이 주소를 지어낼 수 있다. 프록시를 거치지 않은 요청(같은 호스트의 점검)이라면 "
                        + "넘겨도 된다. 이 경고는 한 번만 남긴다", trustedProxies, http.getRemoteAddr());
            }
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

    boolean missingHinted() {
        return missingHinted.get();
    }

    /** 다른 앱이 부르는 경로 · 관리 엔드포인트 — 프록시를 거치지 않는다. */
    private static boolean internal(String uri) {
        return uri == null || uri.startsWith("/api/internal/") || uri.startsWith("/api/v1/internal/") || uri.startsWith("/actuator");
    }

    private static boolean loopback(String address) {
        return address == null || address.startsWith("127.") || address.equals("::1") || address.equals("0:0:0:0:0:0:0:1");
    }
}
