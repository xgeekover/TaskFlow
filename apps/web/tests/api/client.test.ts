import { afterEach, describe, expect, it, vi } from 'vitest';

import { API_BASE_URL, createApiClient } from '@/api/client';
import { CSRF_HEADER_NAME, PLAIN_CSRF_COOKIE_NAME, readCookie } from '@/api/csrf';
import { ApiError } from '@/api/errors';
import type { components } from '@/api/generated/schema';

/** Browsers resolve a relative request URL against the page; Node's `Request` does not, so tests add that behaviour. */
class BrowserLikeRequest extends Request {
  constructor(input: RequestInfo | URL, init?: RequestInit) {
    super(typeof input === 'string' ? new URL(input, window.location.href) : input, init);
  }
}

function setup(respond: (request: Request) => Response = () => new Response(null, { status: 204 })) {
  const requests: Request[] = [];
  const fetch = vi.fn((request: Request) => {
    requests.push(request);
    return Promise.resolve(respond(request));
  });
  const client = createApiClient({ fetch, Request: BrowserLikeRequest });
  return { client, requests };
}

function lastRequest(requests: Request[]): Request {
  const request = requests.at(-1);
  if (!request) {
    throw new Error('No request was sent');
  }
  return request;
}

function setCsrfCookie(value: string) {
  document.cookie = `${PLAIN_CSRF_COOKIE_NAME}=${encodeURIComponent(value)}; path=/`;
}

const LOGIN_BODY = { email: 'member@example.com', password: 'correct horse battery' };

describe('API client', () => {
  afterEach(() => {
    document.cookie = `${PLAIN_CSRF_COOKIE_NAME}=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/`;
  });

  it('calls the same-origin relative base path', async () => {
    const { client, requests } = setup(() => Response.json({ token: 'token', headerName: CSRF_HEADER_NAME }));

    await client.GET('/auth/csrf');

    const url = new URL(lastRequest(requests).url);
    expect(url.origin).toBe(window.location.origin);
    expect(url.pathname).toBe(`${API_BASE_URL}/auth/csrf`);
  });

  it('adds the XSRF-TOKEN cookie value as X-XSRF-TOKEN to a POST', async () => {
    setCsrfCookie('csrf-token-123');
    const { client, requests } = setup();

    await client.POST('/auth/login', { body: LOGIN_BODY });

    expect(lastRequest(requests).headers.get(CSRF_HEADER_NAME)).toBe('csrf-token-123');
  });

  it('does not add the CSRF header to a GET', async () => {
    setCsrfCookie('csrf-token-123');
    const { client, requests } = setup(() => Response.json({ token: 'token', headerName: CSRF_HEADER_NAME }));

    await client.GET('/auth/csrf');

    expect(lastRequest(requests).headers.has(CSRF_HEADER_NAME)).toBe(false);
  });

  it('sends no CSRF header when the cookie is absent (the server then rejects the request)', async () => {
    const { client, requests } = setup();

    await client.POST('/auth/login', { body: LOGIN_BODY });

    expect(lastRequest(requests).headers.has(CSRF_HEADER_NAME)).toBe(false);
  });

  it('normalises a problem+json error into a typed ApiError', async () => {
    // Shape of the contract's `Problem` schema: every field is always present.
    const problem: components['schemas']['Problem'] = {
      type: 'urn:taskflow:problem:version-conflict',
      title: 'Version conflict',
      status: 409,
      detail: 'The task was changed by someone else.',
      instance: '/api/v1/tasks/0192f5d0-0000-7000-8000-000000000003',
      code: 'VERSION_CONFLICT',
      fieldErrors: [
        { field: 'title', code: 'TOO_LONG', message: 'too long' },
        { field: null, code: 'INVALID_VALUE', message: 'nothing to change' },
      ],
      traceId: 'trace-abc',
      currentVersion: 7,
    };
    const malformedEntry = { field: 42 };
    const { client } = setup(
      () =>
        new Response(JSON.stringify({ ...problem, fieldErrors: [...problem.fieldErrors, malformedEntry] }), {
          status: 409,
          headers: { 'Content-Type': 'application/problem+json' },
        }),
    );

    const error: unknown = await client.POST('/auth/login', { body: LOGIN_BODY }).catch((e: unknown) => e);

    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({
      name: 'ApiError',
      status: 409,
      code: 'VERSION_CONFLICT',
      title: 'Version conflict',
      detail: 'The task was changed by someone else.',
      fieldErrors: [
        { field: 'title', code: 'TOO_LONG', message: 'too long' },
        { field: null, code: 'INVALID_VALUE', message: 'nothing to change' },
      ],
      traceId: 'trace-abc',
      currentVersion: 7,
    });
  });

  it('normalises a non-JSON error body (e.g. a proxy error page) without a code', async () => {
    const { client } = setup(
      () =>
        new Response('<html>Bad gateway</html>', {
          status: 502,
          statusText: 'Bad Gateway',
          headers: { 'Content-Type': 'text/html' },
        }),
    );

    await expect(client.GET('/auth/csrf')).rejects.toMatchObject({
      name: 'ApiError',
      status: 502,
      code: null,
      title: 'Bad Gateway',
      fieldErrors: [],
      traceId: null,
      currentVersion: null,
    });
  });

  it('reads and decodes a single cookie by exact name', () => {
    expect(readCookie('XSRF-TOKEN', 'OTHER-XSRF-TOKEN=nope; XSRF-TOKEN=a%2Bb%3D; theme=dark')).toBe('a+b=');
    expect(readCookie('XSRF-TOKEN', 'theme=dark')).toBeNull();
  });
});
