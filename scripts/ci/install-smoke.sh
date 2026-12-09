#!/usr/bin/env bash
# ═══════════════════════════════════════════════════════════════════════════
# 설치본 스모크 (D3) — CI(.github/workflows/ci.yml smoke-test)와 로컬이 같은 스크립트를 쓴다.
#
# 전제: registry·authz·gate·hub 가 compose.install.yml 의 환경 계약으로 떠 있고, Keycloak(realm idem, import 완료)이
#       gate 뒤에 있다(KC_HOSTNAME = gate 공개 URL). hub 는 Mock 본인확인 플러그인이 켜져 있다.
#
# 검사: ① 4개 헬스 ② gate 를 통한 OIDC Discovery(issuer = gate 공개 URL) ②′ 관리자 로그인(2단계, 무인증 관리 API 401)
#       ③ OIDC_RP 프로파일 PUT → Keycloak client 생성·secret 회전 ④ gate 프런트가 Keycloak 로그인 화면을 프록시(client 존재·PKCE 사전검사)
#          + 설치 realm 정리(1.2 PR-1.2-3a): 1.1.x 의 기본 시험 계정(poc-testuser, 비밀번호가 저장소에 공개돼 있었다)으로 로그인되지 않는다 ·
#            로그인 화면에 옛 제품명이 없다 — 기존 realm 은 scripts/upgrade/keycloak-realm-1.2.sh 가 걷어 낸다
#       ④′ gate 내부 세션 종료 API → Keycloak 관리 API(1.2: 서비스 계정 idem-session-manager 토큰이 통하는가 — ③ 은 idem-provisioner 를 본다.
#          Keycloak 26.8.2+ 는 두 client 에 client scope kc-admin-api 가, realm 에 mapper 허용 목록이 있어야 한다 — 기존 realm 은 scripts/upgrade/keycloak-realm-1.2.sh)
#       ⑤ Mock 본인확인 → registry 등록 라운드트립 ⑥ registry 이벤트 피드(Kafka 없는 상태 전파) ⑦ 코어 에디션이면 KR 전용 엔드포인트 404
#       ⑦b Handoff 브라우저 진입(1.1 코어 로그인 프런트: DIRECT 프로파일 → 진입 → MOCK → 발급 → 콜백 → verify → 재검증 409)
#       ⑧a 지표(1.1.1 G1-4): 네 앱 관리 주소의 /actuator/prometheus 200 + jvm 지표 — 1.0.x 는 레지스트리 미등록이라 404 였다
#       ⑧b 웹훅 서명 비밀 회전(1.1.1 G1-4): 기관 등록(webhookEndpoint) → rotate-secret(원문 1회) → 상태(봉인·지문, 원문 없음)
#       ⑧c 할당 관리·기관 목록 페이징(1.1.1 G1-3): 목록 봉투·검색 → 직접 할당 → 역할 생성(201|409) → 부여 → 회수 → 해제 → 없는 서비스 404
#       ⑨ 자체 발급 엔진(2.0 2g — gate 가 발급한다. issuer = gate 공개 URL, 경로 없이): Discovery · JWKS → 인가 코드(MOCK) → 토큰 · userinfo ·
#          refresh 회전과 재사용 탐지 → SSO → RP 가 시작하는 로그아웃(세션의 토큰 폐기) → 이용자 계정(아이디 · 비밀번호: 임시 비밀번호 → 첫 로그인 변경)
#          → 계정을 끄면 세션과 토큰이 끝난다 → 발급 엔진의 사건이 hub 의 감사에 남는다
#       ⑧ 감사 조회(관리 행위가 남는다) → 로그아웃
#
#   HUB_URL GATE_URL REGISTRY_URL IDEM_AUTHZ_URL   기본 localhost:8083/8081/8082/8086
#   HUB_MGMT_URL GATE_MGMT_URL REGISTRY_MGMT_URL IDEM_AUTHZ_MGMT_URL
#                                              actuator 주소 — 관리 포트를 분리한 배포(Helm, IDEM_MANAGEMENT_PORT=9090)에서 ① 헬스가 이 주소를 본다.
#                                              없으면 앱 주소와 같다(compose·로컬). 있으면 ②′ 는 앱 포트에 actuator 가 없음을 확인한다 (1.0.1 M7)
#   ISSUER                                     기본 $GATE_URL/realms/idem — Keycloak 프런트(②·④)의 issuer. Keycloak 을 걷어내는 PR(2h)에서 없어진다
#   OIDC_ISSUER                                기본 $GATE_URL — 자체 발급 엔진의 issuer(⑨). client_id 는 서비스 코드다
#   IDEM_HUB_ADMIN_BOOTSTRAP_PASSWORD              관리자(admin) 비밀번호 (S7). IDEM_ADMIN_PASSWORD 가 있으면 그것을 쓴다
#   IDEM_ADMIN_NEW_PASSWORD                    첫 로그인 비밀번호 변경이 요구되면 이 값으로(없으면 1회용 값을 만든다 — 다시 로그인할 수 없다)
#   IDEM_ADMIN_TOTP_SECRET                     이미 2단계 등록된 관리자면 그 비밀 (첫 로그인은 스크립트가 등록한다)
#   IDEM_REGISTRY_INTERNAL_API_KEY                       있으면 ⑥ 을 검사한다
#   IDEM_HUB_INTERNAL_SIG_SECRET               있으면 ④′ 를 검사한다 (hub ↔ gate 내부 서명 비밀 — 설치본의 그 값)
#   IDEM_EDITION                               core(기본) | kr
# ═══════════════════════════════════════════════════════════════════════════
set -euo pipefail

HUB_URL="${HUB_URL:-http://localhost:8083}"
GATE_URL="${GATE_URL:-http://localhost:8081}"
REGISTRY_URL="${REGISTRY_URL:-http://localhost:8082}"
IDEM_AUTHZ_URL="${IDEM_AUTHZ_URL:-http://localhost:8086}"
HUB_MGMT_URL="${HUB_MGMT_URL:-$HUB_URL}"
GATE_MGMT_URL="${GATE_MGMT_URL:-$GATE_URL}"
REGISTRY_MGMT_URL="${REGISTRY_MGMT_URL:-$REGISTRY_URL}"
IDEM_AUTHZ_MGMT_URL="${IDEM_AUTHZ_MGMT_URL:-$IDEM_AUTHZ_URL}"
ISSUER="${ISSUER:-$GATE_URL/realms/idem}"
OIDC_ISSUER="${OIDC_ISSUER:-$GATE_URL}"
SERVICE_CODE="${SERVICE_CODE:-SMOKE_RP}"
EDITION="${IDEM_EDITION:-core}"
CID="install-smoke-$(date +%s)"

ok()   { echo "  ✅ $*"; }
fail() { echo "  ❌ $*" >&2; exit 1; }
for t in curl jq python3; do command -v "$t" >/dev/null 2>&1 || fail "필요한 명령이 없습니다: $t"; done
LIB="$(cd "$(dirname "$0")/../lib" && pwd)"

echo "① 헬스 (actuator — 관리 포트를 분리한 배포는 *_MGMT_URL)"
for pair in "$HUB_URL|$HUB_MGMT_URL" "$GATE_URL|$GATE_MGMT_URL" "$REGISTRY_URL|$REGISTRY_MGMT_URL" "$IDEM_AUTHZ_URL|$IDEM_AUTHZ_MGMT_URL"; do
  u=${pair%%|*}; m=${pair#*|}
  st=$(curl -sf "$m/actuator/health" | jq -r '.status' 2>/dev/null || echo "DOWN")
  [ "$st" = "UP" ] && ok "$u UP$([ "$m" != "$u" ] && echo " (health: $m)")" || fail "$u 헬스 실패($m): $st"
done

echo "② Discovery (gate 프런트)"
disc=$(curl -sf "$GATE_URL/realms/idem/.well-known/openid-configuration") || fail "discovery 응답 없음"
iss=$(echo "$disc" | jq -r '.issuer')
[ "$iss" = "$ISSUER" ] && ok "issuer = $iss" || fail "issuer 불일치: $iss (기대 $ISSUER)"
for k in authorization_endpoint token_endpoint jwks_uri end_session_endpoint; do
  v=$(echo "$disc" | jq -r ".$k")
  case "$v" in "$ISSUER"/*) ok "$k = $v" ;; *) fail "$k 가 issuer 아래가 아님: $v" ;; esac
done
echo "$disc" | jq -e '.code_challenge_methods_supported | index("S256")' >/dev/null && ok "PKCE S256" || fail "code_challenge_methods_supported 에 S256 없음"

echo "②′ 관리자 로그인 (S7 — 관리 API 는 세션 + 2단계 뒤에 있다)"
code=$(curl -s -o /dev/null -w '%{http_code}' "$HUB_URL/api/v1/admin/agencies" -H 'X-Admin-Id: install-smoke')
[ "$code" = "401" ] && ok "무인증(종전 X-Admin-Id) 관리 API 는 401" || fail "무인증 관리 API 가 $code"
code=$(curl -s -o /dev/null -w '%{http_code}' "$HUB_URL/actuator/flyway")
if [ "$HUB_MGMT_URL" = "$HUB_URL" ]; then
  [ "$code" = "401" ] && ok "무인증 actuator 는 401" || fail "무인증 actuator 가 $code"
else
  case "$code" in 401|404) ok "앱 포트에 actuator 없음 ($code) — 관리 포트는 Service·Ingress 밖으로 나가지 않는다 (M7)";; *) fail "앱 포트의 actuator 가 $code";; esac
fi
export IDEM_ADMIN_PASSWORD="${IDEM_ADMIN_PASSWORD:-${IDEM_HUB_ADMIN_BOOTSTRAP_PASSWORD:-}}"
[ -n "$IDEM_ADMIN_PASSWORD" ] || fail "IDEM_HUB_ADMIN_BOOTSTRAP_PASSWORD(또는 IDEM_ADMIN_PASSWORD) 가 없다"
export IDEM_ADMIN_NEW_PASSWORD="${IDEM_ADMIN_NEW_PASSWORD:-Smoke-$(head -c 12 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c 12)-1}"
SID=$("$LIB/admin-login.sh") || fail "관리자 로그인 실패"
adm=(-H "Cookie: idemAdminSid=$SID" -H 'X-Requested-With: install-smoke' -H "X-Correlation-Id: $CID")
me=$(curl -sf "$HUB_URL/api/v1/admin/auth/me" "${adm[@]}") || fail "auth/me 실패"
[ "$(echo "$me" | jq -r .role)" = "SYSTEM_ADMIN" ] && ok "로그인 username=$(echo "$me" | jq -r .username) role=SYSTEM_ADMIN" || fail "역할 불일치: $me"
[ "$(echo "$me" | jq -r .mustChangePassword)" = "false" ] && ok "첫 로그인 비밀번호 변경 완료" || fail "비밀번호 변경 요구가 남아 있다: $me"
code=$(curl -s -o /dev/null -w '%{http_code}' -X PUT "$HUB_URL/api/v1/admin/tenants/SMOKE_T" -H "Cookie: idemAdminSid=$SID" -H 'Content-Type: application/json' -d '{"name":"x"}')
[ "$code" = "403" ] && ok "X-Requested-With 없는 쓰기는 403 (CSRF)" || fail "CSRF 헤더 없는 쓰기가 $code"

echo "③ OIDC_RP 프로파일 PUT → Keycloak client 프로비저닝"
body=$(cat <<JSON
{"schemaVersion":1,
 "service":{"code":"$SERVICE_CODE","name":"설치 스모크 RP","status":"ACTIVE"},
 "protocol":{"type":"OIDC_RP","oidc":{"redirectUris":["https://rp.example.org/callback"],"postLogoutRedirectUris":["https://rp.example.org/"]}},
 "policy":{"minAuthLevel":"L1","session":{"idleMinutes":20,"absoluteMinutes":240,"concurrent":1}}}
JSON
)
code=$(curl -s -o /tmp/smoke-put.json -w '%{http_code}' -X PUT "$HUB_URL/api/v1/admin/services/$SERVICE_CODE/profile" \
       -H 'Content-Type: application/json' "${adm[@]}" -d "$body")
[ "$code" = "200" ] || [ "$code" = "201" ] && ok "profile PUT $code" || fail "profile PUT $code: $(cat /tmp/smoke-put.json)"
status=$(curl -sf "$HUB_URL/api/v1/admin/services/$SERVICE_CODE/oidc-client" "${adm[@]}") || fail "oidc-client 조회 실패"
[ "$(echo "$status" | jq -r .clientId)" = "idem-svc-$SERVICE_CODE" ] && ok "clientId = idem-svc-$SERVICE_CODE" || fail "clientId 불일치: $status"
[ "$(echo "$status" | jq -r .provisioned)" = "true" ] && ok "Keycloak 에 client 있음(provisioned)" || fail "client 미프로비저닝: $status"
[ "$(echo "$status" | jq -r .issuer)" = "$ISSUER" ] && ok "client issuer = $ISSUER" || fail "client issuer 불일치: $status"
echo "$status" | jq -e '.redirectUris | index("https://rp.example.org/callback")' >/dev/null && ok "redirectUris 반영" || fail "redirectUris 미반영: $status"
secret=$(curl -sf -X POST "$HUB_URL/api/v1/admin/services/$SERVICE_CODE/oidc-client/secret" "${adm[@]}" | jq -r '.clientSecret')
[ -n "$secret" ] && [ "$secret" != "null" ] && [ ${#secret} -ge 16 ] && ok "client secret 회전 (길이 ${#secret})" || fail "secret 회전 실패"
OIDC_SECRET="$secret"   # ⑨ 가 같은 secret 으로 자체 발급 엔진의 토큰 엔드포인트를 부른다 (secret 하나가 두 길에서 통한다 — 2d-1)

echo "④ gate 프런트 → Keycloak 로그인 화면 (client 존재·PKCE 사전검사)"
challenge=$(head -c 32 /dev/urandom | base64 | tr '+/' '-_' | tr -d '=\n' | cut -c1-43)
auth_url="$GATE_URL/realms/idem/protocol/openid-connect/auth?client_id=idem-svc-$SERVICE_CODE&response_type=code&scope=openid&redirect_uri=https%3A%2F%2Frp.example.org%2Fcallback&state=smoke&code_challenge=$challenge&code_challenge_method=S256"
code=$(curl -s -o /tmp/smoke-auth.html -w '%{http_code}' "$auth_url")
[ "$code" = "200" ] && grep -qi "kc-form-login\|kc-login\|<form" /tmp/smoke-auth.html && ok "로그인 화면 200 (프록시)" || fail "auth 응답 $code (로그인 화면 아님): $(head -c 300 /tmp/smoke-auth.html)"
code=$(curl -s -o /dev/null -w '%{http_code}' "$GATE_URL/realms/idem/protocol/openid-connect/auth?client_id=idem-svc-$SERVICE_CODE&response_type=code&scope=openid&redirect_uri=https%3A%2F%2Frp.example.org%2Fcallback&state=smoke")
[ "$code" = "400" ] && ok "PKCE 없는 요청은 400" || fail "PKCE 없는 요청이 $code"
code=$(curl -s -o /dev/null -w '%{http_code}' "$GATE_URL/realms/idem/protocol/openid-connect/auth?client_id=not-idem&response_type=code&scope=openid&redirect_uri=https%3A%2F%2Frp.example.org%2Fcallback&state=smoke&code_challenge=$challenge&code_challenge_method=S256")
[ "$code" = "400" ] || [ "$code" = "403" ] && ok "Idem 이 만들지 않은 client 는 $code" || fail "타 client 요청이 $code"
# 설치 realm 에 기본 계정이 없다(1.2 PR-1.2-3a). 1.1.x 까지 realm import 에는 시험 계정 poc-testuser 가 들어 있었고 그 비밀번호가 저장소에
# 공개돼 있었다 — 어느 설치본에서나 그 계정으로 표준 로그인 화면을 지나 OIDC_RP 서비스에 들어갈 수 있었다. 그 계정·그 비밀번호로 로그인을
# 시도해 거부되는지 본다(계정이 없거나, 비활성이거나, 비밀번호가 바뀌었으면 200 = 로그인 화면이 다시 뜬다. 통하면 302 + code)
OLD_DEFAULT_USER="poc-testuser"; OLD_DEFAULT_PASSWORD='Test1234!'   # 1.1.x realm import 에 공개돼 있던 값 — 비밀이 아니다
code=$(curl -s -D /tmp/smoke-auth2.hdr -o /tmp/smoke-auth2.html -w '%{http_code}' "$auth_url")
action=$(python3 - /tmp/smoke-auth2.hdr /tmp/smoke-auth2.html /tmp/smoke-auth2.cookie <<'PY'
import html, re, sys
cookies = {}
for line in open(sys.argv[1], encoding='utf-8', errors='replace'):
    if line.lower().startswith('set-cookie:'):
        nv = line.split(':', 1)[1].strip().split(';', 1)[0]
        if '=' in nv:
            n, v = nv.split('=', 1)
            if v:
                cookies[n.strip()] = v
open(sys.argv[3], 'w', encoding='utf-8').write('; '.join(f'{k}={v}' for k, v in cookies.items()))
m = re.search(r'<form[^>]*id="kc-form-login"[^>]*action="([^"]+)"', open(sys.argv[2], encoding='utf-8', errors='replace').read())
print(html.unescape(m.group(1)) if m else '')
PY
)
[ "$code" = "200" ] && [ -n "$action" ] || fail "로그인 폼을 읽지 못했다(auth $code)"
# 폼 action 은 Keycloak 이 아는 공개 주소다 — 경로·쿼리만 떼어 이 스모크가 보는 gate 주소에 붙인다
code=$(curl -s -o /dev/null -D /tmp/smoke-login.hdr -w '%{http_code}' -X POST "$GATE_URL/${action#*://*/}" -H "Cookie: $(cat /tmp/smoke-auth2.cookie)" \
       --data-urlencode "username=$OLD_DEFAULT_USER" --data-urlencode "password=$OLD_DEFAULT_PASSWORD" -d 'credentialId=')
loc=$(tr -d '\r' < /tmp/smoke-login.hdr | awk -F': ' 'tolower($1) == "location" { print $2 }')
rm -f /tmp/smoke-auth2.hdr /tmp/smoke-auth2.html /tmp/smoke-auth2.cookie /tmp/smoke-login.hdr
if [ "$code" = "302" ] && [[ "$loc" == *"code="* ]]; then
  fail "기본 시험 계정 $OLD_DEFAULT_USER 로 로그인된다(1.1.x 의 공개된 비밀번호) — 운영 realm 에 기본 계정이 남아 있다. scripts/upgrade/keycloak-realm-1.2.sh 를 실행한다(④ 가 비활성화한다)"
elif [ "$code" = "200" ]; then
  ok "기본 시험 계정($OLD_DEFAULT_USER, 1.1.x 의 공개된 비밀번호)으로는 로그인되지 않는다"
else
  fail "기본 계정 로그인 시도가 예상 밖의 응답 $code (200 = 거부, 302 + code = 로그인됨)"
fi
if grep -q "OnePass" /tmp/smoke-auth.html; then
  fail "로그인 화면에 옛 제품명 OnePass 가 있다(realm 표시 이름) — scripts/upgrade/keycloak-realm-1.2.sh 를 실행한다(⑤)"
else
  ok "로그인 화면에 옛 제품명 없음"
fi

if [ -n "${IDEM_HUB_INTERNAL_SIG_SECRET:-}" ]; then
  echo "④′ gate 내부 세션 종료 API → Keycloak 관리 API (서비스 계정 idem-session-manager, 1.2)"
  # hub 가 단일 로그아웃 때 부르는 경로다. 없는 세션 ID 로 불러 Keycloak 까지 다녀오는지만 본다 — 관리 API 가 서비스 계정 토큰을 받으면
  # 404 → NOT_FOUND(204), 받지 않으면(Keycloak 26.8.2+ 에서 client scope kc-admin-api 누락) 401 → FAILED(502)
  lcid="$CID-slo"
  sig=$(SIG_SECRET="$IDEM_HUB_INTERNAL_SIG_SECRET" python3 -c 'import hashlib, hmac, os, sys, time
print(hmac.new(os.environ["SIG_SECRET"].encode(), f"{sys.argv[1]}:{int(time.time())}".encode(), hashlib.sha256).hexdigest())' "$lcid")
  nosid=$(python3 -c 'import uuid; print(uuid.uuid4())')
  code=$(curl -s -o /dev/null -D /tmp/smoke-slo.hdr -w '%{http_code}' -X POST "$GATE_URL/api/v1/internal/session/logout" \
         -H 'Content-Type: application/json' -H "X-Correlation-Id: $lcid" -H 'X-Internal-Caller: install-smoke' -H "X-Internal-Sig: $sig" \
         -d "{\"sid\":\"$nosid\"}")
  outcome=$(tr -d '\r' < /tmp/smoke-slo.hdr | awk -F': ' 'tolower($1) == "x-idp-logout-outcome" { print $2 }')
  if [ "$code" = "204" ] && [ "$outcome" = "NOT_FOUND" ]; then
    ok "없는 세션 종료 요청 204 (X-Idp-Logout-Outcome: NOT_FOUND) — 서비스 계정 토큰으로 Keycloak 관리 API 왕복"
  elif [ "$code" = "401" ]; then
    fail "gate 내부 세션 종료가 401 — 내부 서명이 맞지 않는다 (IDEM_HUB_INTERNAL_SIG_SECRET 이 gate 의 값과 같은지, 이 호스트와 gate 의 시계 차이가 60초 안인지)"
  else
    fail "gate 내부 세션 종료가 $code (outcome=${outcome:-없음}) — Keycloak 관리 API 가 idem-session-manager 토큰을 받지 않는다 (Keycloak 26.8.2+: client scope kc-admin-api — scripts/upgrade/keycloak-realm-1.2.sh)"
  fi
  code=$(curl -s -o /dev/null -w '%{http_code}' -X POST "$GATE_URL/api/v1/internal/session/logout" \
         -H 'Content-Type: application/json' -H "X-Correlation-Id: $lcid" -d "{\"sid\":\"$nosid\"}")
  [ "$code" = "401" ] && ok "서명 없는 내부 호출은 401" || fail "서명 없는 내부 호출이 $code"
else
  echo "④′ (IDEM_HUB_INTERNAL_SIG_SECRET 없음 — gate 내부 세션 종료 검사 생략)"
fi

echo "⑤ Mock 본인확인 → registry 등록 라운드트립"
h=(-H 'Content-Type: application/json' -H "X-Correlation-Id: $CID")
providers=$(curl -sf "$HUB_URL/api/v1/auth/providers" "${h[@]}") || fail "providers 조회 실패"
echo "$providers" | jq -e '[.[].code] | index("MOCK")' >/dev/null && ok "providers 에 MOCK" || fail "MOCK 제공자 없음 (IDEM_PLUGINS_MOCK_AUTH_ENABLED=true?): $providers"
init=$(curl -sf -X POST "$HUB_URL/api/v1/auth/providers/MOCK/initiate" "${h[@]}" -d '{"returnUrl":"https://fe.local/return","params":{"name":"smoke","phone":"01099998888"}}') || fail "MOCK initiate 실패"
tx=$(echo "$init" | jq -r .txId); [ -n "$tx" ] && [ "$tx" != "null" ] && ok "MOCK initiate txId=$tx" || fail "txId 없음: $init"
done_=$(curl -sf -X POST "$HUB_URL/api/v1/auth/providers/MOCK/complete" "${h[@]}" -d "{\"txId\":\"$tx\",\"params\":{}}") || fail "MOCK complete 실패"
qim=$(echo "$done_" | jq -r '.registration.qimUserId'); [ -n "$qim" ] && [ "$qim" != "null" ] && ok "registry 등록 qimUserId=$qim" || fail "registration 없음: $done_"
[ "$(echo "$done_" | jq -r '.identity.name')" = "smoke" ] && ok "identity.name 전달" || fail "identity 불일치: $done_"

if [ -n "${IDEM_REGISTRY_INTERNAL_API_KEY:-}" ]; then
  echo "⑥ registry 이벤트 피드 (Kafka 없는 상태 전파)"
  feed=$(curl -sf "$REGISTRY_URL/api/v1/internal/events?limit=5" -H "X-Internal-Api-Key: $IDEM_REGISTRY_INTERNAL_API_KEY" -H "X-Correlation-Id: $CID") || fail "이벤트 피드 실패"
  echo "$feed" | jq -e 'type == "array"' >/dev/null && ok "이벤트 피드 응답 (n=$(echo "$feed" | jq length))" || fail "이벤트 피드 형식: $feed"
else
  echo "⑥ (IDEM_REGISTRY_INTERNAL_API_KEY 없음 — 이벤트 피드 검사 생략)"
fi

if [ "$EDITION" = "core" ]; then
  echo "⑦ 코어 에디션: KR 전용 엔드포인트는 없다"
  code=$(curl -s -o /dev/null -w '%{http_code}' -X POST "$HUB_URL/api/v1/auth/nice/ci-check" "${h[@]}" -d '{"ci":"","mbrDvsnCd":"A101"}')
  [ "$code" = "404" ] && ok "/api/v1/auth/nice/ci-check 404" || fail "KR 엔드포인트가 $code"
fi

echo "⑦b Handoff 브라우저 진입 — 코어 로그인 프런트 (1.1): 진입 → MOCK 로그인 → 발급 → 콜백 → 서버 간 verify"
HO_CODE="${SERVICE_CODE}_HO"
body=$(cat <<JSON
{"schemaVersion":1,
 "service":{"code":"$HO_CODE","name":"설치 스모크 Handoff","status":"ACTIVE"},
 "protocol":{"type":"DIRECT","endpoints":{"callbackWhitelist":["https://agency.example.org/cb"]}},
 "identity":{"attributes":["name_masked"]},
 "policy":{"minAuthLevel":"L1"}}
JSON
)
code=$(curl -s -o /tmp/smoke-put-ho.json -w '%{http_code}' -X PUT "$HUB_URL/api/v1/admin/services/$HO_CODE/profile" -H 'Content-Type: application/json' "${adm[@]}" -d "$body")
[ "$code" = "200" ] || [ "$code" = "201" ] && ok "Handoff 프로파일 PUT $code" || fail "Handoff 프로파일 PUT $code: $(cat /tmp/smoke-put-ho.json)"
agency_key=$(curl -sf -X POST "$HUB_URL/api/v1/admin/agencies/$HO_CODE/rotate-key" "${adm[@]}" | jq -r '.newApiKey')
[ -n "$agency_key" ] && [ "$agency_key" != "null" ] && ok "기관 API 키 발급" || fail "rotate-key 실패"
jar=$(mktemp)
loc="$HUB_URL/api/v1/handoff/login?service=$HO_CODE&callback=https%3A%2F%2Fagency.example.org%2Fcb&provider=MOCK&state=smoke-state"
hops=0
while [ $hops -lt 6 ]; do
  hops=$((hops+1))
  resp=$(curl -s -o /tmp/smoke-login-body -w '%{http_code} %{redirect_url}' -b "$jar" -c "$jar" "$loc")
  code=${resp%% *}; next=${resp#* }
  case "$code" in
    302) [ -n "$next" ] || fail "302 인데 Location 없음 (hop $hops)"; case "$next" in "$HUB_URL"*) loc="$next"; continue;; *) loc="$next"; break;; esac;;
    *) fail "로그인 프런트 hop $hops 가 $code: $(head -c 400 /tmp/smoke-login-body)";;
  esac
done
case "$loc" in https://agency.example.org/cb\?ticketId=*) ok "콜백으로 복귀 ($hops hops)";; *) fail "콜백 복귀 아님: $loc";; esac
ticket=$(echo "$loc" | sed -n 's/.*[?&]ticketId=\([^&]*\).*/\1/p'); [ -n "$ticket" ] && ok "ticketId=$ticket" || fail "ticketId 없음: $loc"
echo "$loc" | grep -q 'state=smoke-state' && ok "state 되돌림" || fail "state 없음: $loc"
grep -q "feSessionId" "$jar" && ok "FE 세션 쿠키 발급 (feSessionId)" || fail "feSessionId 쿠키 없음"
ver=$(curl -s -o /tmp/smoke-verify.json -w '%{http_code}' -X POST "$HUB_URL/api/v1/handoff/verify" "${h[@]}" -H "X-Agency-Code: $HO_CODE" -H "X-Agency-Key: $agency_key" -d "{\"ticketId\":\"$ticket\"}")
[ "$ver" = "200" ] && ok "verify 200 state=$(jq -r .state /tmp/smoke-verify.json)" || fail "verify $ver: $(cat /tmp/smoke-verify.json)"
jq -e '.state | IN("APPROVED","GUEST")' /tmp/smoke-verify.json >/dev/null && ok "state 는 APPROVED/GUEST" || fail "state 이상: $(cat /tmp/smoke-verify.json)"
ver2=$(curl -s -o /tmp/smoke-verify2.json -w '%{http_code}' -X POST "$HUB_URL/api/v1/handoff/verify" "${h[@]}" -H "X-Agency-Code: $HO_CODE" -H "X-Agency-Key: $agency_key" -d "{\"ticketId\":\"$ticket\"}")
[ "$ver2" = "409" ] && grep -q 'E-IDO-102' /tmp/smoke-verify2.json && ok "재검증 409 E-IDO-102 (1회 소비, D-10)" || fail "재검증이 $ver2: $(cat /tmp/smoke-verify2.json)"
code=$(curl -s -o /tmp/smoke-login-bad -w '%{http_code}' "$HUB_URL/api/v1/handoff/login?service=$HO_CODE&callback=https%3A%2F%2Fevil.example.org%2Fcb")
[ "$code" = "403" ] && ok "화이트리스트 밖 콜백은 403 오류 화면" || fail "화이트리스트 밖 콜백이 $code"
rm -f "$jar"

echo "⑧a 지표 — /actuator/prometheus (네 앱, 1.1.1 G1-4)"
for pair in "$HUB_URL|$HUB_MGMT_URL" "$GATE_URL|$GATE_MGMT_URL" "$REGISTRY_URL|$REGISTRY_MGMT_URL" "$IDEM_AUTHZ_URL|$IDEM_AUTHZ_MGMT_URL"; do
  u=${pair%%|*}; m=${pair#*|}
  code=$(curl -s -o /tmp/smoke-prom -w '%{http_code}' "$m/actuator/prometheus")
  [ "$code" = "401" ] && [ "$u" = "$HUB_URL" ] && code=$(curl -s -o /tmp/smoke-prom -w '%{http_code}' "$m/actuator/prometheus" "${adm[@]}")   # 앱 포트에 같이 뜬 hub actuator 는 관리자 세션 뒤
  [ "$code" = "200" ] && grep -q '^jvm_memory_used_bytes' /tmp/smoke-prom && ok "$u /actuator/prometheus 200 (jvm_memory_used_bytes 있음)" || fail "$u /actuator/prometheus $code (1.0.x 미등록 결함 — 1.1.1 레지스트리 추가)"
done
grep -q '^audit_' /tmp/smoke-prom && ok "hub 지표에 audit_* 가 있다" || ok "hub 지표에 audit_* 는 아직 없다(해당 경로 미호출)"

echo "⑧b 웹훅 서명 비밀 회전 (1.1.1 G1-4 — 관리 API, KMS 봉인 저장, 원문 1회 노출)"
WH_CODE="${WH_CODE:-SMOKE_WH}"
body=$(cat <<JSON
{"agencyCode":"$WH_CODE","officialName":"설치 스모크 웹훅 기관","minAuthLevel":"L1","integrationType":"DIRECT",
 "callbackWhitelist":["https://wh.example.org/cb"],"webhookEndpoint":"https://wh.example.org/hook","webhookEnabled":true}
JSON
)
code=$(curl -s -o /tmp/smoke-wh.json -w '%{http_code}' -X POST "$HUB_URL/api/v1/admin/agencies" -H 'Content-Type: application/json' "${adm[@]}" -d "$body")
case "$code" in
  200|201) ok "웹훅 기관 등록 $code" ;;
  *) code=$(curl -s -o /tmp/smoke-wh.json -w '%{http_code}' -X PUT "$HUB_URL/api/v1/admin/agencies/$WH_CODE" -H 'Content-Type: application/json' "${adm[@]}" -d "$body")
     [ "$code" = "200" ] && ok "웹훅 기관 갱신(재실행) $code" || fail "웹훅 기관 등록·갱신 실패 $code: $(cat /tmp/smoke-wh.json)" ;;
esac
st=$(curl -sf "$HUB_URL/api/v1/admin/agencies/$WH_CODE/webhook" "${adm[@]}") || fail "웹훅 상태 조회 실패"
[ "$(echo "$st" | jq -r .configured)" = "true" ] && [ "$(echo "$st" | jq -r .webhookEnabled)" = "true" ] && ok "웹훅 설정 있음 (endpoint=$(echo "$st" | jq -r .endpointUrl))" || fail "웹훅 설정 없음: $st"
rot=$(curl -sf -X POST "$HUB_URL/api/v1/admin/agencies/$WH_CODE/webhook/rotate-secret" "${adm[@]}") || fail "서명 비밀 회전 실패"
sec=$(echo "$rot" | jq -r .signingSecret); fp=$(echo "$rot" | jq -r .fingerprint)
[ ${#sec} -ge 32 ] && [ ${#fp} -eq 8 ] && ok "서명 비밀 회전 (길이 ${#sec}, 지문 $fp)" || fail "회전 응답 이상: $rot"
exp=$(printf '%s' "$sec" | sha256sum | cut -c1-8)
[ "$fp" = "$exp" ] && ok "지문 = SHA-256(비밀) 앞 8자" || fail "지문 불일치: $fp != $exp"
st=$(curl -sf "$HUB_URL/api/v1/admin/agencies/$WH_CODE/webhook" "${adm[@]}") || fail "웹훅 상태 조회 실패"
[ "$(echo "$st" | jq -r .sealed)" = "true" ] && [ "$(echo "$st" | jq -r .fingerprint)" = "$fp" ] && ok "상태: 봉인됨 · 지문 일치 · 회전 시각 $(echo "$st" | jq -r .secretRotatedAt)" || fail "상태 이상: $st"
echo "$st" | grep -q "$sec" && fail "상태 응답에 비밀 원문이 있다" || ok "상태 응답에 원문 없음"
unset sec

echo "⑧c 할당 관리·기관 목록 페이징 (1.1.1 G1-3 — hub 관리 API → idem-authz, 테넌트 범위·감사)"
lst=$(curl -sf "$HUB_URL/api/v1/admin/agencies?page=0&size=1" "${adm[@]}") || fail "기관 목록(페이징) 조회 실패"
[ "$(echo "$lst" | jq -r .size)" = "1" ] && [ "$(echo "$lst" | jq '.items|length')" = "1" ] && [ "$(echo "$lst" | jq -r .total)" -ge 2 ] \
  && ok "기관 목록 봉투 {items,page,size,total} (총 $(echo "$lst" | jq -r .total), size=1 → 1건)" || fail "기관 목록 봉투 이상: $lst"
q=$(printf '%s' "$HO_CODE" | tr 'A-Z' 'a-z')   # 대소문자 무시 부분 일치
lst=$(curl -sf "$HUB_URL/api/v1/admin/agencies?q=$q&size=10" "${adm[@]}") || fail "기관 검색 실패"
echo "$lst" | jq -e --arg c "$HO_CODE" '[.items[].agencyCode] | index($c)' >/dev/null && ok "기관 검색 q=$q → $HO_CODE" || fail "기관 검색 결과에 $HO_CODE 없음: $(echo "$lst" | jq -c '[.items[].agencyCode]')"
AS_SVC="$HUB_URL/api/v1/admin/services/$HO_CODE"
AS_USER="smoke-user-$(date +%s)"
code=$(curl -s -o /tmp/smoke-asg.json -w '%{http_code}' -X POST "$AS_SVC/assignments" -H 'Content-Type: application/json' "${adm[@]}" -d "{\"qimUserId\":\"$AS_USER\",\"reason\":\"install-smoke\"}")
[ "$code" = "201" ] && [ "$(jq -r .status /tmp/smoke-asg.json)" = "ACTIVE" ] && ok "직접 할당 201 ($AS_USER, source=$(jq -r .source /tmp/smoke-asg.json))" || fail "직접 할당 $code: $(cat /tmp/smoke-asg.json)"
lst=$(curl -sf "$AS_SVC/assignments?page=0&size=50" "${adm[@]}") || fail "할당 목록 조회 실패"
echo "$lst" | jq -e --arg u "$AS_USER" '[.items[].qimUserId] | index($u)' >/dev/null && [ "$(echo "$lst" | jq -r .total)" -ge 1 ] && ok "할당 목록에 $AS_USER (총 $(echo "$lst" | jq -r .total), hasNext=$(echo "$lst" | jq -r .hasNext))" || fail "할당 목록 이상: $lst"
code=$(curl -s -o /tmp/smoke-role.json -w '%{http_code}' -X POST "$AS_SVC/roles" -H 'Content-Type: application/json' "${adm[@]}" -d '{"roleCode":"SMOKE_ROLE","name":"설치 스모크 역할","description":"install-smoke"}')
case "$code" in
  201) ok "역할 생성 201 SMOKE_ROLE" ;;
  409) grep -q 'E-IDO-128' /tmp/smoke-role.json && ok "역할 SMOKE_ROLE 은 이미 있음 (재실행, 409 E-IDO-128)" || fail "역할 생성 409 인데 코드 이상: $(cat /tmp/smoke-role.json)" ;;
  *) fail "역할 생성 $code: $(cat /tmp/smoke-role.json)" ;;
esac
roles=$(curl -sf "$AS_SVC/roles" "${adm[@]}") || fail "역할 카탈로그 조회 실패"
echo "$roles" | jq -e '[.[].roleCode] | index("SMOKE_ROLE")' >/dev/null && ok "역할 카탈로그에 SMOKE_ROLE ($(echo "$roles" | jq length)개)" || fail "역할 카탈로그 이상: $roles"
code=$(curl -s -o /tmp/smoke-grant.json -w '%{http_code}' -X POST "$AS_SVC/assignments/$AS_USER/roles" -H 'Content-Type: application/json' "${adm[@]}" -d '{"roleCode":"SMOKE_ROLE","reason":"install-smoke"}')
[ "$code" = "201" ] && ok "역할 부여 201" || fail "역할 부여 $code: $(cat /tmp/smoke-grant.json)"
ur=$(curl -sf "$AS_SVC/assignments/$AS_USER/roles" "${adm[@]}") || fail "사용자 역할 조회 실패"
echo "$ur" | jq -e '[.[] | select(.status=="ACTIVE") | .roleCode] | index("SMOKE_ROLE")' >/dev/null && ok "사용자 역할에 SMOKE_ROLE ACTIVE" || fail "사용자 역할 이상: $ur"
code=$(curl -s -o /tmp/smoke-revoke.json -w '%{http_code}' -X DELETE "$AS_SVC/assignments/$AS_USER/roles/SMOKE_ROLE?reason=install-smoke" "${adm[@]}")
[ "$code" = "204" ] && ok "역할 회수 204" || fail "역할 회수 $code: $(cat /tmp/smoke-revoke.json)"
code=$(curl -s -o /tmp/smoke-unassign.json -w '%{http_code}' -X DELETE "$AS_SVC/assignments/$AS_USER?reason=install-smoke" "${adm[@]}")
[ "$code" = "204" ] && ok "할당 해제 204" || fail "할당 해제 $code: $(cat /tmp/smoke-unassign.json)"
lst=$(curl -sf "$AS_SVC/assignments?page=0&size=50" "${adm[@]}") || fail "할당 목록 재조회 실패"
echo "$lst" | jq -e --arg u "$AS_USER" '[.items[] | select(.status=="ACTIVE") | .qimUserId] | index($u)' >/dev/null && fail "해제 뒤에도 $AS_USER 가 ACTIVE: $lst" || ok "해제 뒤 목록에 ACTIVE 로 없음"
code=$(curl -s -o /tmp/smoke-asg404.json -w '%{http_code}' "$HUB_URL/api/v1/admin/services/NO_SUCH_SVC_$$/assignments" "${adm[@]}")
[ "$code" = "404" ] && grep -q 'E-AGENCY-307' /tmp/smoke-asg404.json && ok "없는 서비스의 할당 목록 404 E-AGENCY-307" || fail "없는 서비스 할당 목록이 $code: $(cat /tmp/smoke-asg404.json)"

echo "⑨ 자체 발급 엔진 (2.0) — gate 가 표준 OIDC 토큰을 발급한다 (issuer = $OIDC_ISSUER)"
RP_CB="https://rp.example.org/callback"; RP_CB_ENC="https%3A%2F%2Frp.example.org%2Fcallback"
CLIENT_ID="$SERVICE_CODE"   # 자체 발급 엔진의 client 는 서비스 프로파일 그 자체다 — client_id 는 서비스 코드, secret 은 ③ 에서 회전한 것
disc=$(curl -sf "$GATE_URL/.well-known/openid-configuration") || fail "발급 엔진의 Discovery 응답 없음 (IDEM_GATE_ISSUER_ENABLED=true?)"
[ "$(echo "$disc" | jq -r .issuer)" = "$OIDC_ISSUER" ] && ok "issuer = $OIDC_ISSUER" || fail "issuer 불일치: $(echo "$disc" | jq -r .issuer) (기대 $OIDC_ISSUER)"
for k in authorization_endpoint token_endpoint jwks_uri userinfo_endpoint end_session_endpoint introspection_endpoint revocation_endpoint; do
  v=$(echo "$disc" | jq -r ".$k")
  case "$v" in "$OIDC_ISSUER"/*) ;; *) fail "$k 가 issuer 아래가 아님: $v" ;; esac
done
ok "엔드포인트 7개가 issuer 아래에 있다"
echo "$disc" | jq -e '(.code_challenge_methods_supported | index("S256")) != null and .backchannel_logout_supported == true' >/dev/null \
  && ok "PKCE S256 · Back-Channel Logout" || fail "Discovery 내용 이상: $disc"
ep() { echo "$disc" | jq -r ".$1"; }
kids=$(curl -sf "$(ep jwks_uri)" | jq -c '[.keys[].kid]') || fail "JWKS 응답 없음"
[ "$(echo "$kids" | jq length)" -ge 1 ] && ok "JWKS 에 서명 키 $(echo "$kids" | jq length)개" || fail "JWKS 가 비어 있다"

# 브라우저 흉내: gate · hub 안의 302 를 따라가다가 화면(200)이나 바깥 주소(RP)에서 멈춘다 → B_CODE · B_URL. 본문은 /tmp/smoke-oidc-body, 헤더는 /tmp/smoke-oidc-head
browse() {
  local jar=$1 loc=$2 hops=0 resp next
  while [ $hops -lt 12 ]; do
    hops=$((hops+1))
    resp=$(curl -s -o /tmp/smoke-oidc-body -D /tmp/smoke-oidc-head -w '%{http_code} %{redirect_url}' -b "$jar" -c "$jar" "$loc")
    B_CODE=${resp%% *}; next=${resp#* }
    case "$B_CODE" in
      302|303) [ -n "$next" ] || fail "$B_CODE 인데 Location 없음: $loc"
               case "$next" in "$GATE_URL"/*|"$HUB_URL"/*) loc="$next";; *) B_URL="$next"; return 0;; esac;;
      *) B_URL="$loc"; return 0;;
    esac
  done
  fail "리다이렉트가 12번을 넘었다: $loc"
}
qp() { echo "$1" | sed -n "s/.*[?&]$2=\([^&]*\).*/\1/p"; }   # 주소의 쿼리 값
pkce() {   # → PKCE_VERIFIER · PKCE_CHALLENGE
  PKCE_VERIFIER=$(python3 -c "import secrets; print(secrets.token_urlsafe(48))")
  PKCE_CHALLENGE=$(python3 -c "import sys,hashlib,base64; print(base64.urlsafe_b64encode(hashlib.sha256(sys.argv[1].encode()).digest()).rstrip(b'=').decode())" "$PKCE_VERIFIER")
}
authorize_url() {   # $1 state  $2 nonce
  echo "$(ep authorization_endpoint)?response_type=code&client_id=$CLIENT_ID&redirect_uri=$RP_CB_ENC&scope=openid&state=$1&nonce=$2&code_challenge=$PKCE_CHALLENGE&code_challenge_method=S256"
}
# 인가 요청 → 로그인 프런트. 인증 수단이 둘 이상이면 선택 화면이 나온다 — 거기서 $2 를 고른다. 끝나면 B_URL 은 그 수단의 화면이거나 RP 의 콜백이다
oidc_start() {   # $1 jar  $2 provider  $3 state  $4 nonce
  browse "$1" "$(authorize_url "$3" "$4")"
  case "$B_URL" in "$HUB_URL/api/v1/handoff/login/oidc?"*)
    [ "$B_CODE" = 200 ] || fail "로그인 프런트 진입이 $B_CODE: $(head -c 300 /tmp/smoke-oidc-body)"
    browse "$1" "$HUB_URL/api/v1/handoff/login/start?req=$(qp "$B_URL" req)&provider=$2";;
  esac
}
token() {   # 폼 필드들 → /tmp/smoke-oidc-token.json · T_CODE
  T_CODE=$(curl -s -o /tmp/smoke-oidc-token.json -w '%{http_code}' -u "$CLIENT_ID:$OIDC_SECRET" -X POST "$(ep token_endpoint)" "$@")
}
exchange() {   # $1 = RP 콜백 주소(code 가 들어 있다) → id_token · access_token · refresh_token 을 IDT · AT · RT 에
  local code; code=$(qp "$1" code); [ -n "$code" ] || fail "code 없음: $1"
  token --data-urlencode grant_type=authorization_code --data-urlencode "code=$code" --data-urlencode "redirect_uri=$RP_CB" --data-urlencode "code_verifier=$PKCE_VERIFIER"
  [ "$T_CODE" = 200 ] || fail "코드 교환 $T_CODE: $(cat /tmp/smoke-oidc-token.json)"
  IDT=$(jq -r .id_token /tmp/smoke-oidc-token.json); AT=$(jq -r .access_token /tmp/smoke-oidc-token.json); RT=$(jq -r '.refresh_token // empty' /tmp/smoke-oidc-token.json)
}
jwt_part() { python3 -c "import sys,base64,json; p=sys.argv[1].split('.')[int(sys.argv[2])]; print(json.dumps(json.loads(base64.urlsafe_b64decode(p+'='*(-len(p)%4)))))" "$1" "$2"; }
introspect() { curl -s -u "$CLIENT_ID:$OIDC_SECRET" -X POST "$(ep introspection_endpoint)" --data-urlencode "token=$1" | jq -r '.active'; }
until_inactive() {   # $1 token — 세션 종료는 hub 의 큐에서 gate 로 간다(5초 주기). 30초까지 기다린다 → WAITED
  for WAITED in $(seq 0 30); do [ "$(introspect "$1")" = false ] && return 0; sleep 1; done; return 1
}

# ⑨-1 MOCK 으로 로그인: 인가 코드 → 토큰 → userinfo → refresh 회전 · 재사용 탐지
jar=$(mktemp); pkce; nonce="n1-$RANDOM$RANDOM"
oidc_start "$jar" MOCK smoke-oidc-1 "$nonce"
case "$B_URL" in "$RP_CB?"*) ok "인가 요청 → 로그인 프런트 → MOCK → RP 콜백으로 복귀";; *) fail "RP 콜백 복귀 아님($B_CODE): $B_URL $(head -c 300 /tmp/smoke-oidc-body)";; esac
[ "$(qp "$B_URL" state)" = "smoke-oidc-1" ] && ok "state 되돌림" || fail "state 없음: $B_URL"
exchange "$B_URL"; ok "코드 교환 200 (client_secret_basic · PKCE)"
claims=$(jwt_part "$IDT" 1); kid=$(jwt_part "$IDT" 0 | jq -r .kid)
echo "$kids" | jq -e --arg k "$kid" 'index($k) != null' >/dev/null && ok "id_token 의 kid 가 JWKS 에 있다" || fail "kid $kid 가 JWKS 에 없다: $kids"
echo "$claims" | jq -e --arg iss "$OIDC_ISSUER" --arg aud "$CLIENT_ID" --arg n "$nonce" \
  '.iss == $iss and ([.aud] | flatten | index($aud)) != null and .nonce == $n and (.sub | length) > 0 and (.sid | length) > 0' >/dev/null \
  && ok "id_token: iss · aud · nonce · sub · sid" || fail "id_token 클레임 이상: $claims"
ui=$(curl -s -o /tmp/smoke-oidc-ui.json -w '%{http_code}' -H "Authorization: Bearer $AT" "$(ep userinfo_endpoint)")
[ "$ui" = 200 ] && [ "$(jq -r .sub /tmp/smoke-oidc-ui.json)" = "$(echo "$claims" | jq -r .sub)" ] && ok "userinfo 200 — sub 가 id_token 과 같다" || fail "userinfo $ui: $(cat /tmp/smoke-oidc-ui.json)"
[ "$(introspect "$AT")" = true ] && ok "introspect: access token 이 살아 있다" || fail "introspect 가 active 가 아니다"
# 요청 주소(2e-4b): 틀린 secret 으로, 지어낸 X-Forwarded-For 를 달고 한 번 부른다. 그 실패가 감사에 남을 때의 주소를 ⑨-4 에서 본다
c=$(curl -s -o /dev/null -w '%{http_code}' -u "$CLIENT_ID:wrong-$RANDOM$RANDOM" -H 'X-Forwarded-For: 203.0.113.77' -X POST "$(ep token_endpoint)" --data-urlencode grant_type=authorization_code --data-urlencode code=none)
[ "$c" = 401 ] && ok "틀린 client secret 은 401" || fail "틀린 client secret 이 $c"
[ -n "$RT" ] || fail "refresh token 이 없다: $(jq -c keys /tmp/smoke-oidc-token.json)"
token --data-urlencode grant_type=refresh_token --data-urlencode "refresh_token=$RT"
[ "$T_CODE" = 200 ] || fail "refresh $T_CODE: $(cat /tmp/smoke-oidc-token.json)"
at2=$(jq -r .access_token /tmp/smoke-oidc-token.json); rt2=$(jq -r .refresh_token /tmp/smoke-oidc-token.json)
[ -n "$rt2" ] && [ "$rt2" != "$RT" ] && ok "refresh 200 — refresh token 이 회전했다" || fail "refresh token 이 회전하지 않았다"
token --data-urlencode grant_type=refresh_token --data-urlencode "refresh_token=$RT"
[ "$T_CODE" = 400 ] && [ "$(jq -r .error /tmp/smoke-oidc-token.json)" = invalid_grant ] && ok "물러난 refresh token 을 다시 내면 400 invalid_grant" || fail "물러난 refresh token 이 $T_CODE: $(cat /tmp/smoke-oidc-token.json)"
[ "$(introspect "$at2")" = false ] && ok "재사용 탐지 — 그 로그인이 받은 토큰이 모두 폐기됐다" || fail "재사용 뒤에도 토큰이 살아 있다"

# ⑨-2 SSO 와 RP 가 시작하는 로그아웃
pkce; browse "$jar" "$(authorize_url smoke-oidc-2 "n2-$RANDOM")"
case "$B_URL" in "$RP_CB?"*) ok "두 번째 인가 요청은 화면 없이 복귀 (SSO)";; *) fail "SSO 가 아니다($B_CODE): $B_URL";; esac
exchange "$B_URL"
browse "$jar" "$(ep end_session_endpoint)?id_token_hint=$IDT&post_logout_redirect_uri=https%3A%2F%2Frp.example.org%2F&state=smoke-bye"
case "$B_URL" in "https://rp.example.org/?"*state=smoke-bye*) ok "RP 가 시작한 로그아웃 → post_logout_redirect_uri 로 복귀";; *) fail "로그아웃 복귀 아님($B_CODE): $B_URL $(head -c 300 /tmp/smoke-oidc-body)";; esac
until_inactive "$AT" && ok "로그아웃 뒤 그 세션의 토큰 폐기 (${WAITED}s)" || fail "로그아웃 30초 뒤에도 토큰이 살아 있다"
pkce; browse "$jar" "$(authorize_url smoke-oidc-3 "n3-$RANDOM")"
case "$B_URL" in "$HUB_URL/api/v1/handoff/login/oidc?"*) ok "로그아웃 뒤의 인가 요청은 다시 로그인 화면";; *) fail "로그아웃 뒤에도 화면 없이 지나간다($B_CODE): $B_URL";; esac
rm -f "$jar"

# ⑨-3 이용자 계정(아이디 · 비밀번호)으로 로그인: 임시 비밀번호 → 첫 로그인 변경 → 토큰. 계정을 끄면 세션과 토큰이 끝난다
curl -sf "$HUB_URL/api/v1/auth/providers" | jq -e '[.[].code] | index("LOCAL_PASSWORD") != null' >/dev/null \
  && ok "providers 에 LOCAL_PASSWORD" || fail "LOCAL_PASSWORD 인증 수단 없음 (IDEM_HUB_LOCAL_LOGIN_ENABLED=true?)"
lu="smoke$(date +%s)"
c=$(curl -s -o /tmp/smoke-la.json -w '%{http_code}' -X POST "$HUB_URL/api/v1/admin/local-accounts" -H 'Content-Type: application/json' "${adm[@]}" -d "{\"username\":\"$lu\",\"displayName\":\"설치 스모크\"}")
[ "$c" = 201 ] && ok "이용자 계정 생성 ($lu)" || fail "이용자 계정 생성 $c: $(cat /tmp/smoke-la.json)"
la_id=$(jq -r .account.accountId /tmp/smoke-la.json); la_tmp=$(jq -r .temporaryPassword /tmp/smoke-la.json); rm -f /tmp/smoke-la.json
la_new="Sm0ke-$(head -c 12 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c 12)-x"
jar=$(mktemp); pkce; nonce="n4-$RANDOM$RANDOM"
oidc_start "$jar" LOCAL_PASSWORD smoke-oidc-4 "$nonce"
case "$B_URL" in "$HUB_URL/api/v1/handoff/login/local?"*) [ "$B_CODE" = 200 ] && ok "아이디 · 비밀번호 화면" || fail "아이디 · 비밀번호 화면이 $B_CODE";; *) fail "아이디 · 비밀번호 화면이 아니다($B_CODE): $B_URL";; esac
ltx=$(qp "$B_URL" tx)
# 로그인을 그 브라우저에 묶는 쿠키 — Secure 라서 http 주소에서는 curl 의 쿠키 통에 남지 않을 수 있다. 헤더에서 꺼내 직접 싣는다
lck=$(grep -i '^set-cookie: idemLocalLogin=' /tmp/smoke-oidc-head | head -1 | sed 's/^[^=]*=\([^;]*\).*/\1/' | tr -d '\r')
[ -n "$lck" ] || fail "로그인을 브라우저에 묶는 쿠키(idemLocalLogin)가 없다"
lpost() { curl -s -o /tmp/smoke-oidc-body -w '%{http_code}' -H "Cookie: idemLocalLogin=$lck" -X POST "$HUB_URL/api/v1/handoff/login/local/$1" "${@:2}"; }
c=$(lpost password --data-urlencode "tx=$ltx" --data-urlencode "username=$lu" --data-urlencode "password=x$la_tmp")
grep -q 'name="password"' /tmp/smoke-oidc-body && ok "틀린 비밀번호는 같은 화면으로 ($c)" || fail "틀린 비밀번호의 응답이 이상하다($c): $(head -c 300 /tmp/smoke-oidc-body)"
c=$(lpost password --data-urlencode "tx=$ltx" --data-urlencode "username=$lu" --data-urlencode "password=$la_tmp")
grep -q 'name="newPassword"' /tmp/smoke-oidc-body && ok "임시 비밀번호 → 비밀번호 변경 화면 ($c)" || fail "비밀번호 변경 화면이 아니다($c): $(head -c 300 /tmp/smoke-oidc-body)"
c=$(lpost change-password --data-urlencode "tx=$ltx" --data-urlencode "newPassword=$la_new" --data-urlencode "confirmPassword=$la_new")
next=$(python3 -c "import sys,re,html; m=re.search(r'http-equiv=\"refresh\" content=\"0;url=([^\"]+)\"', open(sys.argv[1], encoding='utf-8').read()); print(html.unescape(m.group(1)) if m else '')" /tmp/smoke-oidc-body)
[ -n "$next" ] && ok "비밀번호 변경 → 로그인 프런트로 이어 간다" || fail "비밀번호 변경 뒤의 응답이 이상하다($c): $(head -c 300 /tmp/smoke-oidc-body)"
browse "$jar" "$next"
case "$B_URL" in "$RP_CB?"*) ok "RP 콜백으로 복귀";; *) fail "RP 콜백 복귀 아님($B_CODE): $B_URL $(head -c 300 /tmp/smoke-oidc-body)";; esac
exchange "$B_URL"; claims=$(jwt_part "$IDT" 1)
echo "$claims" | jq -e --arg n "$nonce" '.nonce == $n and (.amr | index("LOCAL_PASSWORD")) != null' >/dev/null && ok "id_token: amr 에 LOCAL_PASSWORD, acr=$(echo "$claims" | jq -r .acr)" || fail "id_token 클레임 이상: $claims"
c=$(curl -s -o /tmp/smoke-la.json -w '%{http_code}' -X PUT "$HUB_URL/api/v1/admin/local-accounts/$la_id" -H 'Content-Type: application/json' "${adm[@]}" -d '{"status":"DISABLED"}')
[ "$c" = 200 ] && [ "$(jq -r .status /tmp/smoke-la.json)" = DISABLED ] && ok "이용자 계정 사용 중지" || fail "계정 사용 중지 $c: $(cat /tmp/smoke-la.json)"
until_inactive "$AT" && ok "계정을 끄면 그 계정의 세션과 토큰이 끝난다 (${WAITED}s)" || fail "계정을 끈 지 30초 뒤에도 토큰이 살아 있다"
rm -f "$jar" /tmp/smoke-la.json /tmp/smoke-oidc-body /tmp/smoke-oidc-head /tmp/smoke-oidc-token.json /tmp/smoke-oidc-ui.json

# ⑨-4 발급 엔진의 사건이 hub 의 감사에 남는다 (gate 의 줄 → hub, 5초 주기)
for i in $(seq 1 30); do
  audit=$(curl -sf "$HUB_URL/api/v1/admin/audit?category=OIDC&size=50" "${adm[@]}") || fail "감사(OIDC) 조회 실패"
  echo "$audit" | jq -e '[.items[].action] | (index("OIDC_TOKEN_ISSUED") != null and index("OIDC_REFRESH_TOKEN_REUSED") != null and index("OIDC_SESSION_TOKENS_REVOKED") != null and index("OIDC_CLIENT_AUTH_FAILED") != null)' >/dev/null && break
  sleep 1
done
for a in OIDC_TOKEN_ISSUED OIDC_REFRESH_TOKEN_REUSED OIDC_SESSION_TOKENS_REVOKED; do
  echo "$audit" | jq -e --arg a "$a" '[.items[].action] | index($a) != null' >/dev/null && ok "감사에 $a" || fail "감사에 $a 없음: $(echo "$audit" | jq -c '[.items[].action] | unique')"
done
caf=$(echo "$audit" | jq -c '[.items[] | select(.action == "OIDC_CLIENT_AUTH_FAILED") | (.sourceIp // "")]')
echo "$caf" | jq -e '(length >= 1) and all(.[]; . != "" and . != "203.0.113.77")' >/dev/null \
  && ok "감사에 OIDC_CLIENT_AUTH_FAILED — 남은 주소는 지어낸 X-Forwarded-For 가 아니다 ($(echo "$caf" | jq -r '.[0]'))" || fail "client 인증 실패의 감사 주소가 이상하다(지어낸 값이면 203.0.113.77): $caf"

echo "⑧ 감사 조회 → 로그아웃"
sleep 1   # 감사 발행은 비동기
audit=$(curl -sf "$HUB_URL/api/v1/admin/audit?category=ADMIN&size=50" "${adm[@]}") || fail "감사 조회 실패"
for a in ADMIN_LOGIN_SUCCESS ADMIN_PASSWORD_CHANGED ADMIN_ACCESS_DENIED ASSIGNMENT_GRANTED ROLE_GRANTED ASSIGNMENT_REVOKED; do
  echo "$audit" | jq -e --arg a "$a" '[.items[].action] | index($a)' >/dev/null && ok "감사에 $a" || fail "감사에 $a 없음: $(echo "$audit" | jq -c '[.items[].action]')"
done
audit=$(curl -sf "$HUB_URL/api/v1/admin/audit?agencyCode=$SERVICE_CODE&size=50" "${adm[@]}") || fail "감사(기관) 조회 실패"
[ "$(echo "$audit" | jq -r .total)" -ge 1 ] && ok "기관 $SERVICE_CODE 의 관리 행위가 감사에 있다 (n=$(echo "$audit" | jq -r .total))" || fail "기관 관리 행위 감사 없음"
code=$(curl -s -o /dev/null -w '%{http_code}' -X POST "$HUB_URL/api/v1/admin/auth/logout" "${adm[@]}")
[ "$code" = "204" ] && ok "로그아웃 204" || fail "로그아웃 $code"
code=$(curl -s -o /dev/null -w '%{http_code}' "$HUB_URL/api/v1/admin/auth/me" "${adm[@]}")
[ "$code" = "401" ] && ok "로그아웃 뒤 세션은 401" || fail "로그아웃 뒤 세션이 $code"

echo "설치본 스모크 통과 — hub=$HUB_URL gate=$GATE_URL registry=$REGISTRY_URL authz=$IDEM_AUTHZ_URL issuer=$OIDC_ISSUER (Keycloak 프런트 $ISSUER)"
