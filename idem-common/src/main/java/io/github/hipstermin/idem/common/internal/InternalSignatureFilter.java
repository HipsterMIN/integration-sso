package io.github.hipstermin.idem.common.internal;

import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 내부 API 의 문 — 내부 서명({@link InternalSignature})을 확인한 요청만 들인다(2.0 fix-12, 4차 적대적 점검 M5).
 *
 * <p>종전에는 컨트롤러마다 서명을 봤다. 그때는 본문이 이미 읽혀 객체가 된 뒤였다(크기 상한도 없었다). 이제 필터가 컨트롤러 앞에서 본다.
 * <ol>
 *   <li>헤더의 꼴과 시각(±{@code skew})을 본다 — 여기서 떨어지는 요청은 본문을 읽지 않는다.</li>
 *   <li>본문을 상한({@code maxBody})까지만 읽는다. 넘으면 413.</li>
 *   <li>서명을 다시 계산해 견준다(상수 시간).</li>
 *   <li>1회용 값을 적는다 — 이미 본 값이면 거절한다. 저장소에 닿지 않으면 받지 않는다(503).</li>
 * </ol>
 * 통과한 요청에는 표시({@link #VERIFIED_ATTRIBUTE})를 남긴다. <b>컨트롤러는 그 표시를 다시 본다</b>({@link #verified}) — 필터의 경로 맞춤과
 * 컨트롤러의 경로 맞춤이 어긋나는 요청(경로 매개변수 · 인코딩)이 필터를 비켜 가도 컨트롤러가 받지 않는다.
 *
 * <p>거절의 답은 전부 같다(401, 본문 없음) — 무엇이 틀렸는지는 로그에만 적는다.
 */
public class InternalSignatureFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(InternalSignatureFilter.class);

    /** 서명을 확인한 요청에 남기는 표시 — 값은 보낸 쪽의 이름이다. */
    public static final String VERIFIED_ATTRIBUTE = InternalSignatureFilter.class.getName() + ".caller";
    /** 내부 API 의 본문 상한 — 가장 큰 것은 감사 사건의 묶음(200건)이다. */
    public static final int DEFAULT_MAX_BODY = 1024 * 1024;
    private static final int MIN_SECRET_LENGTH = 32;

    private final String self;
    private final Set<String> callers;
    private final byte[] secret;
    private final Duration skew;
    private final InternalNonceStore nonces;
    private final Clock clock;
    private final int maxBody;

    /**
     * @param self    이 모듈의 이름 — 서명의 "받는 쪽" 이 이것이어야 한다
     * @param callers 받아들이는 보낸 쪽의 이름
     * @param secret  공유 비밀. 비어 있으면 모든 요청을 거절한다
     * @param skew    시각이 어긋나도 받는 폭(양쪽)
     */
    public InternalSignatureFilter(String self, Set<String> callers, String secret, Duration skew, InternalNonceStore nonces, Clock clock, int maxBody) {
        this.self = self;
        this.callers = Set.copyOf(callers);
        this.secret = secret == null ? new byte[0] : secret.getBytes(StandardCharsets.UTF_8);
        this.skew = skew;
        this.nonces = nonces;
        this.clock = clock;
        this.maxBody = maxBody;
        if (this.secret.length == 0) {
            log.error("[internal-sig] 내부 서명의 비밀(IDEM_HUB_INTERNAL_SIG_SECRET)이 비어 있다 — {} 의 내부 API 는 모든 요청을 거절한다", self);
        } else if (this.secret.length < MIN_SECRET_LENGTH) {
            log.warn("[internal-sig] 내부 서명의 비밀이 짧다({}자) — {}자 이상의 무작위 값을 쓴다", this.secret.length, MIN_SECRET_LENGTH);
        }
    }

    /** 이 요청은 필터가 서명을 확인한 요청인가 — 내부 API 의 컨트롤러가 첫 줄에서 본다. */
    public static boolean verified(HttpServletRequest request) {
        return request.getAttribute(VERIFIED_ATTRIBUTE) instanceof String;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        request.removeAttribute(VERIFIED_ATTRIBUTE);
        String caller = request.getHeader(InternalSignature.HEADER_CALLER);
        String sig = request.getHeader(InternalSignature.HEADER_SIG);
        String nonce = request.getHeader(InternalSignature.HEADER_NONCE);
        long ts = InternalSignature.parseTs(request.getHeader(InternalSignature.HEADER_TS));
        if (secret.length == 0) {
            refuse(request, response, "비밀이 설정되지 않았다");
            return;
        }
        if (!InternalSignature.wellFormedSig(sig) || !InternalSignature.wellFormedNonce(nonce) || ts < 0 || caller == null || !callers.contains(caller)) {
            refuse(request, response, "헤더가 없거나 꼴이 다르다");
            return;
        }
        long now = clock.instant().getEpochSecond();
        if (Math.abs(now - ts) > skew.toSeconds()) {
            refuse(request, response, "시각이 " + (now - ts) + "초 어긋난다");
            return;
        }
        if (request.getContentLengthLong() > maxBody) {
            tooLarge(request, response);
            return;
        }
        byte[] body = request.getInputStream().readNBytes(maxBody + 1);
        if (body.length > maxBody) {
            tooLarge(request, response);
            return;
        }
        String query = request.getQueryString();
        String pathAndQuery = request.getRequestURI() + (query == null ? "" : "?" + query);
        String expected = InternalSignature.compute(secret, caller, self, request.getMethod(), pathAndQuery, ts, nonce, body);
        if (!CryptoProviders.current().constantTimeEquals(expected, sig)) {
            refuse(request, response, "서명이 맞지 않는다");
            return;
        }
        boolean first;
        try {
            // 서명이 통하는 시간(앞뒤 skew)보다 조금 더 기억한다
            first = nonces.firstUse(self, nonce, skew.multipliedBy(2).plusSeconds(10));
        } catch (RuntimeException e) {
            log.error("[internal-sig] 1회용 값의 저장소에 닿지 않는다 — 요청을 받지 않는다: {} {} ({})", request.getMethod(), request.getRequestURI(),
                    e.getClass().getSimpleName());
            response.setHeader("Cache-Control", "no-store");
            response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            return;
        }
        if (!first) {
            refuse(request, response, "이미 받은 요청이다(1회용 값의 재사용)");
            return;
        }
        request.setAttribute(VERIFIED_ATTRIBUTE, caller);
        response.setHeader(InternalSignature.HEADER_RESPONDER, self);
        chain.doFilter(new ReadBody(request, body), response);
    }

    private void refuse(HttpServletRequest request, HttpServletResponse response, String why) {
        // 헤더의 값은 찍지 않는다 — 보낸 쪽이 정한 글자다. 경로는 서블릿이 본 것이다
        log.warn("[internal-sig] 내부 API 요청을 거절했다 — {}: {} {}", why, request.getMethod(), request.getRequestURI());
        response.setHeader("Cache-Control", "no-store");
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
    }

    private void tooLarge(HttpServletRequest request, HttpServletResponse response) {
        log.warn("[internal-sig] 내부 API 요청의 본문이 상한({}바이트)을 넘는다: {} {}", maxBody, request.getMethod(), request.getRequestURI());
        response.setHeader("Cache-Control", "no-store");
        response.setStatus(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE);
    }

    /** 이미 읽은 본문을 컨트롤러가 다시 읽게 한다. */
    private static final class ReadBody extends HttpServletRequestWrapper {
        private final byte[] body;

        ReadBody(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream in = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public int read() {
                    return in.read();
                }

                @Override
                public int read(byte[] b, int off, int len) {
                    return in.read(b, off, len);
                }

                @Override
                public boolean isFinished() {
                    return in.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException("내부 API 는 비동기로 읽지 않는다");
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }

        @Override
        public int getContentLength() {
            return body.length;
        }

        @Override
        public long getContentLengthLong() {
            return body.length;
        }
    }
}
