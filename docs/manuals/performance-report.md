# Idem 성능 시험 보고서 — 2.0 양식 (측정은 PR-2.0-4d)

> 2.0 동결 문서(PR-2.0-4c, 2026-12-25 다시 씀). **시험 결과 · 측정값은 PR-2.0-4d 에서 채운다** — 이 문서의 결과 칸은 모두 "2.0 측정 전(4d)" 이다.
> 측정 자산은 `k6/`(시나리오)·`scripts/perf/run-k6.sh`(실행기)·`scripts/perf/summarize-k6.py`(요약), 결과 원본은 `k6/reports/<일시>/`(요약 `summary.md`, k6 요약 JSON, 로그, `environment.txt`).
> **1.1.2 의 샌드박스 측정값은 2.0 의 결과가 아니다** — 그때는 Keycloak 이 토큰을 냈다. §7 에 "1.x 의 기록" 으로만 남긴다.

## 0. 요약

| 항목 | 기준(SLO) | 2.0 측정 |
|---|---|---|
| Handoff 브라우저 로그인 — 로그인+발급 서버 처리 p95 (`handoff_login_continue_duration`) | < 2,000 ms | 2.0 측정 전(4d) |
| Handoff 발급 API p95 @100 rps (`handoff_issue_duration{phase:sustain}`) | < 2,000 ms, sustain 구간 429 없음 | 2.0 측정 전(4d) |
| Handoff 검증 API p95 @100 rps (`handoff_verify_duration{phase:sustain}`) | < 2,000 ms | 2.0 측정 전(4d) |
| 기관 한도 200 tps — 300 rps 로 넘길 때 429 `E-AGENCY-306` 비율, 회복 뒤 0 | ≥ 17 %(기대 ≈ 33 %) / 0 | 2.0 측정 전(4d) |
| 표준 OIDC 토큰 교환 p95 (`oidc_token_duration` — gate 의 `/oauth2/token`, hub 재판정 포함) | < 2,000 ms | 2.0 측정 전(4d) |
| 공통: HTTP 실패율 / 체크 통과율 | < 1 % / > 99 % | 2.0 측정 전(4d) |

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

### 2.1 구성 (양식 — 4d 에서 채운다)

| 항목 | 2.0 측정(4d) |
|---|---|
| 대상 버전 | 2.0 측정 전(4d) — 빌드 버전은 4d 에서 `2.0.0` 으로 오른다 |
| 배포 형태 | compose(`infra/docker/compose.install.yml`) 또는 Helm(`infra/helm/idem`) — `docs/install.md` · `docs/manuals/installation-manual.md`. 컨테이너: postgres · redis · `idem-gate` · `idem-hub` · `idem-registry` · `idem-authz` (· `idem-console-admin`). **Keycloak 은 없다** |
| 호스트 | 4d 에서 적는다(호스트 수 · vCPU · 메모리 · OS). 앱 / DB / 발생기 분리를 권장한다 |
| PostgreSQL / Redis | 4d 에서 적는다(설치본의 이미지 태그: `compose.install.yml` 의 postgres · redis) |
| 네트워크 | 4d 에서 적는다(loopback · http 인지, https · 실 네트워크 RTT 인지) |
| 부하 발생기 | k6 v1.x(`k6 version`), 대상과 다른 호스트 권장 |
| 대상 설정 차이 | hub `IDEM_PLUGINS_MOCK_AUTH_ENABLED=true` + 기본 프로파일(`IDEM_SPRING_PROFILE=default`, 설치 검증과 같다 — `docs/install.md`) · gate 의 자체 발급 엔진(`IDEM_GATE_ISSUER_ENABLED=true`, 설치본 기본). 주소당 요청 한도(hub `IDEM_HUB_AUTH_RL_*` 기본 100/초 · 3,000/분, gate `IDEM_GATE_ISSUER_RL_*` 기본 100/초 · 3,000/분)는 **부하 발생기가 한 주소이면 닿는다**(로그인 프런트로 가는 요청이 분당 3,000건을 넘는다 — 4d 의 첫 측정에서 확인했다. 실행기의 머리말은 "닿지 않는다" 고 적고 있다 — 4d 에서 고친다). 한 주소에서 잴 때는 `IDEM_HUB_AUTH_RL_TPS` · `_PER_MIN` 과 `IDEM_GATE_ISSUER_RL_PER_SECOND` · `_PER_MINUTE` 를 올린다. 기관 한도 200 tps 는 그대로 둔다. 측정 뒤 되돌린다 |
| 시험 서비스 | `PERF_HO`(DIRECT, `callbackWhitelist` 1개, `limits` 없음 = 200 tps) · `PERF_RP`(OIDC_RP, `redirectUris` 1개 — client_id 는 서비스 코드) — 실행기가 만든다 |
| 시험 사용자 | 없다 — Mock 본인확인으로 VU 마다 다른 사람이 로그인한다 |

### 2.2 값을 읽는 조건

- 발생기와 앱이 같은 호스트이면 CPU 를 나눠 쓴 값이다 — 11 번 limit 구간(300 rps)에서 포화될 수 있다. **sustain 구간의 p95** 가 발급 서비스의 값이고 전 구간 합산 p95 는 포화 구간이 섞인 값이다(§4 의 표는 둘을 구분해 적는다).
- loopback · http 이면 네트워크 RTT · TLS 핸드셰이크가 없다.
- 본인확인은 Mock 제공자다 — 실 제공자(NICE 등)의 외부 응답 시간은 Idem 의 성능이 아니므로 측정에서 뺀다.

## 3. 절차

1. 설치본을 띄운다(`docs/install.md`, `docs/manuals/installation-manual.md`). 대상 쪽 준비는 `k6/README.md` §2 "시험 대상(설치본) 쪽 준비" 의 표 — hub 의 Mock 제공자 + 기본 프로파일, gate 의 발급 엔진 켜짐, (더 세게 걸 때만) 주소당 한도.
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

## 4. 결과 (2.0 측정 전(4d))

| 시나리오 | 요청 수 | 실패율 | 체크 | 지표 | p95 (ms) | p99 (ms) | 문턱 | 판정 |
|---|---|---|---|---|---|---|---|---|
| 10 Handoff 로그인 | 2.0 측정 전(4d) | | | `handoff_login_continue_duration` | | | < 2,000 | |
| 〃 | | | | `handoff_login_e2e_duration` | | | < 3,000 | |
| 〃 | | | | `handoff_verify_duration` | | | < 2,000 | |
| 11 발급 API | 2.0 측정 전(4d) | | | `handoff_issue_duration{phase:sustain}` | | | < 2,000 | |
| 〃 | | | | `handoff_verify_duration{phase:sustain}` | | | < 2,000 | |
| 11 한도 | | | | `handoff_issue_rate_limited{phase:limit}` (429 비율) | | | ≥ 17 % | |
| 〃 | | | | `handoff_issue_rate_limited{phase:sustain}` · `{phase:recovery}` | | | 0 | |
| 12 토큰 교환 | 2.0 측정 전(4d) | | | `oidc_token_duration` | | | < 2,000 | |
| 〃 | | | | `oidc_login_duration` | | | < 3,000 | |
| 〃 | | | | `oidc_e2e_duration` | | | < 5,000 | |
| 〃 | | | | `oidc_token_denied_total` | — | — | 0 | |

환경(호스트 · vCPU · 네트워크 · 버전)은 §2.1 에, 결과 디렉터리 경로는 여기에 적는다: `k6/reports/________/`.

## 5. 판정과 관찰

2.0 측정 전(4d). 4d 에서 §4 를 채운 뒤 아래 표를 채운다.

| 항목 | 기준 | 2.0 측정 | 판정 |
|---|---|---|---|
| Handoff p95 (로그인+발급 서버 처리 / 발급 API @100 rps) | < 2,000 ms | 2.0 측정 전(4d) | |
| 토큰 교환 p95 (hub 판정 포함) | < 2,000 ms | 2.0 측정 전(4d) | |
| 200 tps 한도 | 넘기면 429, 이내 · 회복은 0 | 2.0 측정 전(4d) | |
| 실패율 / 체크 | < 1 % / > 99 % | 2.0 측정 전(4d) | |

측정 중 찾은 결함이 있으면 §6 에 적는다(그때의 1.x 사례는 §7.2).

## 6. 측정 중 발견한 결함 (2.0)

2.0 측정 전(4d). 1.1.2 의 측정은 감사 유실 결함 2건을 드러냈다(§7.2) — 2.0 의 측정도 같은 자리를 본다(실행기 로그의 `감사 이력 저장 실패` · `outbox 적재 실패` 가 0 건인지).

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

## 9. 4d 에서 채울 것

- §0 요약 표 6행의 "2.0 측정" 칸
- §2.1 구성 표 — 대상 버전 · 호스트 · PostgreSQL / Redis 이미지 · 네트워크 · 부하 발생기 · 측정 때 실제로 바꾼 설정
- §4 결과 표 전부(요청 수 · 실패율 · 체크 · p95 · p99 · 판정)와 결과 디렉터리 경로(`k6/reports/<일시>/` 를 커밋)
- §5 판정 표 4행
- §6 측정 중 발견한 결함(없으면 "없음" 과 실행기 로그의 확인 결과)
- (선택) 장시간(soak) 측정 — 메모리 · 커넥션 풀 드리프트를 보려면 11 번 sustain 의 `duration` 을 늘려 본다
