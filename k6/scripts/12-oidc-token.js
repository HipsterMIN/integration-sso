/**
 * 12 | 표준 OIDC(OIDC_RP) 로그인 — 자체 발급 엔진(gate) + hub 로그인 프런트, 토큰 교환 p95
 *
 * 기관 RP 가 하는 Authorization Code + PKCE(S256) 흐름을 브라우저 없이 그대로 한다 (2.0 — 발급은 gate 가 한다. issuer = gate 공개 URL, 경로 없이):
 *   ① GET  {gate}/oauth2/authorize?client_id=<서비스 코드>&code_challenge…  → 302 hub 로그인 프런트(…/login/oidc?req=) → 인증 수단 선택(MOCK)
 *   ② GET  hub …/login/continue?req=&mockTxId= (+ VU 마다 다른 사람)        → 본인확인 완료 · 회원 확정 · 세션 → 302 gate /oidc/login/callback
 *        → gate 가 로그인 결과를 받아 인가 요청을 이어 간다                  → 302 redirect_uri?code=
 *   ③ POST {gate}/oauth2/token (code + code_verifier, client_secret_basic)   → 200 토큰 ★ (hub 재판정 포함)
 *   ④ GET  {gate}/userinfo (Bearer)                                          → sub
 *   ⑤ GET  {gate}/connect/logout?id_token_hint= — 세션 정리, 측정 제외
 *
 * 인증 수단은 설치 검증용 Mock 본인확인이다(IDEM_PLUGINS_MOCK_AUTH_ENABLED=true) — 재려는 것은 발급 엔진과 hub 의 판정이지 인증 수단이 아니다.
 * 아이디 · 비밀번호 수단은 로그인마다 PBKDF2(31만 회)를 한 번 한다 — 그 값은 이 시나리오에 들어 있지 않다.
 *
 * 부하: 0→5 VU(30s) → 5(60s) → 5→10(30s) → 10(60s) → 0(20s), 약 3분 20초.
 *
 * 환경변수: GATE_URL(기본 http://localhost:8081) GATE_PUBLIC_URL · HUB_URL(http://localhost:8083) HUB_PUBLIC_URL(리다이렉트가 공개 주소로 오면 바꿔 친다)
 *          OIDC_CLIENT_ID(PERF_RP — 서비스 코드) OIDC_CLIENT_SECRET(export) OIDC_REDIRECT_URI(https://rp.example.org/callback — 프로파일 redirectUris)
 *          OIDC_LOGOUT=false 면 ⑤ 생략
 *
 * 전제: 부하 발생기가 한 주소이면 주소당 요청 한도에 걸릴 수 있다 — gate 발급 엔드포인트(기본 100/초 · 3000/분, IDEM_GATE_ISSUER_RL_*)와
 *       hub 로그인 프런트(100/초 · 3000/분, IDEM_HUB_AUTH_RL_*). 이 부하(10 VU)는 기본값 안이다. 기관 한도(limits.tps)는 그대로 둔다.
 */

import http from 'k6/http';
import crypto from 'k6/crypto';
import encoding from 'k6/encoding';
import { check, sleep } from 'k6';
import { Trend, Counter } from 'k6/metrics';
import { queryParam, parseJson, enc, identityFor } from '../lib/idem.js';

const strip = (u) => (u || '').replace(/\/+$/, '');
const GATE_URL        = strip(__ENV.GATE_URL || 'http://localhost:8081');
const GATE_PUBLIC_URL = strip(__ENV.GATE_PUBLIC_URL || GATE_URL);
const HUB_URL         = strip(__ENV.HUB_URL || __ENV.BASE_URL || 'http://localhost:8083');
const HUB_PUBLIC_URL  = strip(__ENV.HUB_PUBLIC_URL || HUB_URL);
const CLIENT_ID       = __ENV.OIDC_CLIENT_ID || 'PERF_RP';
const CLIENT_SECRET   = __ENV.OIDC_CLIENT_SECRET || '';
const REDIRECT_URI    = __ENV.OIDC_REDIRECT_URI || 'https://rp.example.org/callback';
const LOGOUT          = (__ENV.OIDC_LOGOUT || 'true') !== 'false';

const authorizeTrend = new Trend('oidc_authorize_duration', true);   // ① 인가 요청 → 인증 수단을 고르기까지 (gate 의 요청 검사 · hub 의 로그인 요청 등록)
const loginTrend     = new Trend('oidc_login_duration', true);       // ② 본인확인 완료 → code (hub 의 회원 확정 · 세션 · 정책 판정, gate 의 인가 코드)
const tokenTrend     = new Trend('oidc_token_duration', true);       // ③ 토큰 교환 ★ (gate 의 서명 · 저장 + hub 재판정)
const userinfoTrend  = new Trend('oidc_userinfo_duration', true);    // ④ userinfo (hub 재판정)
const e2eTrend       = new Trend('oidc_e2e_duration', true);         // ①~④
const tokenDenied    = new Counter('oidc_token_denied_total');       // 400 invalid_grant / 429 / 503

export const options = {
  scenarios: {
    rp_login: {
      executor: 'ramping-vus',
      startVUs: 0,
      stages: [
        { duration: '30s', target: 5  },
        { duration: '60s', target: 5  },
        { duration: '30s', target: 10 },
        { duration: '60s', target: 10 },
        { duration: '20s', target: 0  },
      ],
      gracefulRampDown: '10s',
    },
  },
  thresholds: {
    'oidc_token_duration':    ['p(95)<2000'],   // SLO: 토큰 교환 p95 < 2s
    'oidc_login_duration':    ['p(95)<3000'],
    'oidc_e2e_duration':      ['p(95)<5000'],
    'oidc_token_denied_total': ['count<1'],
    'http_req_failed':        ['rate<0.01'],
    'checks':                 ['rate>0.99'],
  },
};

export function setup() {
  if (!CLIENT_SECRET) {
    throw new Error('OIDC_CLIENT_SECRET 가 필요하다 — scripts/perf/run-k6.sh 가 시험 서비스의 secret 을 내서 넘긴다');
  }
  const d = http.get(`${GATE_URL}/.well-known/openid-configuration`);
  const doc = parseJson(d);
  if (d.status !== 200 || !doc || doc.issuer !== GATE_PUBLIC_URL) {
    throw new Error(`자체 발급 엔진의 Discovery 가 이상하다(${d.status}, issuer=${doc && doc.issuer}) — IDEM_GATE_ISSUER_ENABLED=true 인지, GATE_PUBLIC_URL 이 issuer 와 같은지 본다`);
  }
}

/** 공개 주소로 온 Location 을 부하 대상 주소로 */
function rebase(url) {
  if (!url) return url;
  if (GATE_PUBLIC_URL !== GATE_URL && url.indexOf(GATE_PUBLIC_URL) === 0) return GATE_URL + url.substring(GATE_PUBLIC_URL.length);
  if (HUB_PUBLIC_URL !== HUB_URL && url.indexOf(HUB_PUBLIC_URL) === 0) return HUB_URL + url.substring(HUB_PUBLIC_URL.length);
  return url;
}

/**
 * 한 반복 = 새 브라우저. 쿠키는 응답에서 읽어 직접 싣는다 — Secure 쿠키를 http 대상에도 보내야 하고(k6 의 쿠키 통은 보내지 않는다),
 * gate 와 hub 의 쿠키 이름은 겹치지 않는다.
 */
function browser() {
  const jar = {};
  const get = (url, tags, expected) => {
    const names = Object.keys(jar);
    const res = http.get(rebase(url), {
      jar: new http.CookieJar(), redirects: 0, tags,
      headers: names.length ? { Cookie: names.map((n) => `${n}=${jar[n]}`).join('; ') } : {},
      responseCallback: http.expectedStatuses(...expected),
    });
    Object.keys(res.cookies || {}).forEach((n) => {
      const arr = res.cookies[n];
      if (arr && arr.length > 0) { if (arr[0].value) jar[n] = arr[0].value; else delete jar[n]; }
    });
    return res;
  };
  return { get };
}
const within = (url) => !!url && (url.indexOf(GATE_PUBLIC_URL + '/') === 0 || url.indexOf(HUB_PUBLIC_URL + '/') === 0
  || url.indexOf(GATE_URL + '/') === 0 || url.indexOf(HUB_URL + '/') === 0);

export default function () {
  const b = browser();
  const identity  = identityFor(__VU);
  const verifier  = crypto.hexEncode(crypto.randomBytes(32));
  const challenge = crypto.sha256(verifier, 'base64rawurl');
  const state     = crypto.hexEncode(crypto.randomBytes(8));
  const nonce     = crypto.hexEncode(crypto.randomBytes(8));
  const t0 = Date.now();

  // ① 인가 요청 → hub 로그인 프런트 → 인증 수단(MOCK)을 고른다 → continue 주소
  let spent = 0;
  let r = b.get(`${GATE_URL}/oauth2/authorize?client_id=${enc(CLIENT_ID)}&response_type=code&scope=openid&redirect_uri=${enc(REDIRECT_URI)}`
              + `&state=${state}&nonce=${nonce}&code_challenge=${challenge}&code_challenge_method=S256`, { endpoint: 'oidc_authorize' }, [302]);
  spent += r.timings.duration;
  let loc = r.headers['Location'] || '';
  if (r.status === 302 && loc.indexOf('/api/v1/handoff/login/oidc?') > 0) {
    r = b.get(loc, { endpoint: 'oidc_login_entry' }, [200, 302]);
    spent += r.timings.duration;
    if (r.status === 200) {   // 인증 수단이 둘 이상 — 선택 화면. 이용자가 MOCK 을 고른다
      r = b.get(`${HUB_URL}/api/v1/handoff/login/start?req=${enc(queryParam(loc, 'req'))}&provider=MOCK`, { endpoint: 'oidc_login_start' }, [302]);
      spent += r.timings.duration;
    }
    loc = r.headers['Location'] || '';
  }
  authorizeTrend.add(spent);
  if (!check(r, { 'authorize: → MOCK continue (302)': () => r.status === 302 && loc.indexOf('/api/v1/handoff/login/continue?') > 0 && loc.indexOf('mockTxId=') > 0 })) { sleep(1); return; }

  // ② 본인확인 완료(VU 마다 다른 사람) → gate 콜백 → 인가 요청 재개 → redirect_uri?code=
  spent = 0;
  loc = `${loc}&name=${enc(identity.name)}&phone=${enc(identity.phone)}&birthDate=${enc(identity.birthDate)}`;
  let hops = 0;
  do {
    r = b.get(loc, { endpoint: 'oidc_login' }, [302]);
    spent += r.timings.duration;
    loc = r.headers['Location'] || '';
    hops += 1;
  } while (r.status === 302 && within(loc) && hops < 6);
  loginTrend.add(spent);
  const code = queryParam(loc, 'code');
  if (!check(r, {
    'login: 302 to redirect_uri with code': () => r.status === 302 && loc.indexOf(REDIRECT_URI) === 0 && !!code,
    'login: state echoed':                   () => queryParam(loc, 'state') === state,
  })) { sleep(1); return; }

  // ③ 토큰 교환 ★ — gate 가 코드를 확인하고 hub 에 다시 묻는다(세션 · 정책), 서명하고 저장한다
  const basic = 'Basic ' + encoding.b64encode(`${enc(CLIENT_ID)}:${enc(CLIENT_SECRET)}`);
  const t = http.post(`${GATE_URL}/oauth2/token`, { grant_type: 'authorization_code', code, redirect_uri: REDIRECT_URI, code_verifier: verifier }, {
    jar: new http.CookieJar(), headers: { Authorization: basic }, tags: { endpoint: 'oidc_token' },
    responseCallback: http.expectedStatuses(200, 400, 429, 503),
  });
  tokenTrend.add(t.timings.duration);
  const tok = parseJson(t);
  if (t.status !== 200) tokenDenied.add(1);
  if (!check(t, {
    'token: 200':               (res) => res.status === 200,
    'token: id_token present':  () => !!tok && typeof tok.id_token === 'string',
  })) { sleep(1); return; }

  // ④ userinfo
  const u = http.get(`${GATE_URL}/userinfo`, {
    jar: new http.CookieJar(), headers: { Authorization: `Bearer ${tok.access_token}` }, tags: { endpoint: 'oidc_userinfo' },
  });
  userinfoTrend.add(u.timings.duration);
  const ui = parseJson(u);
  check(u, {
    'userinfo: 200':         (res) => res.status === 200,
    'userinfo: sub present': () => !!ui && typeof ui.sub === 'string' && ui.sub.length > 0,
  });
  e2eTrend.add(Date.now() - t0);

  // ⑤ 로그아웃 (측정 제외) — 그 브라우저의 hub 세션을 끝낸다. 세션이 쌓이지 않게
  if (LOGOUT) {
    loc = `${GATE_URL}/connect/logout?id_token_hint=${enc(tok.id_token)}`;
    hops = 0;
    do {
      r = b.get(loc, { endpoint: 'oidc_logout' }, [200, 302]);
      loc = r.headers['Location'] || '';
      hops += 1;
    } while (r.status === 302 && within(loc) && hops < 6);
  }

  sleep(0.3 + Math.random() * 0.4);
}
