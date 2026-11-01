/**
 * Runs once after all tests (D-058, P-10): every account this run registered must be in `taskflow_e2e` and **none** in
 * the development database `taskflow` — otherwise the run fails, naming how many leaked. Skipped with E2E_BASE_URL,
 * except for the preview run in front of the E2E API (`E2E_STACK=e2e` — e2e/support/run-preview.ts).
 *
 * The E2E API's two run settings are checked as well, when this run's launcher started it (its marker names the store
 * and the log): attachments went to the launch's own temporary store (D-076) — every attachment row of `taskflow_e2e`
 * has its file there, so the API wrote nowhere else (the store is removed when the launcher stops, after this teardown:
 * Playwright stops its web servers last) — and the due-date reminder job never ran (D-074 — its first run would be a
 * minute after the API started, so a run shorter than that proves less).
 */
import { readFileSync } from 'node:fs';
import { join } from 'node:path';

import { checkedWebOrigin, runId } from './global-setup';
import {
  countFiles,
  currentLaunch,
  DEVELOPMENT_DATABASE,
  DUE_REMINDER_RUN_LOG,
  E2E_DATABASE,
  queryDatabase,
  STORE_STAGING_DIRECTORY,
} from './start-api';

/** This run's accounts: `e2e-<flow>-<run>-<worker>-<n>@taskflow.test` (DI-9) and the setup probe `e2e-setup-<run>@…`. */
function accountsOfRun(run: string): string {
  return (
    `SELECT COUNT(*) FROM users WHERE email LIKE 'e2e-%@taskflow.test' ` +
    `AND (email LIKE '%-${run}-%' OR email LIKE '%-${run}@%')`
  );
}

export default function globalTeardown(): void {
  if (checkedWebOrigin() === null) {
    return;
  }
  const run = runId();
  const [inE2e] = queryDatabase(E2E_DATABASE, accountsOfRun(run));
  // A development database that was never migrated (CI: compose only creates it) cannot hold any account.
  const [hasUsers] = queryDatabase(
    DEVELOPMENT_DATABASE,
    `SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA = '${DEVELOPMENT_DATABASE}' AND TABLE_NAME = 'users'`,
  );
  const [inDevelopment] = hasUsers === '0' ? ['0'] : queryDatabase(DEVELOPMENT_DATABASE, accountsOfRun(run));
  console.log(
    `[e2e] run ${run}: ${inE2e ?? '?'} accounts in ${E2E_DATABASE}, ${inDevelopment ?? '?'} in ${DEVELOPMENT_DATABASE}`,
  );
  const launch = currentLaunch();
  // Soft-deleted attachments keep their row and their file (D-025), so rows and stored files go together.
  const rows = Number(queryDatabase(E2E_DATABASE, 'SELECT COUNT(*) FROM attachments')[0] ?? Number.NaN);
  const problems: string[] = [];
  if (launch) {
    const files = countFiles(launch.store, STORE_STAGING_DIRECTORY);
    const staging = countFiles(join(launch.store, STORE_STAGING_DIRECTORY));
    console.log(
      `[e2e] attachments: ${rows} rows in ${E2E_DATABASE}, ${files} files in the launch's store ${launch.store} ` +
        `(${staging} in ${STORE_STAGING_DIRECTORY}; removed when the E2E API stops — D-076)`,
    );
    if (!(files >= rows)) {
      problems.push(
        `${rows} attachment rows but only ${files} files in the launch's store — the E2E API stored attachments ` +
          'somewhere else (TASKFLOW_STORAGE_DIR, D-076)',
      );
    }
    const logLines = launch.log ? readFileSync(launch.log, 'utf8').split('\n') : [];
    const dueRuns = logLines.filter((line) => DUE_REMINDER_RUN_LOG.test(line));
    console.log(`[e2e] due-date reminder runs in the E2E API's log: ${dueRuns.length} (D-074: the job is off)`);
    if (dueRuns.length > 0) {
      problems.push(`the due-date reminder job ran in the E2E API (${dueRuns.length}×) — it must be off (D-074)`);
    }
  } else {
    console.log(
      `[e2e] attachments: ${rows} rows in ${E2E_DATABASE}; the E2E API was not started by e2e/support/start-api.ts ` +
        'of this version, so its store and log are not known',
    );
  }
  if (inDevelopment !== '0') {
    throw new Error(
      `${inDevelopment ?? '?'} accounts of E2E run ${run} are in the development database ${DEVELOPMENT_DATABASE} ` +
        `— the run did not stay in ${E2E_DATABASE} (D-058).`,
    );
  }
  if (problems.length > 0) {
    throw new Error(`E2E API settings: ${problems.join('; ')}.`);
  }
}
