// 2.0 (PR-2.0-2f-3): 이용자 계정 화면의 순수 도우미 — 검증 · 경로 · 요청 본문. 규칙은 hub `LocalAccountService` 와 같다.
import type { LocalAccountStatus, LocalAccountView } from './types';

/** 아이디: 소문자 · 숫자 · ._- 3~64자 (hub `LocalAccountService.create`) */
export const USERNAME_RE = /^[a-z0-9._-]{3,64}$/;
export const DISPLAY_NAME_MAX = 100;

export type AccountAction = 'reset-password' | 'unlock' | 'reset-mfa';

export function validateUsername(raw: string): string | null {
  const v = raw.trim();
  if (!v) return '아이디는 필수입니다';
  if (!USERNAME_RE.test(v)) return '아이디는 소문자·숫자·._- 3~64자입니다';
  return null;
}

export function validateDisplayName(raw: string): string | null {
  return raw.trim().length > DISPLAY_NAME_MAX ? `표시 이름은 ${DISPLAY_NAME_MAX}자 이하입니다` : null;
}

export function accountPath(accountId?: string, action?: AccountAction): string {
  if (!accountId) return '/local-accounts';
  const base = `/local-accounts/${encodeURIComponent(accountId)}`;
  return action ? `${base}/${action}` : base;
}

export function toCreateBody(username: string, displayName: string): { username: string; displayName: string | null } {
  return { username: username.trim(), displayName: displayName.trim() || null };
}

/** 지금 잠겨 있는가 — 잠금 상태이되 시한이 지났으면 풀린 것으로 본다(hub 가 다음 로그인에서 푼다) */
export function isLocked(a: Pick<LocalAccountView, 'status' | 'lockedUntil'>, now: Date = new Date()): boolean {
  if (a.status !== 'LOCKED') return false;
  return a.lockedUntil == null || new Date(a.lockedUntil).getTime() > now.getTime();
}

/** 관리자가 고를 수 있는 상태 — 잠금은 실패 횟수가 건다(hub 는 LOCKED 를 받지 않는다) */
export const SELECTABLE_STATUSES: LocalAccountStatus[] = ['ACTIVE', 'DISABLED'];

/**
 * 바뀐 것만 담는다. 바뀐 것이 없으면 null.
 * 표시 이름을 비우면 빈 문자열을 보낸다(hub: null = 그대로, 빈 값 = 지운다). LOCKED 는 보내지 않는다.
 */
export function toUpdateBody(
  a: Pick<LocalAccountView, 'status' | 'displayName'>,
  next: { status: LocalAccountStatus; displayName: string },
): { status?: LocalAccountStatus; displayName?: string } | null {
  const body: { status?: LocalAccountStatus; displayName?: string } = {};
  if (next.status !== a.status && next.status !== 'LOCKED') body.status = next.status;
  const name = next.displayName.trim();
  if (name !== (a.displayName ?? '')) body.displayName = name;
  return Object.keys(body).length ? body : null;
}
