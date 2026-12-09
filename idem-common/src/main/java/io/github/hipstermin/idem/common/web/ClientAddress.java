package io.github.hipstermin.idem.common.web;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 요청을 보낸 쪽의 주소(2.0 PR-2.0-2e-4b) — 요청 한도의 열쇠와 감사에 남는 주소가 같은 규칙으로 정해진다.
 *
 * <p><b>{@code X-Forwarded-For} 는 요청이 적어 보낼 수 있는 값이다.</b> 믿을 수 있는 것은 우리 프록시가 덧붙인 부분뿐이고,
 * 프록시는 받은 값의 <b>뒤에</b> 제 앞의 주소를 붙인다. 그래서 앞단 프록시가 몇 겹인지({@code trustedProxies})를 알아야 한다:
 * 소켓의 주소와 헤더의 값을 한 줄로 이어 놓고 뒤에서 그만큼 건너뛴 자리가 요청을 보낸 쪽이다.
 *
 * <pre>
 *   프록시 없음(0):  소켓의 주소
 *   한 겹(1):        X-Forwarded-For 의 마지막 값(프록시가 붙인 것)
 *   두 겹(2):        끝에서 두 번째 값
 * </pre>
 *
 * <p>첫 값을 쓰면(종전) 요청이 헤더 하나로 주소를 지어낸다 — IP 당 한도를 피해 가고, 감사에 남의 주소를 남긴다.
 * 헤더에 값이 모자라면(프록시를 거치지 않고 왔다 · 설정이 실제와 다르다) 소켓의 주소를 쓴다. 주소의 꼴이 아닌 값도 그렇다 —
 * 요청이 준 글자가 한도의 열쇠나 감사에 들어가지 않는다.
 *
 * <p>겹 수는 설치 설정({@code idem.trusted-proxies}, 기본 0)이다. {@link ClientAddressFilter} 가 요청마다 한 번 정해 요청 속성에 둔다 —
 * 쓰는 쪽은 {@link #of(HttpServletRequest)} 만 부른다.
 */
public final class ClientAddress {

    public static final String FORWARDED_FOR = "X-Forwarded-For";
    /** {@link ClientAddressFilter} 가 정해 둔 주소를 담는 요청 속성. */
    public static final String ATTRIBUTE = "idem.clientAddress";

    /** IPv4 — 포트가 붙어 올 수 있다(일부 프록시). */
    private static final Pattern IPV4 = Pattern.compile("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})(:\\d{1,5})?$");
    /** IPv6 — 대괄호와 포트가 붙어 올 수 있다. 영역 표시(%eth0)는 받지 않는다. */
    private static final Pattern IPV6 = Pattern.compile("^\\[?([0-9A-Fa-f:.]{2,45})]?(:\\d{1,5})?$");

    private ClientAddress() { }

    /**
     * 요청을 보낸 쪽의 주소 — 필터가 정해 둔 값. 필터를 거치지 않은 요청(시험 · 내부 전달)은 소켓의 주소다.
     */
    public static String of(HttpServletRequest request) {
        return request.getAttribute(ATTRIBUTE) instanceof String resolved ? resolved : request.getRemoteAddr();
    }

    /**
     * @param trustedProxies 앞단 프록시의 겹 수(0 이상). 음수는 0 으로 본다
     */
    public static String of(HttpServletRequest request, int trustedProxies) {
        if (trustedProxies <= 0) return request.getRemoteAddr();
        Enumeration<String> headers = request.getHeaders(FORWARDED_FOR);
        List<String> values = headers == null ? List.of() : Collections.list(headers);
        return resolve(request.getRemoteAddr(), values, trustedProxies);
    }

    /**
     * @param remoteAddr      소켓의 주소
     * @param forwardedFor    {@code X-Forwarded-For} 헤더들(헤더가 여러 줄이면 온 순서대로 — 한 줄로 이은 것과 같다)
     * @param trustedProxies  앞단 프록시의 겹 수
     */
    public static String resolve(String remoteAddr, List<String> forwardedFor, int trustedProxies) {
        if (trustedProxies <= 0 || forwardedFor == null || forwardedFor.isEmpty()) return remoteAddr;
        List<String> chain = new ArrayList<>();
        for (String header : forwardedFor) {
            if (header == null) continue;
            for (String hop : header.split(",")) chain.add(hop.trim());
        }
        // 맨 뒤의 프록시는 소켓의 주소다. 그 앞의 (겹 수 - 1)개가 헤더의 끝에 있고, 그 앞이 요청을 보낸 쪽이다
        int index = chain.size() - trustedProxies;
        if (index < 0) return remoteAddr;
        String address = literal(chain.get(index));
        return address != null ? address : remoteAddr;
    }

    /** 주소의 꼴이면 포트 · 대괄호를 떼고 소문자로. 아니면 null. */
    static String literal(String value) {
        if (value == null || value.isEmpty() || value.length() > 60) return null;
        var v4 = IPV4.matcher(value);
        if (v4.matches()) {
            for (int i = 1; i <= 4; i++) {
                if (Integer.parseInt(v4.group(i)) > 255) return null;
            }
            return v4.group(1) + "." + v4.group(2) + "." + v4.group(3) + "." + v4.group(4);
        }
        var v6 = IPV6.matcher(value);
        if (v6.matches() && v6.group(1).indexOf(':') >= 0) {
            boolean bracketed = value.startsWith("[");
            if (!bracketed && v6.group(2) != null) {
                // 대괄호 없는 IPv6 는 끝의 ":숫자" 도 주소의 일부다
                return value.toLowerCase(Locale.ROOT);
            }
            return v6.group(1).toLowerCase(Locale.ROOT);
        }
        return null;
    }
}
