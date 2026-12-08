import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import type { components } from '@/api/generated/schema';
import { changeLanguage } from '@/i18n/i18n';

import { type FakeApi, installFakeApi, json, problem } from '../../support/fake-api';
import { MILESTONE_IDS, milestone } from '../../support/fake-milestones';
import {
  dependencyEdge,
  type FakeTimeline,
  installTimeline,
  timelineTask,
  timelineTaskId,
} from '../../support/fake-timeline';
import {
  meAsProjectMember,
  OTHER_MEMBER_ID,
  PERSONAL_WORKSPACE,
  project,
  PROJECT_ID,
  projectMember,
  statusRef,
  teamWorkspace,
  USER,
} from '../../support/fixtures';
import { normalizeSpaces, renderRoute } from '../../test-utils';

type Project = components['schemas']['Project'];
type TaskSummary = components['schemas']['TaskSummary'];
type Milestone = components['schemas']['Milestone'];

const DAY = 28;

interface Setup {
  shown?: Project;
  tasks?: TaskSummary[];
  dependencies?: ReturnType<typeof dependencyEdge>[];
  milestones?: Milestone[];
  truncated?: boolean;
  path?: string;
  /** Before the page opens: more of the fake server (the filter bar's top-level picker asks for the task tree). */
  setup?: (api: FakeApi) => void;
}

const MEMBERS = [meAsProjectMember(), projectMember()];

/**
 * A, B, C have dates (B starts before A is due: one warning); S has a start date only, N has none. All at the top
 * level, so their WBS codes are 1 … 5 in this order (D-130).
 */
function defaultTasks() {
  const a = timelineTask('A', {
    startDate: '2026-11-03',
    dueDate: '2026-11-07',
    status: statusRef('doing'),
    wbsCode: '1',
  });
  const b = timelineTask('B', { startDate: '2026-11-05', dueDate: '2026-11-06', version: 7, wbsCode: '2' });
  const c = timelineTask('C', { startDate: '2026-11-10', dueDate: '2026-11-12', status: statusRef('done'), wbsCode: '3' });
  const s = timelineTask('S', { startDate: '2026-11-14', dueDate: null, wbsCode: '4' });
  const n = timelineTask('N', { wbsCode: '5' });
  return { a, b, c, s, n };
}

async function openTimeline({ shown = project(), tasks, dependencies, milestones = [], truncated, path, setup }: Setup = {}) {
  const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
  api.on('GET', '/projects/:projectId', json(shown));
  api.on('GET', '/projects/:projectId/members', json({ items: MEMBERS }));
  const { a, b, c, s, n } = defaultTasks();
  const server: FakeTimeline = installTimeline(api, {
    tasks: tasks ?? [a, b, c, s, n],
    dependencies: dependencies ?? [dependencyEdge(a, b), dependencyEdge(a, c)],
    milestones,
    truncated,
  });
  setup?.(api);
  const view = renderRoute(path ?? `/projects/${PROJECT_ID}/timeline`);
  await screen.findByRole('heading', { level: 1, name: '타임라인(간트 차트)' });
  // The list of tasks without dates is there whenever the timeline is (the chart itself only with dated tasks).
  await screen.findByRole('region', { name: /^일정 없음/ });
  return { api, server, ...view, user: userEvent.setup() };
}

function grid() {
  return screen.getByRole('grid', { name: /^업무 일정/ });
}

/** A bar by its accessible name's start (the task title). */
function bar(title: string) {
  return within(grid()).getByRole('button', { name: new RegExp(`^${title},`) });
}

function leftOf(element: HTMLElement): number {
  return Number.parseFloat(element.style.left);
}

/** Holds every timeline reload from now on until the returned function is called (to see the screen before it). */
function holdReloads(api: FakeApi, server: FakeTimeline): () => void {
  let release: () => void = () => undefined;
  const gate = new Promise<void>((resolve) => {
    release = resolve;
  });
  api.on('GET', '/projects/:projectId/timeline', async () => {
    await gate;
    return json(server.response());
  });
  return release;
}

/**
 * A finger's tap the way Chromium delivers it (seen in P8-FIX-F2): pointerdown and pointerup on the bar, then — once the
 * screen has updated — the click, which goes to whatever is on top at that point by then: the dialog's overlay if a
 * dialog is open, else the bar. jsdom has no hit testing, so this picks the click's target the same way.
 */
async function tap(element: HTMLElement, pointerId: number) {
  fireEvent.pointerDown(element, { button: 0, pointerId, pointerType: 'touch' });
  fireEvent.pointerUp(element, { button: 0, pointerId, pointerType: 'touch' });
  await act(() => new Promise((resolve) => setTimeout(resolve, 0)));
  fireEvent.click(document.querySelector<HTMLElement>('.mantine-Modal-overlay') ?? element);
}

/**
 * A mouse double click the way a browser delivers it: each press and its click go to whatever is on top by then — the
 * dialog's overlay once a dialog is open (a click there closes it), else the element — and so does the dblclick.
 */
async function mouseDoubleClick(element: HTMLElement) {
  const onTop = () => document.querySelector<HTMLElement>('.mantine-Modal-overlay') ?? element;
  for (const pointerId of [31, 32]) {
    const target = onTop();
    fireEvent.pointerDown(target, { button: 0, pointerId, pointerType: 'mouse', clientX: 300 });
    fireEvent.pointerUp(target, { button: 0, pointerId, pointerType: 'mouse', clientX: 300 });
    fireEvent.click(target);
    await act(() => new Promise((resolve) => setTimeout(resolve, 0)));
  }
  fireEvent.doubleClick(onTop());
  await act(() => new Promise((resolve) => setTimeout(resolve, 0)));
}

function drag(element: HTMLElement, dx: number, { from = 300, pointerId = 1 }: { from?: number; pointerId?: number } = {}) {
  fireEvent.pointerDown(element, { button: 0, pointerId, pointerType: 'mouse', clientX: from });
  fireEvent.pointerMove(element, { pointerId, pointerType: 'mouse', clientX: from + dx / 2 });
  fireEvent.pointerMove(element, { pointerId, pointerType: 'mouse', clientX: from + dx });
  fireEvent.pointerUp(element, { pointerId, pointerType: 'mouse', clientX: from + dx });
}

describe('project timeline (SCR-11)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('names every bar with its title, period and status, and lists tasks without dates apart (FR-102, FR-107)', async () => {
    await openTimeline();
    const chart = await screen.findByRole('grid', { name: '업무 일정 4개' });

    expect(chart).toHaveAccessibleDescription(/위·아래 화살표로 업무를 옮겨 다니고 Enter 로 일정 변경 대화상자/);
    expect(normalizeSpaces(bar('업무 A').getAttribute('aria-label'))).toBe(
      '업무 A, 2026. 11. 3. ~ 2026. 11. 7. (5일), 상태: 진행 중',
    );
    expect(normalizeSpaces(bar('업무 S').getAttribute('aria-label'))).toBe(
      '업무 S, 시작일 2026. 11. 14.만 있음 — 1일로 표시, 상태: 할 일',
    );
    expect(bar('업무 A')).toHaveAttribute('aria-haspopup', 'dialog');
    // Five days wide, a one-date task one day wide (whole days, no time zone).
    expect(bar('업무 A').style.width).toBe(`${5 * DAY}px`);
    expect(bar('업무 S').style.width).toBe(`${DAY}px`);
    expect(leftOf(bar('업무 C')) - leftOf(bar('업무 A'))).toBe(7 * DAY);
    // The status is text next to the title, not only the bar colour (NFR-084).
    // The WBS code comes first in the title cell (D-132).
    const rowA = within(chart).getByRole('row', { name: /^1 업무 A/ });
    expect(within(rowA).getByRole('rowheader')).toHaveTextContent(/^1 업무 A진행 중$/);

    const unscheduled = screen.getByRole('region', { name: '일정 없음 (1)' });
    expect(within(unscheduled).getByRole('link', { name: '업무 N' })).toBeInTheDocument();
    expect(within(unscheduled).getByRole('button', { name: "'업무 N' 일정 지정" })).toBeInTheDocument();
    expect(within(chart).queryByRole('button', { name: /^업무 N,/ })).not.toBeInTheDocument();
    expect(screen.getByText('오늘: 2026. 11. 1.')).toBeInTheDocument();
    expect(screen.getByText('일정 있는 업무 4개 · 일정 없는 업무 1개')).toBeInTheDocument();
  });

  it('shows a schedule conflict as an icon and text with its detail, never by colour alone (FR-106)', async () => {
    await openTimeline();

    expect(screen.getByText('일정 충돌 경고 1건')).toBeInTheDocument();
    const warned = bar('업무 B');
    expect(warned).toHaveAccessibleDescription(
      "일정 충돌: 선행 업무 '업무 A'의 마감일(2026. 11. 7.)보다 먼저 시작합니다.",
    );
    expect(within(warned.parentElement as HTMLElement).getByText('일정 충돌')).toBeInTheDocument();
    expect(bar('업무 C')).not.toHaveAccessibleDescription();
    // One arrow per dependency, in a layer hidden from assistive technology; the conflict has its own line style.
    const arrows = document.querySelectorAll('svg.tf-gantt-arrows path.tf-gantt-arrow');
    expect(arrows).toHaveLength(2);
    expect(document.querySelectorAll('path.tf-gantt-arrow--conflict')).toHaveLength(1);
    expect(document.querySelector('svg.tf-gantt-arrows')).toHaveAttribute('aria-hidden', 'true');
  });

  it('marks each milestone on its date with an icon and its name, and lists them (FR-126)', async () => {
    await openTimeline({
      milestones: [
        milestone({ id: MILESTONE_IDS.m1, name: '베타 출시', dueDate: '2026-11-20' }),
        milestone({ id: MILESTONE_IDS.m2, name: '정식 출시', dueDate: '2026-12-10' }),
      ],
    });

    const legend = screen.getByRole('region', { name: '마일스톤 (2)' });
    expect(normalizeSpaces(legend.textContent)).toContain('베타 출시 — 2026. 11. 20.');
    expect(normalizeSpaces(legend.textContent)).toContain('정식 출시 — 2026. 12. 10.');
    const marker = document.querySelector<HTMLElement>('.tf-gantt-milestone-label[title^="마일스톤 베타 출시"]');
    expect(marker).toHaveTextContent('베타 출시');
    expect(marker?.querySelector('svg')).toBeInTheDocument();
    expect(document.querySelectorAll('.tf-gantt-milestone')).toHaveLength(2);
    // The today line is the server's today (2026-11-01), not the browser clock.
    const todayLine = document.querySelector<HTMLElement>('.tf-gantt-today');
    expect(leftOf(todayLine as HTMLElement) + 1 - DAY / 2).toBe(leftOf(bar('업무 A')) - 2 * DAY);
  });

  it('moves through the bars with the keyboard and changes a schedule in the dialog (K-4, FR-104)', async () => {
    const { api, server, user } = await openTimeline();

    // One tab stop for the whole chart (roving tabindex).
    const bars = within(grid()).getAllByRole('button');
    expect(bars.filter((element) => element.tabIndex === 0)).toHaveLength(1);
    await user.click(screen.getByRole('button', { name: '오늘로 이동' }));
    await user.tab();
    expect(bar('업무 A')).toHaveFocus();
    await user.keyboard('{ArrowDown}');
    expect(bar('업무 B')).toHaveFocus();
    expect(bar('업무 B')).toHaveAttribute('tabindex', '0');
    expect(bar('업무 A')).toHaveAttribute('tabindex', '-1');
    await user.keyboard('{End}');
    expect(bar('업무 S')).toHaveFocus();
    await user.keyboard('{Home}');
    expect(bar('업무 A')).toHaveFocus();
    await user.keyboard('{ArrowDown}');

    await user.keyboard('{Enter}');
    const dialog = await screen.findByRole('dialog', { name: '일정 변경: 업무 B' });
    const start = within(dialog).getByLabelText('시작일');
    expect(start).toHaveFocus();
    expect(start).toHaveValue('2026-11-05');
    expect(start).toHaveAttribute('min', '1000-01-01');
    expect(start).toHaveAttribute('max', '9999-12-31');
    const due = within(dialog).getByLabelText('마감일');
    await user.clear(start);
    await user.type(start, '2026-11-20');
    await user.clear(due);
    await user.type(due, '2026-11-22');
    await user.click(within(dialog).getByRole('button', { name: '저장' }));

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(api.callsTo('PATCH', '/tasks/:taskId/schedule')[0]?.body).toEqual({
      version: 7,
      startDate: '2026-11-20',
      dueDate: '2026-11-22',
    });
    expect(normalizeSpaces((await screen.findByText(/'업무 B' 일정을 저장했습니다/)).textContent)).toBe(
      "'업무 B' 일정을 저장했습니다: 2026. 11. 20. ~ 2026. 11. 22.",
    );
    // The timeline is reloaded in WBS order (D-131 — new dates do not move a task: B, now starting last, keeps its row)
    // and the focus is back on the same task's bar.
    await waitFor(() => expect(bar('업무 B')).toHaveFocus());
    expect(server.byKey('B')).toMatchObject({ startDate: '2026-11-20', dueDate: '2026-11-22', version: 8 });
    const rowB = within(grid()).getByRole('row', { name: /^2 업무 B/ });
    expect(rowB).toHaveAttribute('aria-rowindex', '3');
  });

  it('closes the dialog with Esc and returns to the bar without saving', async () => {
    const { api, user } = await openTimeline();
    await user.click(screen.getByRole('button', { name: '오늘로 이동' }));
    await user.tab();
    await user.keyboard('{Enter}');
    await screen.findByRole('dialog', { name: '일정 변경: 업무 A' });

    await user.keyboard('{Escape}');

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(bar('업무 A')).toHaveFocus();
    expect(api.callsTo('PATCH', '/tasks/:taskId/schedule')).toHaveLength(0);
  });

  it('opens the dialog on a tap and keeps it open — the click after the tap opens it (NFR-103, DEF-20261113-04)', async () => {
    await openTimeline();

    await tap(bar('업무 A'), 21);

    const dialog = await screen.findByRole('dialog', { name: '일정 변경: 업무 A' });
    await act(() => new Promise((resolve) => setTimeout(resolve, 0)));
    expect(dialog).toBeInTheDocument();
    expect(screen.getAllByRole('dialog')).toHaveLength(1);
  });

  it('opens nothing on a touch the browser cancelled, on a single mouse click, or on a touch whose click never came', async () => {
    await openTimeline();
    const noDialog = async () => {
      await act(() => new Promise((resolve) => setTimeout(resolve, 0)));
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    };

    // The browser took the touch over to scroll the chart: pointercancel, no pointerup; a stray click after it.
    fireEvent.pointerDown(bar('업무 A'), { button: 0, pointerId: 22, pointerType: 'touch' });
    fireEvent.pointerCancel(bar('업무 A'), { pointerId: 22, pointerType: 'touch' });
    fireEvent.click(bar('업무 A'));
    await noDialog();

    // A single mouse click (no drag) — the mouse opens the dialog by double click, as before.
    fireEvent.pointerDown(bar('업무 A'), { button: 0, pointerId: 23, pointerType: 'mouse', clientX: 300 });
    fireEvent.pointerUp(bar('업무 A'), { button: 0, pointerId: 23, pointerType: 'mouse', clientX: 300 });
    fireEvent.click(bar('업무 A'));
    await noDialog();

    // A touch ended on the bar but its click never came (a long press): the next press, a mouse click, opens nothing.
    fireEvent.pointerDown(bar('업무 A'), { button: 0, pointerId: 24, pointerType: 'touch' });
    fireEvent.pointerUp(bar('업무 A'), { button: 0, pointerId: 24, pointerType: 'touch' });
    fireEvent.pointerDown(bar('업무 A'), { button: 0, pointerId: 25, pointerType: 'mouse', clientX: 300 });
    fireEvent.pointerUp(bar('업무 A'), { button: 0, pointerId: 25, pointerType: 'mouse', clientX: 300 });
    fireEvent.click(bar('업무 A'));
    await noDialog();
  });

  it('opens the dialog on a click with no pointer events before it — the one an assistive technology sends (DEF-20261113-04)', async () => {
    await openTimeline();

    fireEvent.click(bar('업무 A'));

    const dialog = await screen.findByRole('dialog', { name: '일정 변경: 업무 A' });
    await act(() => new Promise((resolve) => setTimeout(resolve, 0)));
    expect(dialog).toBeInTheDocument();
    expect(screen.getAllByRole('dialog')).toHaveLength(1);
  });

  it('a viewer\'s bar opens no date dialog on a click with no pointer events before it: it follows its link to the task (D-013a)', async () => {
    const { api, router } = await openTimeline({ shown: project({ myRole: 'VIEWER' }) });
    // The task page the link leads to stays loading: only the address matters here.
    api.on('GET', '/tasks/:taskId', async () => {
      await new Promise<void>(() => undefined);
      return json({});
    });
    const link = within(grid()).getByRole('link', { name: /^업무 A,/ });

    fireEvent.click(link);

    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    await waitFor(() => expect(router.state.location.pathname).toBe(`/tasks/${timelineTask('A').id}`));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });

  it('checks start ≤ due in the dialog and shows the server 422 next to the due date (INVALID_SCHEDULE)', async () => {
    const { api, user } = await openTimeline();
    await user.dblClick(bar('업무 A'));
    const dialog = await screen.findByRole('dialog', { name: '일정 변경: 업무 A' });
    const start = within(dialog).getByLabelText('시작일');
    const due = within(dialog).getByLabelText('마감일');

    await user.clear(start);
    await user.type(start, '2026-11-09');
    await user.click(within(dialog).getByRole('button', { name: '저장' }));
    expect(due).toHaveAccessibleDescription('마감일은 시작일과 같거나 그 뒤여야 합니다.');
    expect(api.callsTo('PATCH', '/tasks/:taskId/schedule')).toHaveLength(0);

    api.on('PATCH', '/tasks/:taskId/schedule', problem(422, 'INVALID_SCHEDULE'));
    await user.clear(start);
    await user.type(start, '2026-11-04');
    await user.click(within(dialog).getByRole('button', { name: '저장' }));
    await waitFor(() => expect(due).toHaveAccessibleDescription('시작일은 마감일보다 늦을 수 없습니다.'));
    expect(screen.getByRole('dialog', { name: '일정 변경: 업무 A' })).toBeInTheDocument();
    expect(bar('업무 A')).toHaveAttribute('data-start', '2026-11-03');
  });

  it('drags a bar by whole days and saves both dates with the version (FR-103)', async () => {
    const { api, server } = await openTimeline();
    const before = leftOf(bar('업무 A'));

    drag(bar('업무 A'), 2 * DAY);

    // Moved at once (the server has not answered yet), then saved.
    expect(leftOf(bar('업무 A'))).toBe(before + 2 * DAY);
    await waitFor(() => expect(api.callsTo('PATCH', '/tasks/:taskId/schedule')).toHaveLength(1));
    expect(api.callsTo('PATCH', '/tasks/:taskId/schedule')[0]?.body).toEqual({
      version: 3,
      startDate: '2026-11-05',
      dueDate: '2026-11-09',
    });
    expect(await screen.findByText(/'업무 A' 일정을 저장했습니다/)).toBeInTheDocument();
    await waitFor(() => expect(server.byKey('A').version).toBe(4));
    expect(bar('업무 A')).toHaveAttribute('data-start', '2026-11-05');
    expect(bar('업무 A')).toHaveAttribute('data-due', '2026-11-09');
  });

  it('stretches one end of a bar, and moves a one-date task without inventing its other date (FR-102)', async () => {
    const { api } = await openTimeline();

    const end = bar('업무 C').querySelector<HTMLElement>('[data-handle="end"]');
    drag(end as HTMLElement, DAY);
    await waitFor(() => expect(api.callsTo('PATCH', '/tasks/:taskId/schedule')).toHaveLength(1));
    expect(api.callsTo('PATCH', '/tasks/:taskId/schedule')[0]?.body).toMatchObject({
      startDate: '2026-11-10',
      dueDate: '2026-11-13',
    });

    // A one-date task has no ends to stretch: its bar only moves.
    expect(bar('업무 S').querySelector('[data-handle]')).toBeNull();
    drag(bar('업무 S'), -3 * DAY, { pointerId: 2 });
    await waitFor(() => expect(api.callsTo('PATCH', '/tasks/:taskId/schedule')).toHaveLength(2));
    expect(api.callsTo('PATCH', '/tasks/:taskId/schedule')[1]?.body).toMatchObject({
      startDate: '2026-11-11',
      dueDate: null,
    });
  });

  it('does not drag on a small movement or after Esc', async () => {
    const { api } = await openTimeline();
    const before = leftOf(bar('업무 A'));

    drag(bar('업무 A'), 3);
    fireEvent.pointerDown(bar('업무 A'), { button: 0, pointerId: 5, pointerType: 'mouse', clientX: 300 });
    fireEvent.pointerMove(bar('업무 A'), { pointerId: 5, pointerType: 'mouse', clientX: 300 + 2 * DAY });
    expect(leftOf(bar('업무 A'))).toBe(before + 2 * DAY);
    fireEvent.keyDown(bar('업무 A'), { key: 'Escape' });
    expect(leftOf(bar('업무 A'))).toBe(before);
    fireEvent.pointerUp(bar('업무 A'), { pointerId: 5, pointerType: 'mouse', clientX: 300 + 2 * DAY });

    expect(api.callsTo('PATCH', '/tasks/:taskId/schedule')).toHaveLength(0);
    expect(leftOf(bar('업무 A'))).toBe(before);
  });

  it('puts the bar back and reloads the timeline when someone changed the task first (409, FR-348)', async () => {
    const { api, server } = await openTimeline();
    server.bump('A');
    const before = leftOf(bar('업무 A'));
    const loads = api.callsTo('GET', '/projects/:projectId/timeline').length;
    const release = holdReloads(api, server);

    drag(bar('업무 A'), 2 * DAY);

    // Back where it was as soon as the server refused — not only once the timeline has been loaded again.
    await waitFor(() => expect(api.callsTo('PATCH', '/tasks/:taskId/schedule')).toHaveLength(1));
    await waitFor(() => expect(leftOf(bar('업무 A'))).toBe(before));
    expect(bar('업무 A')).toHaveAttribute('data-start', '2026-11-03');
    release();
    expect(
      await screen.findByText(
        "다른 곳에서 먼저 변경되었습니다. 최신 내용을 확인한 뒤 다시 시도해 주세요. '업무 A' 막대를 원래 자리로 되돌렸습니다. 최신 일정을 다시 불러왔습니다.",
      ),
    ).toBeInTheDocument();
    expect(leftOf(bar('업무 A'))).toBe(before);
    expect(bar('업무 A')).toHaveAttribute('data-start', '2026-11-03');
    await waitFor(() => expect(api.callsTo('GET', '/projects/:projectId/timeline').length).toBeGreaterThan(loads));
  });

  it('puts the bar back with the reason on 422 INVALID_SCHEDULE and on 403', async () => {
    const { api, server } = await openTimeline();
    const before = leftOf(bar('업무 A'));
    api.on('PATCH', '/tasks/:taskId/schedule', problem(422, 'INVALID_SCHEDULE'));
    const release = holdReloads(api, server);

    drag(bar('업무 A'), DAY);
    await waitFor(() => expect(api.callsTo('PATCH', '/tasks/:taskId/schedule')).toHaveLength(1));
    await waitFor(() => expect(leftOf(bar('업무 A'))).toBe(before));
    release();
    expect(
      await screen.findByText("시작일은 마감일보다 늦을 수 없습니다. '업무 A' 막대를 원래 자리로 되돌렸습니다."),
    ).toBeInTheDocument();
    expect(leftOf(bar('업무 A'))).toBe(before);

    // My role was lowered meanwhile: the bar goes back and the project (my role) is loaded again.
    const projectLoads = api.callsTo('GET', '/projects/:projectId').length;
    api.on('PATCH', '/tasks/:taskId/schedule', problem(403, 'ACCESS_DENIED'));
    drag(bar('업무 A'), DAY, { pointerId: 9 });
    expect(
      await screen.findByText("이 작업을 할 권한이 없습니다. '업무 A' 막대를 원래 자리로 되돌렸습니다."),
    ).toBeInTheDocument();
    expect(leftOf(bar('업무 A'))).toBe(before);
    await waitFor(() => expect(api.callsTo('GET', '/projects/:projectId').length).toBeGreaterThan(projectLoads));
  });

  it('gives tasks without dates their dates from the list, then focuses their new bar', async () => {
    const { api, user } = await openTimeline();

    await user.click(screen.getByRole('button', { name: "'업무 N' 일정 지정" }));
    const dialog = await screen.findByRole('dialog', { name: '일정 변경: 업무 N' });
    await user.type(within(dialog).getByLabelText('마감일'), '2026-11-18');
    await user.click(within(dialog).getByRole('button', { name: '저장' }));

    await waitFor(() => expect(bar('업무 N')).toHaveFocus());
    expect(api.callsTo('PATCH', '/tasks/:taskId/schedule')[0]?.body).toEqual({
      version: 3,
      startDate: null,
      dueDate: '2026-11-18',
    });
    expect(screen.getByRole('region', { name: '일정 없음 (0)' })).toHaveTextContent('모든 업무에 일정이 있습니다.');
  });

  it('is read-only for a viewer: bars are links, no handles, no dialog, no "set dates" (D-013a)', async () => {
    const { api, user } = await openTimeline({ shown: project({ myRole: 'VIEWER' }) });
    await user.click(screen.getByRole('button', { name: '오늘로 이동' }));

    expect(screen.getByText('열람자는 일정을 볼 수만 있습니다.')).toBeInTheDocument();
    expect(within(grid()).queryAllByRole('button')).toHaveLength(0);
    const link = within(grid()).getByRole('link', { name: /^업무 A,/ });
    expect(link).toHaveAttribute('href', `/tasks/${timelineTask('A').id}`);
    expect(link.querySelector('[data-handle]')).toBeNull();
    expect(grid()).toHaveAccessibleDescription(/Enter 로 업무 상세를 엽니다/);
    expect(screen.queryByRole('button', { name: /일정 지정/ })).not.toBeInTheDocument();

    drag(link, 2 * DAY);
    expect(link).toHaveAttribute('data-start', '2026-11-03');
    // The bars are still the chart's one tab stop, and the arrow keys still move between them.
    await user.tab();
    expect(link).toHaveFocus();
    await user.keyboard('{ArrowDown}');
    expect(within(grid()).getByRole('link', { name: /^업무 B,/ })).toHaveFocus();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(api.callsTo('PATCH', '/tasks/:taskId/schedule')).toHaveLength(0);
  });

  it('is read-only in an archived project', async () => {
    await openTimeline({ shown: project({ archived: true, archivedAt: '2026-10-30T00:00:00Z' }) });

    expect(screen.getByText('보관된 프로젝트입니다(읽기 전용).')).toBeInTheDocument();
    expect(within(grid()).queryAllByRole('button')).toHaveLength(0);
  });

  it('says so when no task has dates, and still lists the ones without (SCR-11 empty state)', async () => {
    await openTimeline({ tasks: [timelineTask('N')], dependencies: [] });

    expect(screen.getByRole('heading', { name: '일정을 지정한 업무가 없습니다' })).toBeInTheDocument();
    expect(screen.queryByRole('grid')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: "'업무 N' 일정 지정" })).toBeInTheDocument();
  });

  it('tells that only part of the tasks and dependencies is shown and links to the list (truncated, FR-101, D-069)', async () => {
    await openTimeline({ truncated: true });

    expect(
      screen.getByText(
        '업무나 의존 관계가 많아 일부 업무·의존성만 표시합니다(업무는 앞의 2000개까지). 빠진 업무·의존성과 그 경고는 이 차트에 보이지 않습니다. 업무 리스트나 더 좁은 필터로 확인하세요.',
      ),
    ).toBeInTheDocument();
    expect(screen.getByRole('link', { name: '업무 리스트에서 전체 보기' })).toHaveAttribute(
      'href',
      `/projects/${PROJECT_ID}/list`,
    );
  });

  it('shows "not found or no access" for a project I cannot read (D-010)', async () => {
    const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
    api.on('GET', '/projects/:projectId', problem(404, 'RESOURCE_NOT_FOUND'));
    renderRoute(`/projects/${PROJECT_ID}/timeline`);

    expect(await screen.findByRole('heading', { level: 1, name: '찾을 수 없거나 접근 권한이 없습니다' })).toBeInTheDocument();
    expect(api.callsTo('GET', '/projects/:projectId/timeline')).toHaveLength(0);
  });

  it('offers a retry when the timeline cannot be loaded', async () => {
    const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
    api.on('GET', '/projects/:projectId', json(project()));
    api.on('GET', '/projects/:projectId/members', json({ items: MEMBERS }));
    api.on('GET', '/projects/:projectId/timeline', problem(500, 'INTERNAL_ERROR'));
    renderRoute(`/projects/${PROJECT_ID}/timeline`);

    expect(await screen.findByText('타임라인을 불러오지 못했습니다.')).toBeInTheDocument();
    expect(screen.getByText('서버에서 예상하지 못한 오류가 발생했습니다. 잠시 후 다시 시도해 주세요.')).toBeInTheDocument();
    expect(screen.getByText('오류 추적 ID: trace-test-1')).toBeInTheDocument();
    installTimeline(api, { tasks: [timelineTask('A', { startDate: '2026-11-03', dueDate: '2026-11-04' })] });
    await userEvent.setup().click(screen.getByRole('button', { name: '다시 시도' }));
    expect(await screen.findByRole('grid', { name: '업무 일정 1개' })).toBeInTheDocument();
  });

  it('zooms between days and weeks', async () => {
    const { user } = await openTimeline();
    expect(bar('업무 A').style.width).toBe(`${5 * DAY}px`);

    await user.click(screen.getByRole('radio', { name: '주' }));

    expect(bar('업무 A').style.width).toBe(`${5 * 8}px`);
  });

  it('asks for the filtered timeline with the board\'s filters from the URL (D-064, FR-066)', async () => {
    const { api, user } = await openTimeline({ path: `/projects/${PROJECT_ID}/timeline?priority=HIGH&q=${encodeURIComponent('업무')}` });

    const first = api.callsTo('GET', '/projects/:projectId/timeline')[0];
    expect(first?.query.getAll('priority')).toEqual(['HIGH']);
    expect(first?.query.get('q')).toBe('업무');

    await user.click(screen.getByRole('combobox', { name: '담당자' }));
    await user.click(await screen.findByRole('option', { name: '김철수 (kim@example.com)' }));
    await waitFor(() =>
      expect(api.callsTo('GET', '/projects/:projectId/timeline').at(-1)?.query.getAll('assigneeId')).toEqual([
        OTHER_MEMBER_ID,
      ]),
    );
  });

  it('passes the top-level task and leaf-only filters from the URL to the timeline, and keeps them there (D-132, WBS-12)', async () => {
    const root = '0192f5d0-0000-7000-8000-0000000009a1';
    const { api, router, user } = await openTimeline({
      path: `/projects/${PROJECT_ID}/timeline?rootTaskId=${root}&leafOnly=true`,
      // The picker names the chosen top-level task from the tree.
      setup: (fake) =>
        fake.on(
          'GET',
          '/projects/:projectId/task-tree',
          json({ projectId: PROJECT_ID, today: '2026-11-01', nodes: [], truncated: false }),
        ),
    });

    const first = api.callsTo('GET', '/projects/:projectId/timeline')[0];
    expect(first?.query.get('rootTaskId')).toBe(root);
    expect(first?.query.get('leafOnly')).toBe('true');
    expect(screen.getByRole('checkbox', { name: '잎 업무만' })).toBeChecked();

    await user.click(screen.getByRole('checkbox', { name: '잎 업무만' }));
    await waitFor(() => expect(router.state.location.search).toBe(`?rootTaskId=${root}`));
    await waitFor(() =>
      expect(api.callsTo('GET', '/projects/:projectId/timeline').at(-1)?.query.has('leafOnly')).toBe(false),
    );
    expect(api.callsTo('GET', '/projects/:projectId/timeline').at(-1)?.query.get('rootTaskId')).toBe(root);
  });

  it('names a wrong filter in a hand-edited address instead of asking the server (SCR-09 rule)', async () => {
    const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
    api.on('GET', '/projects/:projectId', json(project()));
    api.on('GET', '/projects/:projectId/members', json({ items: MEMBERS }));
    installTimeline(api, { tasks: [timelineTask('A', { startDate: '2026-11-03', dueDate: '2026-11-04' })] });
    const user = userEvent.setup();
    renderRoute(`/projects/${PROJECT_ID}/timeline?priority=SOMETIMES`);

    expect(await screen.findByText(/주소에 올바르지 않은 값이 있습니다: 우선순위\./)).toBeInTheDocument();
    expect(api.callsTo('GET', '/projects/:projectId/timeline')).toHaveLength(0);
    await user.click(screen.getByRole('button', { name: '기본값으로 복구' }));
    expect(await screen.findByRole('grid', { name: '업무 일정 1개' })).toBeInTheDocument();
  });

  it('speaks English with English dates', async () => {
    await changeLanguage('en');
    // After sign-in the account's language applies (D-043).
    const api = installFakeApi({ user: { ...USER, locale: 'en' }, workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
    api.on('GET', '/projects/:projectId', json(project()));
    api.on('GET', '/projects/:projectId/members', json({ items: MEMBERS }));
    const { a, b } = defaultTasks();
    installTimeline(api, { tasks: [a, b], dependencies: [dependencyEdge(a, b)] });
    renderRoute(`/projects/${PROJECT_ID}/timeline`);

    const chart = await screen.findByRole('grid', { name: 'Task schedule, 2 tasks' });
    expect(normalizeSpaces(within(chart).getByRole('button', { name: /^업무 A,/ }).getAttribute('aria-label'))).toBe(
      '업무 A, Nov 3, 2026 – Nov 7, 2026 (5 days), status: In Progress',
    );
    expect(screen.getByText('1 schedule conflict warning')).toBeInTheDocument();
    expect(within(chart).getByRole('button', { name: /^업무 B,/ })).toHaveAccessibleDescription(
      "Schedule conflict: Starts before its predecessor '업무 A' is due (Nov 7, 2026).",
    );
  });
});

/**
 * A WBS tree in pre-order (D-131): P (a summary — its dates are X's and Y's range, D-129) ⊃ X, Y; Z at the top level
 * starts before Y is due (one warning); U is a summary without dates (its only child U1 has none either).
 */
function treeTasks() {
  const p = timelineTask('P', {
    startDate: '2026-11-03',
    dueDate: '2026-11-12',
    subtaskCount: 2,
    depth: 0,
    wbsCode: '1',
    progress: { done: 1, total: 2 },
  });
  const x = timelineTask('X', {
    parentTaskId: p.id,
    startDate: '2026-11-03',
    dueDate: '2026-11-05',
    status: statusRef('done'),
    depth: 1,
    wbsCode: '1.1',
  });
  const y = timelineTask('Y', { parentTaskId: p.id, startDate: '2026-11-10', dueDate: '2026-11-12', depth: 1, wbsCode: '1.2' });
  const z = timelineTask('Z', { startDate: '2026-11-11', dueDate: '2026-11-13', depth: 0, wbsCode: '2' });
  const u = timelineTask('U', { subtaskCount: 1, depth: 0, wbsCode: '3', progress: { done: 0, total: 1 } });
  const u1 = timelineTask('U1', { parentTaskId: u.id, depth: 1, wbsCode: '3.1' });
  return { p, x, y, z, u, u1, tasks: [p, x, y, z, u, u1] };
}

describe('project timeline — WBS hierarchy (D-132, WBS-11)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  async function openTree(shown: Project = project()) {
    const { tasks, y, z } = treeTasks();
    return openTimeline({ shown, tasks, dependencies: [dependencyEdge(y, z)] });
  }

  it('indents the rows in WBS order with their codes, and names a summary bar with "요약" and its progress (AC-390 c)', async () => {
    await openTree();
    const chart = grid();

    expect(within(chart).getAllByRole('row').slice(1).map((row) => normalizeSpaces(row.textContent))).toEqual([
      '1 업무 P할 일요약 · 진척 1/2',
      '1.1 업무 X완료업무 X',
      '1.2 업무 Y할 일업무 Y',
      "2 업무 Z할 일업무 Z일정 충돌: 선행 업무 '업무 Y'의 마감일(2026. 11. 12.)보다 먼저 시작합니다.",
    ]);
    const header = (title: string) => within(chart).getByRole('row', { name: new RegExp(` ${title}`) });
    expect(within(header('업무 X')).getByRole('rowheader').style.paddingLeft).toBe('20px');
    expect(within(header('업무 P')).getByRole('rowheader').style.paddingLeft).toBe('8px');
    expect(normalizeSpaces(bar('업무 P').getAttribute('aria-label'))).toBe(
      '업무 P, 요약 · 진척 1/2, 2026. 11. 3. ~ 2026. 11. 12., 상태: 할 일, 하위 업무 펼침',
    );
    // A bracket with the progress as text and a strip (NFR-235 — shape and text): no drag or resize handle.
    expect(bar('업무 P')).toHaveClass('tf-gantt-bar--summary');
    expect(bar('업무 P')).not.toHaveClass('tf-gantt-bar--editable');
    expect(bar('업무 P').querySelector('[data-handle]')).toBeNull();
    expect(bar('업무 P').querySelector<HTMLElement>('.tf-gantt-summary-fill')?.style.width).toBe(`${5 * DAY}px`);
    expect(bar('업무 X').querySelector('[data-handle]')).not.toBeNull();
    // The grid still counts every task with dates; the toggle has aria-expanded.
    expect(chart).toHaveAccessibleName('업무 일정 4개');
    expect(within(chart).getByRole('button', { name: '업무 P 접기' })).toHaveAttribute('aria-expanded', 'true');
    expect(within(chart).queryByRole('button', { name: /업무 X (접기|펼치기)/ })).not.toBeInTheDocument();

    // The "no schedule" list shows codes too; a summary there offers no dates of its own.
    const unscheduled = screen.getByRole('region', { name: '일정 없음 (2)' });
    expect(normalizeSpaces(unscheduled.textContent)).toContain('3업무 U요약 — 하위 업무의 일정으로 정해짐');
    expect(normalizeSpaces(unscheduled.textContent)).toContain('3.1업무 U1');
    expect(within(unscheduled).queryByRole('button', { name: "'업무 U' 일정 지정" })).not.toBeInTheDocument();
    expect(within(unscheduled).getByRole('button', { name: "'업무 U1' 일정 지정" })).toBeInTheDocument();
  });

  it('never drags a summary bar: no schedule change is sent for it (D-129 SCHEDULE_DERIVED)', async () => {
    const { api } = await openTree();
    const before = bar('업무 P').getAttribute('data-start');

    drag(bar('업무 P'), 3 * DAY);
    fireEvent.pointerDown(bar('업무 P').parentElement as HTMLElement, { button: 0, pointerId: 2, pointerType: 'mouse' });

    expect(bar('업무 P')).toHaveAttribute('data-start', before);
    expect(api.callsTo('PATCH', '/tasks/:taskId/schedule')).toHaveLength(0);
    // A leaf next to it still drags.
    drag(bar('업무 Y'), DAY);
    await waitFor(() => expect(api.callsTo('PATCH', '/tasks/:taskId/schedule')).toHaveLength(1));
    expect(api.callsTo('PATCH', '/tasks/:taskId/schedule')[0]?.body).toMatchObject({ startDate: '2026-11-11' });
  });

  it('opens a read-only dialog for a summary with Enter, Space or a click — for viewers too', async () => {
    const { api, user } = await openTree(project({ myRole: 'VIEWER' }));
    await user.click(screen.getByRole('button', { name: '오늘로 이동' }));
    await user.tab();
    expect(bar('업무 P')).toHaveFocus();
    expect(bar('업무 P')).toHaveAttribute('aria-haspopup', 'dialog');

    await user.keyboard('{Enter}');
    const dialog = await screen.findByRole('dialog', { name: '요약 업무: 업무 P' });
    expect(dialog).toHaveTextContent('하위 업무 일정의 범위로 정해지므로 여기서 바꿀 수 없습니다');
    expect(normalizeSpaces(dialog.textContent)).toContain('기간2026. 11. 3. ~ 2026. 11. 12.');
    expect(dialog).toHaveTextContent('1/2 완료 (취소된 하위 업무 제외)');
    expect(within(dialog).getByRole('link', { name: '업무 상세 열기' })).toHaveAttribute(
      'href',
      `/tasks/${timelineTaskId('P')}`,
    );
    expect(within(dialog).queryByLabelText('시작일')).not.toBeInTheDocument();
    await user.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    await waitFor(() => expect(bar('업무 P')).toHaveFocus());

    await user.keyboard(' ');
    const again = await screen.findByRole('dialog', { name: '요약 업무: 업무 P' });
    // The dialog's own close button (the header's × is named the same).
    const closeButtons = within(again).getAllByRole('button', { name: '닫기' });
    expect(closeButtons.at(-1)).toHaveFocus();
    await user.click(closeButtons.at(-1) as HTMLElement);
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    fireEvent.click(bar('업무 P'));
    expect(await screen.findByRole('dialog', { name: '요약 업무: 업무 P' })).toBeInTheDocument();
    expect(api.callsTo('PATCH', '/tasks/:taskId/schedule')).toHaveLength(0);
  });

  it('collapses and expands with ← and → as the list grid does, hiding the rows and their arrows (D-132)', async () => {
    const { user } = await openTree();
    await user.click(screen.getByRole('button', { name: '오늘로 이동' }));
    await user.tab();
    expect(bar('업무 P')).toHaveFocus();
    expect(document.querySelectorAll('path.tf-gantt-arrow')).toHaveLength(1);

    await user.keyboard('{ArrowLeft}');
    expect(bar('업무 P')).toHaveFocus();
    expect(within(grid()).queryByRole('button', { name: /^업무 X,/ })).not.toBeInTheDocument();
    expect(within(grid()).queryByRole('button', { name: /^업무 Y,/ })).not.toBeInTheDocument();
    expect(bar('업무 P').getAttribute('aria-label')).toMatch(/하위 업무 접힘$/);
    expect(within(grid()).getByRole('button', { name: '업무 P 펼치기' })).toHaveAttribute('aria-expanded', 'false');
    // Y is hidden, so its arrow to Z is not drawn; the warning stays (toolbar and Z's bar).
    expect(document.querySelectorAll('path.tf-gantt-arrow')).toHaveLength(0);
    expect(screen.getByText('일정 충돌 경고 1건')).toBeInTheDocument();
    expect(bar('업무 Z')).toHaveAccessibleDescription(/선행 업무 '업무 Y'/);
    expect(grid()).toHaveAttribute('aria-rowcount', '3');
    expect(grid()).toHaveAccessibleName('업무 일정 4개');
    await user.keyboard('{ArrowDown}');
    expect(bar('업무 Z')).toHaveFocus();
    // A leaf at the top level: ← and → change nothing.
    await user.keyboard('{ArrowLeft}{ArrowRight}');
    expect(bar('업무 Z')).toHaveFocus();
    await user.keyboard('{ArrowUp}{ArrowRight}');

    expect(bar('업무 X')).toBeInTheDocument();
    expect(bar('업무 P')).toHaveFocus();
    expect(document.querySelectorAll('path.tf-gantt-arrow')).toHaveLength(1);
    await user.keyboard('{ArrowRight}');
    expect(bar('업무 X')).toHaveFocus();
    await user.keyboard('{ArrowLeft}');
    expect(bar('업무 P')).toHaveFocus();
    // A modified arrow is not a tree key.
    await user.keyboard('{Shift>}{ArrowLeft}{/Shift}');
    expect(bar('업무 X')).toBeInTheDocument();

    // The mouse: the toggle collapses, and the focus goes to the summary's bar.
    await user.click(within(grid()).getByRole('button', { name: '업무 P 접기' }));
    expect(within(grid()).queryByRole('button', { name: /^업무 X,/ })).not.toBeInTheDocument();
    await waitFor(() => expect(bar('업무 P')).toHaveFocus());
  });

  it.each([
    ['an editor', project()],
    ['a viewer', project({ myRole: 'VIEWER' })],
  ])('opens a summary on a mouse double click and keeps it open: the second click does not close it (%s)', async (_who, shown) => {
    const { api } = await openTree(shown);
    const noDialog = async () => {
      await act(() => new Promise((resolve) => setTimeout(resolve, 0)));
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    };

    // A single mouse click opens nothing, as on a leaf bar (the mouse opens by double click).
    fireEvent.pointerDown(bar('업무 P'), { button: 0, pointerId: 30, pointerType: 'mouse', clientX: 300 });
    fireEvent.pointerUp(bar('업무 P'), { button: 0, pointerId: 30, pointerType: 'mouse', clientX: 300 });
    fireEvent.click(bar('업무 P'));
    await noDialog();

    await mouseDoubleClick(bar('업무 P'));

    const dialog = await screen.findByRole('dialog', { name: '요약 업무: 업무 P' });
    await act(() => new Promise((resolve) => setTimeout(resolve, 0)));
    expect(dialog).toBeInTheDocument();
    expect(screen.getAllByRole('dialog')).toHaveLength(1);
    expect(api.callsTo('PATCH', '/tasks/:taskId/schedule')).toHaveLength(0);
  });

  it('expands a collapsed summary again when its hidden child gets dates from the "no schedule" list, and focuses the new bar', async () => {
    const { p, x, y, z, u, u1 } = treeTasks();
    const w = timelineTask('W', { parentTaskId: p.id, depth: 1, wbsCode: '1.3' });
    const { api, user } = await openTimeline({
      tasks: [{ ...p, subtaskCount: 3 }, x, y, w, z, u, u1],
      dependencies: [dependencyEdge(y, z)],
    });
    await user.click(within(grid()).getByRole('button', { name: '업무 P 접기' }));
    await waitFor(() => expect(bar('업무 P')).toHaveFocus());
    expect(within(grid()).queryByRole('button', { name: /^업무 X,/ })).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: "'업무 W' 일정 지정" }));
    const dialog = await screen.findByRole('dialog', { name: '일정 변경: 업무 W' });
    await user.type(within(dialog).getByLabelText('시작일'), '2026-11-06');
    await user.type(within(dialog).getByLabelText('마감일'), '2026-11-08');
    await user.click(within(dialog).getByRole('button', { name: '저장' }));

    // W's bar is under the collapsed P: P is expanded so the bar is drawn, and the focus reaches it (not the side panel).
    await waitFor(() => expect(bar('업무 W')).toHaveFocus());
    expect(within(grid()).getByRole('button', { name: '업무 P 접기' })).toHaveAttribute('aria-expanded', 'true');
    expect(bar('업무 X')).toBeInTheDocument();
    expect(bar('업무 P').getAttribute('aria-label')).toMatch(/하위 업무 펼침$/);
    // The chart's one tab stop is W's bar.
    expect(within(grid()).getAllByRole('button').filter((element) => element.tabIndex === 0)).toEqual([bar('업무 W')]);
    expect(api.callsTo('PATCH', '/tasks/:taskId/schedule')[0]?.body).toMatchObject({
      startDate: '2026-11-06',
      dueDate: '2026-11-08',
    });
  });

  it.each([
    ['an editor', project()],
    ['a viewer', project({ myRole: 'VIEWER' })],
  ])('tells that moving to a task scrolls the chart to its bar (%s)', async (_who, shown) => {
    await openTree(shown);

    expect(grid()).toHaveAccessibleDescription(/Home·End 는 처음과 끝으로 이동합니다\. 업무로 이동하면 차트가 그 막대가 보이도록 스크롤됩니다\./);
  });

  const escaped = (text: string) => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

  /** The summary keys' sentences of the chart's instructions (WBS-11 tester note): the arrows, then the summary bar. */
  const SUMMARY_ARROWS = {
    ko: '요약 업무에서 오른쪽 화살표는 하위 업무를 펼치거나 첫 하위 업무로, 왼쪽 화살표는 접거나 상위 업무로 갑니다.',
    en: 'On a summary task, the Right arrow expands it or goes to its first subtask, and the Left arrow collapses it or goes to its parent.',
  };

  it.each([
    ['an editor', project(), '요약 막대는 끌 수 없고 Enter 로 요약 정보를 엽니다.', true],
    ['a viewer', project({ myRole: 'VIEWER' }), '요약 막대는 Enter 로 요약 정보를 엽니다.', false],
  ])('tells how the arrows collapse and expand a summary and how its bar opens, never dragged (%s)', async (_who, shown, bar, drags) => {
    await openTree(shown);

    expect(grid()).toHaveAccessibleDescription(new RegExp(`${escaped(`${SUMMARY_ARROWS.ko} ${bar}`)}$`));
    // Only an editor drags leaf bars, and is told so (before the summary sentences).
    const leafDrag = '마우스로 막대를 끌어 옮기거나 양 끝을 끌어 기간을 바꿀 수도 있습니다.';
    expect(grid()).toHaveAccessibleDescription(
      drags ? expect.stringContaining(leafDrag) : expect.not.stringContaining(leafDrag),
    );
  });

  it.each([
    ['an editor', project(), 'Summary bars cannot be dragged; Enter opens the summary details.', true],
    ['a viewer', project({ myRole: 'VIEWER' }), 'Enter on a summary bar opens the summary details.', false],
  ])('tells the same in English (%s)', async (_who, shown, bar, drags) => {
    await changeLanguage('en');
    const api = installFakeApi({ user: { ...USER, locale: 'en' }, workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
    api.on('GET', '/projects/:projectId', json(shown));
    api.on('GET', '/projects/:projectId/members', json({ items: MEMBERS }));
    const { tasks, y, z } = treeTasks();
    installTimeline(api, { tasks, dependencies: [dependencyEdge(y, z)] });
    renderRoute(`/projects/${PROJECT_ID}/timeline`);

    const chart = await screen.findByRole('grid', { name: /^Task schedule/ });
    expect(chart).toHaveAccessibleDescription(new RegExp(`${escaped(`${SUMMARY_ARROWS.en} ${bar}`)}$`));
    const leafDrag = 'With a mouse you can also drag a bar to move it or drag its ends to change its length.';
    expect(chart).toHaveAccessibleDescription(
      drags ? expect.stringContaining(leafDrag) : expect.not.stringContaining(leafDrag),
    );
  });
});
