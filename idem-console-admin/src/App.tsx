import type { ReactElement } from 'react';
import { isGlobalSystemAdmin, useAuth } from './auth';
import { href, useRoute } from './router';
import { Login } from './pages/Login';
import { Password } from './pages/Password';
import { Services } from './pages/Services';
import { ServiceDetail } from './pages/ServiceDetail';
import { Audit } from './pages/Audit';
import { Admins } from './pages/Admins';
import { LocalAccounts } from './pages/LocalAccounts';
import { Tenants } from './pages/Tenants';
import { Ops } from './pages/Ops';
import { Anomalies } from './pages/Anomalies';
import { Consents } from './pages/Consents';
import { useAiStatus } from './lib/ai';

export function App() {
  const { me, ready, logout } = useAuth();
  const route = useRoute();
  const ai = useAiStatus();

  if (!ready) return <main className="muted">불러오는 중…</main>;
  if (!me) return <Login />;
  if (me.mustChangePassword) return <Password forced />;

  const [head, second] = route.parts;
  let page: ReactElement;
  if (head === 'services' && second) page = <ServiceDetail code={second} />;
  else if (head === 'audit') page = <Audit />;
  else if (head === 'anomalies') page = <Anomalies />;
  else if (head === 'admins' && isGlobalSystemAdmin(me)) page = <Admins />;
  else if (head === 'local-accounts' && isGlobalSystemAdmin(me)) page = <LocalAccounts />;
  else if (head === 'tenants') page = <Tenants />;
  else if (head === 'ops' && !me.tenantCode) page = <Ops />;
  else if (head === 'consents' && !me.tenantCode) page = <Consents />;
  else if (head === 'password') page = <Password />;
  else page = <Services />;

  const nav = (path: string, label: string) => (
    <a href={href(path)} className={route.parts[0] === path.slice(1) ? 'active' : ''}>{label}</a>
  );

  return (
    <>
      <header className="topbar">
        <h1>Idem 관리 콘솔</h1>
        <nav>
          {nav('/services', '기관')}
          {nav('/tenants', '테넌트')}
          {nav('/audit', '감사')}
          {nav('/anomalies', '이상 징후')}
          {!me.tenantCode && nav('/consents', '동의 항목')}
          {isGlobalSystemAdmin(me) && nav('/local-accounts', '이용자 계정')}
          {isGlobalSystemAdmin(me) && nav('/admins', '관리자')}
          {!me.tenantCode && ai?.enabled && nav('/ops', 'AI 운영')}
        </nav>
        <span className="spacer" />
        <span className="who">{me.username} · {me.role}{me.tenantCode ? ` · ${me.tenantCode}` : ''} · <a href={href('/password')} style={{ color: '#fff' }}>비밀번호</a></span>
        <button type="button" className="btn small" onClick={() => void logout()}>로그아웃</button>
      </header>
      <main>{page}</main>
    </>
  );
}
