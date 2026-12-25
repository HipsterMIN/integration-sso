# Idem — CC(국내용)·GS 인증 갭 분석 (2.0 동결 판)

> 2.0 동결 문서(PR-2.0-4c, 2026-12-25 다시 씀). 시험 결과 · 측정값은 PR-2.0-4d(2026-12-25)에서 채웠다 — 재시험은 샌드박스 한 호스트의 실기동 스택에서 했다.
>
> **상태**: 2.0 판 · 초안 v0.1(2026-09-08)을 2.0 코드(main)에 맞춰 고쳤다. 작성 방식: 저장소 소스·설정·`CHANGELOG.md`·`docs/oidc-issuer-design.md`·`docs/admin-auth.md`·4차 적대적 점검(`docs/analysis/adversarial-review-2.0.md`)을 읽고 기술했다(추정은 ❔). **2.0 에서 코드로 다시 확인한 칸과 2026-09-08 의 기록을 그대로 옮긴 칸을 구분한다** — 후자는 "2.0 에서 다시 확인하지 않았다" 로 적었다. 이 문서의 칸은 코드와 문서를 읽고 쓴 것이다 — 2.0.0 의 재시험 · 측정 결과는 해당 칸(GS 의 품질 특성 · ATE)에만 옮겼고, 나머지 칸의 판정은 다시 확인하지 않았다.
>
> **판정 요약**: 1.0 때의 결정적 갭 가운데 **관리자 식별·인증, 보안감사의 검토·유실 방지, 내부 채널 서명, 서비스 접근통제는 채워졌다.** 2.0 에서는 외부 인증 서버(Keycloak)가 TOE 에서 빠지고 gate 가 표준 OIDC 의 발급 엔진이 되어, 이용자 인증·세션·토큰이 모두 TOE 안에 들어왔다 — 평가 대상은 넓어졌고 그 부분(자체 발급 엔진 · 이용자 아이디/비밀번호와 2단계 · 요청 한도 · 내부 서명 v2 · 세션 종료 통지)은 4차 적대적 점검을 한 번 지났다. **그래도 CC 평가 착수는 아직 이르다**: 검증필 암호모듈(KCMVP)이 없고, TLS 종단이 TOE 밖에 있으며(질의 필요), 보증 산출물(ST · 기능명세 · 설계 · 지침서 · 시험 증적)이 없다. GS 는 2.0 재시험(PR-2.0-4d, 2026-12-25 — 95항목 실패 0)을 마친 뒤라 신청할 수 있는 상태다(신청은 보류 중 — `docs/certification/gs-kickoff.md`).
>
> ⚠️ 본 문서의 요구사항 항목명은 CC Part 2/3 컴포넌트 명칭(FAU_GEN.1 등)으로 적었다. **국가용 보안요구사항 "통합인증(SSO)" 유형의 현행 판에서 실제로 선택된 컴포넌트·항목 번호는 IT보안인증사무국 배포 문서로 대조해 확정해야 한다** (§8 확인 목록).

---

## 0. 한눈에 보는 결론

| 구분 | 현재(2.0) | 결정적 갭 |
|---|---|---|
| 관리자 식별·인증 (FIA/FMT) | ✅ 서버 측 있음 | `/api/v1/admin/**`·`/actuator/**`·Handoff 취소가 관리자 세션(비밀번호 + TOTP 2단계) 뒤에 있고 역할 3종·테넌트 범위·잠금·비밀번호 정책이 서버에서 강제된다(`docs/admin-auth.md`, ADR-015). 관리 콘솔이 같은 API 위에서 로그인(2단계)·온보딩·감사·관리자 관리·이용자 계정 관리를 한다. 남은 것: 접근 배너·마지막 로그인 표시(2.0 에서 다시 확인하지 않았다) |
| 이용자 식별·인증 (FIA) | 🟡 2.0 에서 TOE 안으로 들어왔다 | 이용자 인증은 hub 의 인증 수단(아이디·비밀번호 + TOTP 2단계 `LOCAL_PASSWORD` · 본인확인 플러그인)이 하고 세션(`sid`)은 hub 가 하나 둔다. 잠금(5회/15분)·비밀번호 정책·세션 종료 시 토큰 폐기가 있다. 남은 것: 이용자가 스스로 비밀번호를 바꾸는 화면이 없다 · 외부 사업자 인증 수단 없음(2.1 후보) |
| 토큰 발급 (gate — 표준 OIDC) | 🟡 TOE 안(2.0) | Authorization Code + PKCE, 토큰은 해시로만 저장, 서명 키는 KMS 봉인·회전, refresh 회전·재사용 탐지, 세션이 끝나면 토큰도 끝난다. 적합성은 프로브(CI)로만 봤고 **공식 OpenID 적합성 시험은 아직 돌리지 않았다** |
| 보안감사 (FAU) | 🟡 | 감사 검토 API·콘솔, 저장 실패 시 WAL 폴백·유실 지표, gate 사건의 감사 전달이 있다. INSERT 전용의 DB 수준 강제 · 무결성 보호(해시체인) · 보존·보관 작업은 2.0 에서 다시 확인하지 않았다 |
| 암호지원 (FCS) | ❌ JCE/BouncyCastle 만 | KCMVP 검증필 모듈 없음. 코어의 암호 호출은 `CryptoProvider` SPI 한 곳(`JcaCryptoProvider`)을 지나 교체 지점은 하나다(gate 의 JWT 서명 포함) |
| 안전한 채널 (FTP) | ❌ 서비스 TLS 없음 | TLS 는 리버스 프록시/Ingress 가 끝낸다(TOE 밖 — §8 질의). gate ↔ hub 구간은 평문 HTTP 이고 서명(v2)으로 지킨다. DB 연결 TLS 는 선택(`DB_SSLMODE`) |
| TSF 보호 (FPT) | 🟡 부팅 가드 · 내부 서명 v2 | 필수 키 없으면 기동 거부, 내부 요청은 서명 없이는 401. 무결성 자체시험 · 안전한 갱신(이미지 서명)은 2.0 에서 다시 확인하지 않았다 |
| 보증 산출물 (ADV/AGD/ALC/ATE) | ❌ 대부분 없음 | ST · 기능명세(TSFI) · 설계 · 관리자 지침서 · 시험 계획/증적. 설치·사용자·관리자·제품 설명서 초안(`docs/manuals/`)과 CHANGELOG · 형상 관리 문서는 있다 |
| GS (ISO/IEC 25023) | 🟡 | 설치본·매뉴얼·시험 항목표가 있다. 2.0.0 빌드로 재시험했다(PR-2.0-4d, 2026-12-25 — 95항목, 실패 0). 성능은 샌드박스에서 한 번 쟀다. **시험 환경에서의 재측정 · 기관 한도 200 tps 를 넘기는 확인 · 폐쇄망 반입(G-6)이 남아 있다.** 신청 보류 |

규모 감각(2026-09 의 추정을 그대로 둔다 — 2.0 에서 다시 어림하지 않았다): 개발 보완 **3~5개월(2~3명)**, 산출물 작성 **2~3개월(1~2명, 컨설팅 병행)**, 평가 **6~12개월**. GS 는 **2~4개월** 로 병행 가능.

---

## 1. 인증 제도 전제

### 1.1 국내 CC 인증
- 인증기관: 국가정보원 IT보안인증사무국. 평가기관: KOSYAS·TTA·KTL·KTC·KSEL·KOIST 등 (착수 시 견적 비교).
- 평가 기준: **국가용 보안요구사항 — 통합인증(SSO) 제품 유형**. 국가·공공기관 SSO 도입 시 사실상 필수. ❔ 현행 판 번호·발행일, SSO 유형 존치 여부, 대체 제도(보안기능 확인서) 적용 가능성은 사무국에 확인.
- 암호 기능은 **KCMVP 검증필 암호모듈** 사용이 전제다. 자체 구현·JCE·BouncyCastle 은 인정되지 않는다.
- 인증서는 **법인(신청기관·개발기관)** 명의. 개발환경·형상관리·배포 절차가 평가 대상(ALC).
- 오픈소스 공개와 병행 가능하나, 평가받은 **배포판(버전·해시)** 을 별도 고정해야 한다.

### 1.2 GS 인증
- 기관: TTA 소프트웨어시험인증연구소, KTL. 기준: ISO/IEC 25023(품질 측정)·25051(RUSP) 기반 시험 — 8개 품질 특성 + 제품 설명서·사용자 문서.
- 1등급/2등급. 효과: 조달청 종합쇼핑몰 등록, 공공기관 우선구매 대상.
- 필요물: 설치 가능한 제품(설치 매뉴얼 기준으로 시험원이 직접 설치), 사용자 매뉴얼, 제품 설명서, 시험용 계정·데이터.

### 1.3 순서 제안
GS 를 먼저 받는다. 배포본·매뉴얼이 고정되고 그 산출물이 CC 의 AGD 와 겹치며, 조달 등록으로 매출 경로가 먼저 열린다. CC 는 §6 로드맵의 Phase 1~2 를 끝낸 뒤 평가 계약한다. 2.0 의 순서(`docs/post-1.0-plan.md` §0.2)는: 2.0 재시험 · 동결 → GS 신청 → SAML(2.1).

---

## 2. TOE 범위 (제안)

**2.0 의 구조**: 식별·인증·세션·토큰을 하는 것은 모두 Idem 안에 있다. 이용자 인증은 hub 의 인증 수단(`LOCAL_PASSWORD` · 본인확인 플러그인)이, 로그인 세션은 hub 가, 토큰 발급(인가 코드 · 토큰 · JWKS · 로그아웃)은 gate 가 한다. 1.x 에서 이 일을 하던 외부 인증 서버(Keycloak)는 2.0 에 없다.

| 구성요소 | 포함 | 근거·비고 |
|---|---|---|
| idem-hub (8083) | **TOE** | 로그인 프런트·이용자 인증 수단·로그인 세션·정책 판정·Handoff·SSO(CAST)·감사 발행의 중심 |
| idem-gate (8081) | **TOE** | 표준 OIDC 발급 엔진(인가·토큰·서명 키·로그아웃·Back-Channel Logout 송신), 요청 한도 |
| idem-registry (8082) | **TOE** | 회원·CI/DI 암호 저장·탈퇴 |
| idem-authz (8086) | **TOE** | 연합 역할, RLS 적용 감사 테이블 |
| idem-console-admin (SPA + nginx) | **TOE (관리 인터페이스)** | 관리자 인증·권한은 hub 의 서버 측이 한다(§3 FIA) |
| idem-relay (8090) | 지원 범위 밖 | Helm 에만 있고 compose 에 없다. Kafka 를 켠 구성은 2.0 에서 검증하지 않았다 |
| idem-sdk-java (에이전트는 분리된 저장소, 제품 밖) | ❔ | 기관 측 배포물. 경계 밖(운영환경) 으로 두되 인터페이스(HMAC 서명·CAST 공개키)는 TSFI 로 기술 |
| plugins/idem-plugin-nice-oacx, AnyID 브로커 | **TOE 밖** | 벤더 SDK 재배포 불가(`docs/open-source-readiness.md` B2). SPI(`docs/identity-provider-spi.md`) 를 경계로 두고 Mock 플러그인으로 시험 |
| KR 에디션(`editions/idem-kr-hub`·`idem-kr-registry`) | ❔ | 코어를 의존하는 확장. 평가 범위 포함 여부는 신청 주체와 협의. KR 회원 포털(`editions/idem-kr-portal`)은 2.0.0 의 지원 범위 밖 |
| 리버스 프록시/Ingress(TLS 종단), PostgreSQL, Redis, Vault | **운영환경** | ST 의 운영환경 보안목적(OE)으로 기술. 단, TOE↔운영환경 채널은 TOE 가 TLS 로 보호해야 하는지가 질의 대상(§3 FTP, §8) |
| 외부 인증 서버(Keycloak) | 없음 | 2.0 에서 제거(ADR-016). 1.x 의 OE 목록에 있던 것이다 |

플랫폼(코드 기준, `build.gradle.kts` · `gradle/libs.versions.toml` · `infra/docker/compose.install.yml`): JDK 21, Spring Boot 4.2.0, PostgreSQL 16, Redis 7.2, (Helm 한정·지원 범위 밖: Kafka, Vault Transit). 콘솔 빌드는 Node(npm) 다. 평가용으로는 **지원 플랫폼을 한 조합으로 고정**한다.

---

## 3. 보안기능 요구사항 갭

판정: ✅ 충족 · 🟡 부분(보완 필요) · ❌ 미충족 · ❔ 확인 필요. "현재" 열은 2.0 의 저장소 기준이다. "(2026-09-08 기록)" 으로 표시한 칸은 **2.0 에서 다시 확인하지 않았다**.

### 3.1 보안감사 (FAU)

| 항목 | 요구(요지) | 현재 | 판정 | 조치 |
|---|---|---|---|---|
| FAU_GEN.1 감사데이터 생성 | 기동/종료, 인증 성공·실패, 관리 행위, 정책 변경 등 감사대상 사건 기록 + 일시·주체·결과 | 감사 행은 hub 의 `audit_log` 로 모이고(분류·행위·행위자·기관·결과·상관관계 ID), **gate 의 사건(토큰 발급 · client 인증 실패 · 토큰 요청의 거절 · refresh 재사용 · 폐기 · Back-Channel 배달의 결과)도 hub 의 감사로 보낸다**. 이용자 로그인(`LOCAL_*`)·동의·관리 행위·AI 호출이 기록된다. 인가 코드를 냈다는 사건은 없다(토큰이 나갈 때 적는다). TOE 기동·종료·감사 기능 on/off 의 기록은 2.0 에서 다시 확인하지 않았다 | 🟡 | 감사대상 사건 목록을 ST 에 정의하고 누락 사건(기동·종료, 설정 변경, 감사 기능 on/off) 추가 |
| FAU_GEN.2 사용자 신원 연계 | 사건과 사용자 신원 연계 | actor_type/actor_id 있음. 관리자 행위는 인증된 관리자 사용자명, 인증·인가 사건은 `actor_type=ADMIN`, 이용자 사건은 이용자 ID | ✅ | — |
| FAU_SAR.1/.2/.3 감사 검토 | 권한 있는 관리자가 감사 기록을 읽고, 검색·정렬 가능 | 감사 검색 API(`/api/v1/admin/audit` — 기간·주체·사건·결과 필터)와 콘솔 화면이 있다. 감사 요약(AI 운영 보조)과 이상 탐지(관찰 모드)는 선택이다 | ✅ | 정렬·내보내기 요건은 ST 확정 뒤 대조 |
| FAU_STG.1 감사 저장소 보호 | 인가되지 않은 삭제·변조 방지, 변조 탐지 | API 에는 감사 수정·삭제가 없다(발행 표시 컬럼만 내부 갱신). DB 수준의 UPDATE/DELETE 권한 회수 · 해시체인 · 변조 검증 배치는 2.0 에서 다시 확인하지 않았다 (2026-09-08 기록: 미충족 — 주석뿐, `authz_grant_audit` 만 RLS) | ❔ | (1) DB 역할 분리 + RLS (2) 레코드 해시체인 또는 주기적 서명 (3) 변조 검증 배치 + 알림 — 현재 상태를 먼저 대조 |
| FAU_STG.3/.4 저장 실패·고갈 대응 | 감사 저장 실패 시 경고, 임계치 도달 시 경고·감사 가능한 행위만 허용 등 | DB 저장 실패 시 로컬 WAL 에 남겼다가 재삽입하고 유실하면 지표(`audit.lost.total`)가 오른다(1.1 의 WAL 폴백). gate 의 DB 에 닿지 않는 동안 난 gate 사건은 잃는다(§7.1 설계). 경보 규칙 · "감사 불가 시 서비스 거부" 모드 · 용량 임계치 모니터링은 2.0 에서 다시 확인하지 않았다 | 🟡 | 실패 지표 알림 · 설정 가능한 거부 모드 · 용량 임계치 |
| FAU_STG 보존·보관 | 보존 기간(관례 2년)·아카이브 | 2.0 에서 다시 확인하지 않았다 (2026-09-08 기록: "2년" 주석만, 보관·분할·삭제 배치 없음) | ❔ | 파티셔닝 + 월 단위 아카이브(서명된 export) + 보존 만료 삭제 배치, 관리자 지침서에 절차 기술 |
| FPT_STM.1 신뢰 시간 | 신뢰할 수 있는 타임스탬프 | DB `NOW()`/`Instant.now()`. NTP 요구·검증 없음. 내부 서명의 시각 창(±60초)이 시계에 의존한다(2.0 에서 다시 확인하지 않았다 — 서명 v2 도 시각을 묶는다) | 🟡 | 운영환경 가정(NTP)으로 ST 에 명시 + 기동 시 DB/앱 시각 편차 자체점검 |

### 3.2 암호지원 (FCS)

| 항목 | 요구(요지) | 현재 | 판정 | 조치 |
|---|---|---|---|---|
| FCS_COP.1 암호 연산 | 검증필 암호모듈의 알고리즘으로 암·복호화·해시·MAC·서명 | 코어(common·gate·registry·hub·authz)의 암호 호출은 `idem-common` 의 `CryptoProvider` SPI 를 지나고 JCE 직접 호출은 `JcaCryptoProvider` 한 곳이다(`CryptoBoundaryGuardTest` 로 강제). gate 의 JWT(RS256) 서명도 `CryptoProvider` 가 한다. 구현체는 JCE/BouncyCastle 이고 **KCMVP 검증필 모듈은 없다**. 국산 알고리즘은 AnyID KMS 용 ARIA(BouncyCastle) 뿐 | ❌ | **KCMVP 검증필 모듈 도입**이 최대 개발 항목 — SPI 가 있어 `JcaCryptoProvider` 교체로 끝난다. 모듈 후보·라이선스·JDK21 지원 확인(❔). RS256 과 KCMVP 검증 대상 알고리즘의 관계는 질의(ADR-016) |
| FCS_CKM.1/.2/.4 키 생성·분배·파기 | 검증필 모듈 난수로 키 생성, 안전한 분배, 사용 후 파기(제로화) | KMS 추상화(`KmsClient`: Local/NoOp/Vault/NHN/AnyID — `idem-common`)와 키 레지스트리가 있다: hub 의 Handoff 키(90일 회전), **gate 의 서명 키(`idem_gate.signing_key` — KMS 봉인, 예고→사용→물림 회전, 기본 사용 90일)**. 키 재료의 제로화는 2.0 에서 다시 확인하지 않았다 (2026-09-08 기록: `Arrays.fill`/`destroy` 0건) | 🟡 | 키 생성을 모듈 DRBG 로, 키 재료는 `byte[]`+명시적 제로화. Vault 경로를 평가 구성으로 고정(compose 는 로컬 마스터 키 고정, Vault 는 Helm) |
| FCS_RBG 난수 | 검증필 DRBG | JDK `SecureRandom` | ❌ | 모듈 DRBG 로 교체(SPI 경유) |
| 비밀번호·API 키·secret 저장 | 솔트+반복 해시 | 이용자 · 관리자 비밀번호: PBKDF2-HMAC-SHA256 31만 회 · 소금 16바이트 · 상수 시간 비교, 최근 N개 재사용 금지. 표준 OIDC client secret: 무작위 32바이트를 SHA-256 해시로만 보관(고엔트로피 값이라 느린 해시를 쓰지 않는다 — 설계 §6.5). 토큰(코드·액세스·refresh·ID)도 해시로만 저장한다. 기관 API 키의 저장(SHA-256 대 PBKDF2)과 내부 호출자 키는 2.0 에서 다시 확인하지 않았다 (2026-09-08 기록: 기관 API 키는 무염 SHA-256, 내부 호출자 키는 평문 비교) | 🟡 | 기관 API 키 저장 방식 대조 후 필요하면 PBKDF2(또는 모듈 KDF)로 통일, 내부 키는 KMS/Vault 참조로 |
| 키 회전 | 정책에 따른 회전·유예 | Handoff 키 90일 자동 회전, gate 서명 키 회전(다중 인스턴스에서의 회전은 돌려 보지 않았다), 웹훅 서명 비밀 회전 API(원문 1회 노출), client secret 회전(옛 secret 겹침 0~7일), CI 키 v1/v2 수동 | 🟡 | CI 키 회전 절차·재암호화 배치, 관리자 지침서에 기술 |

### 3.3 사용자 데이터 보호 (FDP)

| 항목 | 요구(요지) | 현재 | 판정 | 조치 |
|---|---|---|---|---|
| FDP_ACC/ACF SSO 접근통제 | 사용자→서비스(기관) 접근 정책, 최소 인증수준·허용 속성·유지보수 시간대 | 정책 판정(`PolicyEngine` — 최소 인증수준 · 점검시간 · 사용자 상태 · 할당 · 허용 인증 수단 · 사용자 정의 규칙)이 **인가 코드·토큰 앞에** 온다(거부된 요청에는 코드가 없다). 콜백 화이트리스트는 글자까지 대조하고, 표준 OIDC 의 `redirect_uri` 도 등록된 것과 글자까지 같아야 한다. refresh · userinfo · 코드 교환마다 hub 에 다시 묻는다. 연합 역할(idem-authz) | 🟡 | 정책 규칙을 ST 의 SFP 로 명문화 |
| FDP_RIP 잔여정보 보호 | 자원 해제 시 이전 정보 접근 불가 | 2.0 에서 다시 확인하지 않았다 (2026-09-08 기록: 제로화 없음, 평문 CI·키가 GC 에 맡겨짐) | ❔ | 민감 버퍼 `byte[]`/`char[]` 화 + 사용 후 제로화 유틸, 로그·예외 메시지에 평문 미포함 검증(2.0 에서 밖에서 온 글의 제어 문자 · 세션 쿠키 값의 로그 노출은 수리했다) |
| 저장 인증정보 보호 | 인증정보·개인정보 암호화 저장 | CI AES-256-GCM 컬럼 암호화, 이름·전화 마스킹, 토큰·secret 은 해시, gate 서명 개인키와 이용자 2단계 비밀은 봉인(AES-256-GCM, 쓰임새 이름이 다르면 서로 열리지 않는다). TDE 없음. 감사 로그의 `source_ip`·`user_agent` 원문 저장은 2.0 에서 다시 확인하지 않았다 | 🟡 | 암호화를 검증필 모듈로, 감사 로그 IP 마스킹 정책 적용 여부 결정 |
| 개인정보 파기 | 보존기간 경과 시 파기 | 2.0 에서 다시 확인하지 않았다 (2026-09-08 기록: `PersonalDataRetentionScheduler` 기본 비활성 + dry-run, 보존 365일 임시값) | ❔ | 법무 검토로 기간 확정, 평가 구성에서 활성화, 파기 감사 기록 |

### 3.4 식별 및 인증 (FIA)

| 항목 | 요구(요지) | 현재 | 판정 | 조치 |
|---|---|---|---|---|
| FIA_UID/UAU 관리자 식별·인증 | 관리자는 관리 행위 전 반드시 식별·인증 | **있음**. hub 가 자체 계정(`idem_hub.admin_user`)으로 비밀번호 + TOTP 2단계를 서버에서 강제한다(`docs/admin-auth.md`). `/api/v1/admin/**` · `/actuator/**` · Handoff 취소가 관리자 세션 뒤에 있다 | ✅ | — |
| FIA_UID/UAU 이용자 식별·인증 | 이용자는 서비스 접근 전 식별·인증 | **TOE 가 한다(2.0).** 인증 수단은 hub 의 `IdentityVerificationProvider` — 아이디·비밀번호 + TOTP(`LOCAL_PASSWORD`, 코어), 본인확인 플러그인(Mock · NICE OACX · Any-ID — TOE 밖). 인증 결과로 hub 가 로그인 세션을 하나 만들고 gate 가 그 세션에 묶인 토큰을 낸다. 외부 인증 서버는 없다 | 🟡 | 이용자가 스스로 비밀번호를 바꾸거나 2단계를 등록·해제하는 화면이 없다 — 관리자가 임시 비밀번호/초기화를 낸다. ST 에서 이용자 범주를 정의 |
| FIA_AFL 인증 실패 처리 | N회 실패 시 잠금, 관리자 해제 | 관리자 계정: 5회 → 15분. 이용자 계정(`LOCAL_PASSWORD`): 비밀번호와 2단계 코드의 실패를 합쳐 5회 → 15분, 시도는 검증보다 먼저 세어 동시 시도가 잠금을 비켜 가지 못한다, 관리자가 해제한다. 로그인 한 건의 비밀번호 제출은 열 번, 같은 주소의 실패 감사는 분당 60건까지. 1.x 의 gate 인증 서비스의 잠금 키 결함(`isLocked(providerCode, providerCode)`)은 2.0 에서 다시 확인하지 않았다 | 🟡 | gate 쪽 1.x 인증 서비스(밖에서 닿는 길이 없다 — 2.1 에서 정리)의 잠금 키 대조 |
| FIA_SOS 비밀 품질 | 비밀번호 길이·복잡도·이력·만료 | 관리자 · 이용자 모두: 길이 10자 이상 · 4종 중 3종 이상 · 사용자명 포함 불가 · 최근 3개 재사용 금지(설정 가능). **만료(주기적 변경)는 없다** — 임시 비밀번호만 기간(기본 168시간)이 있다 | 🟡 | 비밀번호 만료 요건이 선택된 컴포넌트에 있는지 §8 질의 |
| FIA_UAU.5 다중 인증 메커니즘 | 지원 인증 방식과 선택 규칙 | 아이디·비밀번호(+TOTP), NICE 휴대폰·CI-check, OACX 간편인증, Any-ID, 비OIDC 어댑터, Mock. 인증수준 `L1/L2/L3`(비밀번호만 L1 · TOTP 까지 L2). 서비스 프로파일이 허용 인증 수단과 최소 수준을 정한다. CAST 토큰의 `LOW/MEDIUM/HIGH` 와 L1~L3 의 매핑은 2.0 에서 다시 확인하지 않았다 (2026-09-08 기록: 두 어휘 혼재) | 🟡 | 인증수준 단일 어휘 정리, 방식별 수준 규칙 표를 ST·지침서에. 외부 사업자(OIDC·소셜) 인증은 2.0 에 없다 |
| FIA_UAU.6 재인증 | 민감 행위·수준 상승 시 재인증 | 표준 OIDC: `prompt=login` · `max_age` · `acr_values` 와 서비스의 최소 수준이 재인증을 강제한다(같은 사람이면 세션을 잇고 인증 시각만 새로 한다, 다른 사람이면 앞 세션을 끝낸다). 서비스의 절대 만료(`policy.session`)도 그 서비스에 대한 재인증을 요구한다. 동의 제출로 재인증을 건너뛰는 길은 막았다(fix-8). CAST 는 재인증을 생략한다(2.0 에서 다시 확인하지 않았다) | ✅ | CAST 의 재인증 규칙을 ST 에 명시 |
| FIA_UAU.7 인증 피드백 보호 | 실패 사유 비노출 | 이용자 로그인: 없는 이름 · 틀린 비밀번호 · 꺼진 계정이 같은 말·같은 시간(없는 이름에도 해시를 한 번 계산)으로 답한다. 서명 없는 내부 요청은 있는 경로와 없는 경로가 같은 401(본문 없음)이다. registry 의 내부 키 인터셉터("Missing"/"Invalid" 구분 응답)는 2.0 에서 다시 확인하지 않았다 | 🟡 | 응답 통일 대조 |
| 관리자 MFA | 관리자 2요소 | TOTP(RFC 6238), 같은 스텝의 코드는 한 번만, 첫 로그인에서 등록 강제(`idem.hub.admin.mfa.required=true` 기본, `prod`/`stage` 에서 false 면 기동 거부) | ✅ | FIDO2 는 없다 |

### 3.5 보안관리 (FMT)

| 항목 | 요구(요지) | 현재 | 판정 | 조치 |
|---|---|---|---|---|
| FMT_SMR 보안 역할 | 관리자 역할 정의·분리(정책관리자/감사관리자 등) | 서버 측 RBAC — `SYSTEM_ADMIN` · `POLICY_ADMIN` · `AUDITOR` + 테넌트 범위. 이용자 계정 관리는 전역 `SYSTEM_ADMIN` 만(읽기 포함) | ✅ | 역할별 API 인가 매트릭스를 지침서에 |
| FMT_MOF/MSA/MTD 보안기능·속성·데이터 관리 | 관리 행위는 인가된 역할만 | 기관 정책·키 회전·secret 발급·이용자 계정 변경이 관리자 세션 + 역할 + 테넌트 범위 뒤에 있고 감사된다. 기능 플래그(`FeatureFlags`)의 변경 경로는 2.0 에서 다시 확인하지 않았다 | 🟡 | 기능 플래그 대조 |
| FMT_MSA.3 안전한 기본값 | 보안 속성 기본값이 제한적 | 필수 비밀이 없으면 기동 거부(compose 의 필수 비밀 18개는 기본값이 없다), 공개 host 는 공개 경로만(Helm Ingress · compose 프록시 표), Mock 인증 기본 off, 시드 기관 없음, PKCE 기본 필수. 부팅 가드의 우회 플래그(`allow-empty-*` 등)의 prod 강제 차단은 2.0 에서 다시 확인하지 않았다 | 🟡 | 평가 구성(prod 프로파일)에서 우회 플래그를 강제 비활성·부팅 거부 대조 |

### 3.6 TSF 보호 (FPT)

| 항목 | 요구(요지) | 현재 | 판정 | 조치 |
|---|---|---|---|---|
| FPT_TST.1 자체시험 | 기동·주기·요청 시 TSF/암호모듈 무결성 시험 | 설정값 부팅 가드만(2.0 에서 다시 확인하지 않았다). 바이너리·설정 무결성 검증 없음 | 🟡 | 배포 JAR/설정 해시 매니페스트 + 기동 시 검증, 검증필 모듈 자체시험 호출 |
| FPT_ITT/ITC 내부 전송 보호 | TOE 구성요소 간 전송 보호 | gate ↔ hub 의 내부 호출은 **내부 서명 v2**(받는 쪽 · 메서드 · 경로 · 시각 · 1회용 값 · 본문의 해시를 묶는다, 두 방향이 서로 통하지 않는다, 같은 요청은 한 번만, 서명 없는 요청은 401)로 지킨다. **구간은 평문 HTTP 다** — 요청을 볼 수 있는 쪽은 다시 쓰지는 못해도 내용은 읽는다. 구성요소 간 TLS 는 없다 | 🟡 | 구성요소 간 TLS(가능하면 mTLS) |
| 안전한 갱신 | 갱신물 출처·무결성 검증 | 이미지 태그는 버전(`IDEM_VERSION`)이고 이미지 서명 검증은 2.0 에서 다시 확인하지 않았다 (2026-09-08 기록: Helm 이미지 `latest`, 서명 검증 없음). CI 가 이미지를 만들고 취약점 스캔(Trivy)을 돈다 | ❔ | 이미지 다이제스트 고정 + cosign 서명·검증, 릴리스 노트·해시 공표 |
| FPT_FLS 장애 시 안전 상태 | 장애 시 안전 유지 | 필수 의존(Redis · 서명 키 · registry · authz · hub)에 닿지 않으면 로그인을 내주지 않는다(`E-HUB-116` · `E-HUB-117` · `E-HUB-119`, 표준 OIDC 는 `temporarily_unavailable`/503). 이미 나간 토큰의 갱신은 인가 상태가 PostgreSQL 에 있어 Redis 가 내려가도 gate 쪽은 되지만 hub 의 재판정은 같은 Redis 라 오류로 끝난다(코드를 읽고 판단했다 — 실제로 내려 보지 않았다). Kafka 장애 시의 블로킹은 Kafka 구성이 지원 범위 밖이라 다시 보지 않았다. 다중 인스턴스에서의 1회성 보장(분산락)은 2.0 에서 다시 확인하지 않았다 | 🟡 | 평가 구성에서 분산 구성 고정, Redis 장애 시험 |

### 3.7 TOE 접근 (FTA)

| 항목 | 요구(요지) | 현재 | 판정 | 조치 |
|---|---|---|---|---|
| FTA_SSL 세션 잠금·종료 | 유휴·절대 시간 초과 시 종료 | 이용자 세션(hub): 유휴 30분·절대 8시간(설치본 기본, 설정 가능), 쿠키 HttpOnly/Secure/SameSite=Lax. 토큰은 세션이 끝나면 끝난다(refresh 마다 hub 가 세션을 본다). 관리자 세션: 유휴 15분·절대 480분(설정 가능) | ✅ | 값을 지침서에 |
| FTA_MCS 동시 세션 제한 | 사용자당 동시 세션 수 제한 | 서비스 프로파일의 `policy.session` 에 동시 세션 상한이 있으나 **그 서비스의 판정에만 쓴다**(넘으면 오래된 로그인이 그 서비스에서 밀려나고 Idem 세션은 끝나지 않는다 — fix-14). Idem 로그인 세션 자체의 동시 상한은 설치본 수준에서 두지 않는다. 관리자의 동시 세션 한도는 2.0 에서 다시 확인하지 않았다 | 🟡 | 사용자·관리자 동시 세션 한도 정책을 요건 대비 결정 |
| FTA_TSE 세션 설정 제한 | 시간·위치 등 조건부 접근 | 기관 점검시간대(`maintenance_windows`) 있음. 관리자 접속 IP 제한은 제품에 없다 — 프로파일의 IP 허용 목록은 2.0 에서 뺐고(선언만 있었다) 앞단(프록시·Ingress)에서 건다. 콘솔 host 는 관리자 망에만 공개하도록 설치 문서에 적었다 | 🟡 | 운영환경 가정으로 ST 에 명시 |
| FTA_TAB 접근 배너 | 접속 시 경고 배너 | 2.0 에서 다시 확인하지 않았다 (2026-09-08 기록: 없음) | ❔ | 콘솔 로그인 배너(설정 가능) |
| 세션 이력 | 마지막 접속 정보 표시 | 2.0 에서 다시 확인하지 않았다 (2026-09-08 기록: 없음) | ❔ | 관리자 마지막 로그인 일시·IP 표시 |

### 3.8 안전한 경로/채널 (FTP)

| 항목 | 요구(요지) | 현재 | 판정 | 조치 |
|---|---|---|---|---|
| FTP_TRP 관리자·이용자 안전한 경로 | 관리자·이용자 ↔ TOE TLS | 서비스(앱)는 TLS 를 끝내지 않는다 — TLS 는 리버스 프록시/Ingress 의 일이다. 공개 주소가 https 면 쿠키에 `Secure` 와 `__Host-` 를 붙이고 `IDEM_PUBLIC_URL_HUB` 의 출처를 기준으로 form 제출을 받는다 | ❌ | 서비스 `server.ssl.*` 로 TLS 1.2+ 직접 종단(암호 스위트를 검증필 모듈 기준으로 제한) 또는 프록시를 TOE 에 포함 — §8 질의 결과에 따른다 |
| FTP_ITC 외부 IT 개체와 안전한 채널 | DB·Redis·Kafka·기관 웹훅·Vault·RP | DB 연결은 `DB_SSLMODE`(compose 기본 `disable`, 바깥 DB 는 `require`/`verify-full` 로 켠다), Redis 는 평문(호스트로 열려 있지 않고 비밀번호 없음). 기관 프로비저닝 mTLS 의 폴백 동작은 2.0 에서 다시 확인하지 않았다 (2026-09-08 기록: 키스토어 없으면 일반 TLS 로 폴백). Back-Channel Logout · 웹훅·SCIM 의 송신은 목적지 주소를 검사한다(링크로컬 · 사설망 · 루프백 거절) | ❌ | 모든 외부 채널 TLS 강제, mTLS 폴백 제거(실패 시 기동 거부), 웹훅 HTTPS 만 허용 대조 |

---

## 4. 보증 요구사항 갭 (ADV·AGD·ALC·ATE·AVA)

| 클래스 | 요구 산출물 | 현재 | 판정 | 조치 |
|---|---|---|---|---|
| ASE 보안목표명세서(ST) | TOE 개요·위협·보안목적·SFR·TSS | 없음 | ❌ | §2 범위로 ST 작성(컨설팅 병행 권장) |
| ADV_FSP 기능명세 | TSFI 별 목적·파라미터·오류 | 모듈·API 명세는 있으나 TSFI 관점 아님. 2.0 의 표준 OIDC 엔드포인트(`docs/oidc-issuer-design.md` §6.8 의 표)·로그인 프런트·내부 API(`docs/oidc-issuer-design.md` §4)는 설계 문서에 있다. `docs/internal/spec/` 의 명세는 2.0 에서 다시 확인하지 않았다 | 🟡 | 기존 API 명세를 TSFI 표로 재구성(`PlatformErrorCode` 기준 오류 목록) |
| ADV_TDS 설계 | 서브시스템·모듈 설계 | `wiki/adr/`(ADR-016 자체 발급 엔진 포함), `docs/oidc-issuer-design.md`, `docs/internal/architecture/*`(2.0 에서 다시 확인하지 않았다) | 🟡 | TOE 경계 기준으로 재정리, 비-TOE 구성요소 분리 |
| AGD_PRE 준비 절차 | 안전한 설치·초기 설정 | 설치 가이드 `docs/install.md`(운영 전환 체크리스트 §7), 설치 입력값 `docs/install-inputs.md`, 설치 매뉴얼 `docs/manuals/installation-manual.md`, Helm 차트 README | 🟡 | "평가 구성" 을 단일 설치 절차로 고정(우회 플래그 off, TLS, KMS, 관리자 초기 계정) |
| AGD_OPE 운영 지침 | 관리자·사용자 지침(보안기능별) | 관리자 매뉴얼(`docs/manuals/administrator-manual.md`)·사용자 매뉴얼(`docs/manuals/user-manual.md`)·`docs/admin-auth.md`·`docs/sso-im-operations-manual.md` 가 있다. 감사 검토·키 관리·계정 관리·자체시험을 보안기능별로 묶은 지침서 형식은 아직 아니다 | 🟡 | 보안기능별 지침서로 재구성 |
| ALC_CMC/CMS 형상관리 | 형상 항목·버전·변경 통제 | Git + PR(`shipster→main`), Spotless · pre-commit/pre-push 훅, 제품 `CHANGELOG.md`, 버전 태그, `docs/certification/configuration-management.md`(2.0 동결 때 다시 만든다) | 🟡 | 형상항목 목록(소스·문서·빌드 스크립트·컨테이너)을 2.0.0 기준으로 다시 |
| ALC_DEL 배포 | 배포 무결성 | 이미지 서명 없음(2.0 에서 다시 확인하지 않았다) | ❔ | 서명·해시 공표 절차 |
| ALC_DVS 개발보안 | 개발환경 접근통제 | 2.0 에서 다시 확인하지 않았다 (2026-09-08 기록: 자체 호스팅 러너, 개인 환경) | ❔ | 개발환경 보안 절차 문서(접근·백업·비밀관리) |
| ALC_FLR 결함 교정 | 결함 접수·수정·배포 절차 | 2.0 에서 다시 확인하지 않았다 (2026-09-08 기록: 없음 — 이슈 트래커 관행만) | ❔ | 결함 교정 절차서 + 보안 취약점 공지 채널 |
| ATE_FUN/COV/DPT 시험 | 기능 시험 계획·결과·커버리지 | 단위·통합 테스트 2,512건(2.0.0 의 코드, 2026-12-25, `docs/status-report.md` §6 — 통합은 Testcontainers 로 로컬 push 전에 돈다), CI 는 PR 게이트(빌드·단위·k6·설치본 스모크)를 돈다. 시험 항목표(`docs/manuals/test-items.md`)의 2.0 실행 결과는 PR-2.0-4d 에서 채웠다. TSFI↔테스트 매핑·커버리지 리포트는 없다 | 🟡 | 시험 계획서(TSFI↔테스트 매핑), 커버리지 리포트 산출·보관, 통합 테스트 CI 게이트 승격 |
| AVA_VAN 취약성 분석 | 취약점 진단·모의해킹 대응 | 의존성·이미지 취약점 점검(Trivy, 월간 점검 문서 `docs/certification/vulnerability-review-*.md`)과 **적대적 점검**(1.0 의 3차 `docs/analysis/adversarial-review-1.0.md`, 2.0 의 4차 `docs/analysis/adversarial-review-2.0.md`(수리 뒤 실기동 재확인 16건 모두 막혀 있다) — HIGH 4 · MED 14 · LOW 30 안팎을 찾아 수리 PR fix-8 ~ fix-16 으로 고쳤다). 의존성 점검 3회차(`vulnerability-review-2026-12.md`)에서 Tomcat 11.0.30 · 관리 콘솔 `vite` 7.3.8 로 올렸다. SAST · 외부 모의해킹은 없다 | 🟡 | SAST(Semgrep/SpotBugs) 도입, 외부 모의해킹 1회, 조치 이력 |
| 라이선스·법무 | 제3자 컴포넌트 목록·라이선스 | `LICENSE`(Apache-2.0) · `THIRD-PARTY-NOTICES.md` 가 있다. SBOM(CycloneDX)은 2.0 에서 다시 확인하지 않았다 | 🟡 | SBOM 생성 |

---

## 5. GS 인증 갭 (ISO/IEC 25023 기준)

| 품질 특성 | 시험 관점 | 현재 | 판정 | 조치 |
|---|---|---|---|---|
| 기능 적합성 | 제품 설명서의 기능이 매뉴얼대로 동작 | 제품 설명서(`docs/manuals/product-spec.md`)·사용자·관리자·설치 매뉴얼·시험 항목표가 2.0 기준으로 다시 쓰였다(PR-2.0-4c). 2.0.0 빌드의 재시험(PR-2.0-4d, 2026-12-25)에서 95항목 가운데 실패가 없었다. 수동 부분 가운데 하지 않은 것은 시험 항목표에 "미실행" 으로 적혀 있다 | 🟡 | 미실행 수동 부분, 시험 환경에서의 재시험 |
| 성능 효율성 | 응답시간·자원 | k6 시나리오는 있고 2.0 의 발급 엔진용으로 다시 썼다(토큰 교환 시나리오). 2.0.0 의 측정값이 있다(PR-2.0-4d, 2026-12-25, `docs/manuals/performance-report.md`) — 샌드박스 한 호스트에서 앱 · DB · Redis · 부하 발생기를 함께 돌린 조건부의 값이다(Handoff 로그인 서버 처리 p95 153 ms · 발급 API 207 ms · 검증 API 173 ms · 표준 OIDC 토큰 교환 88 ms, 모두 기준 2,000 ms 미만, 실패율 0 %). **기관 한도 200 tps 를 넘기는 확인은 이 호스트에서 하지 못했다.** 시험 환경의 값이 아니다 | 🟡 | 시험 환경에서 같은 실행기로 재측정, 200 tps 를 넘기는 확인(발생기를 분리한 환경) |
| 호환성 | 지원 OS·DB·브라우저 | `docs/manuals/product-spec.md` §4 에 지원 조합(Linux x86-64 컨테이너 · Java 21 · Spring Boot 4.2.0 · PostgreSQL 16 · Redis 7.2)을 적었다. 브라우저 조합의 시험은 2.0 에서 하지 않았다 | 🟡 | 지원 조합 표 확정·시험 |
| 사용성 | 매뉴얼 일치·오류 메시지·접근성 | 로그인 화면은 한국어의 스크립트 없는 HTML 이다. 로그인 프런트의 일반 요청 오류 코드 `E-HUB-400` 은 `PlatformErrorCode` 의 표가 아니라 공통 오류 처리기의 일반 코드다(`E-HUB-404` · `405` · `415` 와 같은 자리) — 사용자 매뉴얼의 오류 표에는 적혀 있다. 화면 캡처는 PR-2.0-4d 에서 2.0.0 빌드로 다시 찍었다(관리 콘솔 20장 · 로그인 프런트 13장) | 🟡 | 오류 코드 정리, 한국어 오류 메시지 정비 |
| 신뢰성 | 결함 밀도, 장애 회복 | 4차 점검이 찾은 결함을 수리했다. 2.0.0 재시험의 결함 밀도는 0(95항목 · 실패 0, `docs/certification/configuration-management.md` §3.3)이다. 백업·복구 스크립트와 절차가 있다(`scripts/ops/backup.sh` · `restore.sh`) | 🟡 | GS 시험원의 시험에서 결함 밀도 산출 |
| 보안성 | 인증·권한·감사·암호 | §3 참조 | 🟡 | 최소: TLS 종단 요건 확정, 암호 모듈(KCMVP) 요건 확정 |
| 유지보수성 | 로그·설정·모듈성 | Actuator, Prometheus(네 앱 모두), 구조화 로그, 설치 입력값 표 | ✅ | — |
| 이식성 | 설치·제거 용이성 | compose 단일 설치본(7개 컨테이너)과 Helm 차트, 설치 매뉴얼(전제·절차·검증·제거), 오프라인 설치본(이미지 tar). 설치본 스모크(core)는 샌드박스의 boot jar 구성으로 118건 통과했다(PR-2.0-4d, 2026-12-25). 사람이 `docker compose up` 으로 설치 매뉴얼 §3.1 부터 따라 한 것과 폐쇄망 반입(G-6)은 하지 못했다 | 🟡 | 컨테이너 일곱을 올려 따라 하기, 폐쇄망 반입 |

---

## 6. 로드맵

| 단계 | 기간(안) | 내용 | 산출물 |
|---|---|---|---|
| **Phase 0 — 범위·명명 고정** | 완료(2.0) | 명명(`E-HUB-…` 접두 · `/api/v1/admin/services/**`) · Keycloak 제거 · 호환 계층 제거가 끝났다. 남은 것: TOE 경계(§2) 확정, 지원 플랫폼 1조합 고정, 인증수준 어휘 통일, 법인·신청 주체·예산 결정, 사무국 사전 질의(§8) | TOE 범위서, 질의 회신 |
| **Phase 1 — 보안기능 보완 A (차단 해소)** | 2~3개월 | 관리자 I&A · 서버 RBAC · 관리 행위 감사는 끝났다. 남은 것: 감사 무결성(해시체인·DB 권한 분리)·보존, 서비스·DB·내부 채널 TLS(§3.8), 우회 플래그 prod 강제 차단 대조 | 코드 + 통합 테스트 |
| **Phase 2 — 검증필 암호모듈** | 2~3개월(Phase 1 와 병행) | `CryptoProvider` SPI 는 있다. KCMVP 모듈 도입·교체(AES-GCM/HMAC/SHA-256/PBKDF2/DRBG/서명 — RS256 의 관계는 질의), 키 제로화, 키 회전 절차 | 코드 + 암호 인벤토리 갱신 |
| **Phase 3 — GS 인증** | 2~4개월 | 설치·사용자·관리자 매뉴얼·제품 설명서(2.0 판), 오프라인 설치본은 있다. 2.0 재시험 · 성능 측정 1회 · 결함 밀도(0)는 PR-2.0-4d 에서 했다. 남은 것: 시험 환경에서의 성능 재측정, 폐쇄망 반입, 시험 신청(보류 중) | GS 인증서, 조달 등록 |
| **Phase 4 — CC 산출물·평가** | 산출물 2~3개월 + 평가 6~12개월 | ST, 기능명세(TSFI), 설계, 지침서, 형상·배포·결함교정 절차, 시험 계획·결과·커버리지, 취약성 분석(SAST·모의해킹), 평가 계약, 결함 교정 라운드 | CC 인증서 |

착수 전 결정 사항: 신청 법인, 예산(평가·컨설팅·검증필 모듈 라이선스·모의해킹), GS 선행 여부, TLS 종단을 TOE 로 볼지(§8.3).

---

## 7. 코드에서 바로 착수 가능한 작업 (우선순위순)

1. ~~**관리자 인증·인가 뼈대**~~ ✅ 끝(S7).
2. **감사 무결성**: `audit_log` 해시체인 + DB 권한 분리(§3.1 FAU_STG.1 — 현재 상태 대조가 먼저). 유실 방지(WAL 폴백)와 관리 행위 감사는 있다.
3. ~~**감사 검토 API/UI**~~ ✅ 끝(S7).
4. ~~**암호 SPI**~~ ✅ 끝(`CryptoProvider`) — 검증필 모듈을 어댑터로 끼운다.
5. **prod 안전 기본값**: 부팅 가드 우회 플래그(`allow-empty-*`·`allow-in-prod`·`security-headers.enabled=false`·`rate-limit.enabled=false`·`audit.db-save-enabled=false`)의 prod 강제 차단 대조, 기관 API 키 해시 방식 대조.
6. **TLS**: 각 서비스 `server.ssl.*` + DB/Redis TLS 옵션, mTLS 폴백 제거(§8.3 의 결과에 따라). gate ↔ hub 구간의 TLS.
7. **품질 증적**: 통합 테스트 CI 게이트 승격, 커버리지 리포트 보관, SAST 도입, SBOM.
8. **2.1**: SAML · 외부 OIDC·소셜 인증 수단 · 회원 셀프서비스 · 이용자의 비밀번호 변경 화면 · 한 서비스·한 세션만 끝내는 통지.

---

## 8. 확인 필요 사항 (사무국·평가기관·컨설팅 질의)

1. 국가용 보안요구사항 "통합인증(SSO)" 유형의 현행 판과 선택 컴포넌트 목록, 보증 수준.
2. 클라우드·컨테이너(Kubernetes) 배포 형태의 TOE 인정 범위와 운영환경 가정 작성 관례.
3. TLS 종단을 리버스 프록시(운영환경)에 두는 구성의 허용 여부 vs TOE 자체 TLS 필수 여부.
4. KCMVP 모듈 후보(JDK 21·Spring Boot 4 지원, 컨테이너 배포 시 모듈 무결성 검증 방식, 라이선스 비용)와 gate 의 JWT 서명 알고리즘(RS256)이 검증 대상 알고리즘에 드는지(ADR-016).
5. 이용자 인증·세션·토큰 발급을 TOE 가 직접 하는 구조(2.0)에서 이용자 범주(최종 이용자 · 관리자)와 인증 수단(아이디·비밀번호 + TOTP, 본인확인 플러그인)이 어느 컴포넌트로 평가되는지.
6. 오픈소스 공개판과 평가판의 동일성 관리(버전·해시) 요건.
7. 평가 비용·기간 견적(평가기관 2곳 이상), 컨설팅 범위.
8. GS: 시험 신청 시 제출 문서 양식, 온프레미스 설치 시험 환경(시험원 제공 vs 신청기관 제공), 중소기업 감면.

---

## 부록 A — 암호 인벤토리 (2.0)

> **2026-09-21 갱신 · 2.0 의 변경 반영**: 코어(common·gate·registry·hub·authz)의 아래 항목은 전부 `idem-common` `CryptoProvider` SPI 를 경유하며 JCE 직접 호출은 `crypto/jca/JcaCryptoProvider` 한 곳뿐이다(`CryptoBoundaryGuardTest` 로 강제). 검증필 모듈 도입은 이 구현체 교체로 끝난다. SDK(`HmacSigner`)·플러그인(`NiceCryptoUtil`, AnyID)은 SPI 밖이다. 이 표는 2.0 에서 Keycloak · PKCE 서비스 행을 바꿨고 나머지 행의 경로는 파일이 있는지만 확인했다.

| 용도 | 알고리즘 | 위치 |
|---|---|---|
| Handoff 티켓 암호화 | AES-256-GCM(96-bit IV, 128-bit 태그, AAD=ticketId) | `idem-hub/.../handoff/crypto/HandoffCryptoService.java` |
| Handoff 티켓 MAC | HMAC-SHA256 | 동일 |
| CI 저장 암호화 | AES-256-GCM(v1/v2 키 버전) | `idem-registry/.../crypto/CiCryptoServiceImpl.java` |
| Q-IM 공유키 복호화 | AES-GCM / AES-CBC | `idem-hub/.../qim/crypto/AesSharedKeyDecryptor.java` |
| NICE 결과 복호화 | PBKDF2-HMAC-SHA256 → AES-GCM + HMAC-SHA256 | `plugins/idem-plugin-nice-oacx/.../NiceCryptoUtil.java` |
| CAST 토큰 서명 | Ed25519(EdDSA) JWT | `idem-hub/.../sso/CastTokenServiceImpl.java`, `CastKeyConfig.java` |
| **gate 의 ID·액세스·로그아웃 토큰 서명 (2.0)** | RS256(키마다 알고리즘을 적어 둔다), 서명은 `CryptoProvider`, 개인키는 KMS 봉인, JWKS 로 공개키 게시 | `idem-gate/.../issuer/` (키 레지스트리 `idem_gate.signing_key`) |
| 토큰·인가 코드·client secret 저장 (2.0) | SHA-256 해시(값은 저장하지 않는다) | `idem-gate/.../issuer/authorization/`, `idem-hub/.../oidc/client/` |
| 이용자·관리자 비밀번호 | PBKDF2-HMAC-SHA256 31만 회, 소금 16바이트 | `idem-hub/.../credential/PasswordRules.java`(`ApiKeyHashUtil`) |
| 이용자·관리자 TOTP 비밀 봉인 | AES-256-GCM(쓰임새 이름이 AAD — 관리자·이용자가 서로 열리지 않는다), TOTP 는 RFC 6238(HMAC-SHA1, 6자리, 30초) | `idem-hub/.../credential/` |
| gate ↔ hub 내부 서명(v2) | HMAC-SHA256(받는 쪽 · 메서드 · 경로 · 시각 · 1회용 값 · 본문 해시) | `idem-common/.../internal/InternalSignature.java`, `InternalSignatureFilter.java` |
| 게이트웨이·웹훅·SDK 서명 | HMAC-SHA256 | `WebhookDispatcherService`, `HmacSigner`(SDK) |
| DI 생성 | HMAC-SHA256 | `idem-registry/.../identity/DiGenerationService.java` |
| 로그인 왕복 · 1회용 값 | SecureRandom + SHA-256 | gate `issuer/`, hub `login/` |
| PKCE | SHA-256(S256) 검증 — Spring Security authorization server | `idem-gate/.../issuer/` (1.x 의 `PkceService` 는 없다) |
| 기관 API 키 해시 | SHA-256(무염) — 2.0 에서 다시 확인하지 않았다(유틸은 PBKDF2 310k) | `HandoffAgencyKeyInterceptor`, `AgencyAdminService` / `ApiKeyHashUtil` |
| AnyID KMS 키 언랩 | ARIA-CBC-256(BouncyCastle, 리플렉션) | `plugins/idem-plugin-anyid/.../AnyIdKmsClient.java` |
| 키 관리 | `KmsClient`(Local/NoOp/Vault/NHN/AnyID — `idem-common`), hub `KeyVersionRegistry` 90일 자동 회전, gate 서명 키 레지스트리 | `idem-common/.../crypto/kms/`, `idem-hub/.../crypto/`, `idem-gate/.../issuer/key/` |

## 부록 B — 관련 문서

- 오픈소스 공개 차단 항목(벤더 SDK·자격증명): `docs/open-source-readiness.md`
- 2.0 자체 발급 엔진의 설계와 결정: `docs/oidc-issuer-design.md`, `wiki/adr/ADR-016-own-oidc-provider.md`
- 적대적 점검: `docs/analysis/adversarial-review-1.0.md`, `docs/analysis/adversarial-review-2.0.md`
- 2026-09-08 통합 테스트 복구로 발견한 운영 결함 4건: `docs/local-dev-workflow.md` §3
- 명명 규칙·개명 단계: `docs/naming.md`
- 관리자 인증: `docs/admin-auth.md`
- 보안 설계 현황: `docs/internal/spec/07-security.md`
- 벤더 플러그인 분리 계획: `docs/vendor-plugin-plan.md`, `docs/identity-provider-spi.md`
