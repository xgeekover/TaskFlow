/**
 * E2E-07 칸반에서 상태 변경 (testing-strategy §5.4) — AC-064, AC-067 (FR-061~068, FR-348, D-015, D-064, D-067, D-068).
 * Korean and, tagged `@en`, English.
 *
 * A manager's project has one task in each of its four statuses and an archived one. On the board the columns are the
 * active statuses, named in the UI language; the archived task is not on it. A card is dragged with the mouse from
 * "in progress" to "done" (D-067: pointer events — pressed outside the card's link and button, moved in steps), another
 * is moved with the keyboard only through its "change status" menu (K-3: Tab → Enter → ↓ → Enter). Both moves survive a
 * reload, the task list shows the same statuses (one task model — D-064), and the API has `completedAt` for the task
 * that entered DONE. Then the transition rules are turned on: a forbidden status is marked "not allowed" in the menu and
 * on the column under a dragged card, yet the drop is sent (D-068 — the server decides): 422 `TRANSITION_NOT_ALLOWED`
 * comes back with its reason and the card returns to its column (FR-348); the API shows nothing changed.
 */
import type { Locator, Page } from '@playwright/test';

import {
  archiveTask,
  createProject,
  createTask,
  createTeamWorkspace,
  getBoard,
  getTask,
  newAccount,
  projectTasks,
  register,
  replaceTransitions,
  type Task,
  type WorkflowStatus,
  workflowStatuses,
} from './support/api';
import { checkScreen, expect, test, type Translate } from './support/fixtures';
import { apiResponseTo, dragWithMouse, middleOf, statusNameIn } from './support/ui';
import { directionalParticle } from '../src/lib/korean';

/** "'완료'로 이동했습니다" — the app picks 로/으로 by the last letter of the status name (src/lib/korean.ts). */
function movedMessage(t: Translate, status: string): string {
  return t(`task:board.moved.${directionalParticle(status)}`, { status });
}

test.describe('E2E-07 kanban status change', () => {
  test(
    'E2E-07 moves cards between status columns by dragging and by the keyboard; the list and the API agree; a forbidden transition comes back',
    { tag: ['@E2E-07', '@en', '@AC-064', '@AC-067'] },
    async ({ page, t, lang, watch }, testInfo) => {
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const manager = newAccount('07', testInfo, lang === 'ko' ? '관리자' : 'Manager');
      await register(page.request, manager, { locale: lang, timeZone });
      const workspace = await createTeamWorkspace(page.request, `E2E-07 ${manager.suffix}`);
      const project = await createProject(page.request, {
        workspaceId: workspace.id,
        name: `${lang === 'ko' ? '출시 보드' : 'Release board'} ${manager.suffix}`,
      });
      // The four default statuses, one per category (D-015), in board order.
      const statuses = await workflowStatuses(page.request, project.id);
      const statusOf = (category: WorkflowStatus['category']): WorkflowStatus => {
        const status = statuses.find((candidate) => candidate.category === category);
        if (!status) {
          throw new Error(`no ${category} status`);
        }
        return status;
      };
      const todo = statusOf('NOT_STARTED');
      const doing = statusOf('IN_PROGRESS');
      const done = statusOf('DONE');
      const cancelled = statusOf('CANCELLED');
      const name = (status: WorkflowStatus) => statusNameIn(lang, status);
      expect(statuses.map((status) => status.id), 'board order = the four default statuses').toEqual([
        todo.id,
        doing.id,
        done.id,
        cancelled.id,
      ]);

      const titled = (ko: string, en: string) => `${lang === 'ko' ? ko : en} ${manager.suffix}`;
      const seed = async (title: string, status: WorkflowStatus, priority: Task['priority']) =>
        createTask(page.request, project.id, { title, statusId: status.id, priority });
      // One task per status (each with a priority of its own, shown on its card) and an archived one.
      const plan = await seed(titled('기획 검토', 'Review the plan'), todo, 'MEDIUM');
      const build = await seed(titled('화면 구현', 'Build the screens'), doing, 'HIGH');
      const notes = await seed(titled('배포 노트', 'Release notes'), done, 'LOW');
      const dropped = await seed(titled('옛 설계안', 'Old design'), cancelled, 'NONE');
      const archived = await seed(titled('보관한 업무', 'Archived task'), todo, 'URGENT');
      await archiveTask(page.request, archived.id);
      expect(notes.completedAt, 'a task created in DONE is complete').not.toBeNull();
      const startedAt = Date.now();

      const boardPath = `/projects/${project.id}/board`;
      const board = page.getByRole('region', { name: t('task:board.columns') });
      const column = (status: WorkflowStatus) => board.getByRole('region', { name: name(status), exact: true });
      const card = (status: WorkflowStatus, title: string) =>
        column(status)
          .getByRole('listitem')
          .filter({ has: page.getByRole('link', { name: title, exact: true }) });
      const statusButton = (status: WorkflowStatus, title: string) =>
        card(status, title).getByRole('button', { name: t('task:board.statusMenuFor', { title }) });
      const count = (n: number) => t('task:board.count', { count: n, number: String(n) });
      const announcement = page.getByRole('status').filter({ hasText: /\S/ });

      /**
       * Where the board shows each card: column → titles in the column's order (contract `getBoard`: priority high to
       * low, then due date, creation, id — FR-065, no manual order).
       */
      const expectColumns = async (expected: [WorkflowStatus, string[]][]) => {
        for (const [status, titles] of expected) {
          const cards = column(status).getByRole('listitem');
          await expect(cards, `cards in "${name(status)}"`).toHaveCount(titles.length);
          if (titles.length > 0) {
            // A card has one link: its title.
            await expect(cards.getByRole('link'), `cards in "${name(status)}", in order`).toHaveText(titles);
          }
          await expect(column(status)).toContainText(count(titles.length));
          if (titles.length === 0) {
            await expect(column(status)).toContainText(t('task:board.emptyColumn'));
          }
        }
      };

      /** A card is dragged by a part that is neither its link nor its button (D-068): its priority text. */
      const grip = (status: WorkflowStatus, title: string, priority: Task['priority']): Locator =>
        card(status, title).getByText(t(`task:priority.${priority}`), { exact: true });

      const dragCard = async (
        target: Page,
        from: Locator,
        to: Locator,
        taskId: string,
        whileDragging?: () => Promise<void>,
      ) => {
        await from.scrollIntoViewIfNeeded();
        const start = await middleOf(from);
        const end = await middleOf(to);
        return apiResponseTo(target, 'PATCH', `/api/v1/tasks/${taskId}/status`, () =>
          dragWithMouse(target, start, end, { whileDragging }),
        );
      };

      await test.step('the board: a column per active status in the UI language, the archived task left out', async () => {
        await page.goto(`/projects/${project.id}`);
        await page
          .getByRole('navigation', { name: t('project:detail.views') })
          .getByRole('link', { name: t('project:detail.viewBoard'), exact: true })
          .click();
        await expect(page).toHaveURL(boardPath);
        await expect(page.getByRole('heading', { level: 1, name: t('pages:projectBoard.title') })).toBeVisible();
        await expect(board.getByRole('heading', { level: 2 })).toHaveText(statuses.map(name));
        await expectColumns([
          [todo, [plan.title]],
          [doing, [build.title]],
          [done, [notes.title]],
          [cancelled, [dropped.title]],
        ]);
        await expect(board.getByRole('link', { name: archived.title, exact: true })).toHaveCount(0);
        // A card says its assignee and priority in text, not by colour (FR-062).
        await expect(card(doing, build.title)).toContainText(t('task:unassigned'));
        await expect(grip(doing, build.title, 'HIGH')).toBeVisible();
        await checkScreen(page, 'kanban board');
      });

      await test.step('drag "in progress" → "done" with the mouse', async () => {
        const moved = await dragCard(page, grip(doing, build.title, 'HIGH'), column(done), build.id);
        expect(moved.status()).toBe(200);
        // (The app's fetch does not hand its request body to Playwright: the answer says what was saved.)
        const saved = (await moved.json()) as Task;
        expect([saved.status.id, saved.version]).toEqual([done.id, build.version + 1]);
        // "Done" now holds the high-priority card first.
        await expectColumns([
          [doing, []],
          [done, [build.title, notes.title]],
        ]);
        // The result is announced politely (AC-067), and the focus stays with the card without scrolling.
        await expect(announcement).toHaveText(movedMessage(t, name(done)));
        await expect(statusButton(done, build.title)).toBeFocused();
      });

      await test.step('the keyboard way: Tab to the card\'s "change status" → Enter → ↓ → Enter (K-3)', async () => {
        await card(todo, plan.title).getByRole('link', { name: plan.title, exact: true }).focus();
        await page.keyboard.press('Tab');
        await expect(statusButton(todo, plan.title)).toBeFocused();
        await page.keyboard.press('Enter');
        const menu = page.getByRole('menu');
        await expect(menu).toBeVisible();
        // It opens on the current status, checked; the next one is a ↓ away (AC-067).
        const current = menu.getByRole('menuitemradio', { name: name(todo), exact: true });
        await expect(current).toBeFocused();
        await expect(current).toHaveAttribute('aria-checked', 'true');
        await expect(menu.getByRole('menuitemradio')).toHaveText(statuses.map(name));
        await checkScreen(page, 'kanban board with a status menu open');
        await page.keyboard.press('ArrowDown');
        await expect(menu.getByRole('menuitemradio', { name: name(doing), exact: true })).toBeFocused();
        const moved = await apiResponseTo(page, 'PATCH', `/api/v1/tasks/${plan.id}/status`, () =>
          page.keyboard.press('Enter'),
        );
        expect(moved.status()).toBe(200);
        await expect(menu).toBeHidden();
        await expectColumns([
          [todo, []],
          [doing, [plan.title]],
        ]);
        await expect(announcement).toHaveText(movedMessage(t, name(doing)));
        // The moved card is a new element in its new column; the focus followed it there.
        await expect(statusButton(doing, plan.title)).toBeFocused();
      });

      const expected: [WorkflowStatus, string[]][] = [
        [todo, []],
        [doing, [plan.title]],
        [done, [build.title, notes.title]],
        [cancelled, [dropped.title]],
      ];

      await test.step('a reload shows both moves (they were saved)', async () => {
        await page.reload();
        await expect(board.getByRole('heading', { level: 2 })).toHaveText(statuses.map(name));
        await expectColumns(expected);
      });

      await test.step('the task list shows the same statuses — one task model (D-064)', async () => {
        await page
          .getByRole('navigation', { name: t('project:detail.views') })
          .getByRole('link', { name: t('project:detail.viewList'), exact: true })
          .click();
        await expect(page).toHaveURL(`/projects/${project.id}/list`);
        // The list opens as the WBS tree (D-132, WBS-09) — the same tasks, a row each.
        const table = page.getByRole('treegrid', { name: t('task:tree.caption') });
        const rows = table.getByRole('row').filter({ has: page.getByRole('rowheader') });
        await expect(rows).toHaveCount(4);
        for (const [status, titles] of expected) {
          for (const title of titles) {
            const row = rows.filter({ has: page.getByRole('link', { name: title, exact: true }) });
            await expect(row, `"${title}" in the list`).toContainText(name(status));
          }
        }
        await expect(table.getByRole('link', { name: archived.title, exact: true })).toHaveCount(0);
        await checkScreen(page, 'task list after board moves');
      });

      await test.step('the API agrees: statuses, completedAt on entering DONE, the archived task on no view', async () => {
        const moved = await getTask(page.request, build.id);
        expect(moved.status.id).toBe(done.id);
        expect(moved.completedAt, 'completedAt is set when the task enters DONE (D-015)').not.toBeNull();
        const completedAt = Date.parse(moved.completedAt ?? '');
        expect(completedAt).toBeGreaterThanOrEqual(startedAt - 5_000);
        expect(completedAt).toBeLessThanOrEqual(Date.now() + 5_000);
        const keyboard = await getTask(page.request, plan.id);
        expect([keyboard.status.id, keyboard.completedAt]).toEqual([doing.id, null]);
        expect((await getTask(page.request, notes.id)).completedAt, 'untouched').toBe(notes.completedAt);

        const api = await getBoard(page.request, project.id);
        expect(api.columns.map((c) => [c.status.id, c.taskCount, c.tasks.map((task) => task.title)])).toEqual(
          expected.map(([status, titles]) => [status.id, titles.length, titles]),
        );
        expect(api.truncated).toBe(false);
        const listed = await projectTasks(page.request, project.id);
        expect(listed.map((task) => task.id).sort()).toEqual([plan.id, build.id, notes.id, dropped.id].sort());
        expect((await getTask(page.request, archived.id)).archived).toBe(true);
      });

      await test.step('with the transition rules on, a forbidden status is marked, sent anyway, refused and undone', async () => {
        // Allowed: to do → in progress, in progress → done, done → in progress. So "done → to do" is forbidden.
        await replaceTransitions(page.request, project.id, true, [
          { fromStatusId: todo.id, toStatusId: doing.id },
          { fromStatusId: doing.id, toStatusId: done.id },
          { fromStatusId: done.id, toStatusId: doing.id },
        ]);
        const before = await getTask(page.request, build.id);
        await page.goto(boardPath);
        await expect(page.getByText(t('task:board.transitionsOn'))).toBeVisible();
        await expectColumns(expected);

        // The menu marks the forbidden statuses in text, and still offers them (D-068).
        await statusButton(done, build.title).click();
        const menu = page.getByRole('menu');
        await expect(menu.getByRole('menuitemradio')).toHaveText([
          new RegExp(name(todo)),
          name(doing),
          name(done),
          new RegExp(name(cancelled)),
        ]);
        await expect(
          menu.getByRole('menuitemradio', { name: t('task:board.notAllowedItem', { name: name(todo) }), exact: true }),
        ).toBeEnabled();
        await expect(
          menu.getByRole('menuitemradio', { name: t('task:board.notAllowedItem', { name: name(cancelled) }) }),
        ).toBeVisible();
        await expect(menu.getByRole('menuitemradio', { name: name(doing), exact: true })).toBeVisible();
        await page.keyboard.press('Escape');
        await expect(menu).toBeHidden();

        watch.allowApiError('PATCH', new RegExp(`^/api/v1/tasks/${build.id}/status$`), 422);
        const refused = await dragCard(page, grip(done, build.title, 'HIGH'), column(todo), build.id, async () => {
          // Over a column the rules forbid, the column says so in text (FR-068) — the drop is still sent.
          await expect(column(todo)).toContainText(t('task:board.notAllowed'));
          await expect(column(doing)).not.toContainText(t('task:board.notAllowed'));
        });
        expect(refused.status()).toBe(422);
        expect(((await refused.json()) as { code: string }).code).toBe('TRANSITION_NOT_ALLOWED');

        const alert = page.getByRole('alert').filter({ hasText: t('task:board.moveFailed', { title: build.title }) });
        await expect(alert).toContainText(t('apiErrors:code.TRANSITION_NOT_ALLOWED'));
        await expect(alert).toContainText(t('task:board.reverted'));
        // Back in its column, the focus with it (FR-348).
        await expectColumns(expected);
        await expect(statusButton(done, build.title)).toBeFocused();
        await checkScreen(page, 'kanban board after a refused move');

        const after = await getTask(page.request, build.id);
        expect([after.status.id, after.version, after.completedAt]).toEqual([done.id, before.version, before.completedAt]);

        await alert.getByRole('button', { name: t('task:board.dismiss') }).click();
        await expect(alert).toBeHidden();
      });
    },
  );
});
