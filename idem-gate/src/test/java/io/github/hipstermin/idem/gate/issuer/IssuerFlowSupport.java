package io.github.hipstermin.idem.gate.issuer;

import com.sun.net.httpserver.HttpServer;
import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import io.github.hipstermin.idem.common.json.JsonMappers;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.RSAPublicKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import tools.jackson.core.type.TypeReference;

/** 발급 엔진 흐름 테스트의 도구 — 리다이렉트를 따라가지 않는 HTTP 클라이언트와, 쿠키를 든 "브라우저". 실제 HTTP 로 한 걸음씩 간다. */
final class IssuerFlowSupport {

    static final String ISSUER = "https://gate.example.org";

    private static final HttpClient HTTP = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    private static final TypeReference<LinkedHashMap<String, Object>> JSON_OBJECT = new TypeReference<>() { };

    private IssuerFlowSupport() { }

    record Resp(int status, String location, String body, Map<String, List<String>> headers) {

        Map<String, Object> json() {
            return JsonMappers.strict().readValue(body, JSON_OBJECT);
        }

        /** Location 의 매개변수. */
        Map<String, String> query() {
            return IssuerFlowSupport.query(location);
        }

        List<String> setCookies() {
            return headers.getOrDefault("set-cookie", List.of());
        }
    }

    /** 쿠키를 들고 다니는 브라우저 하나. 리다이렉트는 따라가지 않는다 — 테스트가 한 걸음씩 본다. */
    static final class Browser {

        final Map<String, String> cookies = new LinkedHashMap<>();
        private final String base;

        Browser(String base) {
            this.base = base;
        }

        /** @param url 경로이거나, issuer 로 시작하는 주소(게이트가 준 Location) */
        Resp get(String url) throws Exception {
            return send(HttpRequest.newBuilder(URI.create(local(base, url))).GET());
        }

        /** 폼으로 보내는 요청(인가 요청은 POST 로도 올 수 있다). */
        Resp postForm(String path, String form) throws Exception {
            return send(HttpRequest.newBuilder(URI.create(local(base, path))).header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form)));
        }

        private Resp send(HttpRequest.Builder request) throws Exception {
            if (!cookies.isEmpty()) {
                List<String> pairs = new ArrayList<>();
                cookies.forEach((name, value) -> pairs.add(name + "=" + value));
                request.header("Cookie", String.join("; ", pairs));
            }
            Resp response = resp(HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString()));
            for (String setCookie : response.setCookies()) {
                String[] parts = setCookie.split(";");
                String name = parts[0].substring(0, parts[0].indexOf('='));
                String value = parts[0].substring(parts[0].indexOf('=') + 1);
                if (value.isEmpty() || setCookie.contains("Max-Age=0")) cookies.remove(name);
                else cookies.put(name, value);
            }
            return response;
        }
    }

    static Resp get(String base, String path, String bearer) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(local(base, path))).GET();
        if (bearer != null) request.header("Authorization", "Bearer " + bearer);
        return resp(HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString()));
    }

    /** @param basicId Basic 인증의 client_id. null 이면 인증 머리를 붙이지 않는다(폼에 실어 보내는 경우) */
    static Resp post(String base, String path, String basicId, String basicSecret, Map<String, String> form) throws Exception {
        StringBuilder body = new StringBuilder();
        form.forEach((name, value) -> body.append(body.isEmpty() ? "" : "&").append(name).append('=')
                .append(URLEncoder.encode(value, StandardCharsets.UTF_8)));
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(local(base, path)))
                .header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(body.toString()));
        if (basicId != null) {
            request.header("Authorization", "Basic " + Base64.getEncoder().encodeToString((basicId + ":" + basicSecret).getBytes(StandardCharsets.UTF_8)));
        }
        return resp(HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString()));
    }

    static Resp postJson(String base, String path, String json) throws Exception {
        return postJson(base, path, json, Map.of());
    }

    static Resp postJson(String base, String path, String json, Map<String, String> headers) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(local(base, path))).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json));
        headers.forEach(request::header);
        return resp(HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString()));
    }

    private static String local(String base, String url) {
        if (url.startsWith(ISSUER)) return base + url.substring(ISSUER.length());
        if (url.startsWith("/")) return base + url;
        throw new IllegalArgumentException("gate 의 주소가 아니다: " + url);
    }

    private static Resp resp(HttpResponse<String> response) {
        return new Resp(response.statusCode(), response.headers().firstValue("location").orElse(null), response.body(), response.headers().map());
    }

    static Map<String, String> query(String url) {
        Map<String, String> out = new LinkedHashMap<>();
        if (url == null || !url.contains("?")) return out;
        for (String pair : url.substring(url.indexOf('?') + 1).split("&")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            out.put(URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), StandardCharsets.UTF_8),
                    eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
        }
        return out;
    }

    static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    static String s256(String verifier) {
        return CryptoProviders.current().sha256Base64Url(verifier.getBytes(StandardCharsets.US_ASCII));
    }

    static String secretHash(String secret) {
        return CryptoProviders.current().sha256Hex(secret);
    }

    /**
     * RP 노릇 — Back-Channel Logout 을 받는 곳(루프백의 실제 HTTP 서버). 받은 본문을 경로마다 적어 둔다.
     * 테스트마다 다른 경로를 쓴다 — 앞선 테스트의 통지가 늦게 와도 섞이지 않는다.
     */
    static final class RpInbox {

        private final HttpServer server;
        private final Map<String, List<String>> received = new ConcurrentHashMap<>();

        RpInbox() {
            try {
                server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            server.setExecutor(Executors.newCachedThreadPool(task -> {
                Thread thread = new Thread(task, "rp-inbox");
                thread.setDaemon(true);
                return thread;
            }));
            server.createContext("/", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                received.computeIfAbsent(exchange.getRequestURI().getPath(), k -> new CopyOnWriteArrayList<>()).add(body);
                exchange.sendResponseHeaders(200, -1);
                exchange.close();
            });
            server.start();
        }

        String url(String path) {
            return "http://127.0.0.1:" + server.getAddress().getPort() + path;
        }

        /** 그 경로로 온 요청의 본문들(온 순서). */
        List<String> at(String path) {
            return received.getOrDefault(path, List.of());
        }

        /** 그 경로로 요청이 {@code count} 개 올 때까지 기다린다(5초까지). */
        List<String> await(String path, int count) throws InterruptedException {
            for (int i = 0; i < 100 && at(path).size() < count; i++) Thread.sleep(50);
            return at(path);
        }
    }

    static final RpInbox INBOX = new RpInbox();

    /** {@code logout_token=…} 폼 본문에서 토큰을 꺼낸다. */
    static String logoutToken(String formBody) {
        return query("?" + formBody).get("logout_token");
    }

    static Map<String, Object> jwtHeader(String jwt) {
        return part(jwt, 0);
    }

    static Map<String, Object> jwtClaims(String jwt) {
        return part(jwt, 1);
    }

    private static Map<String, Object> part(String jwt, int index) {
        return JsonMappers.strict().readValue(Base64.getUrlDecoder().decode(jwt.split("\\.")[index]), JSON_OBJECT);
    }

    /** JWKS 의 공개키로 서명을 검증한다 — JDK 만으로(우리 코드도 프레임워크도 거치지 않는다). */
    @SuppressWarnings("unchecked")
    static boolean verifiedByJwks(String jwt, Map<String, Object> jwks) throws Exception {
        String kid = (String) jwtHeader(jwt).get("kid");
        for (Map<String, Object> key : (List<Map<String, Object>>) jwks.get("keys")) {
            if (!kid.equals(key.get("kid"))) continue;
            PublicKey publicKey = KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(
                    new BigInteger(1, Base64.getUrlDecoder().decode((String) key.get("n"))),
                    new BigInteger(1, Base64.getUrlDecoder().decode((String) key.get("e")))));
            String[] parts = jwt.split("\\.");
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initVerify(publicKey);
            signature.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
            return signature.verify(Base64.getUrlDecoder().decode(parts[2]));
        }
        return false;
    }
}
