import type { Middleware } from 'openapi-fetch';

/**
 * Spring Security `CookieCsrfTokenRepository` names (decision-log D-012). The cookie has two names: the production
 * profile's `__Host-XSRF-TOKEN` (Secure, Path=/, no Domain — so a sibling or parent domain cannot plant it; D-100,
 * P8-T26) and the development/test name `XSRF-TOKEN` (plain http cannot carry a `__Host-` cookie). The header name is
 * the same in every profile.
 */
export const HOST_CSRF_COOKIE_NAME = '__Host-XSRF-TOKEN';
export const PLAIN_CSRF_COOKIE_NAME = 'XSRF-TOKEN';
export const CSRF_HEADER_NAME = 'X-XSRF-TOKEN';

/** The read order while no name is known: `__Host-` first — the one name a sibling domain cannot plant. */
const CSRF_COOKIE_NAMES = [HOST_CSRF_COOKIE_NAME, PLAIN_CSRF_COOKIE_NAME] as const;
type CsrfCookieName = (typeof CSRF_COOKIE_NAMES)[number];

const SAFE_METHODS = new Set(['GET', 'HEAD', 'OPTIONS']);

/** GET/HEAD/OPTIONS never carry the token; every other method must (contract `csrfHeader`). */
export function isSafeMethod(method: string): boolean {
  return SAFE_METHODS.has(method.toUpperCase());
}

export function readCookie(name: string, cookies: string = document.cookie): string | null {
  for (const part of cookies.split(';')) {
    const separator = part.indexOf('=');
    if (separator === -1 || part.slice(0, separator).trim() !== name) {
      continue;
    }
    const value = part.slice(separator + 1).trim();
    try {
      return decodeURIComponent(value);
    } catch {
      return value;
    }
  }
  return null;
}

/**
 * The name under which the last successful `refresh()` found its token (see {@link createCsrfTokenSource}); `null`
 * before the first refresh, or when no cookie held the answered token. One per page, not per client: cookies belong to
 * the document and every client of the page talks to the same origin (D-012) — and {@link csrfMiddleware} has no
 * handle on a token source.
 */
let learnedCookieName: CsrfCookieName | null = null;

/**
 * The CSRF token the next state-changing request carries (also the upload transport's — `./upload.ts`): the cookie of
 * the learned name; while none is learned, `__Host-XSRF-TOKEN` first, then `XSRF-TOKEN`. So a stale cookie of the
 * other name on the same host (cookies ignore the port) loses once a refresh has spoken, and a plain `XSRF-TOKEN`
 * planted by a sibling domain never wins over the production cookie.
 */
export function readCsrfToken(cookies: string = document.cookie): string | null {
  for (const name of learnedCookieName ? [learnedCookieName] : CSRF_COOKIE_NAMES) {
    // An empty value is what Spring writes when it clears the cookie; it is not a token.
    const value = readCookie(name, cookies);
    if (value) {
      return value;
    }
  }
  return null;
}

/** The raw token of a `GET /auth/csrf` answer (contract `CsrfToken.token`), as the client call resolves it. */
function answeredToken(result: unknown): string | null {
  const data: unknown = typeof result === 'object' && result !== null ? (result as { data?: unknown }).data : null;
  const token: unknown = typeof data === 'object' && data !== null ? (data as { token?: unknown }).token : null;
  return typeof token === 'string' && token !== '' ? token : null;
}

/** Remembers the name whose cookie now holds the answered token — the cookie the server just set. */
function learnCookieName(token: string | null, cookies: string = document.cookie): void {
  learnedCookieName =
    token === null ? null : (CSRF_COOKIE_NAMES.find((name) => readCookie(name, cookies) === token) ?? null);
}

/**
 * Copies the CSRF cookie ({@link readCsrfToken}) into the `X-XSRF-TOKEN` header of every
 * state-changing request (everything except GET/HEAD/OPTIONS — including
 * login, registration and logout). SameSite alone is not relied upon.
 * The token travels in the header only (D-012a), never in a form field or query.
 */
export const csrfMiddleware: Middleware = {
  onRequest({ request }) {
    if (isSafeMethod(request.method)) {
      return undefined;
    }
    const token = readCsrfToken();
    if (token) {
      request.headers.set(CSRF_HEADER_NAME, token);
    }
    return undefined;
  },
};

/**
 * Where the CSRF token comes from: `GET /auth/csrf` plants the CSRF cookie (contract `getCsrfToken`) and answers the
 * same raw value as `token`. The server compares the header with the cookie, so any token the cookie holds is usable;
 * the app only has to make sure one exists — and, since the cookie has two names, read the one the server set: after
 * each successful refresh the name whose cookie equals the answered token is remembered ({@link readCsrfToken}); when
 * none equals it, reads go back to `__Host-` first. A failed refresh changes nothing.
 */
export interface CsrfTokenSource {
  /**
   * Fetches a token now. Called at start-up and after sign-in, registration, sign-out and password change, which
   * rotate it. Concurrent calls share one request.
   */
  refresh(): Promise<void>;
  /** Resolves once a token cookie exists, fetching one only when it is missing. */
  ensure(): Promise<void>;
}

export function createCsrfTokenSource(fetchToken: () => Promise<unknown>): CsrfTokenSource {
  let inFlight: Promise<void> | null = null;

  const refresh = (): Promise<void> => {
    inFlight ??= fetchToken()
      .then((result) => learnCookieName(answeredToken(result)))
      .finally(() => {
        inFlight = null;
      });
    return inFlight;
  };

  return {
    refresh,
    ensure: () => (readCsrfToken() ? Promise.resolve() : refresh()),
  };
}

export type Transport = (request: Request, init?: RequestInit) => Promise<Response>;

async function isCsrfRejection(response: Response): Promise<boolean> {
  if (response.status !== 403 || !/[/+]json\b/i.test(response.headers.get('Content-Type') ?? '')) {
    return false;
  }
  try {
    const body: unknown = await response.clone().json();
    return typeof body === 'object' && body !== null && (body as Record<string, unknown>)['code'] === 'CSRF_INVALID';
  } catch {
    return false;
  }
}

/**
 * The CSRF half of the transport (contract `getCsrfToken`, API README §1.2):
 * - a state-changing request sent before any token exists (start-up bootstrap still running or failed) first gets one;
 * - a 403 `CSRF_INVALID` answer gets a new token and the request is sent again — **exactly once**. Whatever the second
 *   attempt returns is final, so a server that keeps rejecting can never cause a loop.
 */
export function createCsrfRetryingFetch(transport: Transport, tokens: CsrfTokenSource): Transport {
  return async (request, init) => {
    if (isSafeMethod(request.method)) {
      return transport(request, init);
    }
    if (!request.headers.has(CSRF_HEADER_NAME)) {
      await tokens.ensure().catch(() => undefined);
      const token = readCsrfToken();
      if (token) {
        request.headers.set(CSRF_HEADER_NAME, token);
      }
    }
    // The body can be read only once: keep an unsent copy for the single retry.
    const replay = request.clone();
    const response = await transport(request, init);
    if (!(await isCsrfRejection(response))) {
      return response;
    }
    try {
      await tokens.refresh();
    } catch {
      return response;
    }
    const token = readCsrfToken();
    if (!token) {
      return response;
    }
    replay.headers.set(CSRF_HEADER_NAME, token);
    return transport(replay, init);
  };
}
