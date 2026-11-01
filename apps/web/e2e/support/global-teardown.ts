/**
 * Runs once after all tests (D-058, P-10): every account this run registered must be in `taskflow_e2e` and **none** in
 * the development database `taskflow` — otherwise the run fails, naming how many leaked. Skipped with E2E_BASE_URL,
 * except for the preview run in front of the E2E API (`E2E_STACK=e2e` — e2e/support/run-preview.ts).
 *
 * It also says where the run's attachments went (D-076): the store of the running E2E API's launch, a temporary
 * directory the launcher removes when it stops — after this teardown (Playwright stops its web servers last).
 */
import { checkedWebOrigin, runId } from './global-setup';
import {
  countFiles,
  currentAttachmentStore,
  DEVELOPMENT_DATABASE,
  E2E_DATABASE,
  queryDatabase,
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
  const store = currentAttachmentStore();
  const [attachments] = queryDatabase(E2E_DATABASE, 'SELECT COUNT(*) FROM attachments');
  console.log(
    store
      ? `[e2e] attachments: ${attachments ?? '?'} rows in ${E2E_DATABASE}, ${countFiles(store)} files in the launch's ` +
          `store ${store} (removed when the E2E API stops — D-076)`
      : `[e2e] attachments: ${attachments ?? '?'} rows in ${E2E_DATABASE}; the E2E API was not started by ` +
          'e2e/support/start-api.ts of this version, so its store is not known',
  );
  if (inDevelopment !== '0') {
    throw new Error(
      `${inDevelopment ?? '?'} accounts of E2E run ${run} are in the development database ${DEVELOPMENT_DATABASE} ` +
        `— the run did not stay in ${E2E_DATABASE} (D-058).`,
    );
  }
}
