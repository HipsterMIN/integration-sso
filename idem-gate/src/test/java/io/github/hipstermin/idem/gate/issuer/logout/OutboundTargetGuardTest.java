package io.github.hipstermin.idem.gate.issuer.logout;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("보낼 주소의 검사 — 이름을 풀어 나온 주소를 본다: 내부 주소로 풀리는 이름에는 보내지 않는다(SSRF)")
class OutboundTargetGuardTest {

    /** 이름 → 주소. 여기 없는 이름은 풀리지 않는다. 주소 글자는 그대로 주소다. */
    final Map<String, String[]> dns = new HashMap<>();

    InetAddress[] resolve(String host) throws UnknownHostException {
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
    @DisplayName("내부망의 RP 를 허용한 설치본: 루프백 · 사설망으로 보낸다. 링크로컬(클라우드 메타데이터) · 멀티캐스트 · 와일드카드는 그래도 막는다")
    void privateHostsCanBeAllowedButNeverLinkLocal() {
        dns.put("rp.intra.example", new String[] {"10.1.2.3"});
        dns.put("meta.example", new String[] {"169.254.169.254"});
        dns.put("ll6.example", new String[] {"fe80::1"});
        dns.put("mcast.example", new String[] {"224.0.0.1"});
        dns.put("any.example", new String[] {"0.0.0.0"});

        assertThat(privateAllowed().refusal(uri("https://rp.intra.example/logout"))).isNull();
        assertThat(privateAllowed().refusal(uri("http://127.0.0.1:9000/logout"))).isNull();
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
}
