package io.github.hipstermin.idem.gate.issuer.audit;

import io.github.hipstermin.idem.common.util.UuidV7;
import io.github.hipstermin.idem.gate.issuer.login.UserLogin;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 발급 엔진에서 난 사건 하나 — hub 의 감사 기록 한 줄이 된다(2.0 PR-2.0-2e-4a, {@code docs/oidc-issuer-design.md} §7).
 *
 * <p><b>토큰도 토큰의 해시도 싣지 않는다.</b> 싣는 것은 누가(이용자의 플랫폼 ID 또는 client) · 어느 서비스에(client) · 무엇을(사건 이름) ·
 * 어떻게 됐는가(성공/실패와 까닭)이고, 세션을 잇는 {@code sid} 와 인가 상태의 id 다.
 *
 * @param id           사건의 id. hub 감사 행의 {@code audit_id} 가 된다 — 같은 사건을 두 번 보내도 한 번만 들어간다.
 *                     <b>난 시각으로 만든 UUID v7 이다</b>: hub 의 감사 행은 id 가 시간 순서이고 이상 탐지가 그 순서로 읽는다.
 *                     시각과 무관한 id 를 넘기면 그 읽기가 건너뛴다(hub 는 그런 id 를 받지 않는다)
 * @param occurredAt   사건이 난 시각(보낸 시각이 아니다). 밀리초까지다
 * @param action       사건 이름({@code OIDC_…})
 * @param success      성공인가
 * @param actorType    {@link #USER} · {@link #CLIENT} · {@link #SYSTEM}
 * @param actorId      이용자의 플랫폼 ID, client 의 id, 또는 {@code idem-gate}
 * @param resourceType 대상의 종류({@link #AUTHORIZATION} · {@link #SESSION}) — 없을 수 있다
 * @param resourceId   대상의 id(인가 상태의 id · {@code sid})
 * @param clientId     서비스 코드(= client_id). hub 감사의 기관 코드 자리에 들어간다
 * @param sourceIp     요청이 온 주소 — 요청 밖에서 난 사건(세션 종료 · Back-Channel 배달)에는 없다
 * @param detail       실패의 까닭 같은 짧은 글
 * @param metadata     그 밖의 것(요청 종류 · 오류 코드 · 건수 등)
 */
public record IssuerAuditEvent(String id, Instant occurredAt, String action, boolean success, String actorType, String actorId,
                               String resourceType, String resourceId, String clientId, String sourceIp, String detail,
                               Map<String, Object> metadata) {

    // ── 사건 이름 ─────────────────────────────────────────────────────────
    /** 인가 코드를 토큰으로 바꿨다(로그인 하나가 서비스 하나에 닿았다). refresh 로 다시 받은 것은 적지 않는다 — 양이 많고 새 사실이 아니다. */
    public static final String TOKEN_ISSUED = "OIDC_TOKEN_ISSUED";
    /** client 인증에 실패했다(틀린 secret · 모르는 client · 프로파일이 고르지 않은 인증 방식) — 토큰 · introspect · revoke 어디서든. */
    public static final String CLIENT_AUTH_FAILED = "OIDC_CLIENT_AUTH_FAILED";
    /** 토큰 요청을 거절했다 — 모르거나 끝난 코드 · refresh 토큰, 틀린 verifier, hub 의 재판정 거부. */
    public static final String TOKEN_DENIED = "OIDC_TOKEN_DENIED";
    /** 회전으로 물러난 refresh 토큰이 다시 왔다 — 탈취 신호로 보고 그 인가 상태를 폐기했다. */
    public static final String REFRESH_TOKEN_REUSED = "OIDC_REFRESH_TOKEN_REUSED";
    /** RP 가 토큰을 폐기했다(RFC 7009). */
    public static final String TOKEN_REVOKED = "OIDC_TOKEN_REVOKED";
    /** 세션이 끝나 그 세션의 인가 상태를 폐기했다. */
    public static final String SESSION_TOKENS_REVOKED = "OIDC_SESSION_TOKENS_REVOKED";
    /** 세션이 끝난 것을 RP 에 알렸다 / 알리지 못하고 포기했다(Back-Channel Logout). */
    public static final String BACKCHANNEL_LOGOUT = "OIDC_BACKCHANNEL_LOGOUT";

    // ── 주체 · 대상 ───────────────────────────────────────────────────────
    public static final String USER = "USER";
    /** client(기관 서비스). hub 감사의 주체 유형 이름을 그대로 쓴다. */
    public static final String CLIENT = "AGENCY";
    public static final String SYSTEM = "SYSTEM";
    public static final String AUTHORIZATION = "OIDC_AUTHORIZATION";
    public static final String SESSION = "SESSION";
    public static final String GATE = "idem-gate";

    public IssuerAuditEvent {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("id 가 없다");
        if (occurredAt == null) throw new IllegalArgumentException("occurredAt 이 없다");
        if (action == null || action.isBlank()) throw new IllegalArgumentException("action 이 없다");
        if (actorType == null || actorType.isBlank()) throw new IllegalArgumentException("actorType 이 없다");
        metadata = metadata == null ? Map.of() : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(metadata));
    }

    /** 이용자에 관한 사건 — 주체는 이용자(플랫폼 ID)다. {@code sid} 는 metadata 에 넣는다. */
    public static Builder of(String action, Instant occurredAt, UserLogin login) {
        Builder builder = new Builder(action, occurredAt);
        builder.actorType = USER;
        builder.actorId = login.userId();
        builder.clientId = login.serviceCode();
        builder.metadata.put("sid", login.sid());
        return builder;
    }

    /** client 가 한 일(또는 하려다 거절된 일) — 이용자를 알 수 없는 사건. */
    public static Builder ofClient(String action, Instant occurredAt, String clientId) {
        Builder builder = new Builder(action, occurredAt);
        builder.actorType = CLIENT;
        builder.actorId = clientId;
        builder.clientId = clientId;
        return builder;
    }

    /** gate 가 스스로 한 일 — 요청 밖에서 난 사건. */
    public static Builder ofSystem(String action, Instant occurredAt, String clientId) {
        Builder builder = new Builder(action, occurredAt);
        builder.actorType = SYSTEM;
        builder.actorId = GATE;
        builder.clientId = clientId;
        return builder;
    }

    /** 사건을 조립한다. */
    public static final class Builder {
        private final String action;
        private final Instant occurredAt;
        private boolean success = true;
        private String actorType;
        private String actorId;
        private String resourceType;
        private String resourceId;
        private String clientId;
        private String sourceIp;
        private String detail;
        private final Map<String, Object> metadata = new LinkedHashMap<>();

        private Builder(String action, Instant occurredAt) {
            this.action = action;
            this.occurredAt = occurredAt.truncatedTo(ChronoUnit.MILLIS);     // id 의 시각과 같게 — DB 를 거쳐도 달라지지 않는다
        }

        public Builder failure(String why) {
            this.success = false;
            this.detail = why;
            return this;
        }

        public Builder detail(String text) {
            this.detail = text;
            return this;
        }

        public Builder authorization(String authorizationId) {
            this.resourceType = AUTHORIZATION;
            this.resourceId = authorizationId;
            return this;
        }

        public Builder session(String sid) {
            this.resourceType = SESSION;
            this.resourceId = sid;
            return this;
        }

        public Builder sourceIp(String ip) {
            this.sourceIp = ip;
            return this;
        }

        /** null 은 넣지 않는다. */
        public Builder with(String key, Object value) {
            if (value != null) metadata.put(key, value);
            return this;
        }

        public IssuerAuditEvent build() {
            return new IssuerAuditEvent(UuidV7.generateAt(occurredAt), occurredAt, action, success, actorType, actorId, resourceType, resourceId,
                    clientId, sourceIp, detail, metadata);
        }
    }
}
