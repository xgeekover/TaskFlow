/**
 * Time budgets of the unit tests (P3-FIX-W2): applied in tests/setup.ts and tests/test-utils.tsx, checked by
 * tests/app/test-timeouts.test.ts.
 *
 * Measured 2026-10-31 on the 10-core development Mac: full runs with every Testing Library wait timed and a 10 s cap,
 * from ambient load up to load average ~24 (a concurrent `npm run build` loop plus CPU burners, suite 2.5–3× slower).
 * Every wait finished and none came near the cap, so the old failures were screens arriving late, never screens that
 * do not arrive. The late waits were each file's first page heading right after `renderRoute`: 5–8× the same wait in
 * the file's later tests, because the lazily loaded page module was fetched and evaluated inside it. With the pages
 * preloaded (test-utils.tsx) that first wait halved.
 */

/** Slowest wait that succeeded, pages preloaded, at load average ~24 (SettingsPage, first heading); ~0.6 s normally. */
export const SLOWEST_MEASURED_WAIT_MS = 1_700;

/** Slowest test under the same load ("creates a task" in ProjectDetailPage took 6.7 s before the preload). */
export const SLOWEST_MEASURED_TEST_MS = 6_700;

/**
 * How long `findBy*` and `waitFor` keep retrying. Testing Library's default 1 s failed the late waits above (2.1 s
 * at worst before the preload, once over 3 s on a machine already at load average ~23 plus a concurrent build).
 */
export const ASYNC_UTIL_TIMEOUT_MS = 3_000;

/**
 * Per-test limit. Vitest's default 5 s failed the slowest tests above. This leaves the slowest test room for a wait
 * that then fails at the full async timeout, so a broken screen reports Testing Library's message with the DOM rather
 * than a bare "Test timed out".
 */
export const TEST_TIMEOUT_MS = 15_000;

/**
 * Loading every lazily loaded page once per test file (tests/test-utils.tsx): a one-off module import, not a wait for
 * the screen, so it has a limit of its own instead of the 10 s hook default.
 */
export const PAGE_PRELOAD_TIMEOUT_MS = 60_000;
