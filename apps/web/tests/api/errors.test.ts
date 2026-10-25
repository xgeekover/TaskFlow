import { describe, expect, it } from 'vitest';

import { ApiError, isAuthenticationRequired, parseRetryAfter, toApiError } from '@/api/errors';

describe('Retry-After (429 RATE_LIMITED)', () => {
  it('reads delay-seconds, the form TaskFlow sends', () => {
    expect(parseRetryAfter('120')).toBe(120);
    expect(parseRetryAfter(' 5 ')).toBe(5);
  });

  it('reads an HTTP-date relative to now', () => {
    const now = Date.parse('2026-10-25T03:00:00Z');
    expect(parseRetryAfter('Sun, 25 Oct 2026 03:01:30 GMT', now)).toBe(90);
    expect(parseRetryAfter('Sun, 25 Oct 2026 02:00:00 GMT', now)).toBe(0);
  });

  it('ignores a missing or unreadable header', () => {
    expect(parseRetryAfter(null)).toBeNull();
    expect(parseRetryAfter('soon')).toBeNull();
    expect(parseRetryAfter('-5')).toBeNull();
  });

  it('fixes the retry moment when the response arrives, so a message naming it never drifts', async () => {
    const receivedAt = Date.parse('2026-10-25T03:00:00Z');
    const response = new Response(JSON.stringify({ code: 'RATE_LIMITED', traceId: 't', fieldErrors: [] }), {
      status: 429,
      headers: { 'Content-Type': 'application/problem+json', 'Retry-After': '30' },
    });

    const error = await toApiError(response, receivedAt);

    expect(error.retryAfterSeconds).toBe(30);
    expect(error.retryAt?.toISOString()).toBe('2026-10-25T03:00:30.000Z');
  });
});

describe('session loss detection', () => {
  it('treats 401 as a lost session except a failed sign-in', () => {
    expect(isAuthenticationRequired(new ApiError({ status: 401, code: 'AUTHENTICATION_REQUIRED' }))).toBe(true);
    expect(isAuthenticationRequired(new ApiError({ status: 401 }))).toBe(true);
    expect(isAuthenticationRequired(new ApiError({ status: 401, code: 'INVALID_CREDENTIALS' }))).toBe(false);
    expect(isAuthenticationRequired(new ApiError({ status: 403, code: 'ACCESS_DENIED' }))).toBe(false);
    expect(isAuthenticationRequired(new TypeError('Failed to fetch'))).toBe(false);
  });
});
