## k6 성능 측정 요약 — 2026-12-25-sandbox-limit130

```
label: 샌드박스 — 4 vCPU · 15 GiB, 한 호스트, loopback http (보조: 서비스 한도 130 tps)
date: 2026-12-25T08:31:04+00:00
k6: k6 v2.3.0 (commit/e088784614, go1.26.8, linux/amd64)
hub: http://localhost:8083 (build 2.0.0)
gate: (없음 — 시나리오 12 생략)
service: PERF_HO (DIRECT, limits.tps=130) / PERF_RP (OIDC_RP)
generator: Linux 6.18.44-fc-v5705 x86_64, 4 vCPU, 16087 MB
scenarios: 11
```

### 11 Handoff 발급·검증 API + 200 tps 한도

- 환경: 샌드박스 — 4 vCPU · 15 GiB, 한 호스트, loopback http (보조: 서비스 한도 130 tps) · 판정: **❌ FAIL (handoff_issue_rate_limited{phase:limit}: rate>0.28)**
- HTTP 요청 33,707 건 (164.4 req/s), 반복 16,713, 실패율 0.00%, 체크 99.94% (67,653/67,695), 전체 http_req_duration p95 1,586.2 ms

| 지표 | 값 | 문턱 |
|---|---|---|
| `handoff_issue_duration{phase:sustain}` | avg 53.6 · p95 **154.4** · p99 529.8 · max 1,451.0 ms | ✓ p(95)<2000 |
| `handoff_verify_duration{phase:sustain}` | avg 52.9 · p95 **135.1** · p99 389.4 · max 1,162.7 ms | ✓ p(95)<2000 |
| `handoff_issue_duration` | avg 275.0 · p95 **1,761.1** · p99 2,419.4 · max 4,006.0 ms |  |
| `handoff_verify_duration` | avg 201.8 · p95 **1,260.2** · p99 1,829.0 · max 3,262.1 ms |  |
| `handoff_issue_rate_limited{phase:sustain}` | 0.00% (0 / 11,966) | ✓ rate<0.001 |
| `handoff_issue_rate_limited{phase:limit}` | 22.47% (707 / 3,146) | ✗ rate>0.28 |
| `handoff_issue_rate_limited{phase:recovery}` | 0.00% (0 / 1,001) | ✓ rate<0.001 |
| `handoff_rate_limited_total` | 749 건 |  |
| `handoff_login_continue_duration` | avg 895.1 · p95 **1,996.1** · p99 2,523.2 · max 3,001.9 ms |  |
| `handoff_login_e2e_duration` | avg 1,337.8 · p95 **3,097.2** · p99 3,660.6 · max 4,537.3 ms |  |
| `handoff_login_entry_duration` | avg 442.6 · p95 **1,352.3** · p99 1,804.0 · max 2,193.6 ms |  |

종합: ❌ 문턱 미달 시나리오 있음
