# Idem Helm 차트

단일 설치본(`infra/docker/compose.install.yml`, `docs/install.md`)과 **같은 계약**을 Kubernetes 로 옮긴 차트다. 컴포넌트·환경변수·비밀 키 이름이 compose 와 같으므로 설치 문서의 확인 절차(§4~§5)를 그대로 쓴다.

| 컴포넌트 | 기본 | 비고 |
|---|---|---|
| `idem-gate` · `idem-hub` · `idem-registry` · `idem-authz` | 켬 | hub·registry 이미지는 `<tag>-<edition>`. 표준 OIDC 는 gate 가 발급한다(2.0 — `gate.issuer`, 서명 키 봉인은 Secret 의 `IDEM_GATE_KMS_MASTER_KEY`). Keycloak 은 없다 |
| `idem-console-admin` | 켬 | 관리 콘솔 (Nginx, `/api/v1/admin/` → hub) |
| `idem-relay` | 끔 | Kafka 를 쓰는 배포에서만(`infra.kafka.enabled`) |
| `idem-ai` | 끔 | 1.1 AI 운영 보조(선택) — `ai.enabled` + `ai.ollama.enabled` 면 Ollama 를 올린다. 기관의 온프레미스 LLM 을 쓰면 `ai.baseUrl` 만. 인증 경로에는 없다 |
| PostgreSQL · Redis | 바깥 | `infra.postgres` / `infra.redis`. 스키마는 pre-install Job 이 `files/init-db.sql` 로 만든다 |

## 설치

```bash
# 1. DB 사용자 Secret (키 username/password) 과 앱 비밀 한 벌 (키 이름은 docs/install-inputs.md)
kubectl -n idem create secret generic idem-db-secret --from-literal=username=idem --from-literal=password='…'
# install.env = install.env.example 의 키를 채운 파일. kubectl 은 줄 끝 주석과 따옴표를 값의 일부로 넣는다 — 먼저 확인한다(아무것도 나오지 않아야 한다):
grep -nE '^[A-Z0-9_]+=([[:space:]]*|.*[[:space:]]#.*)$' install.env && echo '빈 값이나 줄 끝 주석이 있다 — 고치고 다시' >&2
kubectl -n idem create secret generic idem-app-secrets --from-env-file=install.env

# 2. 값 파일: 공개 URL · PostgreSQL/Redis 주소 · Ingress
cat > my-values.yaml <<'EOF'
global:
  imageRegistry: ghcr.io/hipstermin
  imageTag: "1.0.0"
  publicUrl: { gate: https://sso.example.org, hub: https://hub.example.org, console: https://console.example.org }
infra:
  postgres: { host: pg.example.internal, port: 5432, database: idem, existingSecret: idem-db-secret }
  redis:    { host: redis.example.internal, port: 6379 }   # maxmemory-policy noeviction 으로 둔다 — 아래 "보안·운영"
ingress:
  enabled: true
  className: nginx
  tlsSecretName: idem-tls            # 세 host 를 다 담은 인증서
  hostAnnotations:                   # 관리 콘솔은 관리자 망에서만 — 관리 API 도 이 host 로만 나간다
    console: { nginx.ingress.kubernetes.io/whitelist-source-range: "10.0.0.0/8" }
EOF

# 3. 코어 에디션
helm upgrade --install idem infra/helm/idem -n idem --create-namespace -f my-values.yaml
# 3'. KR 에디션 (hub·registry 이미지 <tag>-kr, KR 플러그인 — 회원 포털은 2.0.0 의 설치본에 없다)
helm upgrade --install idem infra/helm/idem -n idem --create-namespace -f my-values.yaml -f infra/helm/idem/values-kr.yaml
```

설치 뒤 `helm get notes idem -n idem` 의 확인 절차를 따른다. 첫 관리자 로그인·2단계 등록은 `docs/admin-auth.md`.

## 에디션

`global.edition` 이 `core | kr` 를 정한다. 이미지 태그 규칙은 compose 와 같다: `idem-hub:<tag>-core`, `idem-hub:<tag>-kr` (CI `docker-build` 가 두 변형을 다 민다). KR 이미지는 빌드 때 벤더 SDK(`vendor-libs`)를 `--build-context` 로 넣는다 — `idem-hub/Dockerfile` 머리말. 벤더 자격증명은 이미지가 아니라 Secret 에 두고 `hub.extraEnv` 로 넣는다(플러그인 문서).

## 보안·운영 (1.0.1)

- Pod 는 `runAsNonRoot` + 숫자 UID(`appDefaults.runAsUser: 1001`) — 이미지의 `USER` 도 1001 이라 kubelet 이 통과시킨다(3차 점검 H4).
- `global.imageRegistry` 는 Idem 이미지(짧은 이름)에만 붙는다. postgres(스키마 Job) 같은 서드파티 이미지는 `image.registry: ""` — 미러를 쓰면 그 값을 준다(H5).
- **Redis 는 밀어내지 않게 둔다(`maxmemory-policy noeviction`, 2.0)**: Idem 은 Redis 에 캐시가 아니라 상태를 둔다(세션과 그 색인 · 1회용 값 · 요청 한도의 계수). 밀어내는 정책(`allkeys-*` · `volatile-*`)이면 메모리가 찼을 때 그것이 조용히 지워진다 — hub · gate 가 기동 때 WARN 으로 알린다.
- 관리 콘솔 Pod 는 권한을 넷만 남긴다(`CHOWN` · `SETGID` · `SETUID` · `NET_BIND_SERVICE` — nginx 가 80 포트를 열고 worker 를 낮추는 데 쓴다) · 권한 상승 금지 · `seccompProfile: RuntimeDefault`(2.0).
- 앱은 `SPRING_PROFILES_ACTIVE=prod`(`appDefaults.springProfile`)로 뜨고 actuator 는 관리 포트 9090(`appDefaults.managementPort`)에 있다 — Service·Ingress 는 앱 포트만 내보내므로 `/actuator` 는 클러스터 밖에서 닿지 않는다. 프로브와 Prometheus 수집은 관리 포트로(M6·M7).

## Ingress — 공개 경로만 (2.0)

host 마다 Ingress 하나가 생긴다(`idem-gate` · `idem-hub` · `idem-console`). gate 와 hub 의 host 는 **공개 경로만** 넘긴다(`ingress.paths`):

| host | 넘기는 경로 | 넘기지 않는 것 |
|---|---|---|
| gate(`global.publicUrl.gate`) | `/oauth2` · `/userinfo` · `/.well-known` · `/connect/logout` · `/oidc/login/callback` | 내부 API(`/api/v1/internal`) · 그 밖 전부 |
| hub(`global.publicUrl.hub`) | `/api/v1/handoff`(로그인 · 로그아웃 프런트 포함) · `/api/v1/agency` · `/api/v1/fe-session` · `/api/v1/slo` · `/api/v1/auth` · `/api/v1/broker` (KR 에디션은 `/api/v1/anyid` · `/api/v1/conversion` · `/api/v1/member` 를 더한다) | **관리 API(`/api/v1/admin`)** · 내부 API(`/api/internal`) · 그 밖 전부 |
| console(`global.publicUrl.console`) | `/` — 관리 API 는 콘솔의 nginx 가 hub 로 넘긴다 | |

종전(1.x)에는 host 마다 `/` 하나여서 관리 API 와 내부 API 가 공개 host 로 닿았다 — 콘솔 host 에 IP 제한을 걸어도 관리 API 는 hub host 로 열려 있었다(4차 적대적 점검 M13). `ingress.annotations` 는 세 host 에 함께, `ingress.hostAnnotations.<gate|hub|console>` 는 그 host 에만 붙는다. 경로를 더하거나 줄이려면 `ingress.paths` 를 바꾼다(비우면 렌더링이 실패한다 — 전부 내보내려면 `["/"]` 를 명시한다). 차트의 Ingress 를 쓰지 않는 구성(`ingress.enabled=false` — 게이트웨이 · LB 를 따로 둔다)에서도 같은 표를 따른다.

요청을 보낸 쪽의 주소는 Tomcat 이 인그레스가 붙인 `X-Forwarded-For` 에서 고른다(사설 대역의 주소는 프록시로 본다). `IDEM_TRUSTED_PROXIES` 는 적지 않는다(`docs/install-inputs.md` §4).

## 비밀

앱 비밀은 Secret 한 벌(`secrets.existingSecret`)이고 Pod 마다 **필요한 키만** `secretKeyRef` 로 받는다(전체 envFrom 아님). `secrets.create=true` 로 values 에서 만들 수도 있지만 개발·시험용이다 — 운영은 External Secrets·Sealed Secrets·Vault Agent 등으로 만든다. 회전 영향은 `docs/install-inputs.md`.

## 검증

- 렌더링: CI `helm-lint` 잡 — `helm lint` + `helm template`(core·kr·Kafka) + kubeconform, `files/*` 사본이 `infra/docker` 원본과 같은지 대조, 1.0.1 보안·운영 항목(레지스트리 접두·UID·관리 포트) 회귀, 렌더링한 어느 변형에도 Keycloak 이 없는지(2.0).
- **실배포 (1.1 PR-6)**: CI `k8s-rehearsal` 잡이 kind 클러스터에 이 차트를 실제로 올린다 — `scripts/k8s/rehearsal.sh`: ingress-nginx(TLS, 자체 CA) · 리허설용 PostgreSQL·Redis · 비밀 한 벌 Secret · `helm install --wait`(pre-install 스키마 Job) → 설치본 스모크(`scripts/ci/install-smoke.sh`, Ingress 경유 + 관리 포트 port-forward) → 운영 전환 `helm upgrade`(prod 프로파일·Mock off, pre-upgrade 훅) → `helm rollback 1` → `helm uninstall`. 차트·스크립트가 바뀐 PR 과 main push 마다 돈다. 코어 에디션만 — KR 이미지는 벤더 SDK 가 있는 곳에서 `IMAGES=registry` 로 같은 스크립트를 돌린다. 기관 클러스터(운영 Ingress·바깥 DB)는 `CLUSTER=existing` 으로 첫 배포 때 돌리고 결과를 `docs/manuals/installation-manual.md` §8 에 적는다.
