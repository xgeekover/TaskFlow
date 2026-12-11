import { defineConfig, devices } from '@playwright/test';

import { COLOR_SCHEME_STORAGE_KEY } from '../../src/app/providers/color-scheme-config';
import { LANGUAGE_STORAGE_KEY } from '../../src/i18n/config';

/**
 * The README GIFs (README-01 — a documentation tool, not a gate): one Chromium, one worker, the `*.capture.ts` files of
 * this directory only — the default `npm run e2e` never collects them (its files are `*.spec.ts`). Started by
 * `npm run readme:gifs` (e2e/readme/run-readme.ts), which builds the app, starts the E2E API (D-058 — `taskflow_e2e`,
 * recreated) and `vite preview`, and sets `E2E_BASE_URL`; this config starts no server of its own. One GIF again:
 * `npm run readme:gifs -- -g sign-in`.
 *
 * Only on the E2E stack: without `E2E_STACK=e2e` globalSetup would skip its D-058 checks (the web origin forwards to the
 * E2E API on 8091, which writes into `taskflow_e2e`) and the demo seed would write accounts and data into whatever
 * stack E2E_BASE_URL points at, so the config refuses to run.
 *
 * The screen is the README's: 1280×800 at device scale 1 (readable text, small files), English chosen and the default
 * dark scheme stored the way a returning visitor's choice is (src/i18n/config.ts, color-scheme-config.ts).
 */
const BASE_URL = process.env['E2E_BASE_URL'];
if (!BASE_URL) {
  throw new Error(
    'The README GIFs are recorded on a running E2E stack: use `npm run readme:gifs` (build + E2E API + vite preview), ' +
      'or set E2E_BASE_URL (and E2E_STACK=e2e) to an E2E web server that is already running.',
  );
}
if (process.env['E2E_STACK'] !== 'e2e') {
  throw new Error(
    'The README GIFs are recorded on the E2E stack only (web origin → E2E API 8091 → taskflow_e2e): set ' +
      'E2E_STACK=e2e next to E2E_BASE_URL, or use `npm run readme:gifs`, so globalSetup checks the stack before the ' +
      'demo seed writes anything.',
  );
}

// One id per run (DI-9), like the suite: globalSetup's probe account is recognisable and globalTeardown checks it.
process.env['E2E_RUN_ID'] ??= Date.now().toString(36);

export default defineConfig({
  testDir: '.',
  testMatch: '**/*.capture.ts',
  fullyParallel: false,
  workers: 1,
  // A GIF is recorded once; a failed capture is looked at, never retried into a file.
  retries: 0,
  timeout: 5 * 60_000,
  reporter: [['list']],
  globalSetup: '../support/global-setup.ts',
  globalTeardown: '../support/global-teardown.ts',
  use: {
    baseURL: BASE_URL,
    trace: 'off',
    screenshot: 'only-on-failure',
  },
  projects: [
    {
      name: 'readme-chromium',
      use: {
        ...devices['Desktop Chrome'],
        viewport: { width: 1280, height: 800 },
        deviceScaleFactor: 1,
        locale: 'en-US',
        timezoneId: 'America/New_York',
        colorScheme: 'dark',
        storageState: {
          cookies: [],
          origins: [
            {
              origin: new URL(BASE_URL).origin,
              localStorage: [
                { name: LANGUAGE_STORAGE_KEY, value: 'en' },
                { name: COLOR_SCHEME_STORAGE_KEY, value: 'dark' },
              ],
            },
          ],
        },
      },
    },
  ],
});
