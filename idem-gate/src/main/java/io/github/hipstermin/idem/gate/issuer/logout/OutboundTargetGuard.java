package io.github.hipstermin.idem.gate.issuer.logout;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 로그아웃 토큰을 보낼 주소를 보내기 직전에 본다(2.0 PR-2.0-2e-2) — gate 가 테넌트 관리자가 적은 주소로 요청을 보내는 자리다(SSRF).
 *
 * <p>hub 는 프로파일을 저장할 때 주소의 글자를 본다(루프백 · 사설망 · 이름만인 호스트 거부). 여기서는 <b>이름을 풀어 나온 주소</b>를 본다 —
 * 공개 이름이 내부 주소로 풀리는 경우는 글자로는 걸러지지 않는다.
 * <ul>
 *   <li>링크로컬(클라우드 메타데이터 {@code 169.254.169.254} 포함) · 멀티캐스트 · 와일드카드 · 브로드캐스트 주소는 언제나 거절한다.</li>
 *   <li>사설망 주소는 기본으로 거절한다. 기관의 RP 가 내부망에 있는 설치본은
 *       {@code idem.gate.issuer.backchannel-logout.allow-private-hosts=true} 로 연다.</li>
 *   <li>루프백은 사설망을 열어도 거절한다(2.0 fix-11) — gate 자신과 같은 파드의 사이드카(관리 포트)가 거기 있다. 운영의 RP 가 루프백에 있을
 *       일은 없다. 개발 · 테스트만 {@code allow-loopback} 으로 연다.</li>
 * </ul>
 *
 * <p><b>IPv6 주소가 품은 IPv4 를 꺼내 다시 본다</b>(2.0 fix-11 — 4차 점검 M3). JDK 의 분류 메서드는 16바이트 주소의 접두만 본다 —
 * {@code ::ffff:169.254.169.254} 는 링크로컬도 사설망도 아니라고 답한다. 글자로 적은 그 주소는 JDK 가 IPv4 로 바꿔 주지만 이름 풀이의 결과는
 * 바꾸지 않는다. 운영체제는 그 주소로 가는 연결을 품은 IPv4 로 보낸다. 꺼내는 꼴: IPv4-mapped · IPv4-compatible · SIIT · NAT64 · 6to4 ·
 * Teredo · ISATAP.
 *
 * <p>이름 풀이에 기한을 둔다 — 풀이는 끊을 수 없는 호출이라 다른 스레드에서 하고, 기다리는 시간만 정한다. 답하지 않는 이름 서버 하나가
 * 보내는 스레드를 붙잡지 못한다.
 *
 * <p>이름 풀이와 실제 연결 사이에 주소가 바뀌는 경우(DNS rebinding)는 JVM 의 이름 캐시가 그 사이를 메운다 — 방금 푼 주소로 연결한다.
 * 캐시가 그 사이에 만료되면 틈이 난다(HTTP 클라이언트가 이름을 따로 푼다). 그 틈으로 얻는 것은 본문이 고정된 눈먼 POST 하나다 — 남겨 둔다.
 */
public class OutboundTargetGuard {

    /** 이름 풀이 — 테스트가 바꿔 끼운다. */
    public interface Resolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    /**
     * 검사의 결과.
     *
     * @param refusal    보내면 안 되는 까닭. 보내도 되면 null
     * @param unresolved 이름을 풀지 못했다(없는 이름 · 풀이가 시간 안에 끝나지 않았다) — 주소가 틀린 것이 아니라 그 RP 에 닿지 못한 것이다
     */
    public record Verdict(String refusal, boolean unresolved) {
        static final Verdict OK = new Verdict(null, false);

        public boolean allowed() {
            return refusal == null;
        }
    }

    /** 주소의 갈래 — 뒤로 갈수록 나쁘다. */
    enum Kind { PUBLIC, PRIVATE, LOOPBACK, NEVER }

    static final Duration DEFAULT_LOOKUP_TIMEOUT = Duration.ofSeconds(3);
    /** 한꺼번에 걸려 있을 수 있는 이름 풀이 — 답하지 않는 풀이가 이만큼 쌓이면 새 풀이는 기다리지 않고 미룬다. */
    private static final int LOOKUPS_AT_ONCE = 4;

    private final boolean allowPrivateHosts;
    private final boolean allowLoopback;
    private final Resolver resolver;
    private final Duration lookupTimeout;
    private final ExecutorService lookups = new ThreadPoolExecutor(0, LOOKUPS_AT_ONCE, 30L, TimeUnit.SECONDS, new SynchronousQueue<>(), task -> {
        Thread thread = new Thread(task, "backchannel-logout-dns");
        thread.setDaemon(true);
        return thread;
    });

    public OutboundTargetGuard(boolean allowPrivateHosts) {
        this(allowPrivateHosts, InetAddress::getAllByName);
    }

    public OutboundTargetGuard(boolean allowPrivateHosts, Resolver resolver) {
        this(allowPrivateHosts, false, resolver, DEFAULT_LOOKUP_TIMEOUT);
    }

    public OutboundTargetGuard(boolean allowPrivateHosts, boolean allowLoopback, Resolver resolver, Duration lookupTimeout) {
        this.allowPrivateHosts = allowPrivateHosts;
        this.allowLoopback = allowLoopback;
        this.resolver = resolver;
        this.lookupTimeout = lookupTimeout;
    }

    public void close() {
        lookups.shutdownNow();
    }

    /** @return 보내면 안 되는 까닭. 보내도 되면 null */
    public String refusal(URI uri) {
        return check(uri).refusal();
    }

    public Verdict check(URI uri) {
        if (uri == null || uri.getScheme() == null || uri.getHost() == null) return refuse("주소가 아니다");
        String scheme = uri.getScheme().toLowerCase(java.util.Locale.ROOT);
        if (!scheme.equals("https") && !scheme.equals("http")) return refuse("http(s) 주소가 아니다");
        if (uri.getRawUserInfo() != null) return refuse("주소에 사용자 정보가 있다");
        if (uri.getRawFragment() != null) return refuse("주소에 fragment 가 있다");
        InetAddress[] addresses;
        try {
            addresses = lookup(uri.getHost());
        } catch (UnknownHostException e) {
            return new Verdict("이름을 풀 수 없다", true);
        } catch (TimeoutException e) {
            return new Verdict("이름 풀이가 " + lookupTimeout.toMillis() + "ms 안에 끝나지 않았다", true);
        }
        if (addresses == null || addresses.length == 0) return new Verdict("이름을 풀 수 없다", true);
        for (InetAddress address : addresses) {
            Kind kind = kindOf(address);
            if (kind == Kind.NEVER) return refuse("보낼 수 없는 주소로 풀린다(링크로컬 · 멀티캐스트 · 와일드카드)");
            if (kind == Kind.LOOPBACK && !allowLoopback) return refuse("내부 주소로 풀린다(루프백) — 운영에서는 보내지 않는다");
            if (kind == Kind.PRIVATE && !allowPrivateHosts) {
                return refuse("내부 주소로 풀린다(사설망) — 내부망의 RP 라면 idem.gate.issuer.backchannel-logout.allow-private-hosts");
            }
        }
        return Verdict.OK;
    }

    private static Verdict refuse(String why) {
        return new Verdict(why, false);
    }

    /** 이름을 푼다 — 기한 안에. 풀이는 끊을 수 없으므로 늦는 풀이는 제 스레드에 남겨 두고 돌아온다. */
    private InetAddress[] lookup(String host) throws UnknownHostException, TimeoutException {
        Future<InetAddress[]> pending;
        try {
            pending = lookups.submit(() -> resolver.resolve(host));
        } catch (RejectedExecutionException e) {
            throw new TimeoutException("앞선 이름 풀이가 아직 끝나지 않았다");
        }
        try {
            return pending.get(lookupTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw e;
        } catch (ExecutionException e) {
            throw new UnknownHostException(host);
        } catch (InterruptedException e) {
            pending.cancel(true);
            Thread.currentThread().interrupt();                              // 내려가는 중이다 — 부른 쪽이 인터럽트를 보고 그만둔다
            throw new UnknownHostException(host);
        }
    }

    /** 그 주소와, 그 주소가 품은 IPv4 가운데 가장 나쁜 갈래. */
    static Kind kindOf(InetAddress address) {
        byte[] b = address.getAddress();
        if (b.length == 4) return ofIpv4(b);
        Kind kind = ofIpv6(address, b);
        for (byte[] inner : embeddedIpv4(b)) {
            Kind innerKind = ofIpv4(inner);
            if (innerKind.ordinal() > kind.ordinal()) kind = innerKind;
        }
        return kind;
    }

    static boolean isInternal(InetAddress address) {
        Kind kind = kindOf(address);
        return kind == Kind.PRIVATE || kind == Kind.LOOPBACK;
    }

    private static Kind ofIpv4(byte[] b) {
        int first = b[0] & 0xff;
        int second = b[1] & 0xff;
        int third = b[2] & 0xff;
        int fourth = b[3] & 0xff;
        if (first == 0 && second == 0 && third == 0 && fourth == 0) return Kind.NEVER;               // 0.0.0.0(와일드카드)
        if (first == 255 && second == 255 && third == 255 && fourth == 255) return Kind.NEVER;       // 브로드캐스트
        if (first >= 224 && first <= 239) return Kind.NEVER;                                         // 224.0.0.0/4(멀티캐스트)
        if (first == 169 && second == 254) return Kind.NEVER;                                        // 169.254.0.0/16(링크로컬 · 클라우드 메타데이터)
        if (first == 127) return Kind.LOOPBACK;
        if (first == 10 || (first == 172 && second >= 16 && second <= 31) || (first == 192 && second == 168)) return Kind.PRIVATE;
        if (first == 0) return Kind.PRIVATE;                                                         // 0.0.0.0/8("이 네트워크")
        if (first == 100 && second >= 64 && second <= 127) return Kind.PRIVATE;                      // 100.64.0.0/10(통신사 NAT)
        if (first == 192 && second == 0 && third == 0) return Kind.PRIVATE;                          // 192.0.0.0/24(IETF 프로토콜 할당)
        if (first == 198 && (second == 18 || second == 19)) return Kind.PRIVATE;                     // 198.18.0.0/15(시험망 — 사설망으로 쓰는 곳이 있다)
        if (first >= 240) return Kind.PRIVATE;                                                       // 240.0.0.0/4(예약 — 내부망으로 쓰는 곳이 있다)
        return Kind.PUBLIC;
    }

    private static Kind ofIpv6(InetAddress address, byte[] b) {
        if (address.isAnyLocalAddress() || address.isMulticastAddress() || address.isLinkLocalAddress()) return Kind.NEVER;
        if (address.isLoopbackAddress()) return Kind.LOOPBACK;
        if (address.isSiteLocalAddress()) return Kind.PRIVATE;                                       // fec0::/10(옛 사이트로컬)
        if ((b[0] & 0xfe) == 0xfc) return Kind.PRIVATE;                                              // fc00::/7(IPv6 사설)
        // 64:ff9b:1::/48(그 망 안에서만 쓰는 NAT64, RFC 8215) — IPv4 를 품는 자리가 망마다 달라 꺼낼 수 없다. 내부로 본다
        if (b[0] == 0x00 && b[1] == 0x64 && b[2] == (byte) 0xff && b[3] == (byte) 0x9b && b[4] == 0x00 && b[5] == 0x01) return Kind.PRIVATE;
        return Kind.PUBLIC;
    }

    /** 16바이트 주소가 품은 IPv4 — 그 주소로 보낸 것이 실제로 닿을 수 있는 IPv4 주소들. 품은 것이 없으면 비어 있다. */
    static List<byte[]> embeddedIpv4(byte[] b) {
        List<byte[]> out = new ArrayList<>(2);
        if (b.length != 16) return out;
        if (zero(b, 0, 10) && b[10] == (byte) 0xff && b[11] == (byte) 0xff) {
            out.add(slice(b, 12));                                           // ::ffff:a.b.c.d(IPv4-mapped)
        } else if (zero(b, 0, 8) && b[8] == (byte) 0xff && b[9] == (byte) 0xff && b[10] == 0 && b[11] == 0) {
            out.add(slice(b, 12));                                           // ::ffff:0:a.b.c.d(SIIT)
        } else if (zero(b, 0, 12)) {
            out.add(slice(b, 12));                                           // ::a.b.c.d(IPv4-compatible — 쓰지 않게 된 꼴)
        } else if (b[0] == 0x00 && b[1] == 0x64 && b[2] == (byte) 0xff && b[3] == (byte) 0x9b && zero(b, 4, 12)) {
            out.add(slice(b, 12));                                           // 64:ff9b::/96(NAT64)
        } else if (b[0] == 0x20 && b[1] == 0x02) {
            out.add(slice(b, 2));                                            // 2002::/16(6to4)
        } else if (b[0] == 0x20 && b[1] == 0x01 && b[2] == 0 && b[3] == 0) {
            out.add(slice(b, 4));                                            // 2001::/32(Teredo) — 서버의 주소
            byte[] client = slice(b, 12);                                    // 클라이언트의 주소는 뒤집혀 있다
            for (int i = 0; i < 4; i++) client[i] = (byte) ~client[i];
            out.add(client);
        }
        if ((b[8] == 0x00 || b[8] == 0x02) && b[9] == 0x00 && b[10] == 0x5e && b[11] == (byte) 0xfe) {
            out.add(slice(b, 12));                                           // …:0:5efe:a.b.c.d(ISATAP)
        }
        return out;
    }

    private static boolean zero(byte[] b, int from, int to) {
        for (int i = from; i < to; i++) {
            if (b[i] != 0) return false;
        }
        return true;
    }

    private static byte[] slice(byte[] b, int from) {
        return new byte[] {b[from], b[from + 1], b[from + 2], b[from + 3]};
    }
}
