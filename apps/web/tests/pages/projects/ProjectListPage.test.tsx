import { screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import type { components } from '@/api/generated/schema';
import { changeLanguage } from '@/i18n/i18n';

import { type ApiCall, installFakeApi, json, problem } from '../../support/fake-api';
import { installProjectDashboard, projectDashboard } from '../../support/fake-dashboard';
import {
  meAsProjectMember,
  PERSONAL_WORKSPACE,
  personalProject,
  project,
  projectPage,
  task,
  taskCounts,
  taskPage,
  team,
  TEAM_ID,
  TEAM_WORKSPACE_ID,
  teamWorkspace,
  USER,
  workflowStatuses,
} from '../../support/fixtures';
import { normalizeSpaces, renderRoute } from '../../test-utils';

type Project = components['schemas']['Project'];
type Workspace = components['schemas']['Workspace'];
type CurrentUser = components['schemas']['CurrentUser'];

const SECOND_PROJECT = project({
  id: '0192f5d0-0000-7000-8000-0000000000d3',
  name: '웹사이트',
  status: 'ON_HOLD',
  myRole: 'VIEWER',
  startDate: null,
  dueDate: '2026-12-24',
  memberCount: 1,
  taskCounts: taskCounts({ total: 0, notStarted: 0, inProgress: 0, done: 0, cancelled: 0, overdue: 0, progress: null }),
});

/** The default-project lookup (`sort=createdAt,asc&size=1`) and the list share `GET /projects`. */
function isDefaultLookup(call: ApiCall): boolean {
  return call.query.get('sort') === 'createdAt,asc' && call.query.get('size') === '1';
}

interface Setup {
  workspace?: Workspace;
  projects?: Project[];
  /** The personal default project, or `null` when there is none. */
  defaultProject?: Project | null;
  path?: string;
  account?: CurrentUser;
}

async function openList({
  workspace = teamWorkspace(),
  projects = [project(), SECOND_PROJECT],
  defaultProject = personalProject(),
  path,
  account = USER,
}: Setup = {}) {
  const api = installFakeApi({ user: account, workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
  api.on('GET', '/workspaces/:workspaceId', json(workspace));
  api.on('GET', '/workspaces/:workspaceId/teams', json({ items: [team()] }));
  api.on('GET', '/projects', (call) =>
    json(isDefaultLookup(call) ? projectPage(defaultProject ? [defaultProject] : []) : projectPage(projects)),
  );
  const view = renderRoute(path ?? `/workspaces/${workspace.id}/projects`);
  await screen.findByRole('heading', { level: 1, name: account.locale === 'en' ? 'Projects' : '프로젝트' });
  return { api, ...view, user: userEvent.setup() };
}

function listCalls(calls: ApiCall[]): ApiCall[] {
  return calls.filter((call) => !isDefaultLookup(call));
}

describe('project list (SCR-07)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('lists the projects I can access with status, period, progress and my role in text', async () => {
    const { api } = await openList();

    const items = await within(screen.getByRole('main')).findAllByRole('listitem');
    expect(items).toHaveLength(2);
    const [first, second] = items as [HTMLElement, HTMLElement];
    expect(within(first).getByRole('link', { name: '모바일 앱' })).toHaveAttribute('href', `/projects/${project().id}`);
    expect(first).toHaveTextContent('진행 중');
    expect(normalizeSpaces(first.textContent)).toContain('2026. 11. 1. ~ 2026. 12. 31.');
    expect(first).toHaveTextContent('내 역할: 관리자');
    expect(first).toHaveTextContent('구성원 3명');
    expect(first).toHaveTextContent('38%');
    expect(first).toHaveTextContent('업무 10개 · 완료 3개');
    expect(second).toHaveTextContent('보류');
    expect(second).toHaveTextContent('내 역할: 열람자');
    expect(normalizeSpaces(second.textContent)).toContain('2026. 12. 24.까지');
    expect(second).toHaveTextContent('진행률—');
    const [request] = listCalls(api.callsTo('GET', '/projects'));
    expect(request?.query.get('workspaceId')).toBe(TEAM_WORKSPACE_ID);
    expect(request?.query.has('archived')).toBe(false);
  });

  it('keeps the archived view in the URL and asks for archived projects only (FR-022, D-018)', async () => {
    const { api, router, user } = await openList();
    await within(screen.getByRole('main')).findAllByRole('listitem');
    api.on('GET', '/projects', json(projectPage([])));

    await user.click(screen.getByRole('radio', { name: '보관된 프로젝트' }));

    expect(await screen.findByText('보관된 프로젝트가 없습니다.')).toBeInTheDocument();
    expect(router.state.location.search).toBe('?archived=true');
    expect(listCalls(api.callsTo('GET', '/projects')).at(-1)?.query.get('archived')).toBe('true');
  });

  it('suggests creating the first project when there is none', async () => {
    await openList({ projects: [] });

    expect(await screen.findByRole('heading', { name: '아직 프로젝트가 없습니다' })).toBeInTheDocument();
    expect(screen.getAllByRole('button', { name: '새 프로젝트' })).toHaveLength(2);
  });

  it('creates a project: checks name and dates, offers the workspace teams, then opens it (AC-021, AC-023)', async () => {
    const { api, router, user } = await openList();
    const created = project({ id: '0192f5d0-0000-7000-8000-0000000000d7', name: '결제 시스템', teamId: TEAM_ID });
    api.on('POST', '/projects', json(created, 201));
    api.on('GET', '/projects/:projectId', json(created));
    api.on('GET', '/projects/:projectId/tasks', json(taskPage([])));
    api.on('GET', '/projects/:projectId/members', json({ items: [meAsProjectMember()] }));
    api.on('GET', '/projects/:projectId/workflow-statuses', json({ items: workflowStatuses() }));
    // The new project opens on its overview, which shows its project dashboard (Phase 7).
    installProjectDashboard(api, projectDashboard(created));

    await user.click(screen.getByRole('button', { name: '새 프로젝트' }));
    const dialog = await screen.findByRole('dialog', { name: '새 프로젝트' });
    const name = within(dialog).getByRole('textbox', { name: '이름' });
    expect(name).toHaveFocus();
    await user.click(within(dialog).getByRole('button', { name: '만들기' }));
    expect(name).toHaveAccessibleDescription('이름을 입력하세요.');

    await user.type(name, ' 결제 시스템 ');
    const due = within(dialog).getByLabelText('마감일');
    await user.type(within(dialog).getByLabelText('시작일'), '2026-12-01');
    await user.type(due, '2026-11-01');
    await user.click(within(dialog).getByRole('button', { name: '만들기' }));
    expect(due).toHaveAccessibleDescription('마감일은 시작일과 같거나 그 뒤여야 합니다.');
    expect(api.callsTo('POST', '/projects')).toHaveLength(0);

    await user.clear(due);
    await user.type(due, '2026-12-01');
    expect(within(dialog).getByRole('combobox', { name: '상태' })).toHaveValue('진행 중');
    const teamSelect = await within(dialog).findByRole('combobox', { name: '팀' });
    await waitFor(() => expect(teamSelect).toBeEnabled());
    expect(teamSelect).toHaveValue('팀 없음');
    await user.click(teamSelect);
    await user.click(await within(dialog).findByRole('option', { name: '백엔드' }));
    await user.click(within(dialog).getByRole('button', { name: '만들기' }));

    await waitFor(() => expect(router.state.location.pathname).toBe(`/projects/${created.id}`));
    expect(await screen.findByText("'결제 시스템' 프로젝트를 만들었습니다.")).toBeInTheDocument();
    expect(api.callsTo('POST', '/projects')[0]?.body).toEqual({
      workspaceId: TEAM_WORKSPACE_ID,
      name: '결제 시스템',
      description: null,
      status: 'ACTIVE',
      startDate: '2026-12-01',
      dueDate: '2026-12-01',
      teamId: TEAM_ID,
    });
  });

  it.each([
    ['INVALID_SCHEDULE', '마감일', '시작일은 마감일보다 늦을 수 없습니다.'],
    ['TEAM_NOT_IN_WORKSPACE', '팀', '이 워크스페이스의 팀이 아닙니다.'],
  ] as const)('shows 422 %s next to its input', async (code, label, message) => {
    const { api, user } = await openList();
    api.on('POST', '/projects', problem(422, code));

    await user.click(screen.getByRole('button', { name: '새 프로젝트' }));
    const dialog = await screen.findByRole('dialog', { name: '새 프로젝트' });
    await user.type(within(dialog).getByRole('textbox', { name: '이름' }), '결제 시스템');
    await within(dialog).findByRole('combobox', { name: '팀' });
    await user.click(within(dialog).getByRole('button', { name: '만들기' }));

    const input = label === '팀' ? within(dialog).getByRole('combobox', { name: '팀' }) : within(dialog).getByLabelText(label);
    await waitFor(() => expect(input).toHaveAccessibleDescription(expect.stringContaining(message)));
  });

  it('shows "not found or no access" for a workspace I do not belong to (D-010)', async () => {
    const api = installFakeApi();
    api.on('GET', '/workspaces/:workspaceId', problem(404, 'RESOURCE_NOT_FOUND'));
    renderRoute(`/workspaces/${TEAM_WORKSPACE_ID}/projects`);

    expect(
      await screen.findByRole('heading', { level: 1, name: '찾을 수 없거나 접근 권한이 없습니다' }),
    ).toBeInTheDocument();
  });
});

describe('my to-dos in the personal workspace (FR-042, AC-041)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('adds a to-do to the default project — the oldest active one — assigned to me', async () => {
    const { api, user } = await openList({ workspace: PERSONAL_WORKSPACE, projects: [personalProject()] });
    api.on('POST', '/projects/:projectId/tasks', json(task({ title: '우유 사기', projectId: personalProject().id }), 201));
    const todos = screen.getByRole('region', { name: '내 할 일' });
    const box = await within(todos).findByRole('textbox', { name: '할 일 추가' });

    expect(todos).toHaveTextContent("기본 프로젝트 '내 할 일'에 추가되고 담당자는 내가 됩니다.");
    expect(within(todos).getByRole('link', { name: '할 일 모두 보기' })).toHaveAttribute(
      'href',
      `/projects/${personalProject().id}`,
    );
    const lookup = api.callsTo('GET', '/projects').find(isDefaultLookup);
    expect(lookup?.query.get('workspaceId')).toBe(PERSONAL_WORKSPACE.id);

    await user.type(box, '우유 사기{Enter}');

    expect(await screen.findByText("'우유 사기' 할 일을 추가했습니다.")).toBeInTheDocument();
    const [request] = api.callsTo('POST', '/projects/:projectId/tasks');
    expect(request?.path).toBe(`/projects/${personalProject().id}/tasks`);
    expect(request?.body).toEqual({ title: '우유 사기', assigneeId: USER.id });
    expect(box).toHaveValue('');
    expect(box).toHaveFocus();
  });

  it('offers to create the default project when there is none yet, named in the UI language', async () => {
    let created = false;
    const { api, user } = await openList({ workspace: PERSONAL_WORKSPACE, projects: [], defaultProject: null });
    api.on('GET', '/projects', (call) =>
      json(projectPage(isDefaultLookup(call) && created ? [personalProject()] : [])),
    );
    api.on('POST', '/projects', () => {
      created = true;
      return json(personalProject(), 201);
    });
    const todos = screen.getByRole('region', { name: '내 할 일' });

    expect(await within(todos).findByText('할 일을 담을 기본 프로젝트가 없습니다')).toBeInTheDocument();
    await user.click(within(todos).getByRole('button', { name: '기본 프로젝트 만들기' }));

    expect(await screen.findByText("기본 프로젝트 '내 할 일'을(를) 만들었습니다.")).toBeInTheDocument();
    expect(api.callsTo('POST', '/projects')[0]?.body).toEqual({ workspaceId: PERSONAL_WORKSPACE.id, name: '내 할 일' });
    expect(await within(todos).findByRole('textbox', { name: '할 일 추가' })).toBeInTheDocument();
  });

  it('offers no team choice when creating a project in the personal workspace', async () => {
    const { user } = await openList({ workspace: PERSONAL_WORKSPACE, projects: [personalProject()] });

    await user.click(screen.getByRole('button', { name: '새 프로젝트' }));
    const dialog = await screen.findByRole('dialog', { name: '새 프로젝트' });

    expect(within(dialog).queryByRole('combobox', { name: '팀' })).not.toBeInTheDocument();
  });
});

describe('project list in English', () => {
  beforeEach(async () => {
    await changeLanguage('en');
  });

  it('shows statuses, roles, dates and the personal to-do box in English', async () => {
    await openList({ account: { ...USER, locale: 'en' } });

    const [first] = (await within(screen.getByRole('main')).findAllByRole('listitem')) as [HTMLElement];
    expect(first).toHaveTextContent('Active');
    expect(first).toHaveTextContent('My role: Manager');
    expect(first).toHaveTextContent('3 members');
    expect(normalizeSpaces(first.textContent)).toContain('Nov 1, 2026 – Dec 31, 2026');
    expect(screen.getByRole('radio', { name: 'Archived projects' })).toBeInTheDocument();
  });
});
