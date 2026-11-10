/**
 * E2E-11 지연 업무 대시보드 확인 (testing-strategy §5.4) — AC-265 (E2E #11) with AC-266 ("mine only"), AC-264 (overdue
 * and due-soon as text + icon), AC-262 (done, cancelled and archived are never overdue) and AC-246 (the empty
 * dashboard); FR-241~244, FR-261~264, D-015, D-018, D-081, D-082. Korean and
 * English (every flow runs in both since P8-T13).
 *
 * Every date is the server's: the account's `today` is read once from `GET /dashboard/overview` and both the seed and
 * the expectations are made from it (the server clock is never touched — §3.2). If midnight passes in the account's
 * time zone while the test runs, the seeded dates no longer mean what the test expects: the test then fails saying so,
 * before it compares anything — it is not retried (D-045 G-01). Every expected number is worked out here from the seed
 * definition, then compared with both the screen and the API (the screen = the API = the seed).
 */
import type { APIRequestContext, Locator, Page, Response } from '@playwright/test';

import {
  accessibleProjects,
  addProjectMember,
  addWorkspaceMember,
  archiveProject,
  archiveTask,
  createProject,
  createTask,
  createTeamWorkspace,
  dashboardOverview,
  getTask,
  myTasks,
  newAccount,
  overdueTasks,
  type Project,
  projectDashboard,
  register,
  type Task,
  type TaskCounts,
  type TaskSummary,
  workflowStatuses,
  type WorkflowStatus,
  workspaceProjects,
} from './support/api';
import { checkScreen, expect, test, type Translate } from './support/fixtures';
import { addDays, escapeRegExp, shownDate, shownPercent, statusNameIn } from './support/ui';

/** The account's zone (the project's browser zone too): the server's "today" for U is the Seoul calendar day. */
const ACCOUNT_TIME_ZONE = 'Asia/Seoul';

type Category = WorkflowStatus['category'];
type Priority = Task['priority'];
type CountField = Exclude<keyof TaskCounts, 'progress'>;

/** The `TaskCounts` numbers in the order the tiles, the count list and the assignee table show them (D-015). */
const COUNT_FIELDS: readonly CountField[] = ['total', 'notStarted', 'inProgress', 'done', 'cancelled', 'overdue', 'dueSoon'];

/** One task of the seed: `due` in days from the server's today (`null` = no due date). */
interface SeedTask {
  title: string;
  assignee: 'me' | 'colleague';
  category: Category;
  due: number | null;
  priority: Priority;
  archived?: boolean;
}

const OPEN: readonly Category[] = ['NOT_STARTED', 'IN_PROGRESS'];

/** `Priority` from lowest to highest (D-016 — the contract's rank order). */
const PRIORITIES: readonly Priority[] = ['NONE', 'LOW', 'MEDIUM', 'HIGH', 'URGENT'];

/** The status a seed task is created in: the default status for "not started", else the category's status. */
function seededStatus(category: Category, statuses: readonly WorkflowStatus[]): WorkflowStatus {
  const status =
    category === 'NOT_STARTED'
      ? statuses.find((candidate) => candidate.isDefault)
      : statuses.find((candidate) => candidate.category === category);
  if (!status) {
    throw new Error(`no ${category} status`);
  }
  return status;
}

/**
 * The counts the server must report for these tasks, worked out from the seed definition alone (never from the API):
 * archived tasks left out (D-018), done and cancelled apart, progress = done ÷ (all − cancelled) or null (D-015, A-08),
 * overdue = open and due before today, due soon = open and due from today to today + dueSoonDays (D-026a).
 */
function countsOf(tasks: readonly SeedTask[], dueSoonDays: number): TaskCounts {
  const live = tasks.filter((task) => !task.archived);
  const inCategory = (category: Category) => live.filter((task) => task.category === category).length;
  const open = live.filter((task) => OPEN.includes(task.category) && task.due !== null);
  const done = inCategory('DONE');
  const cancelled = inCategory('CANCELLED');
  return {
    total: live.length,
    notStarted: inCategory('NOT_STARTED'),
    inProgress: inCategory('IN_PROGRESS'),
    done,
    cancelled,
    overdue: open.filter((task) => (task.due ?? 0) < 0).length,
    dueSoon: open.filter((task) => (task.due ?? -1) >= 0 && (task.due ?? 0) <= dueSoonDays).length,
    progress: live.length - cancelled === 0 ? null : done / (live.length - cancelled),
  };
}

/** The whole-number counts (the progress ratio is compared with `toBeCloseTo`). */
function withoutProgress(counts: TaskCounts): Record<CountField, number> {
  return Object.fromEntries(COUNT_FIELDS.map((field) => [field, counts[field]])) as Record<CountField, number>;
}

/**
 * The midnight guard: the server's today for the account (an overview answer — the API's or the one the page got) must
 * still be the day the seed was made from. Otherwise the test stops here with this message instead of failing somewhere
 * below on a shifted date — and it is not retried.
 */
function expectSeedDay(overview: unknown, seedToday: string, when: string): void {
  const today = (overview as { today?: unknown } | undefined)?.today;
  if (today !== seedToday) {
    throw new Error(
      `${when}: the server's today for this account is ${String(today)}, but the seed was made for ${seedToday} — ` +
        `midnight passed in ${ACCOUNT_TIME_ZONE} during the test, so the overdue / due-soon dates no longer mean what ` +
        'the test expects. Run it again (no automatic retry, on purpose).',
    );
  }
}

async function expectSameServerDay(request: APIRequestContext, seedToday: string, when: string): Promise<void> {
  expectSeedDay(await dashboardOverview(request), seedToday, when);
}

/** The rows of a table that hold data (they have a row header — the title). */
function dataRows(page: Page, table: Locator): Locator {
  return table.getByRole('row').filter({ has: page.getByRole('rowheader') });
}

/** The dashboard API requests a landing on `/` sends, by path and query, with their answers (D-082 — five, all 200). */
async function landOnDashboard(page: Page): Promise<Map<string, Response>> {
  const seen = new Map<string, Response>();
  const record = (response: Response) => {
    const url = new URL(response.url());
    if (url.pathname.startsWith('/api/v1/dashboard/') || url.pathname === '/api/v1/projects') {
      seen.set(`${url.pathname}?${new URLSearchParams([...url.searchParams].sort()).toString()}`, response);
    }
  };
  page.on('response', record);
  try {
    await page.goto('/');
    await expect.poll(() => seen.size, { message: 'the dashboard sends its five requests' }).toBeGreaterThanOrEqual(5);
  } finally {
    page.off('response', record);
  }
  return seen;
}

/** The texts nobody but O may ever see — checked in the whole document (hidden text and attributes too). */
async function expectNowhereOnScreen(page: Page, texts: readonly string[], where: string): Promise<void> {
  const html = await page.content();
  for (const text of texts) {
    expect(html.includes(text), `"${text}" must not be anywhere on ${where}`).toBe(false);
  }
}

test.describe('E2E-11 overdue dashboard', () => {
  test(
    'E2E-11 the dashboard counts only what I may see, lists overdue and due-soon tasks with labels, "mine only" and the project numbers match the API',
    { tag: ['@E2E-11', '@AC-265', '@AC-266', '@AC-264', '@AC-262', '@AC-246'] },
    async ({ page, newApi, t, lang }, testInfo) => {
      // Many screens and a seed of twenty tasks: more than the default minute on a loaded machine, still bounded.
      test.setTimeout(150_000);
      const options = { locale: lang, timeZone: ACCOUNT_TIME_ZONE } as const;
      // Display names sort U before C (the assignee table follows the database collation — D-083).
      const accountU = newAccount('11', testInfo, '가람');
      const accountC = newAccount('11', testInfo, '나래');
      const accountO = newAccount('11', testInfo, '다솜');
      const me = await register(page.request, accountU, options);
      const colleagueApi = await newApi();
      const colleague = await register(colleagueApi, accountC, options);
      const outsiderApi = await newApi();
      const outsider = await register(outsiderApi, accountO, options);
      const s = accountU.suffix;

      const { today, dueSoonDays } = await test.step('the server says what today is for me', async () => {
        const overview = await dashboardOverview(page.request);
        expect(overview.today, 'a calendar date').toMatch(/^\d{4}-\d{2}-\d{2}$/);
        // The seed puts a task on today + 1: it must be inside the window (D-026a — 3 by default).
        expect(overview.dueSoonDays).toBeGreaterThanOrEqual(1);
        expect(overview.workspaceId).toBeNull();
        return overview;
      });
      const day = (offset: number) => addDays(today, offset);

      const summary = page.getByRole('region', { name: t('dashboard:summary.title'), exact: true });
      const overdueRegion = page.getByRole('region', { name: t('dashboard:overdue.title'), exact: true });
      const overdueTable = overdueRegion.getByRole('table', { name: t('dashboard:overdue.tableCaption'), exact: true });
      const dueSoonRegion = page.getByRole('region', { name: t('dashboard:dueSoon.title'), exact: true });
      const dueSoonTable = dueSoonRegion.getByRole('table', { name: t('dashboard:dueSoon.tableCaption'), exact: true });
      const progressRegion = page.getByRole('region', { name: t('dashboard:projects.title'), exact: true });
      const mineOnly = overdueRegion.getByRole('switch', { name: t('dashboard:overdue.mineOnly'), exact: true });
      const [personalProject] = await workspaceProjects(page.request, me.personalWorkspaceId);
      const personalName = personalProject?.name ?? '';

      await test.step('a new account: nothing assigned, nothing overdue — the empty dashboard (AC-246)', async () => {
        const requests = await landOnDashboard(page);
        await expect(page.getByRole('heading', { level: 1, name: t('pages:dashboard.title') })).toBeVisible();
        await expect(page).toHaveTitle(`${t('pages:dashboard.title')} · TaskFlow`);
        // The five requests of the screen (D-082), every one answered 200 — no 4xx is allowed for this screen.
        expect([...requests.keys()].sort()).toEqual(
          [
            '/api/v1/dashboard/my-tasks?dueSoon=true&page=0&size=10',
            '/api/v1/dashboard/overdue?page=0&size=10',
            '/api/v1/dashboard/overview?',
            '/api/v1/projects?page=0&size=20',
            `/api/v1/projects?size=1&sort=createdAt%2Casc&workspaceId=${me.personalWorkspaceId}`,
          ].sort(),
        );
        for (const [request, response] of requests) {
          expect(response.status(), request).toBe(200);
        }
        expectSeedDay(await requests.get('/api/v1/dashboard/overview?')?.json(), today, 'the empty dashboard');
        await expect(page.getByText(t('dashboard:today', { date: await shownDate(page, today, lang) }))).toBeVisible();
        await expect(summary.getByRole('heading', { level: 3, name: t('dashboard:summary.emptyTitle') })).toBeVisible();
        await expect(summary.getByRole('term'), 'no count tiles without assigned tasks').toHaveCount(0);
        await expect(overdueRegion).toContainText(t('dashboard:overdue.empty'));
        await expect(overdueTable).toHaveCount(0);
        await expect(dueSoonRegion).toContainText(t('dashboard:dueSoon.empty'));
        // The quick add is the next step (requirements §7.3 SCR-04).
        await expect(
          page
            .getByRole('region', { name: t('project:personalTodo.title'), exact: true })
            .getByRole('textbox', { name: t('task:quickAdd.label') }),
        ).toBeVisible();
        // The sign-up's default project, with nothing to measure yet: "—" (A-08).
        const card = progressRegion.getByRole('listitem');
        await expect(card).toHaveCount(1);
        await expect(card.getByRole('link', { name: personalName, exact: true })).toBeVisible();
        await expect(card).toContainText(t('dashboard:projects.workspace', { name: t('workspace:personalName') }));
        await expect(card).toContainText(t('project:progress.none'));
        await expect(card.getByRole('progressbar')).toHaveCount(0);
        await checkScreen(page, 'dashboard (empty)');
      });

      // ── The seed (API) ──────────────────────────────────────────────────────────────────────────────────────────
      // P1 (my team project, C a member): my tasks of every category with distinct numbers (2 · 3 · 4 · 5), one of
      // mine overdue (today − 3) and one due soon (today + 1); late but done, cancelled or archived; C's overdue task
      // (today − 5). P2: my project, archived, with an overdue task of mine. P3: O's project in O's workspace — I am a
      // member of that workspace but not of the project, so I cannot read it (D-013).
      const seed: SeedTask[] = [
        { title: `보고서 제출 ${s}`, assignee: 'me', category: 'NOT_STARTED', due: -3, priority: 'HIGH' },
        { title: `자료 조사 ${s}`, assignee: 'me', category: 'NOT_STARTED', due: null, priority: 'MEDIUM' },
        { title: `발표 연습 ${s}`, assignee: 'me', category: 'IN_PROGRESS', due: 1, priority: 'URGENT' },
        { title: `디자인 검토 ${s}`, assignee: 'me', category: 'IN_PROGRESS', due: null, priority: 'LOW' },
        { title: `예산 정리 ${s}`, assignee: 'me', category: 'IN_PROGRESS', due: null, priority: 'NONE' },
        { title: `회의록 공유 ${s}`, assignee: 'me', category: 'DONE', due: -3, priority: 'NONE' },
        { title: `일정표 배포 ${s}`, assignee: 'me', category: 'DONE', due: null, priority: 'NONE' },
        { title: `견적 요청 ${s}`, assignee: 'me', category: 'DONE', due: null, priority: 'NONE' },
        { title: `장소 예약 ${s}`, assignee: 'me', category: 'DONE', due: null, priority: 'NONE' },
        { title: `현장 답사 ${s}`, assignee: 'me', category: 'CANCELLED', due: -3, priority: 'NONE' },
        { title: `홍보물 인쇄 ${s}`, assignee: 'me', category: 'CANCELLED', due: null, priority: 'NONE' },
        { title: `기념품 주문 ${s}`, assignee: 'me', category: 'CANCELLED', due: null, priority: 'NONE' },
        { title: `사전 설문 ${s}`, assignee: 'me', category: 'CANCELLED', due: null, priority: 'NONE' },
        { title: `외부 강사 섭외 ${s}`, assignee: 'me', category: 'CANCELLED', due: null, priority: 'NONE' },
        { title: `보관한 지연 업무 ${s}`, assignee: 'me', category: 'NOT_STARTED', due: -3, priority: 'NONE', archived: true },
        { title: `계약서 검토 ${s}`, assignee: 'colleague', category: 'NOT_STARTED', due: -5, priority: 'NONE' },
      ];
      const [mineOverdue, , mineDueSoon] = seed;
      const colleagueOverdue = seed.at(-1);
      const archivedLate = seed.find((task) => task.archived);
      const mine = seed.filter((task) => task.assignee === 'me');
      const expectedMine = countsOf(mine, dueSoonDays);
      const expectedProject = countsOf(seed, dueSoonDays);
      const secretProjectName = `기밀 프로젝트 ${accountO.suffix}`;
      const secretTaskTitle = `기밀 지연 업무 ${accountO.suffix}`;
      const archivedProjectName = `지난 행사 ${s}`;
      const archivedProjectTaskTitle = `지난 행사 정산 ${s}`;

      const seeded = await test.step('seed: my project, an archived project of mine, and O\'s project I cannot read', async () => {
        const workspace = await createTeamWorkspace(page.request, `E2E-11 ${s}`);
        await addWorkspaceMember(page.request, workspace.id, accountC.email);
        const project = await createProject(page.request, { workspaceId: workspace.id, name: `출시 준비 ${s}` });
        await addProjectMember(page.request, project.id, colleague.id, 'MEMBER');
        const statuses = await workflowStatuses(page.request, project.id);
        expect(seededStatus('NOT_STARTED', statuses).category).toBe('NOT_STARTED');
        const ids = new Map<SeedTask, string>();
        // One by one, so the creation order (and the ids, UUIDv7) are the seed's order.
        for (const task of seed) {
          const created = await createTask(page.request, project.id, {
            title: task.title,
            statusId: seededStatus(task.category, statuses).id,
            assigneeId: task.assignee === 'me' ? me.id : colleague.id,
            priority: task.priority,
            dueDate: task.due === null ? null : day(task.due),
          });
          ids.set(task, created.id);
          if (task.archived) {
            await archiveTask(page.request, created.id);
          }
        }

        const archived = await createProject(page.request, { workspaceId: workspace.id, name: archivedProjectName });
        await createTask(page.request, archived.id, { title: archivedProjectTaskTitle, assigneeId: me.id, dueDate: day(-3) });
        await archiveProject(page.request, archived.id);

        const outsiderWorkspace = await createTeamWorkspace(outsiderApi, `E2E-11 외부 ${accountO.suffix}`);
        await addWorkspaceMember(outsiderApi, outsiderWorkspace.id, accountU.email);
        const secret = await createProject(outsiderApi, { workspaceId: outsiderWorkspace.id, name: secretProjectName });
        await createTask(outsiderApi, secret.id, { title: secretTaskTitle, assigneeId: outsider.id, dueDate: day(-3) });
        // O sees the overdue task in O's own dashboard: the data exists, it is only not mine to see.
        expect((await overdueTasks(outsiderApi)).items.map((task) => task.title)).toEqual([secretTaskTitle]);
        return { workspace, project, statuses, ids, secret };
      });
      const idOf = (task: SeedTask | undefined) => (task ? (seeded.ids.get(task) ?? '') : '');
      const project: Project = seeded.project;
      const hidden = [secretProjectName, secretTaskTitle, archivedProjectName, archivedProjectTaskTitle];

      await test.step('the dashboard: my counts with done and cancelled apart, today from the server', async () => {
        await expectSameServerDay(page.request, today, 'before the dashboard');
        const overviewResponse = page.waitForResponse(
          (response) => new URL(response.url()).pathname === '/api/v1/dashboard/overview',
        );
        await page.goto('/');
        expectSeedDay(await (await overviewResponse).json(), today, 'the dashboard');
        await expect(page.getByText(t('dashboard:today', { date: await shownDate(page, today, lang) }))).toBeVisible();
        await expect(page.getByText(t('dashboard:todayHint'))).toBeVisible();
        // Each number exactly as the seed says (done 4 and cancelled 5 apart — D-015, AC-144); the archived task, the
        // archived project's and O's are not counted (FR-244).
        await expect(summary.getByRole('term')).toHaveText(COUNT_FIELDS.map((field) => t(`project:counts.${field}`)));
        await expect(summary.getByRole('definition')).toHaveText(
          COUNT_FIELDS.map((field) => String(expectedMine[field])),
        );
        // Overdue and due soon say so in words, with an icon each — never by colour alone (FR-262, NFR-084).
        for (const field of ['overdue', 'dueSoon'] as const) {
          const term = summary.getByRole('term').filter({ hasText: new RegExp(`^${escapeRegExp(t(`project:counts.${field}`))}$`) });
          await expect(term.locator('svg'), `an icon goes with "${t(`project:counts.${field}`)}"`).toHaveCount(1);
        }
        await expect(summary).toContainText(t('dashboard:summary.dueSoonHint', { count: dueSoonDays }));
        await expect(summary.getByRole('link', { name: t('dashboard:summary.openMyTasks'), exact: true })).toHaveAttribute(
          'href',
          '/my-tasks',
        );
      });

      const shownDue = async (offset: number) => shownDate(page, day(offset), lang);

      await test.step('overdue tasks: the longest overdue first, with project, assignee, due date and days (AC-265)', async () => {
        await expect(overdueTable.getByRole('columnheader')).toHaveText([
          t('task:list.columnTitle'),
          t('dashboard:columns.project'),
          t('task:list.columnAssignee'),
          t('task:list.columnDue'),
          t('dashboard:columns.overdueDays'),
        ]);
        await expect(overdueTable.getByRole('columnheader', { name: t('task:list.columnDue') })).toHaveAttribute(
          'aria-sort',
          'ascending',
        );
        const rows = dataRows(page, overdueTable);
        // C's task (5 days) before mine (3 days); not the done, cancelled or archived ones, nor O's (AC-262, AC-244).
        await expect(rows.getByRole('rowheader')).toHaveText([colleagueOverdue?.title ?? '', mineOverdue?.title ?? '']);
        const expectedRows = [
          { task: colleagueOverdue, assignee: accountC.displayName, due: -5 },
          { task: mineOverdue, assignee: accountU.displayName, due: -3 },
        ];
        for (const [index, expected] of expectedRows.entries()) {
          const cells = rows.nth(index).getByRole('cell');
          await expect(cells).toHaveCount(4);
          await expect(cells.nth(0).getByRole('link', { name: project.name, exact: true })).toHaveAttribute(
            'href',
            `/projects/${project.id}`,
          );
          await expect(cells.nth(1)).toHaveText(expected.assignee);
          await expect(cells.nth(2)).toContainText(await shownDue(expected.due));
          await expect(cells.nth(2)).toContainText(t('task:overdue'));
          await expect(cells.nth(2).locator('svg'), 'an icon goes with "overdue"').toHaveCount(1);
          // Days overdue = the server's today − the due date (D-082), not the browser's calendar.
          await expect(cells.nth(3)).toHaveText(t('dashboard:overdue.days', { count: -expected.due }));
          await expect(rows.nth(index).getByRole('rowheader').getByRole('link')).toHaveAttribute(
            'href',
            `/tasks/${idOf(expected.task)}`,
          );
        }
        await expect(overdueRegion.getByText(t('dashboard:overdue.total', { count: 2 }), { exact: true })).toBeVisible();
        await expect(mineOnly).not.toBeChecked();
      });

      await test.step('due soon: my task due tomorrow, with its status and the label', async () => {
        const rows = dataRows(page, dueSoonTable);
        await expect(rows.getByRole('rowheader')).toHaveText([mineDueSoon?.title ?? '']);
        const cells = rows.first().getByRole('cell');
        await expect(cells.nth(0)).toHaveText(project.name);
        const inProgress = seeded.statuses.find((status) => status.category === 'IN_PROGRESS');
        await expect(cells.nth(1)).toHaveText(statusNameIn(lang, inProgress));
        await expect(cells.nth(1).getByTitle(t('task:categoryLabel', { category: t('task:category.IN_PROGRESS') }))).toBeVisible();
        await expect(cells.nth(2)).toContainText(await shownDue(1));
        await expect(cells.nth(2)).toContainText(t('task:dueSoon'));
        await expect(cells.nth(2).locator('svg'), 'an icon goes with "due soon"').toHaveCount(1);
        await expect(cells.nth(2)).not.toContainText(t('task:overdue'));
        await expect(dueSoonRegion).toContainText(t('dashboard:dueSoon.description', { count: dueSoonDays }));
        await expect(dueSoonRegion.getByText(t('dashboard:dueSoon.total', { count: 1 }), { exact: true })).toBeVisible();
      });

      await test.step('project progress: the seed\'s done ÷ (all − cancelled), rounded; no archived or unreadable project', async () => {
        const cards = progressRegion.getByRole('listitem');
        await expect(cards).toHaveCount(2);
        const card = cards.filter({ has: page.getByRole('link', { name: project.name, exact: true }) });
        // 4 ÷ (15 − 5) = 40 % — counting cancelled as done (60 %), keeping cancelled in the total (27 %) or counting the
        // archived task (36 %) would all show something else (TS-07).
        expect(expectedProject.progress).toBeCloseTo(0.4, 10);
        const percent = Math.round((expectedProject.progress ?? 0) * 100);
        await expect(card.getByRole('progressbar', { name: t('project:progress.label') })).toHaveAttribute(
          'aria-valuenow',
          String(percent),
        );
        await expect(card).toContainText(await shownPercent(page, expectedProject.progress ?? 0, lang));
        await expect(card).toContainText(
          t('project:counts.summary', { total: expectedProject.total, done: expectedProject.done }),
        );
        await expect(card).toContainText(t('dashboard:projects.workspace', { name: seeded.workspace.name }));
        const personal = cards.filter({ has: page.getByRole('link', { name: personalName, exact: true }) });
        await expect(personal).toContainText(t('project:progress.none'));
        await expect(progressRegion.getByText(t('dashboard:projects.total', { count: 2 }), { exact: true })).toBeVisible();
      });

      await test.step('nothing of O\'s project or of my archived project is anywhere on the dashboard', async () => {
        await expectNowhereOnScreen(page, [...hidden, archivedLate?.title ?? ''], 'the dashboard');
        // My late tasks that are done or cancelled are not "overdue" (AC-262).
        for (const task of seed.filter((candidate) => !OPEN.includes(candidate.category) && candidate.due === -3)) {
          await expect(overdueRegion).not.toContainText(task.title);
          await expect(dueSoonRegion).not.toContainText(task.title);
        }
        await checkScreen(page, 'dashboard with overdue and due-soon tasks');
      });

      await test.step('the API says the same numbers as the screen, for me', async () => {
        await expectSameServerDay(page.request, today, 'before comparing with the API');
        const overview = await dashboardOverview(page.request);
        expect(overview).toMatchObject({ today, dueSoonDays, workspaceId: null, projectCount: 2 });
        expect(withoutProgress(overview.myTasks)).toEqual(withoutProgress(expectedMine));
        expect(overview.myTasks.progress).toBeCloseTo(expectedMine.progress ?? Number.NaN, 10);
        // Everything I can read: P1 plus my empty personal project — the archived P2 and O's P3 count for nothing.
        expect(withoutProgress(overview.allTasks)).toEqual(withoutProgress(expectedProject));
        const overdue = await overdueTasks(page.request);
        expect(overdue.items.map((task) => task.id)).toEqual([idOf(colleagueOverdue), idOf(mineOverdue)]);
        expect(overdue.totalElements).toBe(2);
        const dueSoon = await myTasks(page.request, 'dueSoon=true');
        expect(dueSoon.items.map((task) => [task.id, task.dueSoon, task.overdue])).toEqual([[idOf(mineDueSoon), true, false]]);
        const projects = await accessibleProjects(page.request);
        expect(projects.map((candidate) => candidate.id).sort()).toEqual([project.id, personalProject?.id ?? ''].sort());
        const counted = projects.find((candidate) => candidate.id === project.id);
        expect(counted?.taskCounts.progress).toBeCloseTo(expectedProject.progress ?? Number.NaN, 10);
        expect(withoutProgress(counted?.taskCounts ?? expectedProject)).toEqual(withoutProgress(expectedProject));
        // Nothing of O's or of the archived project in any answer the dashboard is made of.
        const answers = JSON.stringify([overview, overdue, dueSoon, projects]);
        for (const text of hidden) {
          expect(answers.includes(text), `"${text}" in the dashboard's API answers`).toBe(false);
        }
      });

      await test.step('"mine only": the address says so, the request asks for my id, only my task stays (AC-266)', async () => {
        const mineRequest = page.waitForResponse((response) => {
          const url = new URL(response.url());
          return url.pathname === '/api/v1/dashboard/overdue' && url.searchParams.get('assigneeId') === me.id;
        });
        // The switch's state is the address: click, then wait for the address and the checked state (§3.4 Phase 6).
        await mineOnly.click();
        expect((await mineRequest).status()).toBe(200);
        await expect(page).toHaveURL('/?overdueMine=true');
        await expect(mineOnly).toBeChecked();
        const rows = dataRows(page, overdueTable);
        await expect(rows.getByRole('rowheader')).toHaveText([mineOverdue?.title ?? '']);
        await expect(rows.first().getByRole('cell').nth(1)).toHaveText(accountU.displayName);
        await expect(overdueRegion.getByText(t('dashboard:overdue.total', { count: 1 }), { exact: true })).toBeVisible();
        expect((await overdueTasks(page.request, `assigneeId=${me.id}`)).items.map((task) => task.id)).toEqual([
          idOf(mineOverdue),
        ]);

        // The address is the state: a reload keeps it.
        await page.reload();
        await expect(mineOnly).toBeChecked();
        await expect(dataRows(page, overdueTable).getByRole('rowheader')).toHaveText([mineOverdue?.title ?? '']);
        await checkScreen(page, 'dashboard, overdue tasks: mine only');

        // Off again, by keyboard this time (K-6 — focus, then Space): both tasks (AC-266).
        await mineOnly.focus();
        await page.keyboard.press('Space');
        await expect(page).toHaveURL('/');
        await expect(mineOnly).not.toBeChecked();
        await expect(dataRows(page, overdueTable).getByRole('rowheader')).toHaveText([
          colleagueOverdue?.title ?? '',
          mineOverdue?.title ?? '',
        ]);
      });

      await test.step('an overdue item opens the task (SCR-14)', async () => {
        await dataRows(page, overdueTable)
          .getByRole('rowheader')
          .getByRole('link', { name: mineOverdue?.title ?? '', exact: true })
          .click();
        await expect(page).toHaveURL(`/tasks/${idOf(mineOverdue)}`);
        await expect(page.getByRole('heading', { level: 1, name: mineOverdue?.title ?? '' })).toBeVisible();
        await expect(page.getByLabel(t('task:form.dueDate'), { exact: true })).toHaveValue(day(-3));
        const task = await getTask(page.request, idOf(mineOverdue));
        expect(task).toMatchObject({ projectId: project.id, assigneeId: me.id, dueDate: day(-3), overdue: true, dueSoon: false });
      });

      const myTaskRows = (table: Locator) => dataRows(page, table);

      await test.step('my tasks (SCR-05): my open tasks by due date, overdue and due soon labelled', async () => {
        await page
          .getByRole('navigation', { name: t('nav:label') })
          .getByRole('link', { name: t('nav:items.myTasks') })
          .click();
        await expect(page).toHaveURL('/my-tasks');
        await expect(page.getByRole('heading', { level: 1, name: t('pages:myTasks.title') })).toBeVisible();
        const table = page.getByRole('table', { name: t('dashboard:myTasks.tableCaption'), exact: true });
        // Due date first (none last), then priority (A-23): the order is fully decided by the seed.
        const open = mine.filter((task) => OPEN.includes(task.category) && !task.archived);
        const expectedOrder = [
          ...open.filter((task) => task.due !== null).sort((a, b) => (a.due ?? 0) - (b.due ?? 0)),
          ...open
            .filter((task) => task.due === null)
            .sort((a, b) => PRIORITIES.indexOf(b.priority) - PRIORITIES.indexOf(a.priority)),
        ];
        await expect(myTaskRows(table).getByRole('rowheader')).toHaveText(expectedOrder.map((task) => task.title));
        const api = await myTasks(page.request, 'statusCategory=NOT_STARTED&statusCategory=IN_PROGRESS');
        expect(api.items.map((task) => task.title)).toEqual(expectedOrder.map((task) => task.title));
        await expectLabels(page, t, table, api.items);
        await expect(page.getByText(t('dashboard:myTasks.total', { count: open.length }), { exact: true })).toBeVisible();
        await expectNowhereOnScreen(page, hidden, 'my tasks');
        await checkScreen(page, 'my tasks');
      });

      await test.step('my tasks with done and cancelled: late but closed tasks carry no "overdue" (AC-262, AC-264)', async () => {
        const includeClosed = page.getByRole('switch', { name: t('dashboard:myTasks.includeClosed'), exact: true });
        const allRequest = page.waitForResponse((response) => {
          const url = new URL(response.url());
          return url.pathname === '/api/v1/dashboard/my-tasks' && !url.searchParams.has('statusCategory');
        });
        await includeClosed.click();
        expect((await allRequest).status()).toBe(200);
        await expect(page).toHaveURL('/my-tasks?includeClosed=true');
        await expect(includeClosed).toBeChecked();
        const table = page.getByRole('table', { name: t('dashboard:myTasks.tableCaption'), exact: true });
        const live = mine.filter((task) => !task.archived);
        const api = await myTasks(page.request);
        expect(api.items.map((task) => task.title).sort()).toEqual(live.map((task) => task.title).sort());
        // The rows in the server's order (A-23 — ties by id, D-083).
        await expect(myTaskRows(table).getByRole('rowheader')).toHaveText(api.items.map((task) => task.title));
        await expectLabels(page, t, table, api.items);
        for (const task of live.filter((candidate) => !OPEN.includes(candidate.category) && candidate.due === -3)) {
          const row = myTaskRows(table).filter({ has: page.getByRole('rowheader', { name: task.title, exact: true }) });
          await expect(row).toContainText(await shownDue(-3));
          await expect(row).not.toContainText(t('task:overdue'));
        }
        await expect(page.getByText(t('dashboard:myTasks.total', { count: live.length }), { exact: true })).toBeVisible();
        await expectNowhereOnScreen(page, [...hidden, archivedLate?.title ?? ''], 'my tasks with done and cancelled');
        await checkScreen(page, 'my tasks with done and cancelled');
      });

      await test.step('the project overview (SCR-08): progress, categories, statuses and assignees from one answer', async () => {
        await page.goto('/');
        await progressRegion.getByRole('link', { name: project.name, exact: true }).click();
        await expect(page).toHaveURL(`/projects/${project.id}`);
        const region = page.getByRole('region', { name: t('project:detail.summaryTitle'), exact: true });
        await expect(region.getByRole('heading', { level: 3, name: t('dashboard:project.countsTitle') })).toBeVisible();
        await expect(region.getByRole('progressbar', { name: t('project:progress.label') })).toHaveAttribute(
          'aria-valuenow',
          String(Math.round((expectedProject.progress ?? 0) * 100)),
        );
        await expect(region).toContainText(await shownPercent(page, expectedProject.progress ?? 0, lang));
        const labels = COUNT_FIELDS.map((field) => escapeRegExp(t(`project:counts.${field}`))).join('|');
        await expect(region.getByRole('listitem').filter({ hasText: new RegExp(`^(${labels}) [0-9,]+$`) })).toHaveText(
          COUNT_FIELDS.map((field) => `${t(`project:counts.${field}`)} ${expectedProject[field]}`),
        );

        // Every active status in board order, zero included — here 3 · 3 · 4 · 5 (C's task is "to do" too).
        const byStatus = region.getByRole('list', { name: t('dashboard:project.byStatusTitle'), exact: true });
        const expectedByStatus = seeded.statuses.map((status) => ({
          status,
          count: seed.filter((task) => !task.archived && seededStatus(task.category, seeded.statuses).id === status.id)
            .length,
        }));
        await expect(byStatus.getByRole('listitem')).toHaveText(
          expectedByStatus.map(
            ({ status, count }) =>
              new RegExp(`^${escapeRegExp(statusNameIn(lang, status))}\\s*${escapeRegExp(t('dashboard:project.statusCount', { count }))}$`),
          ),
        );

        // By assignee: display name order (U, then C), each with its own counts and progress.
        const table = region.getByRole('table', { name: t('dashboard:project.byAssigneeCaption'), exact: true });
        const rows = dataRows(page, table);
        await expect(rows.getByRole('rowheader')).toHaveText([accountU.displayName, accountC.displayName]);
        const colleagueCounts = countsOf(seed.filter((task) => task.assignee === 'colleague'), dueSoonDays);
        for (const [index, counts] of [expectedMine, colleagueCounts].entries()) {
          await expect(rows.nth(index).getByRole('cell')).toHaveText([
            ...COUNT_FIELDS.map((field) => String(counts[field])),
            await shownPercent(page, counts.progress ?? 0, lang),
          ]);
        }
        await checkScreen(page, 'project overview with its dashboard');

        const dashboard = await projectDashboard(page.request, project.id);
        expect(dashboard).toMatchObject({ project: { id: project.id, name: project.name }, today, dueSoonDays });
        expect(withoutProgress(dashboard.taskCounts)).toEqual(withoutProgress(expectedProject));
        expect(dashboard.taskCounts.progress).toBeCloseTo(expectedProject.progress ?? Number.NaN, 10);
        expect(dashboard.byStatus.map(({ status, count }) => [status.id, count])).toEqual(
          expectedByStatus.map(({ status, count }) => [status.id, count]),
        );
        expect(dashboard.byAssignee.map(({ assignee, taskCounts }) => [assignee?.id, withoutProgress(taskCounts)])).toEqual([
          [me.id, withoutProgress(expectedMine)],
          [colleague.id, withoutProgress(colleagueCounts)],
        ]);
        // The sums agree (one snapshot — D-081).
        const total = dashboard.taskCounts.total;
        expect(dashboard.byStatus.reduce((sum, entry) => sum + entry.count, 0)).toBe(total);
        expect(dashboard.byAssignee.reduce((sum, entry) => sum + entry.taskCounts.total, 0)).toBe(total);
      });

      await test.step('the day did not change while the test ran', async () => {
        await expectSameServerDay(page.request, today, 'at the end');
      });
    },
  );
});

/**
 * Each row of a "my tasks" table shows the server's overdue / due-soon judgement as a label with an icon, and nothing
 * where the server says neither (FR-262, AC-264).
 */
async function expectLabels(page: Page, t: Translate, table: Locator, tasks: readonly TaskSummary[]): Promise<void> {
  for (const task of tasks) {
    const row = table.getByRole('row').filter({ has: page.getByRole('rowheader', { name: task.title, exact: true }) });
    const due = row.getByRole('cell').last();
    for (const [flag, label] of [
      [task.overdue, t('task:overdue')],
      [task.dueSoon, t('task:dueSoon')],
    ] as const) {
      if (flag) {
        await expect(due, `${task.title}: "${label}"`).toContainText(label);
      } else {
        await expect(due, `${task.title}: no "${label}"`).not.toContainText(label);
      }
    }
    await expect(due.locator('svg'), `${task.title}: one icon per label`).toHaveCount(
      Number(task.overdue) + Number(task.dueSoon),
    );
  }
}
