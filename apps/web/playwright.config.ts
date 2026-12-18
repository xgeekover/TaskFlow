import { defineConfig, devices } from '@playwright/test';

import { E2E_API_URL, E2E_WEB_ORIGIN, E2E_WEB_PORT, e2eServices } from './e2e/support/start-api';
import { COLOR_SCHEME_STORAGE_KEY } from './src/app/providers/color-scheme-config';
import { LANGUAGE_STORAGE_KEY } from './src/i18n/config';

/**
 * Override to run against an already running stack (e.g. `vite preview` or a container); then nothing is started here
 * and that stack must include the API.
 */
const EXTERNAL_BASE_URL = process.env['E2E_BASE_URL'];
/**
 * The E2E stack has ports of its own (D-058): web 5174 → API 8091 → database `taskflow_e2e`. A developer's servers on
 * 5173/8090 (D-003, development database) are never reused, so a run cannot write into the development database.
 */
const BASE_URL = EXTERNAL_BASE_URL ?? E2E_WEB_ORIGIN;
/** Ready = UP including the database (D-033). */
const API_HEALTH_URL = `${E2E_API_URL}/actuator/health`;
const isCI = Boolean(process.env['CI']);
/**
 * Firefox and WebKit smoke (NFR-142, testing-strategy §13.9) only on request: `E2E_CROSS_BROWSER=1`. Those browsers are
 * not installed by default (`npx playwright install firefox webkit` downloads them — a dependency install that needs
 * the user's approval), so the default run and the factory gate never try to start them.
 */
const CROSS_BROWSER = process.env['E2E_CROSS_BROWSER'] === '1';

/**
 * Where MariaDB and Mailpit come from (e2e/support/e2e-services.ts, D-137): by default the local compose project
 * `taskflow` (`docker compose up -d --wait`, repository root — CI); with `E2E_SERVICES=sandbox` and `E2E_SANDBOX_HOST`
 * the compose project `sbx-taskflow` on a Docker host (`npm run sandbox:e2e -- up`). Resolved here so that a wrong
 * setting stops the run before any server starts; the launcher, globalSetup/globalTeardown and mail.ts use the same.
 */
e2eServices();

// One id per run, shared by every worker (they inherit the environment), so the run's data is recognisable (DI-9).
process.env['E2E_RUN_ID'] ??= Date.now().toString(36);

export default defineConfig({
  testDir: './e2e',
  fullyParallel: true,
  forbidOnly: isCI,
  // No retries anywhere (decision-log D-045 G-01): a flaky test must fail visibly, not be retried into green.
  retries: 0,
  failOnFlakyTests: isCI,
  // Flows run against the real API (BCrypt-hashed sign-ups, a dev server compiling on first use): more than the 30 s
  // default, still short enough to stop a hung step.
  timeout: 60_000,
  reporter: [[isCI ? 'github' : 'list'], ['html', { open: 'never' }]],
  // Before any test writes: the web server forwards /api to the E2E API and that API writes into `taskflow_e2e`;
  // after the run: none of the run's accounts is in the development database (D-058). Skipped for E2E_BASE_URL.
  globalSetup: './e2e/support/global-setup.ts',
  globalTeardown: './e2e/support/global-teardown.ts',
  use: {
    baseURL: BASE_URL,
    // Evidence from the first (and only) failing attempt (D-050).
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
    video: 'retain-on-failure',
  },
  projects: [
    {
      // Korean is the default UI language: every flow runs here — except E2E-13, which is the switch to English itself
      // and runs in the `en` project only (testing-strategy §5.3).
      name: 'ko',
      testIgnore: /e2e-13-english-main-flow\.spec\.ts$/,
      use: { ...devices['Desktop Chrome'], locale: 'ko-KR', timezoneId: 'Asia/Seoul' },
    },
    {
      // Every flow runs in English too (Phase 8, testing-strategy §5.3 — no grep since P8-T13), starting with English
      // already chosen, the same way a returning visitor's stored choice would (src/i18n/config.ts
      // LANGUAGE_STORAGE_KEY). The browser is in another time zone than the Korean project, so times shown in the
      // account's zone are checked away from Asia/Seoul. It also runs in the light colour scheme, stored the same way
      // (src/app/providers/color-scheme-config.ts), while `ko` keeps the default dark: every screen and its axe check
      // run once in each scheme at no extra cost (D-121; e2e-14-theme.spec.ts switches schemes in both projects).
      name: 'en',
      use: {
        ...devices['Desktop Chrome'],
        locale: 'en-US',
        timezoneId: 'America/New_York',
        storageState: {
          cookies: [],
          origins: [
            {
              origin: new URL(BASE_URL).origin,
              localStorage: [
                { name: LANGUAGE_STORAGE_KEY, value: 'en' },
                { name: COLOR_SCHEME_STORAGE_KEY, value: 'light' },
              ],
            },
          ],
        },
      },
    },
    // The smoke flow (E2E-00) and the checks tagged `@cross-browser-smoke` (the wiki skip link raised through `:has()` —
    // F-UX01-4) in the other engines, Korean like a first visit — opt-in, see CROSS_BROWSER.
    ...(CROSS_BROWSER
      ? [
          {
            name: 'firefox-smoke',
            grep: /@E2E-00\b|@cross-browser-smoke\b/,
            use: { ...devices['Desktop Firefox'], locale: 'ko-KR', timezoneId: 'Asia/Seoul' },
          },
          {
            name: 'webkit-smoke',
            grep: /@E2E-00\b|@cross-browser-smoke\b/,
            use: { ...devices['Desktop Safari'], locale: 'ko-KR', timezoneId: 'Asia/Seoul' },
          },
        ]
      : []),
  ],
  // The database and Mailpit come from `docker compose up -d --wait` (repository root) — or, with E2E_SERVICES=sandbox,
  // from `npm run sandbox:e2e -- up` — before the run. Locally a server
  // that already answers on the E2E ports is reused (e.g. `npm run e2e:api` kept running in another terminal — only the
  // E2E launcher uses those ports); CI always starts both.
  webServer: EXTERNAL_BASE_URL
    ? undefined
    : [
        {
          // Builds the boot jar (`./gradlew bootJar`, skipped with E2E_API_JAR), recreates the `taskflow_e2e` database
          // and runs the jar on JDK 21 on port 8091 with the E2E rate limits — see e2e/support/start-api.ts. The first
          // build of a fresh checkout can take minutes.
          name: 'api',
          command: 'node e2e/support/start-api.ts',
          url: API_HEALTH_URL,
          reuseExistingServer: !isCI,
          timeout: 300_000,
          gracefulShutdown: { signal: 'SIGTERM', timeout: 20_000 },
        },
        {
          // The developer's dev server, on the E2E port and proxying /api to the E2E API (vite.config.ts reads
          // TASKFLOW_API_PROXY_TARGET). `predev` regenerates the API types first, exactly like a developer run.
          name: 'web',
          command: `npm run dev -- --port ${E2E_WEB_PORT} --strictPort`,
          env: { TASKFLOW_API_PROXY_TARGET: E2E_API_URL },
          url: BASE_URL,
          reuseExistingServer: !isCI,
          timeout: 120_000,
          gracefulShutdown: { signal: 'SIGTERM', timeout: 5_000 },
        },
      ],
});
