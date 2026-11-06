import { screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import type { components } from '@/api/generated/schema';
import { changeLanguage } from '@/i18n/i18n';

import { installCustomFields } from '../../support/fake-custom-fields';
import { installFakeApi, json, problem } from '../../support/fake-api';
import { installNoCollaboration } from '../../support/fake-collaboration';
import { installProjectDashboard, projectDashboard } from '../../support/fake-dashboard';
import { installNoDependencies } from '../../support/fake-dependencies';
import {
  customField,
  FIELD_IDS,
  fieldsOfEveryType,
  meAsProjectMember,
  OPTION_IDS,
  PERSONAL_WORKSPACE,
  personalProject,
  project,
  projectMember,
  task,
  taskPage,
  teamWorkspace,
  transitionConfig,
  VIEWER_MEMBER,
  workflowStatuses,
} from '../../support/fixtures';
import { renderRoute } from '../../test-utils';

type Project = components['schemas']['Project'];
type CustomFieldDefinition = components['schemas']['CustomFieldDefinition'];

const MEMBERS = [meAsProjectMember(), projectMember(), VIEWER_MEMBER];
const NO_SETTINGS = { multiline: null, decimalPlaces: null };

/** severity (required TEXT), points (NUMBER), approved (required BOOLEAN), stage (SINGLE_SELECT), an archived field. */
function formFields(): CustomFieldDefinition[] {
  const [, points, , , , stage] = fieldsOfEveryType();
  if (!points || !stage) {
    throw new Error('fixtures changed');
  }
  return [
    customField({ id: FIELD_IDS.text, fieldKey: 'severity', name: '심각도', required: true, position: 0 }),
    { ...points, position: 1 },
    customField({
      id: FIELD_IDS.flag,
      fieldKey: 'approved',
      name: '승인됨',
      fieldType: 'BOOLEAN',
      required: true,
      position: 2,
      settings: NO_SETTINGS,
    }),
    { ...stage, position: 3 },
    customField({
      id: FIELD_IDS.archived,
      fieldKey: 'budget',
      name: '예산',
      fieldType: 'NUMBER',
      required: true,
      archived: true,
      archivedAt: '2026-10-30T00:00:00Z',
      settings: NO_SETTINGS,
    }),
  ];
}

interface Setup {
  shown?: Project;
  fields?: CustomFieldDefinition[];
}

async function openProject({ shown = project(), fields = formFields() }: Setup = {}) {
  const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
  const server = installCustomFields(api, { projectId: shown.id, fields });
  api.on('GET', '/projects/:projectId', json(shown));
  api.on('GET', '/projects/:projectId/members', json({ items: MEMBERS }));
  api.on('GET', '/projects/:projectId/tasks', json(taskPage([])));
  api.on('GET', '/projects/:projectId/workflow-statuses', json({ items: workflowStatuses(shown.id) }));
  api.on('GET', '/projects/:projectId/workflow-transitions', json(transitionConfig({ projectId: shown.id })));
  // The overview shows the project dashboard (Phase 7).
  installProjectDashboard(api, projectDashboard(shown));
  const view = renderRoute(`/projects/${shown.id}`);
  await screen.findByRole('heading', { level: 1, name: shown.name });
  return { api, server, ...view, user: userEvent.setup() };
}

async function openCreate(user: ReturnType<typeof userEvent.setup>) {
  await user.click(screen.getByRole('button', { name: '새 업무' }));
  return screen.findByRole('dialog', { name: '새 업무' });
}

describe('custom fields when creating a task (FR-041, FR-168~170)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('waits for the field definitions before "create" can be used', async () => {
    const { api, user } = await openProject();
    let release: () => void = () => undefined;
    const loaded = new Promise<void>((resolve) => {
      release = resolve;
    });
    api.on('GET', '/projects/:projectId/custom-fields', async () => {
      await loaded;
      return json({ items: formFields().filter((field) => !field.archived) });
    });

    const dialog = await openCreate(user);
    expect(within(dialog).getByRole('button', { name: '만들기' })).toBeDisabled();
    expect(within(dialog).getByRole('status')).toHaveTextContent('사용자 정의 필드를 불러오는 중…');

    release();
    expect(await within(dialog).findByRole('group', { name: '사용자 정의 필드' })).toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: '만들기' })).toBeEnabled();
  });

  it('asks for the active fields in a group of their own; an archived field is not asked for', async () => {
    const { api, user } = await openProject();
    const dialog = await openCreate(user);
    const group = await within(dialog).findByRole('group', { name: '사용자 정의 필드' });

    expect(within(group).getByRole('textbox', { name: '심각도' })).toBeRequired();
    expect(within(group).getByRole('textbox', { name: '스토리 포인트' })).not.toBeRequired();
    expect(within(group).getByRole('checkbox', { name: '승인됨' })).toBeInTheDocument();
    expect(within(group).getByRole('combobox', { name: '단계' })).toBeInTheDocument();
    expect(group).not.toHaveTextContent('예산');
    // The basic inputs are outside the group.
    expect(within(group).queryByRole('textbox', { name: '제목' })).not.toBeInTheDocument();
    expect(api.callsTo('GET', '/projects/:projectId/custom-fields')[0]?.query.has('includeArchived')).toBe(false);
  });

  it('requires required fields first, then sends the filled values and an unticked required checkbox as false', async () => {
    const { api, router, user } = await openProject();
    const created = task({ id: '0192f5d0-0000-7000-8000-0000000000f8', title: '결제 오류' });
    api.on('POST', '/projects/:projectId/tasks', json(created, 201));
    api.on('GET', '/tasks/:taskId', json(created));
    installNoDependencies(api);
    installNoCollaboration(api);
    const dialog = await openCreate(user);
    const group = await within(dialog).findByRole('group', { name: '사용자 정의 필드' });
    const severity = within(group).getByRole('textbox', { name: '심각도' });

    await user.type(within(dialog).getByRole('textbox', { name: '제목' }), '결제 오류');
    await user.click(within(dialog).getByRole('button', { name: '만들기' }));
    await waitFor(() => expect(severity).toHaveAccessibleDescription(expect.stringContaining('필수 항목입니다.')));
    expect(severity).toHaveFocus();
    expect(api.callsTo('POST', '/projects/:projectId/tasks')).toHaveLength(0);

    await user.type(severity, '높음');
    await user.type(within(group).getByRole('textbox', { name: '스토리 포인트' }), '3');
    await user.click(within(group).getByRole('combobox', { name: '단계' }));
    await user.click(await screen.findByRole('option', { name: '개발' }));
    await user.click(within(dialog).getByRole('button', { name: '만들기' }));

    await waitFor(() => expect(router.state.location.pathname).toBe(`/tasks/${created.id}`));
    expect(api.callsTo('POST', '/projects/:projectId/tasks')[0]?.body).toEqual({
      title: '결제 오류',
      priority: 'NONE',
      customFieldValues: [
        { fieldId: FIELD_IDS.text, fieldType: 'TEXT', value: '높음' },
        { fieldId: FIELD_IDS.number, fieldType: 'NUMBER', value: 3 },
        { fieldId: FIELD_IDS.flag, fieldType: 'BOOLEAN', value: false },
        { fieldId: FIELD_IDS.single, fieldType: 'SINGLE_SELECT', value: OPTION_IDS.build },
      ],
    });
  });

  it('sends no custom field values when the project has none (the Phase 3 request is unchanged)', async () => {
    const { api, user } = await openProject({ fields: [] });
    const created = task({ id: '0192f5d0-0000-7000-8000-0000000000f8', title: '알림 설계' });
    api.on('POST', '/projects/:projectId/tasks', json(created, 201));
    api.on('GET', '/tasks/:taskId', json(created));
    installNoDependencies(api);
    installNoCollaboration(api);
    const dialog = await openCreate(user);
    await waitFor(() => expect(within(dialog).getByRole('button', { name: '만들기' })).toBeEnabled());

    expect(within(dialog).queryByRole('group', { name: '사용자 정의 필드' })).not.toBeInTheDocument();
    await user.type(within(dialog).getByRole('textbox', { name: '제목' }), '알림 설계');
    await user.click(within(dialog).getByRole('button', { name: '만들기' }));

    await waitFor(() => expect(api.callsTo('POST', '/projects/:projectId/tasks')).toHaveLength(1));
    expect(api.callsTo('POST', '/projects/:projectId/tasks')[0]?.body).toEqual({ title: '알림 설계', priority: 'NONE' });
  });

  it('shows the server’s 422 CUSTOM_FIELD_REQUIRED next to that field, keeping every input (AC-170)', async () => {
    // The dialog still has `points` as optional; the server has made it required meanwhile.
    const { api, server, user } = await openProject();
    const dialog = await openCreate(user);
    const group = await within(dialog).findByRole('group', { name: '사용자 정의 필드' });
    server.byKey('points').required = true;
    api.on(
      'POST',
      '/projects/:projectId/tasks',
      problem(422, 'CUSTOM_FIELD_REQUIRED', {
        fieldErrors: [{ field: 'customFieldValues.points', code: 'REQUIRED', message: 'required' }],
      }),
    );
    const loads = api.callsTo('GET', '/projects/:projectId/custom-fields').length;

    await user.type(within(dialog).getByRole('textbox', { name: '제목' }), '결제 오류');
    await user.type(within(group).getByRole('textbox', { name: '심각도' }), '높음');
    await user.click(within(dialog).getByRole('button', { name: '만들기' }));

    const points = within(group).getByRole('textbox', { name: '스토리 포인트' });
    await waitFor(() => expect(points).toHaveAccessibleDescription(expect.stringContaining('필수 항목입니다.')));
    expect(within(dialog).getByRole('textbox', { name: '제목' })).toHaveValue('결제 오류');
    expect(within(group).getByRole('textbox', { name: '심각도' })).toHaveValue('높음');
    // The definitions reload: the field is now marked required.
    await waitFor(() => expect(api.callsTo('GET', '/projects/:projectId/custom-fields').length).toBeGreaterThan(loads));
    await waitFor(() => expect(within(group).getByRole('textbox', { name: '스토리 포인트' })).toBeRequired());
    // Shown at the field, so not summarised above the form as well.
    expect(within(dialog).queryByText('필수 필드를 입력하세요.')).not.toBeInTheDocument();
  });

  it('a field key the dialog has no input for (added meanwhile) is an error of the whole group; the field then appears (D-060)', async () => {
    const { api, server, user } = await openProject();
    const dialog = await openCreate(user);
    const group = await within(dialog).findByRole('group', { name: '사용자 정의 필드' });
    server.fields.push(customField({ id: '0192f5d0-0000-7000-8000-000000000110', fieldKey: 'risk', name: '위험도', required: true, position: 9 }));
    api.on(
      'POST',
      '/projects/:projectId/tasks',
      problem(422, 'CUSTOM_FIELD_REQUIRED', {
        fieldErrors: [{ field: 'customFieldValues.risk', code: 'REQUIRED', message: 'required' }],
      }),
    );

    await user.type(within(dialog).getByRole('textbox', { name: '제목' }), '결제 오류');
    await user.type(within(group).getByRole('textbox', { name: '심각도' }), '높음');
    await user.click(within(dialog).getByRole('button', { name: '만들기' }));

    const groupError = await within(group).findByRole('alert');
    expect(groupError).toHaveTextContent('사용자 정의 필드 값 일부를 저장할 수 없었습니다.');
    expect(groupError).toHaveFocus();
    // Not dropped: the definitions reload and the new field is offered, the typed values stay.
    expect(await within(group).findByRole('textbox', { name: '위험도' })).toBeRequired();
    expect(within(group).getByRole('textbox', { name: '심각도' })).toHaveValue('높음');
    expect(within(group).getByRole('alert')).toBeInTheDocument();
  });

  it('a field id the server cannot resolve in this project (D-050) is an error of the group too', async () => {
    const { api, user } = await openProject();
    const dialog = await openCreate(user);
    const group = await within(dialog).findByRole('group', { name: '사용자 정의 필드' });
    const otherProjectField = '0192f5d0-0000-7000-8000-000000000999';
    api.on(
      'POST',
      '/projects/:projectId/tasks',
      problem(422, 'CUSTOM_FIELD_NOT_IN_PROJECT', {
        fieldErrors: [{ field: `customFieldValues.${otherProjectField}`, code: 'INVALID_VALUE', message: 'not here' }],
      }),
    );

    await user.type(within(dialog).getByRole('textbox', { name: '제목' }), '결제 오류');
    await user.type(within(group).getByRole('textbox', { name: '심각도' }), '높음');
    await user.click(within(dialog).getByRole('button', { name: '만들기' }));

    expect(await within(group).findByRole('alert')).toHaveTextContent('사용자 정의 필드 값 일부를 저장할 수 없었습니다.');
  });

  it('says a quick to-do cannot fill required fields (D-021)', async () => {
    const shown = personalProject();
    const { api, user } = await openProject({
      shown,
      fields: [customField({ projectId: shown.id, fieldKey: 'severity', name: '심각도', required: true })],
    });
    api.on(
      'POST',
      '/projects/:projectId/tasks',
      problem(422, 'CUSTOM_FIELD_REQUIRED', {
        fieldErrors: [{ field: 'customFieldValues.severity', code: 'REQUIRED', message: 'required' }],
      }),
    );

    await user.type(screen.getByRole('textbox', { name: '할 일 추가' }), '우유 사기{Enter}');

    expect(await screen.findByRole('alert')).toHaveTextContent(
      "이 프로젝트에는 필수 사용자 정의 필드가 있어 제목만으로는 만들 수 없습니다. 프로젝트 화면의 '새 업무'에서 필드를 채워 만드세요.",
    );
  });
});
