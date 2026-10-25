import { describe, expect, it } from 'vitest';

import { loginPathFor, sanitizeReturnTo, withReturnTo } from '@/features/auth/return-to';

const ORIGIN = 'http://localhost:3000';

describe('returnTo (FR-310, A-28, AC-307 — no open redirect)', () => {
  it.each([
    ['/projects/P1/board', '/projects/P1/board'],
    ['/workspaces/W1?q=kim&page=2', '/workspaces/W1?q=kim&page=2'],
    ['/settings#password', '/settings#password'],
  ])('keeps the app path %s', (raw, expected) => {
    expect(sanitizeReturnTo(raw, ORIGIN)).toBe(expected);
  });

  it.each([
    ['https://evil.example'],
    ['//evil.example'],
    ['///evil.example'],
    ['/\\evil.example'],
    ['\\\\evil.example'],
    ['javascript:alert(1)'],
    ['/\t/evil.example'],
    ['/\n/evil.example'],
    // Dot segments collapse to a protocol-relative path only after URL parsing (P2-T04 S-01).
    ['/.//evil.example'],
    ['/.///evil.example'],
    ['/a/..//evil.example'],
    ['/%2E//evil.example'],
    ['http://localhost:3000/projects'],
    ['projects/P1'],
    [''],
  ])('drops %j', (raw) => {
    expect(sanitizeReturnTo(raw, ORIGIN)).toBeNull();
  });

  it('drops the sign-in and registration screens themselves (they would only bounce)', () => {
    expect(sanitizeReturnTo('/login', ORIGIN)).toBeNull();
    expect(sanitizeReturnTo('/register?returnTo=%2F', ORIGIN)).toBeNull();
  });

  it('builds the sign-in path for a protected page, plain /login for the dashboard', () => {
    expect(loginPathFor({ pathname: '/projects/P1/board', search: '?view=x' })).toBe(
      '/login?returnTo=%2Fprojects%2FP1%2Fboard%3Fview%3Dx',
    );
    expect(loginPathFor({ pathname: '/', search: '' })).toBe('/login');
  });

  it('carries a validated returnTo between sign-in and registration', () => {
    expect(withReturnTo('/register', '/settings')).toBe('/register?returnTo=%2Fsettings');
    expect(withReturnTo('/register', null)).toBe('/register');
  });
});
