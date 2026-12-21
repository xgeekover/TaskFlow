import { act, screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import type { components } from '@/api/generated/schema';
import { DASHBOARD_POLL_INTERVAL_MS } from '@/features/dashboard/api';
import { changeLanguage } from '@/i18n/i18n';

import { type FakeApi, installFakeApi, json, problem } from '../../support/fake-api';
import {
  dashboardOverview,
  type FakeDashboard,
  type FakeDashboardOptions,
  installDashboard,
  isDefaultProjectLookup,
  NO_COUNTS,
  SERVER_TODAY,
} from '../../support/fake-dashboard';
import {
  OTHER_MEMBER_ID,
  PERSONAL_PROJECT_ID,
  PERSONAL_WORKSPACE,
  personalProject,
  project,
  PROJECT_ID,
  statusRef,
  STATUS_IDS,
  task,
  taskCounts,
  taskSummary,
  teamWorkspace,
  USER,
} from '../../support/fixtures';
import { normalizeSpaces, renderRoute } from '../../test-utils';

type TaskSummary = components['schemas']['TaskSummary'];
type TaskCounts = components['schemas']['TaskCounts'];

const ME = { id: USER.id, displayName: USER.displayName };
const KIM = { id: OTHER_MEMBER_ID, displayName: '김철수' };
const MOBILE = { id: PROJECT_ID, name: '모바일 앱', workspaceId: teamWorkspace().id };
const PERSONAL = { id: PERSONAL_PROJECT_ID, name: '내 할 일', workspaceId: PERSONAL_WORKSPACE.id };

let sequence = 0;

/** A task summary with its own id (the server's flags `overdue`/`dueSoon` are given, never worked out here). */
function item(overrides: Partial<TaskSummary>): TaskSummary {
  sequence += 1;
  return taskSummary({ id: `0192f5d0-0000-7000-8000-${String(0x300000 + sequence).padStart(12, '0')}`, ...overrides });
}

/** My counts with distinct numbers, so a swapped field would show (D-015: done and cancelled apart). */
const MY_COUNTS: TaskCounts = {
  total: 14,
  notStarted: 4,
  inProgress: 2,
  done: 7,
  cancelled: 1,
  overdue: 1,
  dueSoon: 2,
  progress: 7 / 13,
};

function overdueTasks(): TaskSummary[] {
  return [
    item({ title: '결제 연동', project: MOBILE, assigneeId: ME.id, assignee: ME, dueDate: '2026-11-07', overdue: true }),
    item({ title: '배너 교체', project: MOBILE, assigneeId: KIM.id, assignee: KIM, dueDate: '2026-11-09', overdue: true }),
    item({ title: '약관 검토', project: MOBILE, dueDate: '2026-10-31', overdue: true, priority: 'HIGH' }),
  ];
}

function dueSoonTasks(): TaskSummary[] {
  return [
    item({
      title: '디자인 리뷰',
      project: MOBILE,
      statusId: STATUS_IDS.doing,
      status: statusRef('doing'),
      assigneeId: ME.id,
      assignee: ME,
      dueDate: '2026-11-12',
      dueSoon: true,
    }),
    item({
      title: '우유 사기',
      projectId: PERSONAL_PROJECT_ID,
      project: PERSONAL,
      assigneeId: ME.id,
      assignee: ME,
      dueDate: SERVER_TODAY,
      dueSoon: true,
    }),
    // Assigned to me but not due soon: not in the list.
    item({ title: '분기 회고', project: MOBILE, assigneeId: ME.id, assignee: ME, dueDate: '2026-12-20' }),
  ];
}

function defaults(): FakeDashboardOptions {
  return {
    overview: dashboardOverview({ projectCount: 2, myTasks: MY_COUNTS, allTasks: taskCounts() }),
    myTasks: dueSoonTasks(),
    overdue: overdueTasks(),
    projects: [project(), personalProject({ taskCounts: taskCounts({ total: 4, done: 1, cancelled: 0, progress: 0.5 }) })],
    defaultProject: personalProject(),
  };
}

async function openDashboard(options: FakeDashboardOptions = {}, path = '/', account = USER) {
  const api = installFakeApi({ user: account, workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
  const server = installDashboard(api, { ...defaults(), ...options });
  const view = renderRoute(path);
  await screen.findByRole('heading', { level: 1, name: account.locale === 'en' ? 'Dashboard' : '대시보드' });
  return { api, server, ...view };
}

function region(name: string): HTMLElement {
  return screen.getByRole('region', { name });
}

/** The count tiles of a region as label → number, in screen order. */
function tilesOf(container: HTMLElement): [string, string][] {
  return within(container)
    .getAllByRole('term')
    .map((term) => [term.textContent ?? '', term.parentElement?.querySelector('dd')?.textContent ?? '']);
}

/** The tile's number (the definition next to a term). */
function definitionOf(term: HTMLElement): HTMLElement {
  const definition = term.parentElement?.querySelector('dd');
  if (!definition) {
    throw new Error(`No definition for "${term.textContent ?? ''}"`);
  }
  return definition;
}

/**
 * A deterministic stand-in for axe 4.14's `label-content-name-mismatch` (WCAG 2.5.3, DEF-20261102-01): the words of
 * the visible text appear in the accessible name as whole words, in order — "1" is in "지연 1, …" but not in "지연 1건".
 */
function visibleTextIsInName(visible: string, name: string): boolean {
  const words = (text: string) => text.toLowerCase().split(/[^\p{L}\p{N}]+/u).filter(Boolean);
  const [shown, named] = [words(visible), words(name)];
  return named.some((_, start) => shown.every((word, offset) => named[start + offset] === word));
}

function rowsOf(table: HTMLElement): HTMLElement[] {
  return within(table).getAllByRole('row').slice(1);
}

function titlesOf(table: HTMLElement): string[] {
  return rowsOf(table).map((row) => within(row).getByRole('rowheader').textContent ?? '');
}

function calls(api: FakeApi, path: string) {
  return api.callsTo('GET', path);
}

function projectListCalls(api: FakeApi) {
  return calls(api, '/projects').filter((call) => !isDefaultProjectLookup(call));
}

/** What the browser does when the tab is hidden or shown again (TanStack Query listens for `visibilitychange`). */
function setVisibility(state: DocumentVisibilityState) {
  Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => state });
  act(() => {
    document.dispatchEvent(new Event('visibilitychange', { bubbles: true }));
  });
}

/** Moves the clock on and lets the requests it started settle. */
async function wait(ms: number) {
  await act(() => vi.advanceTimersByTimeAsync(ms));
}

describe('integrated dashboard (SCR-04, FR-241~244, FR-261~264)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  afterEach(() => {
    vi.useRealTimers();
    Reflect.deleteProperty(document, 'visibilityState');
  });

  it('shows my counts exactly as the overview sent them, done and cancelled apart (FR-241, D-015, TS-07)', async () => {
    const { api } = await openDashboard();

    const summary = region('내 담당 업무');
    await within(summary).findAllByRole('term');
    expect(tilesOf(summary)).toEqual([
      ['전체', '14'],
      ['시작 전', '4'],
      ['진행 중', '2'],
      ['완료', '7'],
      ['취소', '1'],
      ['지연', '1'],
      ['마감 임박', '2'],
    ]);
    expect(summary).toHaveTextContent('마감 임박은 오늘부터 3일 안에 마감되는 업무입니다.');
    expect(within(summary).getByRole('link', { name: '내 업무 모두 보기' })).toHaveAttribute('href', '/my-tasks');
    // "Today" is the server's, in my time zone (D-007).
    expect(normalizeSpaces(screen.getByText(/^오늘: /).textContent)).toContain('오늘: 2026. 11. 10.');
    // The integrated dashboard covers every workspace: no `workspaceId`.
    expect(calls(api, '/dashboard/overview')[0]?.query.toString()).toBe('');
  });

  it('says when nothing is assigned to me, with the personal quick add right there (SCR-04 빈 상태)', async () => {
    await openDashboard({ overview: dashboardOverview({ myTasks: NO_COUNTS }) });

    const summary = region('내 담당 업무');
    expect(await within(summary).findByRole('heading', { name: '배정된 업무가 없습니다' })).toBeInTheDocument();
    expect(summary).toHaveTextContent("'내 할 일'에 적으면 바로 내가 담당한 업무가 됩니다.");
    expect(within(summary).queryByRole('term')).not.toBeInTheDocument();
    expect(await within(region('내 할 일')).findByRole('textbox', { name: '할 일 추가' })).toBeInTheDocument();
  });

  it('lists overdue tasks with project, assignee, due date and days counted from the server\'s today — not the browser\'s (FR-263, D-081)', async () => {
    // The machine believes it is months later: days overdue must not follow it.
    vi.useFakeTimers({ shouldAdvanceTime: true, now: new Date('2027-03-01T03:00:00Z') });
    const tasks = overdueTasks();
    const { api } = await openDashboard({ overdue: tasks });

    const table = await within(region('지연 업무')).findByRole('table', { name: '지연 업무 목록' });
    // The server's order: due date ascending = the longest overdue first (A-24).
    expect(titlesOf(table)).toEqual(['약관 검토', '결제 연동', '배너 교체']);
    const [first, second, third] = rowsOf(table);
    expect(normalizeSpaces(first?.textContent)).toContain('2026. 10. 31.');
    expect(first).toHaveTextContent('미배정');
    expect(first).toHaveTextContent('10일');
    expect(second).toHaveTextContent('홍길동');
    expect(second).toHaveTextContent('3일');
    expect(third).toHaveTextContent('김철수');
    expect(third).toHaveTextContent('1일');
    // FR-262: the label is text (with an icon), not a colour.
    for (const row of rowsOf(table)) {
      expect(within(row).getByText('지연')).toBeInTheDocument();
    }
    expect(within(first ?? table).getByRole('link', { name: '모바일 앱' })).toHaveAttribute('href', `/projects/${PROJECT_ID}`);
    // A row opens its task (SCR-14).
    expect(within(table).getByRole('link', { name: '결제 연동' })).toHaveAttribute('href', `/tasks/${tasks[0]?.id ?? ''}`);
    expect(region('지연 업무')).toHaveTextContent('총 3개');
    const [request] = calls(api, '/dashboard/overdue');
    expect(request?.query.getAll('assigneeId')).toEqual([]);
    expect(request?.query.get('sort')).toBeNull();
    expect(request?.query.get('page')).toBe('0');
  });

  it('"mine only" asks with my id as assigneeId and keeps the choice in the URL (FR-263, A-24)', async () => {
    const user = userEvent.setup();
    const { api, router } = await openDashboard();
    const section = region('지연 업무');
    await within(section).findByRole('table', { name: '지연 업무 목록' });

    const mine = within(section).getByRole('switch', { name: '내 담당만' });
    expect(mine).not.toBeChecked();
    await user.click(mine);

    await waitFor(() => expect(router.state.location.search).toBe('?overdueMine=true'));
    await waitFor(() => expect(titlesOf(within(section).getByRole('table', { name: '지연 업무 목록' }))).toEqual(['결제 연동']));
    expect(calls(api, '/dashboard/overdue').at(-1)?.query.getAll('assigneeId')).toEqual([USER.id]);
    expect(mine).toBeChecked();
    expect(section).toHaveTextContent('총 1개');

    await user.click(mine);
    await waitFor(() => expect(router.state.location.search).toBe(''));
    await waitFor(() => expect(titlesOf(within(section).getByRole('table', { name: '지연 업무 목록' }))).toHaveLength(3));
    // Back to everyone's tasks: the first answer, still fresh — "mine only" was asked for with my id and nothing else.
    expect(calls(api, '/dashboard/overdue').map((call) => call.query.getAll('assigneeId'))).toEqual([[], [USER.id]]);
  });

  it('opens with "mine only" from the address, and says when none of my tasks is overdue', async () => {
    const { api } = await openDashboard({ overdue: overdueTasks().filter((one) => one.assigneeId !== USER.id) }, '/?overdueMine=true');

    const section = region('지연 업무');
    expect(await within(section).findByText('내가 담당한 업무 중 지연된 업무가 없습니다.')).toBeInTheDocument();
    expect(within(section).getByRole('switch', { name: '내 담당만' })).toBeChecked();
    expect(calls(api, '/dashboard/overdue').map((call) => call.query.getAll('assigneeId'))).toEqual([[USER.id]]);
  });

  it('pages the overdue list in the URL', async () => {
    const user = userEvent.setup();
    const many = Array.from({ length: 12 }, (_, index) =>
      item({ title: `지연 ${String(index + 1).padStart(2, '0')}`, project: MOBILE, dueDate: `2026-10-${String(index + 10)}`, overdue: true }),
    );
    const { api, router } = await openDashboard({ overdue: many });
    const section = region('지연 업무');
    const table = await within(section).findByRole('table', { name: '지연 업무 목록' });
    expect(rowsOf(table)).toHaveLength(10);

    await user.click(within(within(section).getByRole('navigation', { name: '지연 업무 목록 페이지' })).getByRole('button', { name: '2 페이지' }));

    await waitFor(() => expect(router.state.location.search).toBe('?overduePage=2'));
    await waitFor(() => expect(titlesOf(within(section).getByRole('table', { name: '지연 업무 목록' }))).toEqual(['지연 11', '지연 12']));
    expect(calls(api, '/dashboard/overdue').at(-1)?.query.get('page')).toBe('1');
    expect(section).toHaveTextContent('총 12개');
  });

  it('lists my tasks due soon, the earliest due date first, with the due soon label (FR-264)', async () => {
    const { api } = await openDashboard();

    const section = region('마감 임박 업무');
    const table = await within(section).findByRole('table', { name: '마감 임박 업무 목록' });
    expect(titlesOf(table)).toEqual(['우유 사기', '디자인 리뷰']);
    for (const row of rowsOf(table)) {
      expect(within(row).getByText('마감 임박')).toBeInTheDocument();
    }
    expect(rowsOf(table)[1]).toHaveTextContent('진행 중');
    expect(within(table).getByRole('link', { name: '내 할 일' })).toHaveAttribute('href', `/projects/${PERSONAL_PROJECT_ID}`);
    expect(section).toHaveTextContent('내가 담당한 업무 중 오늘부터 3일 안에 마감되는 업무입니다.');
    const [request] = calls(api, '/dashboard/my-tasks');
    expect(request?.query.get('dueSoon')).toBe('true');
    expect(request?.query.getAll('statusCategory')).toEqual([]);
    expect(request?.query.get('size')).toBe('10');
  });

  it('says when nothing is overdue or due soon', async () => {
    await openDashboard({ overdue: [], myTasks: [] });

    expect(await within(region('지연 업무')).findByText('지연된 업무가 없습니다.')).toBeInTheDocument();
    expect(await within(region('마감 임박 업무')).findByText('마감이 임박한 업무가 없습니다.')).toBeInTheDocument();
  });

  it('shows each project\'s progress as the server computed it, rounded only — never worked out again (FR-241, TS-07)', async () => {
    const { api } = await openDashboard({
      projects: [
        project(),
        // done ÷ total would be 25 % — the server's 50 % is what counts (cancelled work aside, D-015).
        personalProject({ taskCounts: taskCounts({ total: 4, notStarted: 3, inProgress: 0, done: 1, cancelled: 0, progress: 0.5 }) }),
        project({ id: '0192f5d0-0000-7000-8000-0000000000d3', name: '빈 프로젝트', taskCounts: NO_COUNTS }),
        project({ id: '0192f5d0-0000-7000-8000-0000000000d4', name: '삼분의 일', taskCounts: taskCounts({ progress: 1 / 3 }) }),
        project({ id: '0192f5d0-0000-7000-8000-0000000000d5', name: '삼분의 이', taskCounts: taskCounts({ progress: 2 / 3 }) }),
      ],
    });

    const section = region('프로젝트 진행률');
    const cards = await within(section).findAllByRole('listitem');
    const progressOf = (name: string) => {
      const card = cards.find((candidate) => within(candidate).queryByRole('link', { name }));
      if (!card) {
        throw new Error(`No card for ${name}`);
      }
      return { card, bar: within(card).queryByRole('progressbar', { name: '진행률' }) };
    };
    expect(progressOf('모바일 앱').bar).toHaveAttribute('aria-valuenow', '38');
    expect(progressOf('모바일 앱').card).toHaveTextContent('38%');
    expect(progressOf('모바일 앱').card).toHaveTextContent('업무 10개 · 완료 3개');
    expect(progressOf('모바일 앱').card).toHaveTextContent('워크스페이스: 디자인팀');
    expect(progressOf('내 할 일').card).toHaveTextContent('50%');
    expect(progressOf('내 할 일').card).not.toHaveTextContent('25%');
    expect(progressOf('내 할 일').card).toHaveTextContent('워크스페이스: 개인 워크스페이스');
    expect(progressOf('빈 프로젝트').bar).not.toBeInTheDocument();
    expect(progressOf('빈 프로젝트').card).toHaveTextContent('진행률—');
    expect(progressOf('삼분의 일').card).toHaveTextContent('33%');
    expect(progressOf('삼분의 이').card).toHaveTextContent('67%');
    expect(within(progressOf('모바일 앱').card).getByRole('link', { name: '모바일 앱' })).toHaveAttribute('href', `/projects/${PROJECT_ID}`);
    expect(section).toHaveTextContent('총 5개');
    // Every workspace: no `workspaceId`.
    expect(projectListCalls(api)[0]?.query.get('workspaceId')).toBeNull();
  });

  it('without any project, shows the way to create one (SCR-04 빈 상태)', async () => {
    await openDashboard({ projects: [] });

    const section = region('프로젝트 진행률');
    expect(await within(section).findByRole('heading', { name: '아직 프로젝트가 없습니다' })).toBeInTheDocument();
    expect(within(section).getByRole('link', { name: '프로젝트 목록 열기' })).toHaveAttribute(
      'href',
      `/workspaces/${PERSONAL_WORKSPACE.id}/projects`,
    );
  });

  it('shows skeletons while loading, then the numbers', async () => {
    let release: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
    const server = installDashboard(api, defaults());
    api.on('GET', '/dashboard/overview', async () => {
      await gate;
      return json(server.overview);
    });
    renderRoute('/');
    await screen.findByRole('heading', { level: 1, name: '대시보드' });

    const summary = region('내 담당 업무');
    expect(within(summary).getByRole('status')).toHaveTextContent('불러오는 중');
    release();
    expect(await within(summary).findAllByRole('term')).toHaveLength(7);
    expect(within(summary).queryByRole('status')).not.toBeInTheDocument();
  });

  it('shows a failed load with a retry, and the numbers after it', async () => {
    const user = userEvent.setup();
    const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
    const server: FakeDashboard = installDashboard(api, defaults());
    server.overviewFailure = problem(500, 'INTERNAL_ERROR');
    renderRoute('/');

    const summary = await screen.findByRole('region', { name: '내 담당 업무' });
    expect(await within(summary).findByRole('alert')).toHaveTextContent('trace-test-1');
    server.overviewFailure = null;
    await user.click(within(summary).getByRole('button', { name: '다시 시도' }));

    expect(await within(summary).findAllByRole('term')).toHaveLength(7);
    expect(within(summary).queryByRole('alert')).not.toBeInTheDocument();
  });

  it('after a quick to-do, asks again and shows the new numbers (SCR-04 저장 성공)', async () => {
    const user = userEvent.setup();
    const { api, server } = await openDashboard();
    const summary = region('내 담당 업무');
    await within(summary).findAllByRole('term');
    const before = {
      overview: calls(api, '/dashboard/overview').length,
      overdue: calls(api, '/dashboard/overdue').length,
      dueSoon: calls(api, '/dashboard/my-tasks').length,
      projects: projectListCalls(api).length,
    };
    api.on('POST', '/projects/:projectId/tasks', () => {
      server.overview = dashboardOverview({
        myTasks: { ...MY_COUNTS, total: MY_COUNTS.total + 1, notStarted: MY_COUNTS.notStarted + 1, progress: 7 / 14 },
      });
      return json(task({ id: '0192f5d0-0000-7000-8000-0000000003ff', title: '장보기', projectId: PERSONAL_PROJECT_ID }), 201);
    });

    await user.type(await within(region('내 할 일')).findByRole('textbox', { name: '할 일 추가' }), '장보기{Enter}');

    expect(await screen.findByText("'장보기' 할 일을 추가했습니다.")).toBeInTheDocument();
    await waitFor(() => expect(tilesOf(summary).slice(0, 2)).toEqual([['전체', '15'], ['시작 전', '5']]));
    expect(api.callsTo('POST', '/projects/:projectId/tasks')[0]?.path).toBe(`/projects/${PERSONAL_PROJECT_ID}/tasks`);
    expect(api.callsTo('POST', '/projects/:projectId/tasks')[0]?.body).toEqual({ title: '장보기', assigneeId: USER.id });
    expect(calls(api, '/dashboard/overview').length).toBeGreaterThan(before.overview);
    expect(calls(api, '/dashboard/overdue').length).toBeGreaterThan(before.overdue);
    expect(calls(api, '/dashboard/my-tasks').length).toBeGreaterThan(before.dueSoon);
    expect(projectListCalls(api).length).toBeGreaterThan(before.projects);
  });

  it(`asks everything again every ${DASHBOARD_POLL_INTERVAL_MS / 1000} s while the tab is visible (ADR-006 §3.3)`, async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const { api, server } = await openDashboard();
    const summary = region('내 담당 업무');
    await within(summary).findAllByRole('term');
    await waitFor(() => expect(projectListCalls(api)).toHaveLength(1));
    expect(calls(api, '/dashboard/overview')).toHaveLength(1);
    expect(calls(api, '/dashboard/overdue')).toHaveLength(1);
    expect(calls(api, '/dashboard/my-tasks')).toHaveLength(1);
    server.overview = dashboardOverview({ myTasks: { ...MY_COUNTS, done: 8, notStarted: 3 } });

    await wait(DASHBOARD_POLL_INTERVAL_MS / 2);
    expect(calls(api, '/dashboard/overview')).toHaveLength(1);
    await wait(DASHBOARD_POLL_INTERVAL_MS / 2);

    await waitFor(() => expect(calls(api, '/dashboard/overview')).toHaveLength(2));
    await waitFor(() => expect(calls(api, '/dashboard/overdue')).toHaveLength(2));
    await waitFor(() => expect(calls(api, '/dashboard/my-tasks')).toHaveLength(2));
    await waitFor(() => expect(projectListCalls(api)).toHaveLength(2));
    await waitFor(() => expect(tilesOf(summary)).toContainEqual(['완료', '8']));
  });

  it('sends nothing while the tab is hidden and asks at once when it is visible again', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const { api } = await openDashboard();
    await within(region('내 담당 업무')).findAllByRole('term');
    await waitFor(() => expect(projectListCalls(api)).toHaveLength(1));

    setVisibility('hidden');
    await wait(5 * DASHBOARD_POLL_INTERVAL_MS);
    expect(calls(api, '/dashboard/overview')).toHaveLength(1);
    expect(calls(api, '/dashboard/overdue')).toHaveLength(1);
    expect(calls(api, '/dashboard/my-tasks')).toHaveLength(1);
    expect(projectListCalls(api)).toHaveLength(1);

    setVisibility('visible');
    await waitFor(() => expect(calls(api, '/dashboard/overview')).toHaveLength(2));
    await waitFor(() => expect(calls(api, '/dashboard/overdue')).toHaveLength(2));
    await waitFor(() => expect(calls(api, '/dashboard/my-tasks')).toHaveLength(2));
    await waitFor(() => expect(projectListCalls(api)).toHaveLength(2));
    // And the 120-second rhythm goes on.
    await wait(DASHBOARD_POLL_INTERVAL_MS);
    await waitFor(() => expect(calls(api, '/dashboard/overview')).toHaveLength(3));
  });

  it('keeps the last numbers when a poll fails, says so, and catches up', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const { api, server } = await openDashboard();
    const summary = region('내 담당 업무');
    await within(summary).findAllByRole('term');

    server.overviewFailure = problem(503, 'INTERNAL_ERROR');
    await wait(DASHBOARD_POLL_INTERVAL_MS);
    await waitFor(() => expect(calls(api, '/dashboard/overview')).toHaveLength(2));

    expect(await within(summary).findByText('최신 내용을 불러오지 못해 마지막으로 받은 내용을 보여 줍니다.')).toBeInTheDocument();
    expect(tilesOf(summary)).toContainEqual(['전체', '14']);
    expect(within(summary).queryByRole('alert')).not.toBeInTheDocument();

    server.overviewFailure = null;
    server.overview = dashboardOverview({ myTasks: { ...MY_COUNTS, total: 20, notStarted: 10 } });
    await wait(DASHBOARD_POLL_INTERVAL_MS);
    await waitFor(() => expect(tilesOf(summary)).toContainEqual(['전체', '20']));
    expect(within(summary).queryByText(/최신 내용을 불러오지 못해/)).not.toBeInTheDocument();
  });
});

const OVERDUE_LINK = '지연 1, 지연 업무에서 내 담당만 보기';
const DUE_SOON_LINK = '마감 임박 2, 마감 임박 업무 보기';

describe('my overdue and due-soon counts lead to their lists (AC-267, D-085)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it('my overdue count shows the overdue list as "mine only" — as many as the count — with the focus on it', async () => {
    const user = userEvent.setup();
    const { api, router } = await openDashboard();
    const summary = region('내 담당 업무');
    const overdue = region('지연 업무');
    expect(titlesOf(await within(overdue).findByRole('table', { name: '지연 업무 목록' }))).toHaveLength(3);

    const link = await within(summary).findByRole('link', { name: OVERDUE_LINK });
    // The tile still reads label → number: the number alone is the link's text, inside the definition.
    expect(link).toHaveTextContent(/^1$/);
    expect(link.closest('dd')).not.toBeNull();
    expect(link).toHaveAttribute('href', '/?overdueMine=true');
    await user.click(link);

    await waitFor(() => expect(router.state.location.search).toBe('?overdueMine=true'));
    // A list state change, like the switch: the history entry is replaced.
    expect(router.state.historyAction).toBe('REPLACE');
    expect(screen.getByRole('heading', { level: 2, name: '지연 업무' })).toHaveFocus();
    await waitFor(() => expect(titlesOf(within(overdue).getByRole('table', { name: '지연 업무 목록' }))).toEqual(['결제 연동']));
    expect(calls(api, '/dashboard/overdue').at(-1)?.query.getAll('assigneeId')).toEqual([USER.id]);
    expect(within(overdue).getByRole('switch', { name: '내 담당만' })).toBeChecked();
    // The list's total is the number pressed: the server judges both the same way (D-083).
    expect(overdue).toHaveTextContent('총 1개');
    expect(tilesOf(summary)).toContainEqual(['지연', '1']);
  });

  it('my due-soon count takes the focus to the due-soon list, which already shows them — as many as the count', async () => {
    const user = userEvent.setup();
    const { api, router } = await openDashboard();
    const summary = region('내 담당 업무');
    const dueSoon = region('마감 임박 업무');
    await within(dueSoon).findByRole('table', { name: '마감 임박 업무 목록' });
    const asked = calls(api, '/dashboard/my-tasks').length;

    const link = within(summary).getByRole('link', { name: DUE_SOON_LINK });
    expect(link).toHaveTextContent(/^2$/);
    expect(link).toHaveAttribute('href', '/');
    await user.click(link);

    expect(screen.getByRole('heading', { level: 2, name: '마감 임박 업무' })).toHaveFocus();
    expect(router.state.location.search).toBe('');
    expect(dueSoon).toHaveTextContent('총 2개');
    expect(titlesOf(within(dueSoon).getByRole('table', { name: '마감 임박 업무 목록' }))).toEqual(['우유 사기', '디자인 리뷰']);
    // The list was there already (`listMyTasks?dueSoon=true`): nothing is asked again.
    expect(calls(api, '/dashboard/my-tasks')).toHaveLength(asked);
    expect(calls(api, '/dashboard/my-tasks').at(-1)?.query.get('dueSoon')).toBe('true');
  });

  it('reaches the two counts with Tab — the other counts are not in the way — and follows them with Enter', async () => {
    const user = userEvent.setup();
    const { router } = await openDashboard();
    const summary = region('내 담당 업무');
    await within(summary).findAllByRole('term');
    const seeAll = within(summary).getByRole('link', { name: '내 업무 모두 보기' });

    act(() => seeAll.focus());
    await user.tab();
    expect(within(summary).getByRole('link', { name: OVERDUE_LINK })).toHaveFocus();
    await user.keyboard('{Enter}');
    await waitFor(() => expect(router.state.location.search).toBe('?overdueMine=true'));
    expect(screen.getByRole('heading', { level: 2, name: '지연 업무' })).toHaveFocus();

    act(() => seeAll.focus());
    await user.tab();
    await user.tab();
    expect(within(summary).getByRole('link', { name: DUE_SOON_LINK })).toHaveFocus();
    await user.keyboard('{Enter}');
    expect(screen.getByRole('heading', { level: 2, name: '마감 임박 업무' })).toHaveFocus();
    // The due-soon count changes nothing in the address: still "mine only".
    expect(router.state.location.search).toBe('?overdueMine=true');
  });

  it('makes links of my overdue and due-soon counts only — not of the total or the category counts', async () => {
    await openDashboard();
    const summary = region('내 담당 업무');

    const terms = await within(summary).findAllByRole('term');
    expect(terms.map((term) => [term.textContent, within(definitionOf(term)).queryByRole('link') !== null])).toEqual([
      ['전체', false],
      ['시작 전', false],
      ['진행 중', false],
      ['완료', false],
      ['취소', false],
      ['지연', true],
      ['마감 임박', true],
    ]);
    const links = within(summary).getAllByRole('link');
    expect(links).toHaveLength(3);
    expect(links[0]).toHaveAccessibleName('내 업무 모두 보기');
    expect(links[1]).toHaveAccessibleName(OVERDUE_LINK);
    expect(links[2]).toHaveAccessibleName(DUE_SOON_LINK);
    // Told apart from the plain numbers by more than colour: the linked numbers are always underlined (NFR-084).
    expect(links[1]).toHaveAttribute('data-underline', 'always');
    expect(links[2]).toHaveAttribute('data-underline', 'always');
  });

  it('keeps zero counts as links: the list then says that none of mine is there', async () => {
    const user = userEvent.setup();
    const { api, router } = await openDashboard({
      overview: dashboardOverview({ myTasks: { ...MY_COUNTS, overdue: 0, dueSoon: 0 } }),
      overdue: overdueTasks().filter((one) => one.assigneeId !== USER.id),
      myTasks: dueSoonTasks().filter((one) => !one.dueSoon),
    });
    const summary = region('내 담당 업무');
    await within(summary).findAllByRole('term');
    expect(tilesOf(summary).slice(-2)).toEqual([
      ['지연', '0'],
      ['마감 임박', '0'],
    ]);

    await user.click(within(summary).getByRole('link', { name: '지연 0, 지연 업무에서 내 담당만 보기' }));
    await waitFor(() => expect(router.state.location.search).toBe('?overdueMine=true'));
    expect(await within(region('지연 업무')).findByText('내가 담당한 업무 중 지연된 업무가 없습니다.')).toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 2, name: '지연 업무' })).toHaveFocus();
    expect(calls(api, '/dashboard/overdue').at(-1)?.query.getAll('assigneeId')).toEqual([USER.id]);

    await user.click(within(summary).getByRole('link', { name: '마감 임박 0, 마감 임박 업무 보기' }));
    expect(screen.getByRole('heading', { level: 2, name: '마감 임박 업무' })).toHaveFocus();
    expect(within(region('마감 임박 업무')).getByText('마감이 임박한 업무가 없습니다.')).toBeInTheDocument();
  });

  it('starts "mine only" from its first page and keeps the other lists\' pages', async () => {
    const user = userEvent.setup();
    const { api, router } = await openDashboard({}, '/?overduePage=2&dueSoonPage=2');
    const summary = region('내 담당 업무');
    await within(summary).findAllByRole('term');

    const overdue = within(summary).getByRole('link', { name: OVERDUE_LINK });
    expect(overdue).toHaveAttribute('href', '/?dueSoonPage=2&overdueMine=true');
    expect(within(summary).getByRole('link', { name: DUE_SOON_LINK })).toHaveAttribute(
      'href',
      '/?overduePage=2&dueSoonPage=2',
    );
    await user.click(overdue);

    await waitFor(() => expect(router.state.location.search).toBe('?dueSoonPage=2&overdueMine=true'));
    await waitFor(() => expect(calls(api, '/dashboard/overdue').at(-1)?.query.getAll('assigneeId')).toEqual([USER.id]));
    expect(calls(api, '/dashboard/overdue').at(-1)?.query.get('page')).toBe('0');
  });

  it('leaves a modified click to the browser (a new tab shows the list): nothing moves here', async () => {
    const user = userEvent.setup();
    const { router } = await openDashboard();
    const summary = region('내 담당 업무');
    const link = await within(summary).findByRole('link', { name: OVERDUE_LINK });
    // jsdom cannot open a tab: the browser's part (following the href) is stopped once the app has seen the click.
    const stopBrowser = (event: Event) => event.preventDefault();
    document.addEventListener('click', stopBrowser);
    try {
      await user.keyboard('{Control>}');
      await user.click(link);
      await user.keyboard('{/Control}');
    } finally {
      document.removeEventListener('click', stopBrowser);
    }

    expect(router.state.location.search).toBe('');
    expect(link).toHaveFocus();
    expect(within(region('지연 업무')).getByRole('switch', { name: '내 담당만' })).not.toBeChecked();
  });

  it('keeps the focus on a count link when a poll changes its number, to zero too', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const { server } = await openDashboard();
    const summary = region('내 담당 업무');
    const link = await within(summary).findByRole('link', { name: OVERDUE_LINK });
    act(() => link.focus());
    server.overview = dashboardOverview({ myTasks: { ...MY_COUNTS, overdue: 0 } });

    await wait(DASHBOARD_POLL_INTERVAL_MS);

    await waitFor(() => expect(link).toHaveAccessibleName('지연 0, 지연 업무에서 내 담당만 보기'));
    expect(link).toHaveTextContent(/^0$/);
    expect(link).toHaveFocus();
  });

  it('puts the shown number in the name as words of its own, in the UI language\'s digits (WCAG 2.5.3)', async () => {
    await openDashboard({ overview: dashboardOverview({ myTasks: { ...MY_COUNTS, overdue: 1234, dueSoon: 0 } }) });
    const summary = region('내 담당 업무');
    await within(summary).findAllByRole('term');

    const overdue = within(summary).getByRole('link', { name: '지연 1,234, 지연 업무에서 내 담당만 보기' });
    const dueSoon = within(summary).getByRole('link', { name: '마감 임박 0, 마감 임박 업무 보기' });
    for (const link of [overdue, dueSoon]) {
      expect(visibleTextIsInName(link.textContent ?? '', link.getAttribute('aria-label') ?? '')).toBe(true);
    }
    // The stand-in tells the difference that matters: "1개" is one word, not "1" (DEF-20261102-01).
    expect(visibleTextIsInName('1', '지연 1개, 지연 업무에서 내 담당만 보기')).toBe(false);
  });
});

describe('integrated dashboard in English', () => {
  beforeEach(async () => {
    await changeLanguage('en');
  });

  it('names everything in English, with plural days', async () => {
    await openDashboard({}, '/', { ...USER, locale: 'en' });

    const summary = screen.getByRole('region', { name: 'My assigned tasks' });
    await within(summary).findAllByRole('term');
    expect(tilesOf(summary).map(([label]) => label)).toEqual([
      'Total',
      'Not started',
      'In progress',
      'Done',
      'Cancelled',
      'Overdue',
      'Due soon',
    ]);
    expect(summary).toHaveTextContent('Due soon means due within 3 days from today.');
    expect(within(summary).getByRole('link', { name: 'See all my tasks' })).toBeInTheDocument();
    expect(normalizeSpaces(screen.getByText(/^Today: /).textContent)).toContain('Today: Nov 10, 2026');

    const overdue = screen.getByRole('region', { name: 'Overdue tasks' });
    expect(within(overdue).getByRole('switch', { name: 'Mine only' })).toBeInTheDocument();
    const table = await within(overdue).findByRole('table', { name: 'Overdue tasks' });
    expect(rowsOf(table)[0]).toHaveTextContent('10 days');
    expect(rowsOf(table)[0]).toHaveTextContent('Unassigned');
    expect(rowsOf(table)[2]).toHaveTextContent('1 day');
    expect(within(table).getByRole('columnheader', { name: 'Days overdue' })).toBeInTheDocument();

    const dueSoon = screen.getByRole('region', { name: 'Due soon' });
    expect(await within(dueSoon).findByRole('table', { name: 'Tasks due soon' })).toBeInTheDocument();
    expect(screen.getByRole('region', { name: 'Project progress' })).toBeInTheDocument();
    expect(screen.getByRole('region', { name: 'My to-dos' })).toBeInTheDocument();
  });

  it('names my count links with the label and the number, and they lead to their lists (AC-267)', async () => {
    const user = userEvent.setup();
    const { api, router } = await openDashboard({}, '/', { ...USER, locale: 'en' });
    const summary = screen.getByRole('region', { name: 'My assigned tasks' });
    await within(summary).findAllByRole('term');

    const overdue = within(summary).getByRole('link', { name: 'Overdue 1, show only mine in Overdue tasks' });
    const dueSoon = within(summary).getByRole('link', { name: 'Due soon 2, show the tasks due soon' });
    for (const link of [overdue, dueSoon]) {
      expect(visibleTextIsInName(link.textContent ?? '', link.getAttribute('aria-label') ?? '')).toBe(true);
    }
    expect(overdue).toHaveTextContent(/^1$/);
    expect(dueSoon).toHaveTextContent(/^2$/);

    await user.click(overdue);
    await waitFor(() => expect(router.state.location.search).toBe('?overdueMine=true'));
    expect(screen.getByRole('heading', { level: 2, name: 'Overdue tasks' })).toHaveFocus();
    await waitFor(() => expect(calls(api, '/dashboard/overdue').at(-1)?.query.getAll('assigneeId')).toEqual([USER.id]));
    expect(await within(screen.getByRole('region', { name: 'Overdue tasks' })).findByText('1 in total')).toBeInTheDocument();

    await user.click(dueSoon);
    expect(screen.getByRole('heading', { level: 2, name: 'Due soon' })).toHaveFocus();
  });
});
