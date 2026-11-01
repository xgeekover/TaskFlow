/**
 * E2E-02 개인 워크스페이스에서 Todo 생성 (testing-strategy §5.4) — AC-041 (FR-042, D-014). Korean and, tagged `@en`, English.
 * Phase 3 steps, then Phase 5: on the task list a second to-do stays open and the status filter "done" shows only the
 * completed one — in the address, so a reload or the same address opened anew shows the same (FR-082·084, AC-087).
 * "My tasks" (Phase 7) is added later.
 */
import {
  apiGet,
  getProject,
  getTask,
  newAccount,
  projectTasks,
  register,
  workflowStatuses,
  workspaceProjects,
} from './support/api';
import { checkScreen, expect, test } from './support/fixtures';
import { apiResponseTo, openOptions, shownDate, shownDateTime, statusNameIn } from './support/ui';

/** A fixed calendar date far from "today", so no overdue/due-soon flag depends on the day of the run (§3.2). */
const DUE_DATE = '2099-06-15';

test.describe('E2E-02 personal to-do', () => {
  test(
    'E2E-02 adds a to-do in the personal workspace, gives it a due date and completes it; the list filter for done stays in the address',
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
      const rows = taskTable.getByRole('row').filter({ has: page.getByRole('rowheader') });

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
        await expect(taskTable.getByRole('link', { name: open, exact: true })).toHaveCount(0);
        await expect(page.getByText(t('task:list.total', { count: 1 }), { exact: true })).toBeVisible();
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
    },
  );
});
