# OnePass SSO / IM 운영 메뉴얼

> **문서 위치** : `docs/sso-im-operations-manual.md`
> **작성 기준** : 코드베이스(소스, application.yml, Flyway, docker-compose) 그대로
> **대상 독자** : OnePass 통합인증 플랫폼 운영자 / On-Call SRE
> **마지막 갱신** : 코드베이스 스캔본(브랜치 `shipster`)

본 메뉴얼은 별도 설계 문서나 위키를 참고하지 않고, 저장소의 다음 소스에서 직접
사실관계를 추출하여 작성되었습니다.

- `idem-registry/src/main/**` — Q-IM (식별·매핑 SoR)
- `idem-hub/src/main/**` — IdO (정책 오케스트레이터 + FE BFF)
- `idem-gate/src/main/**` — Q-Sign (인증 결과 SoR)
- `idem-relay/src/main/**` — Outbox 릴레이 배치
- `infra/docker/**` — 로컬·개발 인프라 정의
- `infra/monitoring/**`, `infra/k8s/**`, `infra/helm/**` — 모니터링·배포 자산

---

## 1. 시스템 개요

OnePass는 다음 5개 서비스로 구성된다(`infra/docker/docker-compose.yml`).

| 서비스 | 모듈 | 포트 | DB | 비고 |
|---|---|---|---|---|
| Q-Sign | `idem-gate/` | 8081 | PostgreSQL `idem` (schema: `idem_gate`) | 인증 결과 SoR, Keycloak OIDC 클라이언트 |
| Q-IM | `idem-registry/` | 8082 | PostgreSQL 16 스키마 `qim` (D1: MariaDB 제거) | 식별·매핑 SoR (회원·동의·후견·CI) |
| IdO | `idem-hub/` | 8083 | PostgreSQL `idem` (schema: `idem_hub`) | 정책 오케스트레이터 + FE BFF + Webhook Dispatcher |
| Agency-Stub | `idem-tenant-sample/` | 8084 | PostgreSQL `idem` (schema: `agency_stub`) | 유관기관 OIDC 클라이언트 시뮬레이터 |
| React SPA | `idem-console/` | 3001 (Nginx) | — | `Dockerfile.optionB` 사용 |

공통 인프라(`docker-compose.yml`):

| 컴포넌트 | 호스트:포트 | 내부 IP |
|---|---|---|
| PostgreSQL 16 | 5432 | 172.20.0.10 |
| Redis 7.2 | 6379 | 172.20.0.11 |
| Zookeeper | 2181 | 172.20.0.12 |
| Kafka (Confluent 7.6.1) | 9092 (외부) / 29092 (내부) | 172.20.0.13 |
| Keycloak 24.0 | 8088 | 172.20.0.18 |
| HashiCorp Vault 1.17 | 8200 | 172.20.0.20 |
| Kafka-UI | 8090 (`admin/admin`) | 172.20.0.15 |
| Redis Insight | 5540 | 172.20.0.16 |
| pgAdmin (profile: tools) | 5050 (`admin@onepass.local/admin`) | 172.20.0.17 |
| Adminer (profile: tools) | 8091 | 172.20.0.23 |
| Prometheus (profile: monitoring) | 9090 | 172.20.0.50 |
| Grafana (profile: monitoring) | 3002 (`admin/admin`) | 172.20.0.51 |
| Loki / Promtail | 3100 | 172.20.0.52 / .53 |

서브넷은 `172.20.0.0/24` (Docker bridge: `idem-net`).

---

## 2. 기동·정지

### 2.1 docker-compose 프로파일

`infra/docker/docker-compose.yml`에 정의된 프로파일:

- 기본(없음) : 인프라만 (DB / Redis / Kafka / Vault / Kafka-UI / Redis Insight)
- `app` : + Q-Sign / Q-IM / IdO / Agency-Stub
- `keycloak` : + Keycloak OIDC 브로커
- `optionB` : + React SPA (Nginx, port 3001)
- `tools` : + pgAdmin / Adminer
- `monitoring` : + Prometheus / Grafana / Loki / Promtail
- `schema` : + Schema Registry (8085)

### 2.2 기동 순서 (의존성 자동 처리)

```bash
# 인프라만
docker compose -f infra/docker/docker-compose.yml up -d

# 앱 포함 (가장 일반적인 개발 환경)
docker compose -f infra/docker/docker-compose.yml --profile app up -d

# 전체 (KC + 모니터링 + FE)
docker compose -f infra/docker/docker-compose.yml \
  --profile app --profile keycloak --profile monitoring --profile optionB up -d
```

`depends_on` + `condition: service_healthy` 가 모든 앱 서비스에 설정되어 있어
Postgres / Redis / Kafka / kafka-init 가 healthy 상태가 될 때까지
대기 후 기동된다. `kafka-init` 컨테이너는 `kafka/create-topics.sh` 를
한 번만 실행한 후 `service_completed_successfully` 상태로 종료된다.

### 2.3 graceful shutdown

세 앱 모두 동일하게 설정(`application.yml`):

```yaml
server:
  shutdown: graceful
spring:
  lifecycle:
    timeout-per-shutdown-phase: 20s
```

→ 컨테이너 SIGTERM 후 최대 20초 동안 인플라이트 트랜잭션을 마무리한다.
K8s 환경에서는 `terminationGracePeriodSeconds ≥ 30s` 권장.

### 2.4 버전 업그레이드와 보수 창 (1.2 — 설치본 `compose.install.yml`)

절차 본문은 설치 매뉴얼(`docs/manuals/installation-manual.md`) §5 다. 여기에는 운영기관이 창 앞뒤로 할 일을 순서로 적는다. 1.0 → 1.1.x 는 이미지 태그 교체뿐이라 창이 필요 없고, **1.1.x → 1.2 는 Keycloak 을 24 에서 26 으로 올리므로 창을 잡는다** — Keycloak 로그인 세션이 전부 사라진다(hub 의 FE 세션·관리자 세션은 남는다).

| 때 | 할 일 |
|---|---|
| 3영업일 전 | 연동기관 담당자에게 공지한다 — 문안과 기관 확인 항목 셋(`refresh_token` 실패 처리 · `sid` 형식 · client secret 길이)은 `docs/sso-agency-operations-guide.md` §6.2 |
| 창 전날까지 | ① 1.2 이미지를 준비한다(다른 디렉터리에서 빌드하거나 오프라인 번들 적재 — 설치 매뉴얼 §5 의 0) ② 백업을 떠서 새 DB 에 복구해 대조한다(§4.4 의 "백업 유효성 검증") ③ Keycloak 관리자 계정으로 관리 포트(`http://localhost:8088`)에 로그인되는지 본다 — `scripts/upgrade/keycloak-realm-1.2.sh` 가 그 계정을 쓴다 ④ `install.env` 사본이 비밀 저장소에 있는지 |
| 창 시작 | 재공지 → 백업 → 정지 → 1.2 설치본 → 기동 → `keycloak-realm-1.2.sh` → 스모크 (설치 매뉴얼 §5 의 1~6) |
| 판정 | 스모크 통과 + 기존 관리자 로그인 + 기존 기관 RP 로그인 1건. 하나라도 안 되면 되돌린다(정지 → `scripts/ops/restore.sh` → 1.1.x 설치본으로 기동) |
| 창 뒤 | 연동기관에 완료를 알린다. 재로그인 문의는 정상이다. 되돌렸다면 복구한 realm 에 `keycloak-realm-1.2.sh` 를 다시 돌린다 — 1.1.x 의 기본 시험 계정이 덤프와 함께 돌아온다 |

- **창은 30분을 권한다.** 컨테이너 리허설(2026-11-14, 컨테이너 8개 · DB 17 MB · 이미지 준비 완료)에서 정지 10~11초, 기동 55~60초, 스크립트 1~3초였다 — 서비스가 응답하지 않은 시간은 gate 30초, Keycloak 42초, hub 57초. 되돌리기는 정지 13초 + 복구 3초 + 기동 55초. 나머지는 백업(DB 크기에 비례)·확인·되돌리기 여유다. 이미지를 창 안에서 빌드하면 모듈당 2~5분이 더해진다(`docs/analysis/keycloak-26-assessment.md` §10).
- **스크립트를 빼먹으면** 새 기관의 OIDC_RP 온보딩이 503 `E-IDO-122` 가 되고(문구에 스크립트가 적혀 나온다), 1.1.x 의 기본 시험 계정이 그대로 남는다 — 스모크 ④ 가 실패로 알린다.
- 1.2 부터는 Keycloak 만 재기동해도 로그인 세션이 남는다(세션을 DB 에 둔다 — 컨테이너 재기동 8초 뒤 같은 세션으로 SSO 확인). 세션 초기화 공지는 이번 업그레이드 한 번이다.

---

## 3. 환경변수 (운영 필수 주입 항목)

코드상 default 가 비어 있거나 `?:` 로 fail-fast 처리되어 있으면 운영에서
**반드시 환경변수로 주입**해야 한다. 미주입 시 부팅 단계에서 차단된다.

### 3.1 Q-IM (`idem-registry/src/main/resources/application.yml`)

| 환경변수 | 용도 | 부팅 차단 여부 |
|---|---|---|
| `IDEM_REGISTRY_DB_HOST` / `IDEM_REGISTRY_DB_PORT` / `IDEM_REGISTRY_DB_NAME` / `IDEM_REGISTRY_DB_SCHEMA` / `IDEM_REGISTRY_DB_USERNAME` / `IDEM_REGISTRY_DB_PASSWORD` | PostgreSQL 접속 (기본 `localhost:5432/onepass`, 스키마 `qim`). 종전 MariaDB 설치는 프로파일 `mariadb` 로 1 릴리스 유지 → `scripts/registry-db-migrate/` 로 이관 | 연결 실패 시 Hikari 재시도 |
| `IDEM_REGISTRY_DB_SSL` | TLS 사용 여부 (`true`/`false`) | — |
| `REDIS_HOST` / `REDIS_PORT` / `REDIS_PASSWORD` | Redis | — |
| `KAFKA_SERVERS` | Kafka bootstrap | — |
| `IDEM_REGISTRY_CI_AES_KEY_V1` | AES-256-GCM CI 키 v1 (Base64 32바이트) | **예** — `CiCryptoServiceImpl.validateKeyV1()` |
| `IDEM_REGISTRY_CI_AES_KEY_V2` | 키 로테이션용 v2 | 선택 |
| `IDEM_REGISTRY_CI_CURRENT_VERSION` | 현재 활성 키 버전 (기본 `v1`) | — |
| `IDEM_REGISTRY_DI_SECRET` | DI HMAC-SHA256 공유 비밀키 (≥32자) | **예** — `DiGenerationService.validateDiSecret()` |
| `IDEM_REGISTRY_INTERNAL_API_KEY` | IdO → Q-IM `X-Internal-Api-Key` 검증값 | — |

생성 예시:

```bash
openssl rand -base64 32   # IDEM_REGISTRY_CI_AES_KEY_V1 / V2 (32바이트)
openssl rand -hex 32      # IDEM_REGISTRY_DI_SECRET / IDEM_REGISTRY_INTERNAL_API_KEY
```

### 3.2 IdO (`idem-hub/src/main/resources/application.yml`)

| 환경변수 | 용도 | 부팅 차단 여부 |
|---|---|---|
| `DB_HOST` / `DB_PORT` / `DB_NAME` / `DB_USERNAME` / `DB_PASSWORD` | PostgreSQL | — |
| `REDIS_HOST` / `REDIS_PORT` / `REDIS_PASSWORD` | Redis | — |
| `KAFKA_SERVERS` | Kafka bootstrap | — |
| `IDEM_HUB_HANDOFF_AES_KEY` / `IDEM_HUB_HANDOFF_HMAC_KEY` | Handoff Ticket 폴백 키 (Base64 32바이트) | **예** — `KeyVersionRegistry.validateFallbackKeys()` |
| `IDEM_HUB_WEBHOOK_SIGNING_SECRET` | Webhook HMAC-SHA256 서명 키 | **예** — `WebhookDispatcherService.validateSigningSecret()` |
| `KEYCLOAK_CLIENT_SECRET` | Keycloak client `idem-hub` 시크릿 | **예** — `KeycloakProperties.validateClientSecret()` |
| `IDEM_HUB_INTERNAL_SIG_SECRET` | Q-Sign HMAC 공유키 (≥32자) | — |
| `IDEM_HUB_REGISTRY_INTERNAL_API_KEY` | Q-IM 내부 호출 키 (Q-IM과 동일값) | — |
| `IDEM_HUB_REGISTRY_EXT_API_KEY` | Q-IM 외부 API Key (FE 대리 호출) | — |
| `IDEM_REGISTRY_INBOUND_API_KEY_HASH` | Q-IM→IdO 인바운드 PBKDF2 해시 | — |
| `IDEM_REGISTRY_AES_SHARED_KEY` | Q-IM↔IdO AES-256 공유키 | — |
| `IDEM_HUB_INTERNAL_API_KEY_GATE` | q-sign → ido 내부 호출 키 | — |
| `IDEM_HUB_INTERNAL_API_KEY_RELAY` | outbox-relay → ido 내부 호출 키 | — |
| `IDEM_HUB_INTERNAL_ALLOW_EMPTY_CALLERS` | 위 두 키 비었을 때 허용 (운영=false) | — |
| `NICE_CLIENT_ID` / `NICE_CLIENT_SECRET` / `NICE_RETURN_URL` | NICE 본인인증 | — |
| `OACX_PROVIDER_KEY_PATH` / `OACX_DEBUG_MODE` | OACX SDK | — |
| `INTEGRATION_AUTH_BASE_URL` | 기업 통합인증 서버 | — |
| `ANYID_*` | Any-ID 설치형 연동 (KMS / SSO / PID 등) | `ANYID_SSO_SECRET_CODE`, `ANYID_KMS_APP_KEY` 등 운영 필수 |
| `VAULT_ADDR` / `VAULT_TOKEN` / `VAULT_TRANSIT_PATH` / `VAULT_TRANSIT_KEY` / `VAULT_AUTH_METHOD` | KMS(Vault) | `IDEM_HUB_KMS_ENABLED=true` 시 |
| `FE_AES_GCM_KEY` | FE↔IdO CI 토큰 교환 키 | CI 토큰 엔드포인트 사용 시 |

자세한 의미는 application.yml 주석을 참조한다.

### 3.3 docker-compose 의 `:?` 가드

다음 변수는 `docker-compose.yml` 에서 `${VAR:?오류 메시지}` 로 정의되어 있어
주입하지 않으면 컨테이너 생성 자체가 거부된다.

- `IDEM_GATE_KEYCLOAK_CLIENT_SECRET`
- `KEYCLOAK_CLIENT_SECRET`
- `IDEM_HUB_WEBHOOK_SIGNING_SECRET`
- `IDEM_HUB_HANDOFF_AES_KEY`
- `IDEM_HUB_HANDOFF_HMAC_KEY`

→ 로컬 PoC 는 `infra/docker/.env` 에서 주입한다 (git ignore 됨).
→ 운영은 K8s Secret 또는 Vault 동적 주입.

---

### 3.4 fail-secure 원칙과 탈출구 (D2, 2026-09-21)

**원칙**: 외부 의존(Redis·DB·authz·서명키·사업자 응답)이 실패하면 **거부(503/422)하고 감사 기록**을 남긴다. "장애 시 허용" 경로는 코어에서 제거했다.
아래 값이 비어 있으면 hub 는 **기동을 거부**한다(종전에는 경고만 남기고 떠서 사고가 런타임까지 숨었다).

| 필수 값 | 용도 | 생성 |
|---|---|---|
| `IDEM_HUB_INTERNAL_SIG_SECRET` | gate ↔ hub 내부 서명 (gate 도 prod/stage 에서 필수) | `openssl rand -hex 32` |
| `IDEM_HUB_CAST_PRIVATE_KEY` / `IDEM_HUB_CAST_PUBLIC_KEY` | SSO 토큰(CAST) Ed25519 서명키 — 임시 키 자동 생성 없음 | `docs/install.md` §2 |
| `IDEM_REGISTRY_AES_SHARED_KEY` | registry ↔ hub CI 공유키 (32바이트) | `openssl rand -base64 32` |
| `IDEM_HUB_AUTHZ_INTERNAL_API_KEY` | hub → authz (`IDEM_HUB_AUTHZ_ENABLED=true` 일 때) | authz 의 `IDEM_AUTHZ_INTERNAL_API_KEY` 와 동일 |
| `IDEM_HUB_AUTHZ_ENABLED` | authz 를 배포하지 않는 SSO 단독 설치는 **`false` 로 명시** (조용한 폴백 없음) | — |

**탈출구(escape hatch)** — 로컬·테스트 편의를 위한 플래그. `prod`/`stage` 프로파일에서는 어느 하나라도 켜져 있으면 `FailSecureBootGuard` 가 기동을 거부하고 위반 목록을 로그에 남긴다.

| 플래그 | 켜면 |
|---|---|
| `IDEM_HUB_INTERNAL_ALLOW_EMPTY_SIG_SECRET` | 내부 서명키 없이 기동 |
| `IDEM_HUB_INTERNAL_ALLOW_EMPTY_CALLERS`, `IDEM_HUB_WEBHOOK_ALLOW_EMPTY_SECRET`, `idem.hub.keycloak.allow-empty-client-secret`, `idem.hub.ticket.allow-empty-fallback-keys` | 종전 탈출구 (그대로) |
| `IDEM_HUB_BROKER_ALLOW_CILESS_IDENTITY` | CI 없는 인증 결과를 identifierHash 로 세션 발급 (종전 PoC 폴백) |
| `IDEM_HUB_CAST_ALLOW_GENERATED_KEYS` | CAST 서명키 임시 생성 |
| `IDEM_HUB_REGISTRY_ALLOW_EMPTY_AES_KEY` | registry 공유키 없이 기동 (복호화는 실패) |
| `IDEM_HUB_AUTHZ_ALLOW_EMPTY_API_KEY` | authz 키 없이 기동 |
| `idem.kms.local.allow-in-prod`, `idem.kms.vault.allow-empty-token` | KMS 우회 |
| `IDEM_PLUGINS_MOCK_AUTH_ENABLED` | 무검증 Mock 본인확인 — 플러그인 자체가 `!prod & !stage` 프로파일에서만 로드된다 |

prod/stage 에서 **반드시 true** 여야 하는 것: `IDEM_HUB_AUDIT_DB_ENABLED`, `IDEM_HUB_AUDIT_WAL_ENABLED`(1.1), `IDEM_HUB_SECURITY_HEADERS_ENABLED`, `IDEM_HUB_AUTH_RL_ENABLED`, `IDEM_HUB_RATE_LIMIT_ENABLED`, `IDEM_HUB_REDISSON_ENABLED`, `IDEM_HUB_AUTHZ_ENABLED`(1.1).

**런타임 거부 코드** (`E-IDO-116` 의존 장애 · `E-IDO-117` authz 장애 · `E-IDO-118` 주체 미확인 · `E-IDO-119` 세션 저장소 장애 · `E-IDO-120` 서비스 미할당 — 403, 프로파일 `policy.assignment.required` 인 서비스에 할당되지 않은 사용자. 관리자 할당(authz `POST /api/v1/internal/authz/assignments`) 또는 프로파일 `selfSignup` 으로 대응 · `E-IDO-121` 연동 유형 불일치 — 400, OIDC_RP 기관에 Handoff 발급 요청 · `E-IDO-122` 는 2.0 에서 없어졌다(Keycloak client 프로비저닝 실패 — 표준 OIDC 의 client 는 프로파일 그 자체라 만들다 실패할 것이 없다) · `E-IDO-123` 표준 OIDC 서비스의 client 가 아님 — 403, 판정을 청한 `client_id` 의 프로파일이 OIDC_RP 가 아님 · **관리자 인증(S7, `docs/admin-auth.md`)**: `E-IDO-130` 401 관리자 세션 없음/만료 · `E-IDO-131` 403 권한 없음·`X-Requested-With` 없는 쓰기·테넌트 범위 밖 · `E-IDO-132` 401 로그인 실패 · `E-IDO-133` 423 계정 잠김(5회→15분, `POST /api/v1/admin/admins/{id}/unlock`)·비활성 · `E-IDO-134` 401 2단계 실패·대기 토큰 만료 · `E-IDO-135` 400 비밀번호 정책 위반 · `E-IDO-136` 409 마지막 SYSTEM_ADMIN 강등 불가 · `E-IDO-137` 403 첫 로그인 비밀번호 변경 필요 · `E-IDO-138` 404 관리자 없음 · `E-IDO-139` 409 사용자명 중복): 감사 로그(`idem_hub.audit_log`) 의 `RATE_LIMIT_BACKEND_UNAVAILABLE` 등 액션과 함께 §16 플레이북으로 대응한다. 인증 API 가 503 을 내면 먼저 Redis 를 본다.

**단일 로그아웃 (S6 PR-2)**: `POST /api/v1/slo/initiate` 는 FE 세션이 기억한 Keycloak `sid` 로 정확히 그 세션을 끊는다(gate `[KeycloakLogout] 세션 종료(sid)`). gate 로그에 `KEYCLOAK_SESSION_MANAGER_CLIENT_SECRET 이 설정되지 않아` 가 보이면 FE 세션만 끝나고 Keycloak 세션이 남는 상태다. 기관 RP 의 로그아웃이 Idem FE 세션까지 끝내는지는 gate `[BC-LOGOUT] 수신 처리` 와 hub `[IdpLogout] FE 세션 만료` 로 확인한다 — realm 의 내부 client(`idem-gate`·`idem-hub`)에 `backchannel.logout.url` 이 없으면(S6 PR-2 이전 import) 콘솔에서 한 번 넣거나 `keycloak-data` 를 재import 한다.

**표준 OIDC(OIDC_RP) 경로 (2.0 — gate 가 발급한다)**: 기관 RP 의 콜백에 `error=access_denied` 가 오면 `error_description` 첫 토큰이 위 코드다(정책 거부 — 로그인에서 판정한다). `temporarily_unavailable`(콜백의 오류 또는 토큰 엔드포인트의 503)은 gate 가 hub 의 내부 API(`/api/internal/v1/oidc/**`)에 닿지 못했거나 Redis 가 내려간 것이다 — gate 의 로그(`idem.gate.issuer` 패키지)와 hub 로그 `[OidcLogin]` · `[OidcAccess]` 를 본다. 토큰 요청이 전부 `401 invalid_client` 면 그 서비스의 client secret 을 발급하지 않았거나 회전 뒤 옛 값을 쓰는 것이다(콘솔 서비스 상세 → 표준 OIDC client). 발급 엔진의 사건(발급 · 거절 · refresh 재사용 · 폐기 · Back-Channel 결과)은 감사의 `OIDC` 범주에 남는다.

## 4. 데이터베이스 운영

### 4.1 Q-IM (PostgreSQL, 스키마 `qim` — D1 부터. 종전 MariaDB 는 이관 대상)

마이그레이션 위치: `idem-registry/src/main/resources/db/migration/`

| 버전 | 파일 | 변경 요약 |
|---|---|---|
| V1 | `V1__create_schema.sql` | 초기 스키마 |
| V2 | `V2__add_idempotent_consumer.sql` | 멱등 컨슈머 테이블 |
| V3 | `V3__add_ci_encryption_and_status_history.sql` | CI 암호화 + 상태이력 |
| V4 | `V4__fix_social_sso.sql` | 소셜 SSO 보정 |
| V5 | `V5__withdrawal_consent_conversion.sql` | 탈퇴·동의·전환 |
| V6 | `V6__minor_guardian_biz_member.sql` | 미성년·후견·기업회원 |
| V7 | `V7__fix_datetime_timezone.sql` | 시간대(UTC) 정합화 |

Flyway 설정: `baseline-on-migrate=true`, `validate-on-migrate=true`,
`out-of-order=false`. Hibernate `ddl-auto: validate` 이므로 스키마 불일치 시
부팅 실패한다.

운영 메모:
- Dialect: `org.hibernate.dialect.PostgreSQLDialect` (Flyway `db/migration/postgresql/V1__baseline_registry.sql`)
- JDBC URL에 `serverTimezone=UTC&rewriteBatchedStatements=true` 포함
- HikariCP: pool 최대 20, idle 5, connection-test `SELECT 1`

### 4.2 IdO (PostgreSQL, schema=`ido`)

마이그레이션 위치: `idem-hub/src/main/resources/db/migration/`

| 버전 | 파일 |
|---|---|
| V1 | `V1__create_schema.sql` |
| V2 | `V2__add_fe_session.sql` |
| V3 | `V3__add_keycloak_auth.sql` |
| V4 | `V4__add_qim_sp_receiver.sql` |
| V5 | `V5__add_processed_event.sql` |
| V6 | `V6__add_broker_audit_log.sql` |
| V7 | `V7__add_webhook_and_audit.sql` |
| V8 | `V8__seed_agency_api_key_and_fix_webhook.sql` |
| V9 | `V9__add_crypto_key_registry_and_rate_limit.sql` |
| V10 | `V10__extend_auth_result_and_provider_routing.sql` |
| V11 | `V11__add_slo_retention_config.sql` |
| V12 | `V12__add_mfa_aal_schema.sql` |
| V13 | `V13__seed_agency_pattern_scenarios.sql` |
| V14 | `V14__add_cast_token_and_sso_session_link.sql` |
| V15 | `V15__add_provisioning_outbox_and_agency_endpoint.sql` |
| V16 | `V16__add_gateway_inbound_audit.sql` |
| V17 | `V17__add_outbox_next_retry_at.sql` |
| V18 | `V18__update_event_type_constraints.sql` |
| V19 | `V19__anyid_provider_config.sql` |

Flyway 옵션:
- `schemas: ido`, `default-schema: ido`
- `validate-on-migrate: false` (V1 멱등화 후 체크섬 변경 허용)
- `repair-on-migrate: true` — 체크섬 불일치 시 자동 repair 후 migrate
- Hibernate `ddl-auto: validate`

### 4.3 마이그레이션 점검 절차

```bash
# Actuator로 Flyway 적용 상태 확인 (Q-IM)
curl -s http://localhost:8082/actuator/flyway | jq .

# IdO
curl -s http://localhost:8083/actuator/flyway | jq .
```

각 응답의 `migrations[]` 에서 `state=SUCCESS` 인지, `version` 순서가
끊겨있지 않은지 확인한다.

---

### 4.4 백업·복구 (1.1.1 G1-2 — `scripts/ops`)

| 작업 | 명령 | 비고 |
|---|---|---|
| 백업 | `scripts/ops/backup.sh` (compose 기본: 컨테이너 `idem-postgres` 안의 `pg_dump -Fc`; `TARGET=k8s NS=idem` / `TARGET=direct PGHOST=…`) | `backups/idem-idem-<UTC>.dump` + `.sha256` + `.meta`(Flyway 최신 버전·주요 표 행 수). cron: `KEEP=14`. `install.env`·Secret 은 덤프에 없다 |
| 백업 유효성 검증 | `TARGET_DB=idem_restore_check VERIFY_SOURCE_DB=idem scripts/ops/restore.sh backups/<dump>` | 운영 DB 는 그대로, 새 DB 에 복구해 표·행 수 대조. CI 가 매 PR 이렇게 돈다 |
| 운영 DB 복구 | 앱·Keycloak 정지 → `scripts/ops/restore.sh backups/<dump>` → `up -d` → 설치 매뉴얼 §4 ①·②·②′ + 기존 관리자·기관 로그인 | 살아 있는 접속이 있으면 중단(`FORCE=1` 이면 끊는다), DB 재생성 뒤 `pg_restore --no-owner`, Flyway 재적용 없음 |

## 5. Kafka 토픽 운영

> **D1-b (2026-09-21)**: Kafka 는 선택 의존이다. `IDEM_KAFKA_ENABLED`(`idem.messaging.kafka.enabled`) 기본 **false** — 브로커 없이 기동하고 hub 아웃박스는 프로세스 내 배달, 감사는 DB 만, gate·registry·relay 의 Kafka 릴레이는 정지한다(어느 흐름이 멈추는지는 `docs/install.md` §6). 이 절은 `true`(다중 인스턴스·외부 연동, `compose.sso-im*.yml`·Helm 기본) 일 때만 해당한다.

### 5.1 토픽 목록 (코드 참조)

Q-IM (`idem-registry/src/main/resources/application.yml`):
- `idem.registry.user.events` — `cleanup.policy=compact`
- `idem.registry.user.snapshot` — Compacted snapshot

IdO (`idem-hub/src/main/resources/application.yml`):
- `idem.hub.handoff.events` — Handoff Ticket 이벤트
- `platform.session.advisory` — FE 세션 어드바이저리
- `idem.gate.auth.events` — 인증 이벤트 (default; `IDEM_HUB_KAFKA_TOPIC_AUTH_EVENTS` 로 변경)
- `idem.registry.user.events` (구독) — Q-IM 사용자 이벤트
- `idem.registry.user.snapshot` (구독)
- `idem.registry.agency.events` — 기관 이벤트 (파티션 3, 보존 365일 — 주석 명시)
- `idem.registry.sp.member.events` — **deprecated** (마이그레이션 완료 후 제거 예정)

### 5.2 컨슈머 그룹

| 그룹 | 환경변수 / 키 | 구독 토픽 |
|---|---|---|
| `idem-registry-consumer` | `spring.kafka.consumer.group-id` (q-im) | q-im 자체 컨슈머 |
| `idem-hub-registry-consumer` | `idem.hub.kafka.consumer-group-qim` | `idem.registry.user.events`, `idem.registry.user.snapshot` |
| `ido-qsign-consumer` | `idem.hub.kafka.consumer-group-qsign` | `idem.gate.auth.events` |
| `ido-fe-advisory-consumer` | `idem.hub.kafka.consumer-group-fe-advisory` | `platform.session.advisory` |
| `ido-qim-member-consumer` | `idem.hub.kafka.consumer-group-qim-member` | `idem.registry.user.events` (SP 수신용) |
| `ido-handoff-consumer` | `idem.hub.kafka.consumer-group-handoff` | `idem.hub.handoff.events` → Webhook Dispatcher |
| `ido-qim-sp-member-consumer` | (deprecated) | `idem.registry.sp.member.events` |

### 5.3 파티션·복제 설정

PoC 기본값(`docker-compose.yml`): 파티션 6, 복제 1, ISR 1.

운영 3-broker 전환 시 환경변수:
```
IDEM_HUB_KAFKA_PARTITION_COUNT_MAIN=12
IDEM_HUB_KAFKA_PARTITION_COUNT_DLQ=6
IDEM_HUB_KAFKA_REPLICATION_FACTOR=3
IDEM_HUB_KAFKA_MIN_INSYNC_REPLICAS=2
```

토픽 초기 생성은 `infra/docker/kafka/create-topics.sh` 가 담당한다(컴포즈
`kafka-init` 서비스에서 1회 실행).

### 5.4 Compacted 토픽 점검

`idem.registry.user.events`, `idem.registry.user.snapshot` 은 compact 정책이므로 Log Cleaner
스레드(`KAFKA_LOG_CLEANER_ENABLE=true`, `THREADS=2`)가 동작해야 한다.
Kafka-UI(8090) → `Topics → 토픽명 → Config` 에서 `cleanup.policy=compact`
및 `min.cleanable.dirty.ratio=0.5` 확인.

### 5.5 Producer 트랜잭션

- Q-IM: `transactional.id=q-im-tx-producer`
- IdO: `transactional.id=ido-tx-producer`
- 컨슈머 `isolation.level=read_committed`

→ 트랜잭션 깨진 메시지는 컨슈머가 읽지 않으므로 운영 중 transactional id 변경 시
기존 producer fence가 일어남에 주의.

---

## 6. Outbox 릴레이 운영

### 6.1 Q-IM Outbox

코드: `idem-registry/src/main/java/io/github/hipstermin/idem/registry/outbox/OutboxServiceImpl.java`

설정(`idem.registry.outbox.*`):
- `relay-interval-ms: 500` — PENDING 폴링 주기
- `batch-size: 100`
- `max-retry: 5` (초과 시 영구 `FAILED`)
- `retry-back-off-ms: 1000`
- `retry-interval-ms: 30000` — FAILED 재시도 스케줄러 주기

핵심 메서드:
- `OutboxService.publishInTx(DomainEvent)` — 트랜잭션 내 INSERT
- `OutboxService.relayPendingEvents()` — PENDING → PUBLISHED
- `OutboxService.relayFailedEvents()` — FAILED 재시도

`SnapshotService` 가 임계치에 도달한 사용자에 대해 `idem.registry.user.snapshot` 으로
스냅샷 이벤트를 추가 발행한다.

### 6.2 IdO Outbox & Webhook

설정(`idem.hub.outbox.*`):
- `relay-enabled: true` — Kafka 미사용 환경에서는 false로 폴링 정지
- `relay-interval-ms: 500`, `batch-size: 100`, `max-retry: 3`

Q-IM 회원 이벤트 릴레이(`idem.hub.registry-outbox.*`):
- `relay-enabled: true`
- `relay-interval-ms: 1000`
- `batch-size: 50`, `max-retry: 5`

Webhook 릴레이(`idem.hub.webhook.*`):
- `relay-interval-ms: 500`
- `relay-batch-size: 50`
- `connect-timeout-ms: 3000`, `read-timeout-ms: 8000`
- `signing-secret`: `IDEM_HUB_WEBHOOK_SIGNING_SECRET` (HMAC-SHA256)

### 6.3 잔여 PENDING 모니터링

Prometheus에서 다음 메트릭을 추적(앱 자체 메트릭, `/actuator/prometheus`):

- `outbox_pending_total` — PENDING 건수
- `outbox_failed_total` — FAILED 건수
- `outbox_relay_duration_seconds` — 발행 latency
- `webhook_dispatch_attempts_total{result="success|failure"}` — Webhook 결과

대시보드: `infra/monitoring/dashboards/idem-overview.json` (Grafana 진입 시 기본 로딩).

### 6.4 수동 재시도

운영 데이터베이스에서 다음 쿼리로 재시도 가능:

```sql
-- Q-IM (PostgreSQL, 스키마 qim)
UPDATE outbox SET status='PENDING', retry_count=0, error_message=NULL
WHERE event_id IN (...);

-- IdO (PostgreSQL, schema=ido)
UPDATE idem_hub.outbox SET status='PENDING', retry_count=0, next_retry_at=NOW()
WHERE event_id IN (...);
```

`next_retry_at` 컬럼은 V17 마이그레이션으로 도입되었다.

---

## 7. Feature Flag 운영

IdO는 단계적 롤아웃을 위해 다수의 Feature Flag를 가진다. 모두 환경변수
오버라이드 가능. (`idem-hub/src/main/resources/application.yml` 참조)

| Flag (env) | 기본값 | 역할 |
|---|---|---|
| `IDEM_HUB_AUTH_RL_ENABLED` | true | NICE/OACX 인증 IP rate limit |
| `IDEM_HUB_RATE_LIMIT_ENABLED` | true | 기관별 TPS/Daily 제한 |
| `IDEM_HUB_REDISSON_ENABLED` | true | Redisson 분산 락 (K8s 다중 Pod 시 필수) |
| `IDEM_HUB_SECURITY_HEADERS_ENABLED` | true | 보안 응답 헤더 필터 |
| `IDEM_HUB_AUTH_TRACING_ENABLED` | true | OTel 분산 추적 AOP |
| `IDEM_HUB_RETENTION_ENABLED` | **false** | 개인정보 파기 스케줄러 (활성 전 dry-run 필수) |
| `IDEM_HUB_RETENTION_DRY_RUN` | **true** | 실제 삭제 전 시뮬레이션 |
| `IDEM_HUB_RETENTION_DAYS` | 365 | 보존기간 (법무 확정 필요) |
| `IDEM_HUB_OUTBOX_RELAY_ENABLED` | true | IdO Outbox 폴링 |
| `IDEM_HUB_REGISTRY_OUTBOX_RELAY_ENABLED` | true | Q-IM 이벤트 릴레이 |
| `IDEM_HUB_PROVISIONING_ENABLED` | **false** | F-20 전 기관 프로비저닝 (Phase 2↑) |
| `IDEM_HUB_PROVISIONING_DRY_RUN` | true | F-22 시뮬레이션 |
| `IDEM_HUB_PROVISIONING_RELAY_ENABLED` | false | F-21 릴레이 |
| `IDEM_HUB_GATEWAY_INBOUND_ENABLED` | false | F-23 인바운드 이벤트 수신 (Phase 3-A↑) |
| `IDEM_HUB_GATEWAY_OUTBOUND_ENABLED` | false | F-24 아웃바운드 발송 (Phase 3-B↑) |
| `IDEM_HUB_GATEWAY_IDEMPOTENCY_ENABLED` | true | F-25 멱등 중복 방어 |
| `IDEM_HUB_HMAC_SIG_REQUIRED` | false | F-26 HMAC 서명 필수화 (Phase 4↑) |
| `IDEM_HUB_AGENCY_KEY_AUDIT_LOG` | true | F-27 API Key 감사 |
| `IDEM_HUB_AUDIT_KAFKA_ENABLED` | true | 감사 Kafka 발행 (Kafka 없는 환경 false 권장) |
| `IDEM_HUB_AUDIT_DB_ENABLED` | true | **운영에서 false 금지** |
| `IDEM_HUB_SCIM_RELAY_ENABLED` / `_RELAY_INTERVAL_MS` / `_MAX_RETRY` / `_ALLOW_PRIVATE_HOSTS` · 비밀 `SECRETS_AGENCY_{CODE}_SCIM_TOKEN` | true / 2000 / 5 / false | 1.1: SCIM 아웃바운드 릴레이 · 기관별 Bearer 토큰(프로파일 `credentialRef` 가 가리킨다) |
| `IDEM_HUB_AI_ENABLED` / `_BASE_URL` / `_MODEL` / `_ALLOW_PUBLIC_ENDPOINT` · 비밀 `IDEM_HUB_AI_API_KEY` | false / http://idem-ai:11434/v1 / qwen2.5:7b / false | 1.1: AI 운영 보조(선택 컨테이너 `idem-ai`) — 콘솔의 프로파일 초안·감사 요약·장애 요약. 호출마다 감사 `ADMIN/AI_*`(내용 없이 모델·크기). 인증 경로와 무관 |
| `IDEM_HUB_AUDIT_ANOMALY_ENABLED` / `_INTERVAL_MS` / `_OFF_HOURS_START` / `_OFF_HOURS_END` / `_LOGIN_FAILURE_BURST` / `_AGENCY_FAILURE_BURST` | true / 30000 / 22 / 7 / 5 / 20 | 1.1: 감사 이상 탐지(관찰 모드) — `audit_anomaly_flag` 에 플래그만, 지표 `audit.anomaly.*`, 콘솔 "이상 징후"에서 검토. `docs/audit-anomaly.md` |
| `IDEM_PUBLIC_URL_HUB` / `IDEM_HUB_HANDOFF_LOGIN_BROKER_PROVIDERS` | localhost:8083 / (없음) | 1.1: 코어 로그인 프런트가 브라우저를 되돌릴 hub 바깥 주소 / 선택 화면의 브로커 제공자 |
| `IDEM_HUB_AUDIT_WAL_ENABLED` / `_DIR` / `_REPLAY_INTERVAL_MS` | true / `./data/audit-wal` / 60000 | 1.1: DB 저장 실패 감사 항목의 로컬 WAL 폴백·재생. **운영에서 false 금지**. 디렉터리는 볼륨에(compose `hub-audit-wal`, Helm `hub.auditWal`) |
| `IDEM_HUB_KMS_ENABLED` | false | KMS 활성화 |
| `IDEM_HUB_KMS_PROVIDER` | vault | vault / nhn / noop |

상태 확인: `GET /actuator/features` (Actuator exposure include 에 `features` 포함됨).

---

## 8. KMS (Vault) 운영

`idem.kms.*` 설정. 컨테이너: `vault` (`infra/docker/docker-compose.yml`).

### 8.1 Vault 초기 설정 (개발 환경)

Dev 모드(`-dev`)는 인메모리이며 재시작 시 초기화된다. 운영은 Raft 백엔드 + TLS 필수.

```bash
export VAULT_ADDR=http://localhost:8200
export VAULT_TOKEN=dev-root-token   # docker-compose .env의 VAULT_TOKEN

vault secrets enable transit
vault write -f transit/keys/idem-handoff-key
```

### 8.2 인증 방식

- `VAULT_AUTH_METHOD=token` — 개발용 (Root Token)
- `VAULT_AUTH_METHOD=approle` — 자체 호스팅
- `VAULT_AUTH_METHOD=kubernetes` — **K8s 운영 권장** (Pod ServiceAccount)

`idem.kms.vault.allow-empty-token=false` (기본) 이므로 토큰 미설정 시
부팅 차단된다.

### 8.3 헬스 체크

`management.endpoint.health.group.readiness.include` 에 `kms` 가 포함되어 있어
Vault 다운 시 readiness probe FAIL → K8s 가 트래픽을 차단한다.
(`VaultKmsHealthIndicator` → `@Component("kms")`).

### 8.4 키 로테이션

`idem.hub.crypto.rotation-enabled=true` + `rotation-check-cron: "0 0 * * * *"`
(매 시 정각). Handoff Ticket 폴백 키는 `idem.hub.ticket.aes-key` / `hmac-key`
이며 90일 주기(`idem.hub.ticket.key-rotation-days`) 권장, grace period 24시간.

---

## 9. 본인인증(NICE/OACX) Resilience

`idem.hub.auth.*` + `resilience4j.*` 에 Circuit Breaker / Retry / TimeLimiter 정의.

| 인스턴스 | Sliding window | Failure rate | Open wait | Retry | TimeLimiter |
|---|---|---|---|---|---|
| `qim-client` | 10 | 60% | 15s | 3회 / 300ms | 5s |
| `keycloak-client` | 10 | 50% | 30s | 3회 / 500ms | 5s |
| `nice-api-client` | 10 | 50% | 30s | 2회 / 500ms (Exp backoff x2) | 12s |
| `integration-auth-client` | 10 | 50% | 60s | 2회 / 500ms (Exp backoff x2) | 12s |

운영 시 NICE/통합인증 외부 점검 공지 발생 시 임시로
`IDEM_HUB_AUTH_RL_ENABLED=false` 또는 Circuit Open 상태를 모니터링한다.

CB 상태 메트릭:
- `resilience4j_circuitbreaker_state{name="nice-api-client",state="open"}`

---

## 10. 기관(Agency) 운영

엔드포인트: `idem-hub/src/main/java/io/github/hipstermin/idem/idem-hub/admin/AgencyAdminController.java`

| Method | Path | 설명 |
|---|---|---|
| POST | `/admin/agencies` | 기관 생성 |
| GET | `/admin/agencies` | 기관 목록 (paging) |
| GET | `/admin/agencies/{agencyCode}` | 단건 조회 |
| PUT | `/admin/agencies/{agencyCode}` | 수정 |
| POST | `/admin/agencies/{agencyCode}/activate` | 활성화 |
| POST | `/admin/agencies/{agencyCode}/deactivate` | 비활성화 |
| POST | `/admin/agencies/{agencyCode}/rotate-key` | API 키 로테이션 (PBKDF2 해시 저장) |
| GET | `/admin/agencies/{agencyCode}/history` | 변경 이력 |
| GET | `/admin/agencies/{agencyCode}/stats` | 통계 |

**개명 4b (S9, 2026-09-25)**: 설정 키·환경변수·앱 이름·Redis 접두·Kafka 이름이 `idem.*`/`IDEM_<모듈>_*`/`idem-*` 로 바뀌었다(`docs/naming.md` §3.1). 구 이름은 한 릴리스 동안 호환 계층이 받아 주며 기동 로그 `[Idem 개명] 구 이름 N개…` 로 확인한다. 업그레이드 절차: (1) `install.env`·외부 yml 의 이름을 표대로 옮긴다 (2) 앱을 내리고 Redis 를 비운다(`FLUSHALL` — 세션·레이트리밋·멱등 키, 사용자는 재로그인) (3) Kafka 를 쓰면 컨슈머 그룹이 `idem-*-consumer` 로 새로 시작하므로 남은 메시지를 먼저 비우거나 오프셋을 옮긴다 (4) Prometheus `job`·대시보드는 `infra/monitoring` 의 새 라벨로.

**개명 5단계 (S9 PR-2)**: DB `onepass`→`idem`, 역할 `onepass`→`idem`, 스키마 `ido`/`qsign`/`qim`/`authz`→`idem_hub`/`idem_gate`/`idem_registry`/`idem_authz`, Keycloak realm `onepass`→`idem`(issuer `…/realms/idem`), client `q-sign-client`/`ido-client`→`idem-gate`/`idem-hub`, CAST 폼 필드 `onepass_sso`→`idem_sso`, `auth_result.source_system` `ido-*`→`idem-hub-*`(V26). 업그레이드: (1) 앱·Keycloak 정지 (2) `scripts/upgrade/rename-db-1.0.sh`(DB·역할·스키마 rename, 멱등; `--dry-run` 지원; `IDEM_DB_PASSWORD` 를 주면 역할 rename 뒤 비밀번호를 다시 설정 — 1.0.1 부터 `PGUSER=onepass` 로 실행해도 된다) (3) `install.env` 의 `DB_USERNAME`·변수명 확인 (4) `keycloak-data` 볼륨 삭제 후 기동(realm `idem` import) — 기관 OIDC client 는 프로파일 재저장으로 재생성, secret 재전달 (5) 앱 기동 — 스키마를 미리 옮기지 않았다면 첫 기동에서 `[Idem 개명] 스키마 ido → idem_hub` 뒤 Flyway 검증이 체크섬 불일치만 보고하면 1회 repair 한다(마이그레이션 파일의 스키마 접두가 바뀌어 체크섬이 다르다; 1.0.1 부터 매 기동 repair 가 아니다). 끝나면 `IDEM_NAMING_LEGACY_REPAIR=false`. 구·신 스키마가 둘 다 있고 새 쪽에 이력이 없으면 기동을 거부한다(빈 새 스키마를 DROP). 관리자 계정(`idem_hub.admin_user`)은 그대로 옮겨지므로 기존 비밀번호·인증 앱으로 들어간다(부트스트랩 비밀번호는 새 설치본에만). 기관 쪽: issuer·CAST 필드명 변경을 통보한다.

관리 API 는 관리자 세션(쿠키 `idemAdminSid`, 2단계 TOTP) 과 쓰기 요청의 `X-Requested-With` 헤더가 필요하다(S7, `docs/admin-auth.md`). 인증된 관리자 사용자명이 audit log 의 actor 로 기록되고, 인증·인가 사건 자체는 `event_category=ADMIN` 으로 남는다. 감사 조회는 `GET /api/v1/admin/audit`.

기관 → IdO 인바운드(F-23)는 `IDEM_HUB_GATEWAY_INBOUND_ENABLED=true` 가 필요하며,
`X-Agency-Code` + HMAC 헤더(`IDEM_HUB_HMAC_SIG_REQUIRED=true` 시) 로 인증한다.
키 검증은 `idem.hub.gateway.AgencyHmacKeyStore` 가 담당.

---

## 11. Q-IM API 운영 진단

운영자가 데이터 정합성을 확인할 때 사용하는 주요 엔드포인트
(`idem-registry/src/main/java/io/github/hipstermin/idem/registry/api/`):

| Controller | Method | Path | 용도 |
|---|---|---|---|
| `UserController` | POST | `/api/v1/users` | 회원 등록/조회 |
| `UserController` | GET | `/api/v1/users/{qimUserId}` | 단건 조회 |
| `UserController` | GET | `/api/v1/users/by-hash` | CI 해시 기반 조회 |
| `UserController` | PUT | `/api/v1/users/{qimUserId}/status` | 상태 변경 |
| `UserController` | POST | `/api/v1/users/{qimUserId}/withdraw` | 탈퇴 |
| `UserController` | GET | `/api/v1/users/{qimUserId}/di` | DI 조회 |
| `MemberLookupController` | POST | `/api/v1/member-lookup/by-ci` | 평문 CI 기반 조회 |
| `MemberLookupController` | POST | `/api/v1/member-lookup/by-hash` | SHA-256 해시 조회 |
| `ConsentController` | POST | `/api/v1/consents/agree` | 동의 등록 |
| `ConsentController` | POST | `/api/v1/consents/withdraw` | 동의 철회 |
| `ConsentController` | GET | `/api/v1/consents/status` | 현재 동의 상태 |
| `ConversionController` | POST | `/api/v1/conversion/initiate` | 회원 전환 시작 |
| `ConversionController` | POST | `/api/v1/conversion/link` | 계정 연결 확정 |
| `GuardianConsentController` | POST | `/api/v1/guardian-consent` | 보호자 동의 |
| `WithdrawalController` | POST | `/api/v1/withdrawal` | 탈퇴 신청 |
| `WithdrawalController` | DELETE | `/api/v1/withdrawal/schedule` | 예약 탈퇴 취소 |
| `QimStatusController` | GET | `/api/v1/qim-status/{qimUserId}` | 통합 상태 조회 |

모든 호출은 `X-Internal-Api-Key: $IDEM_REGISTRY_INTERNAL_API_KEY` 필요 (IdO 호출 동일).

`GlobalExceptionHandler` 가 표준 에러 응답을 반환한다 — 추적 시 `correlationId`
와 `errorCode` 를 우선 확인한다.

---

## 12. 개인정보 파기 (Retention)

스케줄러: `idem-hub/src/main/java/io/github/hipstermin/idem/idem-hub/retention/PersonalDataRetentionScheduler.java`

기본 동작:
1. `executeRetentionPolicy()` 가 주기적으로 실행 (cron은 클래스 내 어노테이션 확인).
2. `findExpiredWithdrawnMembers(retentionCutoff)` 로 보존기간 만료된 탈퇴자 조회.
3. `purgePersonalData(instMbrId)` 로 개인정보 파기 (`IDEM_HUB_RETENTION_DRY_RUN=true`
   시 실제 삭제 없이 로그만).
4. `publishRetentionAuditLog(...)` 로 감사 로그 발행.

운영 절차 (코드상 안전장치):
1. `IDEM_HUB_RETENTION_DAYS` 를 법무팀 확정값으로 설정.
2. `IDEM_HUB_RETENTION_DRY_RUN=true` 로 최소 2주 관찰 → `retention_audit_log` 검토.
3. 검토 완료 후 `IDEM_HUB_RETENTION_DRY_RUN=false`, `IDEM_HUB_RETENTION_ENABLED=true` 전환.
4. 매 실행 후 감사 로그(`retention_audit_log` 테이블 + Kafka 토픽) 자동 발행.

---

## 13. 헬스·관측 (Actuator)

### 13.1 노출 엔드포인트

세 서비스 모두 `management.endpoints.web.exposure.include` 에 다음 포함:

- `/actuator/health` (probes: liveness, readiness)
- `/actuator/info`
- `/actuator/metrics`
- `/actuator/prometheus` — Prometheus scrape (1.1.1 부터 hub·gate·registry·authz 네 앱 모두; 1.0.x 는 레지스트리 미등록으로 404 였다)
- `/actuator/flyway`
- (IdO 전용) `/actuator/features`

### 13.2 IdO Health Group

```yaml
management.endpoint.health.group:
  liveness:
    include: livenessState
  readiness:
    include: readinessState, db, redis, kms
```

→ Kafka 다운은 readiness FAIL 사유가 아님(메트릭으로만 추적).
→ KMS(Vault) 다운은 readiness FAIL 사유 → 트래픽 차단.

### 13.3 OTel 분산 추적

```yaml
management.tracing.sampling.probability: ${TRACING_SAMPLING_PROBABILITY:1.0}
management.opentelemetry.tracing.export.otlp.endpoint: ${OTLP_ENDPOINT:http://localhost:4318/v1/traces}
```

> 2.0(Spring Boot 4)부터 속성 키가 `management.otlp.tracing.endpoint` 에서 위 이름으로 바뀌었다. 환경변수 `OTLP_ENDPOINT` 는 그대로다.
> 내보내기만 끄려면 `management.tracing.export.otlp.enabled=false` (hub `application-local.yml` 이 이렇게 한다).

운영 권장 샘플링: **0.1 ~ 0.3** (10% ~ 30%). W3C TraceContext (`traceparent`)
헤더로 FE → IdO → Q-IM / Q-Sign 추적.

### 13.4 Prometheus & Grafana

- Prometheus 설정: `infra/monitoring/prometheus/prometheus.yml`
- 알람 규칙: `infra/monitoring/prometheus/alert_rules.yml`
- 대시보드: `infra/monitoring/dashboards/idem-overview.json`
- 로그: Loki + Promtail (컨테이너 label `logging=promtail` 인 서비스만 수집)

---

## 14. 보안 응답 헤더 / CORS

`IDEM_HUB_SECURITY_HEADERS_ENABLED=true` 시 `SecurityHeadersFilter` 가 활성화된다.
CORS 는 `idem.hub.cors.allowed-origins` 환경변수로 통제:

```yaml
idem.hub.cors:
  enabled: true
  allowed-origins:
    - ${CORS_ORIGIN_DEV:http://localhost:3000}    # React dev
    - ${CORS_ORIGIN_PROD:http://localhost:3001}   # Nginx React
```

운영 배포 시 실제 도메인으로 변경. `idem.hub.fe.allowed-return-urls` 도 동일하게
ConfigMap 또는 환경변수로 주입한다(기관 callback whitelist 보조).

기본 등록된 운영 URL:
- `https://www.smes.go.kr` / `https://www.bizinfo.go.kr` / `https://www.mss.go.kr`
- `https://www.sbiz.or.kr` / `https://www.fanfan.or.kr` / `https://www.kosmes.or.kr`

---

## 15. 인증 흐름 운영 메모

### 15.1 브로커 진입

브로커 진입(`GET /api/v1/broker/{이름}/authorize`)은 **직접 브로커** 인증 수단만 처리한다(2.0).
- `MOBILE_ID` / `EASY_SIGN` / `JOINT_CERT` / `FINANCIAL_CERT` / `PRIVATE_ID`
  → 플러그인의 `DirectBrokerAdapter`(KR 에디션 `idem-plugin-anyid`)
- 기타 비표준(PASS 등) → `NonOidcBrokerAdapter`

1.2 의 `IDEM_HUB_BROKER_MODE`(`qsign` / `keycloak` — 표준 OIDC 사업자를 Keycloak 으로 중계)는 없어졌다. 외부 OIDC 사업자(카카오 · 네이버 등)를 청하면 `502 E-IDP-401` 로 거절한다 — 그런 사업자를 hub 의 인증 수단으로 직접 붙이는 일은 2.1 후보다.

### 15.2 FE Session (BFF)

`idem.hub.fe.session.*`:
- `sliding-ttl-minutes: 30` — 활동 시 갱신
- `absolute-timeout-minutes: 480` — 절대 만료 8시간
- 쿠키: `feSessionId`, `HttpOnly`, `Secure`, `SameSite=Lax`

### 15.3 Handoff Ticket

`idem.hub.ticket.*`:
- `ttl-seconds: 60` — 1회성
- `encryption-algorithm: AES-256-GCM`
- `signing-algorithm: HMAC-SHA256`
- `key-rotation-days: 90`, `key-grace-period-hours: 24`
- `reuse-block-threshold: 3` — 재사용 시도 3회 시 차단

---

## 16. 장애 대응 플레이북

### 16.1 부팅 실패 (CrashLoopBackOff)

가장 빈번한 원인은 운영 필수 환경변수 누락이다. 다음을 순서대로 확인:

```bash
# 컨테이너 로그
docker logs idem-hub --tail=200 | grep -E "validate|empty|required|fail"
docker logs idem-registry --tail=200 | grep -E "validate|empty|required|fail"

# 검증 메서드 위치
# - q-im: CiCryptoServiceImpl.validateKeyV1(), DiGenerationService.validateDiSecret()
# - ido : KeyVersionRegistry.validateFallbackKeys(),
#         WebhookDispatcherService.validateSigningSecret(),
#         KeycloakProperties.validateClientSecret()
```

각 검증 클래스의 메시지를 보고 누락된 환경변수를 식별한다.

### 16.2 Kafka 발행 누락 (Outbox PENDING 증가)

1. `outbox_pending_total` 메트릭 알람.
2. Kafka-UI(8090) 에서 토픽 상태(파티션 leader, ISR) 확인.
3. Kafka 정상이면 앱 측 점검:
   - `IDEM_HUB_OUTBOX_RELAY_ENABLED=true` 여부
   - 트랜잭션 ID 충돌 (producer fence)
   - Resilience4j CB Open 여부 (`kafka` 자체에는 CB 미설정)
4. 수동 재시도: §6.4 SQL.

### 16.3 Vault 다운 → 트래픽 차단

readiness probe FAIL 로 K8s가 자동으로 endpoint에서 제외한다. 단,
`idem.kms.enabled=false` 로 임시 우회 가능. **운영 우회는 보안 사고이므로
승인 절차 + 사후 키 재발급 필요**.

### 16.4 NICE/OACX 외부 점검

1. Resilience4j CB가 Open으로 전환되면서 fast-fail 시작.
2. FE에서는 인증 시작 시 사용자에게 점검 안내 메시지 표시 필요(별도 FE 작업).
3. 점검 종료 후 자동 Half-Open → Closed 복귀(`wait-duration-in-open-state`).

### 16.5 데이터 정합성 깨짐 (Q-IM ↔ IdO)

1. `idem.registry.user.snapshot` 토픽의 최신 메시지로 IdO 캐시 재구축 가능.
2. 재구축이 필요한 사용자 ID에 대해 `SnapshotService.publishSnapshot(...)` 강제 호출
   (개발자/오퍼레이터 도구로 한정).
3. IdO `idem.hub.registry.cache-ttl-seconds: 300` 만료 후 자동 재조회됨.

---

## 17. 정기 점검 체크리스트

### 일간
- [ ] Grafana `idem-overview` 대시보드 SLA 패널 (P95 latency, 5xx rate)
- [ ] `outbox_pending_total` < 100 (각 모듈)
- [ ] `webhook_dispatch_attempts_total{result="failure"}` 증가 추세 없음
- [ ] CB Open 카운트 0

### 주간
- [ ] Kafka 토픽별 lag 점검(특히 `ido-handoff-consumer`)
- [ ] Vault Transit 키 사용량 / 에러 로그
- [ ] `retention_audit_log` (dry-run 단계) 결과 리뷰
- [ ] 마이그레이션 추가 여부 (`git log --oneline idem-registry/src/main/resources/db idem-hub/src/main/resources/db`)

### 월간
- [ ] AES/HMAC 키 회전 일정 점검 (90일)
- [ ] 기관 API Key 회전 권고 (PBKDF2 해시 갱신: `/admin/agencies/{code}/rotate-key`)
- [ ] Keycloak / Any-ID 인증서 만료일 확인
- [ ] Docker 이미지 보안 패치 (postgres, kafka, keycloak, vault)

---

## 부록 A. 포트 빠른 참조

| 서비스 | 호스트 포트 | 비고 |
|---|---|---|
| Q-Sign | 8081 | |
| Q-IM | 8082 | |
| IdO | 8083 | |
| Agency-Stub | 8084 | |
| Schema Registry | 8085 | profile=schema |
| Keycloak | 8088 | profile=keycloak |
| Kafka-UI | 8090 | `admin/admin` |
| Adminer | 8091 | profile=tools |
| Kafka | 9092 (외부) | |
| JMX | 9999 | |
| Prometheus | 9090 | profile=monitoring |
| Grafana | 3002 | `admin/admin` |
| Loki | 3100 | |
| React SPA | 3001 | profile=optionB |
| React Dev (mount) | 3000 | idem-console/frontend |
| pgAdmin | 5050 | profile=tools |
| Redis Insight | 5540 | |
| PostgreSQL | 5432 | |
| Redis | 6379 | |
| Zookeeper | 2181 | |
| Vault | 8200 | |

## 부록 B. 환경변수 → 컴포넌트 매핑 요약

| Prefix | 컴포넌트 |
|---|---|
| `QIM_*` | Q-IM |
| `IDO_*` | IdO |
| `QSIGN_*` | Q-Sign |
| `ANYID_*` | Any-ID 연동 (IdO) |
| `KEYCLOAK_*` | Keycloak (IdO + Q-Sign) |
| `NICE_*` / `OACX_*` / `INTEGRATION_AUTH_*` | 본인인증 (IdO) |
| `VAULT_*` | Vault KMS (IdO) |
| `KAFKA_SERVERS` | 공통 |
| `REDIS_*` | 공통 |
| `DB_*` | PostgreSQL (Q-Sign, IdO, Agency-Stub) |
| `CORS_ORIGIN_*` | IdO BFF |
| `OTLP_ENDPOINT` / `TRACING_SAMPLING_PROBABILITY` | 공통 (OTel) |

## 부록 C. 참고 코드 위치

- 부팅 가드:
  - `idem-registry/src/main/java/io/github/hipstermin/idem/registry/crypto/CiCryptoServiceImpl.java`
  - `idem-registry/src/main/java/io/github/hipstermin/idem/registry/identity/DiGenerationService.java` (위치는 패키지 검색)
  - `idem-hub/src/main/java/io/github/hipstermin/idem/idem-hub/crypto/KeyVersionRegistry.java`
  - `idem-hub/src/main/java/io/github/hipstermin/idem/idem-hub/webhook/WebhookDispatcherService.java`
- Outbox:
  - `idem-registry/.../qim/outbox/OutboxServiceImpl.java`, `SnapshotServiceImpl.java`
  - `idem-hub/.../idem-hub/webhook/` (Webhook Outbox Relay)
- Admin:
  - `idem-hub/.../idem-hub/admin/AgencyAdminController.java`
  - `idem-hub/.../idem-hub/admin/AgencyAdminService.java`
- Retention:
  - `idem-hub/.../idem-hub/retention/PersonalDataRetentionScheduler.java`
- Health 그룹:
  - `idem-hub/src/main/resources/application.yml` (라인 ~842, `management.endpoint.health.group`)

> 본 메뉴얼은 코드 변경 시 함께 갱신되어야 한다. 환경변수·토픽·마이그레이션
> 버전을 변경한 PR 은 본 문서 동기화를 체크리스트에 포함하라.
