import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { get, post, put } from '../lib/api';
import {
  SELECTABLE_STATUSES, accountPath, isLocked, toCreateBody, toUpdateBody, validateDisplayName, validateUsername,
} from '../lib/localAccounts';
import type { LocalAccountStatus, LocalAccountView } from '../lib/types';
import { Alert, ErrorBox, Field, Secret, Section, fmt } from '../ui';

/** 2.0 (PR-2.0-2f-3): 이용자용 아이디 · 비밀번호 계정 — 전역 SYSTEM_ADMIN 만. 관리자 계정 화면과 같은 모양이다 */
export function LocalAccounts() {
  const [list, setList] = useState<LocalAccountView[] | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [created, setCreated] = useState<{ username: string; temporaryPassword: string } | null>(null);
  const [username, setUsername] = useState('');
  const [displayName, setDisplayName] = useState('');
  const [busy, setBusy] = useState(false);

  const load = useCallback(() => get<LocalAccountView[]>(accountPath()).then(setList).catch(setError), []);
  useEffect(() => { void load(); }, [load]);

  const create = async (e: FormEvent) => {
    e.preventDefault();
    const invalid = validateUsername(username) ?? validateDisplayName(displayName);
    if (invalid) { setError(new Error(invalid)); return; }
    setBusy(true); setError(null); setCreated(null);
    try {
      const r = await post<{ account: LocalAccountView; temporaryPassword: string }>(accountPath(), toCreateBody(username, displayName));
      setCreated({ username: r.account.username, temporaryPassword: r.temporaryPassword });
      setUsername(''); setDisplayName('');
      await load();
    } catch (err) { setError(err); } finally { setBusy(false); }
  };

  return (
    <>
      <Section title="이용자 계정 추가">
        <p className="muted">서비스의 이용자가 아이디 · 비밀번호로 로그인할 때 쓰는 계정입니다. 관리 콘솔에 들어오는 관리자 계정과는 다릅니다.
          이용자가 스스로 가입하거나 비밀번호를 찾는 길은 없습니다 — 여기서 만들고, 잊으면 임시 비밀번호를 다시 냅니다.</p>
        <ErrorBox error={error} />
        {created && <Secret label={`${created.username} 임시 비밀번호`} value={created.temporaryPassword} note="지금만 표시 — 첫 로그인에서 변경을 요구합니다" />}
        <form onSubmit={create} className="grid3">
          <Field label="아이디" hint="소문자·숫자·._- 3~64자. 만든 뒤에는 바꿀 수 없습니다"><input value={username} onChange={(e) => setUsername(e.target.value)} required pattern="[a-z0-9._\-]{3,64}" /></Field>
          <Field label="표시 이름"><input value={displayName} onChange={(e) => setDisplayName(e.target.value)} maxLength={100} /></Field>
          <div style={{ alignSelf: 'end', marginBottom: 10 }}><button className="btn" disabled={busy}>추가</button></div>
        </form>
      </Section>
      <Section title="이용자 계정">
        <table>
          <thead><tr><th>아이디</th><th>표시 이름</th><th>상태</th><th>2단계</th><th>마지막 로그인</th><th>작업</th></tr></thead>
          <tbody>{(list ?? []).map((a) => <Row key={a.accountId} a={a} onChange={load} />)}</tbody>
        </table>
        {list && list.length === 0 && <p className="muted">아직 계정이 없습니다.</p>}
      </Section>
    </>
  );
}

function Row({ a, onChange }: { a: LocalAccountView; onChange: () => Promise<void> }) {
  const [status, setStatus] = useState<LocalAccountStatus>(a.status);
  const [displayName, setDisplayName] = useState(a.displayName ?? '');
  const [error, setError] = useState<unknown>(null);
  const [temp, setTemp] = useState<string | null>(null);
  const [msg, setMsg] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const body = toUpdateBody(a, { status, displayName });
  const locked = isLocked(a);

  const run = async (fn: () => Promise<void>) => {
    setBusy(true); setError(null); setMsg(null);
    try { await fn(); await onChange(); } catch (e) { setError(e); } finally { setBusy(false); }
  };
  const save = () => {
    const invalid = validateDisplayName(displayName);
    if (invalid) { setError(new Error(invalid)); return; }
    if (body?.status === 'DISABLED' && !confirm(`${a.username} 계정을 끌까요? 이 계정으로 로그인한 세션이 끝납니다.`)) return;
    void run(async () => { if (body) await put(accountPath(a.accountId), body); setMsg('저장'); });
  };
  const reset = () => { if (confirm(`${a.username} 의 임시 비밀번호를 다시 낼까요? 로그인한 세션이 끝나고 임시 비밀번호가 한 번 표시됩니다.`)) void run(async () => { const r = await post<{ temporaryPassword: string }>(accountPath(a.accountId, 'reset-password')); setTemp(r.temporaryPassword); }); };
  const unlock = () => run(async () => { await post(accountPath(a.accountId, 'unlock')); setMsg('잠금 해제'); });
  const resetMfa = () => { if (confirm(`${a.username} 의 2단계를 초기화할까요? 로그인한 세션이 끝나고, 2단계가 필요한 다음 로그인에서 다시 등록합니다.`)) void run(async () => { await post(accountPath(a.accountId, 'reset-mfa')); setMsg('2단계 초기화'); }); };

  return (
    <>
      <tr>
        <td className="mono">{a.username}</td>
        <td><input style={{ width: 150 }} value={displayName} maxLength={100} onChange={(e) => setDisplayName(e.target.value)} /></td>
        <td>
          <select value={status} onChange={(e) => setStatus(e.target.value as LocalAccountStatus)}>
            {a.status === 'LOCKED' && <option value="LOCKED" disabled>LOCKED</option>}
            {SELECTABLE_STATUSES.map((s) => <option key={s}>{s}</option>)}
          </select>
          {locked && <span className="pill bad" style={{ marginLeft: 4 }}>잠김</span>}
        </td>
        <td>{a.totpEnrolled ? <span className="pill ok">등록</span> : <span className="pill warn">미등록</span>}{a.mustChangePassword && <span className="pill warn" style={{ marginLeft: 4 }}>비번 변경 필요</span>}</td>
        <td className="muted">{fmt(a.lastLoginAt)}</td>
        <td className="row">
          <button className="btn small" disabled={busy || !body} onClick={save}>저장</button>
          <button className="btn secondary small" disabled={busy} onClick={reset}>임시 비밀번호</button>
          <button className="btn secondary small" disabled={busy || !locked} onClick={() => void unlock()}>잠금 해제</button>
          <button className="btn secondary small" disabled={busy || !a.totpEnrolled} onClick={resetMfa}>2단계 초기화</button>
        </td>
      </tr>
      {(error || temp || msg) && (
        <tr><td colSpan={6}>
          <ErrorBox error={error} />
          {msg && <Alert kind="ok">{msg}</Alert>}
          {temp && <Secret label={`${a.username} 임시 비밀번호`} value={temp} note="지금만 표시 — 다음 로그인에서 변경을 요구합니다" />}
        </td></tr>
      )}
    </>
  );
}
