# Idem 성능 시험 보고서 — 2.0.0 (샌드박스 측정 2026-12-25)

> 2.0 동결 문서(PR-2.0-4c 에서 양식을 다시 쓰고 PR-2.0-4d 에서 2026-12-25 의 측정을 채웠다). **측정은 샌드박스 한 호스트에서 한 번 했다** — 앱 · DB · Redis · 부하 발생기가 CPU 를 나눠 쓰고 네트워크가 없다(§2). 시험 환경(GS)의 값이 아니다 — 같은 실행기로 그 환경에서 다시 잰다.
> 측정 자산은 `k6/`(시나리오)·`scripts/perf/run-k6.sh`(실행기)·`scripts/perf/summarize-k6.py`(요약), 결과 원본은 `k6/reports/<일시>/`(요약 `summary.md`, k6 요약 JSON, 로그, `environment.txt`).
> **1.1.2 의 샌드박스 측정값은 2.0 의 결과가 아니다** — 그때는 Keycloak 이 토큰을 냈다. §7 에 "1.x 의 기록" 으로만 남긴다.

## 0. 요약

| 항목 | 기준(SLO) | 2.0.0 측정(샌드박스, 2026-12-25) | 판정 |
|---|---|---|---|
| Handoff 브라우저 로그인 — 로그인+발급 서버 처리 p95 (`handoff_login_continue_duration`) | < 2,000 ms | **153 ms**(끝-끝 184 ms) | ✅ |
| Handoff 발급 API p95 @100 rps (`handoff_issue_duration{phase:sustain}`) | < 2,000 ms, sustain 구간 429 없음 | **207 ms**, 429 0건 | ✅ |
| Handoff 검증 API p95 @100 rps (`handoff_verify_duration{phase:sustain}`) | < 2,000 ms | **173 ms** | ✅ |
| 기관 한도 200 tps — 300 rps 로 넘길 때 429 `E-AGENCY-306` 비율, 회복 뒤 0 | ≥ 17 %(기대 ≈ 33 %) / 0 | **이 호스트에서 확인하지 못했다** — 도착률이 138/s 에서 포화해 한도를 넘지 못했다(429 0건). 한도를 130 tps 로 낮춘 보조 실행: 넘는 만큼 거절(22.5 %) · 회복 뒤 0 (§5) | ⚠️ |
| 표준 OIDC 토큰 교환 p95 (`oidc_token_duration` — gate 의 `/oauth2/token`, hub 재판정 포함) | < 2,000 ms | **88 ms**(로그인 104 ms · 끝-끝 282 ms) | ✅ |
| 공통: HTTP 실패율 / 체크 통과율 | < 1 % / > 99 % | 0.00 % / 100 % (세 시나리오) | ✅ |

- 주소당 요청 한도를 올리고 쟀다 — 부하 발생기가 주소 하나라 기본값(로그인 프런트 분당 3,000건)에 걸린다. 올리지 않은 첫 실행은 무효다(§5).
- 감사 유실 없음: 측정 구간의 감사 행 수가 k6 의 반복 수와 같다(§6).

## 1. 측정 항목 ↔ 시나리오 ↔ 문턱

시나리오는 `k6/scripts/` 의 세 개다(각 파일 머리의 주석이 정본). 문턱은 시나리오 파일의 `thresholds` 에 있다.

| 항목 | 시나리오 | 무엇을 재는가 | 지표 | 문턱 |
|---|---|---|---|---|
| Handoff p95 | `k6/scripts/10-handoff-login.js` | 이용자가 기관 화면에서 "Idem 으로 로그인" → hub 로그인 프런트 진입(①) → Mock 본인확인 복귀(②: 완료 → registry 확정 → FE 세션 → 발급 → 302 콜백) → 기관 서버 verify(③). 반복마다 새 브라우저, VU 마다 다른 사람. 0→10→30 VU, 약 3분 20초 | `handoff_login_entry_duration`(①) · `handoff_login_continue_duration`(②) · `handoff_login_e2e_duration`(①+②) · `handoff_verify_duration`(③) | ② p95 < 2,000 · ①+② < 3,000 · ③ < 2,000 ms |
| Handoff p95 (발급 서비스) | `k6/scripts/11-handoff-issue-api.js` | 로그인된 FE 세션으로 `POST /api/v1/handoff/issue` → `verify` 를 도착률 고정으로: warmup 20 rps 30 s → **sustain 100 rps 120 s** → limit 300 rps 20 s → recovery 50 rps 20 s | `handoff_issue_duration{phase:sustain}` · `handoff_verify_duration{phase:sustain}` | p95 < 2,000 ms, sustain · recovery 429 = 0 |
| 기관 한도 200 tps | 〃 limit 구간 | 기관 한도(초 단위 창, 프로파일 `limits.tps` 가 없으면 설치본 기본 200)를 넘기면 429 `E-AGENCY-306` | `handoff_issue_rate_limited{phase:limit}` | ≥ 17 %(= 기대 (300−200)/300 의 절반, 초 경계 여유) |
| 토큰 교환 p95 | `k6/scripts/12-oidc-token.js` | 기관 RP 의 Authorization Code + PKCE(S256)를 브라우저 없이: gate `/oauth2/authorize`(사전 검사) → hub 로그인 프런트(**Mock 본인확인**, VU 마다 다른 사람) → gate 가 코드를 냄 → **`POST /oauth2/token`(★ 잰다 — hub 재판정 포함)** → `userinfo` → `/connect/logout`(측정 제외). 0→5→10 VU, 약 3분 20초 | `oidc_token_duration` ★ · `oidc_login_duration` · `oidc_authorize_duration` · `oidc_userinfo_duration` · `oidc_e2e_duration` | 토큰 교환 p95 < 2,000 · 로그인 < 3,000 · 끝-끝 < 5,000 ms, 토큰 거부 0 |
| (게이트) | `k6/scenarios/smoke.js` | CI `k6 Smoke Test` 잡 — 헬스 · 제공자 목록 · Mock 라운드트립 · 에디션 404 · 발급 응답 | checks | 100 % |

모든 부하 시나리오에 `http_req_failed < 1 %` · `checks > 99 %` 를 같이 건다. 11 번의 429 는 기대 응답(`expectedStatuses`)이라 실패율에 넣지 않는다. 문턱은 `RUNBOOK_SSO_METRICS.md` §1.2 의 운영 경보(p95 > 2 s warning)의 값을 가져왔다.

**1.x 에서 달라진 것**: 12 번은 1.x 에서 Keycloak 의 토큰 엔드포인트와 Keycloak 의 로그인 화면(자격 검증)을 지났고 시험 사용자(`poc-testuser` 또는 임시 사용자)가 필요했다. 2.0 의 12 번은 gate 가 토큰을 내고 로그인은 hub 로그인 프런트의 Mock 본인확인이다 — Keycloak 도 시험 사용자도 없다. 그래서 `oidc_login_duration` 의 뜻이 바뀌었다(Keycloak 의 비밀번호 해시 → hub 의 회원 확정 · 세션 · 정책 판정 + gate 의 인가 코드). **1.x 의 12 번 값과 이어서 읽지 않는다.**

**재지 않는 것**: 이용자용 아이디 · 비밀번호(`LOCAL_PASSWORD`) 로그인은 로그인마다 PBKDF2(31만 회)를 한 번 한다 — 그 비용은 어느 시나리오에도 들어 있지 않다(시나리오 파일 머리의 주석). 로그아웃 전파(Back-Channel Logout 송신) · 감사 전달의 지연도 재지 않는다. 장시간(soak) · 한계 탐색(stress)도 하지 않는다.

## 2. 환경

### 2.1 구성

| 항목 | 2.0.0 측정(2026-12-25) |
|---|---|
| 대상 버전 | **2.0.0** — 동결 커밋의 코드(버전 2.0.0 · Tomcat 11.0.30). boot jar `idem-{gate,hub,registry,authz}-2.0.0.jar` |
| 배포 형태 | **boot jar 넷을 한 호스트에 직접 띄웠다**(`scripts/ci/start-apps.sh` — CI 의 설치본 스모크 잡과 같은 레시피, 환경변수 이름은 `compose.install.yml` 과 같다). compose 의 컨테이너로 올린 것이 아니다. PostgreSQL · Redis 는 컨테이너. **Keycloak 은 없다** |
| 호스트 | 샌드박스 1대 — 4 vCPU · 15 GiB, Linux 6.18(x86_64). **앱 넷 · DB · Redis · 부하 발생기가 같은 호스트** |
| JVM | OpenJDK 21.0.13. 힙: hub 768 MB · gate 512 MB · registry 512 MB · authz 384 MB(`start-apps.sh`) |
| PostgreSQL / Redis | PostgreSQL 16.16(`postgres:16-alpine`) · Redis 7.4.12(`redis:7-alpine` — 설치본의 태그는 `redis:7.2-alpine` 이다) |
| 네트워크 | loopback · http(TLS 없음 · RTT 없음) |
| 부하 발생기 | k6 v2.3.0(CI 와 같은 판), 대상과 같은 호스트 |
| 대상 설정 차이 | hub `IDEM_PLUGINS_MOCK_AUTH_ENABLED=true` + 기본 프로파일 · gate 의 자체 발급 엔진(설치본 기본). **주소당 요청 한도를 올렸다**: hub `IDEM_HUB_AUTH_RL_TPS=2000` · `IDEM_HUB_AUTH_RL_PER_MIN=120000`, gate `IDEM_GATE_ISSUER_RL_PER_SECOND=2000` · `IDEM_GATE_ISSUER_RL_PER_MINUTE=120000`(기본은 100/초 · 3,000/분 — 발생기가 주소 하나라 기본값에 걸린다, §5). 기관 한도 200 tps 는 그대로 |
| 시험 서비스 | `PERF_HO`(DIRECT, `callbackWhitelist` 1개, `limits` 없음 = 200 tps) · `PERF_RP`(OIDC_RP, `redirectUris` 1개 — client_id 는 서비스 코드) — 실행기가 만들었다 |
| 시험 사용자 | 없다 — Mock 본인확인으로 VU 마다 다른 사람이 로그인한다 |

### 2.2 값을 읽는 조건

- 발생기와 앱이 같은 호스트이면 CPU 를 나눠 쓴 값이다 — 11 번 limit 구간(300 rps)에서 포화될 수 있다. **sustain 구간의 p95** 가 발급 서비스의 값이고 전 구간 합산 p95 는 포화 구간이 섞인 값이다(§4 의 표는 둘을 구분해 적는다).
- loopback · http 이면 네트워크 RTT · TLS 핸드셰이크가 없다.
- 본인확인은 Mock 제공자다 — 실 제공자(NICE 등)의 외부 응답 시간은 Idem 의 성능이 아니므로 측정에서 뺀다.

## 3. 절차

1. 설치본을 띄운다(`docs/install.md`, `docs/manuals/installation-manual.md`). 대상 쪽 준비는 `k6/README.md` §2 "시험 대상(설치본) 쪽 준비" 의 표 — hub 의 Mock 제공자 + 기본 프로파일, gate 의 발급 엔진 켜짐, **부하 발생기가 한 주소면 주소당 한도를 올린다**(§2.1 — 올리지 않으면 로그인 프런트의 진입이 429 로 거절된다).
2. `scripts/ci/install-smoke.sh` 가 통과하는지 본다(`IDEM_EDITION=core`). 스모크가 보는 것: 헬스 · Discovery · 프로파일이 곧 client · 인가 요청의 사전 검사 · Mock 라운드트립 · Handoff 브라우저 진입 · 자체 발급 엔진의 토큰 · 로그아웃 · 이용자 계정 로그인 — 성능 시나리오의 전제다.
3. 발생기에서:
   ```bash
   export IDEM_ADMIN_PASSWORD=… IDEM_ADMIN_TOTP_SECRET=…   # 관리자(2단계 등록 완료) — 또는 IDEM_ADMIN_TOTP_SECRET_FILE
   export HUB_URL=https://<hub> GATE_URL=https://<gate>     # 기본 http://localhost:8083 / 8081
   #  앱이 아는 공개 주소(IDEM_PUBLIC_URL_HUB/GATE)가 부하 대상 주소와 다르면 HUB_PUBLIC_URL / GATE_PUBLIC_URL 도
   PERF_LABEL="<환경 이름 — 호스트 사양>" PERF_BUILD=<대상 빌드> scripts/perf/run-k6.sh
   ```
   실행기의 환경변수(스크립트 머리말이 정본): `PERF_SCENARIOS`(기본 `"10 11 12"`) · `PERF_SERVICE`(`PERF_HO`) · `PERF_CALLBACK` · `PERF_TPS_LIMIT`(프로파일 `limits.tps` 를 둘 때 — 11 번의 기대 429 비율에 반영) · `PERF_RP`(`PERF_RP`) · `OIDC_REDIRECT_URI` · `K6_BIN` · `K6_EXTRA_ARGS` · `OUT_DIR` · `PERF_LABEL` · `PERF_BUILD`.
   실행기가 하는 일: ① 헬스 → ② 관리자 로그인 → ③ `PERF_HO` 프로파일 PUT + 기관 키 회전 → ④ (12 번, gate 가 살아 있을 때만) `PERF_RP` 프로파일 PUT + client secret 발급 + Discovery 의 issuer 확인 → ⑤ 환경 기록 → ⑥ k6 → ⑦ 요약. gate 가 내려가 있으면 12 번은 건너뛴다.
   먼저 `PERF_DRY_RUN=1` 로 1 VU × 1 반복을 돌려 자격 · 계약을 확인하면 시간을 아낀다(측정값 아님). 실행기 종료 코드 0 = 전 시나리오 문턱 통과, 2 = 미달 시나리오 있음.
4. `k6/reports/<일시>/summary.md` 의 값을 §4 와 §0 에 옮기고, 결과 디렉터리(요약 JSON · 로그 · `environment.txt`, 모두 작다)를 커밋한다.
5. 되돌린다: Mock 제공자 off + `prod` 프로파일, 시험 서비스 `PERF_HO` · `PERF_RP` 는 콘솔에서 `INACTIVE`(또는 삭제).

## 4. 결과 (2.0.0, 2026-12-25)

결과 디렉터리: `k6/reports/2026-12-25-sandbox/`(요약 `summary.md` · k6 요약 JSON · 로그 · `environment.txt`). 보조 실행: `k6/reports/2026-12-25-sandbox-limit130/`.

| 시나리오 | 요청 수 | 실패율 | 체크 | 지표 | p95 (ms) | p99 (ms) | 문턱 | 판정 |
|---|---|---|---|---|---|---|---|---|
| 10 Handoff 로그인 | 16,023 (80.0 req/s, 반복 5,341) | 0.00 % | 100 % (42,728/42,728) | `handoff_login_continue_duration` | 153.2 | 227.9 | < 2,000 | ✅ |
| 〃 | | | | `handoff_login_e2e_duration` | 184.4 | 270.1 | < 3,000 | ✅ |
| 〃 | | | | `handoff_verify_duration` | 126.7 | 176.9 | < 2,000 | ✅ |
| 11 발급 API | 33,662 (164.2 req/s, 반복 16,362) | 0.00 % | 100 % (68,262/68,262) | `handoff_issue_duration{phase:sustain}` | 207.1 | 397.0 | < 2,000 | ✅ |
| 〃 | | | | `handoff_verify_duration{phase:sustain}` | 173.1 | 292.1 | < 2,000 | ✅ |
| 11 한도 | | | | `handoff_issue_rate_limited{phase:limit}` (429 비율) | 0.00 % (0 / 2,769) | — | ≥ 17 % | ⚠️ 한도에 닿지 못했다(§5) |
| 〃 | | | | `handoff_issue_rate_limited{phase:sustain}` · `{phase:recovery}` | 0 / 11,991 · 0 / 1,001 | — | 0 | ✅ |
| 12 토큰 교환 | 17,881 (89.2 req/s, 반복 1,788) | 0.00 % | 100 % (12,516/12,516) | `oidc_token_duration` | 88.4 | 117.4 | < 2,000 | ✅ |
| 〃 | | | | `oidc_login_duration` | 104.2 | 130.0 | < 3,000 | ✅ |
| 〃 | | | | `oidc_e2e_duration` | 281.6 | 339.9 | < 5,000 | ✅ |
| 〃 | | | | `oidc_token_denied_total` | 0 건 | — | 0 | ✅ |

참고 지표(문턱 없음): 10 번 `handoff_login_entry_duration` p95 35.5 ms · 12 번 `oidc_authorize_duration` p95 54.4 ms · `oidc_userinfo_duration` p95 50.8 ms. 11 번의 전 구간 합산 p95(발급 1,830 ms · 검증 1,358 ms)는 포화한 limit 구간(300 rps)이 섞인 값이다 — 발급 서비스의 값은 sustain 구간이다(§2.2).

**보조 실행 — 기관 한도를 130 tps 로**(`PERF_SCENARIOS=11 PERF_TPS_LIMIT=130`, 프로파일 `limits.tps=130`):

| 구간 | 발급 요청 | 429 `E-AGENCY-306` | 비고 |
|---|---|---|---|
| sustain (100 rps × 120초) | 11,966 | 0 (0.00 %) | 발급 p95 154.4 ms · 검증 p95 135.1 ms |
| limit (300 rps × 20초) | 3,146 (실제 도착률 157/s) | **707 (22.47 %)** | 도착률이 한도를 넘는 만큼의 기대치는 (157−130)/157 ≈ 17 % |
| recovery (50 rps × 20초) | 1,001 | 0 (0.00 %) | 한도 아래로 내려오면 바로 받는다 |

## 5. 판정과 관찰

| 항목 | 기준 | 2.0.0 측정 | 판정 |
|---|---|---|---|
| Handoff p95 (로그인+발급 서버 처리 / 발급 API @100 rps) | < 2,000 ms | 153 ms / 207 ms | ✅ |
| 토큰 교환 p95 (hub 판정 포함) | < 2,000 ms | 88 ms | ✅ |
| 200 tps 한도 | 넘기면 429, 이내 · 회복은 0 | 이내(100 rps) · 회복은 0 ✅. **넘기는 것은 이 호스트에서 보지 못했다** — 보조 실행(130 tps)으로 동작만 확인 | ⚠️ |
| 실패율 / 체크 | < 1 % / > 99 % | 0.00 % / 100 % | ✅ |

**확인하지 못한 것 — 200 tps 한도.** 11 번의 limit 구간은 300 rps 를 건다. 이 호스트에서는 발생기와 앱이 4 vCPU 를 나눠 써 그 구간의 실제 도착률이 138/s 에 그쳤다(계획 6,000 가운데 2,769 만 시작했다 — 버려진 반복은 실행 전체에서 3,241. k6 가 `Insufficient VUs, reached 400 active VUs` 를 남겼다 — 응답이 느려져 그 구간의 VU 상한에 닿았다) — 한도(200)에 닿지 못해 429 가 0건이다. 한도가 듣는지 보려고 서비스의 한도를 130 tps 로 낮춰 11 번만 다시 돌렸다(§4 의 보조 실행): 넘는 만큼 429 로 거절하고(22.5 %), 한도 아래의 구간과 회복 뒤에는 0 이다. 시나리오의 문턱(28 % — 300 rps 가 다 도착한다고 본 값의 절반)에는 도착률이 모자라 닿지 않았다. **200 tps 를 실제로 넘기는 확인은 발생기를 분리한 환경에서 해야 한다.**

**주소당 요청 한도에 걸린다 — 한 주소에서 잴 때는 올린다.** 처음에는 한도를 기본값(로그인 프런트 100/초 · 3,000/분, gate 의 발급 엔드포인트 100/초 · 3,000/분)으로 두고 쟀다. 세 시나리오 모두 지연의 문턱은 통과했지만(토큰 교환 p95 64 ms) 요청의 2.3 ~ 6.7 % 가 실패했다 — 실패한 것은 전부 로그인 프런트의 진입이다. 발생기가 주소 하나(127.0.0.1)라서 로그인 프런트로 가는 요청(진입 · 복귀)이 한 주소에서 분당 한도를 넘었다 — 10 번은 평균으로도 분당 약 3,200건이다(반복 5,341 × 2 요청 / 200초). 제품의 결함이 아니라 측정 조건이다 — `k6/README.md` §2 의 준비(주소당 한도를 올리는 설정)대로 한도를 올리고 다시 쟀다(§2.1). 12 번의 첫 실행은 인가 요청에서 로그인 화면으로 넘어가는 걸음이 19 % 실패했다 — gate 와 hub 가운데 어느 한도였는지는 가르지 않았고 둘을 함께 올렸다. 그 첫 실행의 결과는 남기지 않았다. 실행기의 머리말이 "이 부하에서 닿지 않는다" 고 적고 있던 것은 고쳤다.

**값을 읽는 조건**(§2.2): 발생기와 앱이 CPU 를 나눠 쓴 값이다. 네트워크 RTT · TLS 핸드셰이크가 없다. 본인확인은 Mock 이다. 이용자용 아이디 · 비밀번호의 PBKDF2 비용은 들어 있지 않다. 1.1.2 의 값(§7)과 견주지 않는다 — 그때는 Keycloak 이 토큰을 냈고 호스트도 다르다.

## 6. 측정 중 발견한 결함 (2.0)

**없다.** 1.1.2 의 측정은 감사 유실 결함 2건을 드러냈다(§7.2) — 같은 자리를 봤다. 측정 구간(2026-12-25 08:20:30 ~ 08:31 UTC)의 hub 감사 행 수가 k6 의 반복 수와 같다.

| 감사 행 | 건수 | k6 |
|---|---|---|
| `HANDOFF_ISSUED` | 22,172 | 10 번 5,341 + 11 번 16,362 + 11 번의 VU 로그인 469 = 22,172 |
| `HANDOFF_VERIFIED` | 21,703 | 10 번 5,341 + 11 번 16,362 = 21,703 |
| `AUTH_PROVIDER_VERIFIED` | 7,598 | 10 번 5,341 + 11 번의 VU 로그인 469 + 12 번 1,788 = 7,598 |
| `OIDC_TOKEN_ISSUED` · `OIDC_LOGIN_APPROVED` · `OIDC_RP_LOGOUT` · `OIDC_SESSION_TOKENS_REVOKED` | 각 1,788 | 12 번 1,788 |

gate 의 발급 사건을 hub 로 넘기는 표(`issuer_audit_outbox`)에 남은 줄은 0 이다. 앱 로그(`감사 이력 저장 실패` · `outbox 적재 실패`)는 측정 뒤 앱을 다시 띄우며 지워져 보지 못했다 — 위의 건수 대조로 갈음한다.

## 7. 1.x 의 기록 — 1.1.2 샌드박스 측정 (2026-10-15)

> **이 절의 값은 1.1.3 코드 상태(1.1.2 + PR #272 의 수정)의 샌드박스 측정이다. 2.0 의 결과가 아니다.** 그때의 구조는 달랐다 — Keycloak 24.0.5 가 토큰 엔드포인트와 로그인 화면을 맡았고 gate 는 프록시였다. 시나리오 12 의 지표(`oidc_login_duration` 의 Keycloak 자격 검증 등)는 2.0 의 지표와 같은 이름이어도 뜻이 다르다(§1). 환경: 단일 호스트 1 대(4 vCPU, 15 GB, Linux 6.18)에 PostgreSQL 16 · Redis 7 · Keycloak 24.0.5(`start-dev`) · registry · authz · gate · hub · k6 v1.4.0 동거, loopback · http. 결과 원본: `k6/reports/2026-10-15-sandbox/`(그 뒤 Keycloak 26.8.1 비교: `k6/reports/2026-10-15-sandbox-keycloak26/`, `docs/analysis/keycloak-26-assessment.md` §5.4).

| 항목 | 기준 | 1.1.3 샌드박스(1.x 의 기록) |
|---|---|---|
| Handoff 로그인+발급 서버 처리 p95 | < 2,000 ms | 27.4 ms (p99 38.9) |
| Handoff 발급 API p95 @100 rps | < 2,000 ms, 429 없음 | 14.9 ms (p99 28.2), 429 0 |
| Handoff 검증 API p95 @100 rps | < 2,000 ms | 16.2 ms (p99 29.1) |
| 기관 한도 — 300 rps 의 429 비율 / 회복 뒤 | ≥ 17 % / 0 | 31.5 % (1,646 / 5,223) / 0 |
| 표준 OIDC 토큰 교환 p95 (Keycloak 경유, hub 판정 포함) | < 2,000 ms | 48.0 ms (p99 66.8), 거부 0 |
| HTTP 실패율 / 체크 통과율 | < 1 % / > 99 % | 0.00 % / 100 · 99.97 · 100 % |

### 7.1 샌드박스 2026-10-15 (수정본, `k6/reports/2026-10-15-sandbox/`)

실행 2026-10-15 02:10 UTC, k6 v1.4.0, hub 1.1.2(main 809e215) + PR #272 수정. 세 시나리오 모두 문턱 통과(`summary.md`). hub 로그: 발급 25,693 건에 감사 이력·outbox 적재 실패 **0 건**(수정 전 첫 실행은 발급마다 실패 — §5.2), 429 `E-AGENCY-306` 1,667 건(전부 limit 구간).

| 시나리오 | 요청 수 | 실패율 | 체크 | 지표 | avg | p95 (ms) | p99 (ms) | max | 문턱 | 판정 |
|---|---|---|---|---|---|---|---|---|---|---|
| 10 Handoff 브라우저 로그인 (0→10→30 VU, 3분 20초) | 19,221 (96.0 req/s) | 0.00 % | 100 % (51,256/51,256) | ① 진입 `handoff_login_entry_duration` | 3.3 | 6.5 | 11.3 | 42.3 | — | — |
| 〃 | | | | ② 로그인+발급 `handoff_login_continue_duration` | 16.9 | **27.4** | 38.9 | 184.3 | < 2,000 | ✅ |
| 〃 | | | | ①+② `handoff_login_e2e_duration` | 20.2 | **33.5** | 48.1 | 214.7 | < 3,000 | ✅ |
| 〃 | | | | ③ `handoff_verify_duration` | 12.5 | **21.2** | 31.2 | 113.4 | < 2,000 | ✅ |
| 11 발급·검증 API (20 → **100** → 300 → 50 rps) | 36,926 (180.1 req/s) | 0.00 % | 99.97 % (73,105/73,126) | sustain 100 rps 발급 `handoff_issue_duration{phase:sustain}` | 9.6 | **14.9** | 28.2 | 99.3 | < 2,000 | ✅ |
| 〃 | | | | sustain 검증 `handoff_verify_duration{phase:sustain}` | 10.6 | **16.2** | 29.1 | 93.2 | < 2,000 | ✅ |
| 〃 | | | | sustain 429 비율 | — | 0 / 12,001 | | | 0 | ✅ |
| 〃 | | | | **limit 300 rps 429 비율** `handoff_issue_rate_limited{phase:limit}` | — | 31.5 % (1,646 / 5,223) | | | ≥ 17 % | ✅ |
| 〃 | | | | recovery 50 rps 429 비율 | — | 0 / 1,001 | | | 0 | ✅ |
| 〃 | | | | (참고) 전 구간 발급 p95 — limit 구간의 CPU 포화 포함 | 100.2 | 622.4 | 1,232.9 | 2,816.3 | — | — |
| 12 표준 OIDC 토큰 교환 (0→5→10 VU, 3분 20초) | 6,525 (32.6 req/s) | 0.00 % | 100 % (9,135/9,135) | ① authorize(gate 사전검사+Keycloak 로그인 화면) `oidc_authorize_duration` | 19.6 | 36.9 | 45.9 | 101.7 | — | — |
| 〃 | | | | ② Keycloak 자격 검증 `oidc_login_duration` | 397.2 | **614.9** | 709.2 | 907.0 | < 3,000 | ✅ |
| 〃 | | | | ③ **토큰 교환(hub 판정 포함)** `oidc_token_duration` | 32.3 | **48.0** | 66.8 | 247.8 | < 2,000 | ✅ |
| 〃 | | | | ④ userinfo `oidc_userinfo_duration` | 7.1 | 17.8 | 30.7 | 84.2 | — | — |
| 〃 | | | | ①~④ `oidc_e2e_duration` | 458.5 | **685.8** | 778.7 | 981.0 | < 5,000 | ✅ |
| 〃 | | | | 토큰 거부(403/429/503) `oidc_token_denied_total` | — | 0 건 | | | 0 | ✅ |

읽는 법: 11 번의 "전 구간" 줄은 300 rps 구간(발생기·다섯 JVM 이 4 vCPU 를 나눠 쓰며 포화)과 VU 첫 반복의 로그인이 섞인 값이라 참고만 한다 — 발급 서비스의 값은 sustain 줄이다. 체크 미달 21 건(0.03 %)은 limit 구간에 새로 투입된 VU 의 첫 로그인(VU 당 1회)이 기관 한도에 걸려 콜백이 `error=E-AGENCY-306` 으로 돌아온 것(`login: callback has ticketId` 21/460) — 한도 동작의 일부이지 결함이 아니다.

### 7.2 그때 측정 중 발견한 결함 (PR #272 에서 수정, 1.1.3)

1. **코어 로그인 프런트 발급의 감사 이력·기관 이벤트 유실 (HIGH)** — 10 번 첫 실행에서 발급마다 hub 로그에 `감사 이력 저장 실패 (무시)` + `outbox 적재 실패 (비치명적)` 가 남았다. 원인은 `handoff_audit.auth_result_id VARCHAR(36)`: 1.1 로그인 프런트는 본인확인 제공자의 txId 를 FE 세션의 `authResultId` 로 쓰는데 MOCK 은 `mock-`+UUID(41자), SPI 제공자는 형식이 자유라 INSERT 가 "value too long" 으로 실패하고, 같은 `@Transactional` 안의 outbox 적재(HANDOFF_ISSUED)까지 "current transaction is aborted" 로 따라 실패했다. 발급 자체는 Redis 라 성공으로 끝나 CI 스모크(⑦b)·IT 가 잡지 못했다(1.1.0 부터). → Flyway **V32** 로 100자로 넓혔고 `HandoffLoginIntegrationTest` 가 감사 행·outbox 행을 확인한다.
2. **호출자 `X-Correlation-Id` 무검증 → 감사 유실 (HIGH, 보안)** — 11 번 첫 실행의 상관 id 가 37자를 넘자 `handoff_audit`·`audit_log` 의 `correlation_id`(VARCHAR(36)) INSERT 가 실패했고, 감사는 WAL 로 갔다가 재생 때 제약 위반으로 폐기(유실), outbox 도 실패했다 — 기관 키를 가진 외부 호출자가 헤더 하나로 감사를 비울 수 있었다. → `TraceparentFilter` 가 규격(`[A-Za-z0-9._:-]` 1~36자) 밖이면 새 id 로 바꾸고 응답 헤더·컨트롤러·감사가 같은 값을 본다(`TraceparentFilterTest`, `HandoffIntegrationTest`). k6 쪽도 규격 안의 id 를 쓴다.
3. (측정 절차) 첫 12 번 실행은 gate OIDC 프런트의 IP 레이트리밋(20/초·300/분)에 걸려 44 % 가 429 였다 — 결함이 아니라 단일 IP 발생기의 전제 누락. 그때의 준비표("대상 설정 차이")에 넣었다.

## 8. 이력

| 일자 | 내용 |
|---|---|
| 2026-10-15 | 최초 작성(G2-8, PR #272) — 1.1 계약 시나리오 3종 · 실행기 · 샌드박스 측정, 결함 2건 수정 후 재측정 |
| 2026-12-25 | 2.0 동결 문서로 다시 씀(PR-2.0-4c) — Keycloak 을 뺀 구성 · 시나리오 12 의 2.0 계약 · 결과 칸 비움. 1.1.2 의 측정은 §7 로 옮김 |
| 2026-12-25 | 2.0.0 의 샌드박스 측정(PR-2.0-4d) — §0 · §2.1 · §4 ~ §6 을 채움. 첫 실행은 주소당 한도에 걸려 무효, 한도를 올린 실행이 이 문서의 값. 200 tps 한도는 보조 실행(130 tps)으로 동작만 확인 |

## 9. 남은 것 (시험 환경에서)

- **기관 한도 200 tps 를 실제로 넘기는 확인** — 부하 발생기를 대상과 다른 호스트에 두고 11 번을 돈다(§5). 이 측정에서는 보지 못했다.
- 시험 환경(GS)에서 같은 실행기로 다시 재고 §0 · §4 옆에 그 값을 적는다 — 네트워크 RTT · TLS 가 있는 값이다. 발생기가 한 주소면 주소당 한도를 올린다(§2.1).
- `docker compose up` 으로 올린 설치본(컨테이너의 메모리 한도 안)에서의 값. 이 측정은 boot jar 를 직접 띄웠다.
- 이용자용 아이디 · 비밀번호 로그인(로그인마다 PBKDF2 31만 회)의 비용 — 시나리오가 없다.
- (선택) 장시간(soak) 측정 — 메모리 · 커넥션 풀 드리프트를 보려면 11 번 sustain 의 `duration` 을 늘려 본다.
