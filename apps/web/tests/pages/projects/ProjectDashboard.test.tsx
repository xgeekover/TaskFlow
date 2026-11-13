import { act, screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import type { components } from '@/api/generated/schema';
import { DASHBOARD_POLL_INTERVAL_MS } from '@/features/dashboard/api';
import { changeLanguage } from '@/i18n/i18n';

import { installFakeApi, json, problem } from '../../support/fake-api';
import { installProjectDashboard, NO_COUNTS, projectDashboard } from '../../support/fake-dashboard';
import {
  OTHER_MEMBER_ID,
  PERSONAL_WORKSPACE,
  personalProject,
  project,
  statusRef,
  task,
  taskPage,
  teamWorkspace,
  USER,
} from '../../support/fixtures';
import { renderRoute } from '../../test-utils';

type Project = components['schemas']['Project'];
type ProjectDashboard = components['schemas']['ProjectDashboard'];
type TaskCounts = components['schemas']['TaskCounts'];

const REVIEW_STATUS = {
  id: '0192f5d0-0000-7000-8000-0000000000e5',
  category: 'IN_PROGRESS',
  nameKo: '검토',
  nameEn: 'Review',
  color: null,
} as const;

function counts(values: Omit<TaskCounts, 'progress'>, progress: number | null): TaskCounts {
  return { ...values, progress };
}

/**
 * Different from the project's own `taskCounts` (10 tasks, 38 %), so the screen shows which answer it used. Progress
 * 2 ÷ (9 − 2) = 29 % — the server's; `done ÷ total` would be 22 %.
 */
function dashboardOf(shown: Project = project()): ProjectDashboard {
  return projectDashboard(shown, {
    taskCounts: counts({ total: 9, notStarted: 3, inProgress: 2, done: 2, cancelled: 2, overdue: 1, dueSoon: 2 }, 2 / 7),
    byStatus: [
      { status: statusRef('todo'), count: 3 },
      { status: statusRef('doing'), count: 2 },
      { status: REVIEW_STATUS, count: 0 },
      { status: statusRef('done'), count: 2 },
      { status: statusRef('cancelled'), count: 2 },
    ],
    byAssignee: [
      {
        assignee: { id: OTHER_MEMBER_ID, displayName: '김철수' },
        taskCounts: counts({ total: 4, notStarted: 1, inProgress: 1, done: 1, cancelled: 1, overdue: 1, dueSoon: 0 }, 1 / 3),
      },
      {
        assignee: { id: USER.id, displayName: USER.displayName },
        taskCounts: counts({ total: 3, notStarted: 1, inProgress: 1, done: 1, cancelled: 0, overdue: 0, dueSoon: 1 }, 1 / 3),
      },
      {
        assignee: null,
        taskCounts: counts({ total: 2, notStarted: 1, inProgress: 0, done: 0, cancelled: 1, overdue: 0, dueSoon: 1 }, 0),
      },
    ],
  });
}

interface Setup {
  shown?: Project;
  answer?: ProjectDashboard | Response;
  account?: typeof USER;
}

async function openOverview({ shown = project(), answer = dashboardOf(shown), account = USER }: Setup = {}) {
  const api = installFakeApi({ user: account, workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
  api.on('GET', '/projects/:projectId', json(shown));
  api.on('GET', '/projects/:projectId/tasks', json(taskPage([])));
  let current: ProjectDashboard | Response = answer;
  installProjectDashboard(api, () => (current instanceof Response ? current.clone() : current));
  const view = renderRoute(`/projects/${shown.id}`);
  await screen.findByRole('heading', { level: 1, name: shown.name });
  return {
    api,
    ...view,
    answerWith: (next: ProjectDashboard | Response) => {
      current = next;
    },
  };
}

function summary(name = '요약'): HTMLElement {
  return screen.getByRole('region', { name });
}

function dashboardCalls(api: ReturnType<typeof installFakeApi>) {
  return api.callsTo('GET', '/dashboard/projects/:projectId');
}

describe('project overview: the project dashboard (SCR-08, FR-243)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it('shows the progress and counts of the project dashboard as they came — rounded only, never worked out again (TS-07)', async () => {
    const { api } = await openOverview();

    const bar = await within(summary()).findByRole('progressbar', { name: '진행률' });
    expect(bar).toHaveAttribute('aria-valuenow', '29');
    expect(summary()).toHaveTextContent('29%');
    expect(summary()).not.toHaveTextContent('22%');
    // Done and cancelled apart (D-015, AC-144), the dashboard's numbers — not the project's own 10 tasks.
    expect(summary()).toHaveTextContent('전체 9');
    expect(summary()).toHaveTextContent('완료 2');
    expect(summary()).toHaveTextContent('취소 2');
    expect(summary()).toHaveTextContent('지연 1');
    expect(summary()).toHaveTextContent('마감 임박 2');
    expect(summary()).not.toHaveTextContent('전체 10');
    expect(dashboardCalls(api).map((call) => call.path)).toEqual([`/dashboard/projects/${project().id}`]);
  });

  it('lists every active status in board order, those without tasks too (FR-243)', async () => {
    await openOverview();

    const list = await within(summary()).findByRole('list', { name: '상태별 업무' });
    const items = within(list).getAllByRole('listitem').map((entry) => entry.textContent);
    expect(items).toEqual(['할 일3개', '진행 중2개', '검토0개', '완료2개', '취소2개']);
    // The bars only picture the shares; the counts are the numbers, so the bars are hidden from assistive technology.
    expect(within(list).queryByRole('progressbar')).not.toBeInTheDocument();
  });

  it('lists the assignees in the server\'s order with the unassigned tasks last, each with its own counts and progress', async () => {
    await openOverview();

    const table = await within(summary()).findByRole('table', { name: '담당자별 업무 수' });
    expect(within(table).getAllByRole('columnheader').map((header) => header.textContent)).toEqual([
      '담당자',
      '전체',
      '시작 전',
      '진행 중',
      '완료',
      '취소',
      '지연',
      '마감 임박',
      '진행률',
    ]);
    const rows = within(table).getAllByRole('row').slice(1);
    expect(rows.map((row) => within(row).getByRole('rowheader').textContent)).toEqual(['김철수', '홍길동', '미배정']);
    expect(within(rows[0] ?? table).getAllByRole('cell').map((cell) => cell.textContent)).toEqual([
      '4',
      '1',
      '1',
      '1',
      '1',
      '1',
      '0',
      '33%',
    ]);
    expect(within(rows[2] ?? table).getAllByRole('cell').at(-1)).toHaveTextContent('0%');
  });

  it('with no tasks yet: every status at zero, no assignee rows, progress "—" (A-08)', async () => {
    const shown = project({ taskCounts: NO_COUNTS });
    await openOverview({ shown, answer: projectDashboard(shown) });

    const list = await within(summary()).findByRole('list', { name: '상태별 업무' });
    expect(within(list).getAllByRole('listitem').map((entry) => entry.textContent)).toEqual([
      '할 일0개',
      '진행 중0개',
      '완료0개',
      '취소0개',
    ]);
    expect(summary()).toHaveTextContent('아직 업무가 없습니다.');
    expect(within(summary()).queryByRole('table')).not.toBeInTheDocument();
    expect(within(summary()).queryByRole('progressbar')).not.toBeInTheDocument();
    expect(summary()).toHaveTextContent('진행률—');
  });

  it('shows a failed load with a retry, the rest of the overview still there', async () => {
    const user = userEvent.setup();
    const { answerWith } = await openOverview({ answer: problem(500, 'INTERNAL_ERROR') });

    expect(await within(summary()).findByRole('alert')).toHaveTextContent('trace-test-1');
    expect(summary()).toHaveTextContent('앱 리뉴얼 프로젝트');
    answerWith(dashboardOf());
    await user.click(within(summary()).getByRole('button', { name: '다시 시도' }));

    expect(await within(summary()).findByRole('list', { name: '상태별 업무' })).toBeInTheDocument();
    expect(within(summary()).queryByRole('alert')).not.toBeInTheDocument();
  });

  it('when access was lost meanwhile (404), asks for the project again and shows "not found or no access"', async () => {
    const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
    // Readable when the screen opened, gone by the time the dashboard was asked for.
    let projectReads = 0;
    api.on('GET', '/projects/:projectId', () => {
      projectReads += 1;
      return projectReads === 1 ? json(project()) : problem(404, 'RESOURCE_NOT_FOUND');
    });
    api.on('GET', '/projects/:projectId/tasks', json(taskPage([])));
    installProjectDashboard(api, () => problem(404, 'RESOURCE_NOT_FOUND'));
    renderRoute(`/projects/${project().id}`);

    expect(
      await screen.findByRole('heading', { level: 1, name: '찾을 수 없거나 접근 권한이 없습니다' }),
    ).toBeInTheDocument();
    expect(projectReads).toBe(2);
    expect(screen.queryByRole('tab')).not.toBeInTheDocument();
  });

  it(`asks again every ${DASHBOARD_POLL_INTERVAL_MS / 1000} s while the overview is open (ADR-006 §3.3)`, async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const { api, answerWith } = await openOverview();
    await within(summary()).findByRole('list', { name: '상태별 업무' });
    expect(dashboardCalls(api)).toHaveLength(1);
    const next = dashboardOf();
    answerWith({ ...next, taskCounts: { ...next.taskCounts, progress: 0.5 } });

    await act(() => vi.advanceTimersByTimeAsync(DASHBOARD_POLL_INTERVAL_MS));

    await waitFor(() => expect(dashboardCalls(api)).toHaveLength(2));
    await waitFor(() => expect(within(summary()).getByRole('progressbar', { name: '진행률' })).toHaveAttribute('aria-valuenow', '50'));
  });

  it('asks again after a task is added on the overview (D-064 — the dashboards follow task writes)', async () => {
    const user = userEvent.setup();
    const shown = personalProject({ taskCounts: NO_COUNTS });
    const { api, answerWith } = await openOverview({ shown, answer: projectDashboard(shown) });
    await within(summary()).findByRole('list', { name: '상태별 업무' });
    const created = task({ id: '0192f5d0-0000-7000-8000-0000000003fe', title: '우유 사기', projectId: shown.id });
    api.on('POST', '/projects/:projectId/tasks', () => {
      answerWith(
        projectDashboard(personalProject({ taskCounts: { ...NO_COUNTS, total: 1, notStarted: 1, progress: 0 } })),
      );
      return json(created, 201);
    });

    await user.type(screen.getByRole('textbox', { name: '할 일 추가' }), '우유 사기{Enter}');

    await waitFor(() => expect(dashboardCalls(api)).toHaveLength(2));
    await waitFor(() => expect(summary()).toHaveTextContent('전체 1'));
    expect(within(summary()).getByRole('list', { name: '상태별 업무' })).toHaveTextContent('할 일1개');
  });
});

describe('project overview: the project dashboard in English', () => {
  beforeEach(async () => {
    await changeLanguage('en');
  });

  it('names the parts and counts in English', async () => {
    await openOverview({ account: { ...USER, locale: 'en' } });

    const region = summary('Summary');
    const list = await within(region).findByRole('list', { name: 'Tasks by status' });
    expect(within(list).getAllByRole('listitem').map((entry) => entry.textContent)).toEqual([
      'To Do3 tasks',
      'In Progress2 tasks',
      'Review0 tasks',
      'Done2 tasks',
      'Cancelled2 tasks',
    ]);
    const table = within(region).getByRole('table', { name: 'Task counts by assignee' });
    expect(within(table).getAllByRole('row').at(-1)).toHaveTextContent('Unassigned');
    expect(within(region).getByRole('heading', { name: 'Tasks by assignee' })).toBeInTheDocument();
    expect(within(region).getByRole('heading', { name: 'Progress and counts' })).toBeInTheDocument();
    // Headings keep distinct names: "Tasks" is the task section's alone.
    expect(screen.getAllByRole('heading', { name: 'Tasks' })).toHaveLength(1);
    expect(region).toHaveTextContent('Total 9');
  });
});

/**
 * A ResizeObserver whose reports the test sends (jsdom lays nothing out — the setup's stub never reports): `report`
 * calls every observer that watches `element`, as a browser does when that box changes size.
 */
function reportingResizeObserver() {
  const observers = new Map<Element, Set<ResizeObserverCallback>>();
  class ReportingResizeObserver {
    private readonly callback: ResizeObserverCallback;
    constructor(callback: ResizeObserverCallback) {
      this.callback = callback;
    }
    observe(element: Element) {
      observers.set(element, (observers.get(element) ?? new Set()).add(this.callback));
    }
    unobserve() {}
    disconnect() {
      observers.forEach((callbacks) => callbacks.delete(this.callback));
    }
  }
  return {
    ResizeObserver: ReportingResizeObserver,
    report(element: Element) {
      act(() => observers.get(element)?.forEach((callback) => callback([], {} as ResizeObserver)));
    },
  };
}

/** Gives `element` the layout widths jsdom does not compute. */
function setWidths(element: Element, { box, content }: { box: number; content: number }) {
  Object.defineProperty(element, 'clientWidth', { configurable: true, value: box });
  Object.defineProperty(element, 'scrollWidth', { configurable: true, value: content });
}

describe('project overview: the "by assignee" table scrolls sideways by keyboard when it does not fit (WCAG 2.1.1)', () => {
  const setupObserver = window.ResizeObserver;
  let resize: ReturnType<typeof reportingResizeObserver>;

  beforeEach(async () => {
    await changeLanguage('ko');
    resize = reportingResizeObserver();
    window.ResizeObserver = resize.ResizeObserver;
  });

  afterEach(() => {
    window.ResizeObserver = setupObserver;
  });

  async function scrollBox(): Promise<HTMLElement> {
    const table = await within(summary()).findByRole('table', { name: '담당자별 업무 수' });
    const box = table.closest<HTMLElement>('[data-scrollarea-viewport]');
    if (!box) {
      throw new Error('the table sits in a scroll box');
    }
    return box;
  }

  it('narrower than the table: the scroll box is a region named by the table\'s title, in the Tab order', async () => {
    await openOverview();
    const box = await scrollBox();

    setWidths(box, { box: 600, content: 760 });
    resize.report(box);

    const region = within(summary()).getByRole('region', { name: '담당자별 업무' });
    expect(region).toBe(box);
    expect(region).toHaveAttribute('tabindex', '0');
    expect(within(region).getByRole('table', { name: '담당자별 업무 수' })).toBeInTheDocument();
    region.focus();
    expect(document.activeElement).toBe(region);
  });

  it('where the table fits: a plain box — no region, no Tab stop', async () => {
    await openOverview();
    const box = await scrollBox();

    setWidths(box, { box: 990, content: 990 });
    resize.report(box);

    expect(box).not.toHaveAttribute('tabindex');
    expect(box).not.toHaveAttribute('role');
    expect(within(summary()).queryByRole('region', { name: '담당자별 업무' })).not.toBeInTheDocument();
  });

  it('follows the size: the Tab stop comes when the box gets narrower than the table and goes when it fits again', async () => {
    await openOverview();
    const box = await scrollBox();

    setWidths(box, { box: 990, content: 990 });
    resize.report(box);
    expect(box).not.toHaveAttribute('tabindex');
    setWidths(box, { box: 330, content: 760 });
    resize.report(box);
    expect(box).toHaveAttribute('tabindex', '0');
    setWidths(box, { box: 990, content: 990 });
    resize.report(box);
    expect(box).not.toHaveAttribute('tabindex');
  });
});
