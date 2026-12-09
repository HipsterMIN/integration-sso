#!/usr/bin/env python3
"""docs-lint — 문서 정합성 검사 (NamingGuard 의 문서판, 플랜 §7).

사람이 거듭 놓친 불일치를 CI 에서 막는다. 규칙마다 위반은 `파일:줄: 메시지` 로 출력하고, 하나라도 있으면 exit 1.
  V  버전 — 루트 build.gradle.kts 의 version 이 단일 출처. Helm Chart·콘솔 package·SDK README·웹훅 platformVersion 기본값·
     현재 버전 문구(CLAUDE/AGENTS/README)·제품 설명서·GS 착수·설치 매뉴얼 tar 이름·연동 가이드 예시가 같은 값이어야 한다.
  T  시험 항목표 — 표의 행 수 = 제목의 "= N항목" = 집계 합계 = 집계 그룹 합 = 그룹별 ID 목록 길이; 집계 합계의 자동/CI/로컬 IT/수동 수가
     docs/README·gs-kickoff 의 문구와 같다; 집계에 적힌 ID 는 표에 있어야 한다.
  E  오류 코드 — 운영 문서가 인용한 E-IDO/E-AGENCY/E-IM/E-QS/E-AUTHZ 코드는 코드(PlatformErrorCode·AuthzErrorCode·registry 핸들러)에 정의돼 있어야 한다.
  N  구 이름 — 운영 문서에 구 런타임 식별자(IDO_*·QSIGN_*·QIM_*·QAUTHZ_* 환경변수, 구 접두(ido·qsign·qim)의 설정 키)가 없어야 한다.
     (이 파일 자체도 NamingGuardTest 의 scripts/ 스캔 대상이라 금지 문자열을 통째로 적지 않고 조각으로 만든다.)
  L  링크 — 루트·docs 최상위·매뉴얼·인증 문서의 상대 링크가 실제 파일을 가리켜야 한다.
  C  CHANGELOG — 첫 버전 헤더 `## [X.Y.Z]` 가 빌드 버전과 같아야 한다.
  K  Keycloak 이미지 태그 — infra/docker/compose.install.yml 의 `quay.io/keycloak/keycloak:<태그>` 가 단일 출처이고 패치까지(X.Y.Z) 적는다.
     개발 compose 2종·Helm values·CI(스모크 docker run·third-party-scan·Helm 회귀)·현재 상태 문서가 같은 태그여야 한다
     (1.2: 롤링 태그 26.8 이 26.8.1 → 26.8.2 로 넘어가며 main 이 깨졌다 — 패치 올림은 한 PR 에서 전부 바꾸고 CI 를 거친다).
  R  설치 realm — infra/docker/keycloak/realm-export.json(= Helm 사본)은 모든 설치본이 import 한다. 사람 계정·비밀번호가 없어야 하고
     (서비스 계정만 — 1.1.x 까지 든 시험 계정은 비밀번호가 저장소에 공개된 기본 계정이었다), client secret 은 ${환경변수} 자리표시자,
     자리표시자 client id 의 인증 제공자는 꺼져 있고, sslRequired 는 none 이 아니며, 표시 문자열에 옛 제품·모듈 이름이 없어야 한다.
  I  설치 입력값 — docs/install-inputs.md §4 의 compose 칸에 적힌 환경변수 이름은 (1) 앱의 설정이나 compose 가 아는 이름이고
     (2) compose.install.yml 이 `${이름}` 으로 읽어 컨테이너에 넘겨야 한다 — compose 는 environment 에 적힌 것만 넘기므로, 빠지면
     install.env 에 적어도 닿지 않는다(2.0 fix-5 · fix-6: 1.0.1 · 1.1 의 입력값 27개가 그랬다). 일부러 넘기지 않는 것은 I_NOT_PASSED 에 까닭과 함께 둔다.
     (3) compose 의 기본값(`${이름:-값}`)은 앱의 기본값과 같아야 한다 — 설치본이 일부러 다르게 주는 것은 I_INSTALL_OVERRIDES 에 둔다.
실행: python3 scripts/ci/docs-lint.py   (저장소 루트, 의존성 없음). 줄 끝에 `docs-lint:ignore` 가 있으면 그 줄은 N·E·L 검사에서 뺀다.
"""
import glob
import json
import os
import re
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
os.chdir(ROOT)
errors: list[str] = []


def err(path: str, line: int, msg: str) -> None:
    errors.append(f"{path}:{line}: {msg}")


def read(path: str) -> str:
    with open(path, encoding='utf-8', errors='replace') as f:
        return f.read()


def lines(path: str):
    for i, l in enumerate(read(path).split('\n'), 1):
        if 'docs-lint:ignore' in l:
            continue
        yield i, l


def find_line(path: str, needle: str) -> int:
    for i, l in enumerate(read(path).split('\n'), 1):
        if needle in l:
            return i
    return 0


# ── V. 버전 ──────────────────────────────────────────────────────────────
m = re.search(r'^\s*version = "(\d+\.\d+\.\d+)"', read('build.gradle.kts'), re.M)
if not m:
    err('build.gradle.kts', 1, 'version = "X.Y.Z" 를 찾지 못함')
    print('\n'.join(errors)); sys.exit(1)
V = m.group(1)
VE = re.escape(V)
# (파일, 반드시 있어야 하는 정규식(버전 자리에 {V}), 설명)
VERSION_SITES = [
    ('infra/helm/idem/Chart.yaml', r'^version: {V}\s*$', 'Helm chart version'),
    ('infra/helm/idem/Chart.yaml', r'^appVersion: "{V}"\s*$', 'Helm appVersion'),
    ('idem-console-admin/package.json', r'"version": "{V}"', '콘솔 package.json'),
    ('idem-console-admin/package-lock.json', r'"version": "{V}"', '콘솔 package-lock.json'),
    ('idem-sdk-java/README.md', r'version:\s+{V}\b', 'SDK README 버전'),
    ('idem-sdk-java/CHANGELOG.md', r'^## \[{V}\]', 'SDK CHANGELOG 항목'),
    ('idem-hub/src/main/resources/application.yml', r'IDEM_HUB_PLATFORM_VERSION:{V}\}', '웹훅 platform-version 기본값'),
    ('idem-hub/src/main/java/io/github/hipstermin/idem/hub/webhook/WebhookDispatcherService.java', r'platform-version:{V}\}', '@Value 기본값'),
    ('idem-hub/src/main/java/io/github/hipstermin/idem/hub/webhook/WebhookDispatchOutboxRelay.java', r'platform-version:{V}\}', '@Value 기본값'),
    ('CLAUDE.md', r'\*\*현재 버전\*\*: \*\*v{V}\*\*', 'CLAUDE.md 현재 버전'),
    ('AGENTS.md', r'\*\*현재 버전\*\*: v{V}\b', 'AGENTS.md 현재 버전'),
    ('README.md', r'\*\*현재 버전\*\*: \*\*v{V}\*\*', 'README 현재 버전'),
    ('docs/manuals/product-spec.md', r'\| 제품명 / 버전 \| Idem {V} \(태그 `v{V}`', '제품 설명서 버전'),
    ('docs/certification/gs-kickoff.md', r'\*\*시험 대상 제품\*\*: Idem {V}\b', 'GS 착수 시험 대상'),
    ('docs/manuals/installation-manual.md', r'idem-{V}-core', '설치 매뉴얼 번들 이름'),
    ('docs/manuals/installation-manual.md', r'git checkout v{V}\b', '설치 매뉴얼 소스 태그'),
    ('docs/idem-sdk-java-usage-guide.md', r'`idem-sdk-java {V}`', 'SDK 사용 가이드 버전'),
    ('docs/sso-agency-developer-guide.md', r'X-Platform-Version: {V}\b', '개발자 가이드 웹훅 예시'),
    ('docs/sso-agency-developer-guide.md', r'idem-sdk-java:{V}`', '개발자 가이드 Maven 좌표'),
    ('docs/sso-agency-operations-guide.md', r'\| Idem 설치본 \| {V} \|', '운영 가이드 버전 표'),
    ('scripts/k8s/README.md', r'IMAGE_TAG={V}\b', 'K8s README 예시 태그'),
]
for path, pat, what in VERSION_SITES:
    if not os.path.exists(path):
        err(path, 1, f'[V] 파일 없음 ({what})'); continue
    if not re.search(pat.replace('{V}', VE), read(path), re.M):
        hint = re.search(r'\d+\.\d+\.\d+', pat.replace('{V}', '')) and '' or ''
        err(path, 1, f'[V] {what} 가 빌드 버전 {V} 와 다름 (기대 패턴: {pat.replace("{V}", V)})')

# ── C. CHANGELOG ────────────────────────────────────────────────────────
cl = read('CHANGELOG.md')
mv = re.search(r'^## \[(\d+\.\d+\.\d+)\]', cl, re.M)
if not mv:
    err('CHANGELOG.md', 1, '[C] 버전 헤더 `## [X.Y.Z]` 없음')
elif mv.group(1) != V:
    err('CHANGELOG.md', find_line('CHANGELOG.md', mv.group(0)), f'[C] 첫 버전 헤더 {mv.group(1)} ≠ 빌드 버전 {V}')

# ── K. Keycloak 이미지 태그 ─────────────────────────────────────────────
KC_IMAGE = 'quay.io/keycloak/keycloak'
KC_SOURCE = 'infra/docker/compose.install.yml'
KC_SITES = [
    'infra/docker/docker-compose.yml', 'infra/docker/compose.sso-im.yml', '.github/workflows/ci.yml', 'README.md',
    'docs/manuals/installation-manual.md', 'docs/internal/spec/01-system-overview.md', 'docs/internal/spec/08-infrastructure.md',
    'docs/internal/development/11-infrastructure.md',
]
kc_tags = re.findall(r'^\s*image:\s*' + re.escape(KC_IMAGE) + r':(\S+)', read(KC_SOURCE), re.M)
KC_TAG = kc_tags[0] if len(kc_tags) == 1 else ''
kc_sites = 0
if not KC_TAG:
    err(KC_SOURCE, 1, f'[K] `image: {KC_IMAGE}:<태그>` 가 정확히 한 번 있어야 한다 (찾은 수 {len(kc_tags)})')
else:
    if not re.fullmatch(r'\d+\.\d+\.\d+', KC_TAG):
        err(KC_SOURCE, find_line(KC_SOURCE, KC_IMAGE + ':'), f'[K] Keycloak 이미지 태그는 패치까지 고정한다(X.Y.Z): {KC_TAG}')
    kc_ref = re.compile(re.escape(KC_IMAGE) + r':([0-9][0-9A-Za-z.\-]*)')
    for path in KC_SITES:
        if not os.path.exists(path):
            err(path, 1, '[K] 파일 없음'); continue
        found = False
        for i, l in lines(path):
            for mk in kc_ref.finditer(l):
                found = True; kc_sites += 1
                if mk.group(1) != KC_TAG:
                    err(path, i, f'[K] Keycloak 이미지 태그 {mk.group(1)} ≠ {KC_SOURCE} 의 {KC_TAG}')
        if not found:
            err(path, 1, f'[K] `{KC_IMAGE}:<태그>` 표기가 없다 (기대 {KC_TAG})')
    hv = 'infra/helm/idem/values.yaml'
    mh = re.search(r'repository:\s*' + re.escape(KC_IMAGE) + r'\s*\n\s*tag:\s*"([^"]+)"', read(hv))
    kc_sites += 1
    if not mh:
        err(hv, 1, f'[K] keycloak.image.repository 다음 줄의 tag: "…" 를 찾지 못함')
    elif mh.group(1) != KC_TAG:
        err(hv, find_line(hv, 'tag: "' + mh.group(1) + '"'), f'[K] Helm keycloak.image.tag {mh.group(1)} ≠ {KC_SOURCE} 의 {KC_TAG}')

# ── R. 설치 realm ───────────────────────────────────────────────────────
REALM_SRC = 'infra/docker/keycloak/realm-export.json'
REALM_COPY = 'infra/helm/idem/files/realm-export.json'
realm_people = -1
try:
    realm = json.loads(read(REALM_SRC))
except (OSError, ValueError) as e:
    realm = None
    err(REALM_SRC, 1, f'[R] realm export 를 읽지 못함: {e}')
if realm is not None:
    if not os.path.exists(REALM_COPY) or read(REALM_SRC) != read(REALM_COPY):
        err(REALM_COPY, 1, f'[R] Helm 사본이 {REALM_SRC} 과 다르다')
    realm_people = 0
    for u in realm.get('users') or []:
        uname = u.get('username', '?')
        uline = find_line(REALM_SRC, f'"username": "{uname}"')
        if not u.get('serviceAccountClientId'):
            realm_people += 1
            err(REALM_SRC, uline, f'[R] 설치 realm 에 사람 계정 {uname} — realm import 의 계정은 모든 설치본의 기본 계정이 된다. '
                                  f'시험 사용자는 scripts/dev/kc-test-user.py 로 만든다')
        if u.get('credentials'):
            err(REALM_SRC, uline, f'[R] 계정 {uname} 에 credentials — 비밀번호를 저장소에 두지 않는다')
    for c in realm.get('clients') or []:
        sec = c.get('secret')
        if sec is not None and not re.fullmatch(r'\$\{[A-Z][A-Z0-9_]*\}', sec):
            err(REALM_SRC, find_line(REALM_SRC, f'"clientId": "{c.get("clientId")}"'),
                f'[R] client {c.get("clientId")} 의 secret 은 ${{환경변수}} 자리표시자여야 한다(값을 저장소에 두지 않는다)')
    for idp in realm.get('identityProviders') or []:
        if idp.get('enabled') and re.search(r'your-[a-z0-9-]+-client-id', (idp.get('config') or {}).get('clientId') or ''):
            err(REALM_SRC, find_line(REALM_SRC, f'"alias": "{idp.get("alias")}"'),
                f'[R] 인증 제공자 {idp.get("alias")} 가 자리표시자 client id 인 채로 켜져 있다 — 로그인 화면에 동작하지 않는 버튼이 생긴다')
    if (realm.get('sslRequired') or '').lower() == 'none':
        err(REALM_SRC, find_line(REALM_SRC, '"sslRequired"'), '[R] sslRequired 가 none — 사설망 밖의 평문 HTTP 를 받는다(새 설치의 기본은 external)')
    old_names = ['One' + 'Pass', 'Q-' + 'Sign', 'q-' + 'sign', 'Id' + 'O ', 'ido ' + '모듈']
    for i, l in lines(REALM_SRC):
        for t in old_names:
            if t in l:
                err(REALM_SRC, i, f'[R] 옛 제품·모듈 이름 "{t.strip()}" — 로그인 화면·관리 콘솔에 보이는 문자열이다')

# ── T. 시험 항목표 ─────────────────────────────────────────────────────
TI = 'docs/manuals/test-items.md'
ti = read(TI)
rows = [m.group(1) for m in re.finditer(r'^\| ([A-H]-\d+) \|', ti, re.M)]
n_rows = len(rows)
if len(set(rows)) != n_rows:
    dup = sorted({r for r in rows if rows.count(r) > 1})
    err(TI, 1, f'[T] 중복 ID {dup}')
mt = re.search(r'^# .*= (\d+)항목\)', ti, re.M)
if not mt:
    err(TI, 1, '[T] 제목에 "= N항목)" 없음')
elif int(mt.group(1)) != n_rows:
    err(TI, 1, f'[T] 제목 {mt.group(1)}항목 ≠ 표 행 수 {n_rows}')
# 집계 표: | 구분 | 항목 수 | 자동 | 그중 CI | 로컬 IT | 수동 |
tally = re.search(r'^## 집계\n(.*?)(?=^## |\Z)', ti, re.M | re.S)
groups = []
total = None
if not tally:
    err(TI, 1, '[T] "## 집계" 절 없음')
else:
    for ln in tally.group(1).split('\n'):
        if not ln.startswith('|') or ln.startswith('|---') or ln.startswith('| 구분'):
            continue
        cells = [c.strip() for c in ln.strip().strip('|').split('|')]
        if len(cells) != 6:
            continue
        nums = []
        for c in cells[1:]:
            mm = re.match(r'\**(\d+)', c)
            nums.append(int(mm.group(1)) if mm else None)
        # 세는 ID 목록은 숫자 바로 뒤의 첫 괄호 안 — 그 뒤 설명("— G-3 은 …", "(G-9 의 … 수동)")은 세지 않는다
        ids = []
        for c in cells[1:]:
            mm = re.match(r'\**(\d+)\**\s*\(([^)]*)\)', c)
            # 0 뒤의 괄호는 목록이 아니라 설명("0 (G-9 의 LLM 끝-끝은 수동)")
            ids.append(re.findall(r'\b[A-H]-\d+\b', mm.group(2)) if mm and int(mm.group(1)) > 0 else [])
        if cells[0].strip('*') == '합계':
            total = nums
        else:
            groups.append((cells[0], nums, ids))
    if total is None:
        err(TI, find_line(TI, '## 집계'), '[T] 집계에 합계 행 없음')
    else:
        if total[0] != n_rows:
            err(TI, find_line(TI, '합계'), f'[T] 합계 항목 수 {total[0]} ≠ 표 행 수 {n_rows}')
        if total[1] is not None and total[4] is not None and total[0] != (total[1] or 0) + (total[4] or 0):
            err(TI, find_line(TI, '합계'), f'[T] 합계: 항목 {total[0]} ≠ 자동 {total[1]} + 수동 {total[4]}')
        if total[1] is not None and total[2] is not None and total[3] is not None and total[1] != total[2] + total[3]:
            err(TI, find_line(TI, '합계'), f'[T] 합계: 자동 {total[1]} ≠ CI {total[2]} + 로컬 IT {total[3]}')
        for col, name in ((0, '항목 수'), (1, '자동'), (2, 'CI'), (3, '로컬 IT'), (4, '수동')):
            s = sum((g[1][col] or 0) for g in groups)
            if total[col] is not None and s != total[col]:
                err(TI, find_line(TI, '합계'), f'[T] 집계 {name}: 그룹 합 {s} ≠ 합계 {total[col]}')
    for gname, nums, ids in groups:
        for col, name in ((0, '항목 수'), (2, 'CI'), (3, '로컬 IT'), (4, '수동')):
            if ids[col] and nums[col] is not None and len(ids[col]) != nums[col]:
                err(TI, find_line(TI, f'| {gname} |'), f'[T] {gname} {name}: 숫자 {nums[col]} ≠ 나열된 ID {len(ids[col])}개 {ids[col]}')
            for i in ids[col]:
                if i not in rows:
                    err(TI, find_line(TI, f'| {gname} |'), f'[T] {gname} {name}: ID {i} 가 표에 없음')
    # 바깥 문서의 수치
    if total:
        A, CI_, LIT, MAN = total[1], total[2], total[3], total[4]
        for path, pat, what in [
            ('docs/README.md', rf'시험 항목표\({n_rows}항목', 'docs/README 항목 수'),
            ('docs/certification/gs-kickoff.md', rf'초안 {n_rows}항목\(', 'gs-kickoff 항목 수'),
            ('docs/certification/gs-kickoff.md', rf'자동 {A} — CI {CI_} \+ 로컬 IT {LIT}, 수동 {MAN}\)', 'gs-kickoff 자동/수동 수'),
        ]:
            if not re.search(pat, read(path)):
                err(path, 1, f'[T] {what} 가 시험 항목표 집계(항목 {n_rows}, 자동 {A}, CI {CI_}, 로컬 IT {LIT}, 수동 {MAN})와 다름')

# ── I. 설치 입력값 (install-inputs.md §4 ↔ compose.install.yml ↔ 앱의 기본값) ──────────
I_INPUTS = 'docs/install-inputs.md'
I_COMPOSE = 'infra/docker/compose.install.yml'
# compose 가 일부러 넘기지 않는 이름과 그 까닭. 문서의 그 줄에도 같은 말을 적는다. 넘기게 되거나 문서에서 빠지면 여기서도 지운다(아래에서 검사)
I_NOT_PASSED = {
    'DB_SSLMODE': 'compose 안의 PostgreSQL 은 TLS 가 없다 — disable 로 고정',
    'IDEM_HUB_AUDIT_WAL_DIR': 'compose 는 볼륨 경로로 고정',
    'IDEM_NAMING_LEGACY_REPAIR': '0.x 에서 올라온 설치본만 쓴다 — 호환 제거 단계에서 없어진다',
    'IDEM_HUB_SLO_RETRY_ENABLED': 'Keycloak 세션 종료의 재시도 — Keycloak 제거(2h)에서 없어진다',
    'IDEM_HUB_SLO_RETRY_INTERVAL_MS': 'Keycloak 세션 종료의 재시도 — Keycloak 제거(2h)에서 없어진다',
    'IDEM_HUB_SLO_RETRY_MAX': 'Keycloak 세션 종료의 재시도 — Keycloak 제거(2h)에서 없어진다',
}
# 설치본이 앱의 기본값과 다르게 주는 것 — 설치본이 켜는 기능(2g)과 Vault 없이 뜨게 하는 로컬 KMS
I_INSTALL_OVERRIDES = {'IDEM_GATE_ISSUER_ENABLED', 'IDEM_HUB_LOCAL_LOGIN_ENABLED', 'IDEM_HUB_KMS_PROVIDER'}

compose_text = '\n'.join(re.sub(r'(^|\s)#.*$', '', l) for l in read(I_COMPOSE).split('\n'))   # 주석은 뺀다 — 주석에 나온 이름은 넘기는 것이 아니다
compose_vars: dict[str, tuple[str, str]] = {}
for m in re.finditer(r'\$\{([A-Z][A-Z0-9_]*)(?:(:?[-?])([^}]*))?\}', compose_text):
    compose_vars.setdefault(m.group(1), (m.group(2) or '', m.group(3) or ''))
app_env: set[str] = set()
app_defaults: dict[str, set[str]] = {}
for path in sorted(glob.glob('idem-*/src/main/resources/application*.yml') + glob.glob('editions/*/src/main/resources/application*.yml')):
    for l in read(path).split('\n'):
        l = re.sub(r'\s#.*$', '', l)
        app_env.update(re.findall(r'\$\{([A-Z][A-Z0-9_]*)', l))
        for m in re.finditer(r'\$\{([A-Z][A-Z0-9_]*):([^${}]*)\}', l):
            app_defaults.setdefault(m.group(1), set()).add(m.group(2).strip())
for path in glob.glob('idem-*/src/main/java/**/*.java', recursive=True):
    app_env.update(re.findall(r'"((?:IDEM|DB|REDIS|VAULT)_[A-Z0-9_]+)"', read(path)))

inputs_text = read(I_INPUTS)
sec4 = inputs_text[inputs_text.index('## 4. 비민감 설정'):inputs_text.index('## 5.')]
input_names: list[str] = []
for row in sec4.split('\n'):
    if not row.startswith('|') or row.startswith('|---') or row.startswith('| 항목'):
        continue
    cells = row.split('|')
    first = None
    for m in re.finditer(r'`([A-Z][A-Z0-9_]+|_[A-Z0-9_]+)`', cells[2] if len(cells) > 2 else ''):
        n = m.group(1)
        if not n.startswith('_'):
            first = n
            input_names.append(n)
            continue
        # `_TPS` 같은 줄임 — 앞 이름의 뒤 토막을 하나씩 떼며 실제 이름을 찾는다
        toks = (first or '').split('_')
        full = next(('_'.join(toks[:k]) + n for k in range(len(toks) - 1, 0, -1)
                     if '_'.join(toks[:k]) + n in app_env or '_'.join(toks[:k]) + n in compose_vars), None)
        if full:
            input_names.append(full)
        else:
            err(I_INPUTS, find_line(I_INPUTS, row[:60]), f'[I] 줄임 이름 {n} 이 가리키는 환경변수를 찾지 못함 (앞 이름 {first})')
for n in input_names:
    line = find_line(I_INPUTS, n) or find_line(I_INPUTS, '## 4. 비민감 설정')
    if n not in app_env and n not in compose_vars and n not in I_NOT_PASSED:
        err(I_INPUTS, line, f'[I] {n} 을 앱의 설정도 compose 도 모른다')
    elif n not in compose_vars and n not in I_NOT_PASSED:
        err(I_INPUTS, line, f'[I] {n} 을 {I_COMPOSE} 가 넘기지 않는다 — install.env 에 적어도 컨테이너에 닿지 않는다')
for n in I_NOT_PASSED:
    if n in compose_vars:
        err(I_COMPOSE, find_line(I_COMPOSE, '${' + n), f'[I] {n} 은 이제 compose 가 넘긴다 — docs-lint 의 I_NOT_PASSED 에서 지운다')
    elif n not in input_names:
        err(I_INPUTS, find_line(I_INPUTS, '## 4. 비민감 설정'), f'[I] {n} 이 문서에서 빠졌다 — docs-lint 의 I_NOT_PASSED 에서도 지운다')
for n, (op, default) in sorted(compose_vars.items()):
    if op == ':-' and app_defaults.get(n) and default not in app_defaults[n] and n not in I_INSTALL_OVERRIDES:
        err(I_COMPOSE, find_line(I_COMPOSE, '${' + n), f'[I] {n} 의 compose 기본값 "{default}" 가 앱의 기본값 {sorted(app_defaults[n])} 과 다르다')
n_inputs = len(input_names)

# ── 운영 문서 집합 (E·N·L)─────────────────────────────────────────────
OPS_DOCS = sorted(set(
    glob.glob('docs/manuals/*.md') + glob.glob('docs/certification/*.md') + [
        'docs/install.md', 'docs/install-inputs.md', 'docs/onboarding-guide.md', 'docs/admin-auth.md',
        'docs/sso-agency-integration-guide.md', 'docs/sso-agency-developer-guide.md', 'docs/sso-agency-operations-guide.md',
        'docs/idem-sdk-java-usage-guide.md', 'docs/requirements-checklist.md', 'docs/local-dev-workflow.md', 'docs/README.md',
        'README.md', 'CLAUDE.md', 'AGENTS.md', 'CHANGELOG.md', 'idem-console-admin/README.md', 'idem-sdk-java/README.md',
        'scripts/k8s/README.md', 'infra/docker/README.md',
    ]))
OPS_DOCS = [p for p in OPS_DOCS if os.path.exists(p)]

# ── E. 오류 코드 ───────────────────────────────────────────────────────
defined: set[str] = set()
for src in ['idem-common/src/main/java', 'idem-authz/src/main/java', 'idem-registry/src/main/java', 'idem-gate/src/main/java', 'idem-hub/src/main/java']:
    for path in glob.glob(src + '/**/*.java', recursive=True):
        defined.update(re.findall(r'"(E-[A-Z]+-\d{3}(?:-[A-Z]+)?)"', read(path)))
CODE_RE = re.compile(r'\bE-(?:IDO|AGENCY|IM|QS|AUTHZ)-\d{3}(?:-[A-Z]+)?\b')
# 없어진 코드 — 이력(CHANGELOG)과 2.0 동결 때 다시 만드는 문서(매뉴얼 · 시험 항목표 · 인증 문서)만 인용할 수 있다. 다른 운영 문서가 인용하면 걸린다
E_RETIRED = {
    'E-IDO-122': '2.0 PR-2.0-2h-1 — Keycloak client 프로비저닝 실패. 표준 OIDC 의 client 가 프로파일 그 자체가 되어 없어졌다',
}
E_RETIRED_OK = ('CHANGELOG.md', 'docs/manuals/', 'docs/certification/')
for c in E_RETIRED:
    if c in defined:
        err('scripts/ci/docs-lint.py', 1, f'[E] {c} 는 코드에 다시 생겼다 — E_RETIRED 에서 지운다')
for path in OPS_DOCS:
    for i, l in lines(path):
        for c in CODE_RE.findall(l):
            if c in defined or (c in E_RETIRED and path.startswith(E_RETIRED_OK)):
                continue
            if c in E_RETIRED:
                err(path, i, f'[E] 오류 코드 {c} 는 없어졌다({E_RETIRED[c]}) — 이력 · 동결 문서 밖에서는 인용하지 않는다')
            else:
                err(path, i, f'[E] 오류 코드 {c} 가 코드에 정의돼 있지 않음')

# ── N. 구 이름 ─────────────────────────────────────────────────────────
LEGACY = [
    (re.compile(r'\b(IDO|QSIGN|QIM|QAUTHZ)_[A-Z0-9_]+'), '구 환경변수 이름 (IDEM_HUB_*/IDEM_GATE_*/… 로)'),
    (re.compile(r'\$\{(' + 'ido|qsign|qim' + r')\.[a-z]'), '구 설정 키 ${' + 'ido' + '.*}'),
    (re.compile(r'(?<![\w./-])(' + 'ido|qsign|qim' + r')\.(hub|gate|registry|authz|kms|audit|handoff|fe|admin|webhook|security)\b'), '구 접두 설정 키 (ido·qsign·qim).*'),
    (re.compile('/realms/' + 'onepass' + r'\b'), '구 realm 이름'),
]
for path in OPS_DOCS:
    for i, l in lines(path):
        for rx, what in LEGACY:
            m = rx.search(l)
            if m:
                err(path, i, f'[N] {what}: {m.group(0)}')

# ── L. 상대 링크 ───────────────────────────────────────────────────────
LINK_DOCS = sorted(set(glob.glob('docs/*.md') + glob.glob('docs/manuals/*.md') + glob.glob('docs/certification/*.md')
                       + ['README.md', 'CLAUDE.md', 'AGENTS.md', 'CHANGELOG.md', 'idem-console-admin/README.md', 'idem-sdk-java/README.md']))
for path in LINK_DOCS:
    if not os.path.exists(path):
        continue
    for i, l in lines(path):
        for m in re.finditer(r'\]\(([^)\s#]+)(#[^)]*)?\)', l):
            t = m.group(1)
            if re.match(r'^[a-z][a-z0-9+.-]*:', t) or t.startswith('<'):
                continue
            target = os.path.normpath(os.path.join(os.path.dirname(path), t))
            if not os.path.exists(target):
                err(path, i, f'[L] 링크 대상 없음: {t}')

if errors:
    print(f'docs-lint: 위반 {len(errors)}건 (빌드 버전 {V}, 시험 항목 {n_rows}행)')
    for e in errors:
        print('  ' + e)
    sys.exit(1)
print(f'docs-lint: OK — 버전 {V} 일치({len(VERSION_SITES)}곳), Keycloak 이미지 태그 {KC_TAG} 일치({kc_sites}곳), 설치 realm 사람 계정 {realm_people}, 시험 항목 {n_rows}행·집계 일치, 설치 입력값 {n_inputs}개·compose 전달 일치, 오류 코드·구 이름·링크 이상 없음 ({len(OPS_DOCS)}개 문서)')
