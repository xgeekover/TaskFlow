/**
 * E2E-06 Task 생성 및 담당자 지정 (testing-strategy §5.4) — AC-043, AC-170, AC-181 (D-017, D-020, D-009, D-021, D-060).
 * Korean and, tagged `@en`, English.
 *
 * Four tests (D-142): the create form and its required field; a field made required while the form is open, then the
 * task created; the task page (assignee, priority, dates, participants, refusals, subtasks to the third level and the
 * API cross-check); two people editing at once. Every test builds its project through the API — the last two also
 * their task, with the required values — and registers its accounts at once, each in a request context of its own, so
 * no test comes near the 60 s budget under load (D-105: 30 s or less when quiet).
 *
 * Phase 4 step (required custom field — empty → error → filled): the project has a required TEXT field and a NUMBER
 * field. The create form refuses the empty required field at that field and sends nothing (the screen checks first, so
 * the server's 422 `CUSTOM_FIELD_REQUIRED` is asserted with the API helper, by key path — D-060). Where the server's
 * refusal does reach the screen — a field made required after the form was opened — it is shown at that field, with
 * everything typed kept. Filled in, the task is created with both values (AC-043).
 */
import type { APIRequestContext, Page, TestInfo } from '@playwright/test';

import {
  addProjectMember,
  addWorkspaceMember,
  apiPatch,
  apiWriteProblem,
  createCustomField,
  createProject,
  createTask,
  createTeamWorkspace,
  type CurrentUser,
  type CustomFieldDefinition,
  getTask,
  newAccount,
  type Problem,
  type Project,
  projectMembers,
  projectTasks,
  register,
  type ProjectMember,
  type TestAccount,
  type Workspace,
  workflowStatuses,
} from './support/api';
import { checkScreen, expect, test, type Translate } from './support/fixtures';
import type { Language } from './support/i18n';
import { apiResponseTo, containing, openOptions, requestsDuring, statusNameIn } from './support/ui';

/** Fixed calendar dates (§3.2). */
const START_DATE = '2099-06-10';
const DUE_DATE = '2099-06-15';
/** AC-043: the task starts with 5 story points. */
const POINTS = 5;

/** How a person is offered in a member picker (src/features/workspaces/member-label.ts): names are not unique. */
function optionLabel(member: Pick<ProjectMember, 'displayName' | 'email'> | TestAccount): string {
  return `${member.displayName} (${member.email})`;
}

/** `fieldErrors` without the English developer message: what the screen maps (D-060). */
function placesOf(problem: Problem): { field: string | null; code: string }[] {
  return problem.fieldErrors.map(({ field, code }) => ({ field, code }));
}

/** The run's people: the manager (this browser), a member and a viewer, named in the run's language. */
function people(testInfo: TestInfo, lang: Language) {
  return {
    manager: newAccount('06', testInfo, lang === 'ko' ? '관리자' : 'Manager'),
    member: newAccount('06', testInfo, lang === 'ko' ? '구성원' : 'Member'),
    viewer: newAccount('06', testInfo, lang === 'ko' ? '열람자' : 'Viewer'),
  };
}

/** Where every account of a test lives: the run's language and browser time zone. */
function whereOf(testInfo: TestInfo, lang: Language): { locale: Language; timeZone: string } {
  return { locale: lang, timeZone: testInfo.project.use.timezoneId ?? 'Asia/Seoul' };
}

interface Setup {
  workspace: Workspace;
  project: Project;
  noteField: CustomFieldDefinition;
  pointsField: CustomFieldDefinition;
}

/**
 * The project a test starts from, made by the manager through the API: a team workspace, the given people as explicit
 * project members, and the project's custom fields (made on the settings screen in E2E-05; here the data only) — the
 * note required, the points required only with `pointsRequired`.
 */
async function projectWithFields(
  request: APIRequestContext,
  lang: Language,
  manager: TestAccount,
  members: readonly (readonly [TestAccount, CurrentUser, 'MEMBER' | 'VIEWER'])[],
  pointsRequired: boolean,
): Promise<Setup> {
  const workspace = await createTeamWorkspace(request, `E2E-06 ${manager.suffix}`);
  for (const [account] of members) {
    await addWorkspaceMember(request, workspace.id, account.email);
  }
  const project = await createProject(request, {
    workspaceId: workspace.id,
    name: `${lang === 'ko' ? '출시 준비' : 'Launch prep'} ${manager.suffix}`,
  });
  for (const [, user, role] of members) {
    await addProjectMember(request, project.id, user.id, role);
  }
  const noteField = await createCustomField(request, project.id, {
    fieldKey: 'customer_note',
    name: lang === 'ko' ? '고객 공지 문구' : 'Customer note',
    fieldType: 'TEXT',
    required: true,
  });
  const pointsField = await createCustomField(request, project.id, {
    fieldKey: 'story_points',
    name: lang === 'ko' ? '스토리 포인트' : 'Story points',
    fieldType: 'NUMBER',
    ...(pointsRequired ? { required: true } : {}),
  });
  return { workspace, project, noteField, pointsField };
}

/** The names and texts of a run (every one carries the manager's unique suffix). */
function texts(lang: Language, manager: TestAccount) {
  return {
    title: lang === 'ko' ? `출시 공지 작성 ${manager.suffix}` : `Write the launch note ${manager.suffix}`,
    note: lang === 'ko' ? `금요일 오전에 고객에게 보냅니다 ${manager.suffix}` : `Goes out on Friday morning ${manager.suffix}`,
    subtaskTitle: lang === 'ko' ? `초안 검토 ${manager.suffix}` : `Review the draft ${manager.suffix}`,
    subtaskNote: lang === 'ko' ? `초안은 내부용입니다 ${manager.suffix}` : `The draft is internal ${manager.suffix}`,
  };
}

/** The create dialog and its fields, as the manager's browser shows them. */
function createForm(page: Page, t: Translate, { noteField, pointsField }: Setup) {
  const dialog = page.getByRole('dialog', { name: t('task:form.createTitle') });
  const customGroup = dialog.getByRole('group', { name: t('customField:values.legend') });
  return {
    dialog,
    customGroup,
    titleInput: dialog.getByRole('textbox', { name: t('task:form.title'), exact: true }),
    noteInput: customGroup.getByRole('textbox', { name: noteField.name, exact: true }),
    pointsInput: customGroup.getByRole('textbox', { name: pointsField.name, exact: true }),
    create: dialog.getByRole('button', { name: t('task:form.submit'), exact: true }),
  };
}

/** Opens the project as its manager and the create form. */
async function openCreateForm(page: Page, t: Translate, project: Project, form: ReturnType<typeof createForm>) {
  await page.goto(`/projects/${project.id}`);
  await expect(page.getByRole('heading', { level: 1, name: project.name })).toBeVisible();
  await page.getByRole('button', { name: t('task:list.create'), exact: true }).click();
  await expect(form.dialog).toBeVisible();
}

test.describe('E2E-06 task and assignee', () => {
  test(
    'E2E-06 the create form offers only managers and members as assignee and refuses the required custom field left empty, as does the server',
    { tag: ['@E2E-06', '@en', '@AC-043', '@AC-170', '@AC-181'] },
    async ({ page, newApi, t, lang }, testInfo) => {
      const { manager, member, viewer } = people(testInfo, lang);
      const [apiB, apiC] = await Promise.all([newApi(), newApi()]);
      const where = whereOf(testInfo, lang);
      // Registered at once, each in a request context of its own (one cookie jar = one signed-in user): the
      // password hashing of the registrations overlaps instead of adding up.
      const [a, b, c] = await Promise.all([
        register(page.request, manager, where),
        register(apiB, member, where),
        register(apiC, viewer, where),
      ]);
      const setup = await projectWithFields(
        page.request,
        lang,
        manager,
        [
          [member, b, 'MEMBER'],
          [viewer, c, 'VIEWER'],
        ],
        false,
      );
      const { project, noteField, pointsField } = setup;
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
      expect(assignable).not.toContain(optionLabel(viewer));
      expect(members.map(optionLabel)).toContain(optionLabel(viewer));
      const statuses = await workflowStatuses(page.request, project.id);
      const defaultStatus = statusNameIn(lang, statuses.find((status) => status.isDefault));
      expect([noteField.required, pointsField.required], 'the note is required, the points are not (yet)').toEqual([
        true,
        false,
      ]);
      const { title, note } = texts(lang, manager);
      const tasksPath = `/api/v1/projects/${project.id}/tasks`;
      const { dialog, customGroup, titleInput, noteInput, pointsInput, create } = createForm(page, t, setup);

      await test.step('the project offers "new task" to its manager', async () => {
        await page.goto(`/projects/${project.id}`);
        await expect(page.getByRole('heading', { level: 1, name: project.name })).toBeVisible();
        await checkScreen(page, 'project overview (manager)');
      });

      await test.step('the create form offers only managers and members as assignee, and the custom fields apart', async () => {
        await page.getByRole('button', { name: t('task:list.create'), exact: true }).click();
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
        // The project's fields in a group of their own, apart from the basic fields (FR-161, SCR-14).
        await expect(noteInput).toHaveAttribute('required');
        await expect(pointsInput).not.toHaveAttribute('required');
        await expect(customGroup.getByRole('textbox', { name: t('task:form.title'), exact: true })).toHaveCount(0);
        await titleInput.fill(title);
        await checkScreen(page, 'new task dialog');
      });

      await test.step('the required custom field left empty: refused at that field, nothing sent (AC-170)', async () => {
        const sent = await requestsDuring(
          page,
          'POST',
          tasksPath,
          () => create.click(),
          () => expect(noteInput).toHaveAttribute('aria-invalid', 'true'),
        );
        expect(sent, 'the screen checks before sending').toEqual([]);
        await expect(noteInput).toHaveAccessibleDescription(containing(t('validation:customFieldRequired')));
        await expect(noteInput, 'the field with the error takes the focus (NFR-083)').toBeFocused();
        await expect(pointsInput).not.toHaveAttribute('aria-invalid', 'true');
        await expect(titleInput, 'what was typed stays').toHaveValue(title);
        await checkScreen(page, 'new task dialog, a required field left empty');
        // Filled in, the field's error goes (empty → error → filled). Typing sends nothing, so the server step below
        // is the same either way.
        await noteInput.fill(note);
        await expect(noteInput).not.toHaveAttribute('aria-invalid', 'true');
        await expect(noteInput).not.toHaveAccessibleDescription(containing(t('validation:customFieldRequired')));
      });

      await test.step('the server refuses it as well: 422 CUSTOM_FIELD_REQUIRED at the field key (AC-170, D-060)', async () => {
        // Left out, and sent as null: both leave the required field without a value. Nothing is created.
        for (const customFieldValues of [undefined, [{ fieldId: noteField.id, fieldType: 'TEXT', value: null }]]) {
          const refused = await apiWriteProblem(
            page.request,
            'POST',
            `/projects/${project.id}/tasks`,
            { title, ...(customFieldValues ? { customFieldValues } : {}) },
            422,
          );
          expect(refused.code).toBe('CUSTOM_FIELD_REQUIRED');
          expect(placesOf(refused)).toEqual([{ field: 'customFieldValues.customer_note', code: 'REQUIRED' }]);
        }
        expect(await projectTasks(page.request, project.id)).toEqual([]);
      });
    },
  );

  test(
    'E2E-06 a field made required while the form is open is refused by the server at that field; filled in, the task is created with its values',
    { tag: ['@E2E-06', '@en', '@AC-043', '@AC-170', '@AC-181'] },
    async ({ page, t, lang, watch }, testInfo) => {
      const { manager } = people(testInfo, lang);
      const where = whereOf(testInfo, lang);
      await register(page.request, manager, where);
      const setup = await projectWithFields(page.request, lang, manager, [], false);
      const { project, noteField, pointsField } = setup;
      expect([noteField.required, pointsField.required], 'the note is required, the points are not (yet)').toEqual([
        true,
        false,
      ]);
      const { title, note } = texts(lang, manager);
      const tasksPath = `/api/v1/projects/${project.id}/tasks`;
      const form = createForm(page, t, setup);
      const { titleInput, noteInput, pointsInput, create } = form;
      // Before: the state the unsplit flow had reached at this point — the form open, with the title typed (the form
      // itself and its refusal of the empty required field are checked in the create-form test).
      await openCreateForm(page, t, project, form);
      await titleInput.fill(title);

      await test.step('a field made required while the form is open: the server refuses, the screen says so at that field', async () => {
        await noteInput.fill(note);
        // A fresh form: the note was never refused here (that its error goes once filled is checked in the create-form
        // test), so this only shows the form starts the server round clean.
        await expect(noteInput).not.toHaveAttribute('aria-invalid', 'true');
        // Meanwhile a manager makes the points required (the settings screen is E2E-05). The open form does not know yet.
        await apiPatch(page.request, `/custom-fields/${pointsField.id}`, { version: pointsField.version, required: true });
        watch.allowApiError('POST', new RegExp(`^${tasksPath}$`), 422);
        const refused = await apiResponseTo(page, 'POST', tasksPath, () => create.click());
        expect(refused.status()).toBe(422);
        const problem = (await refused.json()) as Problem;
        expect({ code: problem.code, places: placesOf(problem) }).toEqual({
          code: 'CUSTOM_FIELD_REQUIRED',
          places: [{ field: 'customFieldValues.story_points', code: 'REQUIRED' }],
        });
        await expect(pointsInput).toHaveAttribute('aria-invalid', 'true');
        await expect(pointsInput).toHaveAccessibleDescription(containing(t('validation:customFieldRequired')));
        await expect(pointsInput).toBeFocused();
        // The form loaded the definitions again: the field is now asked for as required (D-060).
        await expect(pointsInput).toHaveAttribute('required');
        // Nothing typed is lost (AC-170).
        await expect(titleInput).toHaveValue(title);
        await expect(noteInput).toHaveValue(note);
        await expect(page.getByRole('alert').filter({ hasText: t('customField:values.groupError') })).toHaveCount(0);
        await checkScreen(page, 'new task dialog, refused by the server');
        expect(await projectTasks(page.request, project.id)).toEqual([]);
      });

      await test.step('filled in, the task is created with its custom field values (AC-043)', async () => {
        await pointsInput.fill(String(POINTS));
        const created = await apiResponseTo(page, 'POST', tasksPath, () => create.click());
        expect(created.status()).toBe(201);
        const id = ((await created.json()) as { id: string }).id;
        await expect(page.getByRole('alert').filter({ hasText: t('task:form.created', { title }) })).toBeVisible();
        await expect(page).toHaveURL(`/tasks/${id}`);
        await expect(page.getByRole('heading', { level: 1, name: title })).toBeVisible();
        // The task page shows them in a region of their own (SCR-14).
        const region = page.getByRole('region', { name: t('task:detail.customFieldsTitle') });
        await expect(region.getByRole('textbox', { name: noteField.name, exact: true })).toHaveValue(note);
        await expect(region.getByRole('textbox', { name: pointsField.name, exact: true })).toHaveValue(String(POINTS));

        const task = await getTask(page.request, id);
        expect(task).toMatchObject({
          title,
          version: 0,
          customFieldValues: [
            { fieldId: noteField.id, fieldKey: 'customer_note', fieldType: 'TEXT', value: note },
            { fieldId: pointsField.id, fieldKey: 'story_points', fieldType: 'NUMBER', value: POINTS },
          ],
        });
        expect([task.createdAt, task.updatedAt], 'UTC instants (AC-043)').toEqual([
          expect.stringMatching(/Z$/),
          expect.stringMatching(/Z$/),
        ]);
      });
    },
  );

  test(
    'E2E-06 on the task page assigns a member, sets priority and dates, adds participants and a subtask; the server refuses what the screen does not offer',
    { tag: ['@E2E-06', '@en', '@AC-043', '@AC-170', '@AC-181'] },
    async ({ page, newApi, t, lang }, testInfo) => {
      const { manager, member, viewer } = people(testInfo, lang);
      const [apiB, apiC] = await Promise.all([newApi(), newApi()]);
      const where = whereOf(testInfo, lang);
      // Registered at once, each in a request context of its own (one cookie jar = one signed-in user): the
      // password hashing of the registrations overlaps instead of adding up.
      const [, b, c] = await Promise.all([
        register(page.request, manager, where),
        register(apiB, member, where),
        register(apiC, viewer, where),
      ]);
      // Before (through the API): the state the unsplit flow had reached at this point — both fields required and the
      // task created with its values.
      const setup = await projectWithFields(
        page.request,
        lang,
        manager,
        [
          [member, b, 'MEMBER'],
          [viewer, c, 'VIEWER'],
        ],
        true,
      );
      const { workspace, project, noteField, pointsField } = setup;
      const members = await projectMembers(page.request, project.id);
      // Assignees: explicit MANAGER/MEMBER only (D-020); participants: every explicit member, any role.
      const assignable = members.filter((m) => m.role !== 'VIEWER').map(optionLabel);
      const everyone = members.map(optionLabel);
      expect(assignable).not.toContain(optionLabel(viewer));
      expect(everyone).toContain(optionLabel(viewer));
      const { title, note, subtaskTitle, subtaskNote } = texts(lang, manager);
      const save = page.getByRole('button', { name: t('common:actions.save'), exact: true });
      const tasksPath = `/api/v1/projects/${project.id}/tasks`;
      const created = await createTask(page.request, project.id, {
        title,
        customFieldValues: [
          { fieldId: noteField.id, fieldType: 'TEXT', value: note },
          { fieldId: pointsField.id, fieldType: 'NUMBER', value: POINTS },
        ],
      });
      const taskId = created.id;
      await page.goto(`/tasks/${taskId}`);
      await expect(page.getByRole('heading', { level: 1, name: title })).toBeVisible();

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
        const participants = page.getByRole('dialog', { name: t('task:participants.dialogTitle') });
        await expect(participants).toBeVisible();
        const input = participants.getByRole('combobox', { name: t('task:form.participants') });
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
        await expect(participants).toBeVisible();
        await checkScreen(page, 'participants dialog');
        const saved = await apiResponseTo(page, 'PUT', `/api/v1/tasks/${taskId}/participants`, () =>
          participants.getByRole('button', { name: t('common:actions.save'), exact: true }).click(),
        );
        expect(saved.status()).toBe(200);
        await expect(participants).toBeHidden();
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

      // Both fields are required now: a subtask asks for them too.
      const subtaskValues = [
        { fieldId: noteField.id, fieldType: 'TEXT', value: subtaskNote },
        { fieldId: pointsField.id, fieldType: 'NUMBER', value: 1 },
      ] as const;

      const subtaskId = await test.step('add a subtask', async () => {
        const subtasks = page.getByRole('region', { name: t('task:subtasks.title') });
        await subtasks.getByRole('button', { name: t('task:subtasks.add') }).click();
        const subtaskDialog = page.getByRole('dialog', { name: t('task:form.createSubtaskTitle') });
        await expect(subtaskDialog).toContainText(t('task:parentLabel', { title }));
        await subtaskDialog.getByRole('textbox', { name: t('task:form.title'), exact: true }).fill(subtaskTitle);
        const fields = subtaskDialog.getByRole('group', { name: t('customField:values.legend') });
        await expect(fields.getByRole('textbox', { name: pointsField.name, exact: true })).toHaveAttribute('required');
        await fields.getByRole('textbox', { name: noteField.name, exact: true }).fill(subtaskNote);
        await fields.getByRole('textbox', { name: pointsField.name, exact: true }).fill('1');
        const added = await apiResponseTo(page, 'POST', tasksPath, () =>
          subtaskDialog.getByRole('button', { name: t('task:form.submit'), exact: true }).click(),
        );
        expect(added.status()).toBe(201);
        await expect(
          page.getByRole('alert').filter({ hasText: t('task:form.subtaskCreated', { title: subtaskTitle }) }),
        ).toBeVisible();
        await expect(
          subtasks.getByRole('table', { name: t('task:subtasks.tableCaption') }).getByRole('row').filter({
            hasText: subtaskTitle,
          }),
        ).toBeVisible();
        return ((await added.json()) as { id: string }).id;
      });

      const nestedTitle = `${subtaskTitle} 2`;
      const nestedId = await test.step(
        "a subtask's screen has the subtasks region with its add control and the ancestor breadcrumb, and lists a child of the subtask the API created (WBS-09, WBS-04, D-128)",
        async () => {
          await page.getByRole('link', { name: subtaskTitle, exact: true }).click();
          await expect(page).toHaveURL(`/tasks/${subtaskId}`);
          await expect(page.getByRole('heading', { level: 1, name: subtaskTitle })).toBeVisible();
          // Where it is: the workspace, the project, every ancestor root first (`Task.ancestors`), then itself.
          const breadcrumbs = page.getByRole('navigation', { name: t('task:detail.breadcrumbs') });
          await expect(breadcrumbs.getByRole('link')).toHaveText([workspace.name, project.name, title]);
          await expect(breadcrumbs.getByRole('link', { name: title, exact: true })).toHaveAttribute('href', `/tasks/${taskId}`);
          await expect(breadcrumbs.locator('[aria-current="page"]')).toHaveText(subtaskTitle);
          // The child controls at level 2 too (no more "a subtask can't have subtasks" — D-128 replaced D-017).
          const subtasks = page.getByRole('region', { name: t('task:subtasks.title') });
          await expect(subtasks.getByText(t('task:subtasks.empty'))).toBeVisible();
          await expect(subtasks.getByRole('button', { name: t('task:subtasks.add'), exact: true })).toBeEnabled();
          await expect(page.getByText(t('task:subtasks.depthLimit'))).toHaveCount(0);

          // The server takes any task of the project as a parent (up to 5 levels — D-128). With the required values, as
          // for every task of this project. A task with children is a summary: its dates are its children's range,
          // stored and read-only (D-129 — WBS-06). The subtask added above has no dates, so the root's dates were
          // cleared; the third-level task carries the root's old range, which rolls up through the subtask to the root.
          const nested = await createTask(page.request, project.id, {
            title: nestedTitle,
            parentTaskId: subtaskId,
            startDate: START_DATE,
            dueDate: DUE_DATE,
            customFieldValues: [...subtaskValues],
          });
          expect(nested.parentTaskId).toBe(subtaskId);
          // Root first: the top-level task, then the subtask (contract `Task.ancestors`).
          expect(nested.ancestors.map((ancestor) => [ancestor.id, ancestor.title])).toEqual([
            [taskId, title],
            [subtaskId, subtaskTitle],
          ]);

          // The subtask's screen lists it, and is a summary now: its dates read-only, with the reason (D-129).
          await page.reload();
          await expect(page.getByRole('heading', { level: 1, name: subtaskTitle })).toBeVisible();
          const nestedRow = subtasks
            .getByRole('table', { name: t('task:subtasks.tableCaption') })
            .getByRole('row')
            .filter({ hasText: nestedTitle });
          await expect(nestedRow).toHaveCount(1);
          await expect(nestedRow.getByRole('link', { name: nestedTitle, exact: true })).toHaveAttribute(
            'href',
            `/tasks/${nested.id}`,
          );
          await expect(subtasks.getByText(t('task:subtasks.count', { count: 1 }))).toBeVisible();
          const derivedStart = page
            .getByRole('region', { name: t('task:detail.infoTitle') })
            .getByLabel(t('task:form.startDate'), { exact: true });
          await expect(derivedStart).toHaveValue(START_DATE);
          await expect(derivedStart).toHaveAttribute('readonly');
          await expect(derivedStart).toHaveAccessibleDescription(t('task:form.scheduleDerived'));
          await checkScreen(page, 'subtask details');

          // Level 3: both ancestors in the breadcrumb, root first, and still a place to add children.
          await nestedRow.getByRole('link', { name: nestedTitle, exact: true }).click();
          await expect(page).toHaveURL(`/tasks/${nested.id}`);
          await expect(page.getByRole('heading', { level: 1, name: nestedTitle })).toBeVisible();
          await expect(breadcrumbs.getByRole('link')).toHaveText([workspace.name, project.name, title, subtaskTitle]);
          await expect(breadcrumbs.getByRole('link', { name: subtaskTitle, exact: true })).toHaveAttribute(
            'href',
            `/tasks/${subtaskId}`,
          );
          await expect(breadcrumbs.locator('[aria-current="page"]')).toHaveText(nestedTitle);
          await expect(subtasks.getByRole('button', { name: t('task:subtasks.add'), exact: true })).toBeEnabled();
          await checkScreen(page, 'third-level task details');
          return nested.id;
        },
      );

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
        expect(task.customFieldValues.map((value) => [value.fieldKey, value.value])).toEqual([
          ['customer_note', note],
          ['story_points', POINTS],
        ]);
        // `subtaskCount` and `subtasks` are the direct children: the third-level task is the subtask's, not the root's.
        const subtask = await getTask(page.request, subtaskId);
        expect(subtask.ancestors.map((ancestor) => ancestor.id)).toEqual([taskId]);
        // The root's dates above are rolled up from here (D-129): the subtask is a summary too.
        expect({ startDate: subtask.startDate, dueDate: subtask.dueDate }).toEqual({
          startDate: START_DATE,
          dueDate: DUE_DATE,
        });
        expect(subtask.subtaskCount).toBe(1);
        expect(subtask.subtasks.map((child) => [child.id, child.title, child.parentTaskId])).toEqual([
          [nestedId, nestedTitle, subtaskId],
        ]);
        expect(subtask.customFieldValues.map((value) => [value.fieldKey, value.value])).toEqual([
          ['customer_note', subtaskNote],
          ['story_points', 1],
        ]);
      });
    },
  );

  test(
    'E2E-06 two people edit a task at once: the later save conflicts and is re-applied on the latest version',
    { tag: ['@E2E-06', '@en', '@AC-043', '@AC-170', '@AC-181'] },
    async ({ page, openPage, t, lang, watch }, testInfo) => {
      const { manager, member } = people(testInfo, lang);
      // The manager uses this browser; the member gets a browser of their own for the concurrent edit.
      const memberPage = await openPage();
      const where = whereOf(testInfo, lang);
      // Registered at once, each in a request context of its own (one cookie jar = one signed-in user): the
      // password hashing of the registrations overlaps instead of adding up.
      const [, b] = await Promise.all([
        register(page.request, manager, where),
        register(memberPage.request, member, where),
      ]);
      // Before (through the API): the state the unsplit flow had reached at this point — the member in the project and
      // the task with its required values (made on screen in the other tests).
      const { project, noteField, pointsField } = await projectWithFields(
        page.request,
        lang,
        manager,
        [[member, b, 'MEMBER']],
        true,
      );
      const { title, note } = texts(lang, manager);
      const save = page.getByRole('button', { name: t('common:actions.save'), exact: true });
      const { id: taskId } = await createTask(page.request, project.id, {
        title,
        customFieldValues: [
          { fieldId: noteField.id, fieldType: 'TEXT', value: note },
          { fieldId: pointsField.id, fieldType: 'NUMBER', value: POINTS },
        ],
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

        // Both changes are kept: the member's title and the manager's priority — and the field values (D-021: the
        // basic fields' save never sends them).
        expect(await getTask(page.request, taskId)).toMatchObject({
          title: memberTitle,
          priority: 'URGENT',
          customFieldValues: [{ fieldKey: 'customer_note', value: note }, { fieldKey: 'story_points', value: POINTS }],
        });
      });
    },
  );
});
