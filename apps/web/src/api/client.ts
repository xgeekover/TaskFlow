import createClient, { type ClientOptions } from 'openapi-fetch';

import { createCsrfRetryingFetch, createCsrfTokenSource, csrfMiddleware, type Transport } from './csrf';
import { problemMiddleware } from './errors';
import type { paths } from './generated/schema';

/**
 * Same-origin relative base path (decision-log D-012). Never an absolute URL or a
 * `VITE_API_*` origin: in development Vite proxies `/api`, in production the web
 * server does, so session and CSRF cookies always travel with the request.
 */
export const API_BASE_URL = '/api/v1';

/** Only the transport can be swapped (tests); the base URL and middleware are fixed. */
export type ApiClientOptions = Pick<ClientOptions, 'fetch' | 'Request'>;

export function createApiClient(options: ApiClientOptions = {}) {
  // Looked up on every call, not captured once, so tests can stub the global `fetch` after this module loads.
  const transport: Transport = options.fetch ?? ((request, init) => globalThis.fetch(request, init));
  const csrf = createCsrfTokenSource(() => client.GET('/auth/csrf'));
  const client = createClient<paths>({
    Request: options.Request,
    fetch: createCsrfRetryingFetch(transport, csrf),
    baseUrl: API_BASE_URL,
    credentials: 'same-origin',
  });
  client.use(csrfMiddleware, problemMiddleware);
  return Object.assign(client, { csrf });
}

export type ApiClient = ReturnType<typeof createApiClient>;

export const api: ApiClient = createApiClient();

/**
 * The success body of a call. `problemMiddleware` already turned every error status into a thrown `ApiError`, so a
 * missing body here means the server answered 2xx without the documented content.
 */
export function unwrap<T>(result: { data?: T }): T {
  if (result.data === undefined) {
    throw new Error('The API returned no response body where the contract promises one.');
  }
  return result.data;
}
