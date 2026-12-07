import { screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import type { components } from '@/api/generated/schema';
import { changeLanguage } from '@/i18n/i18n';

import { installFakeApi, json, problem } from '../../support/fake-api';
import { installNoCollaboration } from '../../support/fake-collaboration';
import { installNoDependencies } from '../../support/fake-dependencies';
import {
  meAsProjectMember,
  PERSONAL_WORKSPACE,
  project,
  PROJECT_ID,
  projectMember,
  STATUS_IDS,
  statusRef,
  SUBTASK_ID,
  task,
  TASK_ID,
  taskSummary,
  TEAM_WORKSPACE_ID,
  teamWorkspace,
  transitionConfig,
  USER,
  VIEWER_MEMBER,
  workflowStatuses,
} from '../../support/fixtures';
import { renderRoute } from '../../test-utils';

type Task = components['schemas']['Task'];
type Project = components['schemas']['Project'];
type ProjectMember = components['schemas']['ProjectMember'];
type CurrentUser = components['schemas']['CurrentUser'];

interface Setup {
  shown?: Task;
  inProject?: Project;
  members?: ProjectMember[];
  path?: string;
  /** The signed-in account; its `locale` is the UI language after sign-in (D-043). */
  account?: CurrentUser;
}

const MEMBERS = [meAsProjectMember(), projectMember(), VIEWER_MEMBER];
const DERIVED_NOTE = '하위 업무가 있어 날짜는 하위 업무들의 날짜로 정해집니다. 여기서 바꿀 수 없습니다.';

async function openTask({ shown = task(), inProject = project(), members = MEMBERS, path, account = USER }: Setup = {}) {
  const api = installFakeApi({ user: account, workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
  api.on('GET', '/tasks/:taskId', json(shown));
  installNoDependencies(api);
  installNoCollaboration(api);
  api.on('GET', '/projects/:projectId', json(inProject));
  api.on('GET', '/projects/:projectId/members', json({ items: members }));
  api.on('GET', '/projects/:projectId/workflow-statuses', json({ items: workflowStatuses() }));
  // A project without custom fields and with the default (not enforced) transition rules.
  api.on('GET', '/projects/:projectId/custom-fields', json({ items: [] }));
  api.on('GET', '/projects/:projectId/workflow-transitions', json(transitionConfig()));
  const view = renderRoute(path ?? `/tasks/${shown.id}`);
  await screen.findByRole('heading', { level: 1, name: shown.title });
  return { api, ...view, user: userEvent.setup() };
}

function infoRegion() {
  return screen.getByRole('region', { name: '기본 정보' });
}

/** Waits until the editor (which needs the status and member lists) is on screen. */
async function editor() {
  return within(infoRegion()).findByRole('textbox', { name: '제목' });
}

describe('task details (SCR-14)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('shows status, priority and place in text — status by its Korean name (AC-327, NFR-084)', async () => {
    await openTask({
      shown: task({ statusId: STATUS_IDS.doing, status: statusRef('doing'), priority: 'HIGH' }),
    });

    const header = screen.getByRole('heading', { level: 1 }).parentElement as HTMLElement;
    expect(header).toHaveTextContent('진행 중');
    expect(header).toHaveTextContent('높음');
    const location = screen.getByRole('navigation', { name: '업무 위치' });
    expect(within(location).getByRole('link', { name: '디자인팀' })).toHaveAttribute(
      'href',
      `/workspaces/${TEAM_WORKSPACE_ID}/projects`,
    );
    expect(within(location).getByRole('link', { name: '모바일 앱' })).toHaveAttribute('href', `/projects/${PROJECT_ID}`);
    expect(await editor()).toHaveValue('로그인 화면 설계');
    expect(within(infoRegion()).getByRole('combobox', { name: '상태' })).toHaveValue('진행 중');
  });

  it('offers only MANAGER and MEMBER members as the assignee (AC-187, D-020)', async () => {
    const { user } = await openTask();
    await editor();

    await user.click(within(infoRegion()).getByRole('combobox', { name: '담당자' }));
    const options = within(await screen.findByRole('listbox'))
      .getAllByRole('option')
      .map((option) => option.textContent);
    expect(options).toEqual(['홍길동 (member@example.com)', '김철수 (kim@example.com)']);
  });

  it('saves only the changed fields with the task version (FR-044, D-009)', async () => {
    const { api, user } = await openTask();
    api.on('PATCH', '/tasks/:taskId', (call) => json({ ...task(), ...(call.body as object), version: 4 }));
    const title = await editor();

    await user.clear(title);
    await user.type(title, '새 제목');
    await user.type(within(infoRegion()).getByLabelText('마감일'), '2026-11-30');
    await user.click(within(infoRegion()).getByRole('combobox', { name: '담당자' }));
    await user.click(await screen.findByRole('option', { name: '김철수 (kim@example.com)' }));
    await user.click(within(infoRegion()).getByRole('button', { name: '저장' }));

    expect(await screen.findByText('업무를 저장했습니다.')).toBeInTheDocument();
    expect(api.callsTo('PATCH', '/tasks/:taskId')[0]?.body).toEqual({
      version: 3,
      title: '새 제목',
      assigneeId: projectMember().userId,
      dueDate: '2026-11-30',
    });
  });

  it('clears a date with null and sends nothing for an unchanged form', async () => {
    const { api, user } = await openTask({ shown: task({ startDate: '2026-11-01', dueDate: '2026-11-05' }) });
    api.on('PATCH', '/tasks/:taskId', (call) => json({ ...task(), ...(call.body as object), version: 4 }));
    await editor();

    await user.click(within(infoRegion()).getByRole('button', { name: '저장' }));
    expect(api.callsTo('PATCH', '/tasks/:taskId')).toHaveLength(0);

    await user.clear(within(infoRegion()).getByLabelText('시작일'));
    await user.click(within(infoRegion()).getByRole('button', { name: '저장' }));

    await screen.findByText('업무를 저장했습니다.');
    expect(api.callsTo('PATCH', '/tasks/:taskId')[0]?.body).toEqual({ version: 3, startDate: null });
  });

  it('checks start ≤ due before sending; the same day is fine (AC-111)', async () => {
    const { api, user } = await openTask();
    api.on('PATCH', '/tasks/:taskId', (call) => json({ ...task(), ...(call.body as object), version: 4 }));
    await editor();
    const start = within(infoRegion()).getByLabelText('시작일');
    const due = within(infoRegion()).getByLabelText('마감일');

    await user.type(start, '2026-12-01');
    await user.type(due, '2026-11-01');
    await user.click(within(infoRegion()).getByRole('button', { name: '저장' }));

    await waitFor(() =>
      expect(due).toHaveAccessibleDescription(expect.stringContaining('마감일은 시작일과 같거나 그 뒤여야 합니다.')),
    );
    expect(due).toHaveFocus();
    expect(api.callsTo('PATCH', '/tasks/:taskId')).toHaveLength(0);

    await user.clear(due);
    await user.type(due, '2026-12-01');
    await user.click(within(infoRegion()).getByRole('button', { name: '저장' }));

    await screen.findByText('업무를 저장했습니다.');
    expect(api.callsTo('PATCH', '/tasks/:taskId')[0]?.body).toEqual({
      version: 3,
      startDate: '2026-12-01',
      dueDate: '2026-12-01',
    });
  });

  it('shows the server’s 422 INVALID_SCHEDULE next to the due date and keeps the input', async () => {
    const { api, user } = await openTask();
    api.on('PATCH', '/tasks/:taskId', problem(422, 'INVALID_SCHEDULE'));
    await editor();
    const due = within(infoRegion()).getByLabelText('마감일');

    await user.type(due, '2026-11-01');
    await user.click(within(infoRegion()).getByRole('button', { name: '저장' }));

    await waitFor(() =>
      expect(due).toHaveAccessibleDescription(expect.stringContaining('시작일은 마감일보다 늦을 수 없습니다.')),
    );
    expect(due).toHaveValue('2026-11-01');
  });
});

describe('edit conflicts (AC-348, FR-345, D-009)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  async function conflictOnSave() {
    const setup = await openTask();
    const { api, user } = setup;
    api.on('PATCH', '/tasks/:taskId', problem(409, 'VERSION_CONFLICT', { currentVersion: 4 }));
    const title = await editor();
    const loadsBefore = api.callsTo('GET', '/tasks/:taskId').length;
    // Someone else saved "A" meanwhile.
    api.on('GET', '/tasks/:taskId', json(task({ title: 'A', version: 4 })));

    await user.clear(title);
    await user.type(title, 'B');
    await user.click(within(infoRegion()).getByRole('button', { name: '저장' }));

    expect(await screen.findByRole('dialog', { name: '다른 곳에서 먼저 변경되었습니다' })).toBeInTheDocument();
    // The latest task was loaded before the dialog; nothing else was sent.
    expect(api.callsTo('GET', '/tasks/:taskId').length).toBeGreaterThan(loadsBefore);
    expect(api.callsTo('PATCH', '/tasks/:taskId')).toHaveLength(1);
    return setup;
  }

  it('re-applies my change on the latest version only when asked', async () => {
    const { api, user } = await conflictOnSave();
    api.on('PATCH', '/tasks/:taskId', (call) => json({ ...task({ version: 5 }), ...(call.body as object), version: 5 }));

    await user.click(screen.getByRole('button', { name: '내 변경 다시 적용' }));

    expect(await screen.findByText('업무를 저장했습니다.')).toBeInTheDocument();
    expect(api.callsTo('PATCH', '/tasks/:taskId')[1]?.body).toEqual({ version: 4, title: 'B' });
  });

  it('discards my change, shows the latest values and returns focus to the save button', async () => {
    const { api, user } = await conflictOnSave();

    await user.click(screen.getByRole('button', { name: '버리기' }));

    await waitFor(() => expect(within(infoRegion()).getByRole('textbox', { name: '제목' })).toHaveValue('A'));
    expect(api.callsTo('PATCH', '/tasks/:taskId')).toHaveLength(1);
    await waitFor(() => expect(within(infoRegion()).getByRole('button', { name: '저장' })).toHaveFocus());
  });
});

describe('participants (FR-183, D-020, D-047)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('replaces the whole list with PUT and the task version; a viewer may be a participant', async () => {
    const { api, user } = await openTask();
    api.on('PUT', '/tasks/:taskId/participants', (call) => {
      const body = call.body as { participantIds: string[] };
      return json(task({ participantIds: body.participantIds, version: 4 }));
    });
    const section = screen.getByRole('region', { name: '참여자' });
    expect(within(section).getByText('참여자가 없습니다.')).toBeInTheDocument();

    // Offered once the member list (the candidates) has loaded.
    await user.click(await within(section).findByRole('button', { name: '참여자 편집' }));
    const dialog = await screen.findByRole('dialog', { name: '참여자 편집' });
    const picker = within(dialog).getByRole('combobox', { name: '참여자' });
    expect(picker).toHaveAccessibleDescription(expect.stringContaining('최대 50명'));
    await user.click(picker);
    await user.click(await within(dialog).findByRole('option', { name: '김철수 (kim@example.com)' }));
    await user.click(await within(dialog).findByRole('option', { name: '이영희 (viewer@example.com)' }));
    await user.click(within(dialog).getByRole('button', { name: '저장' }));

    expect(await screen.findByText('참여자를 저장했습니다.')).toBeInTheDocument();
    expect(api.callsTo('PUT', '/tasks/:taskId/participants')[0]?.body).toEqual({
      participantIds: [projectMember().userId, VIEWER_MEMBER.userId],
      version: 3,
    });
    await waitFor(() => expect(screen.queryByRole('dialog', { name: '참여자 편집' })).not.toBeInTheDocument());
  });

  it('does not let a 51st participant be added (AC-184 — the limit is 50)', async () => {
    const many = Array.from({ length: 51 }, (_, index) =>
      projectMember({
        userId: `0192f5d0-0000-7000-8000-${String(index).padStart(12, '0')}`,
        email: `p${index}@example.com`,
        displayName: `참여자${index}`,
      }),
    );
    const fifty = many.slice(0, 50);
    const shown = task({
      participantIds: fifty.map((member) => member.userId),
      participants: fifty.map((member) => ({ id: member.userId, displayName: member.displayName })),
    });
    const { api, user } = await openTask({ shown, members: [meAsProjectMember(), ...many] });
    api.on('PUT', '/tasks/:taskId/participants', (call) =>
      json(task({ ...shown, participantIds: (call.body as { participantIds: string[] }).participantIds, version: 4 })),
    );

    await user.click(
      await within(screen.getByRole('region', { name: '참여자' })).findByRole('button', { name: '참여자 편집' }),
    );
    const dialog = await screen.findByRole('dialog', { name: '참여자 편집' });
    await user.click(within(dialog).getByRole('combobox', { name: '참여자' }));
    await user.click(await within(dialog).findByRole('option', { name: '참여자50 (p50@example.com)' }));
    await user.click(within(dialog).getByRole('button', { name: '저장' }));

    await screen.findByText('참여자를 저장했습니다.');
    const sent = (api.callsTo('PUT', '/tasks/:taskId/participants')[0]?.body as { participantIds: string[] })
      .participantIds;
    expect(sent).toHaveLength(50);
    expect(sent).not.toContain(many[50]?.userId);
  });

  it('shows 422 PARTICIPANT_NOT_ALLOWED under the input', async () => {
    const { api, user } = await openTask();
    api.on('PUT', '/tasks/:taskId/participants', problem(422, 'PARTICIPANT_NOT_ALLOWED'));

    await user.click(
      await within(screen.getByRole('region', { name: '참여자' })).findByRole('button', { name: '참여자 편집' }),
    );
    const dialog = await screen.findByRole('dialog', { name: '참여자 편집' });
    const picker = within(dialog).getByRole('combobox', { name: '참여자' });
    await user.click(picker);
    await user.click(await within(dialog).findByRole('option', { name: '김철수 (kim@example.com)' }));
    await user.click(within(dialog).getByRole('button', { name: '저장' }));

    await waitFor(() =>
      expect(picker).toHaveAccessibleDescription(expect.stringContaining('프로젝트 구성원만 참여자로 지정할 수 있습니다.')),
    );
  });
});

describe('subtasks at any level (D-128, FR-047, WBS-09)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('lists subtasks and adds one with this task as its parent', async () => {
    const child = taskSummary({ id: SUBTASK_ID, title: '입력 검증', parentTaskId: TASK_ID });
    const { api, user } = await openTask({ shown: task({ subtasks: [child] }) });
    const created = task({ id: '0192f5d0-0000-7000-8000-0000000000f9', title: '오류 문구', parentTaskId: TASK_ID });
    api.on('POST', '/projects/:projectId/tasks', json(created, 201));
    const section = screen.getByRole('region', { name: '하위 업무' });
    expect(within(section).getByRole('link', { name: '입력 검증' })).toHaveAttribute('href', `/tasks/${SUBTASK_ID}`);

    await user.click(within(section).getByRole('button', { name: '하위 업무 추가' }));
    const dialog = await screen.findByRole('dialog', { name: '하위 업무 추가' });
    expect(dialog).toHaveTextContent('상위 업무: 로그인 화면 설계');
    await waitFor(() => expect(within(dialog).getByRole('button', { name: '만들기' })).toBeEnabled());
    await user.type(within(dialog).getByRole('textbox', { name: '제목' }), '오류 문구');
    await user.click(within(dialog).getByRole('button', { name: '만들기' }));

    expect(await screen.findByText("'오류 문구' 하위 업무를 만들었습니다.")).toBeInTheDocument();
    expect(api.callsTo('POST', '/projects/:projectId/tasks')[0]?.body).toEqual({
      title: '오류 문구',
      priority: 'NONE',
      parentTaskId: TASK_ID,
    });
  });

  it('shows and adds the children of a subtask, with every ancestor in the breadcrumb (WBS-09, D-128)', async () => {
    const rootId = '0192f5d0-0000-7000-8000-0000000000e1';
    const grandchild = taskSummary({ id: '0192f5d0-0000-7000-8000-0000000000e3', title: '오류 문구', depth: 3 });
    const { api, user } = await openTask({
      shown: task({
        id: SUBTASK_ID,
        title: '입력 검증',
        depth: 2,
        wbsCode: '1.1.1',
        parentTaskId: TASK_ID,
        parentTask: { id: TASK_ID, title: '로그인 화면 설계', statusCategory: 'NOT_STARTED', archived: false },
        ancestors: [
          { id: rootId, title: '모바일 출시', statusCategory: 'IN_PROGRESS', archived: false },
          { id: TASK_ID, title: '로그인 화면 설계', statusCategory: 'NOT_STARTED', archived: false },
        ],
        subtasks: [grandchild],
        subtaskCount: 1,
      }),
    });
    await editor();

    const breadcrumbs = screen.getByRole('navigation', { name: '업무 위치' });
    expect(within(breadcrumbs).getByRole('link', { name: '모바일 출시' })).toHaveAttribute('href', `/tasks/${rootId}`);
    expect(within(breadcrumbs).getByRole('link', { name: '로그인 화면 설계' })).toHaveAttribute('href', `/tasks/${TASK_ID}`);
    expect(breadcrumbs).toHaveTextContent(/모바일 출시.*로그인 화면 설계.*입력 검증/);
    const section = screen.getByRole('region', { name: '하위 업무' });
    expect(within(section).getByRole('link', { name: '오류 문구' })).toHaveAttribute('href', `/tasks/${grandchild.id}`);
    expect(screen.queryByText('하위 업무 아래에는 다시 하위 업무를 만들 수 없습니다.')).not.toBeInTheDocument();

    const created = task({ id: '0192f5d0-0000-7000-8000-0000000000e4', title: '빈 값', parentTaskId: SUBTASK_ID });
    api.on('POST', '/projects/:projectId/tasks', json(created, 201));
    await user.click(within(section).getByRole('button', { name: '하위 업무 추가' }));
    const dialog = await screen.findByRole('dialog', { name: '하위 업무 추가' });
    expect(dialog).toHaveTextContent('상위 업무: 입력 검증');
    await waitFor(() => expect(within(dialog).getByRole('button', { name: '만들기' })).toBeEnabled());
    await user.type(within(dialog).getByRole('textbox', { name: '제목' }), '빈 값');
    await user.click(within(dialog).getByRole('button', { name: '만들기' }));

    expect(await screen.findByText("'빈 값' 하위 업무를 만들었습니다.")).toBeInTheDocument();
    expect(api.callsTo('POST', '/projects/:projectId/tasks')[0]?.body).toEqual({
      title: '빈 값',
      priority: 'NONE',
      parentTaskId: SUBTASK_ID,
    });
  });

  it('offers no "add subtask" at level 5 and says why, the children still listed (D-128)', async () => {
    // Children of a level-5 task can only be archived ones moved there before (the server refuses new ones).
    const child = taskSummary({ id: '0192f5d0-0000-7000-8000-0000000000e5', title: '보관된 하위', archived: true });
    await openTask({
      shown: task({
        id: SUBTASK_ID,
        title: '가장 깊은 업무',
        depth: 4,
        wbsCode: '1.1.1.1.1',
        parentTaskId: TASK_ID,
        subtasks: [child],
      }),
    });
    await editor();

    const section = screen.getByRole('region', { name: '하위 업무' });
    expect(within(section).queryByRole('button', { name: '하위 업무 추가' })).not.toBeInTheDocument();
    expect(within(section).getByText('5단계 업무에는 하위 업무를 더 만들 수 없습니다.')).toBeInTheDocument();
    expect(within(section).getByRole('link', { name: '보관된 하위' })).toBeInTheDocument();
  });

  it("shows a summary task's dates read-only with the reason and never sends them (D-129, SCHEDULE_DERIVED)", async () => {
    const summary = task({
      startDate: '2026-11-02',
      dueDate: '2026-11-20',
      subtaskCount: 2,
      progress: { done: 1, total: 2 },
    });
    const { api, user } = await openTask({ shown: summary });
    api.on('PATCH', '/tasks/:taskId', (call) => json({ ...summary, ...(call.body as object), version: 4 }));
    const title = await editor();

    const start = within(infoRegion()).getByLabelText('시작일');
    const due = within(infoRegion()).getByLabelText('마감일');
    for (const input of [start, due]) {
      expect(input).toHaveAttribute('readonly');
      expect(input).toHaveAccessibleDescription(DERIVED_NOTE);
    }
    expect(start).toHaveValue('2026-11-02');
    await user.clear(title);
    await user.type(title, '로그인 화면 다시 설계');
    await user.click(within(infoRegion()).getByRole('button', { name: '저장' }));

    await waitFor(() => expect(api.callsTo('PATCH', '/tasks/:taskId')).toHaveLength(1));
    expect(api.callsTo('PATCH', '/tasks/:taskId')[0]?.body).toEqual({ version: 3, title: '로그인 화면 다시 설계' });
  });

  it('shows a 422 SCHEDULE_DERIVED at the start date and reloads the task (a leaf that became a summary meanwhile)', async () => {
    const leaf = task({ startDate: null, dueDate: null });
    const { api, user } = await openTask({ shown: leaf });
    api.on('PATCH', '/tasks/:taskId', problem(422, 'SCHEDULE_DERIVED'));
    await editor();
    // Someone added a subtask in the meantime: the server now derives this task's dates.
    api.on('GET', '/tasks/:taskId', json({ ...leaf, subtaskCount: 1, progress: { done: 0, total: 1 } }));
    const loads = api.callsTo('GET', '/tasks/:taskId').length;
    const start = within(infoRegion()).getByLabelText('시작일');

    await user.type(start, '2026-11-03');
    await user.click(within(infoRegion()).getByRole('button', { name: '저장' }));

    await waitFor(() =>
      expect(start).toHaveAccessibleDescription(
        expect.stringContaining('하위 Task 가 있는 Task 의 날짜는 하위 Task 들의 날짜로 정해져 직접 바꿀 수 없습니다.'),
      ),
    );
    // The date was sent (the task was a leaf when it was loaded) …
    expect(api.callsTo('PATCH', '/tasks/:taskId')[0]?.body).toEqual({ version: 3, startDate: '2026-11-03' });
    // … and the task is loaded again: now a summary, its dates read-only with the reason.
    await waitFor(() => expect(api.callsTo('GET', '/tasks/:taskId').length).toBeGreaterThan(loads));
    await waitFor(() => expect(within(infoRegion()).getByLabelText('시작일')).toHaveAttribute('readonly'));
    expect(within(infoRegion()).getByLabelText('시작일')).toHaveAccessibleDescription(
      expect.stringContaining(DERIVED_NOTE),
    );
  });

  it("keeps a leaf's dates editable, without the summary note", async () => {
    await openTask({ shown: task({ startDate: '2026-11-02' }) });
    await editor();

    const start = within(infoRegion()).getByLabelText('시작일');
    expect(start).not.toHaveAttribute('readonly');
    expect(screen.queryByText(DERIVED_NOTE)).not.toBeInTheDocument();
  });
});

describe('archive and restore (FR-048~050, AC-048, AC-052, D-018)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('asks first, says active subtasks go along, then shows the task read-only with restore', async () => {
    const subtasks = [
      taskSummary({ id: SUBTASK_ID, title: '하위 1', parentTaskId: TASK_ID }),
      taskSummary({ id: '0192f5d0-0000-7000-8000-0000000000f3', title: '하위 2', parentTaskId: TASK_ID }),
      taskSummary({ id: '0192f5d0-0000-7000-8000-0000000000f4', title: '하위 3', archived: true }),
    ];
    const { api, user } = await openTask({ shown: task({ subtasks }) });
    const archived = task({
      subtasks,
      archived: true,
      archivedAt: '2026-10-25T05:00:00Z',
      archivedBy: { id: USER.id, displayName: USER.displayName },
      version: 4,
    });
    api.on('POST', '/tasks/:taskId/archive', json(archived));
    api.on('GET', '/tasks/:taskId', json(archived));
    await editor();

    await user.click(screen.getByRole('button', { name: '보관' }));
    const dialog = await screen.findByRole('dialog', { name: '업무 보관' });
    expect(dialog).toHaveTextContent("'로그인 화면 설계' 업무를 보관할까요?");
    expect(dialog).toHaveTextContent('보관되지 않은 하위 업무 2개도 함께 보관됩니다.');
    expect(within(dialog).getByRole('button', { name: '취소' })).toHaveFocus();
    await user.click(within(dialog).getByRole('button', { name: '보관' }));

    expect(await screen.findByText('업무를 보관했습니다.')).toBeInTheDocument();
    expect(api.callsTo('POST', '/tasks/:taskId/archive')[0]?.body).toEqual({ version: 3 });
    expect(screen.getByText('보관된 업무입니다(읽기 전용). 복원해야 수정할 수 있습니다.')).toBeInTheDocument();
    expect(within(infoRegion()).getByRole('textbox', { name: '제목' })).toBeDisabled();
    expect(within(infoRegion()).queryByRole('button', { name: '저장' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '참여자 편집' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '하위 업무 추가' })).not.toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole('button', { name: '복원' })).toHaveFocus());
  });

  it('archives with the version the decision was based on; after a 409 confirming again uses the server version', async () => {
    const { api, user } = await openTask();
    api.on('POST', '/tasks/:taskId/archive', problem(409, 'VERSION_CONFLICT', { currentVersion: 9 }));
    await editor();

    await user.click(screen.getByRole('button', { name: '보관' }));
    const dialog = await screen.findByRole('dialog', { name: '업무 보관' });
    await user.click(within(dialog).getByRole('button', { name: '보관' }));
    expect(await within(dialog).findByRole('alert')).toHaveTextContent('다른 곳에서 먼저 변경되었습니다.');

    const archived = task({ archived: true, archivedAt: '2026-10-25T05:00:00Z', version: 10 });
    api.on('POST', '/tasks/:taskId/archive', json(archived));
    api.on('GET', '/tasks/:taskId', json(archived));
    await user.click(within(dialog).getByRole('button', { name: '보관' }));

    expect(await screen.findByText('업무를 보관했습니다.')).toBeInTheDocument();
    expect(api.callsTo('POST', '/tasks/:taskId/archive').map((call) => call.body)).toEqual([
      { version: 3 },
      { version: 9 },
    ]);
  });

  it('restores an archived task with its version', async () => {
    const archived = task({ archived: true, archivedAt: '2026-10-25T05:00:00Z', version: 4 });
    const { api, user } = await openTask({ shown: archived });
    api.on('POST', '/tasks/:taskId/restore', json(task({ version: 5 })));
    await editor();

    await user.click(screen.getByRole('button', { name: '복원' }));

    expect(await screen.findByText('업무를 복원했습니다.')).toBeInTheDocument();
    expect(api.callsTo('POST', '/tasks/:taskId/restore')[0]?.body).toEqual({ version: 4 });
  });

  it('explains that a subtask cannot be restored while its parent is archived (409 PARENT_ARCHIVED)', async () => {
    await openTask({
      shown: task({
        id: SUBTASK_ID,
        title: '입력 검증',
        parentTaskId: TASK_ID,
        parentTask: { id: TASK_ID, title: '로그인 화면 설계', statusCategory: 'NOT_STARTED', archived: true },
        archived: true,
        archivedAt: '2026-10-25T05:00:00Z',
        archivedViaParent: true,
      }),
    });
    await editor();

    expect(screen.getByRole('button', { name: '복원' })).toBeDisabled();
    expect(
      screen.getByText('상위 업무가 보관되어 있어 이 업무만 복원할 수 없습니다. 먼저 상위 업무를 복원하세요.'),
    ).toBeInTheDocument();
    expect(screen.getByText('상위 업무를 보관할 때 함께 보관되었습니다.')).toBeInTheDocument();
  });

  it('reports 409 TASK_ARCHIVED from a save and reloads the task', async () => {
    const { api, user } = await openTask();
    api.on('PATCH', '/tasks/:taskId', problem(409, 'TASK_ARCHIVED'));
    const loads = api.callsTo('GET', '/tasks/:taskId').length;
    const title = await editor();

    await user.type(title, '!');
    await user.click(within(infoRegion()).getByRole('button', { name: '저장' }));

    expect(await within(infoRegion()).findByRole('alert')).toHaveTextContent('보관된 업무는 읽기 전용입니다.');
    await waitFor(() => expect(api.callsTo('GET', '/tasks/:taskId').length).toBeGreaterThan(loads));
  });
});

describe('who may edit (D-013, D-013a, AC-344)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('shows a VIEWER the task with disabled controls and no save, archive or participant editing', async () => {
    await openTask({ inProject: project({ myRole: 'VIEWER' }) });
    const title = await editor();

    expect(title).toBeDisabled();
    expect(within(infoRegion()).getByRole('combobox', { name: '상태' })).toBeDisabled();
    expect(screen.queryByRole('button', { name: '저장' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '보관' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '참여자 편집' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '하위 업무 추가' })).not.toBeInTheDocument();
    expect(screen.getByText('열람자는 업무를 볼 수만 있습니다.')).toBeInTheDocument();
  });

  it('makes the tasks of an archived project read-only for everyone', async () => {
    await openTask({ inProject: project({ archived: true, archivedAt: '2026-10-25T05:00:00Z' }) });
    const title = await editor();

    expect(screen.getByText('이 업무가 속한 프로젝트가 보관되어 읽기 전용입니다.')).toBeInTheDocument();
    expect(title).toBeDisabled();
    expect(screen.queryByRole('button', { name: '보관' })).not.toBeInTheDocument();
  });

  it('on 403 says so and reloads the project (my role changed)', async () => {
    const { api, user } = await openTask();
    api.on('PATCH', '/tasks/:taskId', problem(403, 'ACCESS_DENIED'));
    const loads = api.callsTo('GET', '/projects/:projectId').length;
    const title = await editor();

    await user.type(title, '!');
    await user.click(within(infoRegion()).getByRole('button', { name: '저장' }));

    expect(await within(infoRegion()).findByRole('alert')).toHaveTextContent('이 작업을 할 권한이 없습니다.');
    await waitFor(() => expect(api.callsTo('GET', '/projects/:projectId').length).toBeGreaterThan(loads));
  });

  it('shows "not found or no access" for a task I cannot read, without any task data (AC-344, D-010)', async () => {
    const api = installFakeApi();
    api.on('GET', '/tasks/:taskId', problem(404, 'RESOURCE_NOT_FOUND'));
    renderRoute(`/tasks/${TASK_ID}`);

    expect(
      await screen.findByRole('heading', { level: 1, name: '찾을 수 없거나 접근 권한이 없습니다' }),
    ).toBeInTheDocument();
    expect(screen.queryByRole('textbox')).not.toBeInTheDocument();
  });

  it('opens the task screen from the project address /projects/:projectId/tasks/:taskId (AC-344)', async () => {
    const { router } = await openTask({ path: `/projects/${PROJECT_ID}/tasks/${TASK_ID}` });

    expect(router.state.location.pathname).toBe(`/tasks/${TASK_ID}`);
  });
});

describe('task details in English (AC-327)', () => {
  beforeEach(async () => {
    await changeLanguage('en');
  });

  it('names the status with nameEn and the priority in English', async () => {
    await openTask({
      shown: task({ statusId: STATUS_IDS.doing, status: statusRef('doing'), priority: 'HIGH' }),
      account: { ...USER, locale: 'en' },
    });

    const header = screen.getByRole('heading', { level: 1 }).parentElement as HTMLElement;
    expect(header).toHaveTextContent('In Progress');
    expect(header).toHaveTextContent('High');
    const info = screen.getByRole('region', { name: 'Details' });
    expect(await within(info).findByRole('combobox', { name: 'Status' })).toHaveValue('In Progress');
    expect(within(info).getByRole('button', { name: 'Save' })).toBeInTheDocument();
  });
});
