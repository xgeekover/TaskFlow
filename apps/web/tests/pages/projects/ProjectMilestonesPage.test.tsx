import { screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import type { components } from '@/api/generated/schema';
import { changeLanguage } from '@/i18n/i18n';

import { type FakeApi, installFakeApi, json, problem } from '../../support/fake-api';
import { type FakeMilestones, installMilestones, MILESTONE_IDS, milestone } from '../../support/fake-milestones';
import { type FakeTasks, installTasks } from '../../support/fake-tasks';
import {
  PERSONAL_WORKSPACE,
  project,
  PROJECT_ID,
  STATUS_IDS,
  statusRef,
  taskListItem,
  teamWorkspace,
} from '../../support/fixtures';
import { renderRoute } from '../../test-utils';

type Project = components['schemas']['Project'];
type ProjectRole = components['schemas']['ProjectRole'];
type Milestone = components['schemas']['Milestone'];

const M1 = MILESTONE_IDS.m1;
const M2 = MILESTONE_IDS.m2;

function taskId(n: number): string {
  return `0192f5d0-0000-7000-8000-${String(800 + n).padStart(12, '0')}`;
}

/** 로그인(done) and 결제(to do) are linked to "베타 출시", 알림 to "정식 출시"; 검색 and 설정 to none. */
function seedTasks() {
  return [
    taskListItem({
      id: taskId(1),
      title: '로그인',
      statusId: STATUS_IDS.done,
      status: statusRef('done'),
      milestone: { id: M1, name: '베타 출시' },
      createdAt: '2026-10-20T00:00:01Z',
    }),
    taskListItem({ id: taskId(2), title: '결제', milestone: { id: M1, name: '베타 출시' }, createdAt: '2026-10-20T00:00:02Z' }),
    taskListItem({ id: taskId(3), title: '알림', milestone: { id: M2, name: '정식 출시' }, createdAt: '2026-10-20T00:00:03Z' }),
    taskListItem({ id: taskId(4), title: '검색', createdAt: '2026-10-20T00:00:04Z' }),
    taskListItem({ id: taskId(5), title: '설정', createdAt: '2026-10-20T00:00:05Z' }),
  ];
}

function seedMilestones(): Milestone[] {
  return [
    milestone({ id: M2, name: '정식 출시', dueDate: '2026-12-15', version: 2 }),
    milestone({ id: M1, name: '베타 출시', dueDate: '2026-11-20', version: 1 }),
    milestone({ id: MILESTONE_IDS.m3, name: '빈 마일스톤', dueDate: '2026-12-30' }),
  ];
}

interface Setup {
  role?: ProjectRole;
  shown?: Project;
  milestones?: Milestone[];
  path?: string;
  activeLimit?: number;
}

async function openMilestones({ role = 'MANAGER', shown, milestones, path, activeLimit }: Setup = {}) {
  const api: FakeApi = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
  api.on('GET', '/projects/:projectId', json(shown ?? project({ myRole: role })));
  const tasks: FakeTasks = installTasks(api, { tasks: seedTasks() });
  const server: FakeMilestones = installMilestones(api, {
    tasks,
    milestones: milestones ?? seedMilestones(),
    role,
    activeLimit,
  });
  const view = renderRoute(path ?? `/projects/${PROJECT_ID}/milestones`);
  await screen.findByRole('heading', { level: 1, name: '마일스톤' });
  return { api, tasks, server, ...view, user: userEvent.setup() };
}

function table() {
  return screen.getByRole('table', { name: '마일스톤 목록' });
}

function row(name: string) {
  return within(table()).getByRole('row', { name: new RegExp(`^${name}`) });
}

async function openTasksOf(user: ReturnType<typeof userEvent.setup>, name: string) {
  await user.click(await screen.findByRole('button', { name: `'${name}'에 연결된 업무 보기` }));
  return screen.findByRole('region', { name: `'${name}'에 연결된 업무` });
}

describe('project milestones (SCR-12)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('lists the milestones by due date with status, progress ("—" when nothing counts) and linked tasks (FR-121, FR-125)', async () => {
    await openMilestones();
    await screen.findByRole('table', { name: '마일스톤 목록' });

    const names = within(table())
      .getAllByRole('rowheader')
      .map((header) => header.textContent);
    expect(names).toEqual(['베타 출시', '정식 출시', '빈 마일스톤']);
    const beta = row('베타 출시');
    expect(beta).toHaveTextContent('2026. 11. 20.');
    expect(beta).toHaveTextContent('진행 중');
    // One of two linked tasks done: 50 %, written out as a whole percent.
    expect(beta).toHaveTextContent('50%');
    expect(beta).toHaveTextContent('2개');
    expect(row('빈 마일스톤')).toHaveTextContent('진행률—');
    expect(screen.getByRole('button', { name: '새 마일스톤' })).toBeEnabled();
    expect(within(beta).getByRole('button', { name: "'베타 출시' 수정" })).toBeInTheDocument();
    expect(within(beta).getByRole('button', { name: "'베타 출시' 완료 처리" })).toBeInTheDocument();
    expect(within(beta).getByRole('button', { name: "'베타 출시' 보관" })).toBeInTheDocument();
  });

  it('creates a milestone: name and due date required, no status sent (FR-121, D-063)', async () => {
    const { api, user } = await openMilestones();
    await screen.findByRole('table', { name: '마일스톤 목록' });

    await user.click(screen.getByRole('button', { name: '새 마일스톤' }));
    const dialog = await screen.findByRole('dialog', { name: '새 마일스톤' });
    const name = within(dialog).getByRole('textbox', { name: '이름' });
    expect(name).toHaveFocus();
    const due = within(dialog).getByLabelText(/마감일/);
    expect(due).toHaveAttribute('min', '1000-01-01');
    expect(due).toHaveAttribute('max', '9999-12-31');
    await user.click(within(dialog).getByRole('button', { name: '만들기' }));
    expect(name).toHaveAccessibleDescription('이름을 입력하세요.');
    expect(due).toHaveAccessibleDescription(expect.stringContaining('마감일을 입력하세요.'));
    expect(api.callsTo('POST', '/projects/:projectId/milestones')).toHaveLength(0);

    await user.type(name, '  출시 준비  ');
    await user.type(due, '2026-12-01');
    await user.click(within(dialog).getByRole('button', { name: '만들기' }));

    expect(await screen.findByText("'출시 준비' 마일스톤을 만들었습니다.")).toBeInTheDocument();
    expect(api.callsTo('POST', '/projects/:projectId/milestones')[0]?.body).toEqual({
      name: '출시 준비',
      dueDate: '2026-12-01',
      description: null,
    });
    await waitFor(() => expect(within(table()).getAllByRole('rowheader').map((header) => header.textContent)).toEqual([
      '베타 출시',
      '출시 준비',
      '정식 출시',
      '빈 마일스톤',
    ]));
  });

  it('says why a milestone cannot be created beyond the active limit (422 LIMIT_EXCEEDED)', async () => {
    const { user } = await openMilestones({ activeLimit: 3 });
    await screen.findByRole('table', { name: '마일스톤 목록' });

    await user.click(screen.getByRole('button', { name: '새 마일스톤' }));
    const dialog = await screen.findByRole('dialog', { name: '새 마일스톤' });
    await user.type(within(dialog).getByRole('textbox', { name: '이름' }), '네 번째');
    await user.type(within(dialog).getByLabelText(/마감일/), '2026-12-01');
    await user.click(within(dialog).getByRole('button', { name: '만들기' }));

    expect(
      await within(dialog).findByText('활성 마일스톤은 최대 500개입니다. 다른 마일스톤을 보관한 뒤 다시 시도하세요.'),
    ).toBeInTheDocument();
  });

  it('edits with the version and offers to apply the change again after a conflict (409, FR-122)', async () => {
    const { api, server, user } = await openMilestones();
    await screen.findByRole('table', { name: '마일스톤 목록' });
    await user.click(within(row('베타 출시')).getByRole('button', { name: "'베타 출시' 수정" }));
    const dialog = await screen.findByRole('dialog', { name: '마일스톤 수정' });
    const name = within(dialog).getByRole('textbox', { name: '이름' });
    await user.clear(name);
    await user.type(name, '베타 2차');
    server.bump('베타 출시');

    await user.click(within(dialog).getByRole('button', { name: '저장' }));

    const conflict = await screen.findByRole('dialog', { name: '다른 곳에서 먼저 변경되었습니다' });
    expect(api.callsTo('PATCH', '/milestones/:milestoneId')[0]?.body).toEqual({ version: 1, name: '베타 2차' });
    await user.click(within(conflict).getByRole('button', { name: '내 변경 다시 적용' }));
    expect(await screen.findByText("'베타 2차' 마일스톤을 저장했습니다.")).toBeInTheDocument();
    expect(api.callsTo('PATCH', '/milestones/:milestoneId')[1]?.body).toEqual({ version: 2, name: '베타 2차' });
    // Tasks show their milestone's new name (D-064).
    expect(server.linkedTitles('베타 2차')).toEqual(['로그인', '결제']);
  });

  it('completes and reopens a milestone with its version (OPEN ↔ COMPLETED, FR-122)', async () => {
    const { api, user } = await openMilestones();
    await screen.findByRole('table', { name: '마일스톤 목록' });

    await user.click(within(row('베타 출시')).getByRole('button', { name: "'베타 출시' 완료 처리" }));

    expect(await screen.findByText("'베타 출시' 마일스톤을 완료로 표시했습니다.")).toBeInTheDocument();
    expect(api.callsTo('PATCH', '/milestones/:milestoneId')[0]?.body).toEqual({ version: 1, status: 'COMPLETED' });
    const reopen = await within(row('베타 출시')).findByRole('button', { name: "'베타 출시' 다시 열기" });
    expect(row('베타 출시')).toHaveTextContent('완료');
    await waitFor(() => expect(reopen).toHaveFocus());
    await user.click(reopen);
    await waitFor(() =>
      expect(api.callsTo('PATCH', '/milestones/:milestoneId')[1]?.body).toEqual({ version: 2, status: 'OPEN' }),
    );
  });

  it('archives after a confirmation, lists it among the archived ones and restores it (FR-123)', async () => {
    const { api, router, user } = await openMilestones();
    await screen.findByRole('table', { name: '마일스톤 목록' });

    await user.click(within(row('정식 출시')).getByRole('button', { name: "'정식 출시' 보관" }));
    const dialog = await screen.findByRole('dialog', { name: '마일스톤 보관' });
    expect(dialog).toHaveTextContent('이미 연결된 업무는 그대로이며 연결 해제는 할 수 있습니다.');
    await user.click(within(dialog).getByRole('button', { name: '보관' }));

    expect(await screen.findByText("'정식 출시' 마일스톤을 보관했습니다.")).toBeInTheDocument();
    expect(api.callsTo('POST', '/milestones/:milestoneId/archive')[0]?.body).toEqual({ version: 2 });
    await waitFor(() => expect(within(table()).queryByRole('row', { name: /^정식 출시/ })).not.toBeInTheDocument());

    await user.click(screen.getByRole('radio', { name: '보관된 마일스톤' }));
    expect(router.state.location.search).toBe('?archived=true');
    const archived = await screen.findByRole('row', { name: /^정식 출시/ });
    expect(archived).toHaveTextContent('보관됨');
    expect(within(archived).queryByRole('button', { name: /수정/ })).not.toBeInTheDocument();
    await user.click(within(archived).getByRole('button', { name: "'정식 출시' 복원" }));
    expect(await screen.findByText("'정식 출시' 마일스톤을 복원했습니다.")).toBeInTheDocument();
    expect(await screen.findByText('보관된 마일스톤이 없습니다.')).toBeInTheDocument();
  });

  it('says why a milestone cannot be restored beyond the active limit (422)', async () => {
    const { user } = await openMilestones({
      activeLimit: 3,
      milestones: [...seedMilestones(), milestone({ id: '0192f5d0-0000-7000-8000-000000000509', name: '옛 목표', archived: true, archivedAt: '2026-10-30T00:00:00Z' })],
      path: `/projects/${PROJECT_ID}/milestones?archived=true`,
    });

    await user.click(await screen.findByRole('button', { name: "'옛 목표' 복원" }));

    expect(
      await screen.findByText('활성 마일스톤은 최대 500개입니다. 다른 마일스톤을 보관한 뒤 다시 시도하세요.'),
    ).toBeInTheDocument();
  });

  it('shows a milestone\'s linked tasks and unlinks one (FR-124)', async () => {
    const { api, server, user, router } = await openMilestones({ role: 'MEMBER' });
    await screen.findByRole('table', { name: '마일스톤 목록' });

    const panel = await openTasksOf(user, '베타 출시');
    expect(router.state.location.search).toBe(`?milestone=${M1}`);
    expect(api.callsTo('GET', '/projects/:projectId/tasks').at(-1)?.query.get('milestoneId')).toBe(M1);
    const linked = await within(panel).findByRole('table', { name: "'베타 출시'에 연결된 업무 목록" });
    expect(within(linked).getAllByRole('rowheader').map((header) => header.textContent)).toEqual(['결제', '로그인']);

    await user.click(within(panel).getByRole('button', { name: "'결제' 연결 해제" }));

    expect(await screen.findByText("'결제' 업무의 마일스톤 연결을 해제했습니다.")).toBeInTheDocument();
    expect(server.linkedTitles('베타 출시')).toEqual(['로그인']);
    await waitFor(() => expect(within(panel).queryByRole('rowheader', { name: '결제' })).not.toBeInTheDocument());
    await waitFor(() => expect(within(panel).getByRole('button', { name: "'로그인' 연결 해제" })).toHaveFocus());
  });

  it('links several tasks at once, asking first about one linked elsewhere — never moving it silently (D-047, D-065)', async () => {
    const { api, server, user } = await openMilestones({ role: 'MEMBER' });
    await screen.findByRole('table', { name: '마일스톤 목록' });
    const panel = await openTasksOf(user, '베타 출시');
    await within(panel).findByRole('table');

    await user.click(within(panel).getByRole('button', { name: '업무 연결' }));
    const dialog = await screen.findByRole('dialog', { name: '업무 연결: 베타 출시' });
    const picker = within(dialog).getByRole('combobox', { name: '연결할 업무' });
    await user.click(picker);
    // Tasks of this milestone are not offered; a task of another milestone says where it is.
    expect(within(dialog).queryByRole('option', { name: '결제' })).not.toBeInTheDocument();
    await user.click(await screen.findByRole('option', { name: '검색' }));
    await user.click(await screen.findByRole('option', { name: '알림 (현재: 정식 출시)' }));
    await user.click(within(dialog).getByRole('button', { name: '연결' }));

    // Nothing sent yet: the question first.
    expect(await within(dialog).findByText('기존 마일스톤에서 해제하고 연결할까요?')).toBeInTheDocument();
    expect(dialog).toHaveTextContent("'알림' — 현재 '정식 출시'");
    expect(api.callsTo('POST', '/milestones/:milestoneId/tasks')).toHaveLength(0);
    expect(api.callsTo('DELETE', '/milestones/:milestoneId/tasks/:taskId')).toHaveLength(0);

    await user.click(within(dialog).getByRole('button', { name: '해제하고 연결' }));

    expect(await screen.findByText("업무 2개를 '베타 출시'에 연결했습니다.")).toBeInTheDocument();
    expect(api.callsTo('DELETE', '/milestones/:milestoneId/tasks/:taskId').map((call) => call.path)).toEqual([
      `/milestones/${M2}/tasks/${taskId(3)}`,
    ]);
    expect(api.callsTo('POST', '/milestones/:milestoneId/tasks')[0]?.body).toEqual({ taskIds: [taskId(4), taskId(3)] });
    expect(server.linkedTitles('베타 출시')).toEqual(['로그인', '결제', '알림', '검색']);
    expect(server.linkedTitles('정식 출시')).toEqual([]);
  });

  it('keeps a task where it is when the question is answered "back" (D-047)', async () => {
    const { api, server, user } = await openMilestones({ role: 'MEMBER' });
    await screen.findByRole('table', { name: '마일스톤 목록' });
    const panel = await openTasksOf(user, '베타 출시');
    await within(panel).findByRole('table');
    await user.click(within(panel).getByRole('button', { name: '업무 연결' }));
    const dialog = await screen.findByRole('dialog', { name: '업무 연결: 베타 출시' });
    await user.click(within(dialog).getByRole('combobox', { name: '연결할 업무' }));
    await user.click(await screen.findByRole('option', { name: '알림 (현재: 정식 출시)' }));
    await user.click(within(dialog).getByRole('button', { name: '연결' }));

    await user.click(await within(dialog).findByRole('button', { name: '돌아가기' }));

    expect(within(dialog).getByRole('combobox', { name: '연결할 업무' })).toBeInTheDocument();
    expect(api.callsTo('DELETE', '/milestones/:milestoneId/tasks/:taskId')).toHaveLength(0);
    expect(api.callsTo('POST', '/milestones/:milestoneId/tasks')).toHaveLength(0);
    expect(server.linkedTitles('정식 출시')).toEqual(['알림']);
  });

  it('reads the tasks again when one was linked elsewhere meanwhile (409 TASK_ALREADY_IN_MILESTONE) and asks again', async () => {
    const { api, server, user } = await openMilestones({ role: 'MEMBER' });
    await screen.findByRole('table', { name: '마일스톤 목록' });
    const panel = await openTasksOf(user, '베타 출시');
    await within(panel).findByRole('table');
    await user.click(within(panel).getByRole('button', { name: '업무 연결' }));
    const dialog = await screen.findByRole('dialog', { name: '업무 연결: 베타 출시' });
    await user.click(within(dialog).getByRole('combobox', { name: '연결할 업무' }));
    await user.click(await screen.findByRole('option', { name: '설정' }));
    // Someone links 설정 to the other milestone while the dialog is open.
    server.linkBehindTheScenes('설정', '정식 출시');

    await user.click(within(dialog).getByRole('button', { name: '연결' }));

    expect(await within(dialog).findByText('그 사이 다른 곳에서 연결이 바뀌어 다시 확인했습니다.')).toBeInTheDocument();
    expect(dialog).toHaveTextContent("'설정' — 현재 '정식 출시'");
    expect(api.callsTo('GET', '/tasks/:taskId').map((call) => call.path)).toEqual([`/tasks/${taskId(5)}`]);
    expect(server.linkedTitles('정식 출시')).toEqual(['알림', '설정']);

    await user.click(within(dialog).getByRole('button', { name: '해제하고 연결' }));
    expect(await screen.findByText("업무 1개를 '베타 출시'에 연결했습니다.")).toBeInTheDocument();
    expect(server.linkedTitles('정식 출시')).toEqual(['알림']);
  });

  it('says what happened when the link is refused after unlinking (no silent partial result)', async () => {
    const { api, server, user } = await openMilestones({ role: 'MEMBER' });
    await screen.findByRole('table', { name: '마일스톤 목록' });
    const panel = await openTasksOf(user, '베타 출시');
    await within(panel).findByRole('table');
    await user.click(within(panel).getByRole('button', { name: '업무 연결' }));
    const dialog = await screen.findByRole('dialog', { name: '업무 연결: 베타 출시' });
    await user.click(within(dialog).getByRole('combobox', { name: '연결할 업무' }));
    await user.click(await screen.findByRole('option', { name: '알림 (현재: 정식 출시)' }));
    await user.click(within(dialog).getByRole('button', { name: '연결' }));
    api.on('POST', '/milestones/:milestoneId/tasks', problem(409, 'MILESTONE_ARCHIVED'));

    await user.click(await within(dialog).findByRole('button', { name: '해제하고 연결' }));

    expect(await within(dialog).findByText('보관된 마일스톤은 수정하거나 업무를 연결할 수 없습니다.')).toBeInTheDocument();
    expect(dialog).toHaveTextContent('기존 마일스톤에서 해제한 업무가 있지만 연결하지 못했습니다: 알림');
    expect(server.linkedTitles('정식 출시')).toEqual([]);
  });

  it('hides milestone management from members and linking from viewers (D-047, SCR-12)', async () => {
    const member = await openMilestones({ role: 'MEMBER' });
    await screen.findByRole('table', { name: '마일스톤 목록' });
    expect(screen.queryByRole('button', { name: '새 마일스톤' })).not.toBeInTheDocument();
    expect(within(table()).queryByRole('button', { name: /수정|완료 처리|보관|복원/ })).not.toBeInTheDocument();
    expect(screen.getByText('마일스톤을 만들고 고치는 일은 프로젝트 관리자가 합니다.')).toBeInTheDocument();
    member.unmount();

    const viewer = await openMilestones({ role: 'VIEWER' });
    await screen.findByRole('table', { name: '마일스톤 목록' });
    expect(screen.queryByRole('button', { name: '새 마일스톤' })).not.toBeInTheDocument();
    expect(screen.getByText('열람자는 마일스톤과 연결된 업무를 볼 수만 있습니다.')).toBeInTheDocument();
    const panel = await openTasksOf(viewer.user, '베타 출시');
    await within(panel).findByRole('table');
    expect(within(panel).queryByRole('button', { name: '업무 연결' })).not.toBeInTheDocument();
    expect(within(panel).queryByRole('button', { name: /연결 해제/ })).not.toBeInTheDocument();
  });

  it('lets an archived milestone lose its links but take no new ones (FR-123)', async () => {
    const { user } = await openMilestones({
      role: 'MEMBER',
      milestones: [milestone({ id: M1, name: '베타 출시', archived: true, archivedAt: '2026-10-30T00:00:00Z' })],
      path: `/projects/${PROJECT_ID}/milestones?archived=true`,
    });

    const panel = await openTasksOf(user, '베타 출시');
    await within(panel).findByRole('table');
    expect(within(panel).queryByRole('button', { name: '업무 연결' })).not.toBeInTheDocument();
    expect(within(panel).getByText(/보관된 마일스톤에는 업무를 연결할 수 없습니다/)).toBeInTheDocument();
    expect(within(panel).getByRole('button', { name: "'결제' 연결 해제" })).toBeInTheDocument();
  });

  it('says so when there are no milestones, and shows "not found" for a project I cannot read', async () => {
    const empty = await openMilestones({ milestones: [] });
    expect(await screen.findByRole('heading', { name: '마일스톤이 없습니다' })).toBeInTheDocument();
    expect(screen.getByText('새 마일스톤을 만들어 목표일과 업무를 묶어 보세요.')).toBeInTheDocument();
    empty.unmount();

    const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
    api.on('GET', '/projects/:projectId', problem(404, 'RESOURCE_NOT_FOUND'));
    renderRoute(`/projects/${PROJECT_ID}/milestones`);
    expect(await screen.findByRole('heading', { level: 1, name: '찾을 수 없거나 접근 권한이 없습니다' })).toBeInTheDocument();
    expect(api.callsTo('GET', '/projects/:projectId/milestones')).toHaveLength(0);
  });

  it('offers a retry when the milestones cannot be loaded', async () => {
    const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
    api.on('GET', '/projects/:projectId', json(project()));
    api.on('GET', '/projects/:projectId/milestones', problem(500, 'INTERNAL_ERROR'));
    renderRoute(`/projects/${PROJECT_ID}/milestones`);

    expect(await screen.findByText('오류 추적 ID: trace-test-1')).toBeInTheDocument();
    api.on('GET', '/projects/:projectId/milestones', json({ items: [milestone()] }));
    await userEvent.setup().click(screen.getByRole('button', { name: '다시 시도' }));
    expect(await screen.findByRole('table', { name: '마일스톤 목록' })).toBeInTheDocument();
  });
});
