/**
 * E2E-06 Task 생성 및 담당자 지정 (testing-strategy §5.4) — AC-043, AC-181 (D-017, D-020, D-009). Korean and, tagged `@en`,
 * English. Phase 3 steps only: the required custom field step (empty → error → filled) is added in Phase 4.
 */
import type { Locator, Page } from '@playwright/test';

import {
  addProjectMember,
  addWorkspaceMember,
  apiWriteProblem,
  createProject,
  createTeamWorkspace,
  getTask,
  newAccount,
  projectMembers,
  register,
  type ProjectMember,
  type TestAccount,
  workflowStatuses,
} from './support/api';
import { checkScreen, expect, test } from './support/fixtures';
import { apiResponseTo, statusNameIn } from './support/ui';

/** Fixed calendar dates (§3.2). */
const START_DATE = '2099-06-10';
const DUE_DATE = '2099-06-15';

/** How a person is offered in a member picker (src/features/workspaces/member-label.ts): names are not unique. */
function optionLabel(member: Pick<ProjectMember, 'displayName' | 'email'> | TestAccount): string {
  return `${member.displayName} (${member.email})`;
}

/** The options of the combobox's dropdown, opened (Mantine renders it in a portal, one open at a time). */
async function openOptions(page: Page, combobox: Locator): Promise<Locator> {
  await combobox.click();
  await expect(combobox).toHaveAttribute('aria-expanded', 'true');
  const options = page.getByRole('listbox').getByRole('option');
  await expect(options.first()).toBeVisible();
  return options;
}

test.describe('E2E-06 task and assignee', () => {
  test(
    'E2E-06 creates a task, assigns a member, adds participants, priority, dates and a subtask; a late save conflicts',
    { tag: ['@E2E-06', '@en', '@AC-043', '@AC-181'] },
    async ({ page, openPage, newApi, t, lang, watch }, testInfo) => {
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const manager = newAccount('06', testInfo, lang === 'ko' ? '관리자' : 'Manager');
      const member = newAccount('06', testInfo, lang === 'ko' ? '구성원' : 'Member');
      const viewer = newAccount('06', testInfo, lang === 'ko' ? '열람자' : 'Viewer');
      // The manager uses this browser; the member gets a browser of their own for the concurrent edit.
      const a = await register(page.request, manager, { locale: lang, timeZone });
      const memberPage = await openPage();
      const b = await register(memberPage.request, member, { locale: lang, timeZone });
      const c = await register(await newApi(), viewer, { locale: lang, timeZone });

      const workspace = await createTeamWorkspace(page.request, `E2E-06 ${manager.suffix}`);
      await addWorkspaceMember(page.request, workspace.id, member.email);
      await addWorkspaceMember(page.request, workspace.id, viewer.email);
      const project = await createProject(page.request, {
        workspaceId: workspace.id,
        name: `${lang === 'ko' ? '출시 준비' : 'Launch prep'} ${manager.suffix}`,
      });
      await addProjectMember(page.request, project.id, b.id, 'MEMBER');
      await addProjectMember(page.request, project.id, c.id, 'VIEWER');
      const members = await projectMembers(page.request, project.id);
      expect(members.map((m) => [m.userId, m.role])).toEqual(
        expect.arrayContaining([
          [a.id, 'MANAGER'],
          [b.id, 'MEMBER'],
          [c.id, 'VIEWER'],
        ]),
      );
      // Assignees: explicit MANAGER/MEMBER only (D-020); participants: every explicit member, any role.
      const assignable = members.filter((m) => m.role !== 'VIEWER').map(optionLabel);
      const everyone = members.map(optionLabel);
      expect(assignable).not.toContain(optionLabel(viewer));
      expect(everyone).toContain(optionLabel(viewer));
      const statuses = await workflowStatuses(page.request, project.id);
      const defaultStatus = statusNameIn(lang, statuses.find((status) => status.isDefault));

      const title = lang === 'ko' ? `출시 공지 작성 ${manager.suffix}` : `Write the launch note ${manager.suffix}`;
      const subtaskTitle = lang === 'ko' ? `초안 검토 ${manager.suffix}` : `Review the draft ${manager.suffix}`;
      const save = page.getByRole('button', { name: t('common:actions.save'), exact: true });

      await test.step('the project offers "new task" to its manager', async () => {
        await page.goto(`/projects/${project.id}`);
        await expect(page.getByRole('heading', { level: 1, name: project.name })).toBeVisible();
        await checkScreen(page, 'project overview (manager)');
      });

      const taskId = await test.step('the create form offers only managers and members as assignee', async () => {
        await page.getByRole('button', { name: t('task:list.create'), exact: true }).click();
        const dialog = page.getByRole('dialog', { name: t('task:form.createTitle') });
        await expect(dialog).toBeVisible();
        await expect(dialog.getByRole('combobox', { name: t('task:form.status'), exact: true })).toHaveValue(
          defaultStatus,
        );
        const assigneeOptions = await openOptions(
          page,
          dialog.getByRole('combobox', { name: t('task:form.assignee'), exact: true }),
        );
        await expect(assigneeOptions).toHaveText(assignable);
        await page.keyboard.press('Escape');
        await expect(page.getByRole('listbox')).toBeHidden();
        await expect(dialog, 'Escape closes the dropdown, not the dialog').toBeVisible();
        await dialog.getByRole('textbox', { name: t('task:form.title'), exact: true }).fill(title);
        await checkScreen(page, 'new task dialog');

        const created = await apiResponseTo(page, 'POST', `/api/v1/projects/${project.id}/tasks`, () =>
          dialog.getByRole('button', { name: t('task:form.submit'), exact: true }).click(),
        );
        expect(created.status()).toBe(201);
        const id = ((await created.json()) as { id: string }).id;
        await expect(page.getByRole('alert').filter({ hasText: t('task:form.created', { title }) })).toBeVisible();
        await expect(page).toHaveURL(`/tasks/${id}`);
        await expect(page.getByRole('heading', { level: 1, name: title })).toBeVisible();
        return id;
      });

      await test.step('assign the member, set priority and dates on the task page', async () => {
        await checkScreen(page, 'task details (manager)');
        const assignee = page.getByRole('combobox', { name: t('task:form.assignee'), exact: true });
        await expect(assignee).toHaveValue('');
        const options = await openOptions(page, assignee);
        await expect(options, 'the viewer is not offered as assignee').toHaveText(assignable);
        await page.getByRole('option', { name: optionLabel(member), exact: true }).click();
        await expect(assignee).toHaveValue(optionLabel(member));

        const priority = page.getByRole('combobox', { name: t('task:form.priority'), exact: true });
        await priority.click();
        await page.getByRole('option', { name: t('task:priority.HIGH'), exact: true }).click();
        await page.getByLabel(t('task:form.startDate'), { exact: true }).fill(START_DATE);
        await page.getByLabel(t('task:form.dueDate'), { exact: true }).fill(DUE_DATE);
        const saved = await apiResponseTo(page, 'PATCH', `/api/v1/tasks/${taskId}`, () => save.click());
        expect(saved.status()).toBe(200);
        await expect(page.getByRole('alert').filter({ hasText: t('task:detail.saved') })).toBeVisible();

        expect(await getTask(page.request, taskId)).toMatchObject({
          assigneeId: b.id,
          assignee: { id: b.id, displayName: member.displayName },
          priority: 'HIGH',
          startDate: START_DATE,
          dueDate: DUE_DATE,
        });
      });

      await test.step('participants: any member, the viewer included, each at most once', async () => {
        await page.getByRole('button', { name: t('task:participants.edit') }).click();
        const dialog = page.getByRole('dialog', { name: t('task:participants.dialogTitle') });
        await expect(dialog).toBeVisible();
        const input = dialog.getByRole('combobox', { name: t('task:form.participants') });
        const options = await openOptions(page, input);
        await expect(options).toHaveText(everyone);
        await page.getByRole('option', { name: optionLabel(member), exact: true }).click();
        await page.getByRole('option', { name: optionLabel(viewer), exact: true }).click();
        // A chosen person is marked as chosen rather than offered again (no second entry for the same person).
        await expect(page.getByRole('option', { name: optionLabel(member), exact: true })).toHaveAttribute(
          'aria-selected',
          'true',
        );
        await page.keyboard.press('Escape');
        await expect(dialog).toBeVisible();
        await checkScreen(page, 'participants dialog');
        const saved = await apiResponseTo(page, 'PUT', `/api/v1/tasks/${taskId}/participants`, () =>
          dialog.getByRole('button', { name: t('common:actions.save'), exact: true }).click(),
        );
        expect(saved.status()).toBe(200);
        await expect(dialog).toBeHidden();
        await expect(page.getByRole('alert').filter({ hasText: t('task:participants.saved') })).toBeVisible();
        const list = page.getByRole('region', { name: t('task:participants.title') }).getByRole('listitem');
        await expect(list).toHaveText([member.displayName, viewer.displayName].sort((x, y) => x.localeCompare(y)));

        const task = await getTask(page.request, taskId);
        expect(new Set(task.participantIds)).toEqual(new Set([b.id, c.id]));
        expect(task.participantIds).toHaveLength(2);
      });

      await test.step('the server refuses what the screen does not offer: a viewer as assignee, a duplicate', async () => {
        const before = await getTask(page.request, taskId);
        const asViewer = await apiWriteProblem(
          page.request,
          'PATCH',
          `/tasks/${taskId}`,
          { version: before.version, assigneeId: c.id },
          422,
        );
        expect(asViewer.code).toBe('ASSIGNEE_NOT_ALLOWED');
        const duplicate = await apiWriteProblem(
          page.request,
          'PUT',
          `/tasks/${taskId}/participants`,
          { version: before.version, participantIds: [b.id, b.id] },
          400,
        );
        expect(duplicate.code).toBe('VALIDATION_FAILED');
        const after = await getTask(page.request, taskId);
        expect({ version: after.version, assigneeId: after.assigneeId, participants: after.participantIds }).toEqual({
          version: before.version,
          assigneeId: b.id,
          participants: before.participantIds,
        });
      });

      const subtaskId = await test.step('add a subtask', async () => {
        const subtasks = page.getByRole('region', { name: t('task:subtasks.title') });
        await subtasks.getByRole('button', { name: t('task:subtasks.add') }).click();
        const dialog = page.getByRole('dialog', { name: t('task:form.createSubtaskTitle') });
        await expect(dialog).toContainText(t('task:parentLabel', { title }));
        await dialog.getByRole('textbox', { name: t('task:form.title'), exact: true }).fill(subtaskTitle);
        const created = await apiResponseTo(page, 'POST', `/api/v1/projects/${project.id}/tasks`, () =>
          dialog.getByRole('button', { name: t('task:form.submit'), exact: true }).click(),
        );
        expect(created.status()).toBe(201);
        await expect(
          page.getByRole('alert').filter({ hasText: t('task:form.subtaskCreated', { title: subtaskTitle }) }),
        ).toBeVisible();
        await expect(
          subtasks.getByRole('table', { name: t('task:subtasks.tableCaption') }).getByRole('row').filter({
            hasText: subtaskTitle,
          }),
        ).toBeVisible();
        return ((await created.json()) as { id: string }).id;
      });

      await test.step('a subtask cannot have subtasks (depth 1): no such control, and the server refuses', async () => {
        await page.getByRole('link', { name: subtaskTitle, exact: true }).click();
        await expect(page).toHaveURL(`/tasks/${subtaskId}`);
        await expect(page.getByRole('heading', { level: 1, name: subtaskTitle })).toBeVisible();
        await expect(page.getByText(t('task:subtasks.depthNote'))).toBeVisible();
        await expect(page.getByRole('region', { name: t('task:subtasks.title') })).toHaveCount(0);
        await expect(page.getByRole('button', { name: t('task:subtasks.add') })).toHaveCount(0);
        await checkScreen(page, 'subtask details');

        const nested = await apiWriteProblem(
          page.request,
          'POST',
          `/projects/${project.id}/tasks`,
          { title: `${subtaskTitle} 2`, parentTaskId: subtaskId },
          422,
        );
        expect(nested.code).toBe('INVALID_PARENT_TASK');
      });

      await test.step('the API has what the screens showed', async () => {
        const task = await getTask(page.request, taskId);
        expect(task).toMatchObject({
          projectId: project.id,
          parentTaskId: null,
          title,
          assigneeId: b.id,
          priority: 'HIGH',
          startDate: START_DATE,
          dueDate: DUE_DATE,
          subtaskCount: 1,
        });
        expect(task.subtasks.map((subtask) => [subtask.id, subtask.title, subtask.parentTaskId])).toEqual([
          [subtaskId, subtaskTitle, taskId],
        ]);
        expect(task.participants.map((participant) => participant.id).sort()).toEqual([b.id, c.id].sort());
        expect((await getTask(page.request, subtaskId)).subtasks).toEqual([]);
      });

      await test.step('two people edit at once: the later save is told, and can re-apply on the latest', async () => {
        const memberTitle = `${title} (v2)`;
        await page.goto(`/tasks/${taskId}`);
        await expect(page.getByRole('heading', { level: 1, name: title })).toBeVisible();
        // The manager starts an edit…
        const priority = page.getByRole('combobox', { name: t('task:form.priority'), exact: true });
        await priority.click();
        await page.getByRole('option', { name: t('task:priority.URGENT'), exact: true }).click();
        // …while the member renames the task and saves first.
        await memberPage.goto(`/tasks/${taskId}`);
        const memberTitleInput = memberPage.getByRole('textbox', { name: t('task:form.title'), exact: true });
        await expect(memberTitleInput).toHaveValue(title);
        await memberTitleInput.fill(memberTitle);
        const memberSave = await apiResponseTo(memberPage, 'PATCH', `/api/v1/tasks/${taskId}`, () =>
          memberPage.getByRole('button', { name: t('common:actions.save'), exact: true }).click(),
        );
        expect(memberSave.status()).toBe(200);

        watch.allowApiError('PATCH', new RegExp(`^/api/v1/tasks/${taskId}$`), 409);
        const late = await apiResponseTo(page, 'PATCH', `/api/v1/tasks/${taskId}`, () => save.click());
        expect(late.status(), 'the stale version is refused, not silently written (D-009)').toBe(409);
        const conflict = page.getByRole('dialog', { name: t('common:conflict.title') });
        await expect(conflict).toContainText(t('common:conflict.description'));
        // The latest version is on screen before the choice.
        await expect(page.getByRole('heading', { level: 1, name: memberTitle })).toBeVisible();
        await checkScreen(page, 'conflict dialog');
        const reapplied = await apiResponseTo(page, 'PATCH', `/api/v1/tasks/${taskId}`, () =>
          conflict.getByRole('button', { name: t('common:conflict.reapply') }).click(),
        );
        expect(reapplied.status()).toBe(200);
        await expect(conflict).toBeHidden();
        await expect(page.getByRole('textbox', { name: t('task:form.title'), exact: true })).toHaveValue(memberTitle);
        await expect(priority).toHaveValue(t('task:priority.URGENT'));

        // Both changes are kept: the member's title and the manager's priority.
        expect(await getTask(page.request, taskId)).toMatchObject({ title: memberTitle, priority: 'URGENT' });
      });
    },
  );
});
