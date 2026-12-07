/**
 * E2E-08 간트에서 일정 변경 (testing-strategy §5.4) — AC-102 (FR-101~107, FR-348, ADR-007 §3.6, D-022, D-067, D-070).
 * Korean and English (every flow runs in both since P8-T13), each run twice: in the project's browser time zone
 * (Asia/Seoul, America/New_York) and in America/Los_Angeles.
 *
 * A project has three scheduled tasks — one waits for another (finish-to-start) — and one without dates. The dates are
 * counted from the server's `today` (the timeline's, in the account's zone — never the browser clock) and lie well away
 * from today and the due-soon edge (§3.4), so no flag depends on the hour of the run. On the chart: a bar's dates
 * change from the keyboard (K-4: Tab to the chart → ↓ → Enter → date dialog → Tab … Save), a bar is moved and another
 * one's end is dragged (D-067: pointer events, moved in steps), a start after the due date is refused before anything
 * is sent (the dialog checks the same rule the server answers with 422 `INVALID_SCHEDULE` — asserted with the API
 * helper) and the bar stays, a move against the dependency is saved and warned about with icon and text (D-022 —
 * `DEPENDENCY_SCHEDULE_CONFLICT`), and a drag with an outdated version comes back (409, FR-348). The task without dates
 * is in the "no dates" list. After every change the API has the dates the screen shows — the same in Los Angeles: a
 * date-only value is never shifted by a time zone (ADR-007 §3.6).
 */
import type { Page, TestInfo } from '@playwright/test';

import {
  addDependency,
  apiPatch,
  apiWriteProblem,
  createProject,
  createTask,
  createTeamWorkspace,
  getTask,
  getTimeline,
  newAccount,
  register,
  type Task,
  taskDependencies,
  type Timeline,
} from './support/api';
import { checkScreen, expect, type PageWatch, test, type Translate } from './support/fixtures';
import type { Language } from './support/i18n';
import {
  apiResponseTo,
  containing,
  dragWithMouse,
  escapeRegExp,
  requestsDuring,
  settled,
  shownDate,
  startingWith,
  statusNameIn,
  tabToSettled,
} from './support/ui';

/** The account's zone: not Los Angeles, so in that run the browser's today and the server's differ most hours. */
const ACCOUNT_TIME_ZONE = 'Asia/Seoul';
/** Pixels per day at the default (day) scale (src/features/timeline/layout.ts `DAY_WIDTH`). */
const DAY_WIDTH = 28;

/** `YYYY-MM-DD` plus whole days, on the UTC calendar (no local time involved). */
function addDays(isoDate: string, days: number): string {
  const [year = 0, month = 1, day = 1] = isoDate.split('-').map(Number);
  return new Date(Date.UTC(year, month - 1, day + days)).toISOString().slice(0, 10);
}

function daysBetween(from: string, to: string): number {
  return Math.round((Date.parse(`${to}T00:00:00Z`) - Date.parse(`${from}T00:00:00Z`)) / 86_400_000);
}

interface Dates {
  startDate: string;
  dueDate: string;
}

/** The whole flow; `timeZoneOfBrowser` only names the screens it checks. */
async function ganttFlow(
  { page, t, lang, watch }: { page: Page; t: Translate; lang: Language; watch: PageWatch },
  testInfo: TestInfo,
  timeZoneOfBrowser: string,
): Promise<void> {
  const manager = newAccount('08', testInfo, '관리자');
  await register(page.request, manager, { locale: lang, timeZone: ACCOUNT_TIME_ZONE });
  const workspace = await createTeamWorkspace(page.request, `E2E-08 ${manager.suffix}`);
  const project = await createProject(page.request, { workspaceId: workspace.id, name: `간트 ${manager.suffix}` });
  // The server's today for this account, from the (still empty) timeline itself.
  const today = (await getTimeline(page.request, project.id)).today;
  const day = (n: number) => addDays(today, n);
  const titled = (title: string) => `${title} ${manager.suffix}`;

  // Rows go in WBS order (D-131 — top-level tasks in the order they were made): spec (today+6), api (+7), screens (+12);
  // the notice has no dates.
  const spec = await createTask(page.request, project.id, {
    title: titled('요구사항 정리'),
    startDate: day(6),
    dueDate: day(9),
  });
  const api = await createTask(page.request, project.id, { title: titled('API 연동'), startDate: day(7), dueDate: day(10) });
  const screens = await createTask(page.request, project.id, {
    title: titled('화면 설계'),
    startDate: day(12),
    dueDate: day(15),
  });
  const notice = await createTask(page.request, project.id, { title: titled('출시 공지') });
  // The screens wait for the spec (finish-to-start, D-022): screens.start ≥ spec.due, so no warning yet.
  const dependency = await addDependency(page.request, screens.id, spec.id);
  expect(dependency.scheduleConflict).toBe(false);
  const statusName = statusNameIn(lang, spec.status);

  const timelinePath = `/api/v1/projects/${project.id}/timeline`;
  const grid = page.getByRole('grid');
  const bar = (task: Pick<Task, 'title'>) => grid.getByRole('button', { name: startingWith(`${task.title}, `) });
  const dialogOf = (task: Pick<Task, 'title'>) =>
    page.getByRole('dialog', { name: t('timeline:dialog.title', { title: task.title }) });
  const saveToast = async (task: Pick<Task, 'title'>, dates: Dates) =>
    page.getByRole('alert').filter({
      hasText: t('timeline:result.saved', {
        title: task.title,
        range: t('timeline:range.both', {
          start: await shownDate(page, dates.startDate, lang),
          due: await shownDate(page, dates.dueDate, lang),
        }),
      }),
    });

  /** The bar's name and dates as the chart shows them — and the same dates as the API has them. */
  const expectBar = async (task: Task, dates: Dates) => {
    const shown = bar(task);
    const label = t('timeline:bar.range', {
      title: task.title,
      start: await shownDate(page, dates.startDate, lang),
      due: await shownDate(page, dates.dueDate, lang),
      count: daysBetween(dates.startDate, dates.dueDate) + 1,
      status: statusName,
    });
    await expect(shown, `bar of "${task.title}"`).toHaveAccessibleName(label);
    await expect(shown).toHaveAttribute('data-start', dates.startDate);
    await expect(shown).toHaveAttribute('data-due', dates.dueDate);
    const saved = await getTask(page.request, task.id);
    expect({ startDate: saved.startDate, dueDate: saved.dueDate }, `API dates of "${task.title}"`).toEqual(dates);
  };

  /** A bar's left edge and width in the chart's own coordinates (the grid scrolls with its content). */
  const geometry = async (task: Pick<Task, 'title'>) => {
    const [box, canvas] = await Promise.all([bar(task).boundingBox(), grid.boundingBox()]);
    if (!box || !canvas) {
      throw new Error(`bar of "${task.title}" is not laid out`);
    }
    return { left: Math.round(box.x - canvas.x), width: Math.round(box.width) };
  };

  /**
   * Drags a bar by whole days: `hover` scrolls the bar into view and checks that the point really reaches it (not the
   * sticky task column), then press → steps → release. `atEnd` takes the bar's end handle instead of its body.
   */
  const dragBar = async (task: Task, days: number, { atEnd = false } = {}) => {
    const target = bar(task);
    const box = await target.boundingBox();
    if (!box) {
      throw new Error(`bar of "${task.title}" is not laid out`);
    }
    const position = atEnd ? { x: box.width - 3, y: box.height / 2 } : { x: box.width / 2, y: box.height / 2 };
    await target.hover({ position });
    const placed = await target.boundingBox();
    if (!placed) {
      throw new Error(`bar of "${task.title}" left the screen`);
    }
    const from = { x: placed.x + position.x, y: placed.y + position.y };
    return apiResponseTo(page, 'PATCH', `/api/v1/tasks/${task.id}/schedule`, () =>
      dragWithMouse(page, from, { x: from.x + days * DAY_WIDTH, y: from.y }, { steps: 12 }),
    );
  };

  let dates = {
    spec: { startDate: day(6), dueDate: day(9) },
    api: { startDate: day(7), dueDate: day(10) },
    screens: { startDate: day(12), dueDate: day(15) },
  };

  await test.step('the chart: server today, three bars, the task without dates beside it', async () => {
    await page.goto(`/projects/${project.id}`);
    const loaded = page.waitForResponse(
      (response) => response.request().method() === 'GET' && new URL(response.url()).pathname === timelinePath,
    );
    await page
      .getByRole('navigation', { name: t('project:detail.views') })
      .getByRole('link', { name: t('project:detail.viewTimeline'), exact: true })
      .click();
    const shown = (await (await loaded).json()) as Timeline;
    await expect(page).toHaveURL(`/projects/${project.id}/timeline`);
    await expect(page.getByRole('heading', { level: 1, name: t('pages:projectTimeline.title') })).toBeVisible();
    // "Today" is the server's, in the account's zone — in the Los Angeles run too (D-007, D-067).
    expect(shown.today).toBe(today);
    await expect(page.getByText(t('timeline:toolbar.today', { date: await shownDate(page, today, lang) }))).toBeVisible();
    await expect(page.getByText(t('timeline:toolbar.counts', { scheduled: 3, unscheduled: 1 }))).toBeVisible();
    await expect(grid).toHaveAccessibleName(t('timeline:grid.label', { count: 3 }));
    await expectBar(spec, dates.spec);
    await expectBar(api, dates.api);
    await expectBar(screens, dates.screens);
    await expect(page.getByText(t('timeline:toolbar.warnings', { count: 1 }))).toHaveCount(0);
    await checkScreen(page, `gantt chart (${timeZoneOfBrowser})`);
  });

  await test.step('the keyboard way (K-4): Tab to the chart → ↓ → Enter → dates → Tab … Save', async () => {
    await page.getByRole('button', { name: t('timeline:toolbar.goToday'), exact: true }).focus();
    await page.keyboard.press('Tab');
    // The chart is one tab stop: the first row's bar.
    await expect(bar(spec)).toBeFocused();
    await page.keyboard.press('ArrowDown');
    await expect(bar(api)).toBeFocused();
    await page.keyboard.press('Enter');
    const dialog = dialogOf(api);
    await expect(dialog).toBeVisible();
    const start = dialog.getByLabel(t('timeline:dialog.startDate'), { exact: true });
    const due = dialog.getByLabel(t('timeline:dialog.dueDate'), { exact: true });
    await expect(start).toBeFocused();
    await expect(start).toHaveValue(dates.api.startDate);
    await expect(due).toHaveValue(dates.api.dueDate);
    // The range the API accepts (D-063).
    await expect(start).toHaveAttribute('min', '1000-01-01');
    await expect(due).toHaveAttribute('max', '9999-12-31');
    await checkScreen(page, `gantt schedule dialog (${timeZoneOfBrowser})`);
    const next = { startDate: day(9), dueDate: day(13) };
    // `fill` puts a whole date into the native input (what typing the three segments does); Tab goes on from there.
    await start.fill(next.startDate);
    // DEF-20261116-01: both walks Tab out of a native date input, which Mantine's focus trap re-checks in a 0 ms timer
    // (a late re-check can move the focus after it was read) — read the focus only once the page settled.
    await tabToSettled(page, due, 12);
    await due.fill(next.dueDate);
    const save = dialog.getByRole('button', { name: t('common:actions.save'), exact: true });
    await tabToSettled(page, save, 12);
    await settled(page);
    await expect(save, 'the focus trap left the focus on "Save"').toBeFocused();
    await expect(start, 'the new start date is still there').toHaveValue(next.startDate);
    await expect(due, 'the new due date is still there').toHaveValue(next.dueDate);
    const saved = await apiResponseTo(page, 'PATCH', `/api/v1/tasks/${api.id}/schedule`, () =>
      page.keyboard.press('Enter'),
    );
    expect(saved.status()).toBe(200);
    await expect(dialog).toBeHidden();
    await expect(await saveToast(api, next)).toBeVisible();
    dates = { ...dates, api: next };
    await expectBar(api, dates.api);
    // The focus is back on the same task's bar (it may have moved to another row).
    await expect(bar(api)).toBeFocused();
  });

  await test.step('move a bar by two days with the mouse', async () => {
    const before = await geometry(spec);
    const moved = await dragBar(spec, 2);
    expect(moved.status()).toBe(200);
    dates = { ...dates, spec: { startDate: day(8), dueDate: day(11) } };
    await expect(await saveToast(spec, dates.spec)).toBeVisible();
    await expectBar(spec, dates.spec);
    expect(await geometry(spec), 'two days further right, as long as before').toEqual({
      left: before.left + 2 * DAY_WIDTH,
      width: before.width,
    });
  });

  await test.step("drag a bar's end: two days longer", async () => {
    const before = await geometry(screens);
    const resized = await dragBar(screens, 2, { atEnd: true });
    expect(resized.status()).toBe(200);
    dates = { ...dates, screens: { startDate: day(12), dueDate: day(17) } };
    await expect(await saveToast(screens, dates.screens)).toBeVisible();
    await expectBar(screens, dates.screens);
    expect(await geometry(screens), 'same start, two days longer').toEqual({
      left: before.left,
      width: before.width + 2 * DAY_WIDTH,
    });
  });

  await test.step('a start after the due date is refused before sending, and the bar stays where it is', async () => {
    const before = await geometry(spec);
    await bar(spec).focus();
    await page.keyboard.press('Enter');
    const dialog = dialogOf(spec);
    await expect(dialog).toBeVisible();
    const start = dialog.getByLabel(t('timeline:dialog.startDate'), { exact: true });
    const due = dialog.getByLabel(t('timeline:dialog.dueDate'), { exact: true });
    const late = addDays(dates.spec.dueDate, 3);
    await start.fill(late);
    const sent = await requestsDuring(
      page,
      'PATCH',
      `/api/v1/tasks/${spec.id}/schedule`,
      () => dialog.getByRole('button', { name: t('common:actions.save'), exact: true }).click(),
      () => expect(due).toHaveAttribute('aria-invalid', 'true'),
    );
    expect(sent, 'nothing is sent: the dialog checks the order of the dates first').toEqual([]);
    await expect(due).toHaveAccessibleDescription(containing(t('validation:scheduleOrder')));
    await expect(dialog, 'the dialog stays open with the dates as typed').toBeVisible();
    await expect(start).toHaveValue(late);
    await checkScreen(page, `gantt schedule dialog with a start after the due date (${timeZoneOfBrowser})`);

    // The server refuses the same dates on its own (a client that skips the check): 422, nothing saved.
    const { version } = await getTask(page.request, spec.id);
    const problem = await apiWriteProblem(
      page.request,
      'PATCH',
      `/tasks/${spec.id}/schedule`,
      { version, startDate: late, dueDate: dates.spec.dueDate },
      422,
    );
    expect(problem.code).toBe('INVALID_SCHEDULE');

    await dialog.getByRole('button', { name: t('common:actions.cancel'), exact: true }).click();
    await expect(dialog).toBeHidden();
    await expect(bar(spec)).toBeFocused();
    await expectBar(spec, dates.spec);
    expect(await geometry(spec), 'the bar did not move').toEqual(before);
    expect((await getTask(page.request, spec.id)).version, 'nothing was saved').toBe(version);
  });

  await test.step('a move against the dependency is saved, and the waiting task is warned with icon and text', async () => {
    // The spec now ends after the screens start: allowed, and warned about (D-022).
    const moved = await dragBar(spec, 3);
    expect(moved.status()).toBe(200);
    dates = { ...dates, spec: { startDate: day(11), dueDate: day(14) } };
    await expect(await saveToast(spec, dates.spec)).toBeVisible();
    await expectBar(spec, dates.spec);

    // Beside the waiting task's bar: an icon and the visible text, then the detail for screen readers.
    const warning = grid.getByText(startingWith(t('timeline:warning.badge')));
    await expect(warning).toHaveCount(1);
    await expect(warning).toBeVisible();
    await expect(warning.locator('svg'), 'an icon goes with the text').toHaveCount(1);
    // "일정 충돌: 선행 업무 '…'의 마감일(…)보다 먼저 시작합니다." — the hidden detail is an element of its own, so
    // Chromium puts a space before its colon; the words are compared exactly.
    const detail = t('timeline:warning.detail', {
      predecessor: spec.title,
      due: await shownDate(page, dates.spec.dueDate, lang),
    });
    await expect(bar(screens)).toHaveAccessibleDescription(
      new RegExp(`^${escapeRegExp(t('timeline:warning.badge'))}\\s?: ${escapeRegExp(detail)}$`),
    );
    await expect(bar(spec)).not.toHaveAttribute('aria-describedby');
    await expect(page.getByText(t('timeline:toolbar.warnings', { count: 1 }))).toBeVisible();
    await checkScreen(page, `gantt chart with a schedule warning (${timeZoneOfBrowser})`);

    const timeline = await getTimeline(page.request, project.id);
    expect(timeline.warnings).toEqual([
      {
        type: 'DEPENDENCY_SCHEDULE_CONFLICT',
        dependencyId: dependency.id,
        predecessorTaskId: spec.id,
        successorTaskId: screens.id,
      },
    ]);
    const [edge] = (await taskDependencies(page.request, screens.id)).predecessors;
    expect([edge?.id, edge?.scheduleConflict]).toEqual([dependency.id, true]);
  });

  await test.step('a drag with an outdated version comes back to where it was (409, FR-348)', async () => {
    // Someone else changes the task meanwhile (not its dates): the chart's version of it is now old.
    const current = await getTask(page.request, api.id);
    await apiPatch(page.request, `/tasks/${api.id}`, { version: current.version, priority: 'HIGH' });
    watch.allowApiError('PATCH', new RegExp(`^/api/v1/tasks/${api.id}/schedule$`), 409);
    const before = await geometry(api);
    const refused = await dragBar(api, 2);
    expect(refused.status()).toBe(409);
    const reason = [
      t('apiErrors:code.VERSION_CONFLICT'),
      t('timeline:result.reverted', { title: api.title }),
      t('timeline:result.reloaded'),
    ].join(' ');
    await expect(page.getByRole('alert').filter({ hasText: reason })).toBeVisible();
    await expectBar(api, dates.api);
    expect(await geometry(api), 'back where it was').toEqual(before);
  });

  await test.step('the task without dates is in the "no dates" list, not on the chart', async () => {
    const list = page.getByRole('region', { name: t('timeline:unscheduled.title', { count: 1 }) });
    await expect(list.getByRole('link', { name: notice.title, exact: true })).toBeVisible();
    await expect(list.getByRole('button', { name: t('timeline:unscheduled.setScheduleFor', { title: notice.title }) })).toBeVisible();
    await expect(grid.getByRole('button', { name: startingWith(notice.title) })).toHaveCount(0);
    const timeline = await getTimeline(page.request, project.id);
    // WBS pre-order (D-131), not start dates: the drags above moved api before spec in time, but not in the tree.
    expect(timeline.tasks.map((task) => [task.title, task.startDate, task.dueDate])).toEqual([
      [spec.title, dates.spec.startDate, dates.spec.dueDate],
      [api.title, dates.api.startDate, dates.api.dueDate],
      [screens.title, dates.screens.startDate, dates.screens.dueDate],
      [notice.title, null, null],
    ]);
  });

  await test.step('after a reload the chart shows what the API has', async () => {
    await page.reload();
    await expect(grid).toHaveAccessibleName(t('timeline:grid.label', { count: 3 }));
    await expectBar(api, dates.api);
    await expectBar(spec, dates.spec);
    await expectBar(screens, dates.screens);
    await expect(grid.getByText(startingWith(t('timeline:warning.badge')))).toHaveCount(1);
    await expect(bar(screens)).toHaveAccessibleDescription(containing(spec.title));
  });

  await test.step('a summary (WBS-11): a bracket with its progress, never dragged, read-only, collapsible', async () => {
    // A summary's dates are its children's range (D-129): the server derives day 20 … day 24.
    const phase = await createTask(page.request, project.id, { title: titled('1단계') });
    const review = await createTask(page.request, project.id, {
      title: titled('설계 검토'),
      parentTaskId: phase.id,
      startDate: day(20),
      dueDate: day(22),
    });
    await createTask(page.request, project.id, {
      title: titled('검토 반영'),
      parentTaskId: phase.id,
      startDate: day(23),
      dueDate: day(24),
    });
    await page.reload();
    await expect(grid).toHaveAccessibleName(t('timeline:grid.label', { count: 6 }));
    const summary = bar(phase);
    const values = {
      title: phase.title,
      period: t('timeline:range.both', {
        start: await shownDate(page, day(20), lang),
        due: await shownDate(page, day(24), lang),
      }),
      // The bar's own text, said word for word in its name (WCAG 2.5.3 — axe label-content-name-mismatch).
      summary: t('timeline:summary.barText', { progress: t('timeline:summary.progress', { done: 0, total: 2 }) }),
      status: statusName,
    };
    await expect(summary).toHaveAccessibleName(
      t('timeline:bar.summaryWithChildren', { ...values, state: t('timeline:summary.expanded') }),
    );
    await expect(summary).toHaveAttribute('data-start', day(20));
    await expect(summary).toHaveAttribute('data-due', day(24));
    await expect(summary.locator('[data-handle]')).toHaveCount(0);
    // The title cell starts with the WBS code the server derives (D-130): the phase is the fifth top-level task.
    const codeOf = new Map((await getTimeline(page.request, project.id)).tasks.map((task) => [task.id, task.wbsCode]));
    expect([codeOf.get(phase.id), codeOf.get(review.id)]).toEqual(['5', '5.1']);
    await expect(grid.getByRole('row', { name: containing(`5.1 ${review.title}`) })).toHaveCount(1);
    const toggle = grid.getByRole('button', { name: t('timeline:tree.collapse', { title: phase.title }) });
    await expect(toggle).toHaveAttribute('aria-expanded', 'true');
    await checkScreen(page, `gantt chart with a summary (${timeZoneOfBrowser})`);

    // A drag sends nothing (the server would refuse it — 422 SCHEDULE_DERIVED) and, like a leaf bar's press, opens
    // nothing; a double click shows why, read-only, and the dialog stays open (its second click must not close it).
    const summaryDialog = page.getByRole('dialog', { name: t('timeline:summaryDialog.title', { title: phase.title }) });
    await summary.hover();
    const box = await summary.boundingBox();
    if (!box) {
      throw new Error('the summary bar is not laid out');
    }
    const from = { x: box.x + box.width / 2, y: box.y + box.height / 2 };
    const sent = await requestsDuring(
      page,
      'PATCH',
      `/api/v1/tasks/${phase.id}/schedule`,
      () => dragWithMouse(page, from, { x: from.x + 2 * DAY_WIDTH, y: from.y }, { steps: 12 }),
      async () => {
        await expect(summaryDialog).toBeHidden();
        await summary.dblclick();
        await expect(summaryDialog).toBeVisible();
      },
    );
    expect(sent, 'a summary bar is never dragged').toEqual([]);
    await expect(summaryDialog.getByText(t('timeline:summaryDialog.derived'))).toBeVisible();
    await expect(page.getByRole('dialog')).toHaveCount(1);
    await expect(summaryDialog.getByRole('textbox')).toHaveCount(0);
    await checkScreen(page, `gantt summary dialog (${timeZoneOfBrowser})`);
    await page.keyboard.press('Escape');
    await expect(summaryDialog).toBeHidden();
    await expect(summary).toBeFocused();
    await expect(summary).toHaveAttribute('data-start', day(20));

    // ← collapses (the list grid's keys — D-132): the children's rows leave the chart; → brings them back.
    await page.keyboard.press('ArrowLeft');
    await expect(grid.getByRole('button', { name: startingWith(`${review.title}, `) })).toHaveCount(0);
    await expect(grid.getByRole('button', { name: t('timeline:tree.expand', { title: phase.title }) })).toHaveAttribute(
      'aria-expanded',
      'false',
    );
    await expect(summary).toHaveAccessibleName(
      t('timeline:bar.summaryWithChildren', { ...values, state: t('timeline:summary.collapsed') }),
    );
    await expect(grid).toHaveAccessibleName(t('timeline:grid.label', { count: 6 }));
    await checkScreen(page, `gantt chart with a collapsed summary (${timeZoneOfBrowser})`);
    await page.keyboard.press('ArrowRight');
    await expect(bar(review)).toBeVisible();
    await page.keyboard.press('ArrowRight');
    await expect(bar(review)).toBeFocused();
  });
}

test.describe('E2E-08 gantt schedule', () => {
  test(
    'E2E-08 changes schedules on the gantt by keyboard and mouse; refused dates and moves come back; a broken dependency is warned',
    { tag: ['@E2E-08', '@AC-102'] },
    async ({ page, t, lang, watch }, testInfo) => {
      await ganttFlow({ page, t, lang, watch }, testInfo, testInfo.project.use.timezoneId ?? 'Asia/Seoul');
    },
  );
});

test.describe('E2E-08 gantt schedule in another time zone', () => {
  // The browser in Los Angeles, the account in Seoul: dates must not move by a day (ADR-007 §3.6).
  test.use({ timezoneId: 'America/Los_Angeles' });

  test(
    'E2E-08 shows and saves the same dates with the browser in America/Los_Angeles',
    { tag: ['@E2E-08', '@AC-102'] },
    async ({ page, t, lang, watch }, testInfo) => {
      await ganttFlow({ page, t, lang, watch }, testInfo, 'America/Los_Angeles');
    },
  );
});
