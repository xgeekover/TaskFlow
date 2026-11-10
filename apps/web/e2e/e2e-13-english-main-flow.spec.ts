/**
 * E2E-13 영어로 전환 후 주요 흐름 실행 (testing-strategy §5.4) — AC-321, AC-324, with AC-327 (status and priority names)
 * and AC-328 (a server error code in the current language) (FR-321~328, NFR-062, NFR-064, D-043, I-8). English only:
 * the switch itself is what is tested, so it runs in the `en` project (playwright.config.ts) and starts from a browser
 * with no stored language, like a first visit.
 *
 * Signed out, the login screen is Korean and turns English on the spot when English is chosen, and stays English after
 * a reload (AC-321). A new user whose account is Korean signs in (Korean screen), picks English in the account settings
 * (`updateCurrentUser`, no reload — FR-323), reloads, signs out and signs in again from another browser that has
 * nothing stored: English from the start (the account's choice). Then the main flow in English (AC-324): a project in
 * a team workspace, a task with an assignee, a priority and a due date, an `INVALID_SCHEDULE` refusal from the server
 * shown in English, a status change on the board, a comment, the dashboard — and back to Korean. Every screen: no
 * Hangul in the chrome (headings, buttons, labels, navigation — the seed data is ASCII; the default project's name was
 * stored in Korean at sign-up and is the one exception, D-043), dates in the en-US format, status names = `nameEn`,
 * and the API's codes stay codes.
 */
import type { Page } from '@playwright/test';

import {
  createTeamWorkspace,
  currentUser,
  dashboardOverview,
  getTask,
  newAccount,
  register,
  workflowStatuses,
  workspaceProjects,
} from './support/api';
import { checkScreen, expect, test } from './support/fixtures';
import { type MessageKey, type MessageValues, translate } from './support/i18n';
import { addDays, apiResponseTo, containing, shownDate, shownDateTime, statusNameIn } from './support/ui';

const en = (key: MessageKey, values?: MessageValues) => translate('en', key, values);
const ko = (key: MessageKey, values?: MessageValues) => translate('ko', key, values);

/** A fixed far date (testing-strategy §3.2) — never overdue, never due soon. */
const DUE_DATE = '2099-06-15';

/**
 * The texts of the screen chrome that contain Hangul (§10 I-8): the header, the navigation and the main area's headings,
 * buttons and labels. `allowed` is user data stored in Korean (the default project's name, D-043).
 */
async function hangulInChrome(page: Page, allowed: readonly string[]): Promise<string[]> {
  const main = page.getByRole('main');
  const parts = [
    page.getByRole('banner'),
    page.getByRole('navigation'),
    main.getByRole('heading'),
    main.getByRole('button'),
    main.locator('label'),
  ];
  const found: string[] = [];
  for (const part of parts) {
    for (const text of await part.allInnerTexts()) {
      const rest = allowed.reduce((remaining, name) => remaining.split(name).join(''), text);
      if (/[가-힣]/.test(rest)) {
        found.push(text.replace(/\s+/g, ' ').trim());
      }
    }
  }
  return found;
}

/** A marker on the page's window: still there afterwards means the page was not reloaded. */
async function markWindow(page: Page): Promise<void> {
  await page.evaluate('window.__e2e13NoReload = true');
}

async function stillSamePage(page: Page): Promise<boolean> {
  return page.evaluate<boolean>('window.__e2e13NoReload === true');
}

test.describe('E2E-13 English main flow', () => {
  // A first visit: nothing stored, so the screens start in Korean (FR-322).
  test.use({ storageState: { cookies: [], origins: [] } });

  test(
    'E2E-13 switches to English, keeps it after a reload and a new sign-in, runs the main flow in English and returns to Korean',
    { tag: ['@E2E-13', '@AC-321', '@AC-324', '@AC-327', '@AC-328'] },
    async ({ page, openPage, newApi, watch }, testInfo) => {
      const timeZone = testInfo.project.use.timezoneId ?? 'America/New_York';
      const account = newAccount('13', testInfo, 'Robin');
      // The account is Korean (the default); its API client is a session of its own.
      const meApi = await newApi();
      const me = await register(meApi, account, { locale: 'ko', timeZone });
      const workspace = await createTeamWorkspace(meApi, `E2E-13 Team ${account.suffix}`);
      const projectName = `E2E-13 Launch ${account.suffix}`;
      const title = `Write the release notes ${account.suffix}`;
      // The default project was named in the sign-up language (D-043): user data, not chrome.
      // The language picker names each language in itself ("한국어"), on purpose.
      const storedInKorean = [
        '한국어',
        ...(await workspaceProjects(meApi, me.personalWorkspaceId)).map((project) => project.name),
      ];
      const expectNoHangul = async (on: Page, screen: string) => {
        expect(await hangulInChrome(on, storedInKorean), `Hangul in the chrome of "${screen}"`).toEqual([]);
      };

      await test.step('signed out: Korean first, English at once when chosen, still English after a reload (AC-321)', async () => {
        await page.goto('/login');
        await expect(page.getByRole('heading', { level: 1, name: ko('pages:login.title') })).toBeVisible();
        await expect(page.locator('html')).toHaveAttribute('lang', 'ko');
        await markWindow(page);
        await page.getByRole('combobox', { name: ko('common:language.label') }).selectOption('en');
        await expect(page.getByRole('heading', { level: 1, name: en('pages:login.title') })).toBeVisible();
        await expect(page.locator('html')).toHaveAttribute('lang', 'en');
        await expect(page.getByRole('textbox', { name: en('auth:fields.email'), exact: true })).toBeVisible();
        expect(await stillSamePage(page), 'switched without a reload').toBe(true);
        await page.reload();
        await expect(page.getByRole('heading', { level: 1, name: en('pages:login.title') })).toBeVisible();
        await expect(page.locator('html')).toHaveAttribute('lang', 'en');
        await checkScreen(page, 'login (en)');
        await expectNoHangul(page, 'login (en)');
      });

      await test.step('signing in shows the account language: Korean', async () => {
        await page.getByRole('textbox', { name: en('auth:fields.email'), exact: true }).fill(account.email);
        await page.getByRole('textbox', { name: en('auth:fields.password'), exact: true }).fill(account.password);
        await page.getByRole('button', { name: en('auth:login.submit'), exact: true }).click();
        await expect(page.locator('html')).toHaveAttribute('lang', 'ko');
        await expect(page.getByRole('navigation', { name: ko('nav:label') })).toBeVisible();
      });

      await test.step('the account settings: English applies at once and is saved to the account (FR-323)', async () => {
        await page.goto('/settings');
        await expect(page.getByRole('heading', { level: 1, name: ko('pages:settings.title') })).toBeVisible();
        await markWindow(page);
        const saved = await apiResponseTo(page, 'PATCH', '/api/v1/auth/me', async () => {
          await page.getByRole('combobox', { name: ko('settings:language.label') }).selectOption('en');
        });
        expect(saved.status()).toBe(200);
        expect(((await saved.json()) as { locale: string }).locale).toBe('en');
        await expect(page.getByRole('heading', { level: 1, name: en('pages:settings.title') })).toBeVisible();
        await expect(page.locator('html')).toHaveAttribute('lang', 'en');
        await expect(page.getByRole('combobox', { name: en('settings:language.label') })).toHaveValue('en');
        expect(await stillSamePage(page), 'switched without a reload').toBe(true);
        expect((await currentUser(meApi)).locale).toBe('en');
        await checkScreen(page, 'settings (en)');
        await expectNoHangul(page, 'settings (en)');

        await page.reload();
        await expect(page.getByRole('heading', { level: 1, name: en('pages:settings.title') })).toBeVisible();
        await expect(page.locator('html')).toHaveAttribute('lang', 'en');
        await page.getByRole('button', { name: en('settings:signOut.submit'), exact: true }).click();
        await expect(page.getByRole('heading', { level: 1, name: en('pages:login.title') })).toBeVisible();
      });

      // Another browser with nothing stored: Korean until the account signs in, then the account's English.
      const browser = await openPage();
      await test.step('signing in again elsewhere: English from the account', async () => {
        await browser.goto('/login');
        await expect(browser.locator('html')).toHaveAttribute('lang', 'ko');
        await browser.getByRole('textbox', { name: ko('auth:fields.email'), exact: true }).fill(account.email);
        await browser.getByRole('textbox', { name: ko('auth:fields.password'), exact: true }).fill(account.password);
        await browser.getByRole('button', { name: ko('auth:login.submit'), exact: true }).click();
        await expect(browser.locator('html')).toHaveAttribute('lang', 'en');
        await expect(browser.getByRole('navigation', { name: en('nav:label') })).toBeVisible();
      });

      const projectId = await test.step('a project in the team workspace, created in English', async () => {
        await browser.goto(`/workspaces/${workspace.id}/projects`);
        await expect(browser.getByRole('heading', { level: 1, name: en('pages:projects.title') })).toBeVisible();
        await expect(browser.getByRole('heading', { name: en('project:list.emptyTitle') })).toBeVisible();
        await browser.getByRole('button', { name: en('project:create.open'), exact: true }).first().click();
        const dialog = browser.getByRole('dialog', { name: en('project:create.title') });
        await dialog.getByRole('textbox', { name: en('project:form.name'), exact: true }).fill(projectName);
        await checkScreen(browser, 'new project dialog (en)');
        await expectNoHangul(browser, 'new project dialog (en)');
        const created = await apiResponseTo(browser, 'POST', '/api/v1/projects', () =>
          dialog.getByRole('button', { name: en('project:create.submit'), exact: true }).click(),
        );
        expect(created.status()).toBe(201);
        await expect(
          browser.getByRole('alert').filter({ hasText: en('project:create.success', { name: projectName }) }),
        ).toBeVisible();
        return ((await created.json()) as { id: string }).id;
      });
      const statuses = await workflowStatuses(meApi, projectId);
      const todo = statuses.find((status) => status.category === 'NOT_STARTED');
      const doing = statuses.find((status) => status.category === 'IN_PROGRESS');

      const taskId = await test.step('a task with me as assignee, a priority and a due date (AC-327 names)', async () => {
        await browser.goto(`/projects/${projectId}`);
        await expect(browser.getByRole('heading', { level: 1, name: projectName })).toBeVisible();
        await browser.getByRole('button', { name: en('task:list.create'), exact: true }).click();
        const dialog = browser.getByRole('dialog', { name: en('task:form.createTitle') });
        await expect(dialog.getByRole('combobox', { name: en('task:form.status'), exact: true })).toHaveValue(
          statusNameIn('en', todo),
        );
        await dialog.getByRole('textbox', { name: en('task:form.title'), exact: true }).fill(title);
        const created = await apiResponseTo(browser, 'POST', `/api/v1/projects/${projectId}/tasks`, () =>
          dialog.getByRole('button', { name: en('task:form.submit'), exact: true }).click(),
        );
        expect(created.status()).toBe(201);
        const id = ((await created.json()) as { id: string }).id;
        await expect(browser.getByRole('alert').filter({ hasText: en('task:form.created', { title }) })).toBeVisible();
        await expect(browser.getByRole('heading', { level: 1, name: title })).toBeVisible();

        await browser.getByRole('combobox', { name: en('task:form.assignee'), exact: true }).click();
        await browser.getByRole('option', { name: `${account.displayName} (${account.email})`, exact: true }).click();
        await browser.getByRole('combobox', { name: en('task:form.priority'), exact: true }).click();
        await browser.getByRole('option', { name: en('task:priority.HIGH'), exact: true }).click();
        await browser.getByLabel(en('task:form.dueDate'), { exact: true }).fill(DUE_DATE);
        const saved = await apiResponseTo(browser, 'PATCH', `/api/v1/tasks/${id}`, () =>
          browser.getByRole('button', { name: en('common:actions.save'), exact: true }).click(),
        );
        expect(saved.status()).toBe(200);
        await expect(browser.getByRole('alert').filter({ hasText: en('task:detail.saved') })).toBeVisible();
        await expect(browser.getByRole('combobox', { name: en('task:form.priority'), exact: true })).toHaveValue('High');
        await expect(browser.getByRole('combobox', { name: en('task:form.status'), exact: true })).toHaveValue(
          statusNameIn('en', todo),
        );
        // The codes are the same whatever the language (AC-324).
        expect(await getTask(meApi, id)).toMatchObject({
          assigneeId: me.id,
          priority: 'HIGH',
          dueDate: DUE_DATE,
          status: { id: todo?.id },
        });
        return id;
      });

      await test.step('the server refuses a start after the due date: its English message, no raw code (AC-328)', async () => {
        // The form checks the order itself, so the request is changed on the way — a client that skips the check.
        const taskPath = `/api/v1/tasks/${taskId}`;
        watch.allowApiError('PATCH', new RegExp(`^${taskPath}$`), 422);
        await browser.route(`**${taskPath}`, async (route) => {
          if (route.request().method() !== 'PATCH') {
            return route.fallback();
          }
          const body = route.request().postDataJSON() as Record<string, unknown>;
          return route.continue({ postData: JSON.stringify({ ...body, startDate: addDays(DUE_DATE, 2) }) });
        });
        const { version } = await getTask(meApi, taskId);
        await browser.getByLabel(en('task:form.startDate'), { exact: true }).fill(addDays(DUE_DATE, -1));
        const refused = await apiResponseTo(browser, 'PATCH', taskPath, () =>
          browser.getByRole('button', { name: en('common:actions.save'), exact: true }).click(),
        );
        await browser.unroute(`**${taskPath}`);
        expect(refused.status()).toBe(422);
        expect(((await refused.json()) as { code: string }).code).toBe('INVALID_SCHEDULE');
        await expect(browser.getByText(containing(en('apiErrors:code.INVALID_SCHEDULE'))).first()).toBeVisible();
        await expect(browser.getByRole('main')).not.toContainText('INVALID_SCHEDULE');
        await checkScreen(browser, 'task with a server error (en)');
        await expectNoHangul(browser, 'task with a server error (en)');
        const after = await getTask(meApi, taskId);
        expect([after.version, after.startDate], 'nothing was saved').toEqual([version, null]);
      });

      await test.step('the board: English status names; moving the card is announced in English', async () => {
        await browser.goto(`/projects/${projectId}`);
        await browser
          .getByRole('navigation', { name: en('project:detail.views') })
          .getByRole('link', { name: en('project:detail.viewBoard'), exact: true })
          .click();
        await expect(browser.getByRole('heading', { level: 1, name: en('pages:projectBoard.title') })).toBeVisible();
        const board = browser.getByRole('region', { name: en('task:board.columns') });
        await expect(board.getByRole('heading', { level: 2 })).toHaveText(statuses.map((s) => statusNameIn('en', s)));
        await checkScreen(browser, 'board (en)');
        await expectNoHangul(browser, 'board (en)');
        await board.getByRole('button', { name: en('task:board.statusMenuFor', { title }) }).click();
        const menu = browser.getByRole('menu');
        await expect(menu.getByRole('menuitemradio')).toHaveText(statuses.map((s) => statusNameIn('en', s)));
        const moved = await apiResponseTo(browser, 'PATCH', `/api/v1/tasks/${taskId}/status`, () =>
          menu.getByRole('menuitemradio', { name: statusNameIn('en', doing), exact: true }).click(),
        );
        expect(moved.status()).toBe(200);
        await expect(browser.getByRole('status').filter({ hasText: /\S/ })).toHaveText(
          en('task:board.moved.either', { status: statusNameIn('en', doing) }),
        );
        await expect(
          board.getByRole('region', { name: statusNameIn('en', doing), exact: true }).getByRole('link', { name: title }),
        ).toBeVisible();
        expect((await getTask(meApi, taskId)).status.id).toBe(doing?.id);
      });

      await test.step('a comment, labelled with its time in English', async () => {
        await browser.goto(`/tasks/${taskId}`);
        await expect(browser.getByRole('heading', { level: 1, name: title })).toBeVisible();
        const comments = browser.getByRole('region', { name: en('comment:sectionTitle'), exact: true });
        await comments.getByRole('textbox', { name: en('comment:form.newLabel'), exact: true }).fill('Ready for review.');
        const posted = await apiResponseTo(browser, 'POST', `/api/v1/tasks/${taskId}/comments`, () =>
          comments.getByRole('button', { name: en('comment:form.submit'), exact: true }).click(),
        );
        expect(posted.status()).toBe(201);
        const comment = (await posted.json()) as { createdAt: string };
        await expect(browser.getByRole('alert').filter({ hasText: en('comment:created') })).toBeVisible();
        const time = await shownDateTime(browser, comment.createdAt, timeZone, 'en');
        await expect(
          comments.getByRole('article', { name: en('comment:item.label', { author: account.displayName, time }), exact: true }),
        ).toContainText('Ready for review.');
        await checkScreen(browser, 'task with a comment (en)');
        await expectNoHangul(browser, 'task with a comment (en)');
      });

      await test.step('the dashboard: English, with dates in the en-US format', async () => {
        const { today } = await dashboardOverview(meApi);
        await browser
          .getByRole('navigation', { name: en('nav:label') })
          .getByRole('link', { name: en('nav:items.dashboard'), exact: true })
          .click();
        await expect(browser.getByRole('heading', { level: 1, name: en('pages:dashboard.title') })).toBeVisible();
        await expect(browser.getByText(en('dashboard:today', { date: await shownDate(browser, today, 'en') }))).toBeVisible();
        // My one task, now in progress, counted under English terms.
        const summary = browser.getByRole('region', { name: en('dashboard:summary.title'), exact: true });
        const fields = ['total', 'notStarted', 'inProgress', 'done', 'cancelled', 'overdue', 'dueSoon'] as const;
        await expect(summary.getByRole('term')).toHaveText(fields.map((field) => en(`project:counts.${field}`)));
        await expect(summary.getByRole('definition')).toHaveText(['1', '0', '1', '0', '0', '0', '0']);
        await checkScreen(browser, 'dashboard (en)');
        await expectNoHangul(browser, 'dashboard (en)');

        await summary.getByRole('link', { name: en('dashboard:summary.openMyTasks'), exact: true }).click();
        await expect(browser.getByRole('heading', { level: 1, name: en('pages:myTasks.title') })).toBeVisible();
        const myTasks = browser.getByRole('table', { name: en('dashboard:myTasks.tableCaption'), exact: true });
        const row = myTasks.getByRole('row').filter({ has: browser.getByRole('rowheader', { name: title, exact: true }) });
        // "Jun 15, 2099" — the en-US medium date (AC-325's format), and the status by its English name.
        expect(await shownDate(browser, DUE_DATE, 'en')).toBe('Jun 15, 2099');
        await expect(row.getByRole('cell').last()).toContainText('Jun 15, 2099');
        await expect(row).toContainText(statusNameIn('en', doing));
        await checkScreen(browser, 'my tasks (en)');
        await expectNoHangul(browser, 'my tasks (en)');
      });

      await test.step('back to Korean in the settings: at once, saved to the account', async () => {
        await browser.goto('/settings');
        await expect(browser.getByRole('heading', { level: 1, name: en('pages:settings.title') })).toBeVisible();
        await markWindow(browser);
        const saved = await apiResponseTo(browser, 'PATCH', '/api/v1/auth/me', async () => {
          await browser.getByRole('combobox', { name: en('settings:language.label') }).selectOption('ko');
        });
        expect(saved.status()).toBe(200);
        await expect(browser.getByRole('heading', { level: 1, name: ko('pages:settings.title') })).toBeVisible();
        await expect(browser.locator('html')).toHaveAttribute('lang', 'ko');
        await expect(browser.getByRole('combobox', { name: ko('settings:language.label') })).toHaveValue('ko');
        expect(await stillSamePage(browser), 'switched without a reload').toBe(true);
        expect((await currentUser(meApi)).locale).toBe('ko');
        await checkScreen(browser, 'settings (back in Korean)');
      });
    },
  );
});
