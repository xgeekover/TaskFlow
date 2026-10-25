import { defineConfig, devices } from '@playwright/test';

import { LANGUAGE_STORAGE_KEY } from './src/i18n/config';

/** Override to run against an already running stack (e.g. `vite preview` or a container); the dev server is then not started. */
const EXTERNAL_BASE_URL = process.env['E2E_BASE_URL'];
const BASE_URL = EXTERNAL_BASE_URL ?? 'http://localhost:5173';
const isCI = Boolean(process.env['CI']);

export default defineConfig({
  testDir: './e2e',
  fullyParallel: true,
  forbidOnly: isCI,
  // No retries anywhere (decision-log D-045 G-01): a flaky test must fail visibly, not be retried into green.
  retries: 0,
  reporter: [[isCI ? 'github' : 'list'], ['html', { open: 'never' }]],
  use: {
    baseURL: BASE_URL,
    trace: 'retain-on-failure',
  },
  projects: [
    {
      // Korean is the default UI language: every flow runs here.
      name: 'ko',
      use: { ...devices['Desktop Chrome'], locale: 'ko-KR' },
    },
    {
      // English runs (E2E-13 and any test tagged @en) start with English already chosen, the same way a
      // returning visitor's stored choice would (src/i18n/config.ts LANGUAGE_STORAGE_KEY).
      name: 'en',
      grep: /@en\b/,
      use: {
        ...devices['Desktop Chrome'],
        locale: 'en-US',
        storageState: {
          cookies: [],
          origins: [{ origin: new URL(BASE_URL).origin, localStorage: [{ name: LANGUAGE_STORAGE_KEY, value: 'en' }] }],
        },
      },
    },
  ],
  webServer: EXTERNAL_BASE_URL
    ? undefined
    : {
        // `predev` regenerates the API types first, exactly like a developer run.
        command: 'npm run dev',
        url: BASE_URL,
        reuseExistingServer: !isCI,
        timeout: 120_000,
      },
});
