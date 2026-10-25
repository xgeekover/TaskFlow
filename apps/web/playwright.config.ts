import { defineConfig, devices } from '@playwright/test';

import { LANGUAGE_STORAGE_KEY } from './src/i18n/config';

/**
 * Override to run against an already running stack (e.g. `vite preview` or a container); then nothing is started here
 * and that stack must include the API.
 */
const EXTERNAL_BASE_URL = process.env['E2E_BASE_URL'];
const BASE_URL = EXTERNAL_BASE_URL ?? 'http://localhost:5173';
/** The API the dev server proxies `/api` to (vite.config.ts, D-003). Ready = UP including the database (D-033). */
const API_HEALTH_URL = 'http://localhost:8090/actuator/health';
const isCI = Boolean(process.env['CI']);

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
  use: {
    baseURL: BASE_URL,
    // Evidence from the first (and only) failing attempt (D-050).
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
    video: 'retain-on-failure',
  },
  projects: [
    {
      // Korean is the default UI language: every flow runs here.
      name: 'ko',
      use: { ...devices['Desktop Chrome'], locale: 'ko-KR', timezoneId: 'Asia/Seoul' },
    },
    {
      // English runs (E2E-13 and any test tagged @en) start with English already chosen, the same way a
      // returning visitor's stored choice would (src/i18n/config.ts LANGUAGE_STORAGE_KEY). The browser is in another
      // time zone than the Korean project, so times shown in the account's zone are checked away from Asia/Seoul.
      name: 'en',
      grep: /@en\b/,
      use: {
        ...devices['Desktop Chrome'],
        locale: 'en-US',
        timezoneId: 'America/New_York',
        storageState: {
          cookies: [],
          origins: [{ origin: new URL(BASE_URL).origin, localStorage: [{ name: LANGUAGE_STORAGE_KEY, value: 'en' }] }],
        },
      },
    },
  ],
  // The database and Mailpit come from `docker compose up -d --wait` (repository root) before the run. Locally a server
  // that already answers is reused (e.g. `npm run e2e:api` kept running in another terminal); CI always starts both.
  webServer: EXTERNAL_BASE_URL
    ? undefined
    : [
        {
          // Builds the boot jar (`./gradlew bootJar`, skipped with E2E_API_JAR) and runs it on JDK 21 with the E2E rate
          // limits — see e2e/support/start-api.ts. The first build of a fresh checkout can take minutes.
          name: 'api',
          command: 'node e2e/support/start-api.ts',
          url: API_HEALTH_URL,
          reuseExistingServer: !isCI,
          timeout: 300_000,
          gracefulShutdown: { signal: 'SIGTERM', timeout: 20_000 },
        },
        {
          // `predev` regenerates the API types first, exactly like a developer run.
          name: 'web',
          command: 'npm run dev',
          url: BASE_URL,
          reuseExistingServer: !isCI,
          timeout: 120_000,
          gracefulShutdown: { signal: 'SIGTERM', timeout: 5_000 },
        },
      ],
});
