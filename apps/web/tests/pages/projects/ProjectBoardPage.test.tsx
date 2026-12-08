import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import type { components } from '@/api/generated/schema';
import { changeLanguage } from '@/i18n/i18n';

import { installFakeApi, json, problem } from '../../support/fake-api';
import { type FakeTasksOptions, installTasks } from '../../support/fake-tasks';
import {
  meAsProjectMember,
  OTHER_MEMBER_ID,
  PERSONAL_WORKSPACE,
  project,
  PROJECT_ID,
  projectMember,
  STATUS_IDS,
  statusRef,
  taskListItem,
  teamWorkspace,
  USER,
  VIEWER_MEMBER,
} from '../../support/fixtures';
import { normalizeSpaces, renderRoute } from '../../test-utils';

type Project = components['schemas']['Project'];
type TaskListItem = components['schemas']['TaskListItem'];
type CurrentUser = components['schemas']['CurrentUser'];

const BOARD = `/projects/${PROJECT_ID}/board`;
const LOGIN_ID = '0192f5d0-0000-7000-8000-000000000601';
const PAYMENT_ID = '0192f5d0-0000-7000-8000-000000000602';
const RELEASE_ID = '0192f5d0-0000-7000-8000-000000000603';
const OLD_ID = '0192f5d0-0000-7000-8000-000000000604';
const CHILD_ID = '0192f5d0-0000-7000-8000-000000000605';

/** P1's board: one card per column but "취소", and an archived task that the board leaves out (AC-061). */
function boardTasks(): TaskListItem[] {
  return [
    // AC-063: an unassigned HIGH card past its due date.
    taskListItem({
      id: LOGIN_ID,
      title: '로그인 화면 설계',
      priority: 'HIGH',
      dueDate: '2026-10-20',
      overdue: true,
      version: 3,
    }),
    taskListItem({
      id: PAYMENT_ID,
      title: '결제 연동',
      statusId: STATUS_IDS.doing,
      status: statusRef('doing'),
      assigneeId: OTHER_MEMBER_ID,
      assignee: { id: OTHER_MEMBER_ID, displayName: '김철수' },
      priority: 'URGENT',
      dueDate: '2026-11-03',
      dueSoon: true,
    }),
    taskListItem({
      id: RELEASE_ID,
      title: '배포 준비',
      statusId: STATUS_IDS.done,
      status: statusRef('done'),
      assigneeId: USER.id,
      assignee: { id: USER.id, displayName: USER.displayName },
      priority: 'LOW',
      completedAt: '2026-10-30T01:00:00Z',
    }),
    taskListItem({ id: OLD_ID, title: '옛 업무', archived: true, archivedAt: '2026-10-29T00:00:00Z' }),
  ];
}

interface Setup extends FakeTasksOptions {
  shown?: Project;
  path?: string;
  account?: CurrentUser;
}

async function openBoard({ shown = project(), path = BOARD, account = USER, ...options }: Setup = {}) {
  const api = installFakeApi({ user: account, workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
  api.on('GET', '/projects/:projectId', json(shown));
  api.on('GET', '/projects/:projectId/members', json({ items: [meAsProjectMember(), projectMember(), VIEWER_MEMBER] }));
  const fake = installTasks(api, { tasks: boardTasks(), ...options });
  const view = renderRoute(path);
  await screen.findByRole('heading', { level: 1, name: account.locale === 'en' ? 'Kanban board' : '칸반 보드' });
  await screen.findByRole('region', { name: account.locale === 'en' ? 'Board columns' : '보드 열' });
  return { api, fake, ...view, user: userEvent.setup() };
}

function column(name: string): HTMLElement {
  return within(screen.getByRole('region', { name: '보드 열' })).getByRole('region', { name });
}

function card(columnName: string, title: string): HTMLElement {
  const item = within(column(columnName))
    .getAllByRole('listitem')
    .find((candidate) => within(candidate).queryByRole('link', { name: title }));
  if (!item) {
    throw new Error(`No card ${title} in ${columnName}`);
  }
  return item;
}

function statusButton(title: string): HTMLElement {
  return screen.getByRole('button', { name: `'${title}' 상태 변경` });
}

/** The live region that reads the result of a move (AC-067). */
function liveRegion(): HTMLElement {
  const region = document.querySelector('[aria-live="polite"]');
  if (!(region instanceof HTMLElement)) {
    throw new Error('No polite live region');
  }
  return region;
}

/**
 * The drop target under the pointer. jsdom has no layout, so `document.elementsFromPoint` — what the drag asks for the
 * column under the pointer (D-067) — answers with the given element.
 */
function pointAt(element: HTMLElement) {
  Object.defineProperty(document, 'elementsFromPoint', { configurable: true, value: vi.fn(() => [element]) });
}

const MOUSE = { pointerId: 1, pointerType: 'mouse', button: 0 } as const;

/**
 * Drags a card with the mouse (D-067): presses on a part of the card that is not its link or button (the assignee line),
 * moves past the start distance over the target column and — unless told not to — releases there.
 */
function dragCard(title: string, from: string, to: string, { release = true }: { release?: boolean } = {}) {
  const item = card(from, title);
  pointAt(column(to));
  fireEvent.pointerDown(within(item).getByText(/^담당자:/), { ...MOUSE, clientX: 10, clientY: 10 });
  fireEvent.pointerMove(item, { ...MOUSE, clientX: 40, clientY: 14 });
  if (release) {
    fireEvent.pointerUp(item, { ...MOUSE, clientX: 40, clientY: 14 });
  }
  return item;
}

/**
 * That a gesture sent no status change. A move goes out only after its optimistic step (asynchronous), so the check
 * waits for anything that was started by mistake to reach the server first.
 */
async function expectNoMove(api: { callsTo: (method: 'PATCH', path: string) => unknown[] }) {
  await act(async () => {
    await new Promise((resolve) => setTimeout(resolve, 50));
  });
  expect(api.callsTo('PATCH', '/tasks/:taskId/status')).toHaveLength(0);
}

/** Choose a status from a card's menu with the pointer. */
async function moveWithMenu(user: ReturnType<typeof userEvent.setup>, title: string, status: string) {
  await user.click(statusButton(title));
  await user.click(await screen.findByRole('menuitemradio', { name: status }));
}

describe('kanban board (SCR-10, FR-061·062)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('shows the active statuses as columns with their counts, and archived tasks nowhere (AC-061)', async () => {
    await openBoard();

    const columns = within(screen.getByRole('region', { name: '보드 열' })).getAllByRole('region');
    expect(columns.map((region) => within(region).getByRole('heading', { level: 2 }).textContent)).toEqual([
      '할 일',
      '진행 중',
      '완료',
      '취소',
    ]);
    expect(column('할 일')).toHaveTextContent('1개');
    expect(column('진행 중')).toHaveTextContent('1개');
    expect(column('취소')).toHaveTextContent('0개');
    expect(column('취소')).toHaveTextContent('카드 없음');
    expect(screen.queryByText('옛 업무')).not.toBeInTheDocument();
  });

  it('shows title, "unassigned", priority icon + text and the due date with "overdue"/"due soon" (AC-063, AC-264)', async () => {
    await openBoard();

    const login = card('할 일', '로그인 화면 설계');
    expect(within(login).getByRole('link', { name: '로그인 화면 설계' })).toHaveAttribute('href', `/tasks/${LOGIN_ID}`);
    expect(login).toHaveTextContent('담당자: 미배정');
    expect(login).toHaveTextContent('우선순위높음');
    expect(normalizeSpaces(login.textContent)).toContain('2026. 10. 20.');
    expect(login).toHaveTextContent('지연');
    const payment = card('진행 중', '결제 연동');
    expect(payment).toHaveTextContent('담당자: 김철수');
    expect(payment).toHaveTextContent('긴급');
    expect(payment).toHaveTextContent('마감 임박');
  });

  it('moves a card with the keyboard: card → "change status" → arrow → Enter (FR-064, K-3, AC-067)', async () => {
    const { api, fake, user } = await openBoard();

    within(card('할 일', '로그인 화면 설계')).getByRole('link', { name: '로그인 화면 설계' }).focus();
    await user.tab();
    expect(statusButton('로그인 화면 설계')).toHaveFocus();
    await user.keyboard('{Enter}');
    const menu = await screen.findByRole('menu');
    expect(within(menu).getAllByRole('menuitemradio').map((item) => item.textContent)).toEqual([
      '할 일',
      '진행 중',
      '완료',
      '취소',
    ]);
    // The menu opens on the current status, checked; the arrow keys go through the others.
    const current = within(menu).getByRole('menuitemradio', { name: '할 일' });
    expect(current).toHaveAttribute('aria-checked', 'true');
    await waitFor(() => expect(current).toHaveFocus());
    await user.keyboard('{ArrowDown}');
    expect(within(menu).getByRole('menuitemradio', { name: '진행 중' })).toHaveFocus();
    await user.keyboard('{Enter}');

    await waitFor(() => expect(liveRegion()).toHaveTextContent("'진행 중'으로 이동했습니다"));
    expect(api.callsTo('PATCH', '/tasks/:taskId/status').map((call) => call.body)).toEqual([
      { statusId: STATUS_IDS.doing, version: 3 },
    ]);
    expect(card('진행 중', '로그인 화면 설계')).toBeInTheDocument();
    expect(within(column('할 일')).queryByRole('link', { name: '로그인 화면 설계' })).not.toBeInTheDocument();
    expect(column('할 일')).toHaveTextContent('0개');
    expect(column('진행 중')).toHaveTextContent('2개');
    // The focus stays on the moved card (AC-067).
    await waitFor(() => expect(statusButton('로그인 화면 설계')).toHaveFocus());
    expect(fake.byTitle('로그인 화면 설계').statusId).toBe(STATUS_IDS.doing);
  });

  it('moves the card before the server answers, and keeps it there once it agrees (FR-063)', async () => {
    const { fake, user } = await openBoard();
    const release = fake.hold();

    await moveWithMenu(user, '로그인 화면 설계', '완료');

    expect(await screen.findByText((_, node) => node === card('완료', '로그인 화면 설계'))).toBeInTheDocument();
    expect(statusButton('로그인 화면 설계')).toHaveAttribute('aria-disabled', 'true');
    release();
    await waitFor(() => expect(liveRegion()).toHaveTextContent("'완료'로 이동했습니다"));
    expect(card('완료', '로그인 화면 설계')).not.toHaveTextContent('지연');
    await waitFor(() => expect(statusButton('로그인 화면 설계')).not.toHaveAttribute('aria-disabled'));
  });

  it('marks what the transition rules forbid, and puts the card back with the reason on 422 (FR-068, AC-069)', async () => {
    const { api, user } = await openBoard({
      enforceTransitions: true,
      transitions: [
        { fromStatusId: STATUS_IDS.todo, toStatusId: STATUS_IDS.doing },
        { fromStatusId: STATUS_IDS.doing, toStatusId: STATUS_IDS.done },
      ],
    });
    expect(screen.getByText(/전환 규칙이 켜져 있어/)).toBeInTheDocument();

    await user.click(statusButton('로그인 화면 설계'));
    const menu = await screen.findByRole('menu');
    const names = within(menu)
      .getAllByRole('menuitemradio')
      .map((item) => item.getAttribute('aria-label') ?? item.textContent);
    expect(names).toEqual([
      '할 일',
      '진행 중',
      '완료 (이동 불가)',
      '취소 (이동 불가)',
    ]);
    // While the card is being moved, the columns it may not go to say so in text (FR-068).
    expect(column('완료')).toHaveTextContent('이동 불가');
    expect(column('취소')).toHaveTextContent('이동 불가');
    expect(column('진행 중')).not.toHaveTextContent('이동 불가');
    await user.click(within(menu).getByRole('menuitemradio', { name: '완료 (이동 불가)' }));

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent("'로그인 화면 설계' 업무를 옮기지 못했습니다");
    expect(alert).toHaveTextContent('전환 규칙상 이 상태로 바꿀 수 없습니다.');
    expect(alert).toHaveTextContent('카드를 원래 열로 되돌렸습니다.');
    expect(card('할 일', '로그인 화면 설계')).toBeInTheDocument();
    expect(column('완료')).toHaveTextContent('1개');
    expect(column('할 일')).toHaveTextContent('1개');
    expect(api.callsTo('PATCH', '/tasks/:taskId/status')).toHaveLength(1);
    await waitFor(() => expect(statusButton('로그인 화면 설계')).toHaveFocus());
    // The menu is closed again: no column is marked any more.
    expect(column('완료')).not.toHaveTextContent('이동 불가');
  });

  it('on 409 puts the card back, says someone changed it first and shows the latest board (AC-066)', async () => {
    const { api, fake, user } = await openBoard();
    // Someone else renamed the task after the board was loaded.
    fake.touch('로그인 화면 설계', { title: '로그인 화면 설계 v2' });
    const boardLoads = api.callsTo('GET', '/projects/:projectId/board').length;

    await moveWithMenu(user, '로그인 화면 설계', '진행 중');

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent("'로그인 화면 설계' 업무를 옮기지 못했습니다");
    expect(alert).toHaveTextContent('다른 사용자가 먼저 변경했습니다.');
    expect(alert).toHaveTextContent('카드를 원래 열로 되돌렸습니다.');
    // The board is loaded again and shows what the other person saved, still in its own column.
    expect(await within(column('할 일')).findByRole('link', { name: '로그인 화면 설계 v2' })).toBeInTheDocument();
    expect(api.callsTo('GET', '/projects/:projectId/board').length).toBeGreaterThan(boardLoads);
    expect(column('진행 중')).toHaveTextContent('1개');
  });

  it('on 403 puts the card back, says why and reloads my role in the project', async () => {
    const { api, user } = await openBoard({ denyWrites: true });
    const projectLoads = api.callsTo('GET', '/projects/:projectId').length;

    await moveWithMenu(user, '결제 연동', '완료');

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('이 작업을 할 권한이 없습니다.');
    expect(card('진행 중', '결제 연동')).toBeInTheDocument();
    await waitFor(() => expect(api.callsTo('GET', '/projects/:projectId').length).toBeGreaterThan(projectLoads));
  });

  it('lets the alert be dismissed and announces a refusal again when it repeats', async () => {
    const { user } = await openBoard({ denyWrites: true });

    await moveWithMenu(user, '결제 연동', '완료');
    const first = await screen.findByRole('alert');
    await moveWithMenu(user, '결제 연동', '완료');
    await waitFor(() => expect(screen.getByRole('alert')).not.toBe(first));

    await user.click(screen.getByRole('button', { name: '안내 닫기' }));
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('says when only part of the board is shown and links to the list with the same filters (FR-067, AC-068)', async () => {
    await openBoard({ boardLimit: 2, path: `${BOARD}?priority=HIGH&priority=URGENT&priority=LOW` });

    expect(screen.getByText('일부만 표시됩니다 — 리스트 뷰에서 필터를 사용하세요')).toBeInTheDocument();
    expect(screen.getByText('보드에는 업무를 최대 2,000개까지 보여 줍니다. 열의 개수는 실제 전체 개수입니다.')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: '업무 리스트에서 보기' })).toHaveAttribute(
      'href',
      `/projects/${PROJECT_ID}/list?priority=LOW&priority=HIGH&priority=URGENT`,
    );
    // The count is the actual one; the cards shown stop at the limit.
    expect(column('완료')).toHaveTextContent('1개');
    expect(column('완료')).toHaveTextContent('1개 중 0개 표시');
    expect(column('완료')).toHaveTextContent('카드 없음');
  });

  it('shows no limit notice while everything fits', async () => {
    await openBoard();

    expect(screen.queryByText(/일부만 표시됩니다/)).not.toBeInTheDocument();
  });

  it('gives a VIEWER the board without moves (SCR-10, AC-066)', async () => {
    await openBoard({ shown: project({ myRole: 'VIEWER' }) });

    expect(screen.getByText('열람자는 업무 상태를 바꿀 수 없습니다.')).toBeInTheDocument();
    for (const title of ['로그인 화면 설계', '결제 연동', '배포 준비']) {
      expect(statusButton(title)).toBeDisabled();
    }
  });

  it('gives no moves in an archived project (D-018)', async () => {
    await openBoard({ shown: project({ archived: true, archivedAt: '2026-10-31T00:00:00Z' }) });

    expect(screen.getByText('보관된 프로젝트입니다(읽기 전용).')).toBeInTheDocument();
    expect(statusButton('로그인 화면 설계')).toBeDisabled();
  });

  it('filters by assignee (with "unassigned"), priority and title in the URL, as in the list (FR-066, AC-070)', async () => {
    const { api, router, user } = await openBoard();

    await user.click(screen.getByRole('combobox', { name: '담당자' }));
    await user.click(await screen.findByRole('option', { name: '미배정' }));
    await waitFor(() => expect(router.state.location.search).toBe('?unassigned=true'));
    await waitFor(() => expect(within(column('진행 중')).queryByRole('listitem')).not.toBeInTheDocument());
    expect(card('할 일', '로그인 화면 설계')).toBeInTheDocument();
    expect(column('진행 중')).toHaveTextContent('0개');

    await user.type(screen.getByRole('searchbox', { name: '제목 검색' }), '로그인{Enter}');
    await waitFor(() => expect(router.state.location.search).toBe(`?unassigned=true&q=${encodeURIComponent('로그인')}`));
    const last = api.callsTo('GET', '/projects/:projectId/board').at(-1);
    expect(last?.query.get('unassigned')).toBe('true');
    expect(last?.query.get('q')).toBe('로그인');
  });

  it('reads its filters back from the address (a reload or a shared link — FR-084)', async () => {
    const { api } = await openBoard({ path: `${BOARD}?assigneeId=${OTHER_MEMBER_ID}&priority=URGENT` });

    const request = api.callsTo('GET', '/projects/:projectId/board').at(-1);
    expect(request?.query.getAll('assigneeId')).toEqual([OTHER_MEMBER_ID]);
    expect(request?.query.getAll('priority')).toEqual(['URGENT']);
    expect(await within(column('진행 중')).findByRole('link', { name: '결제 연동' })).toBeInTheDocument();
    expect(within(column('할 일')).queryByRole('listitem')).not.toBeInTheDocument();
    // The filter shows the chosen person (a pill in the filters, not only the card).
    expect(screen.getByRole('region', { name: '필터' })).toHaveTextContent('김철수');
  });

  it('names a wrong condition of a hand-edited address and restores it without asking the server (SCR-09)', async () => {
    const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
    api.on('GET', '/projects/:projectId', json(project()));
    api.on('GET', '/projects/:projectId/members', json({ items: [meAsProjectMember()] }));
    installTasks(api, { tasks: boardTasks() });
    const { router } = renderRoute(`${BOARD}?priority=SUPER&q=로그인`);
    const user = userEvent.setup();

    expect(await screen.findByText('주소의 조건을 쓸 수 없습니다')).toBeInTheDocument();
    expect(screen.getByText(/주소에 올바르지 않은 값이 있습니다: 우선순위\./)).toBeInTheDocument();
    expect(api.callsTo('GET', '/projects/:projectId/board')).toHaveLength(0);

    await user.click(screen.getByRole('button', { name: '기본값으로 복구' }));

    expect(router.state.location.search).toBe(`?q=${encodeURIComponent('로그인')}`);
    const area = await screen.findByRole('region', { name: '보드 열' });
    expect(await within(area).findByRole('link', { name: '로그인 화면 설계' })).toBeInTheDocument();
  });

  it('narrows the board to a top-level task and to leaf tasks from the address, and keeps both there (D-132, WBS-12)', async () => {
    const { api, router, user } = await openBoard({
      tasks: [
        ...boardTasks(),
        taskListItem({
          id: CHILD_ID,
          title: '결제 화면',
          parentTaskId: PAYMENT_ID,
          statusId: STATUS_IDS.doing,
          status: statusRef('doing'),
        }),
      ],
      path: `${BOARD}?rootTaskId=${PAYMENT_ID}&leafOnly=true`,
    });

    const request = api.callsTo('GET', '/projects/:projectId/board').at(-1);
    expect(request?.query.get('rootTaskId')).toBe(PAYMENT_ID);
    expect(request?.query.get('leafOnly')).toBe('true');
    // PAYMENT_ID's subtree, leaves only: its child, not itself (a summary) nor the other top-level tasks.
    expect(await within(column('진행 중')).findByRole('link', { name: '결제 화면' })).toBeInTheDocument();
    expect(within(column('진행 중')).queryByRole('link', { name: '결제 연동' })).not.toBeInTheDocument();
    expect(within(column('할 일')).queryByRole('listitem')).not.toBeInTheDocument();
    expect(screen.getByRole('checkbox', { name: '잎 업무만' })).toBeChecked();

    await user.click(screen.getByRole('checkbox', { name: '잎 업무만' }));
    await waitFor(() => expect(router.state.location.search).toBe(`?rootTaskId=${PAYMENT_ID}`));
    expect(await within(column('진행 중')).findByRole('link', { name: '결제 연동' })).toBeInTheDocument();
    expect(api.callsTo('GET', '/projects/:projectId/board').at(-1)?.query.has('leafOnly')).toBe(false);
  });

  it('moves a card of a board narrowed by the top-level picker without reloading the task tree (WBS-12 R1)', async () => {
    const { api, router, user } = await openBoard({ path: `${BOARD}?rootTaskId=${PAYMENT_ID}` });
    const treeCalls = () => api.callsTo('GET', '/projects/:projectId/task-tree');
    const picker = screen.getByRole('combobox', { name: '최상위 업무' });
    await waitFor(() => expect(picker).toHaveValue('2 결제 연동'));

    // The picker used: another top-level task chosen.
    await user.click(picker);
    await user.click(await screen.findByRole('option', { name: '1 로그인 화면 설계' }));
    await waitFor(() => expect(router.state.location.search).toBe(`?rootTaskId=${LOGIN_ID}`));
    expect(await within(column('할 일')).findByRole('link', { name: '로그인 화면 설계' })).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('listbox')).not.toBeInTheDocument());
    const treeRequests = treeCalls().length;
    const boardRequests = api.callsTo('GET', '/projects/:projectId/board').length;

    await moveWithMenu(user, '로그인 화면 설계', '진행 중');
    await waitFor(() => expect(liveRegion()).toHaveTextContent("'진행 중'으로 이동했습니다"));
    // The board is reloaded after the move (`refreshTaskViews`) — the whole task tree, only to name the choice, is not.
    await waitFor(() => expect(api.callsTo('GET', '/projects/:projectId/board').length).toBeGreaterThan(boardRequests));
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 50));
    });
    expect(treeCalls()).toHaveLength(treeRequests);
    expect(picker).toHaveValue('1 로그인 화면 설계');
  });

  it('names a wrong top-level task or leaf-only value in the address without asking the server (D-068)', async () => {
    const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
    api.on('GET', '/projects/:projectId', json(project()));
    api.on('GET', '/projects/:projectId/members', json({ items: [meAsProjectMember()] }));
    installTasks(api, { tasks: boardTasks() });
    const { router } = renderRoute(`${BOARD}?rootTaskId=nope&leafOnly=yes&q=x`);
    const user = userEvent.setup();

    expect(await screen.findByText(/주소에 올바르지 않은 값이 있습니다: 최상위 업무, 잎 업무만\./)).toBeInTheDocument();
    expect(api.callsTo('GET', '/projects/:projectId/board')).toHaveLength(0);

    await user.click(screen.getByRole('button', { name: '기본값으로 복구' }));
    expect(router.state.location.search).toBe('?q=x');
  });

  it('shows "not found or no access" for a project I cannot read (D-010)', async () => {
    const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE] });
    api.on('GET', '/projects/:projectId', problem(404, 'RESOURCE_NOT_FOUND'));
    renderRoute(BOARD);

    expect(await screen.findByRole('heading', { level: 1, name: '찾을 수 없거나 접근 권한이 없습니다' })).toBeInTheDocument();
  });

  it('offers a retry when the board cannot be loaded', async () => {
    const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
    api.on('GET', '/projects/:projectId', json(project()));
    api.on('GET', '/projects/:projectId/members', json({ items: [] }));
    installTasks(api, { tasks: boardTasks() });
    api.on('GET', '/projects/:projectId/board', problem(500, 'INTERNAL_ERROR'));
    const user = userEvent.setup();
    renderRoute(BOARD);

    expect(await screen.findByText('서버에서 예상하지 못한 오류가 발생했습니다. 잠시 후 다시 시도해 주세요.')).toBeInTheDocument();
    installTasks(api, { tasks: boardTasks() });
    await user.click(screen.getByRole('button', { name: '다시 시도' }));

    expect(await screen.findByRole('region', { name: '보드 열' })).toBeInTheDocument();
  });
});

describe('dragging cards (FR-063, D-067)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  afterEach(() => {
    Reflect.deleteProperty(document, 'elementsFromPoint');
  });

  it('moves a card dropped on another column with the same status change as the menu (AC-064)', async () => {
    const { api, fake } = await openBoard();

    dragCard('로그인 화면 설계', '할 일', '진행 중');

    await waitFor(() => expect(liveRegion()).toHaveTextContent("'진행 중'으로 이동했습니다"));
    expect(api.callsTo('PATCH', '/tasks/:taskId/status').map((call) => call.body)).toEqual([
      { statusId: STATUS_IDS.doing, version: 3 },
    ]);
    expect(card('진행 중', '로그인 화면 설계')).toBeInTheDocument();
    expect(column('할 일')).toHaveTextContent('0개');
    expect(fake.byTitle('로그인 화면 설계').statusId).toBe(STATUS_IDS.doing);
  });

  it('marks the columns the rules forbid while dragging, and puts a refused card back on 422 (FR-068, AC-069)', async () => {
    const { api } = await openBoard({
      enforceTransitions: true,
      transitions: [{ fromStatusId: STATUS_IDS.todo, toStatusId: STATUS_IDS.doing }],
    });

    dragCard('로그인 화면 설계', '할 일', '완료', { release: false });
    expect(column('완료')).toHaveTextContent('이동 불가');
    expect(column('취소')).toHaveTextContent('이동 불가');
    expect(column('진행 중')).not.toHaveTextContent('이동 불가');
    fireEvent.pointerUp(card('할 일', '로그인 화면 설계'), { ...MOUSE, clientX: 40, clientY: 14 });

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('전환 규칙상 이 상태로 바꿀 수 없습니다.');
    expect(alert).toHaveTextContent('카드를 원래 열로 되돌렸습니다.');
    expect(card('할 일', '로그인 화면 설계')).toBeInTheDocument();
    expect(column('완료')).not.toHaveTextContent('이동 불가');
    expect(api.callsTo('PATCH', '/tasks/:taskId/status')).toHaveLength(1);
  });

  it('puts a dropped card back on 409, says someone changed it first and reloads the board (AC-066)', async () => {
    const { api, fake } = await openBoard();
    fake.touch('결제 연동');
    const boardLoads = api.callsTo('GET', '/projects/:projectId/board').length;

    dragCard('결제 연동', '진행 중', '완료');

    expect(await screen.findByRole('alert')).toHaveTextContent('다른 사용자가 먼저 변경했습니다.');
    expect(card('진행 중', '결제 연동')).toBeInTheDocument();
    await waitFor(() => expect(api.callsTo('GET', '/projects/:projectId/board').length).toBeGreaterThan(boardLoads));
  });

  it('puts a dropped card back on 403 and says why', async () => {
    await openBoard({ denyWrites: true });

    dragCard('결제 연동', '진행 중', '완료');

    expect(await screen.findByRole('alert')).toHaveTextContent('이 작업을 할 권한이 없습니다.');
    expect(card('진행 중', '결제 연동')).toBeInTheDocument();
  });

  it('cancels with Esc: nothing is sent and the card stays (D-067)', async () => {
    const { api } = await openBoard();

    const item = dragCard('로그인 화면 설계', '할 일', '진행 중', { release: false });
    fireEvent.keyDown(window, { key: 'Escape' });
    fireEvent.pointerUp(item, { ...MOUSE, clientX: 40, clientY: 14 });

    await expectNoMove(api);
    expect(card('할 일', '로그인 화면 설계')).toBeInTheDocument();
  });

  it('treats a press without movement as a click, and a drop on its own column as nothing', async () => {
    const { api } = await openBoard();
    const item = card('할 일', '로그인 화면 설계');
    pointAt(column('진행 중'));

    fireEvent.pointerDown(within(item).getByText(/^담당자:/), { ...MOUSE, clientX: 10, clientY: 10 });
    fireEvent.pointerMove(item, { ...MOUSE, clientX: 12, clientY: 11 });
    fireEvent.pointerUp(item, { ...MOUSE, clientX: 12, clientY: 11 });
    dragCard('로그인 화면 설계', '할 일', '할 일');

    await expectNoMove(api);
  });

  it('does not start a drag from the card link or its menu button: they keep their clicks and keys', async () => {
    const { api } = await openBoard();
    const item = card('할 일', '로그인 화면 설계');
    pointAt(column('진행 중'));

    for (const control of [
      within(item).getByRole('link', { name: '로그인 화면 설계' }),
      within(item).getByRole('button', { name: "'로그인 화면 설계' 상태 변경" }),
    ]) {
      fireEvent.pointerDown(control, { ...MOUSE, clientX: 10, clientY: 10 });
      fireEvent.pointerMove(item, { ...MOUSE, clientX: 60, clientY: 10 });
      fireEvent.pointerUp(item, { ...MOUSE, clientX: 60, clientY: 10 });
    }

    await expectNoMove(api);
    expect(card('할 일', '로그인 화면 설계')).toBeInTheDocument();
  });

  it('gives a VIEWER nothing to drag (SCR-10)', async () => {
    const { api } = await openBoard({ shown: project({ myRole: 'VIEWER' }) });

    dragCard('로그인 화면 설계', '할 일', '진행 중');

    await expectNoMove(api);
    expect(card('할 일', '로그인 화면 설계')).toBeInTheDocument();
  });

  it('leaves touch to the page (scrolling) and to the menu', async () => {
    const { api } = await openBoard();
    const item = card('할 일', '로그인 화면 설계');
    pointAt(column('진행 중'));
    const touch = { pointerId: 2, pointerType: 'touch', button: 0 } as const;

    fireEvent.pointerDown(within(item).getByText(/^담당자:/), { ...touch, clientX: 10, clientY: 10 });
    fireEvent.pointerMove(item, { ...touch, clientX: 60, clientY: 10 });
    fireEvent.pointerUp(item, { ...touch, clientX: 60, clientY: 10 });

    await expectNoMove(api);
  });
});

describe('kanban board in English', () => {
  beforeEach(async () => {
    await changeLanguage('en');
  });

  it('names columns with nameEn and announces "Moved to \'In Progress\'" (AC-067)', async () => {
    const { user } = await openBoard({ account: { ...USER, locale: 'en' } });

    const columns = within(screen.getByRole('region', { name: 'Board columns' })).getAllByRole('region');
    expect(columns.map((region) => within(region).getByRole('heading', { level: 2 }).textContent)).toEqual([
      'To Do',
      'In Progress',
      'Done',
      'Cancelled',
    ]);
    expect(columns[0]).toHaveTextContent('1 task');
    expect(columns[3]).toHaveTextContent('No cards');

    await user.click(screen.getByRole('button', { name: "Change status of '로그인 화면 설계'" }));
    await user.click(await screen.findByRole('menuitemradio', { name: 'In Progress' }));

    await waitFor(() => expect(liveRegion()).toHaveTextContent("Moved to 'In Progress'"));
  });
});
