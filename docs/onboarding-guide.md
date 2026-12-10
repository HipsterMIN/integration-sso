# 기관(서비스) 온보딩 가이드 — 프로파일 작성 → 검증 → 시험 → 승인

> S9 PR-3. **운영기관 관리자**가 새 연동기관(Service)을 Idem 에 붙이는 절차다. 기관 담당자용 설명은 `docs/sso-agency-integration-guide.md`, 관리자 인증·역할은 `docs/admin-auth.md`, 프로파일 스키마는 관리 콘솔의 "스키마" 또는 `GET /api/v1/admin/services/profile-schema`.
> 원칙: **코드 수정 없이 프로파일(설정)로 수용한다.** 프로파일로 안 되는 요구는 `docs/requirements-checklist.md` 의 "안 되는 것" 표에서 먼저 확인한다.

## 0. 한눈에

| 단계 | 누가 | 어디서 | 결과 |
|---|---|---|---|
| 1 작성 | POLICY_ADMIN(또는 SYSTEM_ADMIN) | 관리 콘솔 → 서비스 → 새 서비스 / `PUT /api/v1/admin/services/{code}/profile` | 프로파일 저장(`service.status=INACTIVE`) |
| 2 검증 | 같은 사람 | 저장 응답 + 정책 시뮬레이션 + OIDC client 상태 | 스키마 오류 0, 시뮬레이션 기대대로, client 상태 정상 · secret 발급 |
| 3 시험 | 기관 개발팀 + 운영기관 | 시험용 issuer/client 로 기관 RP(또는 `idem-tenant-sample`) 로그인 | 로그인·속성·로그아웃·거부 사례 확인 |
| 4 승인 | SYSTEM_ADMIN | `service.status=ACTIVE` 로 저장(사유 기록) | 실사용자 트래픽 허용, 감사에 남음 |

상태는 두 가지뿐이다: `INACTIVE`(작성·시험 중, 실 로그인 거부) / `ACTIVE`(운영). **`service.status` 를 생략하면 스키마 기본값 `ACTIVE`** 다 — 온보딩 중에는 반드시 `INACTIVE` 를 적는다. 별도 "승인 대기" 상태는 두지 않고 **ACTIVE 전환 권한을 SYSTEM_ADMIN 에게만** 둔다(역할은 §5).

## 1. 작성

### 1.1 기관에서 받아 둘 것 (`sso-agency-integration-guide.md` §4)

- 연동 방식: 표준 OIDC(`OIDC_RP`, 권장) / Handoff 계열(`DIRECT`·`BRIDGE`·`APACHE_GATE`·`INTERNAL_SSO`) / 레거시 WAS 는 Handoff(콜백 서블릿 + verify) 또는 표준 OIDC(에이전트는 1.0 연동 수단 아님, 별도 저장소)
- `OIDC_RP`: redirect URI 목록, 로그아웃 뒤 돌아갈 URI, 백채널 로그아웃 수신 URI(선택), client 인증 방식
- 필요한 사용자 속성과 기관 필드명(`identity.attributes` · `attributeMapping`), 주체 식별자 스킴(`identity.subjectScheme`, 기본 `PAIRWISE_HMAC` = 기관별 가명)
- 인증 수준(`policy.minAuthLevel` L1/L2/L3), 허용 본인확인 제공자, 세션(시간·동시 수), 점검 시간, 접근 대상(전원 / 할당된 사용자만 `policy.assignment`)
- 표시 정보(`ui.brandName`·`logoUrl`), 호출 한도(`limits.tps`·`daily`)
- 소속 Tenant(운영기관이 여러 Realm 을 두는 경우)

### 1.2 콘솔에서

관리 콘솔(`{IDEM_PUBLIC_URL_CONSOLE}`) → **서비스 → 새 서비스**. 폼은 스키마에서 만들어지므로 필수 항목(`schemaVersion`·`service`·`protocol`·`policy`)이 비면 저장되지 않는다. **`service.status` 는 `INACTIVE` 로 둔다.** 저장 사유(`X-Change-Reason`)에 접수 번호·담당자를 적는다.

### 1.3 API 로 (자동화·대량 온보딩)

```bash
# 관리자 세션 (2단계 포함) — scripts/lib/admin-login.sh 가 쿠키를 돌려준다
SID=$(HUB_URL=https://hub.example.org IDEM_ADMIN_PASSWORD='…' IDEM_ADMIN_TOTP_SECRET='…' scripts/lib/admin-login.sh)   # 스크립트는 HUB_URL·IDEM_ADMIN_PASSWORD(·TOTP 비밀)를 읽는다
curl -sS -X PUT "https://hub.example.org/api/v1/admin/services/AGENCY01/profile" \
  -H "Cookie: idemAdminSid=$SID" -H "X-Requested-With: XMLHttpRequest" \
  -H "Content-Type: application/json" -H "X-Change-Reason: 온보딩 접수 2026-0042" \
  --data-binary @agency01.profile.json
```

최소 `OIDC_RP` 프로파일 예:

```json
{
  "schemaVersion": 1,
  "service":  { "code": "AGENCY01", "name": "기관01 민원포털", "status": "INACTIVE", "tenant": "DEFAULT" },
  "protocol": { "type": "OIDC_RP",
                "oidc": { "redirectUris": ["https://portal.agency01.example/login/callback"],
                          "postLogoutRedirectUris": ["https://portal.agency01.example/"],
                          "backchannelLogoutUri": "https://portal.agency01.example/bc-logout",
                          "clientAuthMethod": "CLIENT_SECRET_BASIC" } },
  "identity": { "subjectScheme": "PAIRWISE_HMAC", "attributes": ["name", "mobile"], "attributeMapping": { "name": "userNm" } },
  "policy":   { "minAuthLevel": "L2", "allowedProviders": ["MOCK"], "session": { "idleMinutes": 30, "absoluteMinutes": 480, "concurrent": 1 },
                "maintenance": [ { "dayOfWeek": "SUN", "startTime": "02:00", "endTime": "04:00" } ] },
  "limits":   { "tps": 50, "daily": 100000 },
  "ui":       { "brandName": "기관01" }
}
```

키 이름과 허용값은 스키마가 기준이다(콘솔 "스키마" 탭). 위 예의 `session`·`limits` 값은 기관 요구대로.

## 2. 검증

| 검사 | 방법 | 통과 기준 |
|---|---|---|
| 스키마 | `PUT` 응답 | `200` + 저장된 프로파일. `400`(스키마 위반) 이면 응답의 오류 목록대로 고친다. 모르는 키도 `400` 이다(모든 객체가 `additionalProperties: false`) — 오타를 의심한다 |
| Tenant 범위 | `PUT` 응답 | `403 E-HUB-131` 이면 관리자의 Tenant 범위 밖 — SYSTEM_ADMIN 이 하거나 Tenant 를 바꾼다 |
| OIDC client | 콘솔 서비스 상세 → 표준 OIDC client / `GET …/{code}/oidc-client` | `provisioned=true`, `clientId` 가 서비스 코드, `issuer` 가 공개 gate URL(경로 없이). 표준 OIDC 의 client 는 프로파일 그 자체다(2.0) — 저장하면 곧 client 이고 따로 만들어지는 것이 없다. 저장이 바깥 장애로 되돌려지는 일(1.2 의 프로비저닝 실패 `503`)도 없다 |
| client secret | `POST …/{code}/oidc-client/secret` (발급 · 회전) | **저장한 뒤 한 번은 발급해야 한다** — 발급 전의 client 는 토큰을 받지 못한다(상태의 `secretIssued=false`, 콘솔 카드의 "없음"). hub 가 만든 값이 응답에 **한 번만** 나오고 hub 에는 해시만 남는다. 기관에 안전한 경로로 전달하고 기록하지 않는다. 운영 중에 바꿀 때 `?overlapHours=24` 를 주면 옛 secret 을 그 시간만큼 함께 받는다(0~168, 기본 0 = 그 자리에서 끝낸다) |
| 정책 시뮬레이션 | 콘솔 서비스 상세 → 시뮬레이션 / `POST …/{code}/policy/simulate` body `{authLevel, providerCode, userStatus, at, assigned}` | 기대 사례가 `allowed=true`, 거부 사례(낮은 인증 수준·점검 시간·미할당·허용 외 제공자)가 `allowed=false` 이고 `decisions` 에 그 규칙이 보인다 |
| Discovery | `curl {gate}/.well-known/openid-configuration` | `issuer` 가 공개 gate URL(경로 없이). 기관 RP 에 이 주소를 준다 |

## 3. 시험

1. **기관 RP 설정**: issuer `{gate}`(경로 없이), `client_id` = 서비스 코드, secret, PKCE S256 필수(기본). 기관의 RP 가 PKCE 를 보낼 수 없을 때만 프로파일에 `"requirePkce": false` 를 적는다(`protocol.oidc` — 그 서비스에서도 RP 가 보낸 PKCE 는 검증한다). scope 는 `openid`(와 `profile`)만 받는다 — 다른 값(`email` 등)은 `invalid_scope` 로 돌아간다. 표준 라이브러리(Spring Security OAuth2 Client 등)면 그대로 된다. 참고 구현은 `idem-tenant-sample`(표준 RP). 1.2 의 issuer(`{gate}/realms/idem`)와 client_id(`idem-svc-{code}`)는 쓰지 않는다.
2. **시험 사용자**: 설치본 검증 단계처럼 Mock 본인확인 제공자(`IDEM_PLUGINS_MOCK_AUTH_ENABLED=true`, 시험 환경에서만)를 `policy.allowedProviders` 에 넣어 로그인한다. KR 에디션은 NICE 시험 계정.
3. **확인 항목**
   - 로그인 → RP 가 받은 `sub`(`subjectScheme` 대로: 가명 / 이메일 / 외부 sub)와 `idem_*` 클레임(요청한 속성만, 마스킹 규칙대로)
   - 거부: `INACTIVE` 상태의 서비스는 없는 client 로 다뤄 **authorize 단계에서 `400`** 으로 끝난다. 인증 수준 미달·미할당(`policy.assignment` 사용 시)·점검 시간은 **로그인에서** 판정한다 — 코드가 나가지 않고 RP 의 콜백으로 `error=access_denied` 가 돌아온다(`error_description` 의 첫 낱말이 `E-HUB-1xx`). 로그인 뒤에 막힌 사용자는 토큰 갱신에서 `invalid_grant`
   - 로그아웃: RP 로그아웃 → `end_session_endpoint` → Idem 세션 종료(SLO)와 그 세션의 토큰 폐기, 백채널 로그아웃 URI 가 있으면 수신 확인
   - 한도(1.0.1): `limits.tps`/`daily` 를 넘기면 Handoff 발급은 `429 E-AGENCY-306`, 표준 OIDC 는 로그인에서 세어 넘기면 RP 의 콜백으로 `error=temporarily_unavailable`. 생략하면 설치본 기본 200 tps · 1,000,000/일
   - 감사: 콘솔 감사 → 서비스 코드로 검색하면 위 행위가 모두 있다(`ADMIN_*` 와 인증 이벤트)
4. 시험 뒤 Mock 제공자를 끄고(운영 환경에 켜지 않는다), 시험 중 만든 client secret 은 승인 전에 **한 번 더 회전**한다.

## 4. 승인

SYSTEM_ADMIN 이 콘솔에서 `service.status=ACTIVE` 로 바꿔 저장한다(사유: 승인 회의·접수 번호). 이 저장이 곧 승인 기록이다 — 감사 `ADMIN_*` 이벤트에 누가·언제·무엇을 바꿨는지 남고, `GET …/{code}/profile` 로 현재 프로파일을 언제든 본다. 승인 뒤 바뀌는 것:

- 기관 RP 의 실 로그인이 허용된다(`INACTIVE` 거부 해제)
- 기관에 통보: issuer·client_id·(회전한) secret·백채널 로그아웃 동작·문의 창구

프로파일을 나중에 고칠 때도 같은 `PUT` 이다. 큰 변경(주체 스킴·프로토콜 유형)은 사용자 식별자가 바뀌므로 기관과 합의한 뒤 **점검 시간(`policy.maintenance`)** 안에 한다.

## 5. 역할

| 역할 | 할 수 있는 것 |
|---|---|
| `SYSTEM_ADMIN` | 전부 — 승인(ACTIVE 전환), Tenant·관리자 관리, 모든 Tenant 의 서비스 |
| `POLICY_ADMIN` | 자기 Tenant 의 서비스 프로파일 작성·수정·시뮬레이션·client secret 회전. ACTIVE 전환은 운영 규칙으로 SYSTEM_ADMIN 에게 넘긴다(현재 코드는 역할로 막지 않는다 — 1.0 API 동결 때 강제 여부 결정) |
| `AUDITOR` | 읽기·감사 조회만 |

## 6. 흔한 문제

| 증상 | 원인 | 조치 |
|---|---|---|
| RP 의 토큰 요청이 `401 invalid_client` | secret 을 발급하지 않았다(콘솔 카드 "없음") · 회전한 뒤 옛 secret 을 쓰고 있다 | 콘솔에서 발급하고 기관에 다시 전달한다. 바꿀 시간을 주려면 `overlapHours` |
| authorize 가 `400` | client_id 가 서비스 코드가 아니다(1.2 의 `idem-svc-{code}` 는 쓰지 않는다) · 서비스가 `INACTIVE` · 프로파일에 없는 `redirect_uri` | 콘솔의 표준 OIDC client 상태와 프로파일의 `redirectUris` 확인 |
| RP 에서 `access_denied` | 인증 수준 미달, 미할당, 점검 시간 (서비스 `INACTIVE` 는 authorize 단계 `400`) | 시뮬레이션으로 어느 규칙인지 확인 |
| `sub` 가 `GUEST` | `subjectScheme` 이 EMAIL/PHONE/EXTERNAL_SUB 인데 그 스킴으로 등록되지 않은 사용자 | 스킴을 `PAIRWISE_HMAC` 으로 두거나 기관 측 첫 로그인 연결 안내 |
| 속성이 비어 있다 | `identity.attributes` 에 없거나 사용자에게 값이 없음(`E-HUB-114`) | 필수 속성을 줄이거나 제공자를 바꾼다 |
