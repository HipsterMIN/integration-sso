# 기관 요구사항 수용 체크리스트

> S9 PR-3. `docs/generalization-plan.md` §4 의 수용 매트릭스를 **온보딩 때 하나씩 지워 나가는 체크리스트**로 옮겼다. 기관의 요구를 왼쪽에서 찾고, 프로파일 키(`docs/onboarding-guide.md`)로 적은 뒤, "확인" 열의 방법으로 시험한다. 프로파일로 안 되는 것은 §3 에 솔직하게 적었다.
> 원칙: 설정(프로파일) → 코어 규칙/핸들러 추가(마이너 버전) → 에디션 플러그인. **코어 코드 분기는 마지막 수단.**

## 1. 프로파일로 수용되는 요구

| ☐ | 기관 요구 | 프로파일 | 확인 |
|---|---|---|---|
| ☐ | "OIDC 로 붙겠다" | `protocol.type=OIDC_RP` + `protocol.oidc.*` | Discovery → RP 로그인 |
| ☐ | "Handoff(티켓) 방식으로 붙겠다" | `protocol.type=DIRECT\|BRIDGE\|APACHE_GATE\|INTERNAL_SSO`, `protocol.endpoints`. 브라우저 진입은 1.1 코어 로그인 프런트 `GET {hub}/api/v1/handoff/login?service=&callback=&state=`(개발자 가이드 §6.1) | `idem-tenant-sample` `/agency/login` · 스모크 ⑦b |
| ☐ | "레거시 WAS 라 코드 수정이 어렵다" | Handoff 프로파일(`DIRECT`) + 콜백 서블릿 1개에서 verify 호출, 또는 `APACHE_GATE`(웹서버 단). `idem-agent` 는 1.0.x 서버에 검증 API 가 없어 **미지원**(1.1 에서 별도 저장소로 분리) | `docs/sso-agency-developer-guide.md` §6·§10 |
| ☐ | "본인인증은 NICE 만 / 간편인증도" | `policy.allowedProviders` (제공자 코드) | 시뮬레이션 `providerCode` |
| ☐ | "L3(전자서명) 필수" / "재인증 규칙" | `policy.minAuthLevel`, `policy.rules[]` | 시뮬레이션 `authLevel` |
| ☐ | "이름은 마스킹 없이, 전화번호는 뒷자리만" | `identity.attributes[{name, masking, required}]` | RP 가 받은 클레임 |
| ☐ | "우리 필드명은 `userNm`" | `identity.attributeMapping` | 클레임 키 |
| ☐ | "CI 를 못 받는다 / 이메일로 식별" | `identity.subjectScheme=EMAIL\|PHONE\|EXTERNAL_SUB` (CI 는 registry 밖으로 안 나간다) | `sub` 값 · 미등록 사용자는 GUEST |
| ☐ | "사용자 식별자를 다른 기관과 공유하지 말 것" | `identity.subjectScheme=PAIRWISE_HMAC`(기본) | 두 기관의 `sub` 가 다르다 |
| ☐ | "세션 30분, 동시 1개" | `policy.session.idleMinutes/absoluteMinutes/concurrent` | 두 브라우저로 그 서비스에 로그인 — 먼저 들어온 쪽의 토큰 갱신이 거부된다(Idem 의 로그인 세션은 남는다. 2.0) |
| ☐ | "점검 시간에는 차단" | `policy.maintenance[]` | 시뮬레이션 `at` |
| ☐ | "콜백은 우리 도메인만, mTLS, IP 제한" | 콜백 주소는 `protocol.endpoints.callbackWhitelist` · `protocol.oidc.redirectUris` 로 대조한다. **mTLS 와 IP 제한은 제품에 없다** — 프로파일의 `protocol.security`(`ipAllowlist` · `mtlsRequired`)는 선언만 있고 동작이 없어 2.0 에서 뺐다(PR-2.0-4a). 필요하면 앞단(리버스 프록시 · Ingress)에서 건다 | 다른 redirect_uri 로 400 |
| ☐ | "초당 50건 제한" | `limits.tps`, `limits.daily` | 넘기면 429 |
| ☐ | "우리 기관 사용자만 / 특정 그룹만" | `policy.assignment.required=true` (+ `selfSignup`) → authz 할당 | 미할당 사용자 `E-HUB-120` |
| ☐ | "역할(관리자·심사자)을 SSO 가 내려줬으면" | authz 앱 역할 → 어설션/`idem_roles` 클레임 (S8-b) | 클레임 확인 |
| ☐ | "로그아웃하면 우리 세션도 끊어 달라" | `protocol.oidc.backchannelLogoutUri` / Handoff 는 웹훅 | RP 백채널 수신 로그 |
| ☐ | "로고·기관명 표시" | **제품에 없다** — 프로파일의 `ui`(`brandName` · `logoUrl` · `locale`)는 선언만 있고 동작이 없어 2.0 에서 뺐다(PR-2.0-4a). 로그인 화면은 설치본 공통이다 | — |
| ☐ | "우리 기관 관리자가 직접 설정하고 싶다" | Tenant 분리 + `POLICY_ADMIN` 계정(Tenant 범위) | `docs/admin-auth.md` |
| ☐ | "기존 회원 계정과 자동으로 이어 달라" | 기관 측 첫 로그인 연결(이메일·사번 클레임, `sso-agency-integration-guide.md` §5) · KR: 일회성 회원 이관 `scripts/kr-member-import` | 연결 뒤 같은 `sub` |
| ☐ | "특수 규칙(특정 회원 유형만)" | `policy.rules[{type=CUSTOM…}]` → `PolicyRule` SPI 플러그인 | 시뮬레이션 `decisions` |
| ☐ | "감사 로그를 우리 SIEM 으로" | 감사 검색 API(콘솔) 내보내기 · Audit Sink SPI(CC P1, 예정) | — |

## 2. 설치본 쪽에서 수용되는 요구

| ☐ | 요구 | 어디서 |
|---|---|---|
| ☐ | "Keycloak 화면을 보이지 말라" | 2.0 에는 Keycloak 이 없다 — gate 가 발급 엔진이고 issuer 는 gate 공개 URL 이다. 로그인 화면은 hub 의 로그인 프런트 하나다 (1.2 까지는 gate 뒤에 숨겼다 — S6) |
| ☐ | "Kafka 없이" | 기본(D1). `infra.kafka.enabled=false` |
| ☐ | "K8s 로 / compose 로" | `infra/helm/idem` / `infra/docker/compose.install.yml` — 같은 계약 |
| ☐ | "관리자 2단계 필수" | 기본(S7 TOTP) |
| ☐ | "본인확인 벤더가 다르다" | `IdentityVerificationProvider` 플러그인(`docs/identity-provider-spi.md`) — KR 에디션은 NICE/Any-ID |
| ☐ | "폐쇄망" | 이미지·차트 반입 + 벤더 API 만 아웃바운드 (`sso-agency-integration-guide.md` §9.3) |

## 3. 아직 안 되는 것 (프로파일 밖) — 솔직한 목록

| 요구 | 상태 | 대안 |
|---|---|---|
| SAML SP 로 붙겠다 | 2.1 이후(D13, 2026-12-05). Keycloak 의 SAML client 를 쓰는 설계(S6 PR-2 문서)는 쓰지 않는다 | OIDC 브리지(기관 쪽 SAML→OIDC 게이트웨이) |
| SCIM 으로 회원을 우리 쪽에 동기화 | **1.1 에서 지원** — 프로파일 `protocol.scim` 을 켜면 Idem 이 기관 SCIM 서버의 Users·Groups 를 채운다(개발자 가이드 §8.4). 1.0.x 설치본은 웹훅 + 폴링 | 기관이 SCIM 서버(부분집합) 구현, 토큰 교환 |
| 기관이 셀프서비스로 프로파일 신청 | 콘솔은 운영기관 관리자용 | 접수 양식 → `POLICY_ADMIN` 이 입력 |
| 동의 문구·항목을 기관마다 | **1.1 에서 지원** — registry 동의 카탈로그에 플랫폼 공통/서비스 전용 버전, 콘솔 "동의 항목"·기관 상세 카드에서 발행·종료, 프로파일 `consent.enabled` 면 코어 로그인 프런트가 발급 전에 묻고 기록한다(관리자 매뉴얼 §13). OIDC_RP 는 기관 RP 화면 | 기관 화면에서 동의 후 로그인 진입(OIDC_RP·운영기관 자체 프런트) |
| Audit Sink SPI(실시간 SIEM 전송) | CC 1.x | 감사 검색 API 주기 조회 |
| 기관 관리자 승인 워크플로(ACTIVE 전환을 역할로 강제) | 운영 규칙으로만 | 1.0 API 동결(S9 PR-4) 때 결정 |

체크리스트에 없는 요구가 오면: 프로파일 스키마 확장(마이너 버전) → 코어 규칙/핸들러 → 그래도 안 되면 에디션 플러그인. 결정은 `docs/generalization-plan.md` §4 아래에 기록한다.
