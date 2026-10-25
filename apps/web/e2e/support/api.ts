/**
 * API helpers for test data and for re-reading state after a UI step (testing-strategy §3.4 "api.ts", §5.4 "UI 단언 +
 * API 단언"). Requests go through the same origin as the browser (`baseURL` + relative `/api/v1/...` → Vite proxy), so
 * a `BrowserContext.request` shares the browser's session cookie — registering with it signs that browser in.
 *
 * Writes carry the CSRF token from `GET /auth/csrf` in `X-XSRF-TOKEN` (contract `getCsrfToken`); a token is fetched
 * before every write because sign-in, registration and sign-out rotate it, and a 403 `CSRF_INVALID` is retried once
 * with a fresh token — the same rule as the app's transport.
 */
import type { APIRequestContext, APIResponse, TestInfo } from '@playwright/test';

import type { components } from '../../src/api/generated/schema';

export type CurrentUser = components['schemas']['CurrentUser'];
export type Workspace = components['schemas']['Workspace'];
export type WorkspaceList = components['schemas']['WorkspaceList'];
export type WorkspaceMember = components['schemas']['WorkspaceMember'];
export type WorkspaceMemberPage = components['schemas']['WorkspaceMemberPage'];
export type RegisterRequest = components['schemas']['RegisterRequest'];
export type Problem = components['schemas']['Problem'];

const API = '/api/v1';

/** Same for every test account: only accounts on the reserved `.test` domain are created, never real addresses. */
export const TEST_PASSWORD = 'E2e-Passw0rd!';

/**
 * Identifies this run's data (DI-9). Set once in playwright.config.ts so every worker shares it; the fallback only
 * matters if a support module is used outside the runner.
 */
const RUN_ID = process.env['E2E_RUN_ID'] ?? Date.now().toString(36);
let sequence = 0;

export interface TestAccount {
  email: string;
  password: string;
  displayName: string;
  /** `<run>-<worker>-<n>`: unique per account, also usable to name the account's own data. */
  suffix: string;
}

/**
 * A new account name for one test: `e2e-<flow>-<run>-<worker>-<n>@taskflow.test` (DI-9). `.test` is reserved, so no
 * mail can ever be delivered for it. The display name carries the same suffix, which keeps rows and toasts unique.
 */
export function newAccount(flow: string, testInfo: TestInfo, displayNamePrefix: string): TestAccount {
  sequence += 1;
  const suffix = `${RUN_ID}-${testInfo.workerIndex}-${sequence}`;
  return {
    email: `e2e-${flow}-${suffix}@taskflow.test`,
    password: TEST_PASSWORD,
    displayName: `${displayNamePrefix} ${suffix}`,
    suffix,
  };
}

async function failure(response: APIResponse, what: string, expected: number): Promise<Error> {
  const body = await response.text();
  if (response.status() === 429) {
    return new Error(
      `${what}: 429 RATE_LIMITED. The API on :8090 runs with the default D-047 limits; stop it and let ` +
        `Playwright start it (e2e/support/start-api.ts raises the limits) or start it with \`npm run e2e:api\`.`,
    );
  }
  // Problem bodies never contain the submitted values, so they are safe to show.
  return new Error(`${what}: expected HTTP ${expected}, got ${response.status()} ${body}`);
}

async function problemCode(response: APIResponse): Promise<string | null> {
  try {
    return ((await response.json()) as Partial<Problem>).code ?? null;
  } catch {
    return null;
  }
}

async function csrfHeaders(request: APIRequestContext): Promise<Record<string, string>> {
  const response = await request.get(`${API}/auth/csrf`);
  if (response.status() !== 200) {
    throw await failure(response, 'GET /auth/csrf', 200);
  }
  const { headerName, token } = (await response.json()) as components['schemas']['CsrfToken'];
  return { [headerName]: token };
}

/** `POST` with CSRF. Resolves the parsed body (undefined for 204) or throws when the status is not `expected`. */
export async function apiPost<T>(
  request: APIRequestContext,
  path: string,
  data: unknown,
  expected: number,
): Promise<T> {
  const send = async () => request.post(`${API}${path}`, { data, headers: await csrfHeaders(request) });
  let response = await send();
  if (response.status() === 403 && (await problemCode(response)) === 'CSRF_INVALID') {
    response = await send();
  }
  if (response.status() !== expected) {
    throw await failure(response, `POST ${path}`, expected);
  }
  return (response.status() === 204 ? undefined : await response.json()) as T;
}

export async function apiGet<T>(request: APIRequestContext, path: string): Promise<T> {
  const response = await request.get(`${API}${path}`);
  if (response.status() !== 200) {
    throw await failure(response, `GET ${path}`, 200);
  }
  return (await response.json()) as T;
}

/** `GET` that is expected to fail: the problem body (RFC 9457 + `code`, D-010) for the given status. */
export async function apiGetProblem(request: APIRequestContext, path: string, expected: number): Promise<Problem> {
  const response = await request.get(`${API}${path}`);
  if (response.status() !== expected) {
    throw await failure(response, `GET ${path}`, expected);
  }
  return (await response.json()) as Problem;
}

/** Registers the account (201 signs this request context in). */
export async function register(
  request: APIRequestContext,
  account: TestAccount,
  options: Pick<RegisterRequest, 'locale' | 'timeZone'>,
): Promise<CurrentUser> {
  const body: RegisterRequest = {
    email: account.email,
    password: account.password,
    displayName: account.displayName,
    ...options,
  };
  return apiPost<CurrentUser>(request, '/auth/register', body, 201);
}

export async function currentUser(request: APIRequestContext): Promise<CurrentUser> {
  return apiGet<CurrentUser>(request, '/auth/me');
}

export async function workspaces(request: APIRequestContext): Promise<Workspace[]> {
  return (await apiGet<WorkspaceList>(request, '/workspaces')).items;
}

export async function workspaceMembers(request: APIRequestContext, workspaceId: string): Promise<WorkspaceMember[]> {
  return (await apiGet<WorkspaceMemberPage>(request, `/workspaces/${workspaceId}/members?size=100`)).items;
}
