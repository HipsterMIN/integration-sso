#!/usr/bin/env python3
"""docs-lint — 문서 정합성 검사 (NamingGuard 의 문서판, 플랜 §7).

사람이 거듭 놓친 불일치를 CI 에서 막는다. 규칙마다 위반은 `파일:줄: 메시지` 로 출력하고, 하나라도 있으면 exit 1.
  V  버전 — 루트 build.gradle.kts 의 version 이 단일 출처. Helm Chart·콘솔 package·SDK README·웹훅 platformVersion 기본값·
     현재 버전 문구(CLAUDE/AGENTS/README)·제품 설명서·GS 착수·설치 매뉴얼 tar 이름·연동 가이드 예시가 같은 값이어야 한다.
  T  시험 항목표 — 표의 행 수 = 제목의 "= N항목" = 집계 합계 = 집계 그룹 합 = 그룹별 ID 목록 길이; 집계 합계의 자동/CI/로컬 IT/수동 수가
     docs/README·gs-kickoff 의 문구와 같다; 집계에 적힌 ID 는 표에 있어야 한다. 표의 "자동" 열에 적은 테스트 클래스(와 `클래스.메서드`)는
     저장소에 실제로 있어야 한다(2.0 PR-2.0-4c).
  E  오류 코드 — 운영 문서가 인용한 E-HUB/E-AGENCY/E-REGISTRY/E-GATE/E-AUTHZ 코드는 코드(PlatformErrorCode·AuthzErrorCode·registry 핸들러)에 정의돼 있어야 한다.
     1.x 의 옛 접두(IDO · QS · IM · QIM — 2.0 PR-2.0-3b 에서 바뀌었다)는 이력 · 동결 문서만 쓸 수 있다.
  N  구 이름 — 운영 문서에 구 런타임 식별자(IDO_*·QSIGN_*·QIM_*·QAUTHZ_* 환경변수, 구 접두(ido·qsign·qim)의 설정 키)가 없어야 한다.
     2.0 에서 옮긴 API 경로(PR-2.0-3c — 관리 API 의 기관 경로 · SP 수신 API)의 옛 경로도 이력 · 동결 문서 밖에서는 막는다.
     (이 파일 자체도 NamingGuardTest 의 scripts/ 스캔 대상이라 금지 문자열을 통째로 적지 않고 조각으로 만든다.)
  L  링크 — 루트·docs 최상위·매뉴얼·인증 문서의 상대 링크가 실제 파일을 가리켜야 한다.
  C  CHANGELOG — 첫 버전 헤더 `## [X.Y.Z]` 가 빌드 버전과 같아야 한다.
  K  Keycloak 없음 — 2.0 은 Keycloak 을 걷어냈다(ADR-016, PR-2.0-2h-3). 설치본(compose 3종·install.env 견본·비밀 생성기·Helm 차트·
     리허설 값·기동 스크립트)에 그 이름이 돌아오면 잡는다 — 컨테이너·입력값·비밀이 다시 생기는 것을 막는다.
     (1.2 까지의 K 는 이미지 태그의 단일 출처, R 은 설치 realm 의 기본 계정 검사였다 — 둘 다 대상이 없어졌다.)
  I  설치 입력값 — docs/install-inputs.md §4 의 compose 칸에 적힌 환경변수 이름은 (1) 앱의 설정이나 compose 가 아는 이름이고
     (2) compose.install.yml 이 `${이름}` 으로 읽어 컨테이너에 넘겨야 한다 — compose 는 environment 에 적힌 것만 넘기므로, 빠지면
     install.env 에 적어도 닿지 않는다(2.0 fix-5 · fix-6: 1.0.1 · 1.1 의 입력값 27개가 그랬다). 일부러 넘기지 않는 것은 I_NOT_PASSED 에 까닭과 함께 둔다.
     (3) compose 의 기본값(`${이름:-값}`)은 앱의 기본값과 같아야 한다 — 설치본이 일부러 다르게 주는 것은 I_INSTALL_OVERRIDES 에 둔다.
     (4) 2.0 fix-15: 예시 환경 파일(install.env.example)의 값을 적는 줄에 줄 끝 주석이 없어야 한다(--from-env-file 이 값으로 넣는다),
     compose 의 Redis 는 noeviction 이어야 한다, 관리 콘솔의 nginx 는 X-Forwarded-For 를 덧붙이지 않아야 한다.
실행: python3 scripts/ci/docs-lint.py   (저장소 루트, 의존성 없음). 줄 끝에 `docs-lint:ignore` 가 있으면 그 줄은 N·E·L 검사에서 뺀다.
"""
import glob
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

# ── K. 설치본에 Keycloak 이 없다 ────────────────────────────────────────
KC_FREE = [
    'infra/docker/compose.install.yml', 'infra/docker/install.env.example', 'infra/docker/docker-compose.yml',
    'infra/docker/compose.sso-im.yml', 'infra/docker/compose.sso-im-apps.yml', 'infra/docker/init-db.sql',
    'scripts/lib/gen-install-env.sh', 'scripts/ci/start-apps.sh', 'scripts/k8s/rehearsal/values-rehearsal.yaml',
] + sorted(f for f in glob.glob('infra/helm/idem/**/*', recursive=True) if not f.endswith('.md'))   # 차트의 README 는 글이다 — "Keycloak 은 없다"고 적을 수 있어야 한다
kc_free = 0
for path in KC_FREE:
    if os.path.isdir(path):
        continue
    if not os.path.exists(path):
        err(path, 1, '[K] 파일 없음'); continue
    kc_free += 1
    for i, l in lines(path):
        # 주석도 잡는다 — init-db.sql 과 템플릿의 주석은 Helm 이 렌더링한 매니페스트에 그대로 실린다(CI helm-lint 가 렌더링에서도 본다)
        if re.search(r'keycloak', l, re.I):
            err(path, i, '[K] 설치본에 Keycloak 이 남아 있다 — 2.0 은 Keycloak 을 쓰지 않는다(ADR-016)')
for path in ('infra/docker/keycloak', 'infra/helm/idem/files/realm-export.json', 'infra/helm/idem/templates/deployment-keycloak.yaml'):
    if os.path.exists(path):
        err(path, 1, '[K] 2.0 에서 지운 Keycloak 파일이 돌아왔다')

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

# 표의 "자동" 열에 적은 검사가 실제로 있는가(2.0 PR-2.0-4c) — 없는 테스트를 근거로 적지 않는다.
#   `FooTest` · `FooIntegrationTest` · `FooContract` 는 그 이름의 테스트 소스가 있어야 하고,
#   `FooTest.bar` 는 그 클래스(나 그것이 상속한 클래스)에 `bar(` 가 있어야 한다. 표의 행만 본다(이력 문단은 보지 않는다).
_test_sources: dict[str, str] = {}
for _p in glob.glob('**/src/test*/**/*.java', recursive=True):
    if '/build/' in _p or '/node_modules/' in _p:
        continue
    _test_sources.setdefault(os.path.basename(_p)[:-5], _p)
_CLASS_REF = re.compile(r'`([A-Z][A-Za-z0-9]*(?:Test|IntegrationTest|Contract))(?:\.([A-Za-z0-9_]+))?`')


def _has_method(cls: str, method: str, depth: int = 0) -> bool:
    src = read(_test_sources[cls])
    if re.search(r'\b' + re.escape(method) + r'\s*\(', src):
        return True
    parent = re.search(r'class\s+' + re.escape(cls) + r'\b[^{]*?\bextends\s+(\w+)', src)
    return bool(parent and depth < 3 and parent.group(1) in _test_sources and _has_method(parent.group(1), method, depth + 1))


for _row in re.finditer(r'^\| ([A-H]-\d+) \|.*$', ti, re.M):
    for _m in _CLASS_REF.finditer(_row.group(0)):
        _cls, _method = _m.group(1), _m.group(2)
        if _cls not in _test_sources:
            err(TI, find_line(TI, f'| {_row.group(1)} |'), f'[T] {_row.group(1)}: 테스트 클래스 {_cls} 가 저장소에 없다 — "자동" 열에는 실제로 도는 검사만 적는다')
        elif _method and not _has_method(_cls, _method):
            err(TI, find_line(TI, f'| {_row.group(1)} |'), f'[T] {_row.group(1)}: {_cls} 에 {_method}() 가 없다')

# ── I. 설치 입력값 (install-inputs.md §4 ↔ compose.install.yml ↔ 앱의 기본값) ──────────
I_INPUTS = 'docs/install-inputs.md'
I_COMPOSE = 'infra/docker/compose.install.yml'
# compose 가 일부러 넘기지 않는 이름과 그 까닭. 문서의 그 줄에도 같은 말을 적는다. 넘기게 되거나 문서에서 빠지면 여기서도 지운다(아래에서 검사)
I_NOT_PASSED = {
    'DB_SSLMODE': 'compose 안의 PostgreSQL 은 TLS 가 없다 — disable 로 고정',
    'IDEM_HUB_AUDIT_WAL_DIR': 'compose 는 볼륨 경로로 고정',
    # 2.0 fix-15: 종전에는 provider 만 바꿀 수 있었고 vault 를 고르면 뜨지 않았다(VAULT_* 를 넘기는 길이 없다) — Vault 는 Helm 에서 쓴다
    'IDEM_GATE_KMS_PROVIDER': 'compose 는 로컬 마스터 키 KMS 로 고정',
}
# 설치본이 앱의 기본값과 다르게 주는 것 — 설치본이 켜는 기능(2g)
I_INSTALL_OVERRIDES = {'IDEM_GATE_ISSUER_ENABLED', 'IDEM_HUB_LOCAL_LOGIN_ENABLED'}
# 예시 환경 파일 — 값을 적는 줄(주석으로 둔 선택 입력값도)에 줄 끝 주석을 두지 않는다(2.0 fix-15, 4차 점검 M14):
# kubectl create secret --from-env-file 은 줄 끝 주석을 값으로 넣고, 문서의 완료 판정은 `KEY=   # 생성 …` 꼴의 빈 줄을 보지 못했다
I_ENV_EXAMPLE = 'infra/docker/install.env.example'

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
# 설치본의 고정값 — 조용히 되돌아가면 안 되는 둘(2.0 fix-15, 4차 점검):
#  · compose 의 Redis 는 밀어내지 않는다. Idem 은 Redis 에 상태(세션과 그 색인 · 1회용 값)를 둔다 — 밀어내는 정책은 그것을 조용히 지운다
#  · 관리 콘솔의 nginx 는 X-Forwarded-For 를 받은 그대로 넘긴다. 덧붙이면 관리 API 로 가는 길만 프록시가 한 겹 더 많아진다
if 'maxmemory' in compose_text and '--maxmemory-policy noeviction' not in compose_text:
    err(I_COMPOSE, find_line(I_COMPOSE, 'maxmemory'), '[I] compose 의 Redis 는 --maxmemory-policy noeviction 이어야 한다 — 밀어내는 정책은 세션의 색인 · 1회용 값을 조용히 지운다')
I_CONSOLE_NGINX = 'idem-console-admin/nginx/default.conf'
nginx_text = '\n'.join(l for l in read(I_CONSOLE_NGINX).split('\n') if not l.lstrip().startswith('#'))
if '$proxy_add_x_forwarded_for' in nginx_text:
    err(I_CONSOLE_NGINX, find_line(I_CONSOLE_NGINX, 'proxy_add_x_forwarded_for'),
        '[I] 관리 콘솔의 nginx 는 X-Forwarded-For 를 그대로 넘긴다($http_x_forwarded_for) — 덧붙이면 겹 수 하나로 공개 경로와 관리 경로를 함께 맞출 수 없다')
for i, l in enumerate(read(I_ENV_EXAMPLE).split('\n'), 1):
    if re.match(r'^#?[A-Z][A-Z0-9_]*=.*\s#', l):
        err(I_ENV_EXAMPLE, i, '[I] 값을 적는 줄에 줄 끝 주석이 있다 — 설명은 윗줄로 올린다(--from-env-file 이 주석을 값으로 넣는다)')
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
CODE_RE = re.compile(r'\bE-(?:HUB|GATE|REGISTRY|AGENCY|AUTHZ)-\d{3}(?:-[A-Z]+)?\b')
# 1.x 의 옛 접두 — 2.0(PR-2.0-3b)에서 모듈 이름의 접두로 바뀌었고 번호는 그대로다(docs/naming.md §5).
# 이력(CHANGELOG)만 옛 접두로 인용할 수 있다. 매뉴얼 · 시험 항목표 · 인증 문서는 2.0 동결 때 다시 썼다(PR-2.0-4c) — 이제 다른 운영 문서와 같이 걸린다
OLD_CODE_RE = re.compile(r'\bE-(IDO|QS|IM|QIM)-(\d{3})\b')
E_RENAMED = {'IDO': 'HUB', 'QS': 'GATE', 'IM': 'REGISTRY', 'QIM': 'REGISTRY'}
E_HISTORY_OK = ('CHANGELOG.md',)
# 없어진 번호 — 다시 쓰지 않는다. 이력 · 동결 문서만 (옛 접두로) 인용할 수 있다
E_RETIRED = {
    'E-HUB-122': '2.0 PR-2.0-2h-1 — Keycloak client 프로비저닝 실패. 표준 OIDC 의 client 가 프로파일 그 자체가 되어 없어졌다',
}
for c in E_RETIRED:
    if c in defined:
        err('scripts/ci/docs-lint.py', 1, f'[E] {c} 는 코드에 다시 생겼다 — 없어진 번호는 다시 쓰지 않는다(E_RETIRED)')
for path in OPS_DOCS:
    history = path.startswith(E_HISTORY_OK)
    for i, l in lines(path):
        for c in CODE_RE.findall(l):
            if c in defined:
                continue
            if c in E_RETIRED:
                err(path, i, f'[E] 오류 코드 {c} 는 없어졌다({E_RETIRED[c]})')
            else:
                err(path, i, f'[E] 오류 코드 {c} 가 코드에 정의돼 있지 않음')
        for old, num in OLD_CODE_RE.findall(l):
            now = f'E-{E_RENAMED[old]}-{num}'
            if not history:
                err(path, i, f'[E] 옛 접두의 오류 코드 E-{old}-{num} — 2.0 에서 {now} 로 바뀌었다(docs/naming.md §5). 이력 · 동결 문서 밖에서는 새 이름으로 적는다')
            elif now not in defined and now not in E_RETIRED:
                err(path, i, f'[E] 오류 코드 E-{old}-{num}(지금의 {now})가 코드에 정의돼 있지 않음')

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

# 2.0 (PR-2.0-3c) 에서 옮긴 API 경로 — 이력(CHANGELOG)만 옛 경로로 적을 수 있다 (E 규칙의 E_HISTORY_OK 와 같은 문서)
OLD_PATHS = [
    (re.compile('/api/v1/admin/' + 'agencies'), '/api/v1/admin/services'),
    (re.compile('/api/' + 'qim/sp'), '/api/v1/sp'),
]
for path in OPS_DOCS:
    if path.startswith(E_HISTORY_OK):
        continue
    for i, l in lines(path):
        for rx, now in OLD_PATHS:
            m = rx.search(l)
            if m:
                err(path, i, f'[N] 옛 API 경로 {m.group(0)} — 2.0 에서 {now} 로 옮겼다(docs/naming.md §5.2)')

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
print(f'docs-lint: OK — 버전 {V} 일치({len(VERSION_SITES)}곳), 설치본에 Keycloak 없음({kc_free}개 파일), 시험 항목 {n_rows}행·집계 일치, 설치 입력값 {n_inputs}개·compose 전달 일치, 오류 코드·구 이름·링크 이상 없음 ({len(OPS_DOCS)}개 문서)')
