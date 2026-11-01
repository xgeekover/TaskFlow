import { act, screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import type { components } from '@/api/generated/schema';
import { taskKeys, taskListParams } from '@/features/tasks/keys';
import { changeLanguage } from '@/i18n/i18n';

import { installFakeApi, json, problem } from '../../support/fake-api';
import { installWorkflow } from '../../support/fake-workflow';
import {
  PERSONAL_WORKSPACE,
  project,
  PROJECT_ID,
  STATUS_IDS,
  task,
  TASK_ID,
  teamWorkspace,
  USER,
  workflowStatuses,
} from '../../support/fixtures';
import { renderRoute } from '../../test-utils';

type Project = components['schemas']['Project'];
type WorkflowStatus = components['schemas']['WorkflowStatus'];
type WorkflowTransitionConfig = components['schemas']['WorkflowTransitionConfig'];
type CurrentUser = components['schemas']['CurrentUser'];

interface Setup {
  shown?: Project;
  statuses?: WorkflowStatus[];
  config?: Partial<WorkflowTransitionConfig>;
  account?: CurrentUser;
}

async function openWorkflow({ shown = project(), statuses, config, account = USER }: Setup = {}) {
  const api = installFakeApi({ user: account, workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
  const workflow = installWorkflow(api, { statuses, config });
  api.on('GET', '/projects/:projectId', json(shown));
  const view = renderRoute(`/projects/${PROJECT_ID}?tab=workflow`);
  await screen.findByRole('heading', { level: 1, name: shown.name });
  const region = screen.getByRole('region', { name: account.locale === 'en' ? 'Statuses' : '상태' });
  return { api, workflow, region, ...view, user: userEvent.setup() };
}

async function statusTable(region: HTMLElement) {
  return within(region).findByRole('table', { name: '워크플로 상태 목록(보드 열 순서)' });
}

/** Row header texts in table order: "<name> (<other language>)[ 기본 상태]". */
function rowNames(table: HTMLElement): string[] {
  return within(table)
    .getAllByRole('rowheader')
    .map((header) => header.textContent ?? '');
}

function rowOf(table: HTMLElement, name: string): HTMLElement {
  const header = within(table).getByRole('rowheader', { name: new RegExp(`^${name}\\s*\\(`) });
  const row = header.closest('tr');
  if (!row) {
    throw new Error(`No row for ${name}`);
  }
  return row;
}

describe('workflow statuses (SCR-08, FR-145~150)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('lists the active statuses in board order with their type, the default and task counts — in words', async () => {
    const statuses = workflowStatuses().map((status) =>
      status.id === STATUS_IDS.doing ? { ...status, taskCount: 3, color: '#4263eb' } : status,
    );
    const { region } = await openWorkflow({ statuses });
    const table = await statusTable(region);

    expect(rowNames(table)).toEqual([
      '할 일(To Do)기본 상태',
      '진행 중(In Progress)',
      '완료(Done)',
      '취소(Cancelled)',
    ]);
    const doing = rowOf(table, '진행 중');
    expect(doing).toHaveTextContent('진행 중');
    expect(doing).toHaveTextContent('#4263eb');
    expect(doing).toHaveTextContent('3개');
    expect(rowOf(table, '취소')).toHaveTextContent('기본 색');
    expect(region).toHaveTextContent('활성 상태 4개');
  });

  it('adds a status; a name typed in one language is suggested for the other (FR-145, AC-146)', async () => {
    const { api, region, user } = await openWorkflow();
    await statusTable(region);

    await user.click(within(region).getByRole('button', { name: '상태 추가' }));
    const dialog = await screen.findByRole('dialog', { name: '상태 추가' });
    const nameKo = within(dialog).getByRole('textbox', { name: '한국어 이름' });
    const nameEn = within(dialog).getByRole('textbox', { name: '영어 이름' });
    expect(nameKo).toHaveFocus();

    await user.type(nameKo, '검토');
    expect(nameEn).toHaveValue('검토');
    expect(nameEn).toHaveAccessibleDescription('한국어 이름을 그대로 채웠습니다. 필요하면 고치세요.');

    await user.clear(nameEn);
    await user.type(nameEn, 'Review');
    expect(nameEn).not.toHaveAccessibleDescription(expect.stringContaining('그대로 채웠습니다'));
    // Typing on in Korean no longer overwrites the English name the user wrote.
    await user.type(nameKo, ' 중');
    expect(nameEn).toHaveValue('Review');

    await user.click(within(dialog).getByRole('combobox', { name: '분류' }));
    await user.click(await screen.findByRole('option', { name: '진행 중' }));
    await user.click(within(dialog).getByRole('button', { name: '추가' }));

    expect(await screen.findByText("'검토 중' 상태를 추가했습니다.")).toBeInTheDocument();
    expect(api.callsTo('POST', '/projects/:projectId/workflow-statuses')[0]?.body).toEqual({
      category: 'IN_PROGRESS',
      nameKo: '검토 중',
      nameEn: 'Review',
    });
    await waitFor(async () => expect(rowNames(await statusTable(region)).at(-1)).toBe('검토 중(Review)'));
  });

  it('requires both names and offers "default" only for Not started and In progress types (D-015)', async () => {
    const { api, region, user } = await openWorkflow();
    await statusTable(region);
    await user.click(within(region).getByRole('button', { name: '상태 추가' }));
    const dialog = await screen.findByRole('dialog', { name: '상태 추가' });
    const isDefault = within(dialog).getByRole('checkbox', { name: '기본 상태로 지정' });

    await user.click(isDefault);
    expect(isDefault).toBeChecked();
    await user.click(within(dialog).getByRole('combobox', { name: '분류' }));
    await user.click(await screen.findByRole('option', { name: '완료' }));
    expect(isDefault).toBeDisabled();
    expect(isDefault).not.toBeChecked();
    expect(isDefault).toHaveAccessibleDescription('완료·취소 분류는 기본 상태가 될 수 없습니다.');

    await user.click(within(dialog).getByRole('button', { name: '추가' }));
    await waitFor(() =>
      expect(within(dialog).getByRole('textbox', { name: '한국어 이름' })).toHaveAccessibleDescription('이름을 입력하세요.'),
    );
    expect(within(dialog).getByRole('textbox', { name: '영어 이름' })).toHaveAccessibleDescription('이름을 입력하세요.');
    expect(api.callsTo('POST', '/projects/:projectId/workflow-statuses')).toHaveLength(0);
  });

  it('edits the names with the status version; the type is shown, never offered (D-015a, FR-149)', async () => {
    const { api, region, user } = await openWorkflow();
    const table = await statusTable(region);

    await user.click(within(rowOf(table, '진행 중')).getByRole('button', { name: "'진행 중' 수정" }));
    const dialog = await screen.findByRole('dialog', { name: '상태 수정' });
    expect(dialog).toHaveTextContent('분류: 진행 중 (만든 뒤에는 바꿀 수 없음)');
    expect(within(dialog).queryByRole('combobox', { name: '분류' })).not.toBeInTheDocument();
    const nameKo = within(dialog).getByRole('textbox', { name: '한국어 이름' });
    await user.clear(nameKo);
    await user.type(nameKo, '작업 중');
    await user.click(within(dialog).getByRole('button', { name: '저장' }));

    expect(await screen.findByText("'작업 중' 상태를 저장했습니다.")).toBeInTheDocument();
    expect(api.callsTo('PATCH', '/workflow-statuses/:statusId')[0]?.body).toEqual({ version: 0, nameKo: '작업 중' });
    await waitFor(() => expect(rowNames(table)[1]).toBe('작업 중(In Progress)'));
  });

  it('on 409 shows the latest statuses, then re-applies my edit on the new version only when asked', async () => {
    const { api, workflow, region, user } = await openWorkflow();
    const table = await statusTable(region);
    await user.click(within(rowOf(table, '진행 중')).getByRole('button', { name: "'진행 중' 수정" }));
    const dialog = await screen.findByRole('dialog', { name: '상태 수정' });
    // Another manager renamed the English name meanwhile.
    const doing = workflow.byName('진행 중');
    doing.nameEn = 'Doing';
    doing.version = 1;

    const nameKo = within(dialog).getByRole('textbox', { name: '한국어 이름' });
    await user.clear(nameKo);
    await user.type(nameKo, '작업 중');
    await user.click(within(dialog).getByRole('button', { name: '저장' }));

    expect(await screen.findByRole('dialog', { name: '다른 곳에서 먼저 변경되었습니다' })).toBeInTheDocument();
    await waitFor(() => expect(rowNames(table)[1]).toBe('진행 중(Doing)'));
    await user.click(screen.getByRole('button', { name: '내 변경 다시 적용' }));

    expect(await screen.findByText("'작업 중' 상태를 저장했습니다.")).toBeInTheDocument();
    expect(api.callsTo('PATCH', '/workflow-statuses/:statusId').map((call) => call.body)).toEqual([
      { version: 0, nameKo: '작업 중' },
      { version: 1, nameKo: '작업 중' },
    ]);
    await waitFor(() => expect(rowNames(table)[1]).toBe('작업 중(Doing)'));
  });

  it('moves a status with the keyboard and keeps the focus on the moved row', async () => {
    const { api, region, user } = await openWorkflow();
    const table = await statusTable(region);
    const down = within(rowOf(table, '할 일')).getByRole('button', { name: "'할 일' 아래로" });
    expect(within(rowOf(table, '할 일')).getByRole('button', { name: "'할 일' 위로" })).toBeDisabled();

    act(() => down.focus());
    await user.keyboard('{Enter}');

    expect(await screen.findByText("'할 일' 상태를 2번째로 옮겼습니다.")).toBeInTheDocument();
    expect(api.callsTo('PATCH', '/workflow-statuses/:statusId')[0]?.body).toEqual({ version: 0, position: 1 });
    await waitFor(() => expect(rowNames(table)[1]).toBe('할 일(To Do)기본 상태'));
    await waitFor(() =>
      expect(within(rowOf(table, '할 일')).getByRole('button', { name: "'할 일' 아래로" })).toHaveFocus(),
    );

    // Back to the top: "up" is then disabled there, so "down" of the same row keeps the focus.
    await user.click(within(rowOf(table, '할 일')).getByRole('button', { name: "'할 일' 위로" }));
    await waitFor(() => expect(rowNames(table)[0]).toBe('할 일(To Do)기본 상태'));
    await waitFor(() =>
      expect(within(rowOf(table, '할 일')).getByRole('button', { name: "'할 일' 아래로" })).toHaveFocus(),
    );
    expect(api.callsTo('PATCH', '/workflow-statuses/:statusId')[1]?.body).toEqual({ version: 1, position: 0 });
  });

  it('makes another status the default; the default offers no archive, Done and Cancelled no "default" (FR-146)', async () => {
    const { api, region, user } = await openWorkflow();
    const table = await statusTable(region);
    expect(within(rowOf(table, '할 일')).queryByRole('button', { name: "'할 일' 보관" })).not.toBeInTheDocument();
    expect(within(rowOf(table, '완료')).queryByRole('button', { name: /기본으로 지정/ })).not.toBeInTheDocument();
    expect(within(rowOf(table, '취소')).queryByRole('button', { name: /기본으로 지정/ })).not.toBeInTheDocument();

    await user.click(within(rowOf(table, '진행 중')).getByRole('button', { name: "'진행 중' 기본으로 지정" }));

    expect(await screen.findByText("'진행 중' 상태가 기본 상태가 되었습니다.")).toBeInTheDocument();
    expect(api.callsTo('PATCH', '/workflow-statuses/:statusId')[0]?.body).toEqual({ version: 0, isDefault: true });
    await waitFor(() => expect(rowNames(table)[1]).toBe('진행 중(In Progress)기본 상태'));
    expect(rowNames(table)[0]).toBe('할 일(To Do)');
    expect(within(rowOf(table, '할 일')).getByRole('button', { name: "'할 일' 보관" })).toBeInTheDocument();
    await waitFor(() =>
      expect(within(rowOf(table, '진행 중')).getByRole('button', { name: "'진행 중' 수정" })).toHaveFocus(),
    );
  });

  it('archives a status after choosing where its tasks move (FR-147, AC-148)', async () => {
    const statuses = workflowStatuses().map((status) =>
      status.id === STATUS_IDS.doing ? { ...status, taskCount: 3 } : status,
    );
    const { api, workflow, region, user } = await openWorkflow({ statuses });
    const table = await statusTable(region);

    await user.click(within(rowOf(table, '진행 중')).getByRole('button', { name: "'진행 중' 보관" }));
    const dialog = await screen.findByRole('dialog', { name: '상태 보관' });
    expect(dialog).toHaveTextContent("'진행 중' 상태를 보관할까요?");
    const replacement = within(dialog).getByRole('combobox', { name: '업무를 옮길 상태' });
    // The default status is proposed.
    expect(replacement).toHaveValue('할 일');
    expect(replacement).toHaveAccessibleDescription(expect.stringContaining('업무 3개(보관된 업무 제외)'));
    expect(within(dialog).getByRole('button', { name: '취소' })).toHaveFocus();
    await user.click(replacement);
    await user.click(await screen.findByRole('option', { name: '완료' }));
    await user.click(within(dialog).getByRole('button', { name: '보관' }));

    expect(await screen.findByText("'진행 중' 상태를 보관했습니다.")).toBeInTheDocument();
    expect(api.callsTo('POST', '/workflow-statuses/:statusId/archive')[0]?.body).toEqual({
      version: 0,
      replacementStatusId: STATUS_IDS.done,
    });
    await waitFor(() => expect(rowNames(table)).toEqual(['할 일(To Do)기본 상태', '완료(Done)', '취소(Cancelled)']));
    expect(workflow.byName('완료').taskCount).toBe(3);
    await waitFor(() => expect(screen.getByRole('heading', { name: '상태' })).toHaveFocus());
  });

  it('asks where tasks go once the server says some remain (422 STATUS_REPLACEMENT_REQUIRED)', async () => {
    const { api, workflow, region, user } = await openWorkflow();
    const table = await statusTable(region);
    // Tasks arrived in "취소" after the list was loaded.
    workflow.byName('취소').taskCount = 2;

    await user.click(within(rowOf(table, '취소')).getByRole('button', { name: "'취소' 보관" }));
    const dialog = await screen.findByRole('dialog', { name: '상태 보관' });
    expect(dialog).toHaveTextContent('이 상태에 있는 업무가 없습니다.');
    await user.click(within(dialog).getByRole('button', { name: '보관' }));

    expect(await within(dialog).findByRole('alert')).toHaveTextContent(
      '이 상태에 업무가 남아 있습니다. 업무를 옮길 상태를 지정하세요.',
    );
    const replacement = await within(dialog).findByRole('combobox', { name: '업무를 옮길 상태' });
    expect(replacement).toHaveValue('할 일');
    await user.click(within(dialog).getByRole('button', { name: '보관' }));

    expect(await screen.findByText("'취소' 상태를 보관했습니다.")).toBeInTheDocument();
    expect(api.callsTo('POST', '/workflow-statuses/:statusId/archive').map((call) => call.body)).toEqual([
      { version: 0 },
      { version: 0, replacementStatusId: STATUS_IDS.todo },
    ]);
  });

  it('cannot get another status once 30 are active (AC-153)', async () => {
    const thirty = Array.from({ length: 30 }, (_, index) => ({
      ...workflowStatuses()[1],
      id: `0192f5d0-0000-7000-8000-${String(500 + index).padStart(12, '0')}`,
      nameKo: `상태 ${index + 1}`,
      nameEn: `Status ${index + 1}`,
      position: index,
      isDefault: index === 0,
    })) as WorkflowStatus[];
    const { region } = await openWorkflow({ statuses: thirty });
    await statusTable(region);

    expect(within(region).getByRole('button', { name: '상태 추가' })).toBeDisabled();
    expect(region).toHaveTextContent('활성 상태는 프로젝트당 최대 30개입니다. 더 추가하려면 먼저 상태 하나를 보관하세요.');
  });

  it('after the default moves, edits the previous default with its new version (P4-T01: its version moved too)', async () => {
    const { api, region, user } = await openWorkflow();
    const table = await statusTable(region);

    await user.click(within(rowOf(table, '진행 중')).getByRole('button', { name: "'진행 중' 기본으로 지정" }));
    await screen.findByText("'진행 중' 상태가 기본 상태가 되었습니다.");
    await waitFor(() => expect(rowNames(table)[0]).toBe('할 일(To Do)'));
    await user.click(within(rowOf(table, '할 일')).getByRole('button', { name: "'할 일' 수정" }));
    const dialog = await screen.findByRole('dialog', { name: '상태 수정' });
    await user.type(within(dialog).getByRole('textbox', { name: '영어 이름' }), ' list');
    await user.click(within(dialog).getByRole('button', { name: '저장' }));

    expect(await screen.findByText("'할 일' 상태를 저장했습니다.")).toBeInTheDocument();
    expect(api.callsTo('PATCH', '/workflow-statuses/:statusId').map((call) => call.body)).toEqual([
      { version: 0, isDefault: true },
      { version: 1, nameEn: 'To Do list' },
    ]);
  });

  it('renumbers the other statuses when one moves; their versions stay (P4-T01)', async () => {
    const { api, workflow, region, user } = await openWorkflow();
    const table = await statusTable(region);

    await user.click(within(rowOf(table, '할 일')).getByRole('button', { name: "'할 일' 아래로" }));
    await waitFor(() => expect(rowNames(table)[0]).toBe('진행 중(In Progress)'));
    expect(workflow.active().map((status) => [status.nameKo, status.position, status.version])).toEqual([
      ['진행 중', 0, 0],
      ['할 일', 1, 1],
      ['완료', 2, 0],
      ['취소', 3, 0],
    ]);
    await user.click(within(rowOf(table, '진행 중')).getByRole('button', { name: "'진행 중' 아래로" }));

    await waitFor(() => expect(rowNames(table)[0]).toBe('할 일(To Do)기본 상태'));
    expect(api.callsTo('PATCH', '/workflow-statuses/:statusId').map((call) => call.body)).toEqual([
      { version: 0, position: 1 },
      { version: 0, position: 1 },
    ]);
  });

  it('archiving marks every task query for reloading — the moved tasks have a new version (P4-T01)', async () => {
    const statuses = workflowStatuses().map((status) =>
      status.id === STATUS_IDS.doing ? { ...status, taskCount: 2 } : status,
    );
    const { queryClient, region, user } = await openWorkflow({ statuses });
    const table = await statusTable(region);
    // A task page and a task list seen earlier are still cached.
    const listKey = taskKeys.projectList(PROJECT_ID, taskListParams());
    queryClient.setQueryData(taskKeys.detail(TASK_ID), task());
    queryClient.setQueryData(listKey, { items: [] });

    await user.click(within(rowOf(table, '진행 중')).getByRole('button', { name: "'진행 중' 보관" }));
    const dialog = await screen.findByRole('dialog', { name: '상태 보관' });
    await user.click(within(dialog).getByRole('button', { name: '보관' }));
    await screen.findByText("'진행 중' 상태를 보관했습니다.");

    expect(queryClient.getQueryState(taskKeys.detail(TASK_ID))?.isInvalidated).toBe(true);
    expect(queryClient.getQueryState(listKey)?.isInvalidated).toBe(true);
  });

  it('shows a refusal of the chosen replacement at its select (400 replacementStatusId, 422 INVALID_STATUS)', async () => {
    const statuses = workflowStatuses().map((status) =>
      status.id === STATUS_IDS.doing ? { ...status, taskCount: 2 } : status,
    );
    const { api, region, user } = await openWorkflow({ statuses });
    const table = await statusTable(region);
    api.on(
      'POST',
      '/workflow-statuses/:statusId/archive',
      problem(400, 'VALIDATION_FAILED', {
        fieldErrors: [{ field: 'replacementStatusId', code: 'INVALID_VALUE', message: 'itself' }],
      }),
    );

    await user.click(within(rowOf(table, '진행 중')).getByRole('button', { name: "'진행 중' 보관" }));
    const dialog = await screen.findByRole('dialog', { name: '상태 보관' });
    const replacement = within(dialog).getByRole('combobox', { name: '업무를 옮길 상태' });
    await user.click(within(dialog).getByRole('button', { name: '보관' }));
    await waitFor(() =>
      expect(replacement).toHaveAccessibleDescription(expect.stringContaining('허용되지 않는 값입니다.')),
    );

    api.on('POST', '/workflow-statuses/:statusId/archive', problem(422, 'INVALID_STATUS'));
    await user.click(within(dialog).getByRole('button', { name: '보관' }));
    await waitFor(() =>
      expect(replacement).toHaveAccessibleDescription(
        expect.stringContaining('업무를 옮길 상태로 쓸 수 없는 상태입니다.'),
      ),
    );
    // Choosing again clears it.
    await user.click(replacement);
    await user.click(await screen.findByRole('option', { name: '완료' }));
    expect(replacement).not.toHaveAccessibleDescription(expect.stringContaining('쓸 수 없는 상태'));
  });

  it('shows a 400 about isDefault at the checkbox when a status is added (D-048 A-16 ①)', async () => {
    const { api, region, user } = await openWorkflow();
    await statusTable(region);
    api.on(
      'POST',
      '/projects/:projectId/workflow-statuses',
      problem(400, 'VALIDATION_FAILED', {
        fieldErrors: [{ field: 'isDefault', code: 'INVALID_VALUE', message: 'done cannot be default' }],
      }),
    );
    await user.click(within(region).getByRole('button', { name: '상태 추가' }));
    const dialog = await screen.findByRole('dialog', { name: '상태 추가' });
    await user.type(within(dialog).getByRole('textbox', { name: '한국어 이름' }), '보류');
    const isDefault = within(dialog).getByRole('checkbox', { name: '기본 상태로 지정' });
    await user.click(isDefault);
    await user.click(within(dialog).getByRole('button', { name: '추가' }));

    await waitFor(() =>
      expect(isDefault).toHaveAccessibleDescription(expect.stringContaining('허용되지 않는 값입니다.')),
    );
    expect(api.callsTo('POST', '/projects/:projectId/workflow-statuses')[0]?.body).toEqual({
      category: 'NOT_STARTED',
      nameKo: '보류',
      nameEn: '보류',
      isDefault: true,
    });
  });

  it('is read-only for a MEMBER (AC-150) and in an archived project', async () => {
    const { region } = await openWorkflow({ shown: project({ myRole: 'MEMBER' }) });
    const table = await statusTable(region);

    expect(region).toHaveTextContent('워크플로는 프로젝트 관리자만 바꿀 수 있습니다.');
    expect(within(region).queryByRole('button')).not.toBeInTheDocument();
    expect(rowNames(table)).toHaveLength(4);
    const rules = screen.getByRole('region', { name: '전환 규칙' });
    expect(await within(rules).findByRole('checkbox', { name: '전환 규칙 강제' })).toBeDisabled();
    expect(within(rules).getAllByRole('checkbox').every((box) => (box as HTMLInputElement).disabled)).toBe(true);
    expect(within(rules).queryByRole('button')).not.toBeInTheDocument();
  });

  it('is read-only for a manager of an archived project', async () => {
    const { region } = await openWorkflow({ shown: project({ archived: true, archivedAt: '2026-10-25T05:00:00Z' }) });
    await statusTable(region);

    expect(region).toHaveTextContent('보관된 프로젝트의 워크플로는 바꿀 수 없습니다.');
    expect(within(region).queryByRole('button', { name: '상태 추가' })).not.toBeInTheDocument();
  });
});

describe('transition rules (FR-148, AC-149, D-041 C-01)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  async function openRules(setup: Setup = {}) {
    const opened = await openWorkflow(setup);
    const rules = screen.getByRole('region', { name: '전환 규칙' });
    const enforce = await within(rules).findByRole('checkbox', { name: '전환 규칙 강제' });
    return { ...opened, rules, enforce };
  }

  it('replaces the whole rule set with the project settings version', async () => {
    const { api, rules, enforce, user } = await openRules();
    expect(enforce).not.toBeChecked();
    expect(rules).toHaveTextContent('지금은 모든 전환이 허용됩니다.');
    expect(
      within(rules).queryByRole('checkbox', { name: "'할 일'에서 '할 일'(으)로 바꾸기 허용" }),
    ).not.toBeInTheDocument();

    await user.click(within(rules).getByRole('checkbox', { name: "'할 일'에서 '진행 중'(으)로 바꾸기 허용" }));
    await user.click(within(rules).getByRole('checkbox', { name: "'진행 중'에서 '완료'(으)로 바꾸기 허용" }));
    await user.click(enforce);
    expect(rules).toHaveTextContent('지금은 표에서 허용한 전환만 할 수 있습니다.');
    await user.click(within(rules).getByRole('button', { name: '전환 규칙 저장' }));

    expect(await screen.findByText('전환 규칙을 저장했습니다.')).toBeInTheDocument();
    const body = api.callsTo('PUT', '/projects/:projectId/workflow-transitions')[0]?.body as WorkflowTransitionConfig;
    expect(body.version).toBe(0);
    expect(body.enforceTransitions).toBe(true);
    expect(body.transitions).toEqual(
      expect.arrayContaining([
        { fromStatusId: STATUS_IDS.todo, toStatusId: STATUS_IDS.doing },
        { fromStatusId: STATUS_IDS.doing, toStatusId: STATUS_IDS.done },
      ]),
    );
    expect(body.transitions).toHaveLength(2);

    // "Allow all" lists every change between two different statuses (4 × 3).
    await user.click(within(rules).getByRole('button', { name: '모두 허용' }));
    await user.click(within(rules).getByRole('button', { name: '전환 규칙 저장' }));
    await waitFor(() => expect(api.callsTo('PUT', '/projects/:projectId/workflow-transitions')).toHaveLength(2));
    const second = api.callsTo('PUT', '/projects/:projectId/workflow-transitions')[1]?.body as WorkflowTransitionConfig;
    expect(second.version).toBe(1);
    expect(second.transitions).toHaveLength(12);
  });

  it('on 409 shows the rules another manager saved, then re-applies mine on their version only when asked', async () => {
    const { api, workflow, rules, enforce, user } = await openRules();
    // Another manager turned enforcement on meanwhile.
    workflow.config = { ...workflow.config, enforceTransitions: true, version: 1 };

    await user.click(within(rules).getByRole('checkbox', { name: "'할 일'에서 '진행 중'(으)로 바꾸기 허용" }));
    await user.click(within(rules).getByRole('button', { name: '전환 규칙 저장' }));

    expect(await screen.findByRole('dialog', { name: '다른 곳에서 먼저 변경되었습니다' })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '내 변경 다시 적용' }));

    expect(await screen.findByText('전환 규칙을 저장했습니다.')).toBeInTheDocument();
    expect(
      api.callsTo('PUT', '/projects/:projectId/workflow-transitions').map((call) => {
        const body = call.body as WorkflowTransitionConfig;
        return [body.version, body.enforceTransitions, body.transitions.length];
      }),
    ).toEqual([
      [0, false, 1],
      [1, false, 1],
    ]);
    expect(enforce).not.toBeChecked();
  });
});

describe('transition rules after a status is archived (P4-T01)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('reloads the rules, whose version moved when the archived status took its rules along — no 409 next', async () => {
    const config = {
      enforceTransitions: true,
      transitions: [
        { fromStatusId: STATUS_IDS.todo, toStatusId: STATUS_IDS.doing },
        { fromStatusId: STATUS_IDS.todo, toStatusId: STATUS_IDS.cancelled },
        { fromStatusId: STATUS_IDS.cancelled, toStatusId: STATUS_IDS.todo },
      ],
    };
    const { api, region, user } = await openWorkflow({ config });
    const table = await statusTable(region);
    const rules = screen.getByRole('region', { name: '전환 규칙' });
    expect(
      await within(rules).findByRole('checkbox', { name: "'할 일'에서 '취소'(으)로 바꾸기 허용" }),
    ).toBeChecked();

    await user.click(within(rowOf(table, '취소')).getByRole('button', { name: "'취소' 보관" }));
    const dialog = await screen.findByRole('dialog', { name: '상태 보관' });
    await user.click(within(dialog).getByRole('button', { name: '보관' }));
    await screen.findByText("'취소' 상태를 보관했습니다.");
    await waitFor(() =>
      expect(
        within(rules).queryByRole('checkbox', { name: "'할 일'에서 '취소'(으)로 바꾸기 허용" }),
      ).not.toBeInTheDocument(),
    );

    await user.click(within(rules).getByRole('checkbox', { name: "'진행 중'에서 '완료'(으)로 바꾸기 허용" }));
    await user.click(within(rules).getByRole('button', { name: '전환 규칙 저장' }));

    expect(await screen.findByText('전환 규칙을 저장했습니다.')).toBeInTheDocument();
    expect(screen.queryByRole('dialog', { name: '다른 곳에서 먼저 변경되었습니다' })).not.toBeInTheDocument();
    expect(api.callsTo('PUT', '/projects/:projectId/workflow-transitions')[0]?.body).toEqual({
      version: 1,
      enforceTransitions: true,
      transitions: [
        { fromStatusId: STATUS_IDS.todo, toStatusId: STATUS_IDS.doing },
        { fromStatusId: STATUS_IDS.doing, toStatusId: STATUS_IDS.done },
      ],
    });
  });

  it('keeps a rule edit in progress; saving it then asks first and never sends the archived status (D-009)', async () => {
    const config = {
      transitions: [
        { fromStatusId: STATUS_IDS.todo, toStatusId: STATUS_IDS.doing },
        { fromStatusId: STATUS_IDS.todo, toStatusId: STATUS_IDS.cancelled },
      ],
    };
    const { api, region, user } = await openWorkflow({ config });
    const table = await statusTable(region);
    const rules = screen.getByRole('region', { name: '전환 규칙' });
    await user.click(
      await within(rules).findByRole('checkbox', { name: "'진행 중'에서 '완료'(으)로 바꾸기 허용" }),
    );

    await user.click(within(rowOf(table, '취소')).getByRole('button', { name: "'취소' 보관" }));
    await user.click(within(await screen.findByRole('dialog', { name: '상태 보관' })).getByRole('button', { name: '보관' }));
    await screen.findByText("'취소' 상태를 보관했습니다.");
    // My unsaved choice is still there.
    await waitFor(() =>
      expect(
        within(rules).queryByRole('checkbox', { name: "'할 일'에서 '취소'(으)로 바꾸기 허용" }),
      ).not.toBeInTheDocument(),
    );
    expect(within(rules).getByRole('checkbox', { name: "'진행 중'에서 '완료'(으)로 바꾸기 허용" })).toBeChecked();

    await user.click(within(rules).getByRole('button', { name: '전환 규칙 저장' }));
    await screen.findByRole('dialog', { name: '다른 곳에서 먼저 변경되었습니다' });
    await user.click(screen.getByRole('button', { name: '내 변경 다시 적용' }));

    expect(await screen.findByText('전환 규칙을 저장했습니다.')).toBeInTheDocument();
    const puts = api.callsTo('PUT', '/projects/:projectId/workflow-transitions').map((call) => call.body);
    expect(puts.map((body) => (body as WorkflowTransitionConfig).version)).toEqual([0, 1]);
    expect((puts[1] as WorkflowTransitionConfig).transitions).toEqual([
      { fromStatusId: STATUS_IDS.todo, toStatusId: STATUS_IDS.doing },
      { fromStatusId: STATUS_IDS.doing, toStatusId: STATUS_IDS.done },
    ]);
  });

  it('names the refused change above the table (400 transitions[i].toStatusId, transitions DUPLICATE)', async () => {
    const { api, user } = await openWorkflow();
    const rules = screen.getByRole('region', { name: '전환 규칙' });
    await within(rules).findByRole('checkbox', { name: '전환 규칙 강제' });
    api.on(
      'PUT',
      '/projects/:projectId/workflow-transitions',
      problem(400, 'VALIDATION_FAILED', {
        fieldErrors: [{ field: 'transitions[0].toStatusId', code: 'INVALID_VALUE', message: 'same status' }],
      }),
    );

    await user.click(within(rules).getByRole('checkbox', { name: "'할 일'에서 '진행 중'(으)로 바꾸기 허용" }));
    await user.click(within(rules).getByRole('button', { name: '전환 규칙 저장' }));
    const refusal = await within(rules).findByRole('alert');
    expect(refusal).toHaveTextContent("'할 일'에서 '진행 중'(으)로: 허용되지 않는 값입니다.");
    expect(refusal).toHaveFocus();

    api.on(
      'PUT',
      '/projects/:projectId/workflow-transitions',
      problem(400, 'VALIDATION_FAILED', {
        fieldErrors: [{ field: 'transitions', code: 'DUPLICATE', message: 'duplicate' }],
      }),
    );
    await user.click(within(rules).getByRole('button', { name: '전환 규칙 저장' }));
    await waitFor(() =>
      expect(within(rules).getByRole('alert')).toHaveTextContent('허용 전환 목록: 중복된 값입니다.'),
    );
  });
});

describe('workflow in English', () => {
  beforeEach(async () => {
    await changeLanguage('en');
  });

  it('names statuses with nameEn and translates the table', async () => {
    const { region } = await openWorkflow({ account: { ...USER, locale: 'en' } });

    const table = await within(region).findByRole('table', { name: 'Workflow statuses (board column order)' });
    expect(within(table).getAllByRole('rowheader').map((header) => header.textContent)).toEqual([
      'To Do(할 일)Default',
      'In Progress(진행 중)',
      'Done(완료)',
      'Cancelled(취소)',
    ]);
    expect(within(region).getByRole('button', { name: "Move 'To Do' down" })).toBeInTheDocument();
  });
});
