package io.github.hipstermin.idem.gate.issuer.logout;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("보낼 주소의 검사 — 이름을 풀어 나온 주소를 본다: 내부 주소로 풀리는 이름에는 보내지 않는다(SSRF)")
class OutboundTargetGuardTest {

    /** 이름 → 주소. 여기 없는 이름은 풀리지 않는다. 주소 글자는 그대로 주소다. */
    final Map<String, String[]> dns = new HashMap<>();

    /** 이름 → 16바이트 주소 그대로. JDK 는 글자로 적은 {@code ::ffff:a.b.c.d} 를 IPv4 로 바꿔 버린다 — 이름 풀이의 결과처럼 바꾸지 않은 주소가 필요하다. */
    final Map<String, InetAddress> raw = new HashMap<>();

    /** 32자리 16진수 → 바꾸지 않은 IPv6 주소. */
    static InetAddress v6(String hex) {
        try {
            return java.net.Inet6Address.getByAddress("raw", java.util.HexFormat.of().parseHex(hex.replace(":", "")), 0);
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException(e);
        }
    }

    InetAddress[] resolve(String host) throws UnknownHostException {
        if (raw.containsKey(host)) return new InetAddress[] {raw.get(host)};
        String[] ips = dns.get(host);
        if (ips == null) {
            if (host.matches("[0-9.]+") || host.contains(":")) return new InetAddress[] {InetAddress.getByName(host)};
            throw new UnknownHostException(host);
        }
        InetAddress[] out = new InetAddress[ips.length];
        for (int i = 0; i < ips.length; i++) out[i] = InetAddress.getByName(ips[i]);
        return out;
    }

    OutboundTargetGuard strict() {
        return new OutboundTargetGuard(false, this::resolve);
    }

    OutboundTargetGuard privateAllowed() {
        return new OutboundTargetGuard(true, this::resolve);
    }

    static URI uri(String s) {
        return URI.create(s);
    }

    @Test
    @DisplayName("공개 주소로 풀리는 http(s) 주소는 보낸다")
    void publicTargetsPass() {
        dns.put("rp.agency.example", new String[] {"203.0.113.10"});
        dns.put("v6.agency.example", new String[] {"2001:db8::10"});

        assertThat(strict().refusal(uri("https://rp.agency.example/oidc/backchannel-logout"))).isNull();
        assertThat(strict().refusal(uri("http://rp.agency.example:8443/logout?x=1"))).isNull();
        assertThat(strict().refusal(uri("https://v6.agency.example/logout"))).isNull();
        assertThat(strict().refusal(uri("https://203.0.113.10/logout"))).isNull();
    }

    @Test
    @DisplayName("공개 이름이 내부 주소로 풀리면 보내지 않는다 — 루프백 · 사설망 · 통신사 NAT · IPv6 사설. 주소가 여럿이면 하나만 내부여도 거절한다")
    void namesResolvingInsideAreRefused() {
        dns.put("loop.example", new String[] {"127.0.0.1"});
        dns.put("ten.example", new String[] {"10.1.2.3"});
        dns.put("b172.example", new String[] {"172.16.0.9"});
        dns.put("c192.example", new String[] {"192.168.0.9"});
        dns.put("cgnat.example", new String[] {"100.64.0.1"});
        dns.put("zero.example", new String[] {"0.1.2.3"});
        dns.put("ula.example", new String[] {"fd00::1"});
        dns.put("loop6.example", new String[] {"::1"});
        dns.put("mixed.example", new String[] {"203.0.113.10", "10.0.0.1"});

        for (String host : dns.keySet()) {
            assertThat(strict().refusal(uri("https://" + host + "/logout"))).as(host).contains("내부 주소");
        }
        assertThat(strict().refusal(uri("https://127.0.0.1/logout"))).contains("내부 주소");
        assertThat(strict().refusal(uri("https://[::1]/logout"))).contains("내부 주소");
        // 사설망 바로 바깥은 공개 주소다
        dns.put("edge.example", new String[] {"172.32.0.1", "100.128.0.1", "11.0.0.1"});
        assertThat(strict().refusal(uri("https://edge.example/logout"))).isNull();
    }

    @Test
    @DisplayName("내부망의 RP 를 허용한 설치본: 사설망으로 보낸다. 링크로컬(클라우드 메타데이터) · 멀티캐스트 · 와일드카드는 그래도 막는다. 루프백도 막는다(2.0 fix-11)")
    void privateHostsCanBeAllowedButNeverLinkLocal() {
        dns.put("rp.intra.example", new String[] {"10.1.2.3"});
        dns.put("meta.example", new String[] {"169.254.169.254"});
        dns.put("ll6.example", new String[] {"fe80::1"});
        dns.put("mcast.example", new String[] {"224.0.0.1"});
        dns.put("any.example", new String[] {"0.0.0.0"});

        assertThat(privateAllowed().refusal(uri("https://rp.intra.example/logout"))).isNull();
        // 루프백은 사설망을 열어도 열리지 않는다 — gate 자신과 같은 파드의 사이드카가 거기 있다
        dns.put("loop.example", new String[] {"127.0.0.1"});
        dns.put("loop6.example", new String[] {"::1"});
        for (String target : new String[] {"http://127.0.0.1:9000/logout", "http://[::1]:15000/quitquitquit", "https://loop.example/x", "https://loop6.example/x"}) {
            assertThat(privateAllowed().refusal(uri(target))).as(target).contains("루프백");
        }
        // 개발 · 테스트는 따로 연다 — 그 스위치는 사설망을 열지 않는다
        OutboundTargetGuard dev = new OutboundTargetGuard(false, true, this::resolve, Duration.ofSeconds(3));
        assertThat(dev.refusal(uri("http://127.0.0.1:9000/logout"))).isNull();
        assertThat(dev.refusal(uri("https://loop6.example/x"))).isNull();
        assertThat(dev.refusal(uri("https://rp.intra.example/logout"))).contains("사설망");
        assertThat(dev.refusal(uri("https://meta.example/logout"))).contains("보낼 수 없는 주소");
        for (String host : new String[] {"meta.example", "ll6.example", "mcast.example", "any.example"}) {
            assertThat(privateAllowed().refusal(uri("https://" + host + "/logout"))).as(host).contains("보낼 수 없는 주소");
            assertThat(strict().refusal(uri("https://" + host + "/logout"))).as(host).isNotNull();
        }
    }

    @Test
    @DisplayName("주소의 꼴 — http(s) 가 아니거나, 호스트가 없거나, 사용자 정보 · fragment 가 있거나, 이름이 풀리지 않으면 보내지 않는다")
    void malformedTargetsAreRefused() {
        dns.put("rp.agency.example", new String[] {"203.0.113.10"});

        assertThat(strict().refusal(null)).isNotNull();
        assertThat(strict().refusal(uri("ftp://rp.agency.example/logout"))).contains("http(s)");
        assertThat(strict().refusal(uri("file:///etc/passwd"))).isNotNull();
        assertThat(strict().refusal(uri("/logout"))).isNotNull();
        assertThat(strict().refusal(uri("https://user:pw@rp.agency.example/logout"))).contains("사용자 정보");
        assertThat(strict().refusal(uri("https://rp.agency.example/logout#frag"))).contains("fragment");
        assertThat(strict().refusal(uri("https://no-such-host.example/logout"))).contains("이름을 풀 수 없다");
    }

    @Test
    @DisplayName("2.0 fix-11(4차 점검 M3): IPv6 주소가 품은 IPv4 를 꺼내 본다 — JDK 의 분류는 16바이트 주소의 접두만 봐서 ::ffff:169.254.169.254 를 통과시킨다")
    void ipv4InsideIpv6IsUnwrapped() {
        // 왜 꺼내야 하는가: 이름 풀이가 준 주소는 Inet6Address 그대로이고, JDK 는 그것을 링크로컬 · 사설망 · 루프백이 아니라고 답한다
        InetAddress mappedMetadata = v6("0000:0000:0000:0000:0000:ffff:a9fe:a9fe");
        assertThat(mappedMetadata).isInstanceOf(java.net.Inet6Address.class);
        assertThat(mappedMetadata.isLinkLocalAddress() || mappedMetadata.isSiteLocalAddress() || mappedMetadata.isLoopbackAddress()).isFalse();

        Map<String, String> never = new java.util.LinkedHashMap<>();        // 사설망을 열어도 보내지 않는다
        never.put("mapped 메타데이터", "0000:0000:0000:0000:0000:ffff:a9fe:a9fe");
        never.put("SIIT 메타데이터", "0000:0000:0000:0000:ffff:0000:a9fe:a9fe");
        never.put("compatible 메타데이터", "0000:0000:0000:0000:0000:0000:a9fe:a9fe");
        never.put("NAT64 메타데이터", "0064:ff9b:0000:0000:0000:0000:a9fe:a9fe");
        never.put("6to4 메타데이터", "2002:a9fe:a9fe:0000:0000:0000:0000:0001");
        never.put("Teredo 의 클라이언트가 메타데이터", "2001:0000:cb00:710a:0000:0000:5601:5601");
        never.put("ISATAP 메타데이터", "2001:0db8:0000:0000:0000:5efe:a9fe:a9fe");
        never.put("mapped 멀티캐스트", "0000:0000:0000:0000:0000:ffff:e000:0001");
        never.put("mapped 0.0.0.0", "0000:0000:0000:0000:0000:ffff:0000:0000");
        Map<String, String> loopback = new java.util.LinkedHashMap<>();     // 사설망을 열어도 보내지 않는다
        loopback.put("mapped 루프백", "0000:0000:0000:0000:0000:ffff:7f00:0001");
        loopback.put("NAT64 루프백", "0064:ff9b:0000:0000:0000:0000:7f00:0001");
        loopback.put("6to4 루프백", "2002:7f00:0001:0000:0000:0000:0000:0001");
        loopback.put("ISATAP 루프백", "2001:0db8:0000:0000:0200:5efe:7f00:0001");
        Map<String, String> inside = new java.util.LinkedHashMap<>();       // 사설망을 열면 보낸다
        inside.put("mapped 사설망", "0000:0000:0000:0000:0000:ffff:0a00:0005");
        inside.put("mapped 통신사 NAT", "0000:0000:0000:0000:0000:ffff:6440:0001");
        inside.put("NAT64 사설망", "0064:ff9b:0000:0000:0000:0000:c0a8:0009");
        inside.put("6to4 사설망", "2002:ac10:0009:0000:0000:0000:0000:0001");
        inside.put("Teredo 의 서버가 사설망", "2001:0000:0a00:0005:0000:0000:34ff:8ef5");
        inside.put("ISATAP 사설망", "2001:0db8:0000:0000:0000:5efe:0a00:0005");
        inside.put("그 망 안의 NAT64(64:ff9b:1::/48)", "0064:ff9b:0001:0000:0000:0000:cb00:710a");
        Map<String, String> outside = new java.util.LinkedHashMap<>();      // 품은 주소가 공개 주소면 그대로 보낸다 — IPv6 전용망(NAT64)의 RP
        outside.put("mapped 공개", "0000:0000:0000:0000:0000:ffff:cb00:710a");
        outside.put("NAT64 공개", "0064:ff9b:0000:0000:0000:0000:cb00:710a");
        outside.put("6to4 공개", "2002:cb00:710a:0000:0000:0000:0000:0001");
        outside.put("Teredo 공개", "2001:0000:cb00:710a:0000:0000:34ff:8ef5");
        outside.put("품은 것이 없는 공개 IPv6", "2001:0db8:0000:0000:0000:0000:0000:0010");

        never.forEach((name, hex) -> {
            raw.put("x.example", v6(hex));
            assertThat(strict().refusal(uri("https://x.example/logout"))).as(name).contains("보낼 수 없는 주소");
            assertThat(privateAllowed().refusal(uri("https://x.example/logout"))).as(name + " — 사설망을 열어도").contains("보낼 수 없는 주소");
        });
        loopback.forEach((name, hex) -> {
            raw.put("x.example", v6(hex));
            assertThat(strict().refusal(uri("https://x.example/logout"))).as(name).contains("루프백");
            assertThat(privateAllowed().refusal(uri("https://x.example/logout"))).as(name + " — 사설망을 열어도").contains("루프백");
        });
        inside.forEach((name, hex) -> {
            raw.put("x.example", v6(hex));
            assertThat(strict().refusal(uri("https://x.example/logout"))).as(name).contains("내부 주소");
            assertThat(privateAllowed().refusal(uri("https://x.example/logout"))).as(name + " — 사설망을 열면").isNull();
        });
        outside.forEach((name, hex) -> {
            raw.put("x.example", v6(hex));
            assertThat(strict().refusal(uri("https://x.example/logout"))).as(name).isNull();
        });
    }

    @Test
    @DisplayName("2.0 fix-11: 빠져 있던 대역 — 192.0.0.0/24 · 198.18.0.0/15 · 240.0.0.0/4 는 내부로, 브로드캐스트는 언제나 거절. 바로 바깥은 공개 주소다")
    void reservedRangesAreInternal() {
        for (String ip : new String[] {"192.0.0.8", "198.18.0.1", "198.19.255.254", "240.0.0.1", "250.1.2.3"}) {
            dns.put("r.example", new String[] {ip});
            assertThat(strict().refusal(uri("https://r.example/logout"))).as(ip).contains("내부 주소");
            assertThat(privateAllowed().refusal(uri("https://r.example/logout"))).as(ip + " — 사설망을 열면").isNull();
        }
        dns.put("r.example", new String[] {"255.255.255.255"});
        assertThat(privateAllowed().refusal(uri("https://r.example/logout"))).contains("보낼 수 없는 주소");
        for (String ip : new String[] {"192.0.1.1", "198.17.255.254", "198.20.0.1", "223.255.255.254", "126.255.255.254", "128.0.0.1"}) {
            dns.put("r.example", new String[] {ip});
            assertThat(strict().refusal(uri("https://r.example/logout"))).as(ip).isNull();
        }
    }

    @Test
    @DisplayName("2.0 fix-11: 이름 풀이에 기한이 있다 — 답하지 않는 이름 서버가 부른 쪽을 붙잡지 못한다. 늦는 풀이가 쌓이면 새 풀이는 기다리지 않고 미룬다")
    void lookupsHaveADeadline() throws Exception {
        java.util.concurrent.atomic.AtomicBoolean released = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.atomic.AtomicInteger started = new java.util.concurrent.atomic.AtomicInteger();
        OutboundTargetGuard guard = new OutboundTargetGuard(false, false, host -> {
            started.incrementAndGet();
            // 끊을 수 없는 호출을 흉내 낸다 — 인터럽트를 무시한다(libc 의 이름 풀이가 그렇다)
            while (!released.get()) {
                java.util.concurrent.locks.LockSupport.parkNanos(5_000_000L);
                Thread.interrupted();
            }
            return new InetAddress[] {InetAddress.getByName("203.0.113.10")};
        }, Duration.ofMillis(150));
        try {
            long begun = System.nanoTime();
            for (int i = 0; i < 8; i++) {
                OutboundTargetGuard.Verdict verdict = guard.check(uri("https://slow-dns-" + i + ".example/logout"));
                assertThat(verdict.allowed()).isFalse();
                assertThat(verdict.unresolved()).as("주소가 틀린 것이 아니라 닿지 못한 것이다").isTrue();
                assertThat(verdict.refusal()).contains("끝나지 않았다");
            }
            long elapsedMs = (System.nanoTime() - begun) / 1_000_000;

            assertThat(started.get()).as("걸려 있는 풀이는 넷까지다 — 나머지는 시작하지도 않는다").isEqualTo(4);
            assertThat(elapsedMs).as("넷은 기한(150ms)만큼, 나머지는 바로").isLessThan(2_000);
        } finally {
            released.set(true);
            guard.close();
        }
    }

    @Test
    @DisplayName("풀리지 않는 이름은 '닿지 못한 것' 이고, 주소가 안 되는 것은 '거절' 이다 — 보내는 쪽이 둘을 다르게 다룬다")
    void unresolvedIsNotARefusalOfTheAddress() {
        dns.put("ten.example", new String[] {"10.1.2.3"});
        dns.put("rp.agency.example", new String[] {"203.0.113.10"});

        assertThat(strict().check(uri("https://no-such-host.example/logout"))).isEqualTo(new OutboundTargetGuard.Verdict("이름을 풀 수 없다", true));
        assertThat(strict().check(uri("https://ten.example/logout")).unresolved()).isFalse();
        assertThat(strict().check(uri("ftp://rp.agency.example/logout")).unresolved()).isFalse();
        assertThat(strict().check(uri("https://rp.agency.example/logout"))).isEqualTo(new OutboundTargetGuard.Verdict(null, false));
        assertThat(strict().check(uri("https://rp.agency.example/logout")).allowed()).isTrue();
    }
}
