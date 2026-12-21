import { act, screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import type { components } from '@/api/generated/schema';
import { DASHBOARD_POLL_INTERVAL_MS } from '@/features/dashboard/api';
import { changeLanguage } from '@/i18n/i18n';

import { type FakeApi, installFakeApi, json, problem } from '../../support/fake-api';
import { type FakeDashboardOptions, installDashboard } from '../../support/fake-dashboard';
import {
  PERSONAL_PROJECT_ID,
  PERSONAL_WORKSPACE,
  personalProject,
  PROJECT_ID,
  statusRef,
  STATUS_IDS,
  task,
  taskSummary,
  teamWorkspace,
  USER,
} from '../../support/fixtures';
import { normalizeSpaces, renderRoute } from '../../test-utils';

type TaskSummary = components['schemas']['TaskSummary'];

const ME = { id: USER.id, displayName: USER.displayName };
const MOBILE = { id: PROJECT_ID, name: '모바일 앱', workspaceId: teamWorkspace().id };
const PERSONAL = { id: PERSONAL_PROJECT_ID, name: '내 할 일', workspaceId: PERSONAL_WORKSPACE.id };

let sequence = 0;

/** A task assigned to me, with its own id (`overdue`/`dueSoon` are the server's flags, given here). */
function mine(overrides: Partial<TaskSummary>): TaskSummary {
  sequence += 1;
  return taskSummary({
    id: `0192f5d0-0000-7000-8000-${String(0x500000 + sequence).padStart(12, '0')}`,
    project: MOBILE,
    assigneeId: ME.id,
    assignee: ME,
    ...overrides,
  });
}

function myTasks(): TaskSummary[] {
  return [
    mine({
      title: '결제 연동',
      statusId: STATUS_IDS.doing,
      status: statusRef('doing'),
      priority: 'URGENT',
      dueDate: '2026-11-07',
      overdue: true,
    }),
    mine({ title: '디자인 리뷰', priority: 'HIGH', dueDate: '2026-11-12', dueSoon: true }),
    mine({ title: '우유 사기', projectId: PERSONAL_PROJECT_ID, project: PERSONAL, priority: 'LOW', dueDate: '2026-11-12', dueSoon: true }),
    mine({ title: '분기 회고', statusId: STATUS_IDS.doing, status: statusRef('doing'), priority: 'MEDIUM' }),
    mine({
      title: '로그 정리',
      statusId: STATUS_IDS.done,
      status: statusRef('done'),
      dueDate: '2026-11-01',
      completedAt: '2026-11-02T01:00:00Z',
    }),
    mine({ title: '취소된 일', statusId: STATUS_IDS.cancelled, status: statusRef('cancelled'), dueDate: '2026-11-20' }),
  ];
}

async function openMyTasks(path = '/my-tasks', options: FakeDashboardOptions = {}, account = USER) {
  const api = installFakeApi({ user: account, workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
  const server = installDashboard(api, { myTasks: myTasks(), defaultProject: personalProject(), ...options });
  const view = renderRoute(path);
  await screen.findByRole('heading', { level: 1, name: account.locale === 'en' ? 'My tasks' : '내 업무' });
  return { api, server, ...view };
}

function results(): HTMLElement {
  return screen.getByRole('region', { name: '배정된 업무' });
}

async function table(): Promise<HTMLElement> {
  return within(results()).findByRole('table', { name: '내 업무 목록' });
}

function rowsOf(element: HTMLElement): HTMLElement[] {
  return within(element).getAllByRole('row').slice(1);
}

function titlesOf(element: HTMLElement): string[] {
  return rowsOf(element).map((row) => within(row).getByRole('rowheader').textContent ?? '');
}

function myTaskCalls(api: FakeApi) {
  return api.callsTo('GET', '/dashboard/my-tasks');
}

describe('my tasks (SCR-05, FR-242, FR-262)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  afterEach(() => {
    vi.useRealTimers();
    Reflect.deleteProperty(document, 'visibilityState');
  });

  it('asks for my open tasks and shows title, project, status, priority and due date with the labels', async () => {
    const { api } = await openMyTasks();

    const list = await table();
    // The server's default order: due date (none last) → priority (A-23).
    expect(titlesOf(list)).toEqual(['결제 연동', '디자인 리뷰', '우유 사기', '분기 회고']);
    const [request] = myTaskCalls(api);
    expect(request?.query.getAll('statusCategory')).toEqual(['NOT_STARTED', 'IN_PROGRESS']);
    expect(request?.query.getAll('sort')).toEqual([]);
    expect(request?.query.get('page')).toBe('0');
    expect(request?.query.get('size')).toBe('20');

    const [first, second, third, fourth] = rowsOf(list);
    expect(within(first ?? list).getByRole('link', { name: '모바일 앱' })).toHaveAttribute('href', `/projects/${PROJECT_ID}`);
    expect(first).toHaveTextContent('진행 중');
    expect(first).toHaveTextContent('긴급');
    expect(normalizeSpaces(first?.textContent)).toContain('2026. 11. 7.');
    expect(within(first ?? list).getByText('지연')).toBeInTheDocument();
    expect(within(second ?? list).getByText('마감 임박')).toBeInTheDocument();
    expect(within(third ?? list).getByRole('link', { name: '내 할 일' })).toBeInTheDocument();
    expect(fourth).toHaveTextContent('—');
    expect(within(list).getByRole('columnheader', { name: '마감일' })).toHaveAttribute('aria-sort', 'ascending');
    expect(within(list).getByRole('link', { name: '결제 연동' }).getAttribute('href')).toMatch(/^\/tasks\/0192f5d0-/);
    expect(results()).toHaveTextContent('총 4개');
    const includeClosed = within(results()).getByRole('switch', { name: '완료·취소 포함' });
    expect(includeClosed).not.toBeChecked();
    expect(includeClosed).toHaveAccessibleDescription('끄면 시작 전·진행 중인 업무만 보여 줍니다.');
    expect(within(results()).getByRole('combobox', { name: '정렬' })).toHaveValue('마감일 빠른 순');
  });

  it('includes done and cancelled tasks on request — in the URL, from the first page', async () => {
    const user = userEvent.setup();
    const { api, router } = await openMyTasks('/my-tasks?page=1');
    await table();

    await user.click(within(results()).getByRole('switch', { name: '완료·취소 포함' }));

    await waitFor(() => expect(router.state.location.search).toBe('?includeClosed=true'));
    await waitFor(async () =>
      expect(titlesOf(await table())).toEqual(['로그 정리', '결제 연동', '디자인 리뷰', '우유 사기', '취소된 일', '분기 회고']),
    );
    expect(myTaskCalls(api).at(-1)?.query.getAll('statusCategory')).toEqual([]);
    const [done, , , , cancelled] = rowsOf(await table());
    expect(within(done ?? results()).getByText('완료')).toBeInTheDocument();
    expect(within(cancelled ?? results()).getByText('취소')).toBeInTheDocument();

    await user.click(within(results()).getByRole('switch', { name: '완료·취소 포함' }));
    await waitFor(() => expect(router.state.location.search).toBe(''));
    await waitFor(async () => expect(titlesOf(await table())).toHaveLength(4));
  });

  it('sorts by due date, latest first, kept in the URL (FR-242)', async () => {
    const user = userEvent.setup();
    const { api, router } = await openMyTasks();
    await table();

    await user.click(within(results()).getByRole('combobox', { name: '정렬' }));
    await user.click(await screen.findByRole('option', { name: '마감일 늦은 순' }));

    await waitFor(() => expect(router.state.location.search).toBe('?sort=dueDate%2Cdesc&sort=priority%2Cdesc'));
    await waitFor(async () => expect(titlesOf(await table())).toEqual(['디자인 리뷰', '우유 사기', '결제 연동', '분기 회고']));
    expect(myTaskCalls(api).at(-1)?.query.getAll('sort')).toEqual(['dueDate,desc', 'priority,desc']);
    expect(within(await table()).getByRole('columnheader', { name: '마감일' })).toHaveAttribute('aria-sort', 'descending');

    await user.click(within(results()).getByRole('combobox', { name: '정렬' }));
    await user.click(await screen.findByRole('option', { name: '마감일 빠른 순' }));
    await waitFor(() => expect(router.state.location.search).toBe(''));
    await waitFor(async () => expect(titlesOf(await table())[0]).toBe('결제 연동'));
  });

  it('opens with the order, the switch and the page of the address', async () => {
    const many = Array.from({ length: 25 }, (_, index) =>
      mine({ title: `업무 ${String(index + 1).padStart(2, '0')}`, dueDate: `2026-12-${String(index + 1).padStart(2, '0')}` }),
    );
    const { api } = await openMyTasks('/my-tasks?includeClosed=true&sort=dueDate,desc&sort=priority,desc&page=2', {
      myTasks: many,
    });

    expect(titlesOf(await table())).toEqual(['업무 05', '업무 04', '업무 03', '업무 02', '업무 01']);
    const [request] = myTaskCalls(api);
    expect(request?.query.get('page')).toBe('1');
    expect(request?.query.getAll('statusCategory')).toEqual([]);
    expect(request?.query.getAll('sort')).toEqual(['dueDate,desc', 'priority,desc']);
    expect(within(results()).getByRole('switch', { name: '완료·취소 포함' })).toBeChecked();
    expect(within(results()).getByRole('combobox', { name: '정렬' })).toHaveValue('마감일 늦은 순');
    expect(results()).toHaveTextContent('총 25개');
  });

  it('pages in the URL', async () => {
    const user = userEvent.setup();
    const many = Array.from({ length: 23 }, (_, index) =>
      mine({ title: `업무 ${String(index + 1).padStart(2, '0')}`, dueDate: `2026-12-${String(index + 1).padStart(2, '0')}` }),
    );
    const { api, router } = await openMyTasks('/my-tasks', { myTasks: many });
    expect(rowsOf(await table())).toHaveLength(20);

    await user.click(within(screen.getByRole('navigation', { name: '내 업무 목록 페이지' })).getByRole('button', { name: '2 페이지' }));

    await waitFor(() => expect(router.state.location.search).toBe('?page=2'));
    await waitFor(async () => expect(titlesOf(await table())).toEqual(['업무 21', '업무 22', '업무 23']));
    expect(myTaskCalls(api).at(-1)?.query.get('page')).toBe('1');
  });

  it('sends another allowed order of the address as it is, and says so in the control', async () => {
    const { api } = await openMyTasks('/my-tasks?sort=title');

    expect(titlesOf(await table())).toEqual(['결제 연동', '디자인 리뷰', '분기 회고', '우유 사기']);
    expect(myTaskCalls(api)[0]?.query.getAll('sort')).toEqual(['title,asc']);
    expect(within(results()).getByRole('combobox', { name: '정렬' })).toHaveValue('주소에 지정한 정렬');
    expect(within(await table()).getByRole('columnheader', { name: '제목' })).toHaveAttribute('aria-sort', 'ascending');
  });

  it('names an order the server would refuse, sends nothing, and restores the default (SCR-09 pattern)', async () => {
    const user = userEvent.setup();
    const { api, router } = await openMyTasks('/my-tasks?sort=status&includeClosed=true');

    const notice = await within(results()).findByText('주소의 조건을 쓸 수 없습니다');
    expect(notice.parentElement).toHaveTextContent('주소에 올바르지 않은 값이 있습니다: 정렬.');
    expect(myTaskCalls(api)).toHaveLength(0);

    await user.click(within(results()).getByRole('button', { name: '기본값으로 복구' }));

    await waitFor(() => expect(router.state.location.search).toBe('?includeClosed=true'));
    expect(titlesOf(await table())).toHaveLength(6);
    expect(screen.getByRole('heading', { name: '배정된 업무' })).toHaveFocus();
  });

  it('names the order too when the server refuses what the address check let through', async () => {
    const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
    installDashboard(api, { myTasks: myTasks(), defaultProject: personalProject() });
    api.on(
      'GET',
      '/dashboard/my-tasks',
      problem(400, 'VALIDATION_FAILED', { fieldErrors: [{ field: 'sort', code: 'INVALID_VALUE', message: 'INVALID_VALUE' }] }),
    );
    renderRoute('/my-tasks?sort=updatedAt');

    const notice = await within(await screen.findByRole('region', { name: '배정된 업무' })).findByText(
      '주소의 조건을 쓸 수 없습니다',
    );
    expect(notice.parentElement).toHaveTextContent('주소에 올바르지 않은 값이 있습니다: 정렬.');
    expect(myTaskCalls(api)).toHaveLength(1);
  });

  it('says when nothing is assigned, and where done and cancelled tasks are (SCR-05 빈 상태)', async () => {
    const user = userEvent.setup();
    await openMyTasks('/my-tasks', { myTasks: [] });

    expect(await within(results()).findByRole('heading', { name: '배정된 업무가 없습니다' })).toBeInTheDocument();
    expect(results()).toHaveTextContent("완료·취소된 업무는 '완료·취소 포함'을 켜면 볼 수 있습니다.");

    await user.click(within(results()).getByRole('switch', { name: '완료·취소 포함' }));
    await waitFor(() => expect(results()).not.toHaveTextContent('완료·취소 포함\'을 켜면'));
    expect(within(results()).getByRole('heading', { name: '배정된 업무가 없습니다' })).toBeInTheDocument();
  });

  it('shows skeletons while loading and a failed load with a retry', async () => {
    const user = userEvent.setup();
    let release: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
    installDashboard(api, { myTasks: myTasks(), defaultProject: personalProject() });
    api.on('GET', '/dashboard/my-tasks', async () => {
      await gate;
      return problem(500, 'INTERNAL_ERROR');
    });
    renderRoute('/my-tasks');

    const section = await screen.findByRole('region', { name: '배정된 업무' });
    expect(within(section).getByRole('status')).toHaveTextContent('불러오는 중');
    release();
    expect(await within(section).findByRole('alert')).toHaveTextContent('trace-test-1');

    api.on('GET', '/dashboard/my-tasks', json({ items: myTasks().slice(0, 1), page: 0, size: 20, totalElements: 1, totalPages: 1 }));
    await user.click(within(section).getByRole('button', { name: '다시 시도' }));
    expect(titlesOf(await within(section).findByRole('table', { name: '내 업무 목록' }))).toEqual(['결제 연동']);
  });

  it('adds a to-do to my default project and shows it in the list (FR-042, SCR-05 빠른 추가)', async () => {
    const user = userEvent.setup();
    const { api, server } = await openMyTasks();
    await table();
    const added = mine({ title: '장보기', projectId: PERSONAL_PROJECT_ID, project: PERSONAL, dueDate: '2026-11-08' });
    api.on('POST', '/projects/:projectId/tasks', () => {
      server.myTasks.push(added);
      return json(task({ ...added, id: added.id }), 201);
    });

    await user.type(await screen.findByRole('textbox', { name: '할 일 추가' }), '장보기{Enter}');

    await waitFor(async () => expect(titlesOf(await table())).toContain('장보기'));
    expect(api.callsTo('POST', '/projects/:projectId/tasks')[0]?.path).toBe(`/projects/${PERSONAL_PROJECT_ID}/tasks`);
    expect(api.callsTo('POST', '/projects/:projectId/tasks')[0]?.body).toEqual({ title: '장보기', assigneeId: USER.id });
  });

  it(`asks again every ${DASHBOARD_POLL_INTERVAL_MS / 1000} s while visible, not while hidden, and at once on return`, async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const { api, server } = await openMyTasks();
    await table();
    expect(myTaskCalls(api)).toHaveLength(1);
    server.myTasks.push(mine({ title: '새로 배정됨', dueDate: '2026-11-01', overdue: true }));

    await act(() => vi.advanceTimersByTimeAsync(DASHBOARD_POLL_INTERVAL_MS));
    await waitFor(() => expect(myTaskCalls(api)).toHaveLength(2));
    await waitFor(async () => expect(titlesOf(await table())[0]).toBe('새로 배정됨'));

    Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => 'hidden' });
    act(() => {
      document.dispatchEvent(new Event('visibilitychange', { bubbles: true }));
    });
    await act(() => vi.advanceTimersByTimeAsync(3 * DASHBOARD_POLL_INTERVAL_MS));
    expect(myTaskCalls(api)).toHaveLength(2);

    Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => 'visible' });
    act(() => {
      document.dispatchEvent(new Event('visibilitychange', { bubbles: true }));
    });
    await waitFor(() => expect(myTaskCalls(api)).toHaveLength(3));
  });
});

describe('my tasks in English', () => {
  beforeEach(async () => {
    await changeLanguage('en');
  });

  it('names the screen, the controls and the table in English', async () => {
    await openMyTasks('/my-tasks', {}, { ...USER, locale: 'en' });

    const section = screen.getByRole('region', { name: 'Assigned tasks' });
    const list = await within(section).findByRole('table', { name: 'My tasks' });
    expect(within(section).getByRole('switch', { name: 'Include done and cancelled' })).toBeInTheDocument();
    expect(within(section).getByRole('combobox', { name: 'Sort' })).toHaveValue('Due date, earliest first');
    expect(within(list).getAllByRole('columnheader').map((header) => header.textContent)).toEqual([
      'Title',
      'Project',
      'Status',
      'Priority',
      'Due date',
    ]);
    expect(rowsOf(list)[0]).toHaveTextContent('Overdue');
    expect(rowsOf(list)[1]).toHaveTextContent('Due soon');
    expect(section).toHaveTextContent('4 in total');
  });
});
