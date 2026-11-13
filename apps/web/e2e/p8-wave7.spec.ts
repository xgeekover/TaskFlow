/**
 * Phase 8 wave-7 review inputs (D-103, P8-T13 review R4·R5 — P8-T12 F6 b·c), in Korean (`ko`) and English (`en`):
 * - **(b) AC-326 / FR-207 — the account's zone, not the browser's**: a comment's time is shown "in the user's time zone"
 *   (requirements FR-207, FR-324: 사용자 시간대 = the account's `timeZone`, D-007). The account here lives in
 *   `Asia/Kolkata` (UTC+5:30), away from both projects' browser zones (`Asia/Seoul`, `America/New_York`), so the two
 *   readings differ and the screen has to pick the account's.
 * - **(c) AC-144 + AC-243 (TS-07)**: ten tasks moved by status changes into done 3 · cancelled 2 · in progress 2 · not
 *   started 3 — only the done ones get `completedAt` (API and task page), the overview shows 38 % (3 ÷ (10 − 2)) with
 *   done and cancelled apart, and a project whose tasks are all cancelled shows "—".
 * - **(c) AC-244 (TS-14)**: a member of P1 does not see P2 (same workspace, not a member) or P3 (another workspace) —
 *   not on the dashboard, not in my tasks, not in the dashboard API lists; their project dashboards are 404
 *   `RESOURCE_NOT_FOUND` and their screens say "not found or no access".
 */
import {
  addProjectMember,
  addWorkspaceMember,
  apiGetProblem,
  apiPatch,
  createProject,
  createTask,
  createTeamWorkspace,
  dashboardOverview,
  getTask,
  myTasks,
  newAccount,
  overdueTasks,
  projectDashboard,
  register,
  type Task,
  workflowStatuses,
  workspaceProjects,
  type WorkflowStatus,
} from './support/api';
import { checkScreen, expect, test } from './support/fixtures';
import type { Language } from './support/i18n';
import { addDays, apiResponseTo, escapeRegExp, shownDateTime, shownPercent } from './support/ui';

/** A data name in the test's language — ASCII in English. */
function named(lang: Language, ko: string, en: string, suffix: string): string {
  return `${lang === 'ko' ? ko : en} ${suffix}`;
}

/** A zone away from both projects' browser zones (Asia/Seoul +9, America/New_York −5/−4) — by a half hour, too. */
const ACCOUNT_ZONE = 'Asia/Kolkata';

test.describe('P8-T12 wave-7 inputs', () => {
  test(
    'AC-326 a comment\'s time is shown in the account\'s time zone, not the browser\'s (FR-207)',
    { tag: ['@AC-326', '@SCR-15'] },
    async ({ page, t, lang }, testInfo) => {
      const browserZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const account = newAccount('p8w', testInfo, lang === 'ko' ? '시간대' : 'Zone');
      const me = await register(page.request, account, { locale: lang, timeZone: ACCOUNT_ZONE });
      expect(me.timeZone, 'the account lives in another zone than the browser').toBe(ACCOUNT_ZONE);
      expect(browserZone).not.toBe(ACCOUNT_ZONE);
      const [personal] = await workspaceProjects(page.request, me.personalWorkspaceId);
      const task = await createTask(page.request, personal?.id ?? '', { title: named(lang, '시간대 확인', 'Zone check', account.suffix) });
      await page.goto(`/tasks/${task.id}`);
      await expect(page.getByRole('heading', { level: 1, name: task.title })).toBeVisible();
      const comments = page.getByRole('main').getByRole('region', { name: t('comment:sectionTitle'), exact: true });
      await comments.getByRole('textbox', { name: t('comment:form.newLabel'), exact: true }).fill(lang === 'ko' ? '몇 시에 남겼을까요?' : 'What time is it?');
      const posted = await apiResponseTo(page, 'POST', `/api/v1/tasks/${task.id}/comments`, () =>
        comments.getByRole('button', { name: t('comment:form.submit'), exact: true }).click(),
      );
      expect(posted.status()).toBe(201);
      const { createdAt } = (await posted.json()) as { createdAt: string };
      const inAccountZone = await shownDateTime(page, createdAt, ACCOUNT_ZONE, lang);
      const inBrowserZone = await shownDateTime(page, createdAt, browserZone, lang);
      expect(inAccountZone, 'the two zones read the same instant differently').not.toBe(inBrowserZone);
      const label = (time: string) => t('comment:item.label', { author: account.displayName, time });
      await expect(comments.getByRole('article', { name: label(inAccountZone), exact: true })).toBeVisible();
      await expect(comments.getByRole('article', { name: label(inBrowserZone), exact: true })).toHaveCount(0);
      await checkScreen(page, `task with a comment, account zone ${ACCOUNT_ZONE} (${lang})`);
    },
  );

  test(
    'AC-144 AC-243 done and cancelled apart: completedAt only when done, progress 38 %, all cancelled → "—"',
    { tag: ['@TS-07', '@AC-144', '@AC-243', '@SCR-08', '@SCR-14'] },
    async ({ page, t, lang }, testInfo) => {
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const account = newAccount('p8w', testInfo, lang === 'ko' ? '진행률' : 'Progress');
      await register(page.request, account, { locale: lang, timeZone });
      const workspace = await createTeamWorkspace(page.request, named(lang, '진행률 팀', 'Progress team', account.suffix));
      const p1 = await createProject(page.request, { workspaceId: workspace.id, name: named(lang, '진행률 계산', 'Progress maths', account.suffix) });
      const allCancelled = await createProject(page.request, { workspaceId: workspace.id, name: named(lang, '모두 취소', 'All cancelled', account.suffix) });
      const statusOf = (statuses: WorkflowStatus[], category: WorkflowStatus['category']) => {
        const status = statuses.find((candidate) => candidate.category === category);
        if (!status) {
          throw new Error(`no ${category} status`);
        }
        return status;
      };
      /** A status change (contract `changeTaskStatus` — the way AC-144 builds its distribution). */
      const move = (task: Task, status: WorkflowStatus) =>
        apiPatch<Task>(page.request, `/tasks/${task.id}/status`, { statusId: status.id, version: task.version });

      const statuses = await workflowStatuses(page.request, p1.id);
      const plan: WorkflowStatus['category'][] = [
        'DONE', 'DONE', 'DONE', 'CANCELLED', 'CANCELLED', 'IN_PROGRESS', 'IN_PROGRESS', 'NOT_STARTED', 'NOT_STARTED', 'NOT_STARTED',
      ];
      const tasks: Task[] = [];
      for (const [index, category] of plan.entries()) {
        const created = await createTask(page.request, p1.id, { title: named(lang, `업무 ${index + 1}`, `Task ${index + 1}`, account.suffix) });
        tasks.push(category === 'NOT_STARTED' ? created : await move(created, statusOf(statuses, category)));
      }

      await test.step('AC-144 API: completedAt for the 3 done tasks only; the counts apart; progress 0.375', async () => {
        for (const [index, category] of plan.entries()) {
          const stored = await getTask(page.request, tasks[index]?.id ?? '');
          expect(stored.status.category).toBe(category);
          if (category === 'DONE') {
            expect(stored.completedAt, `task ${index + 1} (done) has completedAt`).not.toBeNull();
          } else {
            expect(stored.completedAt, `task ${index + 1} (${category}) has no completedAt`).toBeNull();
          }
        }
        const { taskCounts } = await projectDashboard(page.request, p1.id);
        expect(taskCounts).toMatchObject({ total: 10, notStarted: 3, inProgress: 2, done: 3, cancelled: 2, progress: 0.375 });
      });

      await test.step('AC-243 screen: 38 % and the counts apart on the overview', async () => {
        await page.goto(`/projects/${p1.id}`);
        const summary = page.getByRole('main').getByRole('region', { name: t('project:detail.summaryTitle'), exact: true });
        await expect(summary.getByRole('progressbar', { name: t('project:progress.label') })).toHaveAttribute('aria-valuenow', '38');
        await expect(summary).toContainText(await shownPercent(page, 0.375, lang));
        const items = (await summary.getByRole('listitem').allInnerTexts()).map((text) => text.replace(/\s+/g, ' ').trim());
        for (const [field, count] of [['total', 10], ['notStarted', 3], ['inProgress', 2], ['done', 3], ['cancelled', 2]] as const) {
          expect(items, `"${t(`project:counts.${field}`)}" ${count}`).toContain(`${t(`project:counts.${field}`)} ${count}`);
        }
        await checkScreen(page, `project overview 38% (${lang})`);
      });

      await test.step('AC-144 screen: a done task says when it was completed, a cancelled one says nothing of it', async () => {
        const [before = '', after = ''] = t('task:detail.completedAt', { time: '\u0000' }).split('\u0000');
        const completedLine = new RegExp(`^${escapeRegExp(before)}.+${escapeRegExp(after)}$`);
        const done = await getTask(page.request, tasks[0]?.id ?? '');
        await page.goto(`/tasks/${done.id}`);
        await expect(page.getByRole('heading', { level: 1, name: done.title })).toBeVisible();
        const when = await shownDateTime(page, done.completedAt ?? '', timeZone, lang);
        await expect(page.getByText(t('task:detail.completedAt', { time: when }), { exact: true })).toBeVisible();
        await expect(page.getByRole('main').getByText(completedLine), 'the pattern finds the line (control)').toHaveCount(1);
        const cancelled = tasks[3];
        await page.goto(`/tasks/${cancelled?.id ?? ''}`);
        await expect(page.getByRole('heading', { level: 1, name: cancelled?.title ?? '' })).toBeVisible();
        await expect(page.getByRole('main').getByText(completedLine)).toHaveCount(0);
      });

      await test.step('AC-243: a project whose tasks are all cancelled has no progress — "—"', async () => {
        const cancelledStatus = statusOf(await workflowStatuses(page.request, allCancelled.id), 'CANCELLED');
        for (const index of [1, 2]) {
          await move(await createTask(page.request, allCancelled.id, { title: named(lang, `취소 ${index}`, `Cancelled ${index}`, account.suffix) }), cancelledStatus);
        }
        expect((await projectDashboard(page.request, allCancelled.id)).taskCounts).toMatchObject({ total: 2, cancelled: 2, progress: null });
        await page.goto(`/projects/${allCancelled.id}`);
        const summary = page.getByRole('main').getByRole('region', { name: t('project:detail.summaryTitle'), exact: true });
        // The progress line comes first; the "by assignee" table below repeats "—" in its progress column.
        await expect(summary.getByTitle(t('project:progress.noneHint')).first()).toHaveText(t('project:progress.none'));
        await expect(summary.getByRole('progressbar')).toHaveCount(0);
      });
    },
  );

  test(
    'AC-244 projects I am not a member of never show — not on the dashboard, not in my tasks; their dashboards are 404',
    { tag: ['@TS-14', '@AC-244', '@SCR-04', '@SCR-05', '@SCR-08'] },
    async ({ page, newApi, t, lang, watch }, testInfo) => {
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const ownerApi = await newApi();
      const ownerAccount = newAccount('p8w', testInfo, lang === 'ko' ? '소유' : 'Owner');
      const owner = await register(ownerApi, ownerAccount, { locale: lang, timeZone });
      const account = newAccount('p8w', testInfo, lang === 'ko' ? '구성' : 'Member');
      const me = await register(page.request, account, { locale: lang, timeZone });
      const w1 = await createTeamWorkspace(ownerApi, named(lang, '첫 팀', 'First team', ownerAccount.suffix));
      const w2 = await createTeamWorkspace(ownerApi, named(lang, '둘째 팀', 'Second team', ownerAccount.suffix));
      await addWorkspaceMember(ownerApi, w1.id, account.email);
      const p1 = await createProject(ownerApi, { workspaceId: w1.id, name: named(lang, '보이는 계획', 'Visible plan', ownerAccount.suffix) });
      const p2 = await createProject(ownerApi, { workspaceId: w1.id, name: named(lang, '같은 팀 비밀', 'Same team secret', ownerAccount.suffix) });
      const p3 = await createProject(ownerApi, { workspaceId: w2.id, name: named(lang, '다른 팀 비밀', 'Other team secret', ownerAccount.suffix) });
      await addProjectMember(ownerApi, p1.id, me.id, 'MEMBER');
      const { today } = await dashboardOverview(page.request);
      const mine = named(lang, '내 지연 업무', 'My overdue task', ownerAccount.suffix);
      await createTask(ownerApi, p1.id, { title: mine, assigneeId: me.id, dueDate: addDays(today, -2) });
      await createTask(ownerApi, p1.id, { title: named(lang, '내 임박 업무', 'My task due soon', ownerAccount.suffix), assigneeId: me.id, dueDate: addDays(today, 1) });
      const hidden: string[] = [p2.name, p3.name];
      for (const [project, tag] of [[p2, 'P2'], [p3, 'P3']] as const) {
        for (const [offset, kind] of [[-3, 'overdue'], [-1, 'late'], [1, 'soon'], [2, 'next']] as const) {
          const title = named(lang, `${tag} 숨은 ${kind}`, `${tag} hidden ${kind}`, ownerAccount.suffix);
          hidden.push(title);
          await createTask(ownerApi, project.id, { title, assigneeId: owner.id, dueDate: addDays(today, offset) });
        }
      }
      watch.allowApiError('GET', new RegExp(`^/api/v1/(projects|dashboard/projects)/(${p2.id}|${p3.id})(/[a-z-]+)?$`), 404);
      const notShown = async (where: string) => {
        const content = await page.content();
        expect(hidden.filter((text) => content.includes(text)), `P2/P3 names or tasks in ${where}`).toEqual([]);
      };

      await test.step('API: the lists hold P1 and personal data only; P2 and P3 dashboards are 404', async () => {
        const allowed = new Set([p1.id, ...(await workspaceProjects(page.request, me.personalWorkspaceId)).map((project) => project.id)]);
        const overdue = await overdueTasks(page.request, 'size=100');
        const assigned = await myTasks(page.request, 'size=100');
        expect(overdue.items.map((item) => item.title)).toEqual([mine]);
        expect([...overdue.items, ...assigned.items].filter((item) => !allowed.has(item.projectId))).toEqual([]);
        expect((await projectDashboard(page.request, p1.id)).taskCounts.total).toBe(2);
        for (const project of [p2, p3]) {
          const problem = await apiGetProblem(page.request, `/dashboard/projects/${project.id}`, 404);
          expect(problem.code).toBe('RESOURCE_NOT_FOUND');
        }
      });

      await test.step('screens: the dashboard and my tasks show P1 only', async () => {
        await page.goto('/');
        await expect(page.getByRole('main').getByRole('link', { name: mine })).toBeVisible();
        await notShown('the dashboard');
        await page.goto('/my-tasks');
        await expect(page.getByRole('main').getByRole('rowheader', { name: mine })).toBeVisible();
        await notShown('my tasks');
      });

      await test.step('screens: P2 and P3 are "not found or no access", nothing of them on the page', async () => {
        for (const project of [p2, p3]) {
          await page.goto(`/projects/${project.id}`);
          await expect(page.getByRole('heading', { level: 1, name: t('common:inaccessible.title') })).toBeVisible();
          await notShown(`/projects/${project.id}`);
        }
        await checkScreen(page, `another workspace's project (${lang})`);
      });
    },
  );
});
