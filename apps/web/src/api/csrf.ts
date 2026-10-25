import type { Middleware } from 'openapi-fetch';

/** Spring Security `CookieCsrfTokenRepository` names (decision-log D-012). */
export const CSRF_COOKIE_NAME = 'XSRF-TOKEN';
export const CSRF_HEADER_NAME = 'X-XSRF-TOKEN';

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

function readCsrfCookie(): string | null {
  // An empty value is what Spring writes when it clears the cookie; it is not a token.
  return readCookie(CSRF_COOKIE_NAME) || null;
}

/**
 * Copies the `XSRF-TOKEN` cookie into the `X-XSRF-TOKEN` header of every
 * state-changing request (everything except GET/HEAD/OPTIONS — including
 * login, registration and logout). SameSite alone is not relied upon.
 * The token travels in the header only (D-012a), never in a form field or query.
 */
export const csrfMiddleware: Middleware = {
  onRequest({ request }) {
    if (isSafeMethod(request.method)) {
      return undefined;
    }
    const token = readCsrfCookie();
    if (token) {
      request.headers.set(CSRF_HEADER_NAME, token);
    }
    return undefined;
  },
};

/**
 * Where the CSRF token comes from: `GET /auth/csrf` plants the `XSRF-TOKEN` cookie (contract `getCsrfToken`).
 * The server compares the header with the cookie, so any token the cookie holds is usable; the app only has to make
 * sure one exists.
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
      .then(() => undefined)
      .finally(() => {
        inFlight = null;
      });
    return inFlight;
  };

  return {
    refresh,
    ensure: () => (readCsrfCookie() ? Promise.resolve() : refresh()),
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
      const token = readCsrfCookie();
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
    const token = readCsrfCookie();
    if (!token) {
      return response;
    }
    replay.headers.set(CSRF_HEADER_NAME, token);
    return transport(replay, init);
  };
}
