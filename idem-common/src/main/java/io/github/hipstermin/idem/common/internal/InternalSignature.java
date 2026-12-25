package io.github.hipstermin.idem.common.internal;

import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 모듈 사이의 내부 API 서명 — 꼴 v2(2.0 fix-12, 4차 적대적 점검 M5).
 *
 * <p>서명이 묶는 것: <b>보낸 쪽 · 받는 쪽 · 메서드 · 경로(쿼리 포함) · 시각 · 1회용 값 · 본문의 해시</b>.
 * <pre>
 * X-Internal-Caller: idem-gate
 * X-Internal-Ts:     1765432100                       (초)
 * X-Internal-Nonce:  4f0c…(무작위 16바이트의 hex)
 * X-Internal-Sig:    v2=hex(HMAC-SHA256(비밀, 아래 글))
 *
 * idem-internal-v2 \n 보낸 쪽 \n 받는 쪽 \n 메서드 \n 경로?쿼리 \n 시각 \n 1회용 값 \n hex(SHA-256(본문))
 * </pre>
 *
 * <p>종전의 꼴(v1)은 {@code HMAC(상관관계 ID:시각)} 였다 — 요청의 어느 것도 묶지 않았다. 서명 하나를 본 쪽은 60초 동안 그 서명으로
 * 아무 내부 API 에 아무 본문이나 보낼 수 있었고(몇 번이든), gate → hub 와 hub → gate 가 같은 비밀 · 같은 꼴이라 한쪽의 서명이
 * 다른 쪽에서도 통했다.
 * <ul>
 *   <li>받는 쪽의 이름을 묶는다 — hub 에 보낸 서명은 gate 에서 통하지 않는다.</li>
 *   <li>메서드 · 경로 · 본문의 해시를 묶는다 — 다른 API 로, 다른 본문으로 옮겨 쓰지 못한다.</li>
 *   <li>1회용 값은 받는 쪽이 한 번만 받는다({@link InternalNonceStore}) — 같은 요청을 다시 보내지 못한다.</li>
 * </ul>
 * 경로는 <b>보낸 그대로</b>(인코딩한 글자 그대로)다. 받는 쪽은 서블릿이 본 요청 줄의 경로로 견준다 — 사이에서 경로를 고치는 프록시를
 * 두면 맞지 않는다(내부 주소는 그 서비스를 바로 가리킨다).
 */
public final class InternalSignature {

    public static final String HEADER_SIG = "X-Internal-Sig";
    public static final String HEADER_TS = "X-Internal-Ts";
    public static final String HEADER_NONCE = "X-Internal-Nonce";
    public static final String HEADER_CALLER = "X-Internal-Caller";
    /** 답한 쪽의 이름 — 서명을 확인한 요청의 답에만 붙는다. 부른 쪽은 이것이 있는 답만 그 서비스의 답으로 읽는다. */
    public static final String HEADER_RESPONDER = "X-Internal-Responder";

    public static final String GATE = "idem-gate";
    public static final String HUB = "idem-hub";

    static final String PREFIX = "v2=";
    private static final String DOMAIN = "idem-internal-v2";
    private static final Pattern NAME = Pattern.compile("^[a-z0-9][a-z0-9-]{1,31}$");
    private static final Pattern NONCE = Pattern.compile("^[0-9a-f]{32}$");
    private static final Pattern SIG = Pattern.compile("^v2=[0-9a-f]{64}$");
    private static final Pattern TS = Pattern.compile("^[0-9]{1,12}$");

    private InternalSignature() {
    }

    /**
     * 보내는 쪽 — 요청에 실을 헤더 넷. 1회용 값은 부를 때마다 새로 만든다.
     *
     * @param pathAndQuery 보내는 그대로의 경로(쿼리가 있으면 {@code ?쿼리} 까지)
     * @param body         보내는 그대로의 본문. 없으면 빈 배열이나 null
     */
    public static Map<String, String> headers(byte[] secret, String caller, String receiver, String method, String pathAndQuery, byte[] body,
                                              Instant now) {
        long ts = now.getEpochSecond();
        String nonce = CryptoProviders.current().randomHex(16);
        Map<String, String> out = new LinkedHashMap<>();
        out.put(HEADER_CALLER, caller);
        out.put(HEADER_TS, Long.toString(ts));
        out.put(HEADER_NONCE, nonce);
        out.put(HEADER_SIG, compute(secret, caller, receiver, method, pathAndQuery, ts, nonce, body));
        return out;
    }

    /** 서명의 값({@code v2=…}). */
    public static String compute(byte[] secret, String caller, String receiver, String method, String pathAndQuery, long epochSecond, String nonce,
                                 byte[] body) {
        if (secret == null || secret.length == 0) throw new IllegalArgumentException("내부 서명의 비밀이 비어 있다");
        if (!wellFormedName(caller) || !wellFormedName(receiver)) throw new IllegalArgumentException("보낸 쪽 · 받는 쪽의 이름이 꼴에 맞지 않는다");
        if (!wellFormedNonce(nonce)) throw new IllegalArgumentException("1회용 값이 꼴에 맞지 않는다");
        String canonical = String.join("\n", DOMAIN, caller, receiver, method.toUpperCase(Locale.ROOT), pathAndQuery, Long.toString(epochSecond),
                nonce, HexFormat.of().formatHex(CryptoProviders.current().sha256(body == null ? new byte[0] : body)));
        return PREFIX + HexFormat.of().formatHex(CryptoProviders.current().hmacSha256(secret, canonical.getBytes(StandardCharsets.UTF_8)));
    }

    static boolean wellFormedName(String name) {
        return name != null && NAME.matcher(name).matches();
    }

    static boolean wellFormedNonce(String nonce) {
        return nonce != null && NONCE.matcher(nonce).matches();
    }

    static boolean wellFormedSig(String sig) {
        return sig != null && SIG.matcher(sig).matches();
    }

    /** @return 초. 꼴이 아니면 -1 */
    static long parseTs(String ts) {
        return ts != null && TS.matcher(ts).matches() ? Long.parseLong(ts) : -1L;
    }
}
