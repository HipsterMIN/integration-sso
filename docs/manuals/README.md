# Idem 2.0 매뉴얼

> 2.0 동결 문서(PR-2.0-4c 에서 다시 썼고 PR-2.0-4d, 2026-12-25 에 재시험 · 화면 캡처 · 성능 측정의 결과를 채웠다). GS 인증(`docs/execution-plan.md` P3) 신청에 내는 문서 묶음이다(신청은 보류 중 — `docs/certification/gs-kickoff.md`). 각 문서는 코드와 `CHANGELOG.md` 를 읽고 쓴 것에 재시험 · 캡처 · 측정의 결과를 더한 것이고, 확인하지 못한 것은 "못 한 것"·"제한" 절에 남긴다. 재시험과 측정은 샌드박스 한 호스트의 boot jar 로 했고 `docker compose up` 으로 올린 것이 아니다(`installation-manual.md` §8). 태그 `v2.0.0` 은 아직 없다. 2.0 은 새 설치만 지원한다 — 1.x 에서 올리는 길은 없다.

| 문서 | 대상 | 내용 |
|---|---|---|
| [`installation-manual.md`](installation-manual.md) | 설치자·시험원 | 전제 → 입력값 → 설치(compose / Helm / 오프라인) → 검증 → 백업·복구 → 제거 |
| [`administrator-manual.md`](administrator-manual.md) | 운영기관 관리자 | 관리 콘솔 기능별(로그인·2단계, 서비스·프로파일, OIDC client, 이용자 계정, 시뮬레이션, 테넌트, 관리자, 감사) + 운영 작업(비밀 회전, 장애 대응) |
| [`product-spec.md`](product-spec.md) | 시험원·구매자 | 제품 설명서 — 기능 목록(F1 ~ F27), 구성, 에디션, 지원 플랫폼, 인터페이스, 보안 기능, 제한·알려진 것 |
| [`test-items.md`](test-items.md) | 시험원·QA | 시험 항목표 — 기능별 시험 절차·기대 결과·자동화 여부 + 실행 결과 열(2.0.0 재시험, 2026-12-25) |
| [`user-manual.md`](user-manual.md) | 최종 이용자 | 사용자 매뉴얼 — Idem 로그인 화면(아이디·비밀번호, 2단계, 동의)·로그아웃/세션·오류 화면 대처·개인정보 안내 |
| [`performance-report.md`](performance-report.md) | 시험원·QA | 성능 시험 보고서 — 측정 항목·시나리오·절차·시험 환경 결과 기입란 + 2026-12-25 샌드박스 측정값(시험 환경(GS)의 값이 아니다) |

최종 이용자용은 `user-manual.md` 가 맡고, 기관 쪽 문서는 기존 가이드가 맡는다: 기관 담당자 `docs/sso-agency-integration-guide.md`, 기관 개발자 `docs/sso-agency-developer-guide.md`·`docs/idem-sdk-java-usage-guide.md`, 운영기관 관리자 온보딩 `docs/onboarding-guide.md`. 설치의 정본은 `docs/install.md` · `docs/install-inputs.md` 다.
