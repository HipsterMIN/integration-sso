package io.github.hipstermin.idem.hub.handoff.validate;

import io.github.hipstermin.idem.common.error.PlatformErrorCode;
import io.github.hipstermin.idem.common.error.PlatformException;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Callback URL 화이트리스트 검증기
 *
 * <p>검증 전략 (우선순위 순):
 * <ol>
 *   <li>완전 일치 — whitelist에 URL이 그대로 있으면 통과</li>
 *   <li>와일드카드 — {@code *.domain.com}. <b>{@code https} 만</b> 맞는다(2.0 PR-2.0-fix-2): 이 꼴에는 스킴이 없어서, 스킴을 보지 않으면
 *       {@code http://} 로 내려간 콜백과 다른 스킴이 지난다. {@code http} 콜백은 주소를 그대로 적거나 접두사로 적는다</li>
 *   <li>도메인 접두사 — whitelist 항목이 {@code https://domain.com} 형태이면
 *       요청 URL이 해당 도메인으로 시작하면 통과</li>
 * </ol>
 *
 * <p>와일드카드와 접두사는 "그 아래의 어느 주소든" 이다. <b>경로에 점 구간({@code ..} · {@code .})이 있으면 받지 않는다</b>(2.0 PR-2.0-fix-2) —
 * 브라우저가 구간을 접어서, 접두사로 적은 경로 밖으로 나간다. 인코딩된 점({@code %2e})과 역슬래시도 브라우저가 읽는 대로 보고,
 * 경로 매개변수가 붙은 것({@code ..;x})도 받는 서버(서블릿 컨테이너)가 읽는 대로 본다.
 *
 * <p>whitelist 가 null 이거나 비어 있으면 어떤 콜백도 받지 않는다(D2).
 */
@Slf4j
@Component
public class CallbackUrlValidator {

    /**
     * Callback URL 검증
     *
     * @param requestedUrl 요청된 redirect URI (null이면 검증 스킵)
     * @param whitelist    허용 목록 (null/empty 면 거부)
     * @param correlationId 추적 ID
     * @throws PlatformException AGENCY_CALLBACK_BLOCKED
     */
    public void validate(String requestedUrl, List<String> whitelist, String correlationId) {
        if (requestedUrl == null || requestedUrl.isBlank()) return;
        if (whitelist == null || whitelist.isEmpty()) {
            // D2 fail-secure: 화이트리스트가 없으면 어떤 콜백도 허용하지 않는다 (종전 "PoC 하위호환" 스킵은 open redirect 경로)
            log.warn("[CallbackValidator] whitelist 미설정 — 콜백 URL 거부: {}", printable(requestedUrl));
            throw new PlatformException(PlatformErrorCode.AGENCY_CALLBACK_BLOCKED, correlationId,
                    "기관 콜백 URL 화이트리스트가 비어 있어 콜백을 허용하지 않습니다");
        }

        for (String allowed : whitelist) {
            if (matches(requestedUrl, allowed)) {
                log.debug("[CallbackValidator] 허용된 Callback URL: {} (rule={})", printable(requestedUrl), allowed);
                return;
            }
        }

        log.warn("[CallbackValidator] 차단된 Callback URL: {} (whitelist={})", printable(requestedUrl), whitelist);
        throw new PlatformException(PlatformErrorCode.AGENCY_CALLBACK_BLOCKED, correlationId);
    }

    // ── private ──────────────────────────────────────────────────────────────

    private boolean matches(String requested, String allowedPattern) {
        if (allowedPattern == null || allowedPattern.isBlank()) return false;

        // 1. 완전 일치
        if (requested.equals(allowedPattern)) return true;

        // 2. 와일드카드 패턴 (*.domain.com) — https 만
        if (allowedPattern.startsWith("*.")) {
            String suffix = allowedPattern.substring(1); // .domain.com
            try {
                URI uri = URI.create(requested);
                String host = uri.getHost();
                return "https".equalsIgnoreCase(uri.getScheme())
                        && host != null && (host.endsWith(suffix) || host.equals(suffix.substring(1)))
                        && !hasDotSegment(requested);
            } catch (Exception e) {
                return false;
            }
        }

        // 3. 접두사 일치 (https://domain.com → https://domain.com/path도 허용)
        if (requested.startsWith(allowedPattern)) {
            // 경로 구분자 확인 (https://evil.com.hack.com 방지)
            String remainder = requested.substring(allowedPattern.length());
            return (remainder.isEmpty() || remainder.startsWith("/") || remainder.startsWith("?")) && !hasDotSegment(requested);
        }

        return false;
    }

    /**
     * 경로에 점 구간이 있는가 — 쿼리와 조각은 보지 않는다. 브라우저가 읽는 대로 본다: {@code %2e} 는 점이고 역슬래시는 빗금이다.
     * 받는 서버가 읽는 대로도 본다: 서블릿 컨테이너(Tomcat)는 경로 매개변수({@code ;x=1})를 떼고 구간을 접는다 — {@code ..;x} 도 점 구간이다.
     */
    static boolean hasDotSegment(String url) {
        int end = url.length();
        for (char stop : new char[] {'?', '#'}) {
            int at = url.indexOf(stop);
            if (at >= 0 && at < end) end = at;
        }
        int scheme = url.indexOf("://");
        int from = scheme < 0 ? 0 : scheme + 3;
        int path = -1;
        for (int i = from; i < end; i++) {
            char c = url.charAt(i);
            if (c == '/' || c == '\\') {
                path = i;
                break;
            }
        }
        if (path < 0) return false;
        for (String segment : url.substring(path, end).split("[/\\\\]", -1)) {
            int param = segment.indexOf(';');
            String name = param < 0 ? segment : segment.substring(0, param);
            String plain = name.toLowerCase(Locale.ROOT).replace("%2e", ".");
            if (plain.equals(".") || plain.equals("..")) return true;
        }
        return false;
    }

    /** 로그에 찍을 꼴 — 제어 문자(줄바꿈 등)를 물음표로 바꾼다. 요청이 준 값으로 로그 줄을 꾸밀 수 없게 한다. */
    static String printable(String value) {
        StringBuilder out = new StringBuilder(Math.min(value.length(), 500));
        for (int i = 0; i < value.length() && i < 500; i++) {
            char c = value.charAt(i);
            out.append(Character.isISOControl(c) ? '?' : c);
        }
        return value.length() > 500 ? out.append("…").toString() : out.toString();
    }
}
