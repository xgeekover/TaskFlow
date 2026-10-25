import { afterEach, describe, expect, it } from 'vitest';

import { createApiClient } from '@/api/client';
import { CSRF_COOKIE_NAME, CSRF_HEADER_NAME } from '@/api/csrf';
import { ApiError } from '@/api/errors';

import { FakeApi, json, noContent, problem } from '../support/fake-api';

const LOGIN_BODY = { email: 'member@example.com', password: 'correct horse battery' };

function setup() {
  const server = new FakeApi();
  server.on('GET', '/auth/csrf', () => server.issueCsrfToken());
  const client = createApiClient({ fetch: server.fetch });
  return { server, client };
}

function plantCookie(value: string) {
  document.cookie = `${CSRF_COOKIE_NAME}=${value}; path=/`;
}

afterEach(() => {
  document.cookie = `${CSRF_COOKIE_NAME}=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/`;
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
