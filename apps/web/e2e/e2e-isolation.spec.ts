/**
 * D-058 (outside the 13 required flows): the guard in front of the launcher's `DROP DATABASE`, and the preview run's
 * ports and checks. No browser — the plain Playwright `test`, so the automatic page checks of support/fixtures.ts are
 * not involved. The end-to-end proof that a run writes only into `taskflow_e2e` is support/global-setup.ts (before the
 * tests) and global-teardown.ts (after).
 */
import { expect, test } from '@playwright/test';

import { checkedWebOrigin } from './support/global-setup';
import { E2E_STACK_E2E, PREVIEW_API_PORT, PREVIEW_WEB_ORIGIN, PREVIEW_WEB_PORT } from './support/run-preview';
import {
  DEVELOPMENT_DATABASE,
  E2E_API_PORT,
  E2E_DATABASE,
  E2E_WEB_ORIGIN,
  E2E_WEB_PORT,
  requireE2eDatabaseName,
} from './support/start-api';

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

test(
  'D-058 the preview run uses the E2E API and a port of its own, and is checked like the E2E stack',
  { tag: ['@D-058'] },
  () => {
    // npm run e2e:preview (support/run-preview.ts): the build behind `vite preview`, in front of the E2E API.
    expect(PREVIEW_API_PORT).toBe(E2E_API_PORT);
    expect([5173, E2E_WEB_PORT, 4173, 8090, E2E_API_PORT]).not.toContain(PREVIEW_WEB_PORT);

    // globalSetup/globalTeardown check the E2E dev server, the preview in front of the E2E API, and nothing else.
    const saved = { base: process.env['E2E_BASE_URL'], stack: process.env['E2E_STACK'] };
    const set = (name: string, value: string | undefined) => {
      if (value === undefined) {
        delete process.env[name];
      } else {
        process.env[name] = value;
      }
    };
    try {
      set('E2E_BASE_URL', undefined);
      set('E2E_STACK', undefined);
      expect(checkedWebOrigin()).toBe(E2E_WEB_ORIGIN);
      set('E2E_BASE_URL', 'http://localhost:8088');
      expect(checkedWebOrigin(), 'another external stack (containers) is not checked here').toBeNull();
      set('E2E_BASE_URL', PREVIEW_WEB_ORIGIN);
      expect(checkedWebOrigin(), 'only with E2E_STACK=e2e').toBeNull();
      set('E2E_STACK', E2E_STACK_E2E);
      expect(checkedWebOrigin()).toBe(PREVIEW_WEB_ORIGIN);
    } finally {
      set('E2E_BASE_URL', saved.base);
      set('E2E_STACK', saved.stack);
    }
  },
);
