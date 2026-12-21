import { vi } from 'vitest';

import { CSRF_HEADER_NAME, HOST_CSRF_COOKIE_NAME, PLAIN_CSRF_COOKIE_NAME } from '@/api/csrf';
import type { components } from '@/api/generated/schema';

import { attachmentLimits, PERSONAL_WORKSPACE, USER } from './fixtures';
import { unmockedRequests } from './unmocked';

type Problem = components['schemas']['Problem'];
type ErrorCode = components['schemas']['ErrorCode'];
type CurrentUser = components['schemas']['CurrentUser'];
type Workspace = components['schemas']['Workspace'];

export type Method = 'GET' | 'POST' | 'PATCH' | 'PUT' | 'DELETE';

/** One request the app sent, as the server would see it. */
export interface ApiCall {
  method: string;
  /** Path below `/api/v1`, e.g. `/auth/login`. */
  path: string;
  query: URLSearchParams;
  headers: Headers;
  /** Parsed JSON body, or `null`. */
  body: unknown;
}

type Handler = (call: ApiCall, params: Record<string, string>) => Response | Promise<Response>;

interface Route {
  method: string;
  pattern: RegExp;
  keys: string[];
  handler: Handler;
}

const API_PREFIX = '/api/v1';

export function json(body: unknown, status = 200, headers: HeadersInit = {}): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json', ...Object.fromEntries(new Headers(headers)) },
  });
}

export function noContent(status = 204): Response {
  return new Response(null, { status });
}

/** A contract `Problem` response (every field present — D-028). */
export function problem(
  status: number,
  code: ErrorCode,
  extra: Partial<Problem> = {},
  headers: HeadersInit = {},
): Response {
  const body: Problem = {
    type: `urn:taskflow:problem:${code.toLowerCase().replaceAll('_', '-')}`,
    title: code,
    status,
    detail: null,
    instance: '/api/v1/test',
    code,
    fieldErrors: [],
    traceId: 'trace-test-1',
    currentVersion: null,
    ...extra,
  };
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/problem+json', ...Object.fromEntries(new Headers(headers)) },
  });
}

/** Sets a CSRF cookie as the server would (a `__Host-` cookie only exists with `Secure` and `Path=/`). */
export function setCsrfCookie(name: string, value: string): void {
  document.cookie = `${name}=${value}; path=/${name.startsWith('__Host-') ? '; secure' : ''}`;
}

/**
 * Removes both CSRF cookies. The global clean-up (`tests/setup.ts`) deletes cookies without `Secure`, which a
 * `__Host-` cookie ignores — so a test that plants one calls this after itself.
 */
export function clearCsrfCookies(): void {
  for (const name of [HOST_CSRF_COOKIE_NAME, PLAIN_CSRF_COOKIE_NAME]) {
    document.cookie = `${name}=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/; secure`;
    document.cookie = `${name}=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/`;
  }
}

function compile(path: string): { pattern: RegExp; keys: string[] } {
  const keys: string[] = [];
  const source = path.replace(/:([A-Za-z]+)/g, (_, key: string) => {
    keys.push(key);
    return '([^/]+)';
  });
  return { pattern: new RegExp(`^${source}$`), keys };
}

/** A tiny in-memory API: register handlers per method + path (`:param` segments), then let the app call it. */
export class FakeApi {
  readonly calls: ApiCall[] = [];
  private readonly routes: Route[] = [];
  private csrfIssued = 0;
  /**
   * The cookie `GET /auth/csrf` sets: the development/test name (the default), or the production profile's
   * `__Host-XSRF-TOKEN` (P8-T26).
   */
  csrfCookieName: string = PLAIN_CSRF_COOKIE_NAME;

  /** Later registrations win, so a test can override a default handler. */
  on(method: Method, path: string, handler: Handler | Response): this {
    const { pattern, keys } = compile(path);
    const respond: Handler = typeof handler === 'function' ? handler : () => handler.clone();
    this.routes.unshift({ method, pattern, keys, handler: respond });
    return this;
  }

  /** Requests to one endpoint, oldest first. */
  callsTo(method: Method, path: string): ApiCall[] {
    const { pattern } = compile(path);
    return this.calls.filter((call) => call.method === method && pattern.test(call.path));
  }

  /** The CSRF token the fake server issued last (what a correct client sends in `X-XSRF-TOKEN`). */
  get lastCsrfToken(): string {
    return `csrf-token-${this.csrfIssued}`;
  }

  issueCsrfToken(): Response {
    this.csrfIssued += 1;
    setCsrfCookie(this.csrfCookieName, this.lastCsrfToken);
    return json({ headerName: CSRF_HEADER_NAME, token: this.lastCsrfToken });
  }

  readonly fetch = vi.fn(async (request: Request): Promise<Response> => {
    const url = new URL(request.url);
    const text = await request.clone().text();
    return this.handle({
      method: request.method,
      path: url.pathname.startsWith(API_PREFIX) ? url.pathname.slice(API_PREFIX.length) : url.pathname,
      query: url.searchParams,
      headers: new Headers(request.headers),
      body: text ? (JSON.parse(text) as unknown) : null,
    });
  });

  /**
   * Records and answers one call. `fetch` sends every request of the app's API client here; the upload transport's
   * XHR (`./fake-upload.ts`) sends its multipart calls here too (`body` = the `FormData`), so both share the routes and
   * the call log.
   */
  async handle(call: ApiCall): Promise<Response> {
    this.calls.push(call);
    for (const route of this.routes) {
      const match = route.method === call.method ? route.pattern.exec(call.path) : null;
      if (match) {
        const params = Object.fromEntries(route.keys.map((key, index) => [key, match[index + 1] ?? '']));
        return route.handler(call, params);
      }
    }
    unmockedRequests.push(`${call.method} ${API_PREFIX}${call.path}`);
    throw new TypeError(`Failed to fetch (FakeApi has no handler for ${call.method} ${call.path})`);
  }
}

export interface FakeApiOptions {
  /** The signed-in user, or `null` for "no session" (GET /auth/me → 401). */
  user?: CurrentUser | null;
  workspaces?: Workspace[];
}

/**
 * Replaces `fetch` for the current test (restored automatically — `unstubGlobals`). Defaults: a CSRF endpoint that
 * plants a new token cookie on every call, `/auth/me` for the given user, `/workspaces` with the given list, and the
 * header's unread notification count (none — the signed-in shell asks for it on every screen, SCR-16;
 * `./fake-notifications.ts` answers it from real notifications), and the effective attachment limits of any project
 * or workspace (the server defaults, nothing used — D-148: the uploaders, the wiki editor and the workspace settings
 * read them; a test overrides them with its own handler).
 */
export function installFakeApi({ user = USER, workspaces = [PERSONAL_WORKSPACE] }: FakeApiOptions = {}): FakeApi {
  const api = new FakeApi();
  api.on('GET', '/auth/csrf', () => api.issueCsrfToken());
  api.on('GET', '/auth/me', () => (user ? json(user) : problem(401, 'AUTHENTICATION_REQUIRED')));
  api.on('GET', '/workspaces', () => json({ items: workspaces }));
  api.on('GET', '/notifications/unread-count', () => json({ count: 0 }));
  api.on('GET', '/projects/:projectId/attachment-limits', () => json(attachmentLimits()));
  api.on('GET', '/workspaces/:workspaceId/attachment-limits', () => json(attachmentLimits()));
  vi.stubGlobal('fetch', api.fetch);
  return api;
}
