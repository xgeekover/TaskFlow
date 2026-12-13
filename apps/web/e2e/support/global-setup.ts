/**
 * Runs once before any test, after Playwright has started (or reused) the API and web servers — and proves the wiring
 * the E2E isolation (D-058, P-10) depends on, so that a wrong server fails the run before a test writes anything:
 *
 *  1. A session made **directly on the E2E API** (:8091) is the session the web origin's `/api` sees. Cookies ignore
 *     ports, so the same request context carries it to :5174; a web server that proxies to a development API on :8090
 *     (say a dev server started by hand on 5174) answers 401 there and writes nothing.
 *  2. The account that request registered is a row of `taskflow_e2e` — the API on :8091 writes into the E2E database.
 *
 * Skipped with E2E_BASE_URL: an external stack (containers) has its own wiring and database — unless `E2E_STACK=e2e`
 * says the external web server is in front of this E2E API (the preview run, e2e/support/run-preview.ts): then the same
 * checks run against that origin.
 */
import { request } from '@playwright/test';

import { register, TEST_PASSWORD, type TestAccount } from './api';
import { E2E_API_URL, E2E_DATABASE, E2E_WEB_ORIGIN, e2eServicesLabel, queryDatabase } from './start-api';

/** `E2E_RUN_ID` (playwright.config.ts) — part of every account name, and of SQL below, so letters and digits only. */
export function runId(): string {
  const id = process.env['E2E_RUN_ID'] ?? '';
  if (!/^[a-z0-9]+$/.test(id)) {
    throw new Error(`E2E_RUN_ID must be lower-case letters and digits (DI-9), got ${JSON.stringify(id)}`);
  }
  return id;
}

/**
 * The web origin whose wiring and data are checked (D-058): the E2E dev server, or an external base URL that serves the
 * E2E API (`E2E_STACK=e2e` — `npm run e2e:preview`). `null` for any other external stack: nothing to check here.
 */
export function checkedWebOrigin(): string | null {
  const external = process.env['E2E_BASE_URL'];
  if (!external) {
    return E2E_WEB_ORIGIN;
  }
  return process.env['E2E_STACK'] === 'e2e' ? new URL(external).origin : null;
}

export default async function globalSetup(): Promise<void> {
  const webOrigin = checkedWebOrigin();
  if (webOrigin === null) {
    return;
  }
  const run = runId();
  const probe: TestAccount = {
    email: `e2e-setup-${run}@taskflow.test`,
    password: TEST_PASSWORD,
    displayName: `E2E setup ${run}`,
    suffix: run,
  };
  const api = await request.newContext({ baseURL: E2E_API_URL });
  try {
    const user = await register(api, probe, { locale: 'ko', timeZone: 'Asia/Seoul' });

    const throughWeb = await api.get(`${webOrigin}/api/v1/auth/me`);
    const seen = throughWeb.ok() ? ((await throughWeb.json()) as { id?: string }).id : undefined;
    if (seen !== user.id) {
      throw new Error(
        `The web server on ${webOrigin} does not forward /api to the E2E API on ${E2E_API_URL} ` +
          `(GET /api/v1/auth/me through it answered ${throughWeb.status()} for a session of the E2E API). ` +
          'Whatever runs on that port is not the E2E web server — stop it and run again (D-058).',
      );
    }

    const [rows] = queryDatabase(E2E_DATABASE, `SELECT COUNT(*) FROM users WHERE email = '${probe.email}'`);
    if (rows !== '1') {
      throw new Error(
        `The API on ${E2E_API_URL} did not write into the database ${E2E_DATABASE} (probe account rows: ${rows ?? 'none'}). ` +
          'It is not the E2E API — stop it and let Playwright start e2e/support/start-api.ts (D-058).',
      );
    }
    const [migrations] = queryDatabase(E2E_DATABASE, 'SELECT COUNT(*) FROM flyway_schema_history WHERE success = 1');
    console.log(
      `[e2e] isolation checked (D-058): web ${webOrigin} → API ${E2E_API_URL} → database ${E2E_DATABASE} ` +
        `(${migrations ?? '?'} Flyway migrations applied) in ${e2eServicesLabel()}, run ${run}`,
    );
  } finally {
    await api.dispose();
  }
}
