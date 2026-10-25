import createClient, { type ClientOptions } from 'openapi-fetch';

import { csrfMiddleware } from './csrf';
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
  const client = createClient<paths>({
    ...options,
    baseUrl: API_BASE_URL,
    credentials: 'same-origin',
  });
  client.use(csrfMiddleware, problemMiddleware);
  return client;
}

export type ApiClient = ReturnType<typeof createApiClient>;

export const api: ApiClient = createApiClient();
