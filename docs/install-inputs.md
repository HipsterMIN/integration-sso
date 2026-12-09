# Idem 설치 입력값 목록

> S9 PR-3. 설치자가 **준비해야 하는 값 전부**를 한 표에 모았다. compose 단일 설치본(`infra/docker/install.env.example`)과 Helm 차트(`infra/helm/idem`)는 같은 키 이름을 쓴다 — compose 는 `install.env`, Helm 은 Secret `idem-app-secrets`(앱 비밀) + `idem-db-secret`(DB 사용자) + values.
> 절차는 `docs/install.md`, Helm 은 `infra/helm/idem/README.md`.

## 1. 생성 규칙

| 표기 | 만드는 법 | 쓰임 |
|---|---|---|
| **b64-32** | `openssl rand -base64 32` | AES-256 키 · HMAC 키 · 내부 서명 |
| **hex-32** | `openssl rand -hex 32` | API 키 · Keycloak client secret |
| **pw** | 사람이 정하거나 `openssl rand -base64 18` | 비밀번호 (관리자는 정책: 10자 이상, 대/소문자·숫자·특수문자 중 3종, 사용자명 포함 금지) |
| **ed25519** | `openssl genpkey -algorithm ed25519 -out cast.pem` → DER Base64 (§3) | CAST(SSO 토큰) 서명키 쌍 |

## 2. 비밀 (Secret) — 회전하면 무엇이 깨지는가

| 키 | 규칙 | 누가 읽나 | 회전 영향 |
|---|---|---|---|
| `IDEM_DB_PASSWORD` (Helm: `idem-db-secret`/password) | pw | PostgreSQL 사용자 `idem` · Keycloak · 모든 앱 | DB 쪽과 같이 바꾸고 전부 재기동 |
| `KEYCLOAK_ADMIN_PASSWORD` | pw | Keycloak 관리 콘솔(설치자만) — 1.2 부터 컨테이너 안에서는 Keycloak 26 의 `KC_BOOTSTRAP_ADMIN_PASSWORD`(첫 기동·빈 DB 에만 쓰인다; 키 이름은 그대로) | 없음(기존 설치본의 관리자는 DB 에 있다) |
| `IDEM_HUB_INTERNAL_SIG_SECRET` | 32자 이상 문자열(base64 디코딩 없이 그대로 HMAC 키) | gate ↔ hub 내부 서명 | 둘 다 재기동. 진행 중 요청 실패 |
| `IDEM_HUB_INTERNAL_API_KEY_GATE` | hex-32 | hub(내부 호출자 키 목록 — gate 는 1.0 에서 서명(`IDEM_HUB_INTERNAL_SIG_SECRET`)만 쓰고 이 키는 부르지 않는다; 필수 검사 때문에 값은 있어야 한다) | hub 재기동 |
| `IDEM_HUB_INTERNAL_API_KEY_RELAY` | hex-32 | hub(내부 호출자 키 목록 — relay 는 1.0 에서 이 키를 쓰지 않는다; 필수 검사 때문에 값은 있어야 한다) | hub 재기동 |
| `IDEM_REGISTRY_INTERNAL_API_KEY` | hex-32 | registry(검증) · hub(`IDEM_HUB_REGISTRY_INTERNAL_API_KEY`) · 회원 이관 도구 | 둘 다 재기동 |
| `IDEM_AUTHZ_INTERNAL_API_KEY` | hex-32 | authz(검증) · hub(`IDEM_HUB_AUTHZ_INTERNAL_API_KEY`) | 둘 다 재기동. 비면 hub 가 기동 거부(D2) |
| `IDEM_GATE_KEYCLOAK_CLIENT_SECRET` | hex-32 | Keycloak client `idem-gate` · gate | realm 재import 또는 Keycloak 콘솔에서 같이 변경 |
| `KEYCLOAK_CLIENT_SECRET` | hex-32 | Keycloak client `idem-hub` · hub | 같음 |
| `KEYCLOAK_PROVISIONER_CLIENT_SECRET` | hex-32 | Keycloak client `idem-provisioner` · hub(기관 OIDC client 프로비저닝) | 같음 |
| `KEYCLOAK_SESSION_MANAGER_CLIENT_SECRET` | hex-32 | Keycloak client `idem-session-manager` · gate(단일 로그아웃) | 같음 |
| `IDEM_HUB_HANDOFF_AES_KEY` | b64-32 | hub Handoff 티켓 암호화 | 발급된 티켓(수 분) 무효 |
| `IDEM_HUB_HANDOFF_HMAC_KEY` | b64-32 | hub Handoff 티켓 서명 | 같음 |
| `IDEM_HUB_WEBHOOK_SIGNING_SECRET` | hex-32 | hub 기동 검증용(F4.3 가드) — **1.1.1 부터 실제 서명은 기관별 비밀**(KMS 봉인, `POST /api/v1/admin/agencies/{code}/webhook/rotate-secret`)로 하고 이 값은 쓰이지 않는다(테스트 폴백만). 2.0 에서 제거 예정 | 기관 비밀 회전은 관리 API 로 |
| `IDEM_REGISTRY_AES_SHARED_KEY` | b64-32 | hub 만 읽는다(registry 로 보내는 CI 봉인; registry 쪽은 `IDEM_REGISTRY_CI_AES_KEY_V1`) | hub 재기동 |
| `IDEM_REGISTRY_DI_SECRET` | hex-32 | registry 기관별 식별자(DI) HMAC | **바꾸면 모든 기관 식별자가 바뀐다 — 사실상 회전 불가** |
| `IDEM_REGISTRY_CI_AES_KEY_V1` | b64-32 | registry 저장 CI 암호화 키 v1 | **바꾸면 기존 CI 를 복호화하지 못한다** — 키 버전을 올리는 절차(F-12)로만 |
| `IDEM_HUB_ADMIN_BOOTSTRAP_PASSWORD` | pw(정책) | hub 첫 관리자 생성 | 관리자가 한 명이라도 있으면 더 쓰이지 않는다 |
| `IDEM_HUB_ADMIN_SECRET_KEY` | b64-32 | hub 관리자 2단계(TOTP) 비밀 봉인 | **바꾸면 모든 관리자가 2단계를 다시 등록한다** |
| `IDEM_HUB_KMS_MASTER_KEY` (1.0.1) | b64-32 | hub 회전된 Handoff 키 재료 봉인(`IDEM_HUB_KMS_PROVIDER=local`, 설치본 기본). Vault 를 쓰면 불필요 | **바꾸면 회전된 키 재료(v2+)를 복호화하지 못한다** — 유예 기간 안의 티켓 검증 실패. v1 키는 환경변수라 영향 없음 |
| `IDEM_GATE_KMS_MASTER_KEY` (2.0) | b64-32 | gate 자체 발급 엔진의 서명 키 봉인(`IDEM_GATE_KMS_PROVIDER=local`, 설치본 기본). Helm 은 `gate.kms.provider: vault` 면 불필요 | **바꾸면 gate 가 뜨지 않는다** — DB(`idem_gate.signing_key`)에 봉인해 둔 서명 키를 열지 못해 기동을 거부한다. 값을 잃었으면 그 표를 비우고 새 값으로 올린다 — 새 설치와 같은 상태가 되어 gate 가 서명 키를 새로 만들고, 그 전에 나간 토큰은 검증되지 않는다 |
| `IDEM_HUB_CAST_PRIVATE_KEY` / `IDEM_HUB_CAST_PUBLIC_KEY` | ed25519 | hub CAST 서명·검증(기관 간 SSO) | 상대 플랫폼에 공개키 재전달 |

## 3. CAST 키 만들기

```bash
openssl genpkey -algorithm ed25519 -out cast.pem
IDEM_HUB_CAST_PRIVATE_KEY=$(openssl pkey -in cast.pem -outform DER | base64 -w0)
IDEM_HUB_CAST_PUBLIC_KEY=$(openssl pkey -in cast.pem -pubout -outform DER | base64 -w0)
# cast.pem 은 비밀 저장소로 옮기고 작업 디렉터리에서 지운다
```

## 4. 비민감 설정

compose 는 아래 이름을 `install.env` 에서 읽어 컨테이너에 넘긴다(`compose.install.yml` 의 `environment`) — 거기 없는 이름은 `install.env` 에 적어도 닿지 않는다. 넘기지 않는 것은 그 줄에 적었다. 이 표와 compose, 앱의 기본값이 어긋나면 `scripts/ci/docs-lint.py` 의 I 규칙이 잡는다(2.0 fix-5). Helm 은 `<앱>.config` 맵이 통째로 간다.

| 항목 | compose (`install.env`) | Helm (`values.yaml`) | 기본 | 뜻 |
|---|---|---|---|---|
| 에디션 | `IDEM_EDITION` | `global.edition` (+ `values-kr.yaml`) | core | core / kr. hub·registry 이미지 `<tag>-<edition>` |
| 벤더 SDK(kr) | `IDEM_VENDOR_LIBS_DIR` | 이미지 빌드 시 `--build-context vendor-libs=` | 없음 | OACX·Any-ID SDK jar 디렉터리 |
| 공개 URL | `IDEM_PUBLIC_URL_GATE` / `_HUB` / `_CONSOLE` | `global.publicUrl.gate/hub/console/krPortal` | localhost | gate URL = 표준 OIDC issuer 베이스(`…/realms/idem`). Keycloak `KC_HOSTNAME`(26 hostname v2; 24 는 `KC_HOSTNAME_URL`)과 같아야 한다. hub URL = 1.1 코어 로그인 프런트(`/api/v1/handoff/login`)·FE 세션 바인드가 브라우저를 되돌릴 주소 — 리버스 프록시 뒤에서는 바깥 주소 |
| 포트 | `IDEM_PORT_*` | Service 고정 | 8081~ | compose 만 |
| 시간대 | `IDEM_TZ` | `global.timezone` | Asia/Seoul | 일 단위 제한·점검 시간·파기 스케줄 기준 |
| 플랫폼 코드 | `IDEM_PLATFORM_CODE` | `global.platformCode` | IDEM | 기관 간 SSO(CAST) sourceAgency |
| 브로커 모드 | `IDEM_HUB_BROKER_MODE` | `hub.brokerMode` | qsign | qsign(본인확인 SPI) / keycloak(표준 OIDC 로그인) |
| Mock 제공자 | `IDEM_PLUGINS_MOCK_AUTH_ENABLED` | `hub.config.IDEM_PLUGINS_MOCK_AUTH_ENABLED` | false | 설치 검증에만 true, 운영 전 false |
| authz 사용 | 고정 true | `hub.config.IDEM_HUB_AUTHZ_ENABLED` | true | false 면 authz 를 배포하지 않아도 되지만 할당·역할 정책이 없다 |
| Kafka | 없음 | `infra.kafka.enabled` + `bootstrapServers` | false | 켜면 relay 도 배포(`relay.enabled`) |
| 관리자 첫 계정 | `IDEM_HUB_ADMIN_BOOTSTRAP_USERNAME` | `hub.adminBootstrapUsername` | admin | |
| 관리 쿠키 Secure | `IDEM_HUB_ADMIN_COOKIE_SECURE` | `hub.adminCookieSecure` | true | TLS 없는 비-localhost 에서만 false |
| 스프링 프로파일 | `IDEM_SPRING_PROFILE` | `appDefaults.springProfile` | prod | 1.0.1: 설치본은 `application-prod.yml`(WARN 로깅·health 상세 비공개·actuator flyway/features 비노출·보안 헤더)로 뜬다. 진단 때만 `default` |
| actuator 관리 포트 | (앱 포트에 같이 — 프록시가 `/actuator` 를 막는다) | `appDefaults.managementPort` | 9090 | 1.0.1: Helm 은 `IDEM_MANAGEMENT_PORT` 로 actuator 를 관리 포트에 두고 Service·Ingress 는 앱 포트만 내보낸다. 프로브도 관리 포트 |
| DB TLS | `DB_SSLMODE`(compose 내부 PG 는 disable) | `infra.postgres.sslMode` | disable | JDBC `sslmode`(gate·hub·authz; 앱별 `IDEM_GATE_DB_SSLMODE` 등이 우선). registry 는 `IDEM_REGISTRY_DB_SSL`(disable 이 아니면 true) |
| KR 벤더 플러그인 | `IDEM_PLUGINS_NICE_OACX_ENABLED` / `IDEM_PLUGINS_ANYID_ENABLED` | `plugins.niceOacx` / `plugins.anyid` | false | 1.0.1: compose 도 install.env 로 켠다(종전 false 고정). kr 이미지에서만 뜻이 있다 |
| 개명 repair | `IDEM_NAMING_LEGACY_REPAIR` — **compose 는 넘기지 않는다**(0.x 에서 올라온 설치본만 쓴다. 호환 제거 단계에서 없어진다) | `hub.config` 등 | true | 0.x → 1.0 업그레이드 뒤 false 로 — 이후 Flyway 체크섬 불일치는 repair 대신 기동 거부 |
| 앞단 프록시의 겹 수 | `IDEM_TRUSTED_PROXIES` | — (Kubernetes 에서는 적지 않는다 — 오른쪽) | 0 | 2.0: 요청을 보낸 쪽의 주소를 정한다 — 요청 한도의 열쇠와 감사에 남는 주소다. 0 은 소켓의 주소, 1 은 프록시가 붙인 `X-Forwarded-For` 의 마지막 값. **compose 설치본을 리버스 프록시 뒤에 두면 그 겹 수로 바꾸고, 앱의 포트는 프록시에서만 닿게 한다** — 0 으로 두면 모든 요청이 프록시의 주소로 세어지고(주소당 한도가 전체의 한도가 된다), 실제보다 크게 적거나 앱의 포트가 바로 닿으면 요청이 주소를 지어낸다. **Kubernetes(Helm)**: Spring Boot 가 Tomcat 의 전달 헤더 처리를 기본으로 켠다 — Tomcat 이 인그레스가 붙인 값에서 주소를 고른다(사설 대역의 주소는 프록시로 본다. 좁히려면 `server.tomcat.remoteip.internal-proxies`). 그 처리와 겹 수를 함께 켜면 기동하지 않는다 |
| hub 인증 엔드포인트 한도 | `IDEM_HUB_AUTH_RL_ENABLED` / `_TPS` / `_PER_MIN` / `_DAILY` | `hub.config` (env 그대로) | true / 100 / 3000 / 0 | 로그인 · 로그아웃 프런트와 인증 API 의 주소당 한도(초 · 분 · 일). 2.0: 기본값을 넉넉하게 했다(종전 20 / 100 / 1000) — 한 기관의 이용자는 같은 주소(NAT)로 온다. 일별 0 은 세지 않는다. Redis 장애 시 503 |
| 자체 발급 엔진 (2.0) | `IDEM_GATE_ISSUER_ENABLED` / `IDEM_GATE_KMS_PROVIDER` | `gate.issuer.enabled` / `gate.kms.enabled` · `gate.kms.provider` | true / local | gate 가 표준 OIDC 토큰을 발급한다. issuer 는 gate 의 공개 URL(경로 없이)이고 client_id 는 서비스 코드다. 서명 키는 gate 가 만들어 KMS 로 봉인해 DB 에 두고 회전한다 — 기본은 로컬 마스터 키(§2 `IDEM_GATE_KMS_MASTER_KEY`), Vault Transit 은 `vault`. false 면 발급 엔드포인트가 뜨지 않는다 |
| 발급 엔진 서명 키의 회전 | `IDEM_GATE_ISSUER_KEY_ROTATION` / `_ANNOUNCE` / `_RETIRE` | `gate.config` (env 그대로) | 90d / 24h / 24h | 서명 키를 쓰는 기간 · 다음 키를 JWKS 에 미리 올려 두는 기간 · 물린 키를 JWKS 에 남겨 두는 기간. **서비스의 세션 절대 수명을 24시간보다 길게 잡으면 `_RETIRE` 도 그만큼 늘린다** — 물린 키가 지워지면 그 키로 서명한 ID 토큰으로 온 로그아웃(`id_token_hint`)을 확인하지 못한다 |
| 내부망 RP 로 가는 로그아웃 통지 | `IDEM_GATE_ISSUER_BACKCHANNEL_ALLOW_PRIVATE_HOSTS` | `gate.config` (env 그대로) | false | Back-Channel Logout 을 받을 RP 의 주소가 내부 주소(루프백 · 사설망)로 풀리면 기본은 보내지 않는다. 기관의 RP 가 내부망에 있는 설치본만 true. 프로파일의 `backchannelLogoutUri` 는 IP 글자가 아니라 이름으로 적는다(hub 가 사설 IP 글자를 받지 않는다). 링크로컬(클라우드 메타데이터)은 켜도 막는다 |
| 이용자 계정 로그인 (2.0) | `IDEM_HUB_LOCAL_LOGIN_ENABLED` / `IDEM_HUB_LOCAL_MFA_REQUIRED` / `IDEM_HUB_LOCAL_MFA_ISSUER` | `hub.config` (env 그대로) | true / false / Idem | 이용자용 아이디 · 비밀번호 로그인(인증 수단 `LOCAL_PASSWORD`). 계정은 관리 콘솔의 "이용자 계정"에서 만든다(전역 SYSTEM_ADMIN). false 면 계정 관리만 되고 로그인 화면에는 나오지 않는다. `_MFA_REQUIRED=true` 면 모든 계정이 2단계(TOTP)를 등록한다 — false 면 서비스가 L2 이상을 청할 때와 이미 등록한 계정만. `_MFA_ISSUER` 는 인증 앱에 보이는 이름 |
| gate 발급 엔드포인트 한도 | `IDEM_GATE_ISSUER_RL_ENABLED` / `_PER_SECOND` / `_PER_MINUTE` / `_AUDITED_AUTH_FAILURES` | `gate.config` (env 그대로) | true / 100 / 3000 / 30 | 2.0(발급 엔진을 켰을 때): 인가 · 토큰 · introspect · revoke · userinfo · 로그아웃의 주소당 한도. 같은 주소로 나오는 기관이 여럿이거나 introspect 를 자주 부르는 기관이 있으면 올린다. Redis 장애 시 503. `_AUDITED_AUTH_FAILURES` 는 한 주소의 client 인증 실패를 분당 몇 건까지 감사에 적는가 — 넘긴 실패에는 답만 한다(요청을 막지는 않는다) |
| gate 프런트 레이트리밋 | `IDEM_GATE_FRONT_RL_ENABLED` / `_PER_SECOND` / `_PER_MINUTE` / `_TRUST_XFF` — **compose 는 넘기지 않는다**(Keycloak 프런트의 한도다. Keycloak 을 걷어내는 2h 에서 없어진다) | `gate.config.IDEM_GATE_FRONT_RL_*` (env 그대로) | true / 20 / 300 / false | 1.0.1: 공개 OIDC 엔드포인트(`/realms/**`) IP 당 한도. Ingress·리버스 프록시 뒤에서는 `_TRUST_XFF=true`(X-Forwarded-For 마지막 홉이 클라이언트). Redis 장애 시 503 |
| 할당 변경 전파 | `IDEM_HUB_AUTHZ_EVENTS_POLL_ENABLED` / `_INTERVAL_MS` | `hub.config` | true / 5000 | 1.1: authz 아웃박스 피드를 폴링해 기관 웹훅 `ASSIGNMENT_CHANGED` 적재. Kafka 유무 무관 |
| SLO IdP 재시도 | `IDEM_HUB_SLO_RETRY_ENABLED` / `_INTERVAL_MS` / `_MAX` — **compose 는 넘기지 않는다**(Keycloak 세션 종료의 재시도다. 2h 에서 없어진다) | `hub.config` | true / 5000 / 5 | 1.1: Keycloak 세션 종료 실패 재시도 큐 |
| SCIM 아웃바운드 | `IDEM_HUB_SCIM_RELAY_ENABLED` / `_RELAY_INTERVAL_MS` / `_MAX_RETRY` / `_ALLOW_PRIVATE_HOSTS` | `hub.config` | true / 2000 / 5 / false | 1.1: 프로파일 `protocol.scim` 을 켠 서비스로 사용자·그룹 반영. 기관별 토큰은 **비밀** `SECRETS_AGENCY_{CODE}_SCIM_TOKEN`(hub 환경변수·K8s Secret; 프로파일의 `credentialRef=secrets/agency/{code}/scim-token` 이 가리킨다). 사설망 기관은 `_ALLOW_PRIVATE_HOSTS=true` |
| AI 운영 보조 (1.1, 선택) | `IDEM_HUB_AI_ENABLED` / `_BASE_URL` / `_MODEL` / `_ALLOW_PUBLIC_ENDPOINT` · 비밀 `IDEM_HUB_AI_API_KEY` | `ai.enabled` / `baseUrl` / `model` / `allowPublicEndpoint` / `apiKeySecret`, `ai.ollama.*` | false / http://idem-ai:11434/v1 / qwen2.5:7b / false | 관리 콘솔의 프로파일 초안·감사 요약·장애 요약. 기본 설치에 없다 — compose `--profile ai`(Ollama 컨테이너 `idem-ai`) 또는 기관의 온프레미스 LLM(OpenAI 호환 `/v1`). 사설망 밖 호스트는 `_ALLOW_PUBLIC_ENDPOINT=true` 를 명시해야 켜진다. 인증 경로에는 없다 |
| 감사 이상 탐지 (1.1, 관찰 모드) | `IDEM_HUB_AUDIT_ANOMALY_ENABLED` / `_INTERVAL_MS` / `_OFF_HOURS_START` / `_OFF_HOURS_END` / `_LOGIN_FAILURE_BURST` / `_AGENCY_FAILURE_BURST` | `hub.config` | true / 30000 / 22 / 7 / 5 / 20 | 감사 행이 실린 뒤 비동기로 규칙 5개를 평가해 플래그만 남긴다(경보·차단 없음). 시간대는 `IDEM_ZONE`. 규칙·승격 기준은 `docs/audit-anomaly.md` |
| 로그인 프런트 브로커 | `IDEM_HUB_HANDOFF_LOGIN_BROKER_PROVIDERS` | `hub.config` | (비어 있음) | 1.1: 코어 로그인 프런트의 선택 화면에 보일 브로커 인증 수단(쉼표 구분, `/api/v1/broker/{name}/authorize`). 플러그인의 직접 브로커 인증 수단(KR 에디션의 Any-ID 등)이 이 길로 들어온다 — Keycloak 중계(2h 에서 없어진다)도 지금은 같은 길이다. Handoff 로그인에만 보인다(표준 OIDC 로그인에는 쓰지 못한다). 비면 본인확인 SPI 플러그인만 |
| 감사 WAL 폴백 | `IDEM_HUB_AUDIT_WAL_ENABLED` / `_DIR` / `_REPLAY_INTERVAL_MS` (compose 는 `_DIR=/app/data/audit-wal` 고정, named volume `hub-audit-wal`) | `hub.auditWal.dir` / `hub.auditWal.existingClaim` (+ `hub.config.IDEM_HUB_AUDIT_WAL_*`) | true / `./data/audit-wal` / 60000 | 1.1: 감사 DB 저장 실패 항목을 파일에 남겼다가 재삽입. prod/stage 에서 false 는 기동 거부. Helm 기본 emptyDir 은 파드 삭제와 함께 사라진다 — 그 창까지 없애려면 RWO PVC 를 `existingClaim` 에(복제본 1) |
| DB 주소 | compose 내부 postgres | `infra.postgres.host/port/database/sslMode` | idem | Helm 은 바깥 PostgreSQL |
| Redis 주소 | compose 내부 redis | `infra.redis.host/port(+existingSecret)` | | Helm 은 바깥 Redis |
| Keycloak | compose 내부 | `keycloak.enabled` / `externalUrl` / `adminUrl` | 차트가 올림 | 밖의 Keycloak 은 realm `idem` + client 4개가 있어야 한다 |
| Ingress | 없음(리버스 프록시 직접) | `ingress.*` | 끔 | TLS 종료는 Ingress. 관리 콘솔 host 는 IP 제한 권장 |

## 5. 기관에 전달하는 값 (설치 뒤)

| 값 | 어디서 | 비고 |
|---|---|---|
| OIDC issuer | `{IDEM_PUBLIC_URL_GATE}/realms/idem` | Discovery `…/.well-known/openid-configuration` |
| (2.0 개발분) 자체 발급 엔진의 issuer | `{IDEM_PUBLIC_URL_GATE}` (경로 없이). client_id 는 서비스 코드, secret 은 아래와 같은 값 | 전환기에는 두 issuer 가 함께 뜨고 둘 다 통한다. 관리 콘솔이 보이는 값은 아직 위(Keycloak)의 것이다 — Keycloak 을 걷어내는 PR(2h)에서 이쪽으로 바뀐다 |
| client_id / client_secret | 관리 콘솔 서비스 상세 → OIDC client (secret 은 회전 때 한 번만 보인다) | `docs/onboarding-guide.md` |
| Handoff 공개키·웹훅 서명 비밀 | 운영 매뉴얼 | Handoff/AGENT 연동 기관만 |
| CAST 공개키 | `IDEM_HUB_CAST_PUBLIC_KEY` | 기관 간 SSO 상대 플랫폼만 |

## 6. 점검

- `install.env` 의 모든 키가 채워졌는지: CI 설치본 스모크와 같은 방식 — `grep -E '^[A-Z0-9_]+=$' install.env` 가 비어야 한다.
- Helm: `helm template … | grep -c secretKeyRef` 로 참조되는 키가 Secret 에 다 있는지 `kubectl get secret idem-app-secrets -o json | jq '.data | keys'` 와 대조.
- 비밀은 저장소·채팅·티켓에 붙여 넣지 않는다. 로그에도 값이 남지 않도록 앱은 키 이름만 찍는다.
