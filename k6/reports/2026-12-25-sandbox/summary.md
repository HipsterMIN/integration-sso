## k6 성능 측정 요약 — 2026-12-25-sandbox

```
label: 샌드박스 — 4 vCPU · 15 GiB, 앱 · PostgreSQL · Redis · 발생기가 한 호스트, loopback http
date: 2026-12-25T08:20:39+00:00
k6: k6 v2.3.0 (commit/e088784614, go1.26.8, linux/amd64)
hub: http://localhost:8083 (build 2.0.0)
gate: http://localhost:8081
service: PERF_HO (DIRECT) / PERF_RP (OIDC_RP)
generator: Linux 6.18.44-fc-v5705 x86_64, 4 vCPU, 16087 MB
scenarios: 10 11 12
```

### 10 Handoff 브라우저 로그인 끝-끝 (MOCK)

- 환경: 샌드박스 — 4 vCPU · 15 GiB, 앱 · PostgreSQL · Redis · 발생기가 한 호스트, loopback http · 판정: **✅ PASS**
- HTTP 요청 16,023 건 (80.0 req/s), 반복 5,341, 실패율 0.00%, 체크 100.00% (42,728/42,728), 전체 http_req_duration p95 126.3 ms

| 지표 | 값 | 문턱 |
|---|---|---|
| `handoff_login_entry_duration` | avg 14.5 · p95 **35.5** · p99 56.2 · max 148.5 ms |  |
| `handoff_login_continue_duration` | avg 69.9 · p95 **153.2** · p99 227.9 · max 414.6 ms | ✓ p(95)<2000 |
| `handoff_login_e2e_duration` | avg 84.4 · p95 **184.4** · p99 270.1 · max 465.1 ms | ✓ p(95)<3000 |
| `handoff_verify_duration` | avg 54.6 · p95 **126.7** · p99 176.9 · max 272.6 ms | ✓ p(95)<2000 |

### 11 Handoff 발급·검증 API + 200 tps 한도

- 환경: 샌드박스 — 4 vCPU · 15 GiB, 앱 · PostgreSQL · Redis · 발생기가 한 호스트, loopback http · 판정: **❌ FAIL (handoff_issue_rate_limited{phase:limit}: rate>0.17)**
- HTTP 요청 33,662 건 (164.2 req/s), 반복 16,362, 실패율 0.00%, 체크 100.00% (68,262/68,262), 전체 http_req_duration p95 1,603.8 ms

| 지표 | 값 | 문턱 |
|---|---|---|
| `handoff_issue_duration{phase:sustain}` | avg 62.2 · p95 **207.1** · p99 397.0 · max 802.3 ms | ✓ p(95)<2000 |
| `handoff_verify_duration{phase:sustain}` | avg 62.2 · p95 **173.1** · p99 292.1 · max 613.4 ms | ✓ p(95)<2000 |
| `handoff_issue_duration` | avg 313.0 · p95 **1,830.4** · p99 2,457.7 · max 3,915.1 ms |  |
| `handoff_verify_duration` | avg 231.7 · p95 **1,357.9** · p99 1,871.5 · max 2,945.2 ms |  |
| `handoff_issue_rate_limited{phase:sustain}` | 0.00% (0 / 11,991) | ✓ rate<0.001 |
| `handoff_issue_rate_limited{phase:limit}` | 0.00% (0 / 2,769) | ✗ rate>0.17 |
| `handoff_issue_rate_limited{phase:recovery}` | 0.00% (0 / 1,001) | ✓ rate<0.001 |
| `handoff_login_continue_duration` | avg 967.7 · p95 **2,097.8** · p99 2,611.0 · max 2,913.3 ms |  |
| `handoff_login_e2e_duration` | avg 1,472.3 · p95 **3,058.1** · p99 3,564.5 · max 4,544.7 ms |  |
| `handoff_login_entry_duration` | avg 504.5 · p95 **1,384.6** · p99 1,615.3 · max 1,779.9 ms |  |

### 12 표준 OIDC 토큰 교환 (gate 발급 엔진 + hub 판정)

- 환경: 샌드박스 — 4 vCPU · 15 GiB, 앱 · PostgreSQL · Redis · 발생기가 한 호스트, loopback http · 판정: **✅ PASS**
- HTTP 요청 17,881 건 (89.2 req/s), 반복 1,788, 실패율 0.00%, 체크 100.00% (12,516/12,516), 전체 http_req_duration p95 55.1 ms

| 지표 | 값 | 문턱 |
|---|---|---|
| `oidc_authorize_duration` | avg 31.5 · p95 **54.4** · p99 74.0 · max 331.0 ms |  |
| `oidc_login_duration` | avg 63.7 · p95 **104.2** · p99 130.0 · max 231.8 ms | ✓ p(95)<3000 |
| `oidc_token_duration` | avg 52.9 · p95 **88.4** · p99 117.4 · max 366.7 ms | ✓ p(95)<2000 |
| `oidc_userinfo_duration` | avg 30.3 · p95 **50.8** · p99 64.9 · max 84.9 ms |  |
| `oidc_e2e_duration` | avg 182.3 · p95 **281.6** · p99 339.9 · max 1,005.0 ms | ✓ p(95)<5000 |
| `oidc_token_denied_total` | 0 건 | ✓ count<1 |

종합: ❌ 문턱 미달 시나리오 있음
