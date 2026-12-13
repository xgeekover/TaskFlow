import { defineConfig, devices } from '@playwright/test';

/**
 * The large-render record (testing-strategy §13.8 "실제 브라우저 대량 렌더", D-072, D-081 — a record, not a gate): one
 * Chromium, one worker, the `*.render.ts` files of this directory only — the default `npm run e2e` never collects them
 * (its files are `*.spec.ts`). Started by `npm run e2e:render` (e2e/render/run-render.ts), which builds the app, starts
 * the E2E API (D-058 — `taskflow_e2e`, recreated) and `vite preview`, and sets `E2E_BASE_URL`; this config starts no
 * server of its own. Against the E2E dev server instead (a development build — slower, for comparison only):
 * `E2E_BASE_URL=http://localhost:5174 E2E_STACK=e2e npx playwright test -c e2e/render/playwright.render.config.ts`
 * with `npm run e2e:api` and the E2E dev server already running.
 *
 * Only on the E2E stack (D-137, D-135 follow-up 4 — the same rule as playwright.readme.config.ts): without
 * `E2E_STACK=e2e` globalSetup would skip its D-058 checks (the web origin forwards to the E2E API on 8091, which writes
 * into `taskflow_e2e`) and the bulk seed would write 2,000 tasks into whatever stack E2E_BASE_URL points at, so the
 * config refuses to run.
 */
const BASE_URL = process.env['E2E_BASE_URL'];
if (!BASE_URL) {
  throw new Error(
    'The render record runs against a running E2E stack: use `npm run e2e:render` (build + E2E API + vite preview), ' +
      'or set E2E_BASE_URL (and E2E_STACK=e2e) to an E2E web server that is already running.',
  );
}
if (process.env['E2E_STACK'] !== 'e2e') {
  throw new Error(
    'The render record runs on the E2E stack only (web origin → E2E API 8091 → taskflow_e2e): set ' +
      'E2E_STACK=e2e next to E2E_BASE_URL, or use `npm run e2e:render`, so globalSetup checks the stack before the ' +
      'bulk seed writes anything.',
  );
}

// One id per run (DI-9): the render account is recognisable and globalTeardown can prove it stayed out of `taskflow`.
process.env['E2E_RUN_ID'] ??= Date.now().toString(36);

export default defineConfig({
  testDir: '.',
  testMatch: '**/*.render.ts',
  fullyParallel: false,
  workers: 1,
  // A record is taken once; a failure is a finding, never retried into a number (D-045 G-01).
  retries: 0,
  // Seeding 2,000 tasks, 1,900 dependencies and 100 files through the API takes minutes on a loaded machine.
  timeout: 20 * 60_000,
  reporter: [['list']],
  // The same isolation checks as the suite (D-058): the web origin's /api is the E2E API writing into taskflow_e2e,
  // and after the run none of its accounts is in the development database.
  globalSetup: '../support/global-setup.ts',
  globalTeardown: '../support/global-teardown.ts',
  use: {
    baseURL: BASE_URL,
    trace: 'off',
    screenshot: 'only-on-failure',
  },
  projects: [
    {
      name: 'render-chromium',
      // The suite's browser profile (Playwright's Desktop Chrome device — the record prints the viewport), Korean, Seoul.
      use: { ...devices['Desktop Chrome'], locale: 'ko-KR', timezoneId: 'Asia/Seoul' },
    },
  ],
});
