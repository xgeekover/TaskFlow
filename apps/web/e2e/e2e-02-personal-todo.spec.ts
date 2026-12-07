/**
 * E2E-02 개인 워크스페이스에서 Todo 생성 (testing-strategy §5.4) — AC-041 (FR-042, D-014). Korean and, tagged `@en`, English.
 * Phase 3 steps, then Phase 5: on the task list a second to-do stays open and the status filter "done" shows only the
 * completed one — in the address, so a reload or the same address opened anew shows the same (FR-082·084, AC-087).
 * Phase 7: "my tasks" (SCR-05 — FR-242, FR-262) lists my open to-dos; one added there and due on the server's today + 3
 * is labelled "due soon" there and on the dashboard's due-soon list (FR-264, D-026a, D-081, AC-264).
 */
import {
  apiGet,
  dashboardOverview,
  getProject,
  getTask,
  myTasks,
  newAccount,
  projectTasks,
  register,
  workflowStatuses,
  workspaceProjects,
} from './support/api';
import { checkScreen, expect, test } from './support/fixtures';
import { addDays, apiResponseTo, openOptions, shownDate, shownDateTime, statusNameIn } from './support/ui';

/** A fixed calendar date far from "today", so no overdue/due-soon flag depends on the day of the run (§3.2). */
const DUE_DATE = '2099-06-15';

test.describe('E2E-02 personal to-do', () => {
  test(
    'E2E-02 adds a to-do in the personal workspace, gives it a due date and completes it; the list filter for done stays in the address; a to-do due on today + 3 is due soon in my tasks and on the dashboard',
    { tag: ['@E2E-02', '@en', '@AC-041'] },
    async ({ page, t, lang }, testInfo) => {
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const account = newAccount('02', testInfo, lang === 'ko' ? '개인' : 'Solo');
      // Registering through the browser's own request context signs the browser in.
      const me = await register(page.request, account, { locale: lang, timeZone });
      const title = lang === 'ko' ? `우유 사기 ${account.suffix}` : `Buy milk ${account.suffix}`;
      const startedAt = Date.now();

      // The sign-up chain created the default project of the personal workspace, named in the sign-up language
      // (FR-001, FR-328, D-053) — the name the screen would also give one it creates (project:personalTodo.defaultName).
      const [defaultProject, ...others] = await workspaceProjects(page.request, me.personalWorkspaceId);
      expect(others, 'one project in a new personal workspace').toEqual([]);
      expect(defaultProject).toMatchObject({
        name: t('project:personalTodo.defaultName'),
        workspaceId: me.personalWorkspaceId,
        ownerId: me.id,
        myRole: 'MANAGER',
      });
      const projectId = defaultProject?.id ?? '';
      const projectName = defaultProject?.name ?? '';
      const statuses = await workflowStatuses(page.request, projectId);
      const defaultStatus = statusNameIn(
        lang,
        statuses.find((status) => status.isDefault && status.category === 'NOT_STARTED'),
      );
      const doneStatus = statuses.find((status) => status.category === 'DONE');
      const done = statusNameIn(lang, doneStatus);

      const personalTodo = page.getByRole('region', { name: t('project:personalTodo.title') });
      const quickAdd = personalTodo.getByRole('textbox', { name: t('task:quickAdd.label') });
      const taskTable = page.getByRole('table', { name: t('task:list.tableCaption') });
      const save = page.getByRole('button', { name: t('common:actions.save'), exact: true });

      await test.step('"my to-dos" is on the personal workspace\'s project list, reached from the navigation', async () => {
        await page.goto('/');
        await page
          .getByRole('navigation', { name: t('nav:label') })
          .getByRole('link', { name: t('nav:items.projects') })
          .click();
        await expect(page).toHaveURL(`/workspaces/${me.personalWorkspaceId}/projects`);
        await expect(page.getByRole('heading', { level: 1, name: t('pages:projects.title') })).toBeVisible();
        await expect(personalTodo).toContainText(t('project:personalTodo.description', { project: projectName }));
        await expect(quickAdd).toBeVisible();
        await checkScreen(page, 'personal workspace projects with my to-dos');
      });

      await test.step('quick add: a title and Enter is all it takes', async () => {
        await quickAdd.fill(title);
        const created = await apiResponseTo(page, 'POST', `/api/v1/projects/${projectId}/tasks`, () =>
          quickAdd.press('Enter'),
        );
        expect(created.status()).toBe(201);
        await expect(page.getByRole('alert').filter({ hasText: t('task:quickAdd.success', { title }) })).toBeVisible();
        // Ready for the next to-do at once.
        await expect(quickAdd).toHaveValue('');
        await expect(quickAdd).toBeFocused();
      });

      const taskId = await test.step('the to-do is a task of the default project, assigned to me', async () => {
        const tasks = await projectTasks(page.request, projectId);
        expect(tasks.map((task) => task.title)).toEqual([title]);
        expect(tasks[0]).toMatchObject({ assigneeId: me.id, dueDate: null, completedAt: null, parentTaskId: null });
        return tasks[0]?.id ?? '';
      });

      await test.step('the default project lists it', async () => {
        await personalTodo.getByRole('link', { name: t('project:personalTodo.open') }).click();
        await expect(page).toHaveURL(`/projects/${projectId}`);
        await expect(page.getByRole('heading', { level: 1, name: projectName })).toBeVisible();
        const row = taskTable.getByRole('row').filter({ hasText: title });
        await expect(row).toContainText(defaultStatus);
        await expect(row).toContainText(account.displayName);
        await checkScreen(page, 'personal project');
      });

      await test.step('give it a due date on its page', async () => {
        await taskTable.getByRole('link', { name: title, exact: true }).click();
        await expect(page).toHaveURL(`/tasks/${taskId}`);
        await expect(page.getByRole('heading', { level: 1, name: title })).toBeVisible();
        await checkScreen(page, 'task details');
        await page.getByLabel(t('task:form.dueDate'), { exact: true }).fill(DUE_DATE);
        const saved = await apiResponseTo(page, 'PATCH', `/api/v1/tasks/${taskId}`, () => save.click());
        expect(saved.status()).toBe(200);
        await expect(page.getByRole('alert').filter({ hasText: t('task:detail.saved') })).toBeVisible();
        expect((await getTask(page.request, taskId)).dueDate).toBe(DUE_DATE);
      });

      const completed = await test.step('complete it by changing its status', async () => {
        const status = page.getByRole('combobox', { name: t('task:form.status'), exact: true });
        await expect(status).toHaveValue(defaultStatus);
        await status.click();
        await page.getByRole('option', { name: done, exact: true }).click();
        await expect(status).toHaveValue(done);
        const saved = await apiResponseTo(page, 'PATCH', `/api/v1/tasks/${taskId}`, () => save.click());
        expect(saved.status()).toBe(200);

        const task = await getTask(page.request, taskId);
        expect(task.status.category).toBe('DONE');
        expect(task.completedAt, 'completedAt is set when the task enters DONE (D-015)').not.toBeNull();
        const completedAt = Date.parse(task.completedAt ?? '');
        expect(completedAt).toBeGreaterThanOrEqual(startedAt - 5_000);
        expect(completedAt).toBeLessThanOrEqual(Date.now() + 5_000);
        // The page shows it done — the status badge names the category in its title, not by colour (D-015) — and
        // when, in my time zone.
        await expect(
          page.getByRole('main').getByTitle(t('task:categoryLabel', { category: t('task:category.DONE') })),
        ).toHaveText(done);
        const when = await shownDateTime(page, task.completedAt ?? '', timeZone, lang);
        await expect(page.getByText(t('task:detail.completedAt', { time: when }))).toBeVisible();
        return task;
      });

      await test.step('the project list shows it done, with its due date', async () => {
        await page
          .getByRole('navigation', { name: t('task:detail.breadcrumbs') })
          .getByRole('link', { name: projectName })
          .click();
        await expect(page).toHaveURL(`/projects/${projectId}`);
        const row = taskTable.getByRole('row').filter({ hasText: title });
        await expect(row).toContainText(done);
        await expect(row).toContainText(await shownDate(page, DUE_DATE, lang));
        // Done is never "overdue" or "due soon" (contract `TaskSummary`).
        await expect(row).not.toContainText(t('task:overdue'));
        await expect(row).not.toContainText(t('task:dueSoon'));
      });

      await test.step('the API has one task model: the personal project\'s task, mine, done', async () => {
        expect(completed).toMatchObject({
          id: taskId,
          projectId,
          project: { id: projectId, workspaceId: me.personalWorkspaceId },
          title,
          assigneeId: me.id,
          dueDate: DUE_DATE,
          statusId: doneStatus?.id,
          archived: false,
        });
        const project = await getProject(page.request, projectId);
        expect(project.workspace).toMatchObject({ id: me.personalWorkspaceId, type: 'PERSONAL' });
        expect(project.taskCounts).toMatchObject({ total: 1, done: 1 });
        const listed = await projectTasks(page.request, projectId);
        expect(listed.map((task) => [task.id, task.status.category, task.completedAt])).toEqual([
          [taskId, 'DONE', completed.completedAt],
        ]);
      });

      // Phase 5: the task list's completed filter (`listTasks?statusId=` — FR-082·084), kept in the address.
      const open = lang === 'ko' ? `빨래 개기 ${account.suffix}` : `Fold the laundry ${account.suffix}`;
      const listPath = `/projects/${projectId}/list`;
      const filteredPath = `${listPath}?statusId=${doneStatus?.id ?? ''}`;
      const statusFilter = page.getByRole('combobox', { name: t('task:filters.status'), exact: true });
      // The list opens as the WBS tree (D-132, WBS-09): a row per task, as the table had.
      const taskTree = page.getByRole('treegrid', { name: t('task:tree.caption') });
      const rows = taskTree.getByRole('row').filter({ has: page.getByRole('rowheader') });

      const openId = await test.step('the task list: another to-do, added there and left open', async () => {
        await page
          .getByRole('navigation', { name: t('project:detail.views') })
          .getByRole('link', { name: t('project:detail.viewList'), exact: true })
          .click();
        await expect(page).toHaveURL(listPath);
        await expect(page.getByRole('heading', { level: 1, name: t('pages:projectTaskList.title') })).toBeVisible();
        const quickAddOnList = page.getByRole('textbox', { name: t('task:quickAdd.label') });
        await quickAddOnList.fill(open);
        const created = await apiResponseTo(page, 'POST', `/api/v1/projects/${projectId}/tasks`, () =>
          quickAddOnList.press('Enter'),
        );
        expect(created.status()).toBe(201);
        await expect(rows).toHaveCount(2);
        await expect(page.getByText(t('task:list.total', { count: 2 }), { exact: true })).toBeVisible();
        return ((await created.json()) as { id: string }).id;
      });

      await test.step('the completed filter: only the done to-do, and the filter is in the address', async () => {
        await openOptions(page, statusFilter);
        await page.getByRole('listbox').getByRole('option', { name: done, exact: true }).click();
        await page.keyboard.press('Escape');
        await expect(page).toHaveURL(filteredPath);
        await expect(rows).toHaveCount(1);
        await expect(rows.first()).toContainText(title);
        await expect(rows.first()).toContainText(done);
        await expect(taskTree.getByRole('link', { name: open, exact: true })).toHaveCount(0);
        await expect(page.getByText(t('task:tree.matched', { count: 1 }), { exact: true })).toBeVisible();
        await checkScreen(page, 'task list filtered to done');
      });

      await test.step('a reload keeps the address, the filter and the result', async () => {
        await page.reload();
        await expect(page).toHaveURL(filteredPath);
        await expect(rows).toHaveCount(1);
        await expect(rows.first()).toContainText(title);
        const options = await openOptions(page, statusFilter);
        await expect(options.filter({ hasText: done })).toHaveAttribute('aria-selected', 'true');
        await page.keyboard.press('Escape');
        // The same address opened anew shows the same (AC-087).
        await page.goto(filteredPath);
        await expect(rows).toHaveCount(1);
        await expect(rows.first()).toContainText(title);
      });

      await test.step('the API filters the same way, and resetting the filter brings the open to-do back', async () => {
        const doneOnly = await apiGet<{ items: { id: string }[] }>(
          page.request,
          `/projects/${projectId}/tasks?statusId=${doneStatus?.id ?? ''}`,
        );
        expect(doneOnly.items.map((task) => task.id)).toEqual([taskId]);
        await page.getByRole('button', { name: t('task:filters.reset'), exact: true }).click();
        await expect(page).toHaveURL(listPath);
        await expect(rows).toHaveCount(2);
        await expect(rows.filter({ has: page.getByRole('link', { name: open, exact: true }) })).toContainText(defaultStatus);
        expect((await getTask(page.request, openId)).completedAt).toBeNull();
        const project = await getProject(page.request, projectId);
        expect(project.taskCounts).toMatchObject({ total: 2, done: 1 });
      });

      // Phase 7: "my tasks" (SCR-05) and the dashboard's due-soon list. The due date is the server's today + 3 for my
      // time zone — the last day of the due-soon window (D-026a). It stays due soon even if midnight passes during the
      // test (the window moves to today + 1 … today + 4), so no step depends on the day the test runs.
      const dentist = lang === 'ko' ? `치과 예약 ${account.suffix}` : `Book the dentist ${account.suffix}`;
      const nav = page.getByRole('navigation', { name: t('nav:label') });
      const myTaskTable = page.getByRole('table', { name: t('dashboard:myTasks.tableCaption'), exact: true });
      const myTaskRows = myTaskTable.getByRole('row').filter({ has: page.getByRole('rowheader') });
      const dueCellOf = (title: string) =>
        myTaskRows.filter({ has: page.getByRole('rowheader', { name: title, exact: true }) }).getByRole('cell').last();

      const today = await test.step('the server says what today is for me (D-081)', async () => {
        const overview = await dashboardOverview(page.request);
        // The E2E API runs with the default window (D-026a), so today + 3 is its last day.
        expect(overview.dueSoonDays).toBe(3);
        return overview.today;
      });
      const dueSoonDate = addDays(today, 3);

      await test.step('"my tasks" lists my open to-do; the done one is not among the open tasks', async () => {
        await nav.getByRole('link', { name: t('nav:items.myTasks'), exact: true }).click();
        await expect(page).toHaveURL('/my-tasks');
        await expect(page.getByRole('heading', { level: 1, name: t('pages:myTasks.title') })).toBeVisible();
        await expect(myTaskRows.getByRole('rowheader')).toHaveText([open]);
        await expect(dueCellOf(open)).toHaveText(t('task:noDate'));
        await expect(page.getByText(t('dashboard:myTasks.total', { count: 1 }), { exact: true })).toBeVisible();
      });

      const dentistId = await test.step('the quick add of "my tasks" writes into the default project, for me', async () => {
        const quickAdd = page
          .getByRole('region', { name: t('project:personalTodo.title'), exact: true })
          .getByRole('textbox', { name: t('task:quickAdd.label') });
        await quickAdd.fill(dentist);
        const created = await apiResponseTo(page, 'POST', `/api/v1/projects/${projectId}/tasks`, () =>
          quickAdd.press('Enter'),
        );
        expect(created.status()).toBe(201);
        await expect(page.getByRole('alert').filter({ hasText: t('task:quickAdd.success', { title: dentist }) })).toBeVisible();
        // The list asks again after my write (D-082): both open to-dos, without due dates yet.
        await expect(myTaskRows.getByRole('rowheader')).toHaveCount(2);
        await expect(myTaskRows.getByRole('rowheader', { name: dentist, exact: true })).toBeVisible();
        const task = (await created.json()) as { id: string; assigneeId: string | null; projectId: string };
        expect(task).toMatchObject({ projectId, assigneeId: me.id });
        return task.id;
      });

      await test.step('its due date: the server\'s today + 3, set on its page', async () => {
        await myTaskTable.getByRole('link', { name: dentist, exact: true }).click();
        await expect(page).toHaveURL(`/tasks/${dentistId}`);
        await page.getByLabel(t('task:form.dueDate'), { exact: true }).fill(dueSoonDate);
        const saved = await apiResponseTo(page, 'PATCH', `/api/v1/tasks/${dentistId}`, () => save.click());
        expect(saved.status()).toBe(200);
        await expect(page.getByRole('alert').filter({ hasText: t('task:detail.saved') })).toBeVisible();
        expect((await getTask(page.request, dentistId)).dueDate).toBe(dueSoonDate);
      });

      await test.step('"my tasks": due soon in words and with an icon; earliest due date first, none last (FR-262)', async () => {
        await nav.getByRole('link', { name: t('nav:items.myTasks'), exact: true }).click();
        await expect(page).toHaveURL('/my-tasks');
        await expect(myTaskRows.getByRole('rowheader')).toHaveText([dentist, open]);
        const due = dueCellOf(dentist);
        await expect(due).toContainText(await shownDate(page, dueSoonDate, lang));
        await expect(due).toContainText(t('task:dueSoon'));
        await expect(due).not.toContainText(t('task:overdue'));
        await expect(due.locator('svg'), 'an icon goes with "due soon"').toHaveCount(1);
        await expect(dueCellOf(open)).toHaveText(t('task:noDate'));
        await expect(dueCellOf(open).locator('svg')).toHaveCount(0);
        const listed = await myTasks(page.request, 'statusCategory=NOT_STARTED&statusCategory=IN_PROGRESS');
        expect(listed.items.map((task) => [task.id, task.dueSoon, task.overdue])).toEqual([
          [dentistId, true, false],
          [openId, false, false],
        ]);
        await checkScreen(page, 'my tasks with a to-do due soon');
      });

      await test.step('"include done and cancelled": the done to-do joins in due-date order, without a label', async () => {
        const includeClosed = page.getByRole('switch', { name: t('dashboard:myTasks.includeClosed'), exact: true });
        await expect(includeClosed).toHaveAccessibleDescription(t('dashboard:myTasks.includeClosedHint'));
        // The switch's state is the address (D-082): click, then the address and the checked state.
        const all = page.waitForResponse((response) => {
          const url = new URL(response.url());
          return url.pathname === '/api/v1/dashboard/my-tasks' && !url.searchParams.has('statusCategory');
        });
        await includeClosed.click();
        expect((await all).status()).toBe(200);
        await expect(page).toHaveURL('/my-tasks?includeClosed=true');
        await expect(includeClosed).toBeChecked();
        await expect(myTaskRows.getByRole('rowheader')).toHaveText([dentist, title, open]);
        const doneDue = dueCellOf(title);
        await expect(doneDue).toContainText(await shownDate(page, DUE_DATE, lang));
        await expect(doneDue).not.toContainText(t('task:dueSoon'));
        await expect(doneDue).not.toContainText(t('task:overdue'));
        await expect(
          myTaskRows.filter({ has: page.getByRole('rowheader', { name: title, exact: true }) }),
        ).toContainText(done);
        await expect(page.getByText(t('dashboard:myTasks.total', { count: 3 }), { exact: true })).toBeVisible();
        expect((await myTasks(page.request)).items.map((task) => task.id)).toEqual([dentistId, taskId, openId]);
        await checkScreen(page, 'my tasks with done and cancelled');
      });

      await test.step('the dashboard lists it among my tasks due soon, and counts it', async () => {
        await nav.getByRole('link', { name: t('nav:items.dashboard'), exact: true }).click();
        await expect(page).toHaveURL('/');
        const dueSoonRegion = page.getByRole('region', { name: t('dashboard:dueSoon.title'), exact: true });
        const rows = dueSoonRegion
          .getByRole('table', { name: t('dashboard:dueSoon.tableCaption'), exact: true })
          .getByRole('row')
          .filter({ has: page.getByRole('rowheader') });
        await expect(rows.getByRole('rowheader')).toHaveText([dentist]);
        const cells = rows.first().getByRole('cell');
        await expect(cells.nth(0)).toHaveText(projectName);
        await expect(cells.nth(1)).toHaveText(defaultStatus);
        await expect(cells.nth(2)).toContainText(await shownDate(page, dueSoonDate, lang));
        await expect(cells.nth(2)).toContainText(t('task:dueSoon'));
        await expect(cells.nth(2).locator('svg'), 'an icon goes with "due soon"').toHaveCount(1);
        await expect(dueSoonRegion.getByText(t('dashboard:dueSoon.total', { count: 1 }), { exact: true })).toBeVisible();

        // My counts as the server gives them: the two open to-dos, the done one, one due soon, none overdue.
        const summary = page.getByRole('region', { name: t('dashboard:summary.title'), exact: true });
        const overview = await dashboardOverview(page.request);
        expect(overview.myTasks).toMatchObject({
          total: 3,
          notStarted: 2,
          inProgress: 0,
          done: 1,
          cancelled: 0,
          overdue: 0,
          dueSoon: 1,
        });
        await expect(summary.getByRole('definition')).toHaveText(
          (['total', 'notStarted', 'inProgress', 'done', 'cancelled', 'overdue', 'dueSoon'] as const).map((field) =>
            String(overview.myTasks[field]),
          ),
        );
        await checkScreen(page, 'dashboard with a to-do due soon');

        // The same task model (D-014): the personal project's task, mine, due soon by the server's judgement.
        const dueSoon = await myTasks(page.request, 'dueSoon=true');
        expect(dueSoon.items.map((task) => task.id)).toEqual([dentistId]);
        expect(dueSoon.items[0]).toMatchObject({
          projectId,
          project: { id: projectId, workspaceId: me.personalWorkspaceId },
          assigneeId: me.id,
          dueDate: dueSoonDate,
          dueSoon: true,
          overdue: false,
        });
      });
    },
  );
});
