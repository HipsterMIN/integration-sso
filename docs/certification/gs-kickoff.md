# GS 인증 착수 문서 — Idem

> 2.0 동결 문서(PR-2.0-4c, 2026-12-25 다시 씀). 시험 결과 · 측정값은 PR-2.0-4d 에서 채운다. 1.0 때(S9 PR-4, 2026-09-26) 쓴 착수 문서를 2.0 의 상태로 고쳤다. `docs/execution-plan.md` P3(GS) 의 착수 문서이고, 단계별 실행 순서·PR 분할은 [`../post-1.0-plan.md`](../post-1.0-plan.md). 갭 분석은 `cc-gs-gap-analysis.md` §5.

> **GS 신청은 보류 중이다**(2026-12-01 사용자 결정 — `execution-plan.md` §8 D12, `post-1.0-plan.md` §0.2, `CLAUDE.md` 의 "현재 방향"). 순서는 **2.0 동결 → GS** 다: 자체 발급 엔진 · 이용자용 아이디/비밀번호 인증 수단 · Keycloak 제거 → 개명 · 호환 제거 → 재시험(PR-2.0-4d) → 동결. 신청 시점은 정해지지 않았다(미정). 다시 열 때의 시험 대상은 그 시점의 동결 판(계획대로면 2.0)이다.

## 1. 목표와 범위

- **목표**: GS(Good Software) 인증 1등급 취득 → 조달청 종합쇼핑몰 등록. (CC 는 별도 프로젝트, `execution-plan.md` P4.)
- **시험 대상 제품**: Idem 1.2.0 (**신청 보류 중** — 이 줄은 저장소의 빌드 버전을 가리킬 뿐이다. 시험 대상은 2.0 동결 판이고 버전 숫자는 재시험·동결 PR(4d)에서 올린다). 2.0 은 1.2.0(Keycloak 을 쓰는 마지막 판) 위에서 Spring Boot 4 로 올리고, gate 를 표준 OIDC 의 발급 엔진으로 바꾸고(Spring Security authorization server), 이용자용 아이디/비밀번호 인증 수단(`LOCAL_PASSWORD`)을 더하고, Keycloak 을 뺐다(`wiki/adr/ADR-016-own-oidc-provider.md`). 제품 설명서 `docs/manuals/product-spec.md` 의 구성(Idem SSO · Idem IM · 관리 콘솔)을 시험한다. 에디션은 **core** 로 신청하고 kr 은 부가 모듈로 기술한다(벤더 SDK 라이선스가 시험원 환경에 들어갈 수 없으므로). KR 회원 포털은 2.0.0 의 설치본과 지원 범위에 없다.
- **시험 환경**: Docker Compose 단일 설치본(설치 매뉴얼 §3.1)을 기본으로, 오프라인 설치(§3.3)로 반입. Helm 은 문서로만. 2.0 은 새 설치만 지원한다 — 1.x 에서 올리는 길은 없다.

## 2. 제출물과 현재 상태

| 제출물 | 저장소 초안 | 상태 | 남은 일 |
|---|---|---|---|
| 제품 설명서 | `docs/manuals/product-spec.md` | 2.0 으로 다시 썼다(PR-2.0-4c) | 시험원 양식 변환, 스크린샷 |
| 설치 매뉴얼 | `docs/manuals/installation-manual.md` + `docs/install.md` + `docs/install-inputs.md` | 2.0 으로 다시 썼다. compose · Helm 은 CI 로 검증(설치본 스모크, 오프라인 번들 생성→복원, 백업→새 DB 복구, 운영 DB 복구 리허설, K8s 리허설) | 폐쇄망 반입·설치 실행·시간 기록, 시험 환경에서의 복구 리허설 1회 |
| 관리자 매뉴얼 | `docs/manuals/administrator-manual.md` + `docs/admin-auth.md` | 2.0 으로 다시 썼다(이용자 계정 · OIDC client 화면 포함) | 화면 캡처 재생성(`scripts/dev/console-screenshots.cjs`), 시험원 양식 변환 |
| 사용자 매뉴얼 | `docs/manuals/user-manual.md`(최종 이용자) + 기관용 `docs/sso-agency-integration-guide.md`·`sso-agency-developer-guide.md`·`idem-sdk-java-usage-guide.md`·`onboarding-guide.md` | 2.0 으로 다시 썼다(이용자 화면은 `login-front-screenshots.cjs` 로 재생성) | 시험원 양식 변환 |
| 시험 항목표 | `docs/manuals/test-items.md` | 2.0 으로 다시 썼다 — 초안 95항목(1.x 에서 이어 온 69 + 2.0 추가 26; 자동 93 — CI 84 + 로컬 IT 9, 수동 2). 실행 결과 열은 모두 `재시험 전(4d)` | 4d 에서 재시험하고 결과를 채운다; 수동 2(D-8 두 RP 의 실제 스택 로그아웃 프로브, G-6 폐쇄망 반입)·로컬 IT 9 를 시험 환경에서 1회 완주, 결함 밀도 산출 |
| 설치본 | `scripts/release/make-offline-bundle.sh` → 이미지 tar + 소스 tar + Helm 차트 + `MANIFEST.txt`·`SHA256SUMS` | 스크립트 + CI 검증(생성→삭제→복원→대조) | 2.0 동결 태그로 만들어 체크섬·크기 기록, 폐쇄망 반입 리허설(G-6) |
| 결함 관리·형상 | GitHub PR(`shipster→main`), 릴리스 태그, 브랜치 `release/1.0`(1.0.x 패치), `CHANGELOG.md`(제품)·SDK CHANGELOG, 형상 관리 대장 `configuration-management.md` | 있음. 태그는 사용자가 만든다(`CLAUDE.md`) | 2.0 동결 때 대장을 한 번에 다시 만든다 |
| 취약점 점검 | `docs/certification/vulnerability-review-2026-10.md`(1회차) · `vulnerability-review-2026-11.md`(2회차) | 2.0 개발 동안 갱신하지 않는다(`CLAUDE.md`) | 2.0 동결 때 이미지 · 의존성 점검을 다시 하고 점검 문서를 한 번에 다시 만든다; 월 1회 반복 |
| 성능 | k6 시나리오(`k6/scripts/10-handoff-login.js`·`11-handoff-issue-api.js`·`12-oidc-token.js`)·실행기 `scripts/perf/run-k6.sh`·보고서 `docs/manuals/performance-report.md`·CI 스모크 | 시나리오 · 실행기는 있다. 2.0 발급 엔진의 측정값은 아직 없다 | 재시험(4d)에서 1회 재고, 시험 환경에서 같은 실행기로 재측정해 보고서의 '시험 환경' 열을 채운다 |
| 호환성 | 지원 플랫폼 표(제품 설명서 §4) | 있음 | 브라우저·OS 조합 확인 기록 |
| OpenID 적합성 | `scripts/dev/oidc-conformance-probe.py`(CI 의 스모크 잡에서 PR 마다 돈다) | 프로브는 공식 적합성 시험을 대신하지 않는다 — 시험 모듈이 보내는 요청과 기대하는 답을 대조하는 회귀 검사다 | 공식 OpenID 적합성 시험은 2.0 동결 때 한다(`CLAUDE.md`) |

## 3. 일정

신청이 보류돼 있어 시작일 · 완료일은 **미정**이다. 아래는 1.0 때 적은 단계별 기간의 추정이고(8~16주), 재개하는 날부터 센다.

| 주 | 할 일 | 산출 |
|---|---|---|
| 1~2 | 시험원 선정(TTA SW시험인증연구소 / KTL), 신청 법인·중소기업 감면 확인, 시험 환경 방식(시험원 제공 서버 vs 신청기관 반입) 확정 | 신청서 초안, 견적 |
| 2~4 | 오프라인 설치본 제작·설치 리허설(§2), 백업·복구 리허설, 시험 항목표 1회 완주 → 결함 수정 | 설치본, 결함 목록, 결함 밀도 |
| 4~6 | 매뉴얼 양식 변환·스크린샷, 한국어 오류 메시지 검토, 제품 CHANGELOG | 제출 문서 세트 |
| 6~8 | 사전 검토(시험원 컨설팅), 보완 | 신청 접수 |
| 8~16 | 시험(기능·성능·보안성·사용성·호환성), 보완, 인증서 | GS 1등급, 조달 등록 신청 |

## 4. 결정이 필요한 것 (사용자)

신청이 보류돼 있어 재개할 때 정하면 된다.

| # | 결정 | 기본 제안 |
|---|---|---|
| 1 | GS 신청의 재개 시점 | 2.0 동결(재시험·성능 측정·공식 OpenID 적합성) 뒤 — 순서는 `post-1.0-plan.md` §0.2 |
| 2 | 신청 법인·담당자·예산(시험비·컨설팅) | — |
| 3 | 시험원 | TTA(공공 조달 실적) |
| 4 | 시험 환경 | 신청기관 반입 서버 1대(compose) — 시험원 제공 시 오프라인 설치본 |
| 5 | 대상 에디션 | core (kr 은 부가 모듈 기술) |

앞서 이 표에 있던 "관리 콘솔 추가 화면(할당 관리)" 는 1.1.1 에서, "API/오류 코드 동결 범위" 는 2.0 에서(오류 코드 접두를 모듈 이름으로 바꾸고 번호는 유지, 관리 API 의 기관 경로는 `/api/v1/admin/services/**`) 끝났다. SAML 은 2.1 이고 이 신청의 범위에 없다. `docs/status-report.md` §5(2026-12-08)의 나머지 항목은 개발 단계의 결정이며 GS 와 직접 닿는 것은 없다.

## 5. 해야 하는 작업 (GS 착수 전)

- 2.0 동결(`post-1.0-plan.md` §6 의 7단계): 시험 항목표 · 매뉴얼 · 증적 문서의 재작성(4c, 이 문서 포함) → 재시험 · 성능 측정 1회 · 버전 2.0.0(4d)
- 형상 관리 대장 · 월간 취약점 점검 문서를 2.0 동결 때 한 번에 다시 만든다
- 백업·복구·오프라인 설치 절차 리허설 결과를 시험 환경에서 확인해 매뉴얼에 반영

## 6. 완료 기준

GS 1등급 인증서 수령, 조달청 종합쇼핑몰 등록. 그 시점의 태그를 고정하고, 이후 보안 수정만 받는 릴리스 브랜치를 둔다.
