import { screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import type { components } from '@/api/generated/schema';
import { changeLanguage } from '@/i18n/i18n';

import { installCustomFields, onlyVersion, refusedOptions, taskWithValues } from '../../support/fake-custom-fields';
import { installFakeApi, json, problem } from '../../support/fake-api';
import { installNoCollaboration } from '../../support/fake-collaboration';
import { installNoDependencies } from '../../support/fake-dependencies';
import {
  customField,
  FIELD_IDS,
  fieldOption,
  fieldsOfEveryType,
  meAsProjectMember,
  OPTION_IDS,
  OTHER_MEMBER_ID,
  PERSONAL_WORKSPACE,
  project,
  projectMember,
  STATUS_IDS,
  task,
  teamWorkspace,
  THIRD_MEMBER_ID,
  transitionConfig,
  USER,
  VIEWER_MEMBER,
  workflowStatuses,
} from '../../support/fixtures';
import { renderRoute } from '../../test-utils';

type Task = components['schemas']['Task'];
type Project = components['schemas']['Project'];
type CustomFieldDefinition = components['schemas']['CustomFieldDefinition'];
type CustomFieldValue = components['schemas']['CustomFieldValue'];
type UpdateTaskRequest = components['schemas']['UpdateTaskRequest'];
type WorkflowTransitionConfig = components['schemas']['WorkflowTransitionConfig'];

const MEMBERS = [meAsProjectMember(), projectMember(), VIEWER_MEMBER];
const USERS = Object.fromEntries(MEMBERS.map((member) => [member.userId, { id: member.userId, displayName: member.displayName }]));

/** One stored value per type (AC-169), the account is in Asia/Seoul. */
const STORED: CustomFieldValue[] = [
  { fieldId: FIELD_IDS.text, fieldKey: 'summary', fieldType: 'TEXT', value: '👍 한글' },
  { fieldId: FIELD_IDS.number, fieldKey: 'points', fieldType: 'NUMBER', value: 12345.123456789 },
  { fieldId: FIELD_IDS.date, fieldKey: 'launch_date', fieldType: 'DATE', value: '2026-10-25' },
  { fieldId: FIELD_IDS.dateTime, fieldKey: 'due_at', fieldType: 'DATETIME', value: '2026-10-25T15:30:00Z' },
  { fieldId: FIELD_IDS.flag, fieldKey: 'approved', fieldType: 'BOOLEAN', value: false },
  { fieldId: FIELD_IDS.single, fieldKey: 'stage', fieldType: 'SINGLE_SELECT', value: OPTION_IDS.build },
  { fieldId: FIELD_IDS.multi, fieldKey: 'labels', fieldType: 'MULTI_SELECT', value: [OPTION_IDS.frontend] },
  {
    fieldId: FIELD_IDS.user,
    fieldKey: 'reviewer',
    fieldType: 'USER',
    value: OTHER_MEMBER_ID,
    user: { id: OTHER_MEMBER_ID, displayName: '김철수' },
  },
];

interface Setup {
  shown?: Task;
  fields?: CustomFieldDefinition[];
  inProject?: Project;
  transitions?: WorkflowTransitionConfig;
}

async function openTask({
  shown = task(),
  fields = fieldsOfEveryType(),
  inProject = project(),
  transitions = transitionConfig(),
}: Setup = {}) {
  const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
  const server = installCustomFields(api, { fields });
  let current = shown;
  api.on('GET', '/tasks/:taskId', () => json(current));
  installNoDependencies(api);
  installNoCollaboration(api);
  api.on('PATCH', '/tasks/:taskId', (call) => {
    const body = call.body as UpdateTaskRequest;
    const { version, customFieldValues = [], ...basic } = body;
    const refused = onlyVersion(body) ?? refusedOptions(current, customFieldValues, server.fields);
    if (refused) {
      return refused;
    }
    if (version !== current.version) {
      return problem(409, 'VERSION_CONFLICT', { currentVersion: current.version });
    }
    current = taskWithValues({ ...current, ...basic }, customFieldValues, server.fields, USERS);
    return json(current);
  });
  api.on('GET', '/projects/:projectId', json(inProject));
  api.on('GET', '/projects/:projectId/members', json({ items: MEMBERS }));
  api.on('GET', '/projects/:projectId/workflow-statuses', json({ items: workflowStatuses() }));
  api.on('GET', '/projects/:projectId/workflow-transitions', json(transitions));
  const view = renderRoute(`/tasks/${shown.id}`);
  await screen.findByRole('heading', { level: 1, name: shown.title });
  const region = screen.getByRole('region', { name: '사용자 정의 필드' });
  return { api, server, region, ...view, user: userEvent.setup() };
}

/** The custom field inputs appear once the definitions and members are loaded. */
async function fieldsReady(region: HTMLElement, name = '요약') {
  return within(region).findByRole('textbox', { name });
}

function patches(api: ReturnType<typeof installFakeApi>) {
  return api.callsTo('PATCH', '/tasks/:taskId').map((call) => call.body);
}

describe('custom fields on the task page (SCR-14, FR-161, FR-170)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('shows each active field as an input of its type, labelled with its name, holding the stored value', async () => {
    const archived = customField({
      id: FIELD_IDS.archived,
      fieldKey: 'legacy_code',
      name: '옛 코드',
      archived: true,
      archivedAt: '2026-10-30T00:00:00Z',
      position: 8,
    });
    const { api, region } = await openTask({
      shown: task({ customFieldValues: STORED }),
      fields: [...fieldsOfEveryType(), archived],
    });
    const text = await fieldsReady(region);

    expect(text).toHaveValue('👍 한글');
    expect(within(region).getByRole('textbox', { name: '스토리 포인트' })).toHaveValue('12345.123456789');
    expect(within(region).getByLabelText('출시일')).toHaveValue('2026-10-25');
    // 2026-10-25T15:30:00Z in the account's time zone (Asia/Seoul), said next to the input.
    const dueAt = within(region).getByLabelText('마감 시각');
    expect(dueAt).toHaveValue('2026-10-26T00:30');
    expect(dueAt).toHaveAccessibleDescription(expect.stringContaining('Asia/Seoul'));
    expect(within(region).getByRole('checkbox', { name: '승인됨' })).not.toBeChecked();
    expect(within(region).getByRole('combobox', { name: '단계' })).toHaveValue('개발');
    expect(region).toHaveTextContent('프런트엔드');
    expect(within(region).getByRole('combobox', { name: '검토자' })).toHaveValue('김철수 (kim@example.com)');
    // An archived field is neither offered nor asked for (FR-170, D-021).
    expect(region).not.toHaveTextContent('옛 코드');
    expect(api.callsTo('GET', '/projects/:projectId/custom-fields')[0]?.query.has('includeArchived')).toBe(false);
    // The basic fields stay apart (FR-161).
    expect(within(screen.getByRole('region', { name: '기본 정보' })).queryByLabelText('요약')).not.toBeInTheDocument();
  });

  it('saves only the changed values, each as its contract type, with the task version (FR-170, D-009)', async () => {
    const { api, region, user } = await openTask();
    const text = await fieldsReady(region);

    await user.type(text, '새 요약');
    await user.type(within(region).getByRole('textbox', { name: '스토리 포인트' }), '8.5');
    await user.type(within(region).getByLabelText('출시일'), '2026-11-03');
    await user.type(within(region).getByLabelText('마감 시각'), '2026-11-01T09:15');
    await user.click(within(region).getByRole('checkbox', { name: '승인됨' }));
    await user.click(within(region).getByRole('combobox', { name: '단계' }));
    await user.click(await screen.findByRole('option', { name: '출시' }));
    await user.click(within(region).getByRole('combobox', { name: '라벨' }));
    await user.click(await screen.findByRole('option', { name: '디자인' }));
    await user.click(within(region).getByRole('combobox', { name: '검토자' }));
    await user.click(await screen.findByRole('option', { name: '이영희 (viewer@example.com)' }));
    await user.click(within(region).getByRole('button', { name: '필드 값 저장' }));

    expect(await screen.findByText('사용자 정의 필드를 저장했습니다.')).toBeInTheDocument();
    expect(patches(api)).toEqual([
      {
        version: 3,
        customFieldValues: [
          { fieldId: FIELD_IDS.text, fieldType: 'TEXT', value: '새 요약' },
          { fieldId: FIELD_IDS.number, fieldType: 'NUMBER', value: 8.5 },
          { fieldId: FIELD_IDS.date, fieldType: 'DATE', value: '2026-11-03' },
          // 09:15 in Seoul, sent as UTC with Z and no fractional seconds (D-048 A-19).
          { fieldId: FIELD_IDS.dateTime, fieldType: 'DATETIME', value: '2026-11-01T00:15:00Z' },
          { fieldId: FIELD_IDS.flag, fieldType: 'BOOLEAN', value: true },
          { fieldId: FIELD_IDS.single, fieldType: 'SINGLE_SELECT', value: OPTION_IDS.launch },
          { fieldId: FIELD_IDS.multi, fieldType: 'MULTI_SELECT', value: [OPTION_IDS.design] },
          // A USER value may be any explicit member, a viewer too.
          { fieldId: FIELD_IDS.user, fieldType: 'USER', value: THIRD_MEMBER_ID },
        ],
      },
    ]);

    // The basic fields' save never sends custom field values (D-021).
    const info = screen.getByRole('region', { name: '기본 정보' });
    await user.type(within(info).getByRole('textbox', { name: '제목' }), '!');
    await user.click(within(info).getByRole('button', { name: '저장' }));
    await waitFor(() => expect(patches(api)).toHaveLength(2));
    expect(patches(api)[1]).toEqual({ version: 4, title: '로그인 화면 설계!' });
  });

  it('clears a value with null — a multi-select too, never with an empty list (FR-171)', async () => {
    const { api, region, user } = await openTask({ shown: task({ customFieldValues: STORED }) });
    const text = await fieldsReady(region);

    await user.clear(text);
    await user.click(within(region).getByRole('combobox', { name: '라벨' }));
    await user.keyboard('{Backspace}');
    await user.keyboard('{Escape}');
    await user.click(within(region).getByRole('button', { name: '필드 값 저장' }));

    await screen.findByText('사용자 정의 필드를 저장했습니다.');
    expect(patches(api)).toEqual([
      {
        version: 3,
        customFieldValues: [
          { fieldId: FIELD_IDS.text, fieldType: 'TEXT', value: null },
          { fieldId: FIELD_IDS.multi, fieldType: 'MULTI_SELECT', value: null },
        ],
      },
    ]);
    // An unchanged form sends nothing.
    await user.click(within(region).getByRole('button', { name: '필드 값 저장' }));
    expect(patches(api)).toHaveLength(1);
  });

  it('checks a NUMBER before sending: 15 significant digits, 9 after the point (D-021b, AC-175)', async () => {
    const { api, region, user } = await openTask();
    await fieldsReady(region);
    const points = within(region).getByRole('textbox', { name: '스토리 포인트' });
    const save = within(region).getByRole('button', { name: '필드 값 저장' });

    for (const refused of ['1.1234567891', '1234567890123456', '123456789.1234567']) {
      await user.clear(points);
      await user.type(points, refused);
      await user.click(save);
      await waitFor(() =>
        expect(points).toHaveAccessibleDescription(
          expect.stringContaining('유효 숫자 15자리, 소수점 아래 9자리까지 입력할 수 있습니다.'),
        ),
      );
    }
    await user.clear(points);
    await user.type(points, '1,000');
    await user.click(save);
    await waitFor(() => expect(points).toHaveAccessibleDescription(expect.stringContaining('숫자를 입력하세요')));
    expect(points).toHaveFocus();
    expect(patches(api)).toHaveLength(0);

    await user.clear(points);
    await user.type(points, '-0.000000001');
    await user.click(save);
    await screen.findByText('사용자 정의 필드를 저장했습니다.');
    expect(patches(api)[0]).toEqual({
      version: 3,
      customFieldValues: [{ fieldId: FIELD_IDS.number, fieldType: 'NUMBER', value: -0.000000001 }],
    });
    // The saved value is shown as plain decimals, not as 1e-9.
    expect(points).toHaveValue('-0.000000001');
  });

  it('requires required fields before saving and saves an unticked required checkbox as false (FR-169, D-021)', async () => {
    const fields = [
      customField({ id: FIELD_IDS.text, fieldKey: 'severity', name: '심각도', required: true }),
      customField({
        id: FIELD_IDS.flag,
        fieldKey: 'approved',
        name: '승인됨',
        fieldType: 'BOOLEAN',
        required: true,
        position: 1,
        settings: { multiline: null, decimalPlaces: null },
      }),
    ];
    const { api, region, user } = await openTask({ fields });
    const severity = await fieldsReady(region, '심각도');
    const approved = within(region).getByRole('checkbox', { name: '승인됨' });
    expect(approved).toHaveAccessibleDescription(expect.stringContaining("체크하지 않으면 '아니요'로 저장됩니다."));

    await user.click(within(region).getByRole('button', { name: '필드 값 저장' }));
    await waitFor(() => expect(severity).toHaveAccessibleDescription(expect.stringContaining('필수 항목입니다.')));
    expect(severity).toHaveFocus();
    expect(patches(api)).toHaveLength(0);

    await user.type(severity, '높음');
    await user.click(within(region).getByRole('button', { name: '필드 값 저장' }));

    await screen.findByText('사용자 정의 필드를 저장했습니다.');
    expect(patches(api)[0]).toEqual({
      version: 3,
      customFieldValues: [
        { fieldId: FIELD_IDS.text, fieldType: 'TEXT', value: '높음' },
        { fieldId: FIELD_IDS.flag, fieldType: 'BOOLEAN', value: false },
      ],
    });
  });

  it('keeps showing an archived option of a stored value, but never offers it again (AC-165, D-021)', async () => {
    const fields = fieldsOfEveryType().map((definition) =>
      definition.fieldKey === 'stage'
        ? {
            ...definition,
            options: [
              fieldOption({ id: OPTION_IDS.plan, label: '기획', position: 0 }),
              fieldOption({ id: OPTION_IDS.launch, label: '출시', position: 1 }),
              fieldOption({ id: OPTION_IDS.build, label: '개발', archived: true, archivedAt: '2026-10-30T00:00:00Z' }),
            ],
          }
        : definition,
    );
    const { region, user } = await openTask({ shown: task({ customFieldValues: STORED }), fields });
    await fieldsReady(region);
    const stage = within(region).getByRole('combobox', { name: '단계' });

    expect(stage).toHaveValue('개발 (보관됨)');
    expect(stage).toHaveAccessibleDescription(expect.stringContaining('보관된 옵션입니다.'));
    await user.click(stage);
    const offered = within(await screen.findByRole('listbox')).getAllByRole('option').map((option) => option.textContent);
    expect(offered).toEqual(['기획', '출시']);
  });

  /** 라벨: 프런트엔드·디자인 active, 백엔드 archived; the task holds 프런트엔드 and the archived 백엔드. */
  function holdingArchivedOption(): Setup {
    const fields = fieldsOfEveryType().map((definition) =>
      definition.fieldKey === 'labels'
        ? {
            ...definition,
            options: [
              fieldOption({ id: OPTION_IDS.frontend, fieldId: FIELD_IDS.multi, label: '프런트엔드', position: 0 }),
              fieldOption({ id: OPTION_IDS.design, fieldId: FIELD_IDS.multi, label: '디자인', position: 1 }),
              fieldOption({
                id: OPTION_IDS.backend,
                fieldId: FIELD_IDS.multi,
                label: '백엔드',
                archived: true,
                archivedAt: '2026-10-30T00:00:00Z',
              }),
            ],
          }
        : definition,
    );
    const values = STORED.map((value) =>
      value.fieldType === 'MULTI_SELECT' ? { ...value, value: [OPTION_IDS.frontend, OPTION_IDS.backend] } : value,
    );
    return { shown: task({ customFieldValues: values }), fields };
  }

  it('saves a value that keeps an archived option the task already holds (D-062)', async () => {
    const { api, region, user } = await openTask(holdingArchivedOption());
    await fieldsReady(region);
    const labels = within(region).getByRole('combobox', { name: '라벨' });
    expect(region).toHaveTextContent('백엔드 (보관됨)');
    expect(labels).toHaveAccessibleDescription(expect.stringContaining('그대로 두거나 뺄 수 있지만'));

    await user.click(labels);
    // An archived option is never offered anew.
    expect(screen.queryByRole('option', { name: /백엔드/ })).not.toBeInTheDocument();
    await user.click(await screen.findByRole('option', { name: '디자인' }));
    await user.keyboard('{Escape}');
    await user.click(within(region).getByRole('button', { name: '필드 값 저장' }));

    expect(await screen.findByText('사용자 정의 필드를 저장했습니다.')).toBeInTheDocument();
    expect(patches(api)).toEqual([
      {
        version: 3,
        customFieldValues: [
          {
            fieldId: FIELD_IDS.multi,
            fieldType: 'MULTI_SELECT',
            value: [OPTION_IDS.frontend, OPTION_IDS.backend, OPTION_IDS.design],
          },
        ],
      },
    ]);
    // The saved value (in option order) still shows the archived option.
    expect(region).toHaveTextContent('백엔드 (보관됨)');
  });

  it('lets an archived option the task holds be removed; once removed it is not offered again (D-062)', async () => {
    const { api, region, user } = await openTask(holdingArchivedOption());
    await fieldsReady(region);
    const labels = within(region).getByRole('combobox', { name: '라벨' });

    // Backspace takes the last choice off: the archived 백엔드.
    await user.click(labels);
    await user.keyboard('{Backspace}');
    expect(screen.queryByRole('option', { name: /백엔드/ })).not.toBeInTheDocument();
    await user.keyboard('{Escape}');
    await user.click(within(region).getByRole('button', { name: '필드 값 저장' }));

    await screen.findByText('사용자 정의 필드를 저장했습니다.');
    expect(patches(api)[0]).toEqual({
      version: 3,
      customFieldValues: [{ fieldId: FIELD_IDS.multi, fieldType: 'MULTI_SELECT', value: [OPTION_IDS.frontend] }],
    });
    expect(region).not.toHaveTextContent('백엔드');
  });

  it('refuses an option archived meanwhile at its input (422 CUSTOM_FIELD_OPTION_INVALID) and reloads the definitions', async () => {
    const { api, server, region, user } = await openTask();
    await fieldsReady(region);
    const labels = within(region).getByRole('combobox', { name: '라벨' });
    const loads = api.callsTo('GET', '/projects/:projectId/custom-fields').length;
    // Another manager archives 디자인 after the page was loaded.
    const design = server.byKey('labels').options.find((option) => option.id === OPTION_IDS.design);
    if (!design) {
      throw new Error('fixtures changed');
    }
    design.archived = true;
    design.archivedAt = '2026-10-31T02:00:00Z';

    await user.click(labels);
    await user.click(await screen.findByRole('option', { name: '디자인' }));
    await user.keyboard('{Escape}');
    await user.click(within(region).getByRole('button', { name: '필드 값 저장' }));

    await waitFor(() =>
      expect(labels).toHaveAccessibleDescription(expect.stringContaining('선택할 수 없는 옵션입니다.')),
    );
    await waitFor(() =>
      expect(api.callsTo('GET', '/projects/:projectId/custom-fields').length).toBeGreaterThan(loads),
    );
    // The reloaded definitions mark it archived; the choice stays on screen for the user to change.
    await waitFor(() => expect(region).toHaveTextContent('디자인 (보관됨)'));
    expect(patches(api)).toHaveLength(1);
  });

  it('on 409 loads the latest task, then re-applies the same values on its version only when asked', async () => {
    const { api, region, user } = await openTask();
    const text = await fieldsReady(region);
    api.on('PATCH', '/tasks/:taskId', problem(409, 'VERSION_CONFLICT', { currentVersion: 4 }));
    api.on('GET', '/tasks/:taskId', json(task({ title: '다른 사람이 바꾼 제목', version: 4 })));

    await user.type(text, '내 요약');
    await user.click(within(region).getByRole('button', { name: '필드 값 저장' }));
    expect(await screen.findByRole('dialog', { name: '다른 곳에서 먼저 변경되었습니다' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 1, name: '다른 사람이 바꾼 제목' })).toBeInTheDocument();

    api.on('PATCH', '/tasks/:taskId', (call) =>
      json(taskWithValues(task({ version: 4 }), (call.body as UpdateTaskRequest).customFieldValues ?? [], fieldsOfEveryType())),
    );
    await user.click(screen.getByRole('button', { name: '내 변경 다시 적용' }));

    await screen.findByText('사용자 정의 필드를 저장했습니다.');
    expect(patches(api)).toEqual([
      { version: 3, customFieldValues: [{ fieldId: FIELD_IDS.text, fieldType: 'TEXT', value: '내 요약' }] },
      { version: 4, customFieldValues: [{ fieldId: FIELD_IDS.text, fieldType: 'TEXT', value: '내 요약' }] },
    ]);
  });

  it('shows a VIEWER the values read-only, without a save button', async () => {
    const { region } = await openTask({
      shown: task({ customFieldValues: STORED }),
      inProject: project({ myRole: 'VIEWER' }),
    });

    expect(await fieldsReady(region)).toBeDisabled();
    expect(within(region).getByRole('checkbox', { name: '승인됨' })).toBeDisabled();
    expect(within(region).getByRole('combobox', { name: '단계' })).toBeDisabled();
    expect(within(region).queryByRole('button', { name: '필드 값 저장' })).not.toBeInTheDocument();
  });

  it('says when the project has no custom fields, with the way to the settings for a manager', async () => {
    const { region } = await openTask({ fields: [] });

    expect(await within(region).findByText('이 프로젝트에는 사용자 정의 필드가 없습니다.')).toBeInTheDocument();
    expect(within(region).getByRole('link', { name: '사용자 정의 필드 설정' })).toHaveAttribute(
      'href',
      '/projects/0192f5d0-0000-7000-8000-0000000000d1/settings/fields',
    );
  });
});

describe('server errors about custom field values reach their input (D-050, D-060)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  async function refusedSave(response: Response) {
    const opened = await openTask();
    const text = await fieldsReady(opened.region);
    opened.api.on('PATCH', '/tasks/:taskId', response);
    await opened.user.type(text, '너무 긴 요약');
    await opened.user.click(within(opened.region).getByRole('button', { name: '필드 값 저장' }));
    return { ...opened, text };
  }

  it('400 names the submitted field id (checked before the field is resolved): shown at that input', async () => {
    const { region, text } = await refusedSave(
      problem(400, 'VALIDATION_FAILED', {
        fieldErrors: [{ field: `customFieldValues.${FIELD_IDS.text}`, code: 'TOO_LONG', message: 'too long' }],
      }),
    );

    await waitFor(() => expect(text).toHaveAccessibleDescription(expect.stringContaining('너무 깁니다.')));
    expect(text).toHaveAttribute('aria-invalid', 'true');
    expect(text).toHaveFocus();
    expect(text).toHaveValue('너무 긴 요약');
    expect(within(region).queryByRole('alert')).not.toBeInTheDocument();
  });

  it('422 names the field key once resolved: shown at that input in words of its own, and the definitions reload', async () => {
    const opened = await openTask();
    await fieldsReady(opened.region);
    const loads = opened.api.callsTo('GET', '/projects/:projectId/custom-fields').length;
    opened.api.on(
      'PATCH',
      '/tasks/:taskId',
      problem(422, 'CUSTOM_FIELD_OPTION_INVALID', {
        fieldErrors: [{ field: 'customFieldValues.stage', code: 'INVALID_VALUE', message: 'archived option' }],
      }),
    );
    const stage = within(opened.region).getByRole('combobox', { name: '단계' });
    await opened.user.click(stage);
    await opened.user.click(await screen.findByRole('option', { name: '개발' }));
    await opened.user.click(within(opened.region).getByRole('button', { name: '필드 값 저장' }));

    await waitFor(() =>
      expect(stage).toHaveAccessibleDescription(expect.stringContaining('선택할 수 없는 옵션입니다.')),
    );
    expect(stage).toHaveValue('개발');
    await waitFor(() =>
      expect(opened.api.callsTo('GET', '/projects/:projectId/custom-fields').length).toBeGreaterThan(loads),
    );
  });

  it('an index path (a missing or malformed field id) is an error of the whole group, which takes the focus', async () => {
    const { api, region, text } = await refusedSave(
      problem(400, 'VALIDATION_FAILED', {
        fieldErrors: [{ field: 'customFieldValues[0].fieldId', code: 'INVALID_FORMAT', message: 'not a uuid' }],
      }),
    );

    const groupError = await within(region).findByRole('alert');
    expect(groupError).toHaveTextContent('사용자 정의 필드 값 일부를 저장할 수 없었습니다.');
    expect(groupError).toHaveFocus();
    expect(text).toHaveValue('너무 긴 요약');
    expect(text).not.toHaveAttribute('aria-invalid', 'true');
    expect(api.callsTo('GET', '/projects/:projectId/custom-fields').length).toBeGreaterThan(1);
  });

  it('a field key the form has no input for (added meanwhile) is a group error; the new field then appears', async () => {
    const opened = await openTask();
    const text = await fieldsReady(opened.region);
    // Someone added a required field after the page was opened.
    opened.server.fields.push(
      customField({ id: FIELD_IDS.archived, fieldKey: 'risk', name: '위험도', required: true, position: 8 }),
    );
    opened.api.on(
      'PATCH',
      '/tasks/:taskId',
      problem(422, 'CUSTOM_FIELD_REQUIRED', {
        fieldErrors: [{ field: 'customFieldValues.risk', code: 'REQUIRED', message: 'required' }],
      }),
    );
    await opened.user.type(text, '내 요약');
    await opened.user.click(within(opened.region).getByRole('button', { name: '필드 값 저장' }));

    expect(await within(opened.region).findByRole('alert')).toHaveTextContent(
      '사용자 정의 필드 값 일부를 저장할 수 없었습니다.',
    );
    // The reloaded definitions bring the new field; what was typed and the error stay.
    expect(await within(opened.region).findByRole('textbox', { name: '위험도' })).toHaveValue('');
    expect(text).toHaveValue('내 요약');
    expect(within(opened.region).getByRole('alert')).toBeInTheDocument();
  });
});

describe('status changes under transition rules (D-015, FR-148)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('offers only the allowed statuses and explains a refusal of the server at the status', async () => {
    const enforced = transitionConfig({
      enforceTransitions: true,
      transitions: [{ fromStatusId: STATUS_IDS.todo, toStatusId: STATUS_IDS.doing }],
      version: 2,
    });
    const { api, user } = await openTask({ fields: [], transitions: enforced });
    const info = screen.getByRole('region', { name: '기본 정보' });
    const status = await within(info).findByRole('combobox', { name: '상태' });
    await waitFor(() =>
      expect(status).toHaveAccessibleDescription(
        "전환 규칙이 켜져 있어 '할 일'에서 허용된 상태로만 바꿀 수 있습니다.",
      ),
    );

    await user.click(status);
    const options = within(await screen.findByRole('listbox')).getAllByRole('option');
    expect(options.map((option) => [option.textContent, option.getAttribute('aria-disabled')])).toEqual([
      ['할 일', null],
      ['진행 중', null],
      ['완료', 'true'],
      ['취소', 'true'],
    ]);

    // The rules changed on the server meanwhile.
    api.on('PATCH', '/tasks/:taskId', problem(422, 'TRANSITION_NOT_ALLOWED'));
    const loads = api.callsTo('GET', '/projects/:projectId/workflow-transitions').length;
    await user.click(screen.getByRole('option', { name: '진행 중' }));
    await user.click(within(info).getByRole('button', { name: '저장' }));

    await waitFor(() =>
      expect(status).toHaveAccessibleDescription(expect.stringContaining('전환 규칙상 이 상태로 바꿀 수 없습니다.')),
    );
    await waitFor(() =>
      expect(api.callsTo('GET', '/projects/:projectId/workflow-transitions').length).toBeGreaterThan(loads),
    );
  });

  it('offers every status while the rules are not enforced', async () => {
    const { user } = await openTask({ fields: [] });
    const info = screen.getByRole('region', { name: '기본 정보' });
    const status = await within(info).findByRole('combobox', { name: '상태' });

    expect(status).not.toHaveAccessibleDescription(expect.stringContaining('전환 규칙'));
    await user.click(status);
    const options = within(await screen.findByRole('listbox')).getAllByRole('option');
    expect(options.every((option) => option.getAttribute('aria-disabled') === null)).toBe(true);
  });
});

describe('custom fields in English', () => {
  beforeEach(async () => {
    await changeLanguage('en');
  });

  it('names the area, the save button and the time zone in English', async () => {
    const api = installFakeApi({ user: { ...USER, locale: 'en', timeZone: 'America/New_York' } });
    installCustomFields(api, { fields: fieldsOfEveryType() });
    api.on('GET', '/tasks/:taskId', json(task({ customFieldValues: STORED })));
    installNoDependencies(api);
    installNoCollaboration(api);
    api.on('GET', '/projects/:projectId', json(project()));
    api.on('GET', '/projects/:projectId/members', json({ items: MEMBERS }));
    api.on('GET', '/projects/:projectId/workflow-statuses', json({ items: workflowStatuses() }));
    api.on('GET', '/projects/:projectId/workflow-transitions', json(transitionConfig()));
    renderRoute(`/tasks/${task().id}`);
    await screen.findByRole('heading', { level: 1, name: task().title });

    const region = screen.getByRole('region', { name: 'Custom fields' });
    const dueAt = await within(region).findByLabelText('마감 시각');
    // 15:30 UTC is 11:30 in New York on 2026-10-25 (daylight saving time).
    expect(dueAt).toHaveValue('2026-10-25T11:30');
    expect(dueAt).toHaveAccessibleDescription('Time in America/New_York');
    expect(within(region).getByRole('button', { name: 'Save field values' })).toBeInTheDocument();
  });
});
