/**
 * E2E-17 시스템 관리자 (D-147) — the one end-to-end proof that `TASKFLOW_SYSTEM_ADMIN_EMAILS` reaches the packaged API:
 * the launcher (start-api.ts) and the fullstack overlay (compose.e2e.yml) name one fixed administrator per language
 * project (`E2E_SYSTEM_ADMINS`). An administrator sees the navigation entry and, on `/admin`, a project of a team
 * workspace they are not a member of; anyone else sees no entry, the in-shell "not found" panel at `/admin`, and 404
 * from the admin API. Data is prepared through the API (D-142: 60 s per test); an API reused across runs keeps its
 * database, so the administrator registers or signs in (`registerOrSignIn`).
 */
import {
  apiGet,
  apiGetProblem,
  createProject,
  createTeamWorkspace,
  newAccount,
  register,
  registerOrSignIn,
  TEST_PASSWORD,
} from './support/api';
import { checkScreen, expect, test } from './support/fixtures';
import { E2E_SYSTEM_ADMINS } from './support/start-api';

import type { components } from '../src/api/generated/schema';

type AdminProjectPage = components['schemas']['AdminProjectPage'];

/** The web list's page size (features/admin/api.ts — the contract's default). */
const WEB_PAGE_SIZE = 20;

test.describe('E2E-17 system administration', () => {
  test(
    'E2E-17 a system administrator sees the admin entry and every project, another team\'s included',
    { tag: ['@E2E-17', '@D-147'] },
    async ({ page, newApi, t, lang }, testInfo) => {
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const options = { locale: lang, timeZone } as const;
      // Someone else's team and project — the administrator is not a member of either.
      const owner = newAccount('17', testInfo, lang === 'ko' ? '다른 팀장' : 'Other lead');
      const ownerApi = await newApi();
      await register(ownerApi, owner, options);
      // A leading "0" sorts the workspace before the "E2E-NN …" ones, so the row stays near the top of the fixed order.
      const workspace = await createTeamWorkspace(ownerApi, `0 E2E-17 ${owner.suffix}`);
      const projectName = `${lang === 'ko' ? '다른 팀 프로젝트' : 'Other team project'} ${owner.suffix}`;
      const project = await createProject(ownerApi, { workspaceId: workspace.id, name: projectName });

      const admin = await registerOrSignIn(
        page.request,
        {
          email: E2E_SYSTEM_ADMINS[lang],
          password: TEST_PASSWORD,
          displayName: lang === 'ko' ? 'E2E 시스템 관리자' : 'E2E system admin',
          suffix: lang,
        },
        options,
      );
      expect(admin.systemAdmin, 'the launcher/compose list names this account').toBe(true);
      // Not a member: the project itself is "not found" for the administrator outside the admin area (D-147 grants
      // a read-only list, not access to other teams' projects).
      expect((await apiGetProblem(page.request, `/projects/${project.id}`, 404)).code).toBe('RESOURCE_NOT_FOUND');

      // Which page of the fixed order holds the row (other workers add projects meanwhile, so it is looked up).
      const all = await apiGet<AdminProjectPage>(page.request, '/admin/projects?size=100');
      const index = all.items.findIndex((item) => item.id === project.id);
      expect(index, 'the new project is within the first 100 rows of the admin list').toBeGreaterThanOrEqual(0);
      const uiPage = Math.floor(index / WEB_PAGE_SIZE) + 1;

      await page.goto('/');
      const navigation = page.getByRole('navigation', { name: t('nav:label') });
      const entry = navigation.getByRole('link', { name: t('nav:items.admin'), exact: true });
      await expect(entry).toBeVisible();
      await entry.click();
      await expect(page).toHaveURL(/\/admin$/);
      await expect(page.getByRole('heading', { level: 1, name: t('admin:title') })).toBeVisible();
      await expect(entry).toHaveAttribute('aria-current', 'page');

      if (uiPage > 1) {
        await page.goto(`/admin?page=${uiPage}`);
      }
      const table = page.getByRole('table', { name: t('admin:projects.tableCaption') });
      const row = table.getByRole('row').filter({ has: page.getByRole('rowheader', { name: projectName, exact: true }) });
      await expect(row).toHaveCount(1);
      await expect(row).toContainText(workspace.name);
      await expect(row).toContainText(t('workspace:type.TEAM'));
      await expect(row).toContainText(owner.displayName);
      await expect(row).toContainText(t('admin:projects.active'));
      // Owners are shown by display name only — no e-mail address on the screen (D-147 Q1).
      await expect(table).not.toContainText(owner.email);

      await checkScreen(page, 'system administration (D-147)');
    },
  );

  test(
    'E2E-17 anyone else sees no admin entry, the not-found panel at /admin and 404 from the admin API',
    { tag: ['@E2E-17', '@D-147'] },
    async ({ page, t, lang }, testInfo) => {
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const member = newAccount('17', testInfo, lang === 'ko' ? '일반 사용자' : 'Regular user');
      const me = await register(page.request, member, { locale: lang, timeZone });
      expect(me.systemAdmin).toBe(false);

      await page.goto('/');
      const navigation = page.getByRole('navigation', { name: t('nav:label') });
      await expect(navigation.getByRole('link', { name: t('nav:items.settings'), exact: true })).toBeVisible();
      await expect(navigation.getByRole('link', { name: t('nav:items.admin'), exact: true })).toHaveCount(0);

      // Typed in directly: the screen says "not found or no access" and asks the server for nothing (no 404 to excuse).
      await page.goto('/admin');
      await expect(page.getByRole('heading', { level: 1, name: t('common:inaccessible.title') })).toBeVisible();
      await expect(page.getByRole('heading', { name: t('admin:title') })).toHaveCount(0);

      // The server decides on its own (the screen only mirrors it): the whole area is 404, before any 400.
      expect((await apiGetProblem(page.request, '/admin/projects', 404)).code).toBe('RESOURCE_NOT_FOUND');
      expect((await apiGetProblem(page.request, '/admin/projects?page=abc', 404)).code).toBe('RESOURCE_NOT_FOUND');
    },
  );
});
