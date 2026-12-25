# Idem 설치 입력값 목록

> S9 PR-3. 설치자가 **준비해야 하는 값 전부**를 한 표에 모았다. compose 단일 설치본(`infra/docker/install.env.example`)과 Helm 차트(`infra/helm/idem`)는 같은 키 이름을 쓴다 — compose 는 `install.env`, Helm 은 Secret `idem-app-secrets`(앱 비밀) + `idem-db-secret`(DB 사용자) + values.
> 절차는 `docs/install.md`, Helm 은 `infra/helm/idem/README.md`.

## 1. 생성 규칙

| 표기 | 만드는 법 | 쓰임 |
|---|---|---|
| **b64-32** | `openssl rand -base64 32` | AES-256 키 · HMAC 키 · 내부 서명 |
| **hex-32** | `openssl rand -hex 32` | API 키 · 웹훅 서명 비밀 |
| **pw** | 사람이 정하거나 `openssl rand -base64 18` | 비밀번호 (관리자는 정책: 10자 이상, 대/소문자·숫자·특수문자 중 3종, 사용자명 포함 금지) |
| **ed25519** | `openssl genpkey -algorithm ed25519 -out cast.pem` → DER Base64 (§3) | CAST(SSO 토큰) 서명키 쌍 |

## 2. 비밀 (Secret) — 회전하면 무엇이 깨지는가

| 키 | 규칙 | 누가 읽나 | 회전 영향 |
|---|---|---|---|
| `IDEM_DB_PASSWORD` (Helm: `idem-db-secret`/password) | pw | PostgreSQL 사용자 `idem` · 모든 앱 | DB 쪽과 같이 바꾸고 전부 재기동 |
| `IDEM_HUB_INTERNAL_SIG_SECRET` | 32자 이상 문자열(base64 디코딩 없이 그대로 HMAC 키) | gate ↔ hub 내부 서명(받는 쪽 · 메서드 · 경로 · 시각 · 1회용 값 · 본문의 해시를 묶는다 — 1회용 값은 Redis 에 적는다) | 둘 다 재기동. 진행 중 요청 실패 |
| `IDEM_HUB_INTERNAL_API_KEY_GATE` | hex-32 | hub(내부 호출자 키 목록 — gate 는 1.0 에서 서명(`IDEM_HUB_INTERNAL_SIG_SECRET`)만 쓰고 이 키는 부르지 않는다; 필수 검사 때문에 값은 있어야 한다) | hub 재기동 |
| `IDEM_HUB_INTERNAL_API_KEY_RELAY` | hex-32 | hub(내부 호출자 키 목록 — relay 는 1.0 에서 이 키를 쓰지 않는다; 필수 검사 때문에 값은 있어야 한다) | hub 재기동 |
| `IDEM_REGISTRY_INTERNAL_API_KEY` | hex-32 | registry(검증) · hub(`IDEM_HUB_REGISTRY_INTERNAL_API_KEY`) · 회원 이관 도구 | 둘 다 재기동 |
| `IDEM_AUTHZ_INTERNAL_API_KEY` | hex-32 | authz(검증) · hub(`IDEM_HUB_AUTHZ_INTERNAL_API_KEY`) | 둘 다 재기동. 비면 hub 가 기동 거부(D2) |
| `IDEM_HUB_HANDOFF_AES_KEY` | b64-32 | hub Handoff 티켓 암호화 | 발급된 티켓(수 분) 무효 |
| `IDEM_HUB_HANDOFF_HMAC_KEY` | b64-32 | hub Handoff 티켓 서명 | 같음 |
| `IDEM_HUB_WEBHOOK_SIGNING_SECRET` | hex-32 | hub 기동 검증용(F4.3 가드) — **1.1.1 부터 실제 서명은 기관별 비밀**(KMS 봉인, `POST /api/v1/admin/services/{code}/webhook/rotate-secret`)로 하고 이 값은 쓰이지 않는다(테스트 폴백만). 2.0.0 에서도 필수 입력값으로 남아 있다(compose 가 없으면 뜨지 않는다) — 걷어내는 것은 2.1 이후 | 기관 비밀 회전은 관리 API 로 |
| `IDEM_REGISTRY_AES_SHARED_KEY` | b64-32 | hub 만 읽는다(registry 로 보내는 CI 봉인; registry 쪽은 `IDEM_REGISTRY_CI_AES_KEY_V1`) | hub 재기동 |
| `IDEM_REGISTRY_DI_SECRET` | hex-32 | registry 기관별 식별자(DI) HMAC | **바꾸면 모든 기관 식별자가 바뀐다 — 사실상 회전 불가** |
| `IDEM_REGISTRY_CI_AES_KEY_V1` | b64-32 | registry 저장 CI 암호화 키 v1 | **바꾸면 기존 CI 를 복호화하지 못한다** — 키 버전을 올리는 절차(F-12)로만 |
| `IDEM_HUB_ADMIN_BOOTSTRAP_PASSWORD` | pw(정책) | hub 첫 관리자 생성 | 관리자가 한 명이라도 있으면 더 쓰이지 않는다 |
| `IDEM_HUB_ADMIN_SECRET_KEY` | b64-32 | hub 의 2단계(TOTP) 비밀 봉인 — 관리자와 이용자 계정(`LOCAL_PASSWORD`)이 같이 쓴다 | **바꾸면 모든 관리자와, 2단계를 등록한 이용자 계정 전부가 2단계를 다시 등록한다.** 바꾸기 전에 초기화한다(`reset-mfa`). 그대로 바꾸면 이용자의 2단계 걸음은 "2단계 인증 정보를 읽을 수 없습니다" 로 끝나고(종전에는 500), 관리자가 계정마다 초기화해야 한다 |
| `IDEM_HUB_KMS_MASTER_KEY` (1.0.1) | b64-32 | hub 회전된 Handoff 키 재료 봉인(로컬 마스터 키 KMS — compose 는 이것으로 고정이다). Helm 은 `hub.kms.provider: vault` 면 불필요 | **바꾸면 회전된 키 재료(v2+)를 복호화하지 못한다** — 유예 기간 안의 티켓 검증 실패. v1 키는 환경변수라 영향 없음 |
| `IDEM_GATE_KMS_MASTER_KEY` (2.0) | b64-32 | gate 자체 발급 엔진의 서명 키 봉인(로컬 마스터 키 KMS — compose 는 이것으로 고정이다). Helm 은 `gate.kms.provider: vault` 면 불필요 | **바꾸면 gate 가 뜨지 않는다** — DB(`idem_gate.signing_key`)에 봉인해 둔 서명 키를 열지 못해 기동을 거부한다. 값을 잃었으면 그 표를 비우고 새 값으로 올린다 — 새 설치와 같은 상태가 되어 gate 가 서명 키를 새로 만들고, 그 전에 나간 토큰은 검증되지 않는다 |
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
| 공개 URL | `IDEM_PUBLIC_URL_GATE` / `_HUB` | `global.publicUrl.gate/hub/console` | localhost | gate URL = 표준 OIDC 의 issuer(경로 없이, 2.0). hub URL = 1.1 코어 로그인 프런트(`/api/v1/handoff/login`)·FE 세션 바인드가 브라우저를 되돌릴 주소 — 리버스 프록시 뒤에서는 바깥 주소. **브라우저가 보는 주소와 scheme · 호스트 · 포트가 같아야 한다**: hub 는 로그인 화면의 form 제출을 이 출처에서 온 것만 받고(2.0 fix-8), 쿠키의 `Secure` · `__Host-` 를 이 값의 scheme 에서 정한다. 콘솔의 공개 주소는 Helm 에만 있다(인그레스의 host) — compose 는 콘솔의 주소를 어느 앱에도 넘기지 않는다(종전의 `IDEM_PUBLIC_URL_CONSOLE` 은 hub 의 허용 출처로만 갔고 읽히지 않았다 — 2.0 fix-8 에서 뺐다) |
| 포트 | `IDEM_PORT_*` | Service 고정 | 8081~ | compose 만 |
| 시간대 | `IDEM_TZ` | `global.timezone` | Asia/Seoul | 일 단위 제한·점검 시간·파기 스케줄 기준 |
| 플랫폼 코드 | `IDEM_PLATFORM_CODE` | `global.platformCode` | IDEM | 기관 간 SSO(CAST) sourceAgency |
| Mock 제공자 | `IDEM_PLUGINS_MOCK_AUTH_ENABLED` | `hub.config.IDEM_PLUGINS_MOCK_AUTH_ENABLED` | false | 설치 검증에만 true, 운영 전 false |
| authz 사용 | 고정 true | `hub.config.IDEM_HUB_AUTHZ_ENABLED` | true | false 면 authz 를 배포하지 않아도 되지만 할당·역할 정책이 없다 |
| Kafka | 없음 | `infra.kafka.enabled` + `bootstrapServers` | false | 켜면 relay 도 배포(`relay.enabled`) |
| 관리자 첫 계정 | `IDEM_HUB_ADMIN_BOOTSTRAP_USERNAME` | `hub.adminBootstrapUsername` | admin | |
| 관리 쿠키 Secure | `IDEM_HUB_ADMIN_COOKIE_SECURE` | `hub.adminCookieSecure` | true | TLS 없는 비-localhost 에서만 false |
| 스프링 프로파일 | `IDEM_SPRING_PROFILE` | `appDefaults.springProfile` | prod | 1.0.1: 설치본은 `application-prod.yml`(WARN 로깅·health 상세 비공개·actuator flyway/features 비노출·보안 헤더)로 뜬다. 진단 때만 `default` |
| actuator 관리 포트 | (앱 포트에 같이 — 프록시가 `/actuator` 를 막는다) | `appDefaults.managementPort` | 9090 | 1.0.1: Helm 은 `IDEM_MANAGEMENT_PORT` 로 actuator 를 관리 포트에 두고 Service·Ingress 는 앱 포트만 내보낸다. 프로브도 관리 포트 |
| DB TLS | `DB_SSLMODE`(compose 내부 PG 는 disable) | `infra.postgres.sslMode` | disable | JDBC `sslmode`(gate·hub·authz; 앱별 `IDEM_GATE_DB_SSLMODE` 등이 우선). registry 는 `IDEM_REGISTRY_DB_SSL`(disable 이 아니면 true) |
| KR 벤더 플러그인 | `IDEM_PLUGINS_NICE_OACX_ENABLED` / `IDEM_PLUGINS_ANYID_ENABLED` | `plugins.niceOacx` / `plugins.anyid` | false | 1.0.1: compose 도 install.env 로 켠다(종전 false 고정). kr 이미지에서만 뜻이 있다 |
| 앞단 프록시의 겹 수 | `IDEM_TRUSTED_PROXIES` | — (Kubernetes 에서는 적지 않는다 — 오른쪽) | 0 | 2.0: 요청을 보낸 쪽의 주소를 정한다 — 요청 한도의 열쇠와 감사에 남는 주소다. 0 은 소켓의 주소, 1 은 프록시가 붙인 `X-Forwarded-For` 의 마지막 값. **compose 설치본의 운영에서는 프록시가 있다**(앱의 포트는 127.0.0.1 에만 열린다) — 공개 URL 을 바꿀 때 이 값도 그 겹 수로 바꾼다(보통 1). 0 으로 두면 모든 요청이 프록시의 주소로 세어진다(주소당 한도가 전체의 한도가 되고 감사의 주소가 전부 같다) — 공개 URL 이 https 인데 0 이면 hub · gate 가 기동 때 WARN 으로 알린다. **프록시는 `X-Forwarded-For` 에 요청을 보낸 쪽의 주소를 붙여야 한다**(nginx: `proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;`) — 붙이지 않는 프록시는 요청이 적어 보낸 값을 그대로 넘겨 요청이 주소를 지어낸다(겹 수를 적었는데 헤더 없는 요청이 공개 경로로 오면 한 번 WARN). 실제보다 크게 적어도 그렇다. 관리 콘솔의 nginx 는 겹으로 세지 않는다 — 받은 헤더를 그대로 넘긴다(2.0 fix-15: 종전에는 덧붙여서 관리 경로만 한 겹이 더 많았다). **Kubernetes(Helm)**: Spring Boot 가 Tomcat 의 전달 헤더 처리를 기본으로 켠다 — Tomcat 이 인그레스가 붙인 값에서 주소를 고른다(사설 대역의 주소는 프록시로 본다. 좁히려면 `server.tomcat.remoteip.internal-proxies`). 그 처리와 겹 수를 함께 켜면 기동하지 않는다 — Tomcat 의 처리는 전략(`server.forward-headers-strategy`) 말고 `server.tomcat.remoteip.remote-ip-header` · `protocol-header` 로도 켜지고, 그것도 같이 본다(2.0 fix-15) |
| hub 인증 엔드포인트 한도 | `IDEM_HUB_AUTH_RL_ENABLED` / `_TPS` / `_PER_MIN` / `_DAILY` | `hub.config` (env 그대로) | true / 100 / 3000 / 0 | 로그인 · 로그아웃 프런트와 인증 API 의 주소당 한도(초 · 분 · 일). 2.0: 기본값을 넉넉하게 했다(종전 20 / 100 / 1000) — 한 기관의 이용자는 같은 주소(NAT)로 온다. 일별 0 은 세지 않는다. Redis 장애 시 503 |
| 자체 발급 엔진 (2.0) | `IDEM_GATE_ISSUER_ENABLED` / `IDEM_GATE_KMS_PROVIDER`(compose 는 local 로 고정 — 넘기지 않는다) | `gate.issuer.enabled` / `gate.kms.enabled` · `gate.kms.provider` | true / local | gate 가 표준 OIDC 토큰을 발급한다. issuer 는 gate 의 공개 URL(경로 없이 — 끝에 `/` 를 붙여 적어도 뗀다)이고 client_id 는 서비스 코드다. 서명 키는 gate 가 만들어 KMS 로 봉인해 DB 에 두고 회전한다 — 기본은 로컬 마스터 키(§2 `IDEM_GATE_KMS_MASTER_KEY`). **Vault Transit(`vault`)은 Helm 에서만 쓴다**: compose 설치본은 로컬 마스터 키 KMS 로 고정이다(Vault 의 주소 · 자격증명을 넘기는 길이 없다 — 종전에는 provider 만 바꿀 수 있었고, 바꾸면 뜨지 않았다. hub 의 `hub.kms.provider` 도 같다). false 면 발급 엔드포인트가 뜨지 않는다 |
| 발급 엔진 서명 키의 회전 | `IDEM_GATE_ISSUER_KEY_ROTATION` / `_ANNOUNCE` / `_RETIRE` | `gate.config` (env 그대로) | 90d / 24h / 24h | 서명 키를 쓰는 기간 · 다음 키를 JWKS 에 미리 올려 두는 기간 · 물린 키를 JWKS 에 남겨 두는 기간. **서비스의 세션 절대 수명을 24시간보다 길게 잡으면 `_RETIRE` 도 그만큼 늘린다** — 물린 키가 지워지면 그 키로 서명한 ID 토큰으로 온 로그아웃(`id_token_hint`)을 확인하지 못한다 |
| 내부망 RP 로 가는 로그아웃 통지 | `IDEM_GATE_ISSUER_BACKCHANNEL_ALLOW_PRIVATE_HOSTS` | `gate.config` (env 그대로) | false | Back-Channel Logout 을 받을 RP 의 주소가 사설망 주소로 풀리면 기본은 보내지 않는다. 기관의 RP 가 내부망에 있는 설치본만 true. 프로파일의 `backchannelLogoutUri` 는 IP 글자가 아니라 이름으로 적는다(hub 가 사설 IP 글자를 받지 않는다). 링크로컬(클라우드 메타데이터)과 루프백은 켜도 막는다 — IPv6 주소가 품은 IPv4(`::ffff:…` · NAT64 등)도 꺼내 본다 |
| 이용자 계정 로그인 (2.0) | `IDEM_HUB_LOCAL_LOGIN_ENABLED` / `IDEM_HUB_LOCAL_MFA_REQUIRED` / `IDEM_HUB_LOCAL_MFA_ISSUER` / `IDEM_HUB_LOCAL_ONBOARDING_HOURS` | `hub.config` (env 그대로) | true / false / Idem / 168 | 이용자용 아이디 · 비밀번호 로그인(인증 수단 `LOCAL_PASSWORD`). 계정은 관리 콘솔의 "이용자 계정"에서 만든다(전역 SYSTEM_ADMIN). false 면 계정 관리만 되고 로그인 화면에는 나오지 않는다. `_MFA_REQUIRED=true` 면 모든 계정이 2단계(TOTP)를 등록한다 — false 면 서비스가 L2 이상을 청할 때와 이미 등록한 계정만. `_MFA_ISSUER` 는 인증 앱에 보이는 이름. `_ONBOARDING_HOURS` 는 관리자가 낸 임시 자격으로 처음 들어올 수 있는 기간(시간)이다 — 임시 비밀번호가 통하는 기간이고, 2단계를 스스로 등록할 수 있는 기간이다(계정을 만들 때 · 임시 비밀번호를 낼 때 · 2단계를 초기화할 때 열린다). 지나면 관리자가 임시 비밀번호나 2단계 초기화로 다시 연다 |
| gate 발급 엔드포인트 한도 | `IDEM_GATE_ISSUER_RL_ENABLED` / `_PER_SECOND` / `_PER_MINUTE` / `_AUDITED_AUTH_FAILURES` | `gate.config` (env 그대로) | true / 100 / 3000 / 30 | 2.0(발급 엔진을 켰을 때): 인가 · 토큰 · introspect · revoke · userinfo · 로그아웃의 주소당 한도. 같은 주소로 나오는 기관이 여럿이거나 introspect 를 자주 부르는 기관이 있으면 올린다. Redis 장애 시 503. `_AUDITED_AUTH_FAILURES` 는 한 주소의 client 인증 실패를 분당 몇 건까지 감사에 적는가 — 넘긴 실패에는 답만 한다(요청을 막지는 않는다) |
| 할당 변경 전파 | `IDEM_HUB_AUTHZ_EVENTS_POLL_ENABLED` / `_INTERVAL_MS` | `hub.config` | true / 5000 | 1.1: authz 아웃박스 피드를 폴링해 기관 웹훅 `ASSIGNMENT_CHANGED` 적재. Kafka 유무 무관 |
| SCIM 아웃바운드 | `IDEM_HUB_SCIM_RELAY_ENABLED` / `_RELAY_INTERVAL_MS` / `_MAX_RETRY` / `_ALLOW_PRIVATE_HOSTS` | `hub.config` | true / 2000 / 5 / false | 1.1: 프로파일 `protocol.scim` 을 켠 서비스로 사용자·그룹 반영. 기관별 토큰은 **비밀** `SECRETS_AGENCY_{CODE}_SCIM_TOKEN`(hub 환경변수·K8s Secret; 프로파일의 `credentialRef=secrets/agency/{code}/scim-token` 이 가리킨다). 사설망 기관은 `_ALLOW_PRIVATE_HOSTS=true` |
| AI 운영 보조 (1.1, 선택) | `IDEM_HUB_AI_ENABLED` / `_BASE_URL` / `_MODEL` / `_ALLOW_PUBLIC_ENDPOINT` · 비밀 `IDEM_HUB_AI_API_KEY` | `ai.enabled` / `baseUrl` / `model` / `allowPublicEndpoint` / `apiKeySecret`, `ai.ollama.*` | false / http://idem-ai:11434/v1 / qwen2.5:7b / false | 관리 콘솔의 프로파일 초안·감사 요약·장애 요약. 기본 설치에 없다 — compose `--profile ai`(Ollama 컨테이너 `idem-ai`) 또는 기관의 온프레미스 LLM(OpenAI 호환 `/v1`). 사설망 밖 호스트는 `_ALLOW_PUBLIC_ENDPOINT=true` 를 명시해야 켜진다. 인증 경로에는 없다 |
| 감사 이상 탐지 (1.1, 관찰 모드) | `IDEM_HUB_AUDIT_ANOMALY_ENABLED` / `_INTERVAL_MS` / `_OFF_HOURS_START` / `_OFF_HOURS_END` / `_LOGIN_FAILURE_BURST` / `_AGENCY_FAILURE_BURST` | `hub.config` | true / 30000 / 22 / 7 / 5 / 20 | 감사 행이 실린 뒤 비동기로 규칙 5개를 평가해 플래그만 남긴다(경보·차단 없음). 시간대는 `IDEM_ZONE`. 규칙·승격 기준은 `docs/audit-anomaly.md` |
| 로그인 프런트 브로커 | `IDEM_HUB_HANDOFF_LOGIN_BROKER_PROVIDERS` | `hub.config` | (비어 있음) | 1.1: 코어 로그인 프런트의 선택 화면에 보일 브로커 인증 수단(쉼표 구분, `/api/v1/broker/{name}/authorize`). 플러그인의 직접 브로커 인증 수단(KR 에디션의 Any-ID 등)이 이 길로 들어온다 — 1.2 의 Keycloak 중계는 없어졌다(2.0). Handoff 로그인에만 보인다(표준 OIDC 로그인에는 쓰지 못한다). 비면 본인확인 SPI 플러그인만 |
| 감사 WAL 폴백 | `IDEM_HUB_AUDIT_WAL_ENABLED` / `_DIR` / `_REPLAY_INTERVAL_MS` (compose 는 `_DIR=/app/data/audit-wal` 고정, named volume `hub-audit-wal`) | `hub.auditWal.dir` / `hub.auditWal.existingClaim` (+ `hub.config.IDEM_HUB_AUDIT_WAL_*`) | true / `./data/audit-wal` / 60000 | 1.1: 감사 DB 저장 실패 항목을 파일에 남겼다가 재삽입. prod/stage 에서 false 는 기동 거부. Helm 기본 emptyDir 은 파드 삭제와 함께 사라진다 — 그 창까지 없애려면 RWO PVC 를 `existingClaim` 에(복제본 1) |
| DB 주소 | compose 내부 postgres | `infra.postgres.host/port/database/sslMode` | idem | Helm 은 바깥 PostgreSQL |
| Redis 주소 | compose 내부 redis | `infra.redis.host/port(+existingSecret)` | | Helm 은 바깥 Redis. **Redis 는 밀어내지 않게 둔다(`maxmemory-policy noeviction`)** — Idem 은 Redis 에 캐시가 아니라 상태를 둔다(세션과 그 색인 · 1회용 값 · 요청 한도의 계수). 밀어내기가 켜져 있으면 메모리가 찼을 때 그것이 조용히 지워진다(세션의 색인이 먼저 지워지면 계정을 꺼도 그 세션이 끝나지 않는다). compose 의 Redis 는 `noeviction` 이다(2.0 fix-15 — 종전 `allkeys-lru`). 바깥 Redis 가 밀어내는 정책이면 hub · gate 가 기동 때 WARN 으로 알린다. 차면 쓰기가 실패한다 — 사용량을 감시한다 |
| Ingress | 없음(리버스 프록시 직접 — 넘길 경로는 `docs/install.md` §7) | `ingress.*`(`paths` · `hostAnnotations`) | 끔 | TLS 종료는 Ingress. **2.0: gate · hub 의 host 는 공개 경로만 넘긴다**(`ingress.paths` — 관리 API `/api/v1/admin` 과 내부 API 는 공개 host 로 나가지 않는다. 관리 API 는 콘솔 host 로만). host 마다 Ingress 하나이고 `ingress.hostAnnotations.<gate|hub|console>` 는 그 host 에만 붙는다 — 관리 콘솔 host 는 IP 제한을 권한다(관리 API 도 함께 덮인다). 차트 README 의 "Ingress — 공개 경로만" |

## 5. 기관에 전달하는 값 (설치 뒤)

| 값 | 어디서 | 비고 |
|---|---|---|
| OIDC issuer | `{IDEM_PUBLIC_URL_GATE}` (경로 없이) | Discovery `{issuer}/.well-known/openid-configuration`. 1.2 의 `…/realms/idem` 은 쓰지 않는다(2.0 — 옛 주소는 404) |
| client_id / client_secret | client_id 는 서비스 코드다. secret 은 관리 콘솔 서비스 상세 → 표준 OIDC client 에서 발급한다(hub 가 만들고, 발급 때 한 번만 보인다) | `docs/onboarding-guide.md` |
| Handoff 공개키·웹훅 서명 비밀 | 운영 매뉴얼 | Handoff/AGENT 연동 기관만 |
| CAST 공개키 | `IDEM_HUB_CAST_PUBLIC_KEY` | 기관 간 SSO 상대 플랫폼만 |

## 6. 점검

- `install.env` 의 모든 키가 채워졌는지: `grep -nE '^[A-Z0-9_]+=([[:space:]]*|.*[[:space:]]#.*)$' install.env` 가 비어야 한다 — 빈 값과, 값 뒤에 붙은 줄 끝 주석을 함께 잡는다(2.0 fix-15: 종전의 식 `^[A-Z0-9_]+=$` 는 예시 파일의 `KEY=   # 생성 …` 꼴을 보지 못해 빈 필수 줄 18개 가운데 2개만 잡았다. 예시 파일은 이제 설명을 값 줄 위에 둔다). 값 줄에는 주석을 붙이지 않는다 — `kubectl create secret --from-env-file` 은 그것을 값으로 넣는다.
- Helm: `helm template … | grep -c secretKeyRef` 로 참조되는 키가 Secret 에 다 있는지 `kubectl get secret idem-app-secrets -o json | jq '.data | keys'` 와 대조.
- 비밀은 저장소·채팅·티켓에 붙여 넣지 않는다. 로그에도 값이 남지 않도록 앱은 키 이름만 찍는다.
