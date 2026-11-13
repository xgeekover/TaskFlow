import { screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import type { components } from '@/api/generated/schema';
import { changeLanguage } from '@/i18n/i18n';

import { installFakeApi, json, noContent, problem } from '../../support/fake-api';
import { installNoCollaboration } from '../../support/fake-collaboration';
import { installProjectDashboard, projectDashboard } from '../../support/fake-dashboard';
import { installNoDependencies } from '../../support/fake-dependencies';
import {
  meAsMember,
  meAsProjectMember,
  member,
  memberPage,
  OTHER_MEMBER_ID,
  PERSONAL_WORKSPACE,
  personalProject,
  project,
  PROJECT_ID,
  projectMember,
  projectPage,
  STATUS_IDS,
  statusRef,
  SUBTASK_ID,
  task,
  TASK_ID,
  taskListItem,
  taskPage,
  team,
  TEAM_ID,
  TEAM_WORKSPACE_ID,
  teamWorkspace,
  THIRD_MEMBER_ID,
  transitionConfig,
  USER,
  VIEWER_MEMBER,
  workflowStatuses,
} from '../../support/fixtures';
import { normalizeSpaces, renderRoute } from '../../test-utils';

type Project = components['schemas']['Project'];
type ProjectMember = components['schemas']['ProjectMember'];
type TaskListItem = components['schemas']['TaskListItem'];
type CurrentUser = components['schemas']['CurrentUser'];

const NEWBIE_ID = '0192f5d0-0000-7000-8000-0000000000a9';
const MEMBERS = [meAsProjectMember(), projectMember(), VIEWER_MEMBER];

interface Setup {
  shown?: Project;
  members?: ProjectMember[];
  tasks?: TaskListItem[];
  path?: string;
  account?: CurrentUser;
}

async function openProject({ shown = project(), members = MEMBERS, tasks = [], path, account = USER }: Setup = {}) {
  const api = installFakeApi({ user: account, workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
  api.on('GET', '/projects/:projectId', json(shown));
  api.on('GET', '/projects/:projectId/members', json({ items: members }));
  api.on('GET', '/projects/:projectId/tasks', json(taskPage(tasks)));
  api.on('GET', '/projects/:projectId/workflow-statuses', json({ items: workflowStatuses() }));
  // No custom fields, default (not enforced) transition rules — the task form and task page ask for both.
  api.on('GET', '/projects/:projectId/custom-fields', json({ items: [] }));
  api.on('GET', '/projects/:projectId/workflow-transitions', json(transitionConfig()));
  api.on('GET', '/workspaces/:workspaceId/teams', json({ items: [team()] }));
  api.on('GET', '/workspaces/:workspaceId/members', (call) => {
    const everyone = [
      meAsMember(),
      member(),
      member({ userId: NEWBIE_ID, email: 'park@example.com', displayName: '박민수' }),
    ];
    const q = call.query.get('q') ?? '';
    return json(memberPage(everyone.filter((item) => item.displayName.includes(q) || item.email.includes(q))));
  });
  // The overview's task numbers come from the project dashboard (Phase 7), made from the project's own counts.
  installProjectDashboard(api, projectDashboard(shown));
  const view = renderRoute(path ?? `/projects/${shown.id}`);
  await screen.findByRole('heading', { level: 1, name: shown.name });
  if (screen.getByRole('tab', { selected: true }).textContent === (account.locale === 'en' ? 'Overview' : '개요')) {
    await screen.findByRole('list', { name: account.locale === 'en' ? 'Tasks by status' : '상태별 업무' });
  }
  return { api, ...view, user: userEvent.setup() };
}

async function openTab(user: ReturnType<typeof userEvent.setup>, name: string) {
  await user.click(screen.getByRole('tab', { name }));
}

function rowOf(table: HTMLElement, name: string): HTMLElement {
  const cell = within(table).getByRole('rowheader', { name: new RegExp(`^${name}`) });
  const row = cell.closest('tr');
  if (!row) {
    throw new Error(`No row for ${name}`);
  }
  return row;
}

describe('project overview (SCR-08)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('summarises status, period, owner, members and progress; done and cancelled apart (AC-144, AC-243)', async () => {
    await openProject();

    const summary = screen.getByRole('region', { name: '요약' });
    expect(summary).toHaveTextContent('진행 중');
    expect(normalizeSpaces(summary.textContent)).toContain('2026. 11. 1. ~ 2026. 12. 31.');
    expect(summary).toHaveTextContent('홍길동');
    expect(summary).toHaveTextContent('구성원 3명');
    expect(within(summary).getByRole('progressbar', { name: '진행률' })).toHaveAttribute('aria-valuenow', '38');
    expect(summary).toHaveTextContent('38%');
    expect(summary).toHaveTextContent('완료 3');
    expect(summary).toHaveTextContent('취소 2');
    expect(summary).toHaveTextContent('앱 리뉴얼 프로젝트');
  });

  it('shows "—" when there is nothing to measure progress with (A-08, AC-243)', async () => {
    await openProject({ shown: project({ taskCounts: { ...project().taskCounts, progress: null } }) });

    const summary = screen.getByRole('region', { name: '요약' });
    expect(within(summary).queryByRole('progressbar')).not.toBeInTheDocument();
    expect(summary).toHaveTextContent('진행률—');
  });

  it('lists tasks with status name, assignee, priority and due flags in text, subtasks with their parent', async () => {
    await openProject({
      tasks: [
        taskListItem({
          title: '결제 연동',
          statusId: STATUS_IDS.doing,
          status: statusRef('doing'),
          assigneeId: OTHER_MEMBER_ID,
          assignee: { id: OTHER_MEMBER_ID, displayName: '김철수' },
          priority: 'URGENT',
          dueDate: '2026-10-20',
          overdue: true,
        }),
        taskListItem({
          id: SUBTASK_ID,
          title: '카드 등록',
          parentTaskId: TASK_ID,
          parentTask: { id: TASK_ID, title: '결제 연동', statusCategory: 'IN_PROGRESS', archived: false },
        }),
      ],
    });

    const table = await screen.findByRole('table', { name: '업무 목록' });
    const first = rowOf(table, '결제 연동');
    expect(first).toHaveTextContent('진행 중');
    expect(first).toHaveTextContent('김철수');
    expect(first).toHaveTextContent('긴급');
    expect(normalizeSpaces(first.textContent)).toContain('2026. 10. 20.');
    expect(first).toHaveTextContent('지연');
    expect(within(first).getByRole('link', { name: '결제 연동' })).toHaveAttribute('href', `/tasks/${TASK_ID}`);
    const second = rowOf(table, '카드 등록');
    expect(second).toHaveTextContent('상위 업무: 결제 연동');
    expect(second).toHaveTextContent('미배정');
  });

  it('keeps the archived-task view in the URL and asks the API for archived tasks only (D-018)', async () => {
    const { api, router, user } = await openProject();
    await screen.findByText('아직 업무가 없습니다');

    await user.click(screen.getByRole('radio', { name: '보관된 업무' }));

    expect(await screen.findByText('보관된 업무가 없습니다.')).toBeInTheDocument();
    expect(router.state.location.search).toBe('?archived=true');
    expect(api.callsTo('GET', '/projects/:projectId/tasks').at(-1)?.query.get('archived')).toBe('true');
  });

  it('creates a task: checks the title and dates, offers MANAGER/MEMBER assignees, then opens it (FR-041, AC-187)', async () => {
    const { api, router, user } = await openProject();
    const created = task({ id: '0192f5d0-0000-7000-8000-0000000000f7', title: '알림 설계' });
    api.on('POST', '/projects/:projectId/tasks', json(created, 201));
    api.on('GET', '/tasks/:taskId', json(created));
    installNoDependencies(api);
    installNoCollaboration(api);

    await user.click(screen.getByRole('button', { name: '새 업무' }));
    const dialog = await screen.findByRole('dialog', { name: '새 업무' });
    const title = within(dialog).getByRole('textbox', { name: '제목' });
    expect(title).toHaveFocus();
    // "Create" waits for the project's custom field definitions (none here).
    await waitFor(() => expect(within(dialog).getByRole('button', { name: '만들기' })).toBeEnabled());
    await user.click(within(dialog).getByRole('button', { name: '만들기' }));
    expect(title).toHaveAccessibleDescription('제목을 입력하세요.');

    await user.type(title, '알림 설계');
    const due = within(dialog).getByLabelText('마감일');
    await user.type(within(dialog).getByLabelText('시작일'), '2026-11-10');
    await user.type(due, '2026-11-01');
    await user.click(within(dialog).getByRole('button', { name: '만들기' }));
    expect(due).toHaveAccessibleDescription('마감일은 시작일과 같거나 그 뒤여야 합니다.');
    expect(api.callsTo('POST', '/projects/:projectId/tasks')).toHaveLength(0);

    await user.clear(due);
    await user.type(due, '2026-11-20');
    expect(within(dialog).getByRole('combobox', { name: '상태' })).toHaveValue('할 일');
    await user.click(within(dialog).getByRole('combobox', { name: '담당자' }));
    const assignees = within(within(dialog).getByRole('listbox'))
      .getAllByRole('option')
      .map((option) => option.textContent);
    expect(assignees).toEqual(['홍길동 (member@example.com)', '김철수 (kim@example.com)']);
    await user.click(within(dialog).getByRole('option', { name: '김철수 (kim@example.com)' }));
    await user.click(within(dialog).getByRole('combobox', { name: '참여자' }));
    await user.click(await within(dialog).findByRole('option', { name: '이영희 (viewer@example.com)' }));
    await user.click(within(dialog).getByRole('combobox', { name: '우선순위' }));
    await user.click(await within(dialog).findByRole('option', { name: '높음' }));
    await user.click(within(dialog).getByRole('button', { name: '만들기' }));

    await waitFor(() => expect(router.state.location.pathname).toBe(`/tasks/${created.id}`));
    expect(api.callsTo('POST', '/projects/:projectId/tasks')[0]?.body).toEqual({
      title: '알림 설계',
      assigneeId: OTHER_MEMBER_ID,
      participantIds: [THIRD_MEMBER_ID],
      priority: 'HIGH',
      startDate: '2026-11-10',
      dueDate: '2026-11-20',
    });
    expect(await screen.findByRole('heading', { level: 1, name: '알림 설계' })).toBeInTheDocument();
  });

  it('shows 422 ASSIGNEE_NOT_ALLOWED from the server under the assignee', async () => {
    const { api, user } = await openProject();
    api.on('POST', '/projects/:projectId/tasks', problem(422, 'ASSIGNEE_NOT_ALLOWED'));

    await user.click(screen.getByRole('button', { name: '새 업무' }));
    const dialog = await screen.findByRole('dialog', { name: '새 업무' });
    await waitFor(() => expect(within(dialog).getByRole('button', { name: '만들기' })).toBeEnabled());
    await user.type(within(dialog).getByRole('textbox', { name: '제목' }), '알림 설계');
    const assignee = within(dialog).getByRole('combobox', { name: '담당자' });
    await user.click(assignee);
    await user.click(await within(dialog).findByRole('option', { name: '김철수 (kim@example.com)' }));
    await user.click(within(dialog).getByRole('button', { name: '만들기' }));

    await waitFor(() =>
      expect(assignee).toHaveAccessibleDescription(expect.stringContaining('담당자로 지정할 수 없는 사용자입니다.')),
    );
  });

  it('shows "not found or no access" for a project I cannot read (FR-023, D-010)', async () => {
    const api = installFakeApi();
    api.on('GET', '/projects/:projectId', problem(404, 'RESOURCE_NOT_FOUND'));
    renderRoute(`/projects/${PROJECT_ID}`);

    expect(
      await screen.findByRole('heading', { level: 1, name: '찾을 수 없거나 접근 권한이 없습니다' }),
    ).toBeInTheDocument();
    expect(screen.queryByRole('tab')).not.toBeInTheDocument();
  });
});

describe('what each role may do (D-013, AC-031, AC-034)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('shows a VIEWER no task creation, no settings tab and the member list read-only', async () => {
    const { user } = await openProject({ shown: project({ myRole: 'VIEWER' }) });

    expect(screen.queryByRole('button', { name: '새 업무' })).not.toBeInTheDocument();
    // The workflow is shown to every role, read-only unless one manages the project (AC-150).
    expect(screen.getAllByRole('tab').map((tab) => tab.textContent)).toEqual(['개요', '구성원', '워크플로']);

    await openTab(user, '구성원');
    const region = await screen.findByRole('region', { name: '구성원' });
    await within(region).findByRole('table', { name: '프로젝트 구성원 목록' });
    expect(within(region).queryByRole('button', { name: '구성원 추가' })).not.toBeInTheDocument();
    expect(within(region).queryByRole('combobox')).not.toBeInTheDocument();
    expect(within(region).queryByRole('button', { name: /제거$/ })).not.toBeInTheDocument();
    expect(region).toHaveTextContent('구성원 추가·역할 변경·제거는 프로젝트 관리자만 할 수 있습니다.');
  });

  it('lets a MEMBER create tasks but not manage the project', async () => {
    const { user } = await openProject({ shown: project({ myRole: 'MEMBER' }) });

    expect(screen.getByRole('button', { name: '새 업무' })).toBeInTheDocument();
    expect(screen.queryByRole('tab', { name: '설정' })).not.toBeInTheDocument();
    await openTab(user, '구성원');
    const region = await screen.findByRole('region', { name: '구성원' });
    expect(within(region).queryByRole('button', { name: '구성원 추가' })).not.toBeInTheDocument();
  });

  it('falls back to the overview when a non-manager opens ?tab=settings', async () => {
    await openProject({ shown: project({ myRole: 'MEMBER' }), path: `/projects/${PROJECT_ID}?tab=settings` });

    expect(screen.getByRole('tab', { name: '개요' })).toHaveAttribute('aria-selected', 'true');
    expect(screen.queryByRole('region', { name: '프로젝트 정보' })).not.toBeInTheDocument();
  });

  it('shows an archived project read-only with a restore button for managers (AC-029, AC-030)', async () => {
    const archived = project({ archived: true, archivedAt: '2026-10-25T05:00:00Z' });
    const { api, user } = await openProject({ shown: archived });
    api.on('POST', '/projects/:projectId/restore', json(project({ version: 3 })));

    expect(screen.getByText('보관된 프로젝트입니다(읽기 전용).')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '새 업무' })).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: '복원' }));

    expect(await screen.findByText('프로젝트를 복원했습니다.')).toBeInTheDocument();
    expect(api.callsTo('POST', '/projects/:projectId/restore')[0]?.body).toEqual({ version: 2 });
  });

  it('gives a VIEWER of an archived project no restore button', async () => {
    await openProject({ shown: project({ myRole: 'VIEWER', archived: true, archivedAt: '2026-10-25T05:00:00Z' }) });

    expect(screen.getByText('보관된 프로젝트입니다(읽기 전용).')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '복원' })).not.toBeInTheDocument();
  });
});

describe('personal to-dos (FR-042, AC-041, A-18)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('adds a to-do with Enter, assigned to me; the box empties and keeps the focus', async () => {
    const created = task({ id: '0192f5d0-0000-7000-8000-0000000000f8', title: '우유 사기', projectId: personalProject().id });
    const { api, user } = await openProject({ shown: personalProject() });
    api.on('POST', '/projects/:projectId/tasks', json(created, 201));
    const box = screen.getByRole('textbox', { name: '할 일 추가' });
    const listLoads = api.callsTo('GET', '/projects/:projectId/tasks').length;

    await user.type(box, '우유 사기{Enter}');

    expect(await screen.findByText("'우유 사기' 할 일을 추가했습니다.")).toBeInTheDocument();
    expect(api.callsTo('POST', '/projects/:projectId/tasks')[0]?.body).toEqual({
      title: '우유 사기',
      assigneeId: USER.id,
    });
    expect(box).toHaveValue('');
    expect(box).toHaveFocus();
    await waitFor(() => expect(api.callsTo('GET', '/projects/:projectId/tasks').length).toBeGreaterThan(listLoads));
  });

  it('refuses an empty to-do without asking the server', async () => {
    const { api, user } = await openProject({ shown: personalProject() });
    const box = screen.getByRole('textbox', { name: '할 일 추가' });

    await user.type(box, '   {Enter}');

    expect(box).toHaveAccessibleDescription(expect.stringContaining('제목을 입력하세요.'));
    expect(api.callsTo('POST', '/projects/:projectId/tasks')).toHaveLength(0);
  });

  it('explains that only I am a member of a personal project', async () => {
    const { user } = await openProject({ shown: personalProject(), members: [meAsProjectMember()] });

    await openTab(user, '구성원');

    const region = await screen.findByRole('region', { name: '구성원' });
    expect(region).toHaveTextContent('개인 워크스페이스의 프로젝트는 나만 구성원입니다.');
    expect(within(region).queryByRole('button', { name: '구성원 추가' })).not.toBeInTheDocument();
  });
});

describe('project members (FR-025~027, FR-032)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  async function openMembers(setup: Setup = {}) {
    const opened = await openProject(setup);
    await openTab(opened.user, '구성원');
    const region = await screen.findByRole('region', { name: '구성원' });
    const table = await within(region).findByRole('table', { name: '프로젝트 구성원 목록' });
    return { ...opened, region, table };
  }

  it('adds a workspace member found by name, with a role (AC-024)', async () => {
    const { api, region, user } = await openMembers();
    api.on(
      'POST',
      '/projects/:projectId/members',
      json(projectMember({ userId: NEWBIE_ID, displayName: '박민수', email: 'park@example.com', role: 'VIEWER' }), 201),
    );

    await user.click(within(region).getByRole('button', { name: '구성원 추가' }));
    const dialog = await screen.findByRole('dialog', { name: '구성원 추가' });
    const picker = within(dialog).getByRole('combobox', { name: '워크스페이스 구성원' });
    await user.type(picker, '박');
    await user.click(await within(dialog).findByRole('option', { name: '박민수 (park@example.com)' }));
    await user.click(within(dialog).getByRole('radio', { name: '열람자' }));
    await user.click(within(dialog).getByRole('button', { name: '추가' }));

    expect(await screen.findByText('박민수 님을 프로젝트 구성원으로 추가했습니다.')).toBeInTheDocument();
    expect(api.callsTo('POST', '/projects/:projectId/members')[0]?.body).toEqual({ userId: NEWBIE_ID, role: 'VIEWER' });
  });

  it('does not offer people who are already members, and requires a choice', async () => {
    const { api, region, user } = await openMembers();

    await user.click(within(region).getByRole('button', { name: '구성원 추가' }));
    const dialog = await screen.findByRole('dialog', { name: '구성원 추가' });
    const picker = within(dialog).getByRole('combobox', { name: '워크스페이스 구성원' });
    await user.click(picker);
    const options = within(await within(dialog).findByRole('listbox'))
      .getAllByRole('option')
      .map((option) => option.textContent);
    expect(options).toEqual(['박민수 (park@example.com)']);
    await user.keyboard('{Escape}');
    await user.click(within(dialog).getByRole('button', { name: '추가' }));

    expect(picker).toHaveAccessibleDescription(expect.stringContaining('구성원을 선택하세요.'));
    expect(api.callsTo('POST', '/projects/:projectId/members')).toHaveLength(0);
  });

  it.each([
    [422, 'NOT_WORKSPACE_MEMBER', '워크스페이스 구성원이 아닌 사용자입니다.'],
    [409, 'MEMBER_ALREADY_EXISTS', '이미 구성원입니다.'],
  ] as const)('shows %i %s under the member field', async (status, code, message) => {
    const { api, region, user } = await openMembers();
    api.on('POST', '/projects/:projectId/members', problem(status, code));

    await user.click(within(region).getByRole('button', { name: '구성원 추가' }));
    const dialog = await screen.findByRole('dialog', { name: '구성원 추가' });
    const picker = within(dialog).getByRole('combobox', { name: '워크스페이스 구성원' });
    await user.click(picker);
    await user.click(await within(dialog).findByRole('option', { name: '박민수 (park@example.com)' }));
    await user.click(within(dialog).getByRole('button', { name: '추가' }));

    await waitFor(() => expect(picker).toHaveAccessibleDescription(expect.stringContaining(message)));
  });

  it('changes a role at once with the member row version (AC-024)', async () => {
    const { api, user } = await openMembers();
    api.on('PATCH', '/projects/:projectId/members/:userId', json(projectMember({ role: 'MANAGER', version: 2 })));

    await user.click(screen.getByRole('combobox', { name: '김철수의 역할' }));
    await user.click(await screen.findByRole('option', { name: '관리자' }));

    expect(await screen.findByText("김철수 님의 역할을 '관리자'(으)로 바꿨습니다.")).toBeInTheDocument();
    const [request] = api.callsTo('PATCH', '/projects/:projectId/members/:userId');
    expect(request?.path).toBe(`/projects/${PROJECT_ID}/members/${OTHER_MEMBER_ID}`);
    expect(request?.body).toEqual({ role: 'MANAGER', version: 1 });
  });

  it('confirms a change to viewer first, saying assignments are cleared (AC-026 c, D-044)', async () => {
    const { api, user } = await openMembers();
    api.on('PATCH', '/projects/:projectId/members/:userId', json(projectMember({ role: 'VIEWER', version: 2 })));

    await user.click(screen.getByRole('combobox', { name: '김철수의 역할' }));
    await user.click(await screen.findByRole('option', { name: '열람자' }));

    const dialog = await screen.findByRole('dialog', { name: '열람자로 변경' });
    expect(dialog).toHaveTextContent('김철수 님을 열람자로 바꿀까요?');
    expect(dialog).toHaveTextContent('담당이 모두 해제됩니다');
    expect(api.callsTo('PATCH', '/projects/:projectId/members/:userId')).toHaveLength(0);
    await user.click(within(dialog).getByRole('button', { name: '열람자로 변경' }));

    expect(await screen.findByText("김철수 님의 역할을 '열람자'(으)로 바꿨습니다.")).toBeInTheDocument();
    expect(api.callsTo('PATCH', '/projects/:projectId/members/:userId')[0]?.body).toEqual({
      role: 'VIEWER',
      version: 1,
    });
  });

  it('sends the version the decision was based on; after a 409 a new confirmation uses the server version', async () => {
    const { api, user } = await openMembers();
    api.on('PATCH', '/projects/:projectId/members/:userId', problem(409, 'VERSION_CONFLICT', { currentVersion: 6 }));

    await user.click(screen.getByRole('combobox', { name: '김철수의 역할' }));
    await user.click(await screen.findByRole('option', { name: '열람자' }));
    const dialog = await screen.findByRole('dialog', { name: '열람자로 변경' });
    await user.click(within(dialog).getByRole('button', { name: '열람자로 변경' }));

    expect(await within(dialog).findByRole('alert')).toHaveTextContent('다른 곳에서 먼저 변경되었습니다.');
    api.on('PATCH', '/projects/:projectId/members/:userId', json(projectMember({ role: 'VIEWER', version: 7 })));
    await user.click(within(dialog).getByRole('button', { name: '열람자로 변경' }));

    expect(await screen.findByText("김철수 님의 역할을 '열람자'(으)로 바꿨습니다.")).toBeInTheDocument();
    const bodies = api.callsTo('PATCH', '/projects/:projectId/members/:userId').map((call) => call.body);
    expect(bodies).toEqual([
      { role: 'VIEWER', version: 1 },
      { role: 'VIEWER', version: 6 },
    ]);
  });

  it('never offers to demote or remove the owner, and says why (D-019b, AC-026 a)', async () => {
    const { region, table } = await openMembers();

    const owner = rowOf(table, '홍길동');
    expect(owner).toHaveTextContent('소유자');
    expect(within(owner).queryByRole('combobox')).not.toBeInTheDocument();
    expect(within(owner).queryByRole('button')).not.toBeInTheDocument();
    expect(region).toHaveTextContent('소유자는 역할을 바꾸거나 제거할 수 없습니다.');
  });

  it('removes a member after a confirmation that names the consequences (AC-027, D-019a)', async () => {
    const { api, user } = await openMembers();
    api.on('DELETE', '/projects/:projectId/members/:userId', noContent());

    await user.click(screen.getByRole('button', { name: '김철수 제거' }));
    const dialog = await screen.findByRole('dialog', { name: '구성원 제거' });
    expect(dialog).toHaveTextContent('김철수 님을 이 프로젝트에서 제거할까요?');
    expect(dialog).toHaveTextContent('담당이 해제되고 모든 업무의 참여자 목록에서 빠지며');
    expect(within(dialog).getByRole('button', { name: '취소' })).toHaveFocus();
    await user.click(within(dialog).getByRole('button', { name: '제거' }));

    expect(await screen.findByText('김철수 님을 프로젝트에서 제거했습니다.')).toBeInTheDocument();
    expect(api.callsTo('DELETE', '/projects/:projectId/members/:userId')[0]?.path).toBe(
      `/projects/${PROJECT_ID}/members/${OTHER_MEMBER_ID}`,
    );
    await waitFor(() => expect(screen.getByRole('heading', { name: '구성원' })).toHaveFocus());
  });

  it('shows a refusal inside the confirmation (422 PROJECT_OWNER_NOT_MANAGER)', async () => {
    const { api, user } = await openMembers();
    api.on('DELETE', '/projects/:projectId/members/:userId', problem(422, 'PROJECT_OWNER_NOT_MANAGER'));

    await user.click(screen.getByRole('button', { name: '김철수 제거' }));
    const dialog = await screen.findByRole('dialog', { name: '구성원 제거' });
    await user.click(within(dialog).getByRole('button', { name: '제거' }));

    expect(await within(dialog).findByRole('alert')).toHaveTextContent(
      '프로젝트 소유자는 관리자여야 합니다. 먼저 소유권을 다른 관리자에게 넘기세요.',
    );
  });

  it('adds a whole team and reports added and skipped (AC-033)', async () => {
    const { api, region, user } = await openMembers();
    api.on('POST', '/projects/:projectId/members/from-team', json({ added: 1, skipped: 1 }));

    await user.click(within(region).getByRole('button', { name: '팀에서 추가' }));
    const dialog = await screen.findByRole('dialog', { name: '팀에서 구성원 추가' });
    await user.click(await within(dialog).findByRole('combobox', { name: '팀' }));
    await user.click(await within(dialog).findByRole('option', { name: '백엔드 (팀원 2명)' }));
    await user.click(within(dialog).getByRole('button', { name: '팀 구성원 추가' }));

    expect(
      await screen.findByText('1명을 추가했습니다. 이미 구성원인 1명은 역할을 그대로 두고 건너뛰었습니다.'),
    ).toBeInTheDocument();
    expect(api.callsTo('POST', '/projects/:projectId/members/from-team')[0]?.body).toEqual({
      teamId: TEAM_ID,
      role: 'MEMBER',
    });
  });

  it('on 409 loads the latest roles, then re-applies with the server version only when asked', async () => {
    const { api, user } = await openMembers();
    api.on('PATCH', '/projects/:projectId/members/:userId', problem(409, 'VERSION_CONFLICT', { currentVersion: 7 }));

    await user.click(screen.getByRole('combobox', { name: '김철수의 역할' }));
    await user.click(await screen.findByRole('option', { name: '관리자' }));

    expect(await screen.findByRole('dialog', { name: '다른 곳에서 먼저 변경되었습니다' })).toBeInTheDocument();
    api.on('PATCH', '/projects/:projectId/members/:userId', json(projectMember({ role: 'MANAGER', version: 8 })));
    await user.click(screen.getByRole('button', { name: '내 변경 다시 적용' }));

    expect(await screen.findByText("김철수 님의 역할을 '관리자'(으)로 바꿨습니다.")).toBeInTheDocument();
    expect(api.callsTo('PATCH', '/projects/:projectId/members/:userId')[1]?.body).toEqual({
      role: 'MANAGER',
      version: 7,
    });
  });

  it('lets a member who is not the owner leave, then shows the workspace projects', async () => {
    const otherOwner = projectMember({ role: 'MANAGER' });
    const shown = project({ ownerId: otherOwner.userId, owner: { id: otherOwner.userId, displayName: '김철수' } });
    const { api, router, table, user } = await openMembers({
      shown,
      members: [meAsProjectMember({ role: 'MEMBER' }), otherOwner],
    });
    api.on('DELETE', '/projects/:projectId/members/:userId', noContent());
    api.on('GET', '/workspaces/:workspaceId', json(teamWorkspace()));
    api.on('GET', '/projects', json(projectPage([])));

    await user.click(within(rowOf(table, '홍길동')).getByRole('button', { name: '탈퇴' }));
    const dialog = await screen.findByRole('dialog', { name: '프로젝트 탈퇴' });
    expect(dialog).toHaveTextContent("'모바일 앱' 프로젝트에서 탈퇴할까요?");
    await user.click(within(dialog).getByRole('button', { name: '탈퇴' }));

    await waitFor(() => expect(router.state.location.pathname).toBe(`/workspaces/${TEAM_WORKSPACE_ID}/projects`));
    expect(api.callsTo('DELETE', '/projects/:projectId/members/:userId')[0]?.path).toBe(
      `/projects/${PROJECT_ID}/members/${USER.id}`,
    );
  });
});

describe('project settings (FR-024, FR-029)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  async function openSettings(setup: Setup = {}) {
    const opened = await openProject(setup);
    await openTab(opened.user, '설정');
    const details = await screen.findByRole('region', { name: '프로젝트 정보' });
    return { ...opened, details };
  }

  it('saves the changed details with the project version (D-009)', async () => {
    const { api, details, user } = await openSettings();
    api.on('PATCH', '/projects/:projectId', (call) => json({ ...project(), ...(call.body as object), version: 3 }));

    const name = within(details).getByRole('textbox', { name: '이름' });
    await user.clear(name);
    await user.type(name, '모바일 앱 v2');
    await user.click(within(details).getByRole('button', { name: '저장' }));

    expect(await screen.findByText('프로젝트 정보를 저장했습니다.')).toBeInTheDocument();
    expect(api.callsTo('PATCH', '/projects/:projectId')[0]?.body).toEqual({ version: 2, name: '모바일 앱 v2' });
  });

  it('checks start ≤ due and shows the server’s 422 INVALID_SCHEDULE at the due date (AC-023)', async () => {
    const { api, details, user } = await openSettings();
    const due = within(details).getByLabelText('마감일');

    await user.clear(due);
    await user.type(due, '2026-10-01');
    await user.click(within(details).getByRole('button', { name: '저장' }));
    expect(due).toHaveAccessibleDescription('마감일은 시작일과 같거나 그 뒤여야 합니다.');
    expect(api.callsTo('PATCH', '/projects/:projectId')).toHaveLength(0);

    api.on('PATCH', '/projects/:projectId', problem(422, 'INVALID_SCHEDULE'));
    await user.clear(due);
    await user.type(due, '2026-11-01');
    await user.click(within(details).getByRole('button', { name: '저장' }));
    await waitFor(() =>
      expect(due).toHaveAccessibleDescription(expect.stringContaining('시작일은 마감일보다 늦을 수 없습니다.')),
    );
  });

  it('on 409 loads the latest project and discards my edit only when asked', async () => {
    const { api, details, user } = await openSettings();
    api.on('PATCH', '/projects/:projectId', problem(409, 'VERSION_CONFLICT', { currentVersion: 3 }));
    api.on('GET', '/projects/:projectId', json(project({ name: '모바일 플랫폼', version: 3 })));

    const name = within(details).getByRole('textbox', { name: '이름' });
    await user.clear(name);
    await user.type(name, '모바일 앱 v2');
    await user.click(within(details).getByRole('button', { name: '저장' }));
    await screen.findByRole('dialog', { name: '다른 곳에서 먼저 변경되었습니다' });
    await user.click(screen.getByRole('button', { name: '버리기' }));

    await waitFor(() => expect(within(details).getByRole('textbox', { name: '이름' })).toHaveValue('모바일 플랫폼'));
    expect(api.callsTo('PATCH', '/projects/:projectId')).toHaveLength(1);
  });

  it('transfers ownership only to an explicit MANAGER member, after confirming (AC-035, D-019b)', async () => {
    const otherManager = projectMember({ role: 'MANAGER' });
    const { api, user } = await openSettings({
      members: [
        meAsProjectMember(),
        otherManager,
        VIEWER_MEMBER,
        projectMember({ userId: NEWBIE_ID, displayName: '박민수', email: 'park@example.com', role: 'MEMBER' }),
      ],
    });
    api.on('PATCH', '/projects/:projectId', (call) =>
      json(project({ ownerId: (call.body as { ownerId: string }).ownerId, version: 3 })),
    );
    const owner = screen.getByRole('region', { name: '소유권 이전' });
    expect(owner).toHaveTextContent('현재 소유자: 홍길동');

    const select = within(owner).getByRole('combobox', { name: '새 소유자' });
    await waitFor(() => expect(select).toBeEnabled());
    await user.click(select);
    const options = within(await within(owner).findByRole('listbox'))
      .getAllByRole('option')
      .map((option) => option.textContent);
    expect(options).toEqual(['김철수 (kim@example.com)']);
    await user.click(within(owner).getByRole('option', { name: '김철수 (kim@example.com)' }));
    await user.click(within(owner).getByRole('button', { name: '소유권 넘기기' }));
    const dialog = await screen.findByRole('dialog', { name: '소유권 이전' });
    expect(dialog).toHaveTextContent('김철수 님에게 소유권을 넘길까요?');
    await user.click(within(dialog).getByRole('button', { name: '소유권 넘기기' }));

    expect(await screen.findByText('소유권을 김철수 님에게 넘겼습니다.')).toBeInTheDocument();
    expect(api.callsTo('PATCH', '/projects/:projectId')[0]?.body).toEqual({ version: 2, ownerId: OTHER_MEMBER_ID });
  });

  it('explains when there is no other manager to hand ownership to', async () => {
    await openSettings();

    const owner = screen.getByRole('region', { name: '소유권 이전' });
    expect(
      await within(owner).findByText(
        '소유권을 넘길 수 있는 다른 관리자가 없습니다. 먼저 구성원 탭에서 관리자를 추가하거나 역할을 바꾸세요.',
      ),
    ).toBeInTheDocument();
    expect(within(owner).queryByRole('button', { name: '소유권 넘기기' })).not.toBeInTheDocument();
  });

  it('archives after a confirmation; the project is then read-only (AC-029)', async () => {
    const { api, details, user } = await openSettings();
    const archived = project({ archived: true, archivedAt: '2026-10-25T05:00:00Z', version: 3 });
    api.on('POST', '/projects/:projectId/archive', json(archived));
    api.on('GET', '/projects/:projectId', json(archived));

    await user.click(screen.getByRole('button', { name: '프로젝트 보관' }));
    const dialog = await screen.findByRole('dialog', { name: '프로젝트 보관' });
    expect(dialog).toHaveTextContent("'모바일 앱' 프로젝트를 보관할까요?");
    await user.click(within(dialog).getByRole('button', { name: '보관' }));

    expect(await screen.findByText('프로젝트를 보관했습니다.')).toBeInTheDocument();
    expect(api.callsTo('POST', '/projects/:projectId/archive')[0]?.body).toEqual({ version: 2 });
    expect(screen.getByText('보관된 프로젝트입니다(읽기 전용).')).toBeInTheDocument();
    expect(within(details).getByRole('textbox', { name: '이름' })).toBeDisabled();
    expect(within(details).queryByRole('button', { name: '저장' })).not.toBeInTheDocument();
  });
});

describe('project screen in English', () => {
  beforeEach(async () => {
    await changeLanguage('en');
  });

  it('translates tabs, status, role and progress', async () => {
    await openProject({ account: { ...USER, locale: 'en' } });

    expect(screen.getAllByRole('tab').map((tab) => tab.textContent)).toEqual([
      'Overview',
      'Members',
      'Workflow',
      'Settings',
    ]);
    expect(screen.getByText('My role: Manager')).toBeInTheDocument();
    const summary = screen.getByRole('region', { name: 'Summary' });
    expect(summary).toHaveTextContent('Active');
    expect(summary).toHaveTextContent('3 members');
    expect(summary).toHaveTextContent('38%');
    expect(normalizeSpaces(summary.textContent)).toContain('Nov 1, 2026 – Dec 31, 2026');
  });
});
