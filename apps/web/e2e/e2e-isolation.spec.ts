/**
 * D-058 (outside the 13 required flows): the guard in front of the launcher's `DROP DATABASE`. No browser — the plain
 * Playwright `test`, so the automatic page checks of support/fixtures.ts are not involved. The end-to-end proof that a
 * run writes only into `taskflow_e2e` is support/global-setup.ts (before the tests) and global-teardown.ts (after).
 */
import { expect, test } from '@playwright/test';

import { DEVELOPMENT_DATABASE, E2E_DATABASE, requireE2eDatabaseName } from './support/start-api';

test('D-058 the E2E launcher recreates taskflow_e2e and refuses any other database', { tag: ['@D-058'] }, () => {
  expect(requireE2eDatabaseName(E2E_DATABASE)).toBe('taskflow_e2e');

  const others = [
    DEVELOPMENT_DATABASE,
    'TASKFLOW_E2E',
    'taskflow_e2e ',
    ' taskflow_e2e',
    'taskflow_e2e\n',
    'taskflow_e2e2',
    'taskflow_e2e_old',
    'xtaskflow_e2e',
    'taskflow_e2e; DROP DATABASE taskflow',
    'taskflow_e2e`, `taskflow',
    'mysql',
    'information_schema',
    '',
  ];
  for (const name of others) {
    expect(() => requireE2eDatabaseName(name), `database name ${JSON.stringify(name)}`).toThrow(/^refusing to touch/);
  }
});
