# Idem 개명 대응표 (Naming)

> **확정일** 2026-09-04 · **제품명** OnePass → **Idem**(아이뎀) · **상태** 2~5단계 완료(2026-09-25) · 6단계(오류 코드 · API 경로) 완료(2026-12-10, 2.0 — §5)

## 1. 이름의 뜻과 원칙

- **Idem**: 라틴어 "같은 것". 이 플랫폼의 핵심인 **동일인 식별**(여러 기관의 계정을 한 사람으로 묶음)을 한 단어로 표현한다. ID + EM으로도 읽힌다.
- 포지셔닝: "범용 SSO"가 아니라 **어떤 IdP 위에든 얹는 회원통합·연합인가 계층(Federation Layer)**.
- 원칙: 제품명 하나 + **역할 기반 모듈명**. 모듈명에 고객(smes), 국가(kr), 암호 기술(q-)을 담지 않는다.
- 코어/에디션 분리: 한국 공공 종속 요소(CI/DI, NICE/OACX, AnyID)는 **Idem KR Public Edition** 으로 묶는다. OnePass·중기원패스는 첫 적용 사례(고객 서비스명)로만 남긴다.

## 2. 대응표

### 2.1 모듈 디렉터리 · Gradle 프로젝트 (3단계, 완료)

| 구명 | 신명 | 역할 |
|---|---|---|
| `platform-common` | `idem-common` | 공통 라이브러리 |
| `q-sign` | `idem-gate` | 인증 관문 — 로그인 프론트, OIDC 파사드(Keycloak 프록시), PKCE |
| `q-im` | `idem-registry` | 회원 원장 — 골든 레코드, 가명 ID(DI), 탈퇴 |
| `ido` | `idem-hub` | 오케스트레이션 — 세션 핸드오프, 프로비저닝, 웹훅, KMS, 본인인증 브로커 |
| `q-authz` | `idem-authz` | 연합 인가 — 역할 원장, SCIM, 만료·회수 전파 |
| `outbox-relay-batch` | `idem-relay` | Transactional Outbox 릴레이 배치 |
| `onepass-fe` | `idem-console` | 관리·사용자 웹 (React SPA) |
| `onepass-agency-sdk` | `idem-sdk-java` | 테넌트(기관)측 Java SDK |
| `onepass-agent` | `idem-agent` | 레거시 WAS용 Java Agent — 1.1 PR-4 에서 별도 저장소로 분리 |
| `agency-stub` | `idem-tenant-sample` | 참조 테넌트 앱 |
| `onepass-agent-testbed` | `idem-agent-testbed` | 에이전트 테스트베드 — 1.1 PR-4 에서 에이전트와 함께 분리 |
| 루트 프로젝트 `onepass-platform` | `idem` | |

Gradle 태스크 경로는 그대로 따라간다 (`:ido:bootJar` → `:idem-hub:bootJar`). 산출물 파일명도 프로젝트명을 따르므로 `ido-0.1.0-SNAPSHOT.jar` → `idem-hub-0.1.0-SNAPSHOT.jar`, `onepass-agent-…-all.jar` → `idem-agent-…-all.jar`.

### 2.2 빌드·배포 산출물 (3단계, 완료)

| 항목 | 구명 | 신명 |
|---|---|---|
| Docker 이미지 (GHCR, compose) | `onepass-ido`, `onepass-qsign`, `onepass-qim`, `onepass-q-authz`, `onepass-batch`, `onepass-agency-stub`, `onepass-react` | `idem-hub`, `idem-gate`, `idem-registry`, `idem-authz`, `idem-relay`, `idem-tenant-sample`, `idem-console` |
| Helm 차트 | `infra/helm/onepass`, `infra/helm/ido` | `infra/helm/idem`, `infra/helm/idem-hub` |
| compose 네트워크·컨테이너 접두 | `onepass-*` | `idem-*` |
| Grafana 대시보드 파일 | `onepass-overview.json` | `idem-overview.json` |
| CI 워크플로 매트릭스·아티팩트 경로 | 구 디렉터리 기준 | 신 디렉터리 기준 |

### 2.3 용어

| 구 | 신 | 비고 |
|---|---|---|
| 기관 (agency) | 테넌트 (tenant) | 4단계에서 코드·API·DB로 확장. 기관 고유 속성은 KR 에디션 확장으로 분리 |
| 기관 (agency) | **서비스 (Service)** | 범용화(S2 · S4b) 뒤의 이름이다 — 서비스는 연동기관의 시스템 하나고 테넌트(Tenant)는 서비스를 묶는 단위(Realm)다. 위 행의 "테넌트" 는 그 전의 계획이다. agency 는 헤더 · JSON 필드 · 기관용 경로에 굳은 이름으로 남는다(§5.2) |
| OnePass / 중기원패스 | (제품명 아님) | 첫 적용 사례의 서비스명. 문서에서 사례로만 언급 |

## 3. 런타임 식별자 (4b·5단계 완료)

아래는 **런타임 식별자**라 코드·설정·데이터를 함께 옮겨야 해 3단계에서 제외했던 것이다. **4b 는 S9 PR-1(2026-09-25) 에서 끝났다** — 표의 ✅ 행. 구 이름은 `idem-common` 의 `LegacyNames`/`LegacyNamesEnvironmentPostProcessor` 가 **1 릴리스 동안** 새 이름으로 비춰 준다(구 환경변수·구 설정 키가 있으면 기동 시 WARN 으로 나열). 코드·설정·설치본에 구 이름이 다시 들어오면 `NamingGuardTest` 가 막는다.

> **2.0 (PR-2.0-3a, 2026-12-09)**: 호환 계층을 지웠다 — 구 이름의 설정을 새 이름으로 비춰 읽던 `LegacyNames`, 구 스키마를 첫 기동에 옮기던 `LegacySchemaRename`, `scripts/upgrade/rename-db-1.0.sh`, `init-db.sql` 의 구 스키마 가드. 2.0 은 새 설치만 지원한다. 아래 대응표는 1.x 의 설정을 2.0 의 이름으로 옮겨 적을 때 본다.

### 3.1 대응표 (4b)

| 구분 | 구 이름 | 새 이름 |
|---|---|---|
| 설정 키 접두 | `ido.*` · `qsign.*` · `qim.*` · `authz.*` · `batch.*` · `agency-stub.*` | `idem.hub.*` · `idem.gate.*` · `idem.registry.*` · `idem.authz.*` · `idem.relay.*` · `idem.sample.*` |
| 모듈 안의 구 모듈 지칭 | `ido.qim.*` · `ido.q-authz.*` · `ido.qsign.*` · `ido.qim-outbox.*` · `ido.qim-events.*` · `ido.kafka.topic-qim-*` · `ido.internal.callers.q-sign`/`outbox-relay` · `qsign.ido.*` · `batch.datasource.{qsign,qim,ido}` · `batch.relay.*` | `idem.hub.registry.*` · `idem.hub.authz.*` · `idem.hub.gate.*` · `idem.hub.registry-outbox.*` · `idem.hub.registry-events.*` · `idem.hub.kafka.topic-registry-*` · `idem.hub.internal.callers.idem-gate`/`idem-relay` · `idem.gate.hub.*` · `idem.relay.datasource.{gate,registry,hub}` · `idem.relay.jobs.*` |
| 환경변수 접두 | `IDO_*` · `QSIGN_*` · `QIM_*` · `AUTHZ_*` · `BATCH_*` | `IDEM_HUB_*` · `IDEM_GATE_*` · `IDEM_REGISTRY_*` · `IDEM_AUTHZ_*` · `IDEM_RELAY_*` |
| 환경변수 별칭 | `IDO_QIM_*` · `IDO_QAUTHZ_*` · `IDO_INTERNAL_API_KEY_QSIGN`/`_OUTBOX` · `QAUTHZ_BASE_URL` · `BATCH_{IDO,QIM,QSIGN}_*` · `IDEM_ADMIN_*`(S7 임시) | `IDEM_HUB_REGISTRY_*` · `IDEM_HUB_AUTHZ_*` · `IDEM_HUB_INTERNAL_API_KEY_GATE`/`_RELAY` · `IDEM_HUB_AUTHZ_BASE_URL` · `IDEM_RELAY_{HUB,REGISTRY,GATE}_*` · `IDEM_HUB_ADMIN_*` |
| 그대로 두는 환경변수 | `DB_*` · `REDIS_*` · `KAFKA_*` · `KEYCLOAK_*`(Keycloak 자체 이름) · `NICE_*`/`OACX_*`/`VAULT_*`/`NHN_*`(벤더) · `IDEM_PUBLIC_URL_*`/`IDEM_PORT_*`/`IDEM_EDITION`/`IDEM_PLUGINS_*`/`IDEM_KAFKA_ENABLED`(설치본 공통) | — |
| `spring.application.name` | `q-sign` · `ido` · `q-im` · `q-authz` · `outbox-relay-batch` · `agency-stub` | `idem-gate` · `idem-hub` · `idem-registry` · `idem-authz` · `idem-relay` · `idem-tenant-sample` (Micrometer `application` 태그, Prometheus `job`) |
| 호출자·소스 시스템 | `X-Internal-Caller: q-sign`/`ido` · `X-Source-System: ido` · `X-Outbound-Source: onepass-ido` · 감사 `source_system` `ido`/`q-sign`/`q-im`/`q-authz` | `idem-gate`/`idem-hub` · `idem-hub` · `idem-hub` · `idem-hub`/`idem-gate`/`idem-registry`/`idem-authz` |
| Kafka | client `q-sign-producer`·`ido-producer`·`q-im-producer`, group `q-sign-consumer`·`ido-qim-consumer`·`q-im-consumer`·`agency-stub-consumer`, 토픽 `qsign.auth.events`·`qim.user.events`·`qim.agency.events`·`qim.sp.member.events`·`qim.user.snapshot`·`ido.handoff.events`·`authz.assignment.events` | `idem-gate-producer`·`idem-hub-producer`·`idem-registry-producer`, `idem-gate-consumer`·`idem-hub-registry-consumer`·`idem-registry-consumer`·`idem-tenant-sample-consumer`, `idem.gate.auth.events`·`idem.registry.user.events`·`idem.registry.agency.events`·`idem.registry.sp.member.events`·`idem.registry.user.snapshot`·`idem.hub.handoff.events`·`idem.authz.assignment.events` (컨슈머 그룹이 바뀌므로 오프셋은 새로 시작) |
| Redis 키 접두 | `ido:*` · `qsign:*` · `fe:*` | `idem:*` · `idem:gate:*` · `idem:fe:*` (업그레이드 시 Redis 를 비운다 — 세션은 재로그인) |
| Prometheus | `job="ido"`·`q-sign`·`q-im`, 메트릭 `onepass_outbox_*` | `job="idem-hub"`·`idem-gate`·`idem-registry`, `idem_outbox_*` |
| Helm | values `qsign:`·`qim:`·`ido:`·`batch:`·`agencyStub:`, 리소스 `ido-service`·`ido-config`… | `gate:`·`registry:`·`hub:`·`relay:`·`sample:`, `idem-hub-*` (helm lint 는 이 환경에 없어 텍스트 치환만 — 배포 전 `helm template` 확인) |
| Vault transit 키 기본값 | `ido-handoff-key` | `idem-handoff-key` |
| (5단계) DB·스키마 | `onepass` · `ido`/`qsign`/`qim`/`authz` | `idem` · `idem_hub`/`idem_gate`/`idem_registry`/`idem_authz` |
| (5단계) Keycloak | realm `onepass`, client `q-sign-client`/`ido-client`, realm 역할 `onepass-user/admin` | realm `idem`, `idem-gate`/`idem-hub`, `idem-user/admin` |
| (5단계) 기타 값 | CAST 폼 필드 `onepass_sso`, `auth_result.source_system` `ido-keycloak/nonoidc/adapter`, relay `source_system` `onepass-batch` | `idem_sso`, `idem-hub-keycloak/nonoidc/adapter`(V26), `idem-relay` |

### 3.2 목록 (원본, 상태 표시)

| 구분 | 현재 값 | 비고 |
|---|---|---|
| Java 패키지 | ~~`kr.go.smes.{qsign,qim,ido,authz,agency,batch,sdk,agent,common}`~~ → **`io.github.hipstermin.idem.{gate,registry,hub,authz,tenant,relay,sdk,agent,common,plugin}` (4a 완료 2026-09-08)** | 578개 파일 + 참조 116개 파일. 사전 점검 결과: Kafka 는 타입 헤더 없음(안전), Redis 캐시 값은 `@class` FQCN 포함 → 배포 시 flush 필요, 자동설정 imports·`Class.forName`·`trusted.packages`·로깅 키 함께 갱신 |
| ✅ `spring.application.name` | ~~`q-sign`, `q-im`, `ido`, `q-authz`, `agency-stub`~~ → `idem-*` | 4b 완료 |
| ✅ 서비스 간 호출자 ID | ~~`X-Source-System: q-sign`, `X-Outbound-Source: onepass-ido`, `ido.internal.api-keys.q-sign`~~ → `idem-gate`/`idem-hub`, `idem.hub.internal.callers.idem-gate` | 4b 완료 |
| ✅ Redis 키 접두 | ~~`ido:ticket:*`, `ido:rl:*`, `ido:idempotency:*`~~ → `idem:*` | 4b 완료. 업그레이드 시 flush |
| ✅ 환경변수 접두 | ~~`IDO_*`, `QIM_*`~~ → `IDEM_HUB_*`, `IDEM_REGISTRY_*` … (`KEYCLOAK_*` 는 Keycloak 자체 이름이라 유지, `ONEPASS_*` 는 agent/SDK 외부 계약이라 별도) | 4b 완료 |
| ✅ Keycloak | ~~realm `onepass`, client `q-sign-client`, `ido-client`~~ → realm `idem`, client `idem-gate`/`idem-hub` (`idem-provisioner`·`idem-session-manager` 는 그대로) | 5단계 완료(S9 PR-2, 2026-09-25). 기존 설치본은 realm 재import |
| ✅ DB | ~~PostgreSQL `onepass`, 스키마 `ido`·`qsign`·`qim`·`authz`~~ → DB `idem`, 스키마 `idem_hub`·`idem_gate`·`idem_registry`·`idem_authz` (`keycloak`·`agency_stub` 유지) | 5단계 완료(S9 PR-2). 마이그레이션 파일의 접두를 고쳤고(체크섬 변경) `LegacySchemaRename` 이 구 스키마 rename → Flyway validate → 체크섬 불일치만 있을 때 1회 repair(1.0.1; `IDEM_NAMING_LEGACY_REPAIR=false` 면 거부) → migrate. 구·신 스키마 공존 + 새 쪽 이력 없음이면 기동 거부. DB 이름·역할은 `scripts/upgrade/rename-db-1.0.sh`(실행 사용자가 `onepass` 여도 됨) |
| ✅ k8s 런타임 이름 | ~~Service `ido-service`, ConfigMap `ido-config`~~ → `idem-hub-*` (Helm 텍스트 치환, lint 미검증) | 4b 완료 |
| ✅ Prometheus job / 알림 라벨 | ~~`job="ido"`, `job="q-sign"`~~ → `idem-hub`, `idem-gate` | 4b 완료 |
| FE 소스 | `editions/idem-kr-portal/frontend/**` (패키지명 `onepass`, 에셋 `assets/onepass`, 외부 호스트) | KR 에디션 포털 — 에디션 과제 |
| Java 소스 내 주석·문자열 | `onepass-fe`, `q-sign` 등 | 4단계 패키지 이동 시 일괄 |
| ✅ Helm values 키 | ~~`qsign:`, `qim:`, `ido:`, `batch:`, `agencyStub:`~~ → `gate:`, `registry:`, `hub:`, `relay:`, `sample:` | 4b 완료 (텍스트 치환, 배포 전 `helm template` 확인) |
| 기존 문서 본문 | `docs/`, `wiki/` 의 Q-Sign·IdO·OnePass 표기 | 작성 시점 기록으로 유지. 경로 참조만 갱신 |

### 2.4 문서 파일명·본문 정리 (2026-09-07)

`docs/` 에서 3단계까지 끝난 이름을 아직 구명으로 적고 있던 곳을 정리했다.

- 파일명 11개: `onepass-agent-*.md` → `idem-agent-*.md`, `onepass-agency-sdk-usage-guide.md` → `idem-sdk-java-usage-guide.md`, `onepass-support-*-plan.md` → `idem-support-*-plan.md`, `internal/architecture/onepass-agent-architecture.md`, `internal/development/onepass-agent-developer-reference.md`·`onepass-be-integration-plan.md`, `internal/spec/03f-module-onepass-fe.md` → `03f-module-idem-console.md`. 저장소 전체의 링크를 함께 갱신했다.
- 본문: compose 컨테이너·이미지(`onepass-ido` 등) → `idem-*`, `onepass-fe` → `idem-console`, `onepass-agency-sdk` → `idem-sdk-java`, `onepass-agent-…-all.jar` → `idem-agent-…-all.jar`, `infra/helm/onepass` → `infra/helm/idem`, 계획 문서의 `onepass-support` → `idem-support`.
- **그대로 둔 것 (4·5단계 대상)**: `onepass.agent.*` 설정 키, `onepass-agent.properties`, `ONEPASS_*`, `OnePass-Signature` 헤더, `OnePassAgent*` 클래스, Maven 좌표 `kr.go.smes:onepass-agency-sdk`, Keycloak `onepass-realm.json`, k8s `onepass-dev/-secrets/-tls`, 고객 도메인 `onepass*.smes.go.kr`, `_archive/`. 해당 문서 상단에 "명칭 안내 (2026-09-07)" 블록을 넣어 구명 유지 사유를 밝혔다.

## 4. 단계

1. ~~이름 확정·가용성 확인~~ (Idem 확정. 상표(KIPRIS)·도메인·GitHub org·Maven 그룹 확인은 소유 주체가 수행)
2. ~~저장소·루트 프로젝트·문서 표제~~
3. ~~모듈 디렉터리·Gradle·Dockerfile·CI·Helm·이미지명~~
4. Java 패키지 이동(**4a 완료 2026-09-08** — `io.github.hipstermin.idem.*`, 동작 변화 없음) + 런타임 식별자(설정 키·헤더 값·Redis 접두·환경변수·k8s 이름·Prometheus 라벨) (**4b 완료 2026-09-25, S9 PR-1** — §3.1 대응표, `LegacyNames` 호환 계층 1 릴리스). agency→tenant **용어** 개명(API 경로·프로파일 키)은 1.0 API 동결과 함께 별도 판단
5. ~~DB명·스키마명·Keycloak realm~~ (**완료 2026-09-25, S9 PR-2** — 업그레이드 절차는 `docs/sso-im-operations-manual.md` 개명 5단계, `scripts/upgrade/rename-db-1.0.sh`)
6. ~~오류 코드 · API 경로~~ (**완료 2026-12-10, 2.0** — §5. 오류 코드는 PR-2.0-3b, API 경로는 PR-2.0-3c. 헤더 · JSON 필드 · 기관용 경로의 agency 는 바꾸지 않는다)

## 5. 6단계 — 오류 코드와 API 경로 (2.0)

2.0 은 새 설치만 지원한다(`post-1.0-plan.md` §0.2) — 공개 계약의 이름을 호환 계층 없이 바꾼다. 규칙과 범위는 2026-12-09 에 확인받았다: **오류 코드는 옛 모듈 이름의 접두만 바꾸고 번호는 그대로 둔다**, **API 는 경로만 바꾼다**.

### 5.1 오류 코드 (PR-2.0-3b, 2026-12-10)

| 1.x | 2.0 | 개수 | 내는 곳 |
|---|---|---|---|
| `E-IDO-nnn` | `E-HUB-nnn` | 50 | hub — Handoff · 세션 · 정책 · 관리자 인증 · 이용자 계정 · AI 운영 보조 |
| `E-QS-nnn` | `E-GATE-nnn` | 3 | gate — 인증 실패 · 잠금 · 외부 사업자 시간 초과 |
| `E-IM-nnn` | `E-REGISTRY-nnn` | 16 | registry — 회원 · 동의 · 보호자 인증 · 기업회원 전환 |
| `E-QIM-500` | `E-REGISTRY-500` | 1 | registry — 예상하지 못한 오류 |

- **번호는 그대로다.** 1.x 의 105 번은 2.0 의 `E-HUB-105` 다 — 1.x 의 문서와 한 줄씩 대응한다. 옛 접두 `E-IM` 과 `E-QIM` 은 번호가 겹치지 않아(400 · 404 와 500) 하나로 합쳤다.
- **바뀌지 않은 것(35개)**: `E-AUTHZ-…`(authz — 이미 모듈 이름이다)와 영역 접두 `E-IDP-…` · `E-AGENCY-…` · `E-SSO-CAST-…` · `E-PROV-…` · `E-CONV-…` · `E-OPS-…`.
- **하나의 접두(`E-IDEM-…`)로 합치지 않았다.** 플랜이 처음에 예로 적은 형태다 — 400 · 404 · 405 처럼 번호가 겹치는 코드가 22개라 번호를 다시 매겨야 하고, 어느 모듈의 오류인지 코드만으로는 알 수 없게 된다.
- **비워 둔 번호는 다시 쓰지 않는다**: hub 의 122(1.x 의 Keycloak client 프로비저닝 실패 — 2.0 에서 없어졌다)와 124.
- **안쪽 이름은 그대로다**: Java 상수(`PlatformErrorCode.IDO_…` · `IM_…` · `QS_…`).
- **지키는 것**: 옛 접두가 코드 · 설정 · 스크립트 · 콘솔에 돌아오면 `NamingGuardTest` 가, 운영 문서에 돌아오면 docs-lint 의 E 규칙이 막는다.
- **옛 접두가 남아 있는 곳**: 이력(`CHANGELOG.md` · 플랜의 진행 기록 · `docs/internal` · `wiki`)과 2.0 동결 때 다시 만드는 문서(`docs/manuals/` · `docs/certification/`), 적용된 마이그레이션의 주석(authz `V3`). 동결 문서는 재작성 때 새 이름으로 고친다.

### 5.2 API 경로 (PR-2.0-3c, 2026-12-10)

| 1.x | 2.0 | 개수 | 무엇 |
|---|---|---|---|
| `/api/v1/admin/agencies/**` | `/api/v1/admin/services/**` | 11 | hub 관리 API — 서비스(기관)의 등록 기록: 등록 · 목록 · 단건 · 수정 · 활성화 · 비활성화 · API Key 회전 · 웹훅 상태 · 웹훅 서명 비밀 회전 · 변경 이력 · 통계 |
| `/api/qim/sp/v1/member/{query,register,withdraw}` | `/api/v1/sp/member/{query,register,withdraw}` | 3 | hub 의 SP 수신 API — **2.0 fix-16 에서 없어졌다**(부르는 곳이 없었다. 옮긴 경로도 이제 404 다) |

- **하위 경로와 요청 · 응답은 그대로다.** 1.x 의 `POST /api/v1/admin/agencies/{code}/rotate-key` 는 2.0 의 `POST /api/v1/admin/services/{code}/rotate-key` 다. 프로파일(`…/services/{code}/profile`) · OIDC client · 할당 · SCIM 이 이미 쓰던 자리와 합쳐졌고 겹치는 경로는 없다.
- **권한은 그대로다.** 두 자리 모두 관리자 인가의 "그 외" 규칙(읽기는 전 역할, 쓰기는 SYSTEM · POLICY)이고 테넌트 범위는 서비스 층이 본다(`admin-auth.md` §4).
- **바꾸지 않은 것**(2026-12-09 확인 — 경로만 · 기관용 경로와 헤더까지 · JSON 필드까지의 세 안 가운데 경로만):
  - 헤더 `X-Agency-Code` · `X-Agency-Key`
  - JSON 필드 `agencyCode` · `qimUserId` 등
  - 기관용 경로 `/api/v1/agency/**`(이벤트 · 게이트웨이 · CAST)
  - 모듈 사이의 내부 경로(hub 가 authz 를 부르는 `/api/v1/internal/authz/agencies/…` 등)와 안쪽 이름(`AgencyAdminController` · `QimSpReceiverController` · DB 의 `agency_*` · `qim_user_id`)
- **agency 는 서비스(Service)의 옛 이름이다.** 위 자리에는 굳은 이름으로 남는다 — 기관 코드(`agencyCode` · `X-Agency-Code`)는 서비스 코드(`service.code`, 표준 OIDC 의 `client_id`)와 같은 값이다. `qimUserId` 는 registry 가 매기는 회원 ID 다.
- **지키는 것**: 옛 경로가 코드 · 스크립트 · 콘솔에 돌아오면 `NamingGuardTest` 가, 운영 문서에 돌아오면 docs-lint 의 N 규칙이 막는다.
- **옛 경로가 남아 있는 곳**: 이력(`CHANGELOG.md` · 플랜의 진행 기록 · `docs/internal` · `wiki`)과 2.0 동결 때 다시 만드는 문서(`docs/manuals/` · `docs/certification/`), 적용된 마이그레이션의 주석(hub `V31`). 동결 문서는 재작성 때 고친다.
