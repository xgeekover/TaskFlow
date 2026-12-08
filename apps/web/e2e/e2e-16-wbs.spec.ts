/**
 * E2E-16 WBS (testing-strategy §5.3, §5.6 "E2E-16 WBS") — AC-391 (AC-380, AC-383, AC-386, AC-390; ADR-014, D-128~D-133).
 * Korean (dark) and English (light) — the two projects of playwright.config.ts (D-121).
 *
 * A manager's team project starts with two top-level tasks made by the API (setup, not the subject): the plan and the
 * release. In the list (tree mode) the row menu's "add subtask" — opened by keyboard (Shift+F10) — builds three levels:
 * the design under the plan and the sketch, with dates, under the design (`1`·`1.1`·`1.1.1`). Then only the keyboard:
 * Alt+Shift+← twice takes the sketch out to `1.2` and to the top level (`2` — the release becomes `3`), Alt+Shift+→ twice
 * puts it back to `1.2` and under the design (`1.1.1`). Every move waits for its 200, the reloaded tree and every view
 * (a move stays pending until then — K-9), keeps the focus and is announced; the codes are on screen and in
 * `getTaskTree`. On the gantt both summaries are brackets without handles, Enter shows one read-only; the sketch's
 * dates change in the schedule dialog (keyboard — K-4) and both summary bars move with it: their dates, names and boxes
 * follow, and the server derives the same range (D-129). On the board the top-level picker narrows the cards to the
 * plan's subtree and "leaf tasks only" to the sketch; the address keeps both, a reload shows the same. axe on the list
 * (tree, then a row under the mouse), the timeline (summary bars) and the board (filtered) — four checks.
 */
import type { Locator, Page, Request } from '@playwright/test';

import {
  createProject,
  createTask,
  createTeamWorkspace,
  getTaskTree,
  getTimeline,
  newAccount,
  register,
  type Task,
} from './support/api';
import { AA_NORMAL_TEXT, contrastRatio } from '../tests/support/contrast';
import { checkScreen, expect, test } from './support/fixtures';
import {
  addDays,
  apiResponseTo,
  containing,
  openOptions,
  settled,
  shownDate,
  startingWith,
  tabTo,
  tabToSettled,
} from './support/ui';

/** Pixels per day at the default (day) scale (src/features/timeline/layout.ts `DAY_WIDTH`). */
const DAY_WIDTH = 28;

/** The page's `getComputedStyle`, typed for the colours read here (the E2E sources compile without the DOM library). */
interface PageColours {
  getComputedStyle(element: unknown): { color: string; backgroundColor: string };
}

/** A computed colour of the element, as the browser writes it (`rgb(…)`, `rgba(…)`). */
function computedColour(locator: Locator, property: 'color' | 'backgroundColor'): Promise<string> {
  return locator.evaluate(
    (element, name) => (globalThis as unknown as PageColours).getComputedStyle(element)[name],
    property,
  );
}

/** A computed colour of the element as `#rrggbb` — an opaque `rgb(…)` only; anything else fails instead of guessing. */
async function colourOf(locator: Locator, property: 'color' | 'backgroundColor'): Promise<string> {
  const value = await computedColour(locator, property);
  const rgb = /^rgb\((\d{1,3}), (\d{1,3}), (\d{1,3})\)$/.exec(value);
  expect(rgb, `${property} ${value} is an opaque rgb() colour`).not.toBeNull();
  return `#${(rgb ?? []).slice(1, 4).map((channel) => Number(channel).toString(16).padStart(2, '0')).join('')}`;
}

/** How many of the page's `/api/` requests are in flight — a tree move is done only when every view has reloaded. */
function apiRequestsInFlight(page: Page): () => number {
  const inFlight = new Set<Request>();
  const isApi = (request: Request) => new URL(request.url()).pathname.startsWith('/api/');
  const finished = (request: Request) => {
    inFlight.delete(request);
  };
  page.on('request', (request) => {
    if (isApi(request)) {
      inFlight.add(request);
    }
  });
  page.on('requestfinished', finished);
  page.on('requestfailed', finished);
  return () => inFlight.size;
}

test.describe('E2E-16 WBS', () => {
  test(
    'E2E-16 builds a 3-level tree in the list and moves it by keyboard, a leaf moves its summary bars, the board narrows to a top-level task and its leaves',
    { tag: ['@E2E-16', '@AC-391', '@AC-380', '@AC-383', '@AC-386', '@AC-390'] },
    async ({ page, t, lang }, testInfo) => {
      test.slow(); // two subtask forms, four moves that each wait for every view, a schedule dialog and four axe checks
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const manager = newAccount('16', testInfo, lang === 'ko' ? '관리자' : 'Manager');
      await register(page.request, manager, { locale: lang, timeZone });
      const workspace = await createTeamWorkspace(page.request, `E2E-16 ${manager.suffix}`);
      const project = await createProject(page.request, { workspaceId: workspace.id, name: `WBS ${manager.suffix}` });
      // Dates count from the server's today for this account (D-081), read from the still empty timeline.
      const { today } = await getTimeline(page.request, project.id);
      const day = (n: number) => addDays(today, n);
      const titled = (ko: string, en: string) => `${lang === 'ko' ? ko : en} ${manager.suffix}`;
      const plan = await createTask(page.request, project.id, { title: titled('계획', 'Plan') });
      const release = await createTask(page.request, project.id, { title: titled('출시', 'Release') });
      const inFlight = apiRequestsInFlight(page);
      const treePath = `/api/v1/projects/${project.id}/task-tree`;
      const reloadedTree = () =>
        page.waitForResponse(
          (response) => response.request().method() === 'GET' && new URL(response.url()).pathname === treePath,
        );
      const quiet = async (what: string) => {
        await expect.poll(inFlight, { message: `${what}: every view reloaded` }).toBe(0);
        await settled(page);
      };

      const grid = page.getByRole('treegrid', { name: t('task:tree.caption') });
      const row = (task: Pick<Task, 'id'>) => grid.locator(`tr[data-task-id="${task.id}"]`);
      const code = (task: Pick<Task, 'id'>) => row(task).getByRole('gridcell').first();
      const announced = page.locator('.tf-tree-moves');
      const sketchDates = { startDate: day(10), dueDate: day(12) };

      /** Row menu (Shift+F10) → "add subtask" → the form → Create: the new row comes with the focus on it. */
      const addSubtask = async (parent: Task, title: string, dates?: { startDate: string; dueDate: string }) => {
        await expect(row(parent)).toBeFocused();
        await page.keyboard.press('Shift+F10');
        const menu = page.getByRole('menu');
        await expect(menu).toBeVisible();
        // The menu opens on its first available item (`data-autofocus`): the row menu turns Mantine's initial-focus
        // placeholder off (`withInitialFocusPlaceholder={false}` — with it, an empty element took the focus first).
        const add = menu.getByRole('menuitem', { name: t('task:tree.addChild'), exact: true });
        await expect(add, 'the row menu opens on "add subtask"').toBeFocused();
        await page.keyboard.press('Enter');
        const dialog = page.getByRole('dialog', { name: t('task:form.createSubtaskTitle') });
        await expect(dialog).toContainText(t('task:parentLabel', { title: parent.title }));
        const titleInput = dialog.getByRole('textbox', { name: t('task:form.title'), exact: true });
        await expect(titleInput).toBeFocused();
        if (dates) {
          await dialog.getByLabel(t('task:form.startDate'), { exact: true }).fill(dates.startDate);
          await dialog.getByLabel(t('task:form.dueDate'), { exact: true }).fill(dates.dueDate);
        }
        // The title last, so the focus is in it for Enter (the form's submit — no mouse in the list step).
        await titleInput.fill(title);
        const create = dialog.getByRole('button', { name: t('task:form.submit'), exact: true });
        // "Create" waits for the custom field definitions; Enter submits only through an enabled default button.
        await expect(create).toBeEnabled();
        await expect(titleInput).toBeFocused();
        const reloaded = reloadedTree();
        const created = await apiResponseTo(page, 'POST', `/api/v1/projects/${project.id}/tasks`, () =>
          page.keyboard.press('Enter'),
        );
        expect(created.status()).toBe(201);
        const task = (await created.json()) as Task;
        expect(task.parentTaskId).toBe(parent.id);
        await expect(dialog).toBeHidden();
        await reloaded;
        await quiet(`add "${title}"`);
        await expect(row(task), 'the new subtask has the focus').toBeFocused();
        return task;
      };

      const { design, sketch } = await test.step('the list: the row menu adds two levels under the plan', async () => {
        await page.goto(`/projects/${project.id}/list`);
        await expect(page.getByRole('heading', { level: 1, name: t('pages:projectTaskList.title') })).toBeVisible();
        await expect(code(plan)).toHaveText('1');
        await expect(code(release)).toHaveText('2');
        await tabTo(page, row(plan), 80);
        const design = await addSubtask(plan, titled('설계', 'Design'));
        await expect(code(design)).toHaveText('1.1');
        await expect(row(plan)).toHaveAttribute('aria-expanded', 'true');
        const sketch = await addSubtask(design, titled('스케치', 'Sketch'), sketchDates);
        await expect(code(sketch)).toHaveText('1.1.1');
        await expect(row(sketch)).toHaveAttribute('aria-level', '3');
        return { design, sketch };
      });

      await test.step('Alt+Shift+← and → outdent and indent the leaf: codes 1 · 1.1 · 1.1.1 on screen and in the API', async () => {
        const move = async (key: string, expected: string, announcement: string) => {
          const reloaded = reloadedTree();
          const moved = await apiResponseTo(page, 'POST', `/api/v1/tasks/${sketch.id}/move`, () =>
            page.keyboard.press(key),
          );
          expect(moved.status(), key).toBe(200);
          await expect(code(sketch), `${key}: the new WBS code`).toHaveText(expected);
          await expect(announced, `${key}: announced`).toContainText(announcement);
          await reloaded;
          await quiet(key);
          await expect(row(sketch), `${key}: the moved task keeps the focus`).toBeFocused();
        };
        const under = (parent: Task, at: string) =>
          t('task:tree.move.movedUnder', { title: sketch.title, parent: parent.title, code: at });
        await move('Alt+Shift+ArrowLeft', '1.2', under(plan, '1.2'));
        await expect(row(sketch)).toHaveAttribute('aria-level', '2');
        await move('Alt+Shift+ArrowLeft', '2', t('task:tree.move.movedTop', { title: sketch.title, code: '2' }));
        await expect(row(sketch)).toHaveAttribute('aria-level', '1');
        await expect(code(release), 'the release moved down').toHaveText('3');
        await move('Alt+Shift+ArrowRight', '1.2', under(plan, '1.2'));
        await move('Alt+Shift+ArrowRight', '1.1.1', under(design, '1.1.1'));

        const expected = [
          { task: plan, code: '1', level: '1' },
          { task: design, code: '1.1', level: '2' },
          { task: sketch, code: '1.1.1', level: '3' },
          { task: release, code: '2', level: '1' },
        ];
        for (const { task, code: wbs, level } of expected) {
          await expect(code(task), task.title).toHaveText(wbs);
          await expect(row(task), task.title).toHaveAttribute('aria-level', level);
        }
        await expect(grid.locator('tr[data-task-id]')).toHaveCount(4);
        const tree = await getTaskTree(page.request, project.id);
        expect(
          tree.nodes.map((node) => ({ id: node.id, code: node.wbsCode, parent: node.parentTaskId ?? null })),
          'the server agrees: pre-order, codes and parents',
        ).toEqual([
          { id: plan.id, code: '1', parent: null },
          { id: design.id, code: '1.1', parent: plan.id },
          { id: sketch.id, code: '1.1.1', parent: design.id },
          { id: release.id, code: '2', parent: null },
        ]);
        await checkScreen(page, 'list tree (WBS — three levels)');

        // WBS-13 F-b (WCAG 1.4.3): a row under the mouse (Mantine `highlightOnHover`) takes the app's table hover
        // colour (`--tf-table-hover`), and its title link stays above 4.5:1 in both schemes — Mantine's light gray.1
        // left it at 4.47. The list step above is keyboard-only; the mouse comes last. Computed colours, then axe.
        expect(await computedColour(row(plan), 'backgroundColor'), 'at rest the row is transparent').toBe(
          'rgba(0, 0, 0, 0)',
        );
        await row(plan).hover();
        await expect
          .poll(() => computedColour(row(plan), 'backgroundColor'), {
            message: 'the row under the mouse is highlighted',
          })
          .not.toBe('rgba(0, 0, 0, 0)');
        const hover = await colourOf(row(plan), 'backgroundColor');
        const titleLink = row(plan).getByRole('link', { name: plan.title, exact: true });
        const link = await colourOf(titleLink, 'color');
        expect(contrastRatio(link, hover), `title link ${link} on the hovered row ${hover}`).toBeGreaterThan(
          AA_NORMAL_TEXT,
        );
        expect(hover, 'the hover colour (light gray.0, dark dark.5)').toBe(lang === 'ko' ? '#3b3b3b' : '#f8f9fa');
        const body = await colourOf(page.locator('body'), 'backgroundColor');
        expect(hover, 'the hover still differs from the body').not.toBe(body);
        await checkScreen(page, 'list tree, a row under the mouse (WBS-13 F-b)');
      });

      await test.step("the gantt: the leaf's new dates move both summary bars; the server derives the range", async () => {
        await page.goto(`/projects/${project.id}/timeline`);
        await expect(page.getByRole('heading', { level: 1, name: t('pages:projectTimeline.title') })).toBeVisible();
        const chart = page.getByRole('grid');
        // The plan, the design (summaries with the sketch's range) and the sketch; the release has no dates.
        await expect(chart).toHaveAccessibleName(t('timeline:grid.label', { count: 3 }));
        const bar = (task: Pick<Task, 'title'>) => chart.getByRole('button', { name: startingWith(`${task.title}, `) });
        const period = async (from: string, to: string) =>
          t('timeline:range.both', { start: await shownDate(page, from, lang), due: await shownDate(page, to, lang) });
        const expectBar = async (task: Task, from: string, to: string, summary: boolean) => {
          const shown = bar(task);
          await expect(shown, task.title).toHaveAttribute('data-start', from);
          await expect(shown, task.title).toHaveAttribute('data-due', to);
          await expect(shown, task.title).toHaveAccessibleName(containing(await period(from, to)));
          if (summary) {
            await expect(shown, `${task.title} is a summary`).toHaveAttribute('data-summary', 'true');
            await expect(shown.locator('[data-handle]'), `${task.title} has no handles`).toHaveCount(0);
          }
        };
        /** A bar's left edge and width in the chart's own coordinates. */
        const geometry = async (target: Locator) => {
          const [box, canvas] = await Promise.all([target.boundingBox(), chart.boundingBox()]);
          if (!box || !canvas) {
            throw new Error('the bar is not laid out');
          }
          return { left: Math.round(box.x - canvas.x), width: Math.round(box.width) };
        };
        await expectBar(plan, sketchDates.startDate, sketchDates.dueDate, true);
        await expectBar(design, sketchDates.startDate, sketchDates.dueDate, true);
        await expectBar(sketch, sketchDates.startDate, sketchDates.dueDate, false);
        const before = await geometry(bar(plan));

        // Tab to the chart (one tab stop — the first row's bar); Enter on a summary is read-only.
        await page.getByRole('button', { name: t('timeline:toolbar.goToday'), exact: true }).focus();
        await page.keyboard.press('Tab');
        await expect(bar(plan)).toBeFocused();
        await page.keyboard.press('Enter');
        const summaryDialog = page.getByRole('dialog', { name: t('timeline:summaryDialog.title', { title: plan.title }) });
        await expect(summaryDialog).toBeVisible();
        await expect(summaryDialog.getByText(t('timeline:summaryDialog.derived'))).toBeVisible();
        await expect(summaryDialog.getByRole('textbox')).toHaveCount(0);
        await page.keyboard.press('Escape');
        await expect(summaryDialog).toBeHidden();
        await expect(bar(plan)).toBeFocused();
        await page.keyboard.press('ArrowDown');
        await expect(bar(design)).toBeFocused();
        await page.keyboard.press('ArrowDown');
        await expect(bar(sketch)).toBeFocused();

        // The leaf's dates by keyboard (K-4): five days later, two days longer.
        await page.keyboard.press('Enter');
        const dialog = page.getByRole('dialog', { name: t('timeline:dialog.title', { title: sketch.title }) });
        await expect(dialog).toBeVisible();
        const start = dialog.getByLabel(t('timeline:dialog.startDate'), { exact: true });
        const due = dialog.getByLabel(t('timeline:dialog.dueDate'), { exact: true });
        await expect(start).toBeFocused();
        await expect(start).toHaveValue(sketchDates.startDate);
        const next = { startDate: day(15), dueDate: day(19) };
        await start.fill(next.startDate);
        // DEF-20261116-01: a Tab out of a native date input is re-checked by Mantine's focus trap in a 0 ms timer.
        await tabToSettled(page, due, 12);
        await due.fill(next.dueDate);
        const save = dialog.getByRole('button', { name: t('common:actions.save'), exact: true });
        await tabToSettled(page, save, 12);
        await settled(page);
        await expect(save, 'the focus trap left the focus on "Save"').toBeFocused();
        const saved = await apiResponseTo(page, 'PATCH', `/api/v1/tasks/${sketch.id}/schedule`, () =>
          page.keyboard.press('Enter'),
        );
        expect(saved.status()).toBe(200);
        await expect(dialog).toBeHidden();
        await quiet('schedule');

        await expectBar(sketch, next.startDate, next.dueDate, false);
        await expectBar(design, next.startDate, next.dueDate, true);
        await expectBar(plan, next.startDate, next.dueDate, true);
        const after = await geometry(bar(plan));
        expect(after, 'the summary bar moved five days right and grew by two').toEqual({
          left: before.left + 5 * DAY_WIDTH,
          width: before.width + 2 * DAY_WIDTH,
        });
        expect(await geometry(bar(design)), 'both summaries cover the leaf exactly').toEqual(after);
        expect(await geometry(bar(sketch)), 'both summaries cover the leaf exactly').toEqual(after);
        const derived = new Map(
          (await getTimeline(page.request, project.id)).tasks.map((task) => [
            task.id,
            { startDate: task.startDate, dueDate: task.dueDate },
          ]),
        );
        expect([derived.get(plan.id), derived.get(design.id)], 'the server-derived range (D-129)').toEqual([next, next]);
        await checkScreen(page, 'gantt with summary bars (WBS)');
      });

      await test.step('the board: the top-level task, then leaf tasks only — in the address and after a reload', async () => {
        const boardPath = `/api/v1/projects/${project.id}/board`;
        const boardWith = (rootTaskId: string | null, leafOnly: string | null) =>
          page.waitForResponse((response) => {
            const url = new URL(response.url());
            return (
              response.request().method() === 'GET' &&
              url.pathname === boardPath &&
              url.searchParams.get('rootTaskId') === rootTaskId &&
              url.searchParams.get('leafOnly') === leafOnly
            );
          });
        const loaded = boardWith(null, null);
        await page.goto(`/projects/${project.id}/board`);
        expect((await loaded).status()).toBe(200);
        const board = page.getByRole('region', { name: t('task:board.columns') });
        const cards = board.locator('li[data-task-id]');
        const card = (task: Pick<Task, 'id'>) => board.locator(`li[data-task-id="${task.id}"]`);
        const summaryBadge = (task: Pick<Task, 'id'>) => card(task).getByText(t('task:summary.badge'), { exact: true });
        await expect(cards).toHaveCount(4);
        for (const [task, wbs] of [
          [plan, '1'],
          [design, '1.1'],
          [sketch, '1.1.1'],
          [release, '2'],
        ] as const) {
          await expect(card(task)).toContainText(`${t('task:board.wbsCode')}: ${wbs}`);
        }
        await expect(summaryBadge(plan)).toBeVisible();
        await expect(summaryBadge(design)).toBeVisible();
        await expect(summaryBadge(sketch)).toHaveCount(0);

        const rootPicker = page.getByRole('combobox', { name: t('task:filters.root'), exact: true });
        const leafOnly = page.getByRole('checkbox', { name: t('task:filters.leafOnly'), exact: true });
        const address = () => new URL(page.url()).searchParams;
        const rooted = boardWith(plan.id, null);
        const options = await openOptions(page, rootPicker);
        await expect(options, 'the top-level tasks, by WBS code').toHaveText([`1 ${plan.title}`, `2 ${release.title}`]);
        await options.filter({ hasText: plan.title }).click();
        expect((await rooted).status()).toBe(200);
        await expect.poll(() => address().get('rootTaskId'), 'the address keeps the top-level task').toBe(plan.id);
        await expect(cards).toHaveCount(3);
        await expect(card(release)).toHaveCount(0);
        await checkScreen(page, 'board filtered by a top-level task (WBS)');

        const leaves = boardWith(plan.id, 'true');
        // A click, not `check()`: the box shows the address, which changes a render later than `check()` looks.
        await leafOnly.click();
        expect((await leaves).status()).toBe(200);
        await expect(leafOnly).toBeChecked();
        await expect.poll(() => address().get('leafOnly'), 'the address keeps "leaf tasks only"').toBe('true');
        expect(address().get('rootTaskId')).toBe(plan.id);
        await expect(cards).toHaveCount(1);
        await expect(card(sketch)).toBeVisible();

        const reloaded = boardWith(plan.id, 'true');
        await page.reload();
        expect((await reloaded).status()).toBe(200);
        await expect(cards).toHaveCount(1);
        await expect(card(sketch)).toContainText(`${t('task:board.wbsCode')}: 1.1.1`);
        await expect(leafOnly).toBeChecked();
        await expect(rootPicker, 'the chosen task keeps its name after a reload').toHaveValue(`1 ${plan.title}`);
      });
    },
  );
});
