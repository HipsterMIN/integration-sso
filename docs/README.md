# integration-sso 문서 디렉토리 안내

> **개명 안내 (2026-09-04)**: 제품명 **OnePass → Idem**, 모듈 `q-sign/q-im/ido/…` → `idem-gate/idem-registry/idem-hub/…`. 본 디렉토리의 기존 문서는 작성 시점의 이름을 그대로 담고 있으며 경로 참조만 새 디렉터리로 갱신했다. 대응표와 미변경 항목: [`naming.md`](naming.md)

> **2026-12-25**: 2.0 동결 문서를 다시 썼다(PR-2.0-4c) — [`manuals/`](manuals/README.md)(설치 · 관리자 · 사용자 매뉴얼, 제품 설명서, 시험 항목표, 성능 보고서 양식) · [`certification/`](certification/gs-kickoff.md)(GS 착수 · 형상 관리 · 갭 분석) · 현황 점검 [`status-report.md`](status-report.md)(2026-12-08 의 중간 점검을 다시 맞췄다). **2.0.0 동결(PR-2.0-4d, 2026-12-25)**: 2.0.0 빌드로 재시험해 시험 항목표의 실행 결과 열을 채웠고(95항목 — 실패 0), 성능을 한 번 쟀고([`manuals/performance-report.md`](manuals/performance-report.md) · `k6/reports/2026-12-25-sandbox/`), 화면 캡처를 다시 찍었고, 취약점 점검 3회차([`certification/vulnerability-review-2026-12.md`](certification/vulnerability-review-2026-12.md))를 했다
> **최종 정리일**: 2026-05-22
> **변경 사항**: Sprint α-1/α-2/α-3 결과 반영, `analysis/sso-im-readiness/` 추가, 시점 산출물·구버전 23건을 `_archive/2026-05-22/`로 이동
> **상위 README**: 루트 [`README.md`](../README.md)

---

## 디렉토리 구조

```
docs/
├── README.md                       ← 이 파일 (전체 안내)
├── status-report.md                ← ★현황 점검 (2026-12-25 다시 맞춤) — 개발된 목록 · SSO/IM 기능별 상태 · 남은 일 · 결정이 필요한 것
├── project-overview.md             ← ★프로젝트 소개 (처음 접하는 분용, docx 배포본과 동일 내용)
├── local-dev-workflow.md           ← 로컬 개발 워크플로 (git 훅: pre-commit Spotless, pre-push 변경 모듈 테스트)
├── execution-plan.md               ← 실행 계획 (PR #221 마무리 → 범위 고정 → 보안 보완 → 암호모듈 → GS → CC)
├── post-1.0-plan.md                ← 1.0 이후 실행 플랜 (G0 결정 → G1 시험 준비 1.0.2 → G2 제출물 → G3 신청·시험 → 1.1 → 2.0)
├── generalization-plan.md          ← 범용화 리팩토링 플랜 v0.2 (결합 지점 8가지 · Tenant/Service 계층 목표 구조 · S1~S9 단계 · 기관 요구사항 수용 매트릭스)
│
├── certification/                  ← CC(국내용)·GS 인증 준비
│   └── cc-gs-gap-analysis.md       │   요구사항별 갭 분석·TOE 범위·로드맵 (초안 2026-09-08)
│
├── analysis/                       ← 운영 적합성 심층 분석 (★최신)
│   └── sso-im-readiness/           │   Phase 1-7 + Sprint α-1/α-2/α-3 결과
│
├── deployment/                     ← 운영 배포 가이드 (최신본)
│   └── README.md                   │   2026-05-21
│
├── features/                       ← 기능 단위 명세 (F-01~F-27)
│
├── internal/                       ← integration-sso 내부 개발 문서
│   ├── architecture/               │   설계·아키텍처·ADR
│   ├── dataflow/                   │   로그인/회원전환/Handoff 등 흐름도
│   ├── development/                │   개발 가이드·구현 계획·인수인계
│   └── spec/                       │   모듈별 기술 명세서
│
├── proposal/                       ← 경영진·외부 제출용 제안서
├── smep-handover/                  ← SMEP 팀 전달용 문서 패키지
│
└── _archive/                       ← 보관 (시점 산출물·구버전)
    └── 2026-05-22/                 │   2026-05-22 정리분 (23건)
```

---

## ★ 최신 작업 — `analysis/sso-im-readiness/`

옵션 1(점진 수정/안전) 로드맵의 현재 진행 상태입니다.

| 문서 | 내용 |
|---|---|
| `00_INDEX.md` | 전체 색인 + 변경 이력 |
| `01_architecture_recon.md` | 아키텍처 정찰 |
| `02_authentication_flow.md` | 인증 흐름 분석 |
| `03_identity_mapping.md` | 정체성 매핑 분석 |
| `04_handoff_flow.md` | Handoff 흐름 분석 |
| `05_privacy_kms_audit.md` | 개인정보·KMS 감사 |
| `06_e2e_scenarios.md` | E2E 시나리오 |
| `07_risk_matrix_roadmap.md` | 위험 매트릭스 + 로드맵 (α/β 진행 표기) |
| `08_sprint_alpha1_kms_safety.md` | Sprint α-1 (KMS 안전망 F5.1+F5.2) |
| `09_sprint_alpha2_handoff_integrity.md` | Sprint α-2 (Handoff 무결성 F4.1+F4.5+F4.2) |
| `10_sprint_alpha3_perimeter_hardening.md` | Sprint α-3 (경계 영역 F4.3+F4.4+F4.6) |

**Sprint 진행 상태**

| Sprint | 대상 결함 | 머지 PR | 상태 |
|---|---|---|---|
| α-1 | F5.1 + F5.2 (KMS 안전망) | #176 → #177 | ✅ main 머지 |
| α-2 | F4.1 + F4.5 + F4.2 (Handoff 무결성) | #177 (`aa18aa8`) | ✅ main 머지 |
| α-3 | F4.3 + F4.4 + F4.6 (경계 영역 보안 강화) | #178 (`946f235`) | ✅ main 머지 |
| 부수 | idem-support 모듈 뼈대 | #179 (`3d2b8b8`) | ✅ main 머지 |

---

## 운영 / 배포

| 파일 | 내용 |
|---|---|
| [`public-release-checklist.md`](public-release-checklist.md) | **공개 전 점검 (D0)** — Apache-2.0 전환에서 한 일, 자격증명 교체·히스토리 정리·고객 문서 결정 목록, 전환 직후 GitHub 설정 |
| [`install.md`](install.md) | **설치 가이드 — 단일 설치본 (D1-b)** — PostgreSQL·Redis·SSO·IM 을 compose 하나로(2.0: Keycloak 없음), Kafka 없음. 30분 설치·로그인 확인·Kafka 없이 도는 흐름 표 |
| [`oidc-issuer-design.md`](oidc-issuer-design.md) | **자체 발급 엔진 설계 (2.0, 2026-12-05)** — gate 가 OIDC Provider 가 된다(Spring Security authorization server), 로그인은 hub 로그인 프런트로 위임, 정책이 인가 코드 앞에, 토큰은 해시만 저장. 시제품 결과와 함정, ADR-016 미결 항목의 결정, 구현 PR 순서 |
| [`analysis/spring-boot-4-assessment.md`](analysis/spring-boot-4-assessment.md) | **Spring Boot 4 이행 영향 평가 (2026-10-13, 1.1.2 기준)** — 4.1.1 BOM 차이, 생태계 호환(Redisson 4.8·Resilience4j spring-boot4·springdoc 3·networknt 3·jjwt), 코드 영향(Jackson 3 154 파일·모듈화·테스트 슬라이스), 시험 컴파일 2회 기록, 단계 계획·공수, 2026-11 결정 사항 · **§8 1단계 실행 기록(2026-12-05, Spring Boot 4.2.0 — PR-2.0-1a)** · **§9 2단계 — Jackson 3(2.21.8 ↔ 3.1.8 실측 차이, 직렬화 계약 테스트, 준비 리팩터링, 전환 결과와 실스택 앞뒤 대조 — PR-2.0-1b-1~3)** |
| [`analysis/keycloak-26-assessment.md`](analysis/keycloak-26-assessment.md) | **Keycloak 26 올림 영향 평가 (2026-10-15, 1.1.3 기준)** — 26.8.1 샌드박스 시험(24 스키마 마이그레이션·새 설치·설치본 스모크 ①~⑧·k6 12·브로커 로그인 끝-끝), 설치본 계약 변경(hostname v2·proxy-headers·bootstrap admin·`KC_HTTP_HOST`·Helm 프로브 9000·업그레이드 창 세션 유실), Idem 코드 영향 없음, 시험이 드러낸 Keycloak 중계 로그인 경로 결함 5건, 단계 계획·2026-11 결정 사항(1.2 에서 올림). **추록 §8(2026-11-12, PR-1.2-2)**: 26.8.2 의 관리 API 강화 2건(scope·audience 401, protocol mapper 허용 목록 403)과 대응, 이미지 태그 패치 고정, 최종 계약 리허설(새 설치·업그레이드·롤백·D-19), `third-party-scan` 첫 결과, 설치 realm 관찰 |
| [`analysis/adversarial-review-1.0.md`](analysis/adversarial-review-1.0.md) | **1.0 적대적 점검 (3차, 2026-09-26)** — HIGH 10(관리 API 인증 우회·gate 프록시로 Keycloak 노출·relay 가 hub Flyway 이력 파괴·Helm Pod 기동 불가·콘솔 이미지 빌드 불가 …)·MED 17·LOW 20, 실기동 재현, 1.0.1 조치 계획 |
| [`analysis/adversarial-review-2.0.md`](analysis/adversarial-review-2.0.md) | **2.0 적대적 점검 (4차, 2026-12-11)** — 2.0 에서 새로 쓴 코드(발급 엔진 · 로그인 프런트 · 이용자 계정 · 설치본). HIGH 4(프록시 뒤 로그인 프런트의 form 제출 403 · 로그인 CSRF · 인가 요청 크기 무제한 · SCIM 자격증명 참조) · MED 14 · LOW 30 안팎, 실기동 재현, 수리 PR 아홉(fix-8 ~ fix-16) |
| [`manuals/README.md`](manuals/README.md) | **2.0.0 매뉴얼**(1.0 의 S9 PR-4 초안을 2.0 으로 다시 썼다 — PR-2.0-4c · 4d) — 설치 매뉴얼·관리자 매뉴얼·사용자 매뉴얼·제품 설명서·시험 항목표(95항목 — 1.x 에서 이어 온 69 + 2.0 추가 26; 2026-12-25 에 2.0.0 빌드로 재시험 — 실패 0)·성능 시험 보고서(2.0.0 의 샌드박스 측정 — 1.1.2 의 값은 "1.x 의 기록") — GS 제출물 |
| [`certification/gs-kickoff.md`](certification/gs-kickoff.md) | **GS 인증 착수 문서 (S9 PR-4)** — 범위·제출물 상태·일정·사용자 결정·1.0.x 과제 |
| [`certification/configuration-management.md`](certification/configuration-management.md) | **형상·결함 관리 (1.1.1 G2)** — 브랜치·버전·태그 규칙, 릴리스·PR 목록, CI 게이트, 결함 흐름과 1.0 이후 수리 목록, 결함 밀도 산식 |
| [`certification/vulnerability-review-2026-10.md`](certification/vulnerability-review-2026-10.md) | **의존성·이미지 취약점 점검 1회차 (2026-10, PR-G2-5)** — 1.1.1 이미지 10종 Trivy·OWASP·npm/yarn audit 결과, 조치(Spring Boot 3.5.16·BOM 덮어쓰기·nginx 1.30), 억제 3건의 근거와 가드, 잔여 위험, 월 1회 절차 |
| [`certification/vulnerability-review-2026-11.md`](certification/vulnerability-review-2026-11.md) | **의존성·이미지 취약점 점검 2회차 (2026-11, 2026-10-27 착수, PR-G2-22)** — 1.1.6 이미지 10종 0건·서드파티 변화, Java 최신판 조사(CVE 없음 → 유지), 콘솔 vite 7.3.7·KR 포털 dompurify 3.4.17/js-cookie 3.0.7·빌더 Node 22, CI 액션 Node 24 세대(별도 PR), Spring Boot 4·Keycloak 26 → 1.2 결정안 |
| [`certification/vulnerability-review-2026-12.md`](certification/vulnerability-review-2026-12.md) | **의존성·이미지 취약점 점검 3회차 (2026-12, 2.0 동결 — PR-2.0-4d)** — main 의 이미지 스캔: 앱 이미지 8종에 Tomcat 11.0.27 의 CVE-2026-118028(CRITICAL — 제품은 그 기능을 쓰지 않는다) → 11.0.30 · 관리 콘솔의 빌드 도구 vite 7.3.8 · 서드파티 이미지(잔여) · 결정이 필요한 것 셋(Spring Boot 4.2.1 · OWASP 수동 실행 · 스캔 게이트) |
| [`install-inputs.md`](install-inputs.md) | **설치 입력값 목록 (S9 PR-3)** — 비밀·설정 전부, 생성 규칙, 회전 영향, compose ↔ Helm 키 대응, 기관에 전달하는 값 |
| [`../infra/helm/idem/README.md`](../infra/helm/idem/README.md) | **Helm 차트 (S9 PR-3)** — 단일 설치본과 같은 계약을 K8s 로: 앱 4종·콘솔(2.0: Keycloak 없음, KR 회원 포털 없음), `global.edition` core/kr, 비밀 한 벌, pre-install 스키마 Job |
| [`onboarding-guide.md`](onboarding-guide.md) | **기관 온보딩 가이드 (S9 PR-3)** — 운영기관 관리자용: 프로파일 작성 → 검증(스키마·client·시뮬레이션) → 시험 → 승인(ACTIVE), 역할, 흔한 문제 |
| [`requirements-checklist.md`](requirements-checklist.md) | **기관 요구사항 수용 체크리스트 (S9 PR-3)** — 요구 → 프로파일 키 → 확인 방법, 설치본 쪽 수용, 아직 안 되는 것 |
| [`admin-auth.md`](admin-auth.md) | **관리자 인증·인가 (S7)** — 관리 API 뒤의 관리자 세션·2단계(TOTP)·역할 3종·테넌트 범위·잠금·비밀번호 정책·감사, 설정 키·API·인가 매트릭스·오류 코드 E-HUB-130~139 |
| [`audit-anomaly.md`](audit-anomaly.md) | **감사 로그 이상 탐지 — 관찰 모드 (1.1 PR-8)** — 아웃박스 이후 비동기 점수기·커서, 규칙 5개(창·기준선·점수), 플래그 검토 API·콘솔, 3개월 기준선 뒤 경보 승격 기준, 한계 |
| [`deployment/README.md`](deployment/README.md) | 운영 배포 가이드 (2026-05-21, **구판** — Kafka·MariaDB 시절. 현행은 `install.md` + Helm 차트 README) |
| [`OPERATION_INVENTORY.md`](OPERATION_INVENTORY.md) | 운영 관리 포인트 인벤토리 — 신규 운영자 온보딩 |
| [`RUNBOOK_SSO_METRICS.md`](RUNBOOK_SSO_METRICS.md) | SSO/IM 본질 메트릭 RUNBOOK (PR-B1-new 산출물) |
| [`SPRINT_B_PLAN.md`](SPRINT_B_PLAN.md) | Sprint B 축소 계획 (최소 메트릭 + 최소 알람) |
| [`phased-rollout-strategy.md`](phased-rollout-strategy.md) | 단계적 배포 전략 (Phase-Gate Rollout) |

---

## SDK / 유관기관 연동

| 파일 | 내용 |
|---|---|
| [`identity-provider-spi.md`](identity-provider-spi.md) | **본인인증 SPI** — `IdentityVerificationProvider` 계약, 표준 엔드포인트, Mock 플러그인 사용법, 새 제공자 작성 절차 |
| [`vendor-plugin-plan.md`](vendor-plugin-plan.md) | **벤더 독립화·플러그인 아키텍처 플랜** — NICE/OACX·AnyID 를 플러그인으로 분리하는 P0~P5 단계, SPI 계약 초안 |
| [`naming.md`](naming.md) | **Idem 개명 대응표** — 구명↔신명, 개명 단계, 아직 바꾸지 않은 런타임 식별자 목록 |
| [`generalization-plan.md`](generalization-plan.md) | **범용화 리팩토링 플랜 v0.4** — GS 우선·Keycloak 유지·IM 을 얇게·다이어트 먼저 결정, 제품 3개(SSO·IM·KR 에디션 `editions/`), D1→D2→S8-a→S8-b→S6→S7→S9 순서와 진행 기록(S1~S5·D1·D2·S8-a 완료) |
| [`execution-plan.md`](execution-plan.md) | **실행 계획 (확장판)** — 단계별 작업·완료 기준·병행 트랙·의사결정 대기·위험. 요약은 §0 |
| [`post-1.0-plan.md`](post-1.0-plan.md) | **1.0 이후 실행 플랜 (2026-09-27)** — G0 사용자 결정 10건 → G1 시험 준비(58 항목 완주·오프라인 설치·백업 복구·콘솔 3건·웹훅 비밀 API) → G2 제출물 → G3 GS 신청·시험 → 1.1(에이전트 결정·코어 로그인 프런트·SCIM 아웃바운드·남긴 것·AI 운영 보조) → 2.0 |
| [`certification/cc-gs-gap-analysis.md`](certification/cc-gs-gap-analysis.md) | **CC·GS 인증 갭 분석 (초안)** — 국가용 보안요구사항(SSO) 클래스별 현재 구현 대조, TOE 범위 제안, 보증 산출물·GS 품질 특성 갭, 로드맵·질의 목록 |
| [`idem-sdk-java-usage-guide.md`](idem-sdk-java-usage-guide.md) | **현행 SDK 사용 가이드 (메인)** — Quick Start, API 레퍼런스, HMAC 서명, 에러 처리, Spring Boot 연동 |
| [`sso-agency-developer-guide.md`](sso-agency-developer-guide.md) | 자체 SSO 보유 기관 — 개발자 레퍼런스 |
| [`sso-agency-integration-guide.md`](sso-agency-integration-guide.md) | 자체 SSO 보유 기관 — 담당자용 |
| [`../scripts/k8s/README.md`](../scripts/k8s/README.md) | **K8s 실배포 리허설 (1.1 PR-6)** — `rehearsal.sh`: kind/기존 클러스터에 Helm 차트 설치 → 스모크(TLS Ingress·관리 포트) → prod 전환 업그레이드 → 롤백 → 제거, CI `k8s-rehearsal` 잡 |
| [`../scripts/kr-member-import/README.md`](../scripts/kr-member-import/README.md) | **KR 회원 일회성 이관 도구 (S9 PR-3)** — 구 플랫폼 회원 CSV → idem-kr-registry 내부 API(멱등, 기업회원 전환, 매핑 CSV) |
| [`sso-agency-operations-guide.md`](sso-agency-operations-guide.md) | 자체 SSO 보유 기관 — 운영 가이드 |

---

## 인프라 / 통합

| 파일 | 내용 |
|---|---|
| [`_archive/2026-12-25/ext_api_proxy_guide.md`](_archive/2026-12-25/ext_api_proxy_guide.md) | (보관) `/api/ext/**` 프록시 가이드 — 그 프록시는 2.0 에서 없어졌다(회원 포털이 쓰던 것. 받는 쪽 API 도 저장소에 없었다) |
| [`kafka_easy_guide_for_developers.md`](kafka_easy_guide_for_developers.md) | Kafka 가이드 — 개발자용 |
| [`kafka_easy_guide_for_managers.md`](kafka_easy_guide_for_managers.md) | Kafka 가이드 — 관리자/사무관용 |

---

## `internal/` — 내부 개발 문서

> integration-sso 프로젝트 팀 내부 작업 문서. 외부 공유 전 검토 필요.

### `internal/architecture/` — 아키텍처 설계

| 파일 | 내용 |
|---|---|
| `oidc-brokering-design.md` | OnePass OIDC 브로커링 전체 설계서 |
| `qim-ido-integration-architecture.md` | Q-IM ↔ IdO 연동 아키텍처 설계서 |
| `agency-external-arch-supplement.md` | 유관기관 외부망 배치 설계 보완 (ARCH-SUPP-001) |
| `FEATURE_FLAGS.md` | IdO 기능 플래그 완전 가이드 |
| `EDA-2026-001-eda-architecture-proposal-analysis.md` | EDA 아키텍처 제안 분석 |
| `ADR-2026-004-internal-sso-integration-pattern.md` | ADR: 내부 SSO 통합 패턴 |
| `ADR-2026-005-outbox-scheduler-module.md` | ADR: Outbox Scheduler 모듈 |

### `internal/dataflow/` — 흐름도

| 파일 | 내용 |
|---|---|
| `01-login-flow.md` | 로그인 흐름 |
| `02-member-conversion-flow.md` | 회원 전환 흐름 |
| `03-member-update-withdraw-flow.md` | 회원 수정/탈퇴 흐름 |
| `04-handoff-flow.md` | Handoff 흐름 |
| `05-nice-oacx-auth-flow.md` | NICE/OACX 본인인증 흐름 |
| `06-auth-providers-flow.md` | 인증 공급자 흐름 |

각 문서는 `.docx` 동봉.

### `internal/development/` — 개발 가이드 (★ 최신본만 표기)

| 파일 | 내용 |
|---|---|
| **`guide-backend-ido-2026-05-12.md`** | **★현행** IdO 백엔드 가이드 v3.0.0 |
| **`guide-backend-qim-2026-05-12.md`** | **★현행** Q-IM 백엔드 가이드 v3.0.0 |
| **`guide-frontend-2026-05-12.md`** | **★현행** FE 가이드 v3.0.0 |
| **`guide-infra-2026-05-12.md`** | **★현행** 인프라/DevOps 가이드 v3.0.0 |
| `api-reference-2026-05-12.md` | 전체 API 레퍼런스 v3.0.0 |
| `api-auth-spec.md` | 본인인증 API 명세 |
| `qim-development-guide.md` | Q-IM 정본 개발 가이드 |
| `qim-sp-receiver-api-spec.md` | IdO Q-IM SP 수신 API 명세 |
| `local-dev-guide.md` | 로컬 개발 환경 구동 가이드 |
| `member-conversion-implementation-plan.md` | 회원 전환 구현 플랜 |
| `idem-be-integration-plan.md` | idem-hub 통합 플랜 |
| `sso-agency-integration-plan.md` | SSO 유관기관 통합 플랜 |
| `01~13-*.md` | 프로젝트 개요 / 아키텍처 / 모듈별 가이드 (시리즈) |
| `handoff-note.md` | integration-sso 인수인계 노트 |
| `README.md` | development 시리즈 색인 |

> 구버전(`guide-backend-ido.md` 등 v2.3.0)은 `_archive/2026-05-22/internal/development/`로 이동.

### `internal/spec/` — 기술 명세서

| 파일 | 내용 |
|---|---|
| `00-index.md` | 명세서 색인 |
| `01-system-overview.md` | 시스템 개요 |
| `02-architecture.md` | 전체 아키텍처 |
| `03a-module-platform-common.md` | platform-common 모듈 |
| `03b-module-qsign.md` | Q-Sign 모듈 |
| `03c-module-qim.md` | Q-IM 모듈 |
| `03d-module-ido.md` | IdO 모듈 |
| `03e-module-agency-stub.md` | agency-stub 모듈 |
| **`api-reference-2026-05-12.md`** | **★현행** 전체 API 레퍼런스 v3.0.0 |
| `05-database-schema.md` | DB 스키마 |
| `06-kafka-event-catalog.md` | Kafka 이벤트 카탈로그 |
| `07-security.md` | 보안 명세 |
| `08-infrastructure.md` | 인프라 명세 |
| `09-gap-and-roadmap.md` | 갭 분석 및 로드맵 |

> 구버전(`04-api-reference.md` v1.9.3)은 `_archive/2026-05-22/internal/spec/`로 이동.

### `internal/analysis/` (현재 비어있음)

기존 시점 분석 보고서는 모두 `_archive/2026-05-22/internal/analysis/`로 이동되었습니다.
**최신 분석은 [`docs/analysis/sso-im-readiness/`](analysis/sso-im-readiness/00_INDEX.md)** 를 참조하세요.

---

## `features/` — 기능 단위 명세 (F-01~F-27)

| 카테고리 | 파일 |
|---|---|
| 인증/감사 | F-01-auth-rate-limit · F-02-agency-rate-limit · F-03-audit-kafka · F-04-audit-db · F-05-auth-tracing |
| 분산 락/보안 | F-08-redisson-lock · F-10-security-headers · F-12-crypto-rotation |
| 보존/Outbox | F-11-retention · F-13-outbox-relay · F-14-webhook-relay |
| SP 감사 | F-18-sp-receiver-audit |
| ~~프로비저닝~~ (S4b 제거) | F-20-provisioning · F-21-provisioning-relay · F-22-provisioning-dry-run — 이력 참고용 |
| Gateway | F-23-gateway-inbound · F-24-gateway-outbound · F-25-gateway-idempotency |
| HMAC/키 | F-26-hmac-sig · F-27-agency-key-audit |

상세는 [`features/README.md`](features/README.md).

---

## `proposal/` — 제안서

| 문서 번호 | 파일명 | 형식 | 수신자 |
|---|---|---|---|
| PROP-2026-001 | `proposal-integration-sso-adoption` | MD + DOCX | 경영진 |
| PROP-2026-001-A | `proposal-executive-summary` | MD + DOCX | 최고 의사결정권자 |
| PROP-2026-001-B | `proposal-technical-adoption` | MD + DOCX | CTO / 기술 책임자 |
| — | `development-plan-2026-05-13.md` | MD | 개발팀 인계용 실행 플랜 |
| — | `technical-evidence-2026-05-13.md` | MD | 기술 현황 검토 보고서 |
| — | `onepass-architecture-proposal-2026-05-13.pptx` | PPTX | 아키텍처 제안 슬라이드 |

---

## `smep-handover/` — SMEP 팀 전달용

| 문서 ID | 파일명 | 형식 | 수신자 |
|---|---|---|---|
| MIG-2026-001 | `smep-migration-analysis` | MD + DOCX | BE 팀장 |
| MIG-2026-002 v2 | `smep-fullstack-migration-analysis` | MD + DOCX | FE+BE 팀장 |
| PRP-2026-001 v2 | `smep-migration-persuasion` | MD + DOCX | PM / 의사결정권자 |
| IMPL-2026-001 | `smep-migration-implementation-guide` | MD + DOCX | 통합플랫폼 개발자 |

전달 순서: MIG-2026-001 → MIG-2026-002 → PRP-2026-001 → IMPL-2026-001.

---

## `_archive/` — 보관 영역

`_archive/2026-05-22/`는 시점 산출물과 구버전 23건을 보존합니다. 상세 매니페스트는 [`_archive/2026-05-22/README.md`](_archive/2026-05-22/README.md).

복구가 필요할 때:
```bash
git mv docs/_archive/2026-05-22/<path> docs/<path>
```

---

## 문서 분류 기준

| 카테고리 | 위치 | 외부 공유 |
|---|---|---|
| 최신 분석 | `docs/analysis/sso-im-readiness/` | ❌ 검토 후 |
| 운영/배포 | `docs/deployment/`, `docs/OPERATION_INVENTORY.md`, `docs/RUNBOOK_SSO_METRICS.md` | ❌ 검토 후 |
| 외부 개발자용 SDK | `docs/idem-sdk-java-usage-guide.md`, `docs/sso-agency-*.md` (에이전트 문서는 별도 저장소 `idem-agent`) | ✅ 배포 가능 |
| 기능 명세 | `docs/features/` | ❌ 검토 후 |
| 내부 개발 문서 | `docs/internal/` | ❌ 검토 후 |
| SMEP 인계 | `docs/smep-handover/` | ✅ 직접 전달 |
| 의사결정용 제안서 | `docs/proposal/` | ✅ 배포 가능 |
| 보관/이력 | `docs/_archive/` | — |

---

## 변경 이력

| 날짜 | 변경 내용 |
|---|---|
| 2026-05-22 | **문서 정리 1차** — Sprint α-3 머지 완료 시점. 시점 산출물/구버전 23건을 `_archive/2026-05-22/`로 이동(`git mv` 이력 보존). `docs/analysis/sso-im-readiness/` 11건 신규 추가. 살아있는 문서의 링크 25건 갱신. |
| 2026-05-18 | onepass-be-release / onepass-release 심층 분석 보고서 작성 (PR #131) → 현재 archive |
| 2026-05-16 | `idem-sdk-java-usage-guide.md` 신규 (PR #130) |
| 2026-05-11 | 초기 디렉토리 구조화 — `internal/`, `smep-handover/`, `proposal/` 분류 체계 수립 |
