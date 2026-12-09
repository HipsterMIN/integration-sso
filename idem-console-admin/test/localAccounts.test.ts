import { describe, expect, it } from 'vitest';
import {
  SELECTABLE_STATUSES, USERNAME_RE, accountPath, isLocked, toCreateBody, toUpdateBody, validateDisplayName, validateUsername,
} from '../src/lib/localAccounts';

describe('이용자 계정 (2.0 PR-2.0-2f-3)', () => {
  it('아이디: hub 와 같은 규칙 — 소문자·숫자·._- 3~64자', () => {
    expect(validateUsername(' kim.minsu ')).toBeNull();
    expect(validateUsername('a-b_c.9')).toBeNull();
    expect(validateUsername('')).toContain('필수');
    expect(validateUsername('ab')).toContain('3~64자');
    expect(validateUsername('Kim')).toContain('소문자');
    expect(validateUsername('kim minsu')).toContain('소문자');
    expect(validateUsername('kim@example.com')).toContain('소문자');
    expect(validateUsername('a'.repeat(65))).toContain('3~64자');
    expect(USERNAME_RE.test('a'.repeat(64))).toBe(true);
  });

  it('표시 이름: 100자까지', () => {
    expect(validateDisplayName('')).toBeNull();
    expect(validateDisplayName('가'.repeat(100))).toBeNull();
    expect(validateDisplayName('가'.repeat(101))).toContain('100자');
  });

  it('경로: 계정 ID 를 URL 인코딩한다', () => {
    expect(accountPath()).toBe('/local-accounts');
    expect(accountPath('0190-abc')).toBe('/local-accounts/0190-abc');
    expect(accountPath('a/b c', 'reset-password')).toBe('/local-accounts/a%2Fb%20c/reset-password');
    expect(accountPath('id1', 'unlock')).toBe('/local-accounts/id1/unlock');
    expect(accountPath('id1', 'reset-mfa')).toBe('/local-accounts/id1/reset-mfa');
  });

  it('만들기 본문: 앞뒤 빈칸을 떼고, 빈 표시 이름은 null', () => {
    expect(toCreateBody(' kim ', ' 김민수 ')).toEqual({ username: 'kim', displayName: '김민수' });
    expect(toCreateBody('kim', '  ')).toEqual({ username: 'kim', displayName: null });
  });

  it('잠김: 잠금 상태이되 시한이 지났으면 풀린 것으로 본다', () => {
    const now = new Date('2026-12-09T01:00:00Z');
    expect(isLocked({ status: 'ACTIVE', lockedUntil: null }, now)).toBe(false);
    expect(isLocked({ status: 'DISABLED', lockedUntil: '2030-01-01T00:00:00Z' }, now)).toBe(false);
    expect(isLocked({ status: 'LOCKED', lockedUntil: '2026-12-09T01:15:00Z' }, now)).toBe(true);
    expect(isLocked({ status: 'LOCKED', lockedUntil: '2026-12-09T00:59:59Z' }, now)).toBe(false);
    expect(isLocked({ status: 'LOCKED', lockedUntil: null }, now)).toBe(true);
  });

  it('바꾸기 본문: 바뀐 것만 담고, 바뀐 것이 없으면 null. LOCKED 는 보내지 않는다. 표시 이름을 비우면 빈 값으로 지운다', () => {
    const a = { status: 'ACTIVE' as const, displayName: '김민수' };
    expect(toUpdateBody(a, { status: 'ACTIVE', displayName: '김민수' })).toBeNull();
    expect(toUpdateBody(a, { status: 'ACTIVE', displayName: ' 김민수 ' })).toBeNull();
    expect(toUpdateBody(a, { status: 'DISABLED', displayName: '김민수' })).toEqual({ status: 'DISABLED' });
    expect(toUpdateBody(a, { status: 'ACTIVE', displayName: '김 민수' })).toEqual({ displayName: '김 민수' });
    expect(toUpdateBody(a, { status: 'DISABLED', displayName: '' })).toEqual({ status: 'DISABLED', displayName: '' });
    expect(toUpdateBody({ status: 'LOCKED', displayName: null }, { status: 'LOCKED', displayName: '' })).toBeNull();
    expect(toUpdateBody({ status: 'LOCKED', displayName: null }, { status: 'ACTIVE', displayName: '' })).toEqual({ status: 'ACTIVE' });
    expect(toUpdateBody(a, { status: 'LOCKED', displayName: '김민수' })).toBeNull();
    expect(SELECTABLE_STATUSES).toEqual(['ACTIVE', 'DISABLED']);
  });
});
