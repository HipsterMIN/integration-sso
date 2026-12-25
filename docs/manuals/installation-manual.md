# Idem 2.0 설치 매뉴얼

> 2.0 동결 문서(PR-2.0-4c 에서 다시 썼고 PR-2.0-4d, 2026-12-25 에 재시험 결과를 §8 에 채웠다). 1.x 의 설치 · 업그레이드 절차(Keycloak · realm · 개명 스크립트)는 2.0 에 없으므로 지웠다.

> 대상: 설치자·시험원. 이 문서는 절차의 **순서와 완료 판정**만 적고, 값의 뜻·생성 규칙은 `docs/install-inputs.md`, compose 상세는 `docs/install.md`, Helm 상세는 `infra/helm/idem/README.md` 에 있다. §4 의 확인은 CI 의 설치본 스모크(`scripts/ci/install-smoke.sh`)가 실제로 보는 단계다.

## 1. 전제

| 항목 | 요구 |
|---|---|
| 설치 형태 | (A) Docker Compose 단일 설치본 — 서버 1대 · (B) Kubernetes Helm 차트 — 바깥 PostgreSQL·Redis 필요 · (C) 오프라인(폐쇄망) 번들 |
| OS / 런타임 | Linux x86-64. (A) Docker Engine 24+ 와 Docker Compose ≥ 2.17 (`docs/install.md` §2), (B) Kubernetes(차트 렌더링은 1.29 스키마로 검증) · Helm 3 |
| 자원 | (A) 4 vCPU · 8 GB RAM 권장(`docs/install.md` §2 — 1.2 의 값이다. 2.0 은 Keycloak 이 빠졌지만 다시 재지 않았다). (B) 앱 5종 요청 합계 약 1.25 vCPU · 2.8 GiB (`values.yaml` 의 `resources.requests` 합: gate 250m/512Mi · hub 500m/1Gi · registry 250m/768Mi · authz 200m/512Mi · console 50m/64Mi) |
| 컨테이너(compose) | 7개: `idem-gate` · `idem-hub` · `idem-registry` · `idem-authz` · `idem-console-admin` · `idem-postgres` · `idem-redis`. 선택 프로파일은 `ai` 하나뿐이다(`idem-ai` — Ollama, AI 운영 보조용). Keycloak 컨테이너는 없다 |
| 데이터 | PostgreSQL 16 (compose 는 포함) · Redis 7.2 (포함 — `maxmemory-policy noeviction`). Kafka 없음 |
| 네트워크 | 브라우저 → gate(공개 URL, 표준 OIDC) · 브라우저 → hub(공개 URL, 로그인 화면) · 기관 RP → gate · hub → 기관 서버(웹훅, 아웃바운드) · gate → 기관 RP(Back-Channel Logout, 아웃바운드) · KR 에디션: hub → 본인확인 벤더 API. TLS 종료는 리버스 프록시/Ingress |
| 에디션 | core(Idem SSO + IM) / kr(코어 + KR 에디션 — SMES 회원·NICE/Any-ID 플러그인). 에디션은 `IDEM_EDITION`(Helm 은 `global.edition`)이 정하고 hub · registry 의 이미지(`<tag>-<edition>`)와 플러그인이 달라진다. kr 이미지는 벤더 SDK 를 빌드 때 넣는다. **KR 회원 포털은 2.0.0 의 설치본 · 지원 범위 밖이다**(회원 셀프서비스는 2.1 이후) |
| 소프트웨어 버전 | Idem 2.0.0 (태그 `v2.0.0`), Spring Boot 4.2 / Java 21 (이미지 안) |

## 2. 입력값 준비

`docs/install-inputs.md` 의 표대로 비밀을 만든다(`openssl rand`, CAST 키는 `openssl genpkey -algorithm ed25519`). `infra/docker/install.env.example` 에서 값이 빈 줄(`KEY=`)이 18개이고 이 줄을 전부 채운다. compose 는 `infra/docker/install.env`, Helm 은 Secret `idem-db-secret`(DB 사용자)·`idem-app-secrets`(앱 비밀)에 같은 키 이름으로 넣는다.

**예시 환경 파일의 꼴**: 값을 적는 줄(`KEY=값`)에는 주석을 붙이지 않는다 — 설명은 윗줄에 둔다. 줄 끝 주석은 `kubectl create secret --from-env-file` 이 값으로 넣는다. 주석으로 둔 선택 입력값(`#KEY=값`)도 주석을 풀면 값 줄이 된다.

공개 URL 을 정한다 — gate URL(`IDEM_PUBLIC_URL_GATE`)이 표준 OIDC 의 issuer 다(경로 없이). hub URL(`IDEM_PUBLIC_URL_HUB`)은 로그인 화면의 주소이고 **브라우저가 보는 주소와 scheme · 호스트 · 포트가 같아야 한다**(`docs/install-inputs.md` §4).

완료 판정(`docs/install-inputs.md` §6 의 식 그대로 — 아무것도 나오지 않아야 한다):

```bash
grep -nE '^[A-Z0-9_]+=([[:space:]]*|.*[[:space:]]#.*)$' infra/docker/install.env
```

이 식은 빈 값과 값 뒤에 붙은 줄 끝 주석을 함께 잡는다.

## 3. 설치

### 3.1 (A) Docker Compose

```bash
cp infra/docker/install.env.example infra/docker/install.env      # 값 채우기 (§2)
docker compose --env-file infra/docker/install.env -f infra/docker/compose.install.yml up -d --build
```

KR 에디션은 `install.env` 에 `IDEM_EDITION=kr` 과 `IDEM_VENDOR_LIBS_DIR=<SDK jar 디렉터리>` 를 넣고 같은 명령으로 다시 빌드한다. `--profile kr` 은 없다. AI 운영 보조(선택)를 쓸 때만 `--profile ai` 를 더한다.

기동 순서는 compose 가 `depends_on` 으로 잡는다(postgres · redis → registry · authz · gate → hub → console). `docs/install.md` 는 첫 기동을 2~3분으로 본다. 오래 걸리면 `docker compose … logs -f idem-hub` 로 본다. 첫 기동에서 Flyway 가 스키마를 만들고, hub 가 첫 관리자(`admin`)를 만들며, gate 가 서명 키를 만들어 `IDEM_GATE_KMS_MASTER_KEY` 로 봉인해 DB 에 둔다.

소요 시간: 재지 않았다(§8). 1.x 에서 잰 값(Keycloak 이 든 설치본)은 이 문서에서 뺐다.

### 3.2 (B) Kubernetes Helm

```bash
kubectl create ns idem
kubectl -n idem create secret generic idem-db-secret --from-literal=username=idem --from-literal=password='…'
# Secret 을 만들기 전에 확인한다 — 아무것도 나오지 않아야 한다(kubectl 은 줄 끝 주석과 따옴표를 값의 일부로 넣는다)
grep -nE '^[A-Z0-9_]+=([[:space:]]*|.*[[:space:]]#.*)$' install.env && echo '빈 값이나 줄 끝 주석이 있다 — 고치고 다시' >&2
kubectl -n idem create secret generic idem-app-secrets --from-env-file=install.env
helm upgrade --install idem infra/helm/idem -n idem -f my-values.yaml            # core
helm upgrade --install idem infra/helm/idem -n idem -f my-values.yaml -f infra/helm/idem/values-kr.yaml   # kr
```

`my-values.yaml` 은 공개 URL(`global.publicUrl.gate/hub/console`)·PostgreSQL/Redis 주소·Ingress(차트 README 의 예)다. pre-install Job 이 스키마를 만들고, 앱은 첫 기동에서 Flyway 로 테이블을 만든다.

**Ingress**: host 마다 Ingress 가 하나 생긴다(`idem-gate` · `idem-hub` · `idem-console`). gate · hub 의 host 는 **공개 경로만** 넘긴다(`ingress.paths`) — 관리 API(`/api/v1/admin`)와 내부 API 는 공개 host 로 나가지 않고 관리 API 는 콘솔 host 로만 닿는다. host 별 주석은 `ingress.hostAnnotations.<gate|hub|console>` 이다(콘솔 host 에 IP 제한을 권한다). 넘기는 경로의 표는 `infra/helm/idem/README.md` 의 "Ingress — 공개 경로만" 과 `docs/install.md` §7 에 같은 꼴로 있다.

**Redis**: 바깥 Redis 는 밀어내지 않게 둔다(`maxmemory-policy noeviction`). Idem 은 Redis 에 캐시가 아니라 세션과 그 색인 · 1회용 값 · 요청 한도의 계수를 둔다. 밀어내는 정책이면 hub · gate 가 기동 때 WARN 으로 알린다.

**리허설**: `scripts/k8s/rehearsal.sh` 가 위 절차를 kind 클러스터(또는 `CLUSTER=existing` 으로 기관 클러스터)에서 돈다 — 비밀 한 벌·TLS Ingress·`helm install --wait` → §4 확인(스모크 + 관리 포트) → 운영 전환 `helm upgrade`(prod 프로파일·Mock off) → `helm rollback` → `helm uninstall`. CI `k8s-rehearsal` 잡이 차트·스크립트가 바뀐 PR 과 main push 마다 같은 스크립트를 돈다(`scripts/k8s/README.md`). 기관 클러스터에 처음 올릴 때 이 스크립트로 한 번 돌려 보고 결과를 §8 에 보탠다.

### 3.3 (C) 오프라인(폐쇄망) 설치

1. 인터넷이 되는 곳에서 번들을 만든다(`scripts/release/make-offline-bundle.sh`):
   ```bash
   git checkout v2.0.0
   VERSION=2.0.0 IDEM_EDITION=core scripts/release/make-offline-bundle.sh      # dist/idem-2.0.0-core/
   ```
   산출: `idem-2.0.0-core-images.tar`(Idem 이미지 5종 — compose 와 같은 이름·태그 `idem-gate:2.0.0` · `idem-hub:2.0.0-core` · `idem-registry:2.0.0-core` · `idem-authz:2.0.0` · `idem-console-admin:2.0.0` + `postgres`·`redis` — `INCLUDE_AI=1` 이면 ollama 도), `idem-2.0.0-src.tar.gz`(소스 — `infra/`·`scripts/`·`docs/`, 비밀 없음), Helm 차트 `.tgz`(helm 이 있을 때), `MANIFEST.txt`(이미지 ID·크기·git sha), `SHA256SUMS`. kr 에디션은 벤더 SDK 가 있는 곳에서 `IDEM_EDITION=kr` 로 만든다. 번들의 크기와 소요 시간: 재지 않았다(2.0.0 의 번들은 태그가 생긴 뒤에 만든다) — 번들 잡의 `MANIFEST.txt` 가 실제 크기를 적는다.
2. 반입: 디렉터리 `dist/idem-2.0.0-core/` 통째로(체크섬은 `SHA256SUMS`).
3. 폐쇄망에서 검증·적재 뒤 §3.1/§3.2 와 같다(`--build` 없이):
   ```bash
   EXTRACT_SOURCE=1 DEST=/opt scripts/release/load-offline-bundle.sh /media/idem-2.0.0-core   # SHA256 검증 → docker load → MANIFEST 대조 → 소스 풀기
   cd /opt/idem-2.0.0 && cp infra/docker/install.env.example install.env                     # IDEM_VERSION=2.0.0 IDEM_EDITION=core 를 넣고 §2 의 값을 채운다
   docker compose -f infra/docker/compose.install.yml --env-file install.env up -d
   ```
   K8s 는 적재한 이미지를 사설 레지스트리에 `docker push` 하고 Helm `global.imageRegistry`·`global.imageTag=2.0.0` 을 준다.

## 4. 설치 확인 (완료 판정)

CI 와 같은 스크립트로 확인한다:

```bash
IDEM_EDITION=core scripts/ci/install-smoke.sh     # HUB_URL·GATE_URL 등은 환경변수로, 기본 localhost
```

스크립트는 `IDEM_HUB_ADMIN_BOOTSTRAP_PASSWORD`(또는 `IDEM_ADMIN_PASSWORD`)가 환경에 있어야 하고, hub 에 Mock 본인확인이 켜져 있어야 한다(⑤ · ⑦b · ⑨). 단계는 스크립트의 번호 그대로다:

| 단계 | 확인 | 판정 |
|---|---|---|
| ① 헬스 | gate·hub·registry·authz `/actuator/health`(관리 포트를 분리한 배포는 `*_MGMT_URL`) | 4개 모두 `UP` |
| ② Discovery | `{gate}/.well-known/openid-configuration` — `/realms/idem/…` 주소 3곳은 404 | `issuer` = 공개 gate URL, `authorization_endpoint` 가 issuer 아래, `/realms/**` 404 |
| ②′ 관리자 | 무인증 관리 API 401 · 무인증 actuator 401 · 첫 로그인(2단계 등록 + 비밀번호 변경) · `X-Requested-With` 없는 쓰기 403(CSRF) | 세션 발급, `role=SYSTEM_ADMIN`. Helm 인그레스 뒤에서는 hub 의 공개 host 가 관리 API 를 404 로 답한다 |
| ③ client | `OIDC_RP` 프로파일 PUT → `oidc-client` 조회 → secret 발급 | `clientId` = 서비스 코드, issuer · discoveryUrl 이 gate 아래, 상태에 발급 여부와 시각(원문은 없다) |
| ④ 인가 요청 사전 검사 | PKCE 없는 요청 · 모르는 client · 1.2 의 client_id(`idem-svc-…`) · 등록되지 않은 redirect_uri | PKCE 없는 요청은 RP 로 `error=invalid_request`, 나머지는 400 |
| ④′ 옛 길 없음 | 1.2 의 Keycloak 중계 경로 7곳 · 외부 OIDC 사업자의 브로커 진입 | 공개 경로는 404, 내부 경로는 서명 없이 401(또는 404), 브로커 진입은 `502 E-IDP-401` |
| ⑤ 본인확인 | Mock 제공자 → registry 등록 | `qimUserId` 발급 |
| ⑥ 이벤트 | registry 이벤트 피드(`IDEM_REGISTRY_INTERNAL_API_KEY` 를 환경에 줄 때만) | 응답 있음 |
| ⑦ 에디션 | core 에서 KR 엔드포인트(`/api/v1/auth/nice/ci-check`) | 404 |
| ⑦b Handoff | 브라우저 진입(로그인 프런트) → Mock 로그인 → 발급 → 콜백 → 서버 간 verify | 재검증은 409 |
| ⑧a 지표 | 네 앱 관리 주소의 `/actuator/prometheus` | 200 + jvm 지표 |
| ⑧b 웹훅 | 기관 웹훅 서명 비밀 회전 | 원문은 한 번만 보인다 |
| ⑧c 할당 | 기관 목록 검색 → 직접 할당 → 역할 생성 · 부여 · 회수 → 해제 | 목록 · 감사 반영 |
| ⑨ 발급 엔진 | Discovery 엔드포인트 7개 · JWKS → 인가 코드(Mock) → 토큰 · userinfo · refresh 회전과 재사용 탐지 → SSO → RP 가 시작하는 로그아웃 → 이용자 계정(임시 비밀번호 → 첫 로그인 변경 → 토큰) → 계정을 끄면 세션과 토큰 종료 → 발급 엔진의 사건이 감사에 남는다 | `kid` 가 JWKS 에 있다, 재사용하면 그 로그인의 토큰이 모두 폐기된다, `amr` 에 `LOCAL_PASSWORD`, 감사에 `OIDC_TOKEN_ISSUED` · `OIDC_REFRESH_TOKEN_REUSED` · `OIDC_SESSION_TOKENS_REVOKED` |
| ⑧ 감사 · 로그아웃 | 감사 검색(관리 행위) → 로그아웃 204 → 세션 401 | 통과 |

Mock 본인확인(`IDEM_PLUGINS_MOCK_AUTH_ENABLED`)은 검증 동안 `IDEM_SPRING_PROFILE=default` 와 함께 켜고(`prod` 프로파일에서는 hub 가 기동을 거부한다), 확인 뒤 **반드시 false** 로 되돌리고 `IDEM_SPRING_PROFILE` 줄을 지운다. Helm 은 `helm get notes idem -n idem` 의 절차로 같은 항목을 본다.

**설치 직후의 상태**: Keycloak 도 기본 계정도 없다. 사람 계정은 두 가지다 — 관리 콘솔의 첫 관리자 `admin`(`IDEM_HUB_ADMIN_BOOTSTRAP_PASSWORD` 로 첫 로그인 → 2단계 등록 → 비밀번호 변경, `docs/install.md` §4.1), 이용자는 관리자가 콘솔의 "이용자 계정"에서 만든 아이디 · 비밀번호 계정(`docs/manuals/administrator-manual.md` §15). 설치 직후에는 이용자 계정이 없다.

### 운영 전환

`docs/install.md` §7 의 체크리스트를 전부 지난 뒤에 연다. 설치 매뉴얼에서 놓치기 쉬운 것 둘:

- **`IDEM_TRUSTED_PROXIES` 를 프록시의 겹 수로**(보통 1) — 공개 URL 을 바꿀 때 함께 바꾼다. 0 이면 모든 요청이 프록시의 주소로 세어져 주소당 한도가 전체의 한도가 되고 감사의 주소가 전부 같아진다. 프록시는 `X-Forwarded-For` 에 요청을 보낸 쪽의 주소를 붙여야 한다. Helm 에서는 적지 않는다(`docs/install-inputs.md` §4).
- **프록시는 공개 경로만 넘긴다**: gate 는 `/oauth2` · `/userinfo` · `/.well-known` · `/connect/logout` · `/oidc/login/callback`, hub 는 `/api/v1/handoff` · `/api/v1/agency` · `/api/v1/fe-session` · `/api/v1/slo` · `/api/v1/auth` · `/api/v1/broker`(KR 에디션은 `/api/v1/anyid` · `/api/v1/conversion` · `/api/v1/member` 도), 관리 콘솔은 관리자 망에만 `/`. 넘기지 않는 것: hub 의 `/api/v1/admin` · `/api/internal`, gate 의 `/api/v1/internal`, `/actuator`, registry · authz · PostgreSQL. 표는 `docs/install.md` §7.

## 5. 업그레이드

**2.0 은 새 설치만 지원한다.** 1.x 설치본을 2.0 으로 올리는 길(업그레이드 · 이관 · 구 이름 호환)이 없다 — 설치한 곳이 없다(`docs/post-1.0-plan.md` §0.2). 1.x 의 개명 스크립트(`rename-db-1.0.sh`)와 Keycloak 의 realm 스크립트(`keycloak-realm-1.2.sh`)는 2.0 에서 지웠다. 1.x 에서 쓰던 환경변수 이름(`IDO_*` · `QIM_*` 등)은 읽히지 않는다(`docs/naming.md` §3.1).

**2.0.x 안의 올림**은 이미지 태그 교체다(`docs/sso-im-operations-manual.md` §2.4 — DB 는 앱이 첫 기동에 Flyway 로 올린다):

1. 백업(`scripts/ops/backup.sh`, §6). 이 덤프가 되돌리는 수단이다.
2. `IDEM_VERSION`(Helm 은 `global.imageTag`)을 새 태그로 바꾸고 다시 띄운다. 값(`install.env`)은 그대로 둔다 — 특히 `IDEM_GATE_KMS_MASTER_KEY` 를 바꾸면 gate 가 뜨지 않는다.
3. §4 의 스모크로 확인한다.
4. 되돌리기는 정지 → §6 의 복구 → 이전 태그로 기동이다.

이 태그 교체 절차는 2.0.x 가 둘 이상 나온 뒤에 실행해 본 적이 없다(§8). Helm 의 `helm upgrade` · `helm rollback` 은 K8s 리허설이 prod 프로파일 전환으로 돈다.

## 6. 백업·복구

| 대상 | 백업 | 복구 |
|---|---|---|
| PostgreSQL `idem`(스키마 `idem_hub`·`idem_gate`·`idem_registry`·`idem_authz`·`agency_stub`) | `scripts/ops/backup.sh` — 컨테이너 안의 `pg_dump -Fc`(compose 기본, `TARGET=k8s`·`direct` 도), `backups/idem-idem-<UTC>.dump` + `.sha256` + `.meta`(서버 버전·Flyway 최신 버전·주요 표 행 수). cron 에는 `KEEP=14` 로 보존 수 제한. 덤프 뒤 `pg_restore -l` 로 아카이브를 확인한다 | 앱 정지(`docker compose --env-file infra/docker/install.env -f infra/docker/compose.install.yml stop idem-hub idem-gate idem-registry idem-authz idem-console-admin`) → `scripts/ops/restore.sh backups/<dump>` — 체크섬 확인, 살아 있는 접속이 있으면 중단(`FORCE=1` 이면 끊는다), DB 를 지우고 새로 만들어 `pg_restore --no-owner`, ANALYZE, 표·행 수 요약 → `up -d`. 운영 DB 를 지우기 전에 확인을 묻는다(터미널이 아니면 `YES=1`). Flyway 이력이 덤프 안에 있으므로 재적용 없음. **백업 유효성 검증**(운영 DB 를 건드리지 않고): `TARGET_DB=idem_restore_check VERIFY_SOURCE_DB=idem scripts/ops/restore.sh <dump>` — CI 가 매 PR 스모크 뒤 이렇게 돈다 |
| Redis | 세션·1회용 값·요청 한도의 계수 — 백업 대상이 아니다(`backup.sh` 에 들어가지 않는다). 유실하면 로그인 세션이 사라져 다시 로그인한다 | — |
| `install.env` / Secret | 비밀 저장소에 사본. 덤프에는 들어가지 않는다. **`IDEM_REGISTRY_CI_AES_KEY_V1`·`IDEM_REGISTRY_DI_SECRET` 을 잃으면 CI·기관 식별자를 복구할 수 없고, `IDEM_GATE_KMS_MASTER_KEY` 를 잃으면 gate 가 DB 에 봉인해 둔 서명 키를 열지 못해 뜨지 않으며, `IDEM_HUB_ADMIN_SECRET_KEY` 를 잃으면 관리자와 이용자 계정의 2단계를 다시 등록한다** | 같은 값으로 복원 |

복구 판정: §4 의 ①·②·②′ 통과 + 기존 관리자 로그인(기존 비밀번호·인증 앱) + 기존 기관 RP 로그인. gate 의 서명 키는 덤프 안에 봉인된 채 있고 같은 `IDEM_GATE_KMS_MASTER_KEY` 로 열린다(열지 못하면 gate 가 뜨지 않는다 — 복구한 DB 로 재기동하는 CI 리허설이 이것을 본다).

## 7. 제거

```bash
docker compose --env-file infra/docker/install.env -f infra/docker/compose.install.yml down        # 데이터 유지
docker compose --env-file infra/docker/install.env -f infra/docker/compose.install.yml down -v     # 데이터 볼륨까지
helm uninstall idem -n idem && kubectl delete ns idem                                              # 바깥 PostgreSQL 은 별도
```

## 8. 이 문서에서 검증한 것 / 못 한 것

이 문서의 절차(§3.1 의 `docker compose up --build`)를 사람이 처음부터 따라 설치해 본 것은 아니다. 대신 아래 재시험을 했다.

**2026-12-25 재시험(2.0.0 빌드)** — 샌드박스 한 호스트(4 vCPU · 15 GiB)에서 PostgreSQL 16 · Redis 7 컨테이너와 부트 jar 넷(gate · hub · registry · authz)으로 했다. CI 의 설치본 스모크 잡과 같은 레시피(`scripts/ci/start-apps.sh`)이고 **`docker compose up` 으로 올린 것이 아니다.**

- ✅ 설치본 스모크(`scripts/ci/install-smoke.sh`, core): 확인 118 · 실패 0.
- ✅ OpenID 적합성 대조 프로브(`scripts/dev/oidc-conformance-probe.py`): 46/46 통과(참고 6).
- ✅ 4차 적대적 점검의 재확인(H1 ~ H3 · M1 · M2 · M6): 16건 모두 막혀 있다.
- ✅ 두 RP 의 단일 로그아웃(시험 항목 D-8, `scripts/dev/slo-probe.py`): 12/12 — RP2 가 30초 안에 `logout_token` 을 받고, 옛 access token 은 401, refresh token 은 `invalid_grant`.
- 전 모듈의 단위 · 통합 테스트(로컬, Testcontainers 포함)의 결과는 시험 항목표의 실행 결과 열과 `docs/status-report.md` §6 에 있다.

**CI 가 2.0 의 설치본을 보는 곳**(`.github/workflows/ci.yml`) — 재시험 환경에서 돌리지 못한 것(Helm lint · 렌더, K8s 실배포 리허설, 오프라인 번들 생성 → 복원, prod 프로파일 기동, 백업 → 복구)은 동결 PR 의 CI 가 본다. 직전 코드(fix-17, #348)의 실행 51751102763 은 통과했다:

- ✅ `k6 Smoke Test` 잡: `install.env.example` 의 필수 키를 1회용 값으로 채워 `compose.install.yml` 을 `config` 로 렌더링하고, registry·authz·gate·hub 의 부트 jar 를 compose 의 환경변수 이름 그대로 띄운 뒤 `scripts/ci/install-smoke.sh`(§4)를 돈다. 이어서 OIDC 적합성 프로브와 k6 스모크가 같은 스택으로 돈다. **컨테이너가 아니라 부트 jar 로 도는 것이다.**
- ✅ 같은 잡의 백업·복구: `backup.sh` → 새 DB 에 `restore.sh` → 표·행 수 대조, 이어서 운영 DB 를 덤프로 복구하고 앱을 다시 띄워 Discovery · 기존 관리자 로그인 · 기관 목록을 본다.
- ✅ `Docker Build Check` · `Docker Build (Multistage)` 잡: 이미지를 빌드한다(실행은 아니다).
- ✅ `Helm Lint & Template` 잡: `helm lint` · `helm template`(core·kr·Kafka·ai) · kubeconform(K8s 1.29 스키마) · 렌더링한 변형에 Keycloak 이 없는지.
- ✅ `K8s 실배포 리허설 (kind)` 잡: kind 에 코어 에디션 전부를 올려 `helm install --wait` → 스모크(Ingress 경유 + 관리 포트) → prod 프로파일 · Mock off 로 `helm upgrade` → `helm rollback` → `helm uninstall`. 이 잡이 2.0 의 이미지로 **컨테이너 실행**을 보는 유일한 곳이다.
- ✅ `오프라인 설치본 (make → SHA256 → load)` 잡: 스크립트가 바뀐 PR 에서 번들 생성 → 이미지 삭제 → `load-offline-bundle.sh` 복원 → MANIFEST 대조.

**못 한 것**(2.0.0 재시험 뒤에도 남은 것):

- ⚠️ `docker compose up --build` 로 compose 컨테이너 7개를 올려 §3.1 부터 §4 까지 사람이 따라 해 본 것 — 2.0 에서는 하지 않았다(CI 는 compose 파일을 `config` 로 렌더하고 같은 환경 계약으로 부트 jar 를 띄운다. 이미지 빌드는 `Docker Build Check` 가 본다). 설치 소요 시간도 재지 않았다.
- ⚠️ 오프라인 번들의 크기와 `docker save`/`load` 소요, 실제 폐쇄망 반입·설치(§3.3) — 실행하지 않았다(G-6 의 수동 부분). CI 잡은 번들 생성과 복원만 본다. 2.0.0 의 번들은 태그가 생긴 뒤에 만든다.
- ⚠️ 기관 클러스터(운영 Ingress · 바깥 DB)에서의 Helm 설치 — 첫 배포 때 `CLUSTER=existing` 으로 돌리고 §8 에 적는다.
- ⚠️ KR 에디션 이미지의 설치 — 벤더 SDK 가 있는 환경에서만 된다. 리허설 · 스모크는 코어만 본다. Any-ID 의 끝-끝과 KR 에디션의 벤더 플러그인도 같은 이유로 보지 못했다.
- ⚠️ Kafka 를 켠 구성 · 다중 인스턴스 · Redis 장애 때의 동작 · KMS 의 Vault / NHN — 보지 못했다.
- ⚠️ 공식 OpenID 적합성 시험(conformance suite) — 사용자 환경에서 한다. 위의 프로브는 시험 모듈의 요청을 대조한 것이다.
- ⚠️ 브라우저 · OS 조합의 호환성 — 확인하지 못했다(화면 캡처는 Chromium 하나로 찍었다).
- ⚠️ 시험 환경(GS)에서의 성능 재측정 — 하지 않았다(샌드박스의 값은 `product-spec.md` §4).
- ⚠️ §5 의 2.0.x 안의 태그 교체 — 2.0.x 가 하나뿐이어서 실행해 보지 않았다. 새 설치만 지원하므로 1.x → 2.0 올림은 시험하지 않는다.
- ⚠️ 운영 DB 복구를 compose 컨테이너(PostgreSQL 이 컨테이너인 설치본)에서 한 것 — CI 의 복구 리허설은 서비스 컨테이너의 PostgreSQL 과 부트 jar 로 돈다. 컨테이너 앱 · `TARGET=compose` 의 한 번은 하지 않았다.
- 1.x 의 기록(Keycloak 이 든 설치본의 소요 시간 · 리허설 결과)은 이 문서에서 뺐다. `CHANGELOG.md` 와 1.2.0 태그의 이 문서에 있다.
