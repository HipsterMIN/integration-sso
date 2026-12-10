package io.github.hipstermin.idem.common.error;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

/**
 * 플랫폼 표준 오류 코드
 * 설계서 6.3 / 8.11 / 16.12절 참조
 *
 * <p>접두는 그 오류를 내는 모듈의 이름이다 — {@code E-HUB} · {@code E-GATE} · {@code E-REGISTRY}(authz 는 {@code AuthzErrorCode} 의
 * {@code E-AUTHZ}). 2.0(PR-2.0-3b)에서 1.x 의 옛 모듈 이름 접두(IDO · QS · IM · QIM)를 바꿨고 번호는 그대로다 —
 * 대응표는 {@code docs/naming.md} §5. 영역 접두({@code E-IDP} · {@code E-AGENCY} · {@code E-SSO-CAST} · {@code E-PROV} ·
 * {@code E-CONV} · {@code E-OPS})는 바뀌지 않았다. 상수 이름({@code IDO_…} · {@code IM_…} · {@code QS_…})은 안쪽 이름이라 그대로 둔다.
 */
@Getter
@RequiredArgsConstructor
public enum PlatformErrorCode {

    // ── gate 오류 (E-GATE-0xx) ─────────────────────────────────────────────────
    QS_AUTH_FAILED        ("E-GATE-001", HttpStatus.UNAUTHORIZED,   "인증에 실패했습니다."),
    QS_AUTH_LOCKED        ("E-GATE-002", HttpStatus.TOO_MANY_REQUESTS, "인증 잠금 상태입니다."),
    QS_PROVIDER_TIMEOUT   ("E-GATE-003", HttpStatus.GATEWAY_TIMEOUT,"외부 인증 사업자 응답 시간 초과."),

    // ── 브로커 오류 (E-IDP-4xx) — 비OIDC/반표준 정규화 경로 전용 ────────────
    // 설계서 §6.3.1 브로커 오류 코드 상세 정의 참조
    IDP_PROVIDER_UNAVAILABLE    ("E-IDP-401", HttpStatus.BAD_GATEWAY,          "인증 사업자 연결 불가."),
    IDP_RESPONSE_INVALID        ("E-IDP-402", HttpStatus.BAD_GATEWAY,          "인증 사업자 응답 형식 오류."),
    IDP_SIGNATURE_MISMATCH      ("E-IDP-403", HttpStatus.UNPROCESSABLE_ENTITY, "사업자 응답 서명 불일치."),
    // E-IDP-404: Provider Registry 미등록 providerCode — §24.4.1 체크리스트 항목
    IDP_PROVIDER_NOT_REGISTERED ("E-IDP-404", HttpStatus.NOT_FOUND,            "등록되지 않은 인증 사업자 코드입니다."),
    // E-IDP-405: Circuit Breaker OPEN 상태 (이전 E-IDP-404에서 변경)
    IDP_CIRCUIT_OPEN            ("E-IDP-405", HttpStatus.SERVICE_UNAVAILABLE,  "Circuit Breaker OPEN 상태 — 해당 인증 사업자 일시 차단."),
    // E-OPS-901: 외부 시스템 장애 (Retry-After 헤더 필수 — §17.5)
    OPS_EXTERNAL_SYSTEM_ERROR   ("E-OPS-901", HttpStatus.BAD_GATEWAY,          "외부 인증 사업자 장애."),

    // ── registry 오류 (E-REGISTRY-2xx) ───────────────────────────────────────────
    IM_USER_NOT_FOUND         ("E-REGISTRY-201", HttpStatus.NOT_FOUND,      "사용자 정본을 찾을 수 없습니다."),
    IM_USER_SUSPENDED         ("E-REGISTRY-202", HttpStatus.FORBIDDEN,      "정지 상태 사용자입니다."),
    IM_USER_WITHDRAWN         ("E-REGISTRY-203", HttpStatus.GONE,           "탈퇴한 사용자입니다."),
    IM_IDENTIFIER_CONFLICT    ("E-REGISTRY-204", HttpStatus.CONFLICT,       "인증수단 중복 매핑 오류."),
    IM_WITHDRAWAL_ALREADY     ("E-REGISTRY-205", HttpStatus.CONFLICT,       "이미 탈퇴 처리 중이거나 완료된 사용자입니다."),
    IM_WITHDRAWAL_NOT_ALLOWED ("E-REGISTRY-206", HttpStatus.FORBIDDEN,      "현재 상태에서 탈퇴가 허용되지 않습니다."),
    IM_CONSENT_NOT_FOUND      ("E-REGISTRY-207", HttpStatus.NOT_FOUND,      "동의 기록을 찾을 수 없습니다."),
    IM_CONSENT_VERSION_INVALID("E-REGISTRY-208", HttpStatus.CONFLICT,       "동의 버전이 유효하지 않습니다."),

    // ── 보호자 인증 오류 (E-REGISTRY-212~214) ───────────────────────────────────────
    IM_MINOR_GUARDIAN_REQUIRED  ("E-REGISTRY-212", HttpStatus.FORBIDDEN,    "14세 미만 회원은 보호자 동의가 필요합니다."),
    IM_GUARDIAN_NOT_FOUND       ("E-REGISTRY-213", HttpStatus.NOT_FOUND,    "보호자 정보를 찾을 수 없습니다."),
    IM_GUARDIAN_CONSENT_ALREADY ("E-REGISTRY-214", HttpStatus.CONFLICT,     "이미 보호자 동의가 완료된 계정입니다."),

    // ── 기업회원 전환 오류 (E-REGISTRY-215~217) ──────────────────────────────────────
    IM_BIZ_REG_INVALID          ("E-REGISTRY-215", HttpStatus.BAD_REQUEST,  "유효하지 않은 사업자등록번호 형식입니다."),
    IM_BIZ_REG_DUPLICATE        ("E-REGISTRY-216", HttpStatus.CONFLICT,     "이미 등록된 사업자등록번호입니다."),
    IM_BIZ_MEMBER_NOT_FOUND     ("E-REGISTRY-217", HttpStatus.NOT_FOUND,    "기업회원 정보를 찾을 수 없습니다."),

    // ── hub 오류 (E-HUB-1xx) ───────────────────────────────────────────────────
    IDO_TICKET_EXPIRED    ("E-HUB-101", HttpStatus.GONE,           "Handoff Ticket이 만료되었습니다."),
    IDO_TICKET_CONSUMED   ("E-HUB-102", HttpStatus.CONFLICT,       "이미 소비된 Ticket입니다."),
    IDO_TICKET_REVOKED    ("E-HUB-103", HttpStatus.GONE,           "취소된 Ticket입니다."),
    IDO_POLICY_REJECTED   ("E-HUB-104", HttpStatus.FORBIDDEN,      "정책 검증에서 거부되었습니다."),
    IDO_AUTH_LEVEL_INSUFFICIENT("E-HUB-105", HttpStatus.FORBIDDEN, "인증 수준이 부족합니다."),
    IDO_QIM_UNREACHABLE   ("E-HUB-106", HttpStatus.SERVICE_UNAVAILABLE, "Q-IM 조회 실패 — 안전 우선 거부."),
    // E-HUB-107: FE 세션 없음/만료 — P1 수정: Handoff 발급 시 feSession 쿠키 검증 실패
    IDO_SESSION_NOT_FOUND ("E-HUB-107", HttpStatus.UNAUTHORIZED,       "FE 세션이 없거나 만료되었습니다. 재인증 필요."),
    // E-HUB-108: Sprint α-2 / F4.1 — Handoff verify 시 HMAC 서명/AAD 검증 실패
    IDO_TICKET_SIGNATURE_INVALID("E-HUB-108", HttpStatus.UNAUTHORIZED, "Handoff Ticket 서명 검증 실패."),
    // ── 본인인증 SPI (docs/vendor-plugin-plan.md P1) ─────────────────────────
    IDO_AUTH_PROVIDER_UNKNOWN("E-HUB-109", HttpStatus.NOT_FOUND, "등록되지 않은 본인인증 제공자입니다."),
    IDO_AUTH_VERIFICATION_FAILED("E-HUB-110", HttpStatus.BAD_REQUEST, "본인인증에 실패했습니다."),
    // ── 범용화 S1 (docs/generalization-plan.md) ──────────────────────────────
    IDO_INVALID_INTEGRATION_TYPE("E-HUB-111", HttpStatus.BAD_REQUEST, "지원하지 않는 기관 연동 유형입니다."),
    IDO_PROVIDER_NOT_CONFIGURED("E-HUB-112", HttpStatus.SERVICE_UNAVAILABLE, "인증 제공자가 설정되지 않았습니다."),
    IDO_INVALID_TENANT_PROFILE("E-HUB-113", HttpStatus.BAD_REQUEST, "Service 프로파일 또는 Tenant 가 유효하지 않습니다."),
    // ── 범용화 S4 (식별자·속성 계약) ─────────────────────────────────────────
    IDO_REQUIRED_ATTRIBUTE_MISSING("E-HUB-114", HttpStatus.UNPROCESSABLE_ENTITY, "기관이 필수로 요구한 속성을 사용자에게서 얻을 수 없습니다."),
    IDO_SUBJECT_SCHEME_UNSUPPORTED("E-HUB-115", HttpStatus.SERVICE_UNAVAILABLE, "기관 프로파일이 지정한 주체 식별자 스킴을 이 설치본이 지원하지 않습니다."),

    // ── 범용화 D2 (fail-secure: 외부 의존 실패 = 거부 + 감사) ────────────────
    IDO_DEPENDENCY_UNAVAILABLE("E-HUB-116", HttpStatus.SERVICE_UNAVAILABLE, "필수 의존 시스템(Redis·서명키 등) 장애 — 안전 우선 거부."),
    IDO_AUTHZ_UNAVAILABLE("E-HUB-117", HttpStatus.SERVICE_UNAVAILABLE, "인가 서비스(idem-authz) 조회 실패 — 안전 우선 거부."),
    IDO_IDENTITY_UNRESOLVED("E-HUB-118", HttpStatus.UNPROCESSABLE_ENTITY, "주체 식별자를 확인할 수 없어 세션을 발급하지 않습니다."),
    IDO_SESSION_UNAVAILABLE("E-HUB-119", HttpStatus.SERVICE_UNAVAILABLE, "FE 세션 저장소 장애 — 세션을 발급하지 않습니다."),
    IDO_ASSIGNMENT_REQUIRED("E-HUB-120", HttpStatus.FORBIDDEN, "이 서비스에 할당되지 않은 사용자입니다 — 관리자 할당 또는 셀프 가입이 필요합니다."),
    /** S6: 연동 유형이 요청한 경로와 맞지 않음 — 예: OIDC_RP 기관에 Handoff 티켓 발급 요청. */
    IDO_PROTOCOL_MISMATCH("E-HUB-121", HttpStatus.BAD_REQUEST, "이 서비스의 연동 유형은 요청한 경로를 지원하지 않습니다."),
    // 122 번(1.x 의 Keycloak client 프로비저닝 실패)은 2.0 에서 없어졌다 — client 는 프로파일 그 자체라 만들다 실패할 것이 없다. 번호는 비워 둔다
    /** 표준 OIDC 의 판정에서 client_id 가 OIDC_RP 서비스와 대응하지 않음. */
    IDO_OIDC_CLIENT_UNKNOWN("E-HUB-123", HttpStatus.FORBIDDEN, "표준 OIDC(OIDC_RP) 서비스의 클라이언트가 아닙니다."),
    // 1.1 동의 카탈로그 (플랜 §5 #8) — 코어 로그인 프런트가 콜백 error 로 돌려준다 (E-HUB-124 는 비워 둔다)
    IDO_CONSENT_DECLINED("E-HUB-125", HttpStatus.FORBIDDEN, "사용자가 필수 동의를 거부했습니다."),
    /** 1.1.1 G1-4: 웹훅 엔드포인트가 등록되지 않은 기관에 서명 비밀 회전을 요청. */
    IDO_WEBHOOK_NOT_CONFIGURED("E-HUB-126", HttpStatus.NOT_FOUND, "이 기관에는 웹훅 엔드포인트가 등록되지 않았습니다."),
    /** 1.1.1 G1-3: 관리 콘솔 할당 관리 — 인가 서비스(idem-authz)의 거부를 상태 그대로 옮긴다(detail 에 authz 코드·메시지). */
    IDO_AUTHZ_NOT_FOUND("E-HUB-127", HttpStatus.NOT_FOUND, "인가 서비스에 해당 역할·할당이 없습니다."),
    IDO_AUTHZ_CONFLICT("E-HUB-128", HttpStatus.CONFLICT, "인가 서비스가 요청을 거부했습니다(중복·부여 불가)."),
    IDO_AUTHZ_REJECTED("E-HUB-129", HttpStatus.BAD_REQUEST, "인가 서비스가 요청을 거부했습니다."),
    // S7 관리자 인증 (E-HUB-13x)
    ADMIN_UNAUTHENTICATED("E-HUB-130", HttpStatus.UNAUTHORIZED, "관리자 인증이 필요합니다."),
    ADMIN_FORBIDDEN("E-HUB-131", HttpStatus.FORBIDDEN, "이 관리 작업을 수행할 권한이 없습니다."),
    ADMIN_LOGIN_FAILED("E-HUB-132", HttpStatus.UNAUTHORIZED, "관리자 로그인에 실패했습니다."),
    ADMIN_LOCKED("E-HUB-133", HttpStatus.LOCKED, "관리자 계정이 잠겨 있습니다."),
    ADMIN_MFA_REQUIRED("E-HUB-134", HttpStatus.UNAUTHORIZED, "2단계 인증이 필요합니다."),
    ADMIN_PASSWORD_POLICY("E-HUB-135", HttpStatus.BAD_REQUEST, "비밀번호 정책을 만족하지 않습니다."),
    ADMIN_LAST_SYSTEM_ADMIN("E-HUB-136", HttpStatus.CONFLICT, "마지막 활성 시스템관리자는 낮추거나 비활성화할 수 없습니다."),
    ADMIN_PASSWORD_CHANGE_REQUIRED("E-HUB-137", HttpStatus.FORBIDDEN, "비밀번호를 먼저 변경해야 합니다."),
    ADMIN_NOT_FOUND("E-HUB-138", HttpStatus.NOT_FOUND, "관리자를 찾을 수 없습니다."),
    ADMIN_CONFLICT("E-HUB-139", HttpStatus.CONFLICT, "이미 있는 관리자입니다."),

    // 1.1 AI 운영 보조 (E-HUB-14x) — 선택 컨테이너. 인증 경로에는 없다
    AI_DISABLED("E-HUB-140", HttpStatus.NOT_FOUND, "AI 운영 보조가 이 설치본에서 꺼져 있습니다."),
    AI_UPSTREAM_FAILED("E-HUB-141", HttpStatus.BAD_GATEWAY, "LLM 호출에 실패했습니다."),
    AI_OUTPUT_INVALID("E-HUB-142", HttpStatus.BAD_GATEWAY, "LLM 응답을 해석할 수 없습니다."),
    AI_INVALID_INPUT("E-HUB-143", HttpStatus.BAD_REQUEST, "AI 요청이 올바르지 않습니다."),

    // 2.0 이용자용 아이디 · 비밀번호 계정 (E-HUB-15x) — 계정 관리. 로그인의 코드는 인증 수단(2f-2)과 함께 온다
    LOCAL_ACCOUNT_NOT_FOUND("E-HUB-150", HttpStatus.NOT_FOUND, "이용자 계정을 찾을 수 없습니다."),
    LOCAL_ACCOUNT_CONFLICT("E-HUB-151", HttpStatus.CONFLICT, "이미 있는 이용자 계정입니다."),
    LOCAL_ACCOUNT_INVALID("E-HUB-152", HttpStatus.BAD_REQUEST, "이용자 계정 요청이 올바르지 않습니다."),
    LOCAL_ACCOUNT_PASSWORD_POLICY("E-HUB-153", HttpStatus.BAD_REQUEST, "비밀번호 정책을 만족하지 않습니다."),

    // ── 기관 오류 (E-AGENCY-3xx) ─────────────────────────────────────────────
    AGENCY_NOT_REGISTERED ("E-AGENCY-301", HttpStatus.FORBIDDEN,   "등록되지 않은 기관 코드입니다."),
    AGENCY_CODE_MISMATCH  ("E-AGENCY-302", HttpStatus.FORBIDDEN,   "기관 코드 불일치."),
    AGENCY_KEY_INVALID    ("E-AGENCY-303", HttpStatus.UNAUTHORIZED, "기관 API Key 인증 실패."),
    AGENCY_CALLBACK_BLOCKED("E-AGENCY-304", HttpStatus.FORBIDDEN,  "허용되지 않은 콜백 URL."),
    AGENCY_MAINTENANCE    ("E-AGENCY-305", HttpStatus.SERVICE_UNAVAILABLE, "기관 점검 시간입니다."),
    AGENCY_RATE_LIMIT_EXCEEDED("E-AGENCY-306", HttpStatus.TOO_MANY_REQUESTS, "요청 한도를 초과했습니다."),
    AGENCY_NOT_FOUND      ("E-AGENCY-307", HttpStatus.NOT_FOUND,   "기관을 찾을 수 없거나 비활성 상태입니다."),

    // ── 전환(Conversion) 오류 (E-CONV-6xx) — GUIDE-002 signed_request 방식 ────
    CONVERSION_SIGNATURE_INVALID("E-CONV-601", HttpStatus.UNAUTHORIZED,  "전환 요청 JWT 서명 검증 실패 — 기관 API Key 불일치."),
    CONVERSION_REQUEST_EXPIRED  ("E-CONV-602", HttpStatus.GONE,          "전환 요청이 만료되었습니다 (5분 초과). 기관 시스템에서 재시도하세요."),
    CONVERSION_SESSION_NOT_FOUND("E-CONV-603", HttpStatus.NOT_FOUND,     "전환 세션을 찾을 수 없거나 만료되었습니다."),

    // ── Cross-Agency SSO — CAST 토큰 오류 (E-SSO-CAST-4xx) ──────────────────
    // Sprint 13 신규: 기관 간 SSO 1회성 토큰 검증 오류 (§13.3)
    SSO_CAST_EXPIRED          ("E-SSO-CAST-401", HttpStatus.GONE,                  "CAST 토큰이 만료되었습니다."),
    SSO_CAST_CONSUMED         ("E-SSO-CAST-402", HttpStatus.CONFLICT,              "이미 사용된 CAST 토큰입니다."),
    SSO_CAST_AGENCY_MISMATCH  ("E-SSO-CAST-403", HttpStatus.FORBIDDEN,            "CAST 토큰의 대상 기관이 일치하지 않습니다."),
    SSO_CAST_SIGNATURE_INVALID("E-SSO-CAST-404", HttpStatus.UNAUTHORIZED,         "CAST 토큰 서명 검증에 실패했습니다."),
    SSO_CAST_SESSION_NOT_FOUND("E-SSO-CAST-405", HttpStatus.UNAUTHORIZED,         "유효한 FE 세션이 없습니다. 재인증이 필요합니다."),
    SSO_CAST_ISSUE_FAILED     ("E-SSO-CAST-406", HttpStatus.INTERNAL_SERVER_ERROR, "CAST 토큰 발급 중 오류가 발생했습니다."),

    // ── 프로비저닝 오류 (E-PROV-5xx) ─────────────────────────────────────────
    // Sprint 14 신규: 전 기관 프로비저닝 관련 오류 (§14.3)
    PROV_AGENCY_ENDPOINT_NOT_FOUND("E-PROV-501", HttpStatus.NOT_FOUND,             "기관 엔드포인트가 등록되지 않았습니다."),
    PROV_OUTBOX_DEAD_LETTER       ("E-PROV-502", HttpStatus.INTERNAL_SERVER_ERROR,  "프로비저닝 최대 재시도 초과 — DEAD_LETTER."),
    PROV_IDEMPOTENCY_CONFLICT     ("E-PROV-503", HttpStatus.CONFLICT,              "중복 프로비저닝 요청 (멱등 키 충돌)."),
    PROV_INBOUND_REJECTED         ("E-PROV-504", HttpStatus.UNPROCESSABLE_ENTITY,  "기관 인바운드 데이터 검증 실패.");

    private final String code;
    private final HttpStatus httpStatus;
    private final String defaultMessage;
}
