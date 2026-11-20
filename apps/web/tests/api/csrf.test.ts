import { afterEach, describe, expect, it, vi } from 'vitest';

import { createApiClient } from '@/api/client';
import { CSRF_HEADER_NAME, HOST_CSRF_COOKIE_NAME, PLAIN_CSRF_COOKIE_NAME, readCookie } from '@/api/csrf';
import { ApiError } from '@/api/errors';

import { clearCsrfCookies, FakeApi, json, noContent, problem, setCsrfCookie } from '../support/fake-api';

const LOGIN_BODY = { email: 'member@example.com', password: 'correct horse battery' };

function setup() {
  const server = new FakeApi();
  server.on('GET', '/auth/csrf', () => server.issueCsrfToken());
  const client = createApiClient({ fetch: server.fetch });
  return { server, client };
}

function plantCookie(value: string) {
  document.cookie = `${PLAIN_CSRF_COOKIE_NAME}=${value}; path=/`;
}

afterEach(() => {
  document.cookie = `${PLAIN_CSRF_COOKIE_NAME}=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/`;
});

describe('CSRF handling of the API client', () => {
  it('fetches a token before the first state-changing request when none exists yet', async () => {
    const { server, client } = setup();
    server.on('POST', '/auth/login', json({}));

    await client.POST('/auth/login', { body: LOGIN_BODY });

    expect(server.calls.map((call) => `${call.method} ${call.path}`)).toEqual(['GET /auth/csrf', 'POST /auth/login']);
    expect(server.callsTo('POST', '/auth/login')[0]?.headers.get(CSRF_HEADER_NAME)).toBe('csrf-token-1');
  });

  it('gets a new token after 403 CSRF_INVALID and retries the request once, with the same body', async () => {
    const { server, client } = setup();
    plantCookie('stale-token');
    let attempts = 0;
    server.on('POST', '/auth/login', () => {
      attempts += 1;
      return attempts === 1 ? problem(403, 'CSRF_INVALID') : json({ ok: true });
    });

    const result = await client.POST('/auth/login', { body: LOGIN_BODY });

    expect(result.response.status).toBe(200);
    const logins = server.callsTo('POST', '/auth/login');
    expect(logins).toHaveLength(2);
    expect(logins[0]?.headers.get(CSRF_HEADER_NAME)).toBe('stale-token');
    expect(logins[1]?.headers.get(CSRF_HEADER_NAME)).toBe('csrf-token-1');
    expect(logins[1]?.body).toEqual(LOGIN_BODY);
    expect(server.callsTo('GET', '/auth/csrf')).toHaveLength(1);
  });

  it('never retries more than once: a second CSRF_INVALID is the final answer', async () => {
    const { server, client } = setup();
    plantCookie('stale-token');
    server.on('POST', '/auth/logout', problem(403, 'CSRF_INVALID'));

    const error: unknown = await client.POST('/auth/logout').catch((caught: unknown) => caught);

    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({ status: 403, code: 'CSRF_INVALID' });
    expect(server.callsTo('POST', '/auth/logout')).toHaveLength(2);
    expect(server.callsTo('GET', '/auth/csrf')).toHaveLength(1);
  });

  it('does not retry other 403 answers (a missing permission is not a token problem)', async () => {
    const { server, client } = setup();
    plantCookie('token');
    server.on('POST', '/workspaces', problem(403, 'ACCESS_DENIED'));

    await expect(client.POST('/workspaces', { body: { name: 'A' } })).rejects.toMatchObject({ code: 'ACCESS_DENIED' });

    expect(server.callsTo('POST', '/workspaces')).toHaveLength(1);
    expect(server.callsTo('GET', '/auth/csrf')).toHaveLength(0);
  });

  it('sends safe methods without a token and never retries them', async () => {
    const { server, client } = setup();
    plantCookie('token');
    server.on('GET', '/auth/me', problem(403, 'CSRF_INVALID'));

    await expect(client.GET('/auth/me')).rejects.toMatchObject({ code: 'CSRF_INVALID' });

    const [me] = server.callsTo('GET', '/auth/me');
    expect(me?.headers.has(CSRF_HEADER_NAME)).toBe(false);
    expect(server.callsTo('GET', '/auth/me')).toHaveLength(1);
  });

  it('shares one token request between concurrent refreshes', async () => {
    const { server, client } = setup();

    await Promise.all([client.csrf.refresh(), client.csrf.refresh(), client.csrf.ensure()]);

    expect(server.callsTo('GET', '/auth/csrf')).toHaveLength(1);
    await client.csrf.refresh();
    expect(server.callsTo('GET', '/auth/csrf')).toHaveLength(2);
  });

  it('still sends the request (without a token) when no token can be fetched', async () => {
    const server = new FakeApi();
    server.on('GET', '/auth/csrf', problem(500, 'INTERNAL_ERROR'));
    server.on('POST', '/auth/logout', noContent());
    const client = createApiClient({ fetch: server.fetch });

    await client.POST('/auth/logout');

    expect(server.callsTo('POST', '/auth/logout')[0]?.headers.has(CSRF_HEADER_NAME)).toBe(false);
  });
});

describe('the CSRF cookie name: production `__Host-XSRF-TOKEN`, development `XSRF-TOKEN` (P8-T26)', () => {
  afterEach(clearCsrfCookies);

  /** A page load: fresh modules, so no cookie name has been learned yet. The fake server sets `issuedName`. */
  async function pageLoad(issuedName: string) {
    vi.resetModules();
    const { createApiClient: createFreshClient } = await import('@/api/client');
    const server = new FakeApi();
    server.csrfCookieName = issuedName;
    server.on('GET', '/auth/csrf', () => server.issueCsrfToken());
    server.on('POST', '/auth/logout', noContent());
    return { server, client: createFreshClient({ fetch: server.fetch }) };
  }

  /** Accepts only the token it issued last, like the server's double-submit check. */
  function acceptOnlyTheIssuedToken(server: FakeApi) {
    server.on('POST', '/auth/logout', (call) =>
      call.headers.get(CSRF_HEADER_NAME) === server.lastCsrfToken ? noContent() : problem(403, 'CSRF_INVALID'),
    );
  }

  function sentTokens(server: FakeApi): (string | null)[] {
    return server.callsTo('POST', '/auth/logout').map((call) => call.headers.get(CSRF_HEADER_NAME));
  }

  it('sends the `__Host-XSRF-TOKEN` value when only that cookie exists (production)', async () => {
    const { server, client } = await pageLoad(HOST_CSRF_COOKIE_NAME);
    setCsrfCookie(HOST_CSRF_COOKIE_NAME, 'host-token');

    await client.POST('/auth/logout');

    expect(sentTokens(server)).toEqual(['host-token']);
    expect(server.callsTo('GET', '/auth/csrf')).toHaveLength(0);
  });

  it('sends the `XSRF-TOKEN` value when only that cookie exists (development and test)', async () => {
    const { server, client } = await pageLoad(PLAIN_CSRF_COOKIE_NAME);
    setCsrfCookie(PLAIN_CSRF_COOKIE_NAME, 'plain-token');

    await client.POST('/auth/logout');

    expect(sentTokens(server)).toEqual(['plain-token']);
    expect(server.callsTo('GET', '/auth/csrf')).toHaveLength(0);
  });

  it('reads `__Host-` first until a refresh answers, then keeps to `XSRF-TOKEN` beside a stale `__Host-` cookie', async () => {
    // Development beside an earlier production-profile run on the same host: cookies ignore the port.
    const { server, client } = await pageLoad(PLAIN_CSRF_COOKIE_NAME);
    acceptOnlyTheIssuedToken(server);
    setCsrfCookie(HOST_CSRF_COOKIE_NAME, 'stale-host-token');
    setCsrfCookie(PLAIN_CSRF_COOKIE_NAME, 'stale-plain-token');

    await client.POST('/auth/logout');
    await client.POST('/auth/logout');

    expect(sentTokens(server)).toEqual(['stale-host-token', 'csrf-token-1', 'csrf-token-1']);
    expect(server.callsTo('GET', '/auth/csrf')).toHaveLength(1);
    expect(readCookie(HOST_CSRF_COOKIE_NAME)).toBe('stale-host-token');
    expect(readCookie(PLAIN_CSRF_COOKIE_NAME)).toBe('csrf-token-1');
  });

  it('never sends a planted `XSRF-TOKEN` once the refresh answer matched `__Host-XSRF-TOKEN` (production)', async () => {
    const { server, client } = await pageLoad(HOST_CSRF_COOKIE_NAME);
    setCsrfCookie(PLAIN_CSRF_COOKIE_NAME, 'planted-token');

    await client.csrf.refresh();
    await client.POST('/auth/logout');
    // Spring empties the cookie when it clears the token: the planted plain cookie must not stand in for it.
    setCsrfCookie(HOST_CSRF_COOKIE_NAME, '');
    await client.POST('/auth/logout');

    expect(sentTokens(server)).toEqual(['csrf-token-1', 'csrf-token-2']);
    expect(server.callsTo('GET', '/auth/csrf')).toHaveLength(2);
    expect(readCookie(PLAIN_CSRF_COOKIE_NAME)).toBe('planted-token');
  });

  it('never takes an empty value for a token, under either name', async () => {
    const { server, client } = await pageLoad(PLAIN_CSRF_COOKIE_NAME);
    setCsrfCookie(HOST_CSRF_COOKIE_NAME, '');
    setCsrfCookie(PLAIN_CSRF_COOKIE_NAME, 'plain-token');

    await client.POST('/auth/logout');
    setCsrfCookie(PLAIN_CSRF_COOKIE_NAME, '');
    await client.POST('/auth/logout');

    expect(sentTokens(server)).toEqual(['plain-token', 'csrf-token-1']);
    expect(server.callsTo('GET', '/auth/csrf')).toHaveLength(1);
  });

  it('goes back to `__Host-` first when no cookie holds the answered token', async () => {
    const { server, client } = await pageLoad(PLAIN_CSRF_COOKIE_NAME);
    await client.csrf.refresh();
    setCsrfCookie(HOST_CSRF_COOKIE_NAME, 'host-token');
    await client.POST('/auth/logout');
    // An answer whose token no cookie holds (the cookie was not stored): nothing is learned from it.
    server.on('GET', '/auth/csrf', json({ headerName: CSRF_HEADER_NAME, token: 'unmatched-token' }));

    await client.csrf.refresh();
    await client.POST('/auth/logout');

    expect(sentTokens(server)).toEqual(['csrf-token-1', 'host-token']);
  });

  // P8-FIX-B10 (review R6): a failed refresh changes nothing — the learned `__Host-` name stays.
  it('keeps reading `__Host-` after a rejected refresh (error status or network error), never a planted `XSRF-TOKEN`', async () => {
    const { server, client } = await pageLoad(HOST_CSRF_COOKIE_NAME);
    setCsrfCookie(PLAIN_CSRF_COOKIE_NAME, 'planted-token');
    await client.csrf.refresh();
    // The production cookie was cleared (emptied) and the token endpoint now fails.
    setCsrfCookie(HOST_CSRF_COOKIE_NAME, '');
    server.on('GET', '/auth/csrf', problem(500, 'INTERNAL_ERROR'));

    // The freshly imported modules have their own `ApiError` class: match the problem's code, not the class.
    await expect(client.csrf.refresh()).rejects.toMatchObject({ code: 'INTERNAL_ERROR' });
    await client.POST('/auth/logout');
    server.on('GET', '/auth/csrf', () => {
      throw new TypeError('Failed to fetch');
    });
    // P8-FIX-B11 ⑪ (P8-FIX-B10 review R4): pin the network-error path — TypeError is a global, untouched by vi.resetModules().
    await expect(client.csrf.refresh()).rejects.toBeInstanceOf(TypeError);
    await client.POST('/auth/logout');
    // Once the endpoint answers again, the token goes back into the `__Host-` cookie and is sent.
    server.on('GET', '/auth/csrf', () => server.issueCsrfToken());
    await client.csrf.refresh();
    await client.POST('/auth/logout');

    expect(sentTokens(server)).toEqual([null, null, 'csrf-token-2']);
    expect(readCookie(PLAIN_CSRF_COOKIE_NAME)).toBe('planted-token');
  });
});
