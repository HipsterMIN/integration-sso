package io.github.hipstermin.idem.gate.issuer.logout;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;

/**
 * 로그아웃 토큰을 보낼 주소를 보내기 직전에 본다(2.0 PR-2.0-2e-2) — gate 가 테넌트 관리자가 적은 주소로 요청을 보내는 자리다(SSRF).
 *
 * <p>hub 는 프로파일을 저장할 때 주소의 글자를 본다(루프백 · 사설망 · 이름만인 호스트 거부). 여기서는 <b>이름을 풀어 나온 주소</b>를 본다 —
 * 공개 이름이 내부 주소로 풀리는 경우는 글자로는 걸러지지 않는다.
 * <ul>
 *   <li>링크로컬(클라우드 메타데이터 {@code 169.254.169.254} 포함) · 멀티캐스트 · 와일드카드 주소는 언제나 거절한다.</li>
 *   <li>루프백 · 사설망 주소는 기본으로 거절한다. 기관의 RP 가 내부망에 있는 설치본은
 *       {@code idem.gate.issuer.backchannel-logout.allow-private-hosts=true} 로 연다.</li>
 * </ul>
 * 이름 풀이와 실제 연결 사이에 주소가 바뀌는 경우(DNS rebinding)는 JVM 의 이름 캐시가 그 사이를 메운다 — 방금 푼 주소로 연결한다.
 */
public class OutboundTargetGuard {

    /** 이름 풀이 — 테스트가 바꿔 끼운다. */
    public interface Resolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    private final boolean allowPrivateHosts;
    private final Resolver resolver;

    public OutboundTargetGuard(boolean allowPrivateHosts) {
        this(allowPrivateHosts, InetAddress::getAllByName);
    }

    public OutboundTargetGuard(boolean allowPrivateHosts, Resolver resolver) {
        this.allowPrivateHosts = allowPrivateHosts;
        this.resolver = resolver;
    }

    /** @return 보내면 안 되는 까닭. 보내도 되면 null */
    public String refusal(URI uri) {
        if (uri == null || uri.getScheme() == null || uri.getHost() == null) return "주소가 아니다";
        String scheme = uri.getScheme().toLowerCase(java.util.Locale.ROOT);
        if (!scheme.equals("https") && !scheme.equals("http")) return "http(s) 주소가 아니다";
        if (uri.getRawUserInfo() != null) return "주소에 사용자 정보가 있다";
        if (uri.getRawFragment() != null) return "주소에 fragment 가 있다";
        InetAddress[] addresses;
        try {
            addresses = resolver.resolve(uri.getHost());
        } catch (UnknownHostException e) {
            return "이름을 풀 수 없다";
        }
        if (addresses == null || addresses.length == 0) return "이름을 풀 수 없다";
        for (InetAddress address : addresses) {
            if (address.isAnyLocalAddress() || address.isMulticastAddress() || address.isLinkLocalAddress()) {
                return "보낼 수 없는 주소로 풀린다(링크로컬 · 멀티캐스트 · 와일드카드)";
            }
            if (!allowPrivateHosts && isInternal(address)) {
                return "내부 주소로 풀린다(루프백 · 사설망) — 내부망의 RP 라면 idem.gate.issuer.backchannel-logout.allow-private-hosts";
            }
        }
        return null;
    }

    static boolean isInternal(InetAddress address) {
        if (address.isLoopbackAddress() || address.isSiteLocalAddress()) return true;
        byte[] b = address.getAddress();
        if (b.length == 4) {
            int first = b[0] & 0xff;
            int second = b[1] & 0xff;
            return first == 0 || (first == 100 && second >= 64 && second <= 127);      // 0.0.0.0/8 · 100.64.0.0/10(통신사 NAT)
        }
        return (b[0] & 0xfe) == 0xfc;                                                    // fc00::/7(IPv6 사설)
    }
}
