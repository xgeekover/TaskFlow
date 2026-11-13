/**
 * E2E-05 사용자 정의 필드 생성 (testing-strategy §5.4) — AC-161 (D-021, D-049, D-060, D-062, FR-161~170). Korean and
 * English (every flow runs in both since P8-T13).
 *
 * A manager opens the field settings of a new project from its overview and adds the strategy's fields — TEXT
 * (required), NUMBER (AC-161), DATE, SINGLE_SELECT with three options, USER — plus a DATETIME field: its input is in the
 * account's time zone, which here is not the browser's, so a value converted in the wrong zone would show. Then a key
 * in the wrong format and a key already taken are refused at the key input, key and type cannot change after creation,
 * a field moves up (by keyboard), and a task gets a value for every field. Archiving an option: it is no longer offered
 * (by mouse or keyboard), while the task that holds it keeps showing it — and keeps it when its other values are saved.
 * Archiving a field: it leaves the task forms and the task's values, the value is kept, and restoring the field brings
 * it back. What the screen refuses before sending (the key format) or never offers (a key or type change, an archived
 * option) is also sent with the API helper: the server must refuse it as well.
 */
import type { Locator, Page } from '@playwright/test';

import {
  addProjectMember,
  addWorkspaceMember,
  apiWriteProblem,
  createProject,
  createTeamWorkspace,
  type CustomFieldDefinition,
  customFields,
  getTask,
  newAccount,
  type Problem,
  projectMembers,
  projectTasks,
  register,
} from './support/api';
import { checkScreen, expect, test, type Translate } from './support/fixtures';
import { apiResponseTo, containing, openOptions, requestsDuring } from './support/ui';

/**
 * The account's time zone (D-007): not the browser's (`Asia/Seoul` in the `ko` project, `America/New_York` in `en`)
 * and without daylight saving —
 * 09:30 there is 04:00 UTC, while in Seoul it would be 00:30 UTC.
 */
const ACCOUNT_TIME_ZONE = 'Asia/Kolkata';
/** Fixed values far from any boundary (§3.2). */
const REVIEW_DATE = '2099-06-15';
const RELEASE_INPUT = '2099-06-15T09:30';
const RELEASE_INSTANT = '2099-06-15T04:00:00Z';

type FieldType = CustomFieldDefinition['fieldType'];

interface NewField {
  name: string;
  key: string;
  type: FieldType;
  required?: boolean;
  options?: readonly string[];
}

const REQUEST = { name: '고객 요청', key: 'customer_request', type: 'TEXT', required: true } as const;
/** AC-161: `story_points`, "스토리 포인트", NUMBER, not required. */
const POINTS = { name: '스토리 포인트', key: 'story_points', type: 'NUMBER' } as const;
const REVIEW = { name: '검수일', key: 'review_date', type: 'DATE' } as const;
const RELEASE = { name: '배포 시각', key: 'release_at', type: 'DATETIME' } as const;
const STAGE = { name: '단계', key: 'stage', type: 'SINGLE_SELECT', options: ['기획', '개발', '출시'] } as const;
const REVIEWER = { name: '검토자', key: 'reviewer', type: 'USER' } as const;

/** How a person is offered in a member picker (src/features/workspaces/member-label.ts). */
function optionLabel(member: { displayName: string; email: string }): string {
  return `${member.displayName} (${member.email})`;
}

/** `fieldErrors` without the English developer message. */
function placesOf(problem: Problem): { field: string | null; code: string }[] {
  return problem.fieldErrors.map(({ field, code }) => ({ field, code }));
}

/** Fills the "add field" dialog: name, key, type (TEXT is preselected), required, initial options. */
async function fillField(page: Page, t: Translate, dialog: Locator, field: NewField): Promise<void> {
  await dialog.getByRole('textbox', { name: t('customField:form.name'), exact: true }).fill(field.name);
  await dialog.getByRole('textbox', { name: t('customField:form.fieldKey'), exact: true }).fill(field.key);
  const type = dialog.getByRole('combobox', { name: t('customField:form.fieldType'), exact: true });
  if (field.type !== 'TEXT') {
    await type.click();
    await page.getByRole('option', { name: t(`customField:type.${field.type}`), exact: true }).click();
  }
  await expect(type).toHaveValue(t(`customField:type.${field.type}`));
  if (field.required) {
    await dialog.getByRole('checkbox', { name: t('customField:form.required') }).check();
  }
  for (const [index, label] of (field.options ?? []).entries()) {
    await dialog.getByRole('button', { name: t('customField:form.optionAdd'), exact: true }).click();
    await dialog
      .getByRole('textbox', { name: t('customField:form.optionLabel', { number: index + 1 }), exact: true })
      .fill(label);
  }
}

test.describe('E2E-05 custom fields', () => {
  test(
    'E2E-05 a manager adds custom fields of every kind, orders them, archives an option and a field; tasks follow',
    { tag: ['@E2E-05', '@AC-161'] },
    async ({ page, newApi, lang, t, watch }, testInfo) => {
      // Every field kind, ordering and archiving in one flow: ~33 s (ko) / ~31 s (en) of the 60 s budget at normal load; headroom for a loaded machine (P8-FIX-F1 gate 2026-11-14).
      test.slow();
      const managerA = newAccount('05', testInfo, '관리자A');
      const memberB = newAccount('05', testInfo, '구성원B');
      await register(page.request, managerA, { locale: lang, timeZone: ACCOUNT_TIME_ZONE });
      const b = await register(await newApi(), memberB, {
        locale: lang,
        timeZone: testInfo.project.use.timezoneId ?? 'Asia/Seoul',
      });
      const workspace = await createTeamWorkspace(page.request, `E2E-05 팀 ${managerA.suffix}`);
      await addWorkspaceMember(page.request, workspace.id, memberB.email);
      const project = await createProject(page.request, {
        workspaceId: workspace.id,
        name: `E2E-05 고객 지원 ${managerA.suffix}`,
      });
      await addProjectMember(page.request, project.id, b.id, 'MEMBER');
      // The USER field offers the project's explicit members, in the order of `listProjectMembers`.
      const members = (await projectMembers(page.request, project.id)).map(optionLabel);
      expect(members).toEqual(expect.arrayContaining([optionLabel(managerA), optionLabel(memberB)]));

      const fieldsPath = `/api/v1/projects/${project.id}/custom-fields`;
      const settingsPath = `/projects/${project.id}/settings/fields`;
      const settings = page.getByRole('region', { name: t('customField:settings.title'), exact: true });
      const fieldsTable = settings.getByRole('table', { name: t('customField:settings.tableCaption') });
      const rowOf = (name: string) =>
        fieldsTable.getByRole('row').filter({ has: page.getByRole('rowheader', { name, exact: true }) });
      const addDialog = page.getByRole('dialog', { name: t('customField:form.createTitle') });
      const addSubmit = addDialog.getByRole('button', { name: t('customField:form.createSubmit'), exact: true });
      const keyInput = addDialog.getByRole('textbox', { name: t('customField:form.fieldKey'), exact: true });
      const created: Record<string, CustomFieldDefinition> = {};

      /** Adds a field on the settings screen; resolves the definition the server created. */
      const addField = async (field: NewField): Promise<CustomFieldDefinition> => {
        await settings.getByRole('button', { name: t('customField:settings.add'), exact: true }).click();
        await expect(addDialog).toBeVisible();
        await fillField(page, t, addDialog, field);
        const response = await apiResponseTo(page, 'POST', fieldsPath, () => addSubmit.click());
        expect(response.status()).toBe(201);
        await expect(addDialog).toBeHidden();
        await expect(
          page.getByRole('alert').filter({ hasText: t('customField:form.created', { name: field.name }) }),
        ).toBeVisible();
        const definition = (await response.json()) as CustomFieldDefinition;
        created[field.key] = definition;
        return definition;
      };

      /** The row of a field: key, type, required or not, active or archived. */
      const expectRow = async (field: NewField, state: 'Active' | 'Archived') => {
        const cells = rowOf(field.name).getByRole('cell');
        await expect(cells.nth(0)).toHaveText(field.key);
        await expect(cells.nth(1)).toHaveText(t(`customField:type.${field.type}`));
        await expect(cells.nth(2)).toHaveText(
          field.required ? t('customField:settings.required') : t('customField:settings.optional'),
        );
        await expect(cells.nth(3)).toHaveText(t(`customField:settings.state${state}`));
      };

      /** The create dialog of a task, opened from the project; its custom field group. */
      const openCreateDialog = async (): Promise<{ dialog: Locator; group: Locator }> => {
        await page.goto(`/projects/${project.id}`);
        await expect(page.getByRole('heading', { level: 1, name: project.name })).toBeVisible();
        await page.getByRole('button', { name: t('task:list.create'), exact: true }).click();
        const dialog = page.getByRole('dialog', { name: t('task:form.createTitle') });
        await expect(dialog).toBeVisible();
        const group = dialog.getByRole('group', { name: t('customField:values.legend') });
        await expect(group).toBeVisible();
        return { dialog, group };
      };

      await test.step('the manager opens the field settings from the project: there are none yet', async () => {
        await page.goto(`/projects/${project.id}`);
        await expect(page.getByRole('heading', { level: 1, name: project.name })).toBeVisible();
        await page
          .getByRole('navigation', { name: t('project:detail.views') })
          .getByRole('link', { name: t('project:detail.viewFields'), exact: true })
          .click();
        await expect(page).toHaveURL(settingsPath);
        await expect(page.getByRole('heading', { level: 1, name: t('pages:projectFieldSettings.title') })).toBeVisible();
        await expect(settings.getByRole('heading', { name: t('customField:settings.emptyTitle') })).toBeVisible();
        await checkScreen(page, 'custom field settings (none yet)');
        expect(await customFields(page.request, project.id, { includeArchived: true })).toEqual([]);
      });

      await test.step('a required TEXT field', async () => {
        await addField(REQUEST);
        await expectRow(REQUEST, 'Active');
      });

      await test.step('a key in the wrong format is refused at the key input before sending — and by the server', async () => {
        await settings.getByRole('button', { name: t('customField:settings.add'), exact: true }).click();
        await fillField(page, t, addDialog, { ...POINTS, key: 'Story-Points' });
        const sent = await requestsDuring(
          page,
          'POST',
          fieldsPath,
          () => addSubmit.click(),
          () => expect(keyInput).toHaveAttribute('aria-invalid', 'true'),
        );
        expect(sent, 'the screen checks the key before sending').toEqual([]);
        await expect(keyInput).toHaveAccessibleDescription(containing(t('validation:fieldKeyInvalid')));
        await expect(keyInput).toBeFocused();
        await checkScreen(page, 'add field dialog, a key in the wrong format');

        // What a client that skips the screen's check would send (AC-162).
        const refused = await apiWriteProblem(
          page.request,
          'POST',
          `/projects/${project.id}/custom-fields`,
          { fieldKey: 'Story-Points', name: POINTS.name, fieldType: POINTS.type },
          400,
        );
        expect({ code: refused.code, places: placesOf(refused) }).toEqual({
          code: 'VALIDATION_FAILED',
          places: [{ field: 'fieldKey', code: 'INVALID_FORMAT' }],
        });
      });

      await test.step('with a valid key the NUMBER field is added (AC-161)', async () => {
        await keyInput.fill(POINTS.key);
        const response = await apiResponseTo(page, 'POST', fieldsPath, () => addSubmit.click());
        expect(response.status()).toBe(201);
        await expect(addDialog).toBeHidden();
        await expect(
          page.getByRole('alert').filter({ hasText: t('customField:form.created', { name: POINTS.name }) }),
        ).toBeVisible();
        const points = (await response.json()) as CustomFieldDefinition;
        expect(points).toMatchObject({ fieldKey: 'story_points', name: POINTS.name, fieldType: 'NUMBER', required: false });
        expect(points.version).toBe(0);
        created[POINTS.key] = points;
        await expectRow(POINTS, 'Active');
      });

      await test.step('a DATE, a DATETIME, a single choice with three options and a person', async () => {
        await addField(REVIEW);
        await addField(RELEASE);
        const stage = await addField(STAGE);
        expect(stage.options.map((option) => [option.label, option.position, option.archived])).toEqual([
          ['기획', 0, false],
          ['개발', 1, false],
          ['출시', 2, false],
        ]);
        await addField(REVIEWER);
        for (const field of [REVIEW, RELEASE, STAGE, REVIEWER]) {
          await expectRow(field, 'Active');
        }
        await expect(fieldsTable.getByRole('rowheader')).toHaveText([
          REQUEST.name,
          POINTS.name,
          REVIEW.name,
          RELEASE.name,
          STAGE.name,
          REVIEWER.name,
        ]);
        await expect(settings).toContainText(t('customField:settings.total', { active: 6, archived: 0 }));
        await checkScreen(page, 'custom field settings (six fields)');
      });

      await test.step('a key already taken is refused at the key input (409 CUSTOM_FIELD_KEY_DUPLICATE)', async () => {
        await settings.getByRole('button', { name: t('customField:settings.add'), exact: true }).click();
        await fillField(page, t, addDialog, { name: '포인트 사본', key: POINTS.key, type: 'NUMBER' });
        watch.allowApiError('POST', new RegExp(`^${fieldsPath}$`), 409);
        const refused = await apiResponseTo(page, 'POST', fieldsPath, () => addSubmit.click());
        expect(refused.status()).toBe(409);
        const problem = (await refused.json()) as Problem;
        expect({ code: problem.code, places: placesOf(problem) }).toEqual({
          code: 'CUSTOM_FIELD_KEY_DUPLICATE',
          places: [{ field: 'fieldKey', code: 'DUPLICATE' }],
        });
        await expect(keyInput).toHaveAttribute('aria-invalid', 'true');
        await expect(keyInput).toHaveAccessibleDescription(containing(t('apiErrors:code.CUSTOM_FIELD_KEY_DUPLICATE')));
        await expect(keyInput).toBeFocused();
        await checkScreen(page, 'add field dialog, a key already taken');
        await addDialog.getByRole('button', { name: t('common:actions.cancel'), exact: true }).click();
        await expect(addDialog).toBeHidden();
        expect(await customFields(page.request, project.id, { includeArchived: true })).toHaveLength(6);
      });

      await test.step('key and type cannot change after creation: shown as text only — and the server refuses a change', async () => {
        const points = created[POINTS.key];
        if (!points) {
          throw new Error('the NUMBER field was not created');
        }
        await rowOf(POINTS.name)
          .getByRole('button', { name: t('customField:settings.editFor', { name: POINTS.name }) })
          .click();
        const edit = page.getByRole('dialog', { name: t('customField:form.editTitle') });
        await expect(edit).toContainText(`${t('customField:form.fixedKey')} ${POINTS.key}`);
        await expect(edit).toContainText(t('customField:form.fixedType', { type: t('customField:type.NUMBER') }));
        await expect(edit.getByRole('textbox', { name: t('customField:form.fieldKey'), exact: true })).toHaveCount(0);
        await expect(edit.getByRole('combobox', { name: t('customField:form.fieldType'), exact: true })).toHaveCount(0);
        await expect(edit.getByRole('textbox', { name: t('customField:form.name'), exact: true })).toHaveValue(POINTS.name);
        await checkScreen(page, 'edit field dialog');
        await edit.getByRole('button', { name: t('common:actions.cancel'), exact: true }).click();
        await expect(edit).toBeHidden();

        // D-021: the type never changes (values would be lost), nor the key (AC-164).
        for (const change of [{ fieldType: 'TEXT' }, { fieldKey: 'points' }]) {
          const refused = await apiWriteProblem(
            page.request,
            'PATCH',
            `/custom-fields/${points.id}`,
            { version: points.version, ...change },
            400,
          );
          expect({ code: refused.code, places: placesOf(refused) }).toEqual({
            code: 'VALIDATION_FAILED',
            places: [{ field: Object.keys(change)[0] ?? '', code: 'UNKNOWN_FIELD' }],
          });
        }
        const after = (await customFields(page.request, project.id)).find((field) => field.id === points.id);
        expect(after).toMatchObject({ fieldKey: POINTS.key, fieldType: 'NUMBER', version: points.version });
      });

      await test.step('a field moves up, by keyboard: the order is kept and the focus stays on the control', async () => {
        const stage = created[STAGE.key];
        const up = rowOf(STAGE.name).getByRole('button', {
          name: t('customField:settings.moveUpFor', { name: STAGE.name }),
        });
        await up.focus();
        const moved = await apiResponseTo(page, 'PATCH', `/api/v1/custom-fields/${stage?.id ?? ''}`, () =>
          page.keyboard.press('Enter'),
        );
        expect(moved.status()).toBe(200);
        await expect(
          page.getByRole('alert').filter({ hasText: t('customField:settings.moved', { name: STAGE.name, position: 4 }) }),
        ).toBeVisible();
        await expect(fieldsTable.getByRole('rowheader')).toHaveText([
          REQUEST.name,
          POINTS.name,
          REVIEW.name,
          STAGE.name,
          RELEASE.name,
          REVIEWER.name,
        ]);
        await expect(up).toBeFocused();
        expect((await customFields(page.request, project.id)).map((field) => [field.fieldKey, field.position])).toEqual([
          [REQUEST.key, 0],
          [POINTS.key, 1],
          [REVIEW.key, 2],
          [STAGE.key, 3],
          [RELEASE.key, 4],
          [REVIEWER.key, 5],
        ]);
      });

      const title = `E2E-05 로그인 오류 문의 ${managerA.suffix}`;
      const requestText = '로그인 오류의 재현 절차를 정리해 주세요';
      const stageOptions = () => {
        const options = created[STAGE.key]?.options ?? [];
        const byLabel = (label: string) => options.find((option) => option.label === label)?.id ?? '';
        return { planning: byLabel('기획'), building: byLabel('개발'), launch: byLabel('출시') };
      };

      const taskId = await test.step('a task gets a value for every field, in a group apart from the basic fields (AC-161)', async () => {
        const { dialog, group } = await openCreateDialog();
        const request = group.getByRole('textbox', { name: REQUEST.name, exact: true });
        const points = group.getByRole('textbox', { name: POINTS.name, exact: true });
        const review = group.getByLabel(REVIEW.name, { exact: true });
        const release = group.getByLabel(RELEASE.name, { exact: true });
        const stage = group.getByRole('combobox', { name: STAGE.name, exact: true });
        const reviewer = group.getByRole('combobox', { name: REVIEWER.name, exact: true });
        await expect(request).toHaveAttribute('required');
        // AC-161: a number input among the custom fields.
        await expect(points).toHaveAttribute('inputmode', 'decimal');
        await expect(review).toHaveAttribute('type', 'date');
        await expect(release).toHaveAttribute('type', 'datetime-local');
        await expect(release).toHaveAccessibleDescription(
          containing(t('customField:values.dateTimeHint', { timeZone: ACCOUNT_TIME_ZONE })),
        );
        await expect(group.getByRole('textbox', { name: t('task:form.title'), exact: true })).toHaveCount(0);

        await dialog.getByRole('textbox', { name: t('task:form.title'), exact: true }).fill(title);
        await request.fill(requestText);
        await points.fill('3.5');
        await review.fill(REVIEW_DATE);
        await release.fill(RELEASE_INPUT);
        await expect(await openOptions(page, stage)).toHaveText(['기획', '개발', '출시']);
        await page.getByRole('option', { name: '개발', exact: true }).click();
        await expect(stage).toHaveValue('개발');
        await expect(await openOptions(page, reviewer)).toHaveText(members);
        await page.getByRole('option', { name: optionLabel(memberB), exact: true }).click();
        await expect(reviewer).toHaveValue(optionLabel(memberB));
        await checkScreen(page, 'new task dialog with every kind of custom field');

        const response = await apiResponseTo(page, 'POST', `/api/v1/projects/${project.id}/tasks`, () =>
          dialog.getByRole('button', { name: t('task:form.submit'), exact: true }).click(),
        );
        expect(response.status()).toBe(201);
        const id = ((await response.json()) as { id: string }).id;
        await expect(page).toHaveURL(`/tasks/${id}`);
        await expect(page.getByRole('heading', { level: 1, name: title })).toBeVisible();

        // The task page: the same inputs with the stored values, in their own region (SCR-14).
        const region = page.getByRole('region', { name: t('task:detail.customFieldsTitle') });
        await expect(region.getByRole('textbox', { name: REQUEST.name, exact: true })).toHaveValue(requestText);
        await expect(region.getByRole('textbox', { name: POINTS.name, exact: true })).toHaveValue('3.5');
        await expect(region.getByLabel(REVIEW.name, { exact: true })).toHaveValue(REVIEW_DATE);
        await expect(region.getByLabel(RELEASE.name, { exact: true }), 'shown in the account\'s time zone').toHaveValue(
          RELEASE_INPUT,
        );
        await expect(region.getByRole('combobox', { name: STAGE.name, exact: true })).toHaveValue('개발');
        await expect(region.getByRole('combobox', { name: REVIEWER.name, exact: true })).toHaveValue(
          optionLabel(memberB),
        );
        await expect(
          page.getByRole('region', { name: t('task:detail.infoTitle') }).getByRole('textbox', { name: POINTS.name }),
          'not among the basic fields',
        ).toHaveCount(0);
        await checkScreen(page, 'task details with custom field values');

        // Stored as their contract types, in field order (D-062); the time as the UTC instant of 09:30 in Kolkata.
        const task = await getTask(page.request, id);
        expect(task.customFieldValues).toEqual([
          { fieldId: created[REQUEST.key]?.id, fieldKey: REQUEST.key, fieldType: 'TEXT', value: requestText },
          { fieldId: created[POINTS.key]?.id, fieldKey: POINTS.key, fieldType: 'NUMBER', value: 3.5 },
          { fieldId: created[REVIEW.key]?.id, fieldKey: REVIEW.key, fieldType: 'DATE', value: REVIEW_DATE },
          {
            fieldId: created[STAGE.key]?.id,
            fieldKey: STAGE.key,
            fieldType: 'SINGLE_SELECT',
            value: stageOptions().building,
          },
          { fieldId: created[RELEASE.key]?.id, fieldKey: RELEASE.key, fieldType: 'DATETIME', value: RELEASE_INSTANT },
          {
            fieldId: created[REVIEWER.key]?.id,
            fieldKey: REVIEWER.key,
            fieldType: 'USER',
            value: b.id,
            user: expect.objectContaining({ id: b.id, displayName: memberB.displayName }),
          },
        ]);
        return id;
      });

      await test.step('an option is archived: marked in the option list, the field keeps it', async () => {
        await page.goto(settingsPath);
        const toggle = rowOf(STAGE.name).getByRole('button', {
          name: t('customField:settings.optionsFor', { name: STAGE.name }),
        });
        await toggle.click();
        await expect(toggle).toHaveAttribute('aria-expanded', 'true');
        const options = page.getByRole('region', { name: t('customField:options.title', { name: STAGE.name }) });
        const table = options.getByRole('table', { name: t('customField:options.tableCaption', { name: STAGE.name }) });
        await expect(table.getByRole('rowheader')).toHaveText(['기획', '개발', '출시']);
        await options.getByRole('button', { name: t('customField:options.archiveFor', { label: '개발' }) }).click();
        const confirm = page.getByRole('dialog', { name: t('customField:options.archiveTitle') });
        await expect(confirm).toContainText(t('customField:options.archiveConfirm', { label: '개발' }));
        await expect(confirm).toContainText(t('customField:options.archiveConsequences'));
        await checkScreen(page, 'archive option dialog');
        const archived = await apiResponseTo(
          page,
          'POST',
          `/api/v1/custom-field-options/${stageOptions().building}/archive`,
          () => confirm.getByRole('button', { name: t('customField:options.archiveSubmit'), exact: true }).click(),
        );
        expect(archived.status()).toBe(200);
        await expect(page.getByRole('alert').filter({ hasText: t('customField:options.archived', { label: '개발' }) })).toBeVisible();
        // Active options first, the archived one after them, marked as such.
        await expect(table.getByRole('rowheader')).toHaveText(['기획', '출시', '개발']);
        await expect(
          table.getByRole('row').filter({ has: page.getByRole('rowheader', { name: '개발', exact: true }) }),
        ).toContainText(t('customField:options.stateArchived'));
        await checkScreen(page, 'field options with an archived option');

        const stage = (await customFields(page.request, project.id)).find((field) => field.fieldKey === STAGE.key);
        expect(stage?.options.map((option) => [option.label, option.archived])).toEqual([
          ['기획', false],
          ['출시', false],
          ['개발', true],
        ]);
      });

      await test.step('the task that holds the archived option keeps showing it and keeps it when saving its values', async () => {
        await page.goto(`/tasks/${taskId}`);
        const region = page.getByRole('region', { name: t('task:detail.customFieldsTitle') });
        const stage = region.getByRole('combobox', { name: STAGE.name, exact: true });
        await expect(stage).toHaveValue(`개발 ${t('customField:values.archivedOption')}`);
        await expect(stage).toHaveAccessibleDescription(containing(t('customField:values.archivedChoiceHint')));
        // Kept as the value, never offered as a choice (D-021, D-062).
        await expect(await openOptions(page, stage)).toHaveText(['기획', '출시']);
        await page.keyboard.press('Escape');
        await expect(page.getByRole('listbox')).toBeHidden();
        await checkScreen(page, 'task details holding an archived option');

        // Another value changes and is saved on its own ("save field values" — D-021); the archived option stays.
        await region.getByRole('textbox', { name: POINTS.name, exact: true }).fill('8');
        const saved = await apiResponseTo(page, 'PATCH', `/api/v1/tasks/${taskId}`, () =>
          region.getByRole('button', { name: t('customField:values.save'), exact: true }).click(),
        );
        expect(saved.status()).toBe(200);
        await expect(page.getByRole('alert').filter({ hasText: t('customField:values.saved') })).toBeVisible();
        await expect(stage).toHaveValue(`개발 ${t('customField:values.archivedOption')}`);
        const task = await getTask(page.request, taskId);
        expect(task.customFieldValues.map((value) => [value.fieldKey, value.value])).toEqual([
          [REQUEST.key, requestText],
          [POINTS.key, 8],
          [REVIEW.key, REVIEW_DATE],
          [STAGE.key, stageOptions().building],
          [RELEASE.key, RELEASE_INSTANT],
          [REVIEWER.key, b.id],
        ]);
      });

      await test.step('a new task is not offered the archived option, by keyboard either — and the server refuses it (AC-165)', async () => {
        const { dialog, group } = await openCreateDialog();
        const stage = group.getByRole('combobox', { name: STAGE.name, exact: true });
        await stage.focus();
        await page.keyboard.press('ArrowDown');
        await expect(stage).toHaveAttribute('aria-expanded', 'true');
        const offered = page.getByRole('listbox').getByRole('option');
        await expect(offered).toHaveText(['기획', '출시']);
        // Walk the whole list by keyboard (it wraps around): only the offered, active options are ever highlighted.
        const highlighted = new Set<string>();
        for (let step = 0; step < 3; step += 1) {
          await page.keyboard.press('ArrowDown');
          const id = await stage.getAttribute('aria-activedescendant');
          if (!id) {
            continue;
          }
          // Runs in the page; the E2E code is typed without the DOM library, hence the element's shape spelled out.
          const label = await offered.evaluateAll(
            (elements: { id: string; textContent: string | null }[], active: string) =>
              elements.find((element) => element.id === active)?.textContent ?? null,
            id,
          );
          highlighted.add(label ?? `(not an offered option: ${id})`);
        }
        expect([...highlighted].sort()).toEqual(['기획', '출시'].sort());
        await page.keyboard.press('Enter');
        await expect(stage).toHaveValue(/^(기획|출시)$/);
        await dialog.getByRole('button', { name: t('common:actions.cancel'), exact: true }).click();
        await expect(dialog).toBeHidden();

        // A client that ignores the screen: the archived option as a new choice (the only thing wrong with the request).
        const before = await projectTasks(page.request, project.id);
        const refused = await apiWriteProblem(
          page.request,
          'POST',
          `/projects/${project.id}/tasks`,
          {
            title: `${title} (2)`,
            customFieldValues: [
              { fieldId: created[REQUEST.key]?.id, fieldType: 'TEXT', value: requestText },
              { fieldId: created[STAGE.key]?.id, fieldType: 'SINGLE_SELECT', value: stageOptions().building },
            ],
          },
          422,
        );
        expect({ code: refused.code, places: placesOf(refused) }).toEqual({
          code: 'CUSTOM_FIELD_OPTION_INVALID',
          places: [{ field: `customFieldValues.${STAGE.key}`, code: 'INVALID_VALUE' }],
        });
        expect(await projectTasks(page.request, project.id)).toEqual(before);
      });

      await test.step('a field is archived: it leaves the task forms and the task\'s values, the value is kept', async () => {
        const review = created[REVIEW.key];
        await page.goto(settingsPath);
        await rowOf(REVIEW.name)
          .getByRole('button', { name: t('customField:settings.archiveFor', { name: REVIEW.name }) })
          .click();
        const confirm = page.getByRole('dialog', { name: t('customField:settings.archiveTitle') });
        await expect(confirm).toContainText(t('customField:settings.archiveConfirm', { name: REVIEW.name }));
        await expect(confirm).toContainText(t('customField:settings.archiveConsequences'));
        await checkScreen(page, 'archive field dialog');
        const archived = await apiResponseTo(page, 'POST', `/api/v1/custom-fields/${review?.id ?? ''}/archive`, () =>
          confirm.getByRole('button', { name: t('customField:settings.archiveSubmit'), exact: true }).click(),
        );
        expect(archived.status()).toBe(200);
        await expect(
          page.getByRole('alert').filter({ hasText: t('customField:settings.archived', { name: REVIEW.name }) }),
        ).toBeVisible();
        await expectRow(REVIEW, 'Archived');
        const restore = rowOf(REVIEW.name).getByRole('button', {
          name: t('customField:settings.restoreFor', { name: REVIEW.name }),
        });
        await expect(restore, 'the restore button takes the focus (NFR-083)').toBeFocused();
        await expect(settings).toContainText(t('customField:settings.total', { active: 5, archived: 1 }));
        await checkScreen(page, 'custom field settings with an archived field');

        // Hidden from the task forms (D-021).
        const { dialog, group } = await openCreateDialog();
        await expect(group.getByRole('textbox', { name: REQUEST.name, exact: true })).toBeVisible();
        await expect(group.getByLabel(REVIEW.name, { exact: true })).toHaveCount(0);
        await dialog.getByRole('button', { name: t('common:actions.cancel'), exact: true }).click();
        await expect(dialog).toBeHidden();
        await page.goto(`/tasks/${taskId}`);
        const region = page.getByRole('region', { name: t('task:detail.customFieldsTitle') });
        await expect(region.getByRole('textbox', { name: REQUEST.name, exact: true })).toHaveValue(requestText);
        await expect(region.getByLabel(REVIEW.name, { exact: true })).toHaveCount(0);

        // Not in the task's values nor in the active definitions; the definition is kept, archived.
        const task = await getTask(page.request, taskId);
        expect(task.customFieldValues.map((value) => value.fieldKey)).not.toContain(REVIEW.key);
        expect((await customFields(page.request, project.id)).map((field) => field.fieldKey)).not.toContain(REVIEW.key);
        const all = await customFields(page.request, project.id, { includeArchived: true });
        expect(all.find((field) => field.fieldKey === REVIEW.key)).toMatchObject({ archived: true });
      });

      await test.step('restoring the field brings the kept value back', async () => {
        await page.goto(settingsPath);
        const review = created[REVIEW.key];
        const restored = await apiResponseTo(page, 'POST', `/api/v1/custom-fields/${review?.id ?? ''}/restore`, () =>
          rowOf(REVIEW.name)
            .getByRole('button', { name: t('customField:settings.restoreFor', { name: REVIEW.name }) })
            .click(),
        );
        expect(restored.status()).toBe(200);
        await expect(
          page.getByRole('alert').filter({ hasText: t('customField:settings.restored', { name: REVIEW.name }) }),
        ).toBeVisible();
        await expectRow(REVIEW, 'Active');
        await page.goto(`/tasks/${taskId}`);
        const region = page.getByRole('region', { name: t('task:detail.customFieldsTitle') });
        await expect(region.getByLabel(REVIEW.name, { exact: true })).toHaveValue(REVIEW_DATE);
        const task = await getTask(page.request, taskId);
        expect(task.customFieldValues.find((value) => value.fieldKey === REVIEW.key)).toMatchObject({
          value: REVIEW_DATE,
        });
      });

      await test.step('the API has what the screens showed', async () => {
        const all = await customFields(page.request, project.id, { includeArchived: true });
        // A restored field goes to the end of the active ones (D-062).
        expect(all.map((field) => [field.fieldKey, field.name, field.fieldType, field.required, field.archived])).toEqual([
          [REQUEST.key, REQUEST.name, 'TEXT', true, false],
          [POINTS.key, POINTS.name, 'NUMBER', false, false],
          [STAGE.key, STAGE.name, 'SINGLE_SELECT', false, false],
          [RELEASE.key, RELEASE.name, 'DATETIME', false, false],
          [REVIEWER.key, REVIEWER.name, 'USER', false, false],
          [REVIEW.key, REVIEW.name, 'DATE', false, false],
        ]);
        expect(all.map((field) => field.projectId)).toEqual(all.map(() => project.id));
      });
    },
  );
});
