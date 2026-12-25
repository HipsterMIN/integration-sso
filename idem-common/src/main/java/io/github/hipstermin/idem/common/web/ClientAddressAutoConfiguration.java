package io.github.hipstermin.idem.common.web;

import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.cloud.CloudPlatform;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;

/**
 * 요청을 보낸 쪽의 주소를 정하는 필터를 모든 웹 앱에 건다(2.0 PR-2.0-2e-4b).
 *
 * <p>{@code idem.trusted-proxies}(환경변수 {@code IDEM_TRUSTED_PROXIES}) — 앱 앞에 놓인 프록시의 겹 수. 기본은 0 이다(앱의 포트가
 * 바로 열려 있다 — compose 설치본). 리버스 프록시 하나 뒤면 1 이다. 실제보다 크게 적으면 요청이 적어 보낸 값을 믿게 되고, 작게 적으면
 * 프록시의 주소가 모든 요청의 주소가 된다(주소당 한도가 전체의 한도가 된다).
 *
 * <p><b>웹 서버의 전달 헤더 처리와 함께 쓰지 못한다.</b> Spring Boot 는 Kubernetes 에서 Tomcat 의 처리
 * ({@code server.forward-headers-strategy=native})를 기본으로 켠다. 그때는 Tomcat 이 {@code X-Forwarded-For} 에서 요청을 보낸 쪽을 골라
 * 소켓의 주소 자리에 넣고(사설 대역의 주소는 프록시로 본다) 헤더에는 그 앞의 값 — 요청이 적어 보낸 값 — 만 남긴다. 그 위에 겹 수를
 * 적용하면 요청이 지어낸 주소를 고르게 된다. 그래서 그 구성으로는 기동하지 않는다: Kubernetes 에서는 겹 수를 0 으로 두고 Tomcat 이
 * 정하게 한다. 첫 값을 믿는 전략({@code framework})으로도 기동하지 않는다. Tomcat 의 처리는 전략 말고도
 * {@code server.tomcat.remoteip.remote-ip-header} · {@code protocol-header} 로 켜진다 — 그것도 같이 본다.
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class ClientAddressAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(ClientAddressAutoConfiguration.class);

    /** 전달 헤더로 요청을 고쳐 쓰는 쪽. */
    enum Forwarded { NONE, WEB_SERVER, FRAMEWORK }

    @Bean
    public FilterRegistrationBean<ClientAddressFilter> clientAddressFilter(@Value("${idem.trusted-proxies:0}") int trustedProxies,
                                                                           Environment environment) {
        Forwarded forwarded = forwarded(environment);
        check(trustedProxies, forwarded);
        ClientAddressFilter filter = new ClientAddressFilter(trustedProxies, forwarded == Forwarded.NONE,
                forwarded == Forwarded.NONE && servesThePublic(environment));
        String behindTls = publicHttpsUrl(environment);
        if (trustedProxies <= 0 && forwarded == Forwarded.NONE && behindTls != null) {
            // 앱은 TLS 를 스스로 끝내지 않는다 — 공개 주소가 https 면 앞단에 프록시가 있다(2.0 fix-15, 4차 점검)
            log.warn("요청 주소: 공개 주소가 https 인데({}) 소켓의 주소를 쓰고 있다(IDEM_TRUSTED_PROXIES=0). TLS 를 끝내는 프록시가 앞에 있다면 "
                    + "모든 요청이 그 프록시의 주소로 세어진다 — 주소당 요청 한도가 전체의 한도가 되고, 감사에 남는 주소가 전부 같다. "
                    + "IDEM_TRUSTED_PROXIES 를 프록시의 겹 수로 맞춘다(프록시는 X-Forwarded-For 에 요청을 보낸 쪽의 주소를 붙여야 한다)", behindTls);
        }
        FilterRegistrationBean<ClientAddressFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        registration.setName("clientAddressFilter");
        if (filter.trustedProxies() > 0) {
            log.info("요청 주소: 앞단 프록시 {}겹 — X-Forwarded-For 의 끝에서 그만큼 건너뛴 값을 쓴다", filter.trustedProxies());
        } else if (forwarded == Forwarded.WEB_SERVER) {
            log.info("요청 주소: 웹 서버(Tomcat)가 전달 헤더로 정한 주소를 쓴다 — 사설 대역의 주소는 프록시로 본다");
        } else {
            log.info("요청 주소: 소켓의 주소를 쓴다(X-Forwarded-For 를 보지 않는다) — 앞단에 프록시를 두면 IDEM_TRUSTED_PROXIES 를 그 겹 수로 맞춘다");
        }
        return registration;
    }

    /**
     * 전달 헤더를 누가 처리하는가 — Spring Boot 가 정하는 것과 같은 순서로 읽는다: 적어 둔 전략(새 이름, 옛 이름)이 먼저이고,
     * 없으면 클라우드 플랫폼(Kubernetes 등) 위에서는 웹 서버가 한다.
     */
    static Forwarded forwarded(Environment environment) {
        Binder binder = Binder.get(environment);
        String explicit = binder.bind("server.request.header.forwarded.strategy", String.class)
                .orElseGet(() -> binder.bind("server.forward-headers-strategy", String.class).orElse(null));
        if (explicit != null && !explicit.isBlank()) {
            switch (explicit.toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "")) {
                case "none" -> { }                               // 아래에서 Tomcat 의 설정을 더 본다
                case "framework" -> { return Forwarded.FRAMEWORK; }
                default -> { return Forwarded.WEB_SERVER; }      // native · web-server. 모르는 값은 Spring Boot 가 기동을 막는다
            }
        }
        // Tomcat 의 RemoteIpValve 는 전략과 따로 켜진다 — 이 두 설정 가운데 하나만 있어도 Spring Boot 가 건다(전략이 none 이어도).
        // 종전의 가드는 전략만 보아, 이 길로 켠 Tomcat 의 처리 위에 겹 수를 적용하는 구성을 지나쳤다(2.0 fix-15, 4차 점검)
        if (remoteIpValveConfigured(binder)) return Forwarded.WEB_SERVER;
        if (explicit != null && !explicit.isBlank()) return Forwarded.NONE;
        CloudPlatform platform = CloudPlatform.getActive(environment);
        return platform != null && platform.isUsingForwardHeaders() ? Forwarded.WEB_SERVER : Forwarded.NONE;
    }

    /** {@code server.tomcat.remoteip.remote-ip-header} · {@code protocol-header} — 글자가 있으면 Spring Boot 가 RemoteIpValve 를 건다. */
    private static boolean remoteIpValveConfigured(Binder binder) {
        for (String name : new String[] {"server.tomcat.remoteip.remote-ip-header", "server.tomcat.remoteip.protocol-header"}) {
            String value = binder.bind(name, String.class).orElse(null);
            if (value != null && !value.isBlank()) return true;
        }
        return false;
    }

    /** 바깥 요청을 받는 앱인가 — 설치본은 공개 주소를 hub · gate 에만 넘긴다. */
    static boolean servesThePublic(Environment environment) {
        return environment.containsProperty("IDEM_PUBLIC_URL_HUB") || environment.containsProperty("IDEM_PUBLIC_URL_GATE");
    }

    /** 설치 입력값의 공개 주소(hub · gate) 가운데 https 인 것 하나. 없으면 null — 앱은 평문 HTTP 로 듣는다. */
    static String publicHttpsUrl(Environment environment) {
        for (String name : new String[] {"IDEM_PUBLIC_URL_HUB", "IDEM_PUBLIC_URL_GATE"}) {
            String value = environment.getProperty(name);
            if (value != null && value.trim().toLowerCase(Locale.ROOT).startsWith("https://")) return value.trim();
        }
        return null;
    }

    /** 요청이 주소를 지어낼 수 있게 되는 구성이면 던진다 — 기동하지 않는다. */
    static void check(int trustedProxies, Forwarded forwarded) {
        if (forwarded == Forwarded.FRAMEWORK) {
            throw new IllegalStateException("요청 주소: server.forward-headers-strategy=framework 로는 기동하지 않는다 — 이 전략은 전달 헤더(X-Forwarded-For · Forwarded)의 첫 값"
                    + "(요청이 적어 보낼 수 있다)을 요청 주소로 삼는다. 요청 한도와 감사의 주소를 지어낼 수 있게 된다. "
                    + "프록시 뒤라면 IDEM_TRUSTED_PROXIES(프록시의 겹 수)를 쓰거나 전략을 native 로 둔다");
        }
        if (forwarded == Forwarded.WEB_SERVER && trustedProxies > 0) {
            throw new IllegalStateException("요청 주소: IDEM_TRUSTED_PROXIES=" + trustedProxies + " 과 웹 서버의 전달 헤더 처리"
                    + "(server.forward-headers-strategy=native — Kubernetes 에서는 Spring Boot 가 기본으로 켠다)를 함께 쓸 수 없다. "
                    + "Tomcat 이 X-Forwarded-For 를 먼저 고쳐 써서, 겹 수로 고른 값이 요청이 적어 보낸 값이 된다. 둘 중 하나만 쓴다: "
                    + "IDEM_TRUSTED_PROXIES=0 으로 두거나(Tomcat 이 정한다), SERVER_FORWARD_HEADERS_STRATEGY=none 으로 Tomcat 의 처리를 끈다"
                    + "(server.tomcat.remoteip.remote-ip-header · protocol-header 를 적어 두었다면 그것도 지운다 — 그 둘도 Tomcat 의 처리를 켠다)");
        }
    }
}
