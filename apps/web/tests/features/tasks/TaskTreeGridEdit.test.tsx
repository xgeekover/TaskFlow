import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import type { components } from '@/api/generated/schema';
import { TREE_ROW_HEIGHT } from '@/features/tasks/TaskTreeGrid';
import { changeLanguage } from '@/i18n/i18n';
import { formatDate } from '@/lib/format';

import { type FakeApi, installFakeApi, problem } from '../../support/fake-api';
import { installTasks } from '../../support/fake-tasks';
import {
  meAsProjectMember,
  PERSONAL_WORKSPACE,
  project,
  PROJECT_ID,
  projectMember,
  taskListItem,
  teamWorkspace,
  transitionConfig,
  USER,
  VIEWER_MEMBER,
  workflowStatuses,
} from '../../support/fixtures';
import { renderRoute } from '../../test-utils';

type Project = components['schemas']['Project'];
type TaskListItem = components['schemas']['TaskListItem'];
type CurrentUser = components['schemas']['CurrentUser'];

const LIST = `/projects/${PROJECT_ID}/list`;
const MOUSE = { pointerId: 1, pointerType: 'mouse', button: 0 } as const;
const id = (n: number) => `0192f5d0-0000-7000-8000-${String(n).padStart(12, '0')}`;
const [LAUNCH, DESIGN, SCREENS, COPY, BUILD, DOCS] = [1, 2, 3, 4, 5, 6].map((n) => id(900 + n)) as [
  string,
  string,
  string,
  string,
  string,
  string,
];

/**
 * 1 출시 준비
 *   1.1 디자인
 *     1.1.1 화면 설계
 *     1.1.2 문구 다듬기
 *   1.2 빌드
 * 2 문서          (dated leaf: 2026-10-01 ~ 2026-10-10)
 */
function treeTasks(): TaskListItem[] {
  return [
    taskListItem({ id: LAUNCH, title: '출시 준비' }),
    taskListItem({ id: DESIGN, title: '디자인', parentTaskId: LAUNCH }),
    taskListItem({ id: SCREENS, title: '화면 설계', parentTaskId: DESIGN }),
    taskListItem({ id: COPY, title: '문구 다듬기', parentTaskId: DESIGN }),
    taskListItem({ id: BUILD, title: '빌드', parentTaskId: LAUNCH }),
    taskListItem({ id: DOCS, title: '문서', startDate: '2026-10-01', dueDate: '2026-10-10' }),
  ];
}

/**
 * For a filtered tree (`q=알파` — the 베타 tasks are hidden):
 * 1 알파 묶음
 *   1.1 알파 하나
 *   1.2 베타 숨김
 *   1.3 알파 둘
 * 2 알파 잎묶음
 *   2.1 베타 하위
 * 3 알파 단독
 */
const [GROUP, ONE, HIDDEN, TWO, LEAFY, HIDDEN_CHILD, ALONE] = [1, 2, 3, 4, 5, 6, 7].map((n) => id(1100 + n)) as [
  string,
  string,
  string,
  string,
  string,
  string,
  string,
];

function alphaTasks(): TaskListItem[] {
  return [
    taskListItem({ id: GROUP, title: '알파 묶음' }),
    taskListItem({ id: ONE, title: '알파 하나', parentTaskId: GROUP }),
    taskListItem({ id: HIDDEN, title: '베타 숨김', parentTaskId: GROUP }),
    taskListItem({ id: TWO, title: '알파 둘', parentTaskId: GROUP }),
    taskListItem({ id: LEAFY, title: '알파 잎묶음' }),
    taskListItem({ id: HIDDEN_CHILD, title: '베타 하위', parentTaskId: LEAFY }),
    taskListItem({ id: ALONE, title: '알파 단독' }),
  ];
}

/**
 * {@link treeTasks} with a third top-level task, for a cap of 6 nodes: 2 문서 is the last top-level task shown, 3 부록
 * is past the cap (WBS-14 review R3).
 */
const APPENDIX = id(990);
const cutTasks = () => [...treeTasks(), taskListItem({ id: APPENDIX, title: '부록' })];

const FILTERED_LIST = `${LIST}?q=${encodeURIComponent('알파')}`;
const HIDDEN_REASON = (title: string) =>
  `필터로 가려진 형제 업무가 있어 '${title}' 업무를 옮길 수 없습니다 — 필터를 풀고 옮기세요.`;

interface Setup {
  /** The list's address (filters in its query). */
  location?: string;
  shown?: Project;
  tasks?: TaskListItem[];
  account?: CurrentUser;
  prepare?: (api: FakeApi) => void;
  /** The tree's response limit (2,000 in the contract); small to cut a sibling group (`truncated`). */
  treeLimit?: number;
}

async function openTree({
  location = LIST,
  shown = project(),
  tasks = treeTasks(),
  account = USER,
  prepare,
  treeLimit,
}: Setup = {}) {
  const api = installFakeApi({ user: account, workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
  api.on('GET', '/projects/:projectId', () => Response.json(shown));
  api.on('GET', '/projects/:projectId/members', () =>
    Response.json({ items: [meAsProjectMember(), projectMember(), VIEWER_MEMBER] }),
  );
  api.on('GET', '/projects/:projectId/workflow-statuses', () => Response.json({ items: workflowStatuses() }));
  api.on('GET', '/projects/:projectId/custom-fields', () => Response.json({ items: [] }));
  api.on('GET', '/projects/:projectId/workflow-transitions', () => Response.json(transitionConfig()));
  const fake = installTasks(api, { tasks, treeLimit });
  prepare?.(api);
  const view = renderRoute(location);
  const grid = await screen.findByRole('treegrid', { name: account.locale === 'en' ? 'Task tree' : '업무 트리' });
  return { api, fake, grid, ...view, user: userEvent.setup() };
}

function dataRows(grid: HTMLElement): HTMLElement[] {
  return within(grid)
    .getAllByRole('row')
    .filter((row) => row.hasAttribute('data-task-id'));
}

function rowOf(grid: HTMLElement, title: string): HTMLElement {
  const row = dataRows(grid).find((candidate) => within(candidate).queryByRole('link', { name: title }));
  if (!row) {
    throw new Error(`No row ${title}`);
  }
  return row;
}

/** Each rendered row as `code:title@level`. */
const outline = (grid: HTMLElement) =>
  dataRows(grid).map(
    (row) =>
      `${within(row).getAllByRole('gridcell')[0]?.textContent ?? ''}:${within(row).getAllByRole('link')[0]?.textContent ?? ''}@${row.getAttribute('aria-level') ?? ''}`,
  );

async function focusRow(user: ReturnType<typeof userEvent.setup>, row: HTMLElement) {
  const cell = within(row).getAllByRole('gridcell')[2];
  await user.click(cell ?? row);
  expect(row).toHaveFocus();
}

/** The start date's cell among the gridcells (the title is the row header, not a gridcell). */
const START_CELL = 4;

const liveRegion = () => document.querySelector<HTMLElement>('.tf-tree-moves');

const moveBodies = (api: FakeApi) =>
  api.callsTo('POST', '/tasks/:taskId/move').map((call) => [call.path, call.body] as const);

function scrollerOf(grid: HTMLElement): HTMLElement {
  const scroller = grid.closest<HTMLElement>('.tf-tree-scroller');
  if (!scroller) {
    throw new Error('No tree scroller');
  }
  return scroller;
}

function scrollTo(scroller: HTMLElement, top: number) {
  Object.defineProperty(scroller, 'scrollTop', { configurable: true, writable: true, value: top });
  fireEvent.scroll(scroller);
}

const renderedIndexes = (grid: HTMLElement) =>
  dataRows(grid).map((row) => Number(row.getAttribute('aria-rowindex')) - 2);

describe('task treegrid editing (D-132, WBS-10, AC-390(b))', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  afterEach(() => {
    Reflect.deleteProperty(document, 'elementsFromPoint');
  });

  it('indents with Alt+Shift+→ as the last child of the previous sibling: shown at once, announced, focus kept', async () => {
    const { api, fake, grid, user } = await openTree();
    await focusRow(user, rowOf(grid, '빌드'));
    const release = fake.hold();

    await user.keyboard('{Alt>}{Shift>}{ArrowRight}{/Shift}{/Alt}');

    // Before the answer: already under 디자인, after its last child.
    await waitFor(() =>
      expect(outline(grid)).toEqual([
        '1:출시 준비@1',
        '1.1:디자인@2',
        '1.1.1:화면 설계@3',
        '1.1.2:문구 다듬기@3',
        '1.1.3:빌드@3',
        '2:문서@1',
      ]),
    );
    expect(rowOf(grid, '빌드')).toHaveFocus();
    expect(moveBodies(api)).toEqual([[`/tasks/${BUILD}/move`, { version: 3, parentTaskId: DESIGN, afterTaskId: COPY }]]);
    release();

    await waitFor(() => expect(liveRegion()).toHaveTextContent("'빌드' 업무를 '디자인' 아래 1.1.3 자리로 옮겼습니다."));
    expect(rowOf(grid, '빌드')).toHaveFocus();
    expect(rowOf(grid, '빌드').tabIndex).toBe(0);
    expect(fake.byTitle('빌드').parentTaskId).toBe(DESIGN);
  });

  it('outdents with Alt+Shift+← right after the old parent', async () => {
    const { api, grid, user } = await openTree();
    await focusRow(user, rowOf(grid, '화면 설계'));

    await user.keyboard('{Alt>}{Shift>}{ArrowLeft}{/Shift}{/Alt}');

    await waitFor(() => expect(liveRegion()).toHaveTextContent("'화면 설계' 업무를 '출시 준비' 아래 1.2 자리로 옮겼습니다."));
    expect(moveBodies(api)).toEqual([
      [`/tasks/${SCREENS}/move`, { version: 3, parentTaskId: LAUNCH, afterTaskId: DESIGN }],
    ]);
    expect(outline(grid)).toEqual([
      '1:출시 준비@1',
      '1.1:디자인@2',
      '1.1.1:문구 다듬기@3',
      '1.2:화면 설계@2',
      '1.3:빌드@2',
      '2:문서@1',
    ]);
    expect(rowOf(grid, '화면 설계')).toHaveFocus();
  });

  it('moves up and down among the siblings with Alt+Shift+↑/↓ (the neighbour\'s afterTaskId)', async () => {
    const { api, grid, user } = await openTree();
    await focusRow(user, rowOf(grid, '빌드'));

    await user.keyboard('{Alt>}{Shift>}{ArrowUp}{/Shift}{/Alt}');
    await waitFor(() => expect(liveRegion()).toHaveTextContent("'빌드' 업무를 '출시 준비' 아래 1.1 자리로 옮겼습니다."));
    expect(outline(grid).slice(0, 3)).toEqual(['1:출시 준비@1', '1.1:빌드@2', '1.2:디자인@2']);

    await user.keyboard('{Alt>}{Shift>}{ArrowDown}{/Shift}{/Alt}');
    await waitFor(() => expect(liveRegion()).toHaveTextContent("'빌드' 업무를 '출시 준비' 아래 1.2 자리로 옮겼습니다."));
    expect(moveBodies(api)).toEqual([
      [`/tasks/${BUILD}/move`, { version: 3, parentTaskId: LAUNCH, afterTaskId: null }],
      // The second move carries the version the first one left (the tree was reloaded in between).
      [`/tasks/${BUILD}/move`, { version: 4, parentTaskId: LAUNCH, afterTaskId: DESIGN }],
    ]);
    expect(rowOf(grid, '빌드')).toHaveFocus();
  });

  it('blocks the first sibling\'s indent and a top-level outdent, and says why without asking the server', async () => {
    const { api, grid, user } = await openTree();
    await focusRow(user, rowOf(grid, '출시 준비'));

    await user.keyboard('{Alt>}{Shift>}{ArrowRight}{/Shift}{/Alt}');
    expect(liveRegion()).toHaveTextContent("'출시 준비' 업무 앞에 형제 업무가 없어 들여 쓸 수 없습니다.");
    await user.keyboard('{Alt>}{Shift>}{ArrowLeft}{/Shift}{/Alt}');
    expect(liveRegion()).toHaveTextContent("'출시 준비' 업무는 이미 맨 위 단계라 내어 쓸 수 없습니다.");
    await user.keyboard('{Alt>}{Shift>}{ArrowUp}{/Shift}{/Alt}');
    expect(liveRegion()).toHaveTextContent("'출시 준비' 업무는 이미 형제 가운데 맨 앞입니다.");
    await focusRow(user, rowOf(grid, '화면 설계'));
    await user.keyboard('{Alt>}{Shift>}{ArrowRight}{/Shift}{/Alt}');
    expect(liveRegion()).toHaveTextContent("'화면 설계' 업무 앞에 형제 업무가 없어 들여 쓸 수 없습니다.");

    expect(moveBodies(api)).toEqual([]);
    expect(rowOf(grid, '화면 설계')).toHaveFocus();
  });

  it('blocks an indent past level 5 (D-128) — by key and in the row menu', async () => {
    const chain = [0, 1, 2, 3].map((depth) =>
      taskListItem({ id: id(960 + depth), title: `단계 ${depth + 1}`, parentTaskId: depth === 0 ? null : id(959 + depth) }),
    );
    const leaves = [
      taskListItem({ id: id(970), title: '잎 가', parentTaskId: id(963) }),
      taskListItem({ id: id(971), title: '잎 나', parentTaskId: id(963) }),
    ];
    const { api, grid, user } = await openTree({ tasks: [...chain, ...leaves] });
    await focusRow(user, rowOf(grid, '잎 나'));
    expect(rowOf(grid, '잎 나')).toHaveAttribute('aria-level', '5');

    await user.keyboard('{Alt>}{Shift>}{ArrowRight}{/Shift}{/Alt}');
    expect(liveRegion()).toHaveTextContent("업무는 5단계까지라 '잎 나' 업무를 들여 쓸 수 없습니다.");
    await user.keyboard('{Shift>}{F10}{/Shift}');
    const menu = await screen.findByRole('menu');
    const indent = within(menu).getByRole('menuitem', { name: /들여쓰기/ });
    expect(indent).toHaveAttribute('aria-disabled', 'true');
    expect(indent).toHaveAccessibleDescription("업무는 5단계까지라 '잎 나' 업무를 들여 쓸 수 없습니다.");
    expect(within(menu).getByRole('menuitem', { name: /내어쓰기/ })).not.toHaveAttribute('aria-disabled');
    expect(within(menu).getByRole('menuitem', { name: /위로 옮기기/ })).toBeEnabled();
    expect(moveBodies(api)).toEqual([]);
  });

  it('moves from the row menu too: its items say the keys, the blocked ones are marked with why, the focus returns to the row', async () => {
    const { api, grid, user } = await openTree();
    await focusRow(user, rowOf(grid, '빌드'));

    await user.keyboard('{Shift>}{F10}{/Shift}');
    const menu = await screen.findByRole('menu');
    expect(within(menu).getAllByRole('menuitem').map((item) => item.textContent)).toEqual([
      '하위 업무 추가',
      '들여쓰기Alt+Shift+→',
      '내어쓰기Alt+Shift+←',
      '위로 옮기기Alt+Shift+↑',
      '아래로 옮기기Alt+Shift+↓',
    ]);
    // 빌드 is the last of 출시 준비's children.
    const down = within(menu).getByRole('menuitem', { name: /아래로 옮기기/ });
    expect(down).toHaveAttribute('aria-disabled', 'true');
    expect(down).toHaveAccessibleDescription("'빌드' 업무는 이미 형제 가운데 맨 뒤입니다.");
    expect(within(menu).getByRole('menuitem', { name: /들여쓰기/ })).not.toHaveAttribute('aria-disabled');

    await user.click(within(menu).getByRole('menuitem', { name: /들여쓰기/ }));

    await waitFor(() => expect(liveRegion()).toHaveTextContent("'빌드' 업무를 '디자인' 아래 1.1.3 자리로 옮겼습니다."));
    expect(moveBodies(api)).toEqual([[`/tasks/${BUILD}/move`, { version: 3, parentTaskId: DESIGN, afterTaskId: COPY }]]);
    await waitFor(() => expect(rowOf(grid, '빌드')).toHaveFocus());
  });

  it('rolls a refused move back (409) with the server\'s reason, and the focus stays on the row', async () => {
    const { fake, grid, user } = await openTree();
    // Someone else saved 빌드 meanwhile: the version on screen is stale.
    fake.touch('빌드');
    await focusRow(user, rowOf(grid, '빌드'));

    await user.keyboard('{Alt>}{Shift>}{ArrowUp}{/Shift}{/Alt}');

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent("'빌드' 업무를 옮기지 못했습니다");
    expect(alert).toHaveTextContent('다른 사용자가 먼저 변경했습니다. 최신 트리를 다시 불러왔으니 확인한 뒤 다시 옮기세요.');
    expect(alert).toHaveTextContent('업무를 원래 자리로 되돌리고 트리를 다시 불러왔습니다.');
    await waitFor(() =>
      expect(outline(grid)).toEqual([
        '1:출시 준비@1',
        '1.1:디자인@2',
        '1.1.1:화면 설계@3',
        '1.1.2:문구 다듬기@3',
        '1.2:빌드@2',
        '2:문서@1',
      ]),
    );
    expect(rowOf(grid, '빌드')).toHaveFocus();
    expect(liveRegion()).not.toHaveTextContent('옮겼습니다');

    // The reloaded tree has the new version: the next move goes through, and the alert goes.
    await user.keyboard('{Alt>}{Shift>}{ArrowUp}{/Shift}{/Alt}');
    await waitFor(() => expect(liveRegion()).toHaveTextContent("'빌드' 업무를 '출시 준비' 아래 1.1 자리로 옮겼습니다."));
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('puts a refused move back into the tree it was asked on, even when the filters changed meanwhile (review R3)', async () => {
    const { api, fake, grid, queryClient, router, user } = await openTree();
    const trees = () => queryClient.getQueryCache().findAll({ queryKey: ['tasks', 'tree'] });
    const [asked] = trees();
    fake.touch('빌드');
    await focusRow(user, rowOf(grid, '빌드'));
    const release = fake.hold();
    await user.keyboard('{Alt>}{Shift>}{ArrowUp}{/Shift}{/Alt}');
    await waitFor(() => expect(outline(grid).slice(0, 2)).toEqual(['1:출시 준비@1', '1.1:빌드@2']));

    // Other filters before the answer: another tree (its own cache entry) comes on screen.
    await act(() => router.navigate(`${LIST}?q=${encodeURIComponent('문서')}`));
    await waitFor(() => expect(outline(grid)).toEqual(['2:문서@1']));
    release();

    await screen.findByRole('alert');
    // The tree the move was asked on has its rows back; the one on screen kept its own.
    const titles = (key: readonly unknown[]) =>
      queryClient.getQueryData<components['schemas']['TaskTree']>(key)?.nodes.map((each) => each.title);
    expect(asked).toBeDefined();
    expect(titles(asked?.queryKey ?? [])).toEqual(['출시 준비', '디자인', '화면 설계', '문구 다듬기', '빌드', '문서']);
    await waitFor(() => expect(outline(grid)).toEqual(['2:문서@1']));
    expect(api.callsTo('POST', '/tasks/:taskId/move')).toHaveLength(1);
  });

  it('rolls a 422 back with its reason (the tree changed on the server meanwhile)', async () => {
    const { grid, user } = await openTree({
      prepare: (api) => api.on('POST', '/tasks/:taskId/move', () => problem(422, 'INVALID_PARENT_TASK')),
    });
    await focusRow(user, rowOf(grid, '문서'));

    await user.keyboard('{Alt>}{Shift>}{ArrowRight}{/Shift}{/Alt}');

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent(
      '그 자리로 옮길 수 없습니다. 자기 하위 업무 아래이거나, 업무가 5단계보다 깊어지거나, 그사이 트리가 바뀌었습니다.',
    );
    await waitFor(() => expect(rowOf(grid, '문서')).toHaveAttribute('aria-level', '1'));
    expect(within(rowOf(grid, '문서')).getAllByRole('gridcell')[0]).toHaveTextContent('2');
    expect(rowOf(grid, '문서')).toHaveFocus();
  });

  it('announces that a dated leaf became a summary and lost its dates to an undated child (D-129)', async () => {
    const tasks = [
      ...treeTasks(),
      taskListItem({ id: id(980), title: '회의록' }),
    ];
    const { grid, user } = await openTree({ tasks });
    expect(within(rowOf(grid, '문서')).getAllByRole('gridcell')[START_CELL]).toHaveTextContent(formatDate('2026-10-01', 'ko'));
    await focusRow(user, rowOf(grid, '회의록'));

    await user.keyboard('{Alt>}{Shift>}{ArrowRight}{/Shift}{/Alt}');

    await waitFor(() =>
      expect(liveRegion()).toHaveTextContent(
        "'회의록' 업무를 '문서' 아래 2.1 자리로 옮겼습니다. '문서' 업무가 요약 업무가 되어 날짜가 비었습니다(하위 업무에 날짜가 없습니다).",
      ),
    );
    expect(within(rowOf(grid, '문서')).getAllByRole('gridcell')[START_CELL]).not.toHaveTextContent(formatDate('2026-10-01', 'ko'));
    expect(rowOf(grid, '문서')).toHaveAttribute('aria-expanded', 'true');
    expect(rowOf(grid, '회의록')).toHaveFocus();
  });

  it('announces the children\'s range a dated leaf takes when a dated task goes under it', async () => {
    const tasks = [
      ...treeTasks(),
      taskListItem({ id: id(981), title: '배포', startDate: '2026-11-03', dueDate: '2026-11-07' }),
    ];
    const { grid, user } = await openTree({ tasks });
    await focusRow(user, rowOf(grid, '배포'));

    await user.keyboard('{Alt>}{Shift>}{ArrowRight}{/Shift}{/Alt}');

    const range = `${formatDate('2026-11-03', 'ko')} ~ ${formatDate('2026-11-07', 'ko')}`;
    await waitFor(() =>
      expect(liveRegion()).toHaveTextContent(`'문서' 업무가 요약 업무가 되어 날짜가 하위 업무의 범위(${range})로 바뀌었습니다.`),
    );
    expect(within(rowOf(grid, '문서')).getAllByRole('gridcell')[START_CELL]).toHaveTextContent(formatDate('2026-11-03', 'ko'));
  });

  it('keeps a blocked row-menu item in the arrow-key order and says why when it is chosen (review R5)', async () => {
    const { api, grid, user } = await openTree();
    await focusRow(user, rowOf(grid, '빌드'));
    await user.keyboard('{Shift>}{F10}{/Shift}');
    const menu = await screen.findByRole('menu');
    // The menu opens on its first item — no focus placeholder first (WBS-13 F-a); Mantine's arrows skip disabled
    // items (`:disabled`, `data-disabled`), not `aria-disabled` ones.
    await waitFor(() => expect(within(menu).getByRole('menuitem', { name: '하위 업무 추가' })).toHaveFocus());

    // 하위 업무 추가 → 들여쓰기 → 내어쓰기 → 위로 옮기기 → 아래로 옮기기 (blocked: 빌드 is the last sibling).
    await user.keyboard('{ArrowDown}{ArrowDown}{ArrowDown}{ArrowDown}');
    const down = within(menu).getByRole('menuitem', { name: /아래로 옮기기/ });
    expect(down).toHaveFocus();
    expect(down).toHaveAccessibleDescription("'빌드' 업무는 이미 형제 가운데 맨 뒤입니다.");
    await user.keyboard('{Enter}');

    expect(liveRegion()).toHaveTextContent("'빌드' 업무는 이미 형제 가운데 맨 뒤입니다.");
    expect(moveBodies(api)).toEqual([]);
    await waitFor(() => expect(rowOf(grid, '빌드')).toHaveFocus());
  });

  it('sends one move for two Alt+Shift keys pressed at once — the second waits (review R2)', async () => {
    const { api, grid, user } = await openTree();
    await focusRow(user, rowOf(grid, '빌드'));
    const row = rowOf(grid, '빌드');

    // Both keys before React has seen the first move start.
    fireEvent.keyDown(row, { key: 'ArrowUp', altKey: true, shiftKey: true });
    fireEvent.keyDown(row, { key: 'ArrowUp', altKey: true, shiftKey: true });

    await waitFor(() => expect(liveRegion()).toHaveTextContent("'빌드' 업무를 '출시 준비' 아래 1.1 자리로 옮겼습니다."));
    expect(moveBodies(api)).toEqual([[`/tasks/${BUILD}/move`, { version: 3, parentTaskId: LAUNCH, afterTaskId: null }]]);
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('sends the version a leaf got when it became a summary (D-129 — the fake bumps it like the server, review R7)', async () => {
    const tasks = [...treeTasks(), taskListItem({ id: id(980), title: '회의록' })];
    const { api, fake, grid, user } = await openTree({ tasks });
    await focusRow(user, rowOf(grid, '회의록'));
    await user.keyboard('{Alt>}{Shift>}{ArrowRight}{/Shift}{/Alt}');
    await waitFor(() => expect(liveRegion()).toHaveTextContent("'회의록' 업무를 '문서' 아래 2.1 자리로 옮겼습니다."));
    // 문서 lost its dates to its new child: a change of its own.
    expect(fake.byTitle('문서').version).toBe(4);

    await focusRow(user, rowOf(grid, '문서'));
    await user.keyboard('{Alt>}{Shift>}{ArrowUp}{/Shift}{/Alt}');

    await waitFor(() => expect(liveRegion()).toHaveTextContent("'문서' 업무를 맨 위 단계 1 자리로 옮겼습니다."));
    expect(moveBodies(api)[1]).toEqual([`/tasks/${DOCS}/move`, { version: 4, parentTaskId: null, afterTaskId: null }]);
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('gives a VIEWER no editing: no row menu, no Alt+Shift moves, no drag', async () => {
    const { api, grid, user } = await openTree({ shown: project({ myRole: 'VIEWER' }) });
    await focusRow(user, rowOf(grid, '빌드'));

    await user.keyboard('{Alt>}{Shift>}{ArrowUp}{/Shift}{/Alt}');
    await user.keyboard('{Shift>}{F10}{/Shift}');

    expect(screen.queryByRole('menu')).not.toBeInTheDocument();
    expect(within(grid).queryAllByRole('button', { name: /행 메뉴/ })).toHaveLength(0);
    expect(dataRows(grid).some((row) => row.hasAttribute('data-drop-task-id'))).toBe(false);
    expect(grid).toHaveAccessibleDescription(expect.not.stringContaining('Alt+Shift'));
    const row = rowOf(grid, '빌드');
    fireEvent.pointerDown(within(row).getAllByRole('gridcell')[2] as HTMLElement, { ...MOUSE, clientX: 10, clientY: 10 });
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 10, clientY: 60 });
    fireEvent.pointerUp(row, { ...MOUSE, clientX: 10, clientY: 60 });
    expect(document.querySelector('.tf-tree-ghost')).toBeNull();
    expect(moveBodies(api)).toEqual([]);
    expect(liveRegion()).toHaveTextContent('');
  });

  it('names the keys in the instructions of a writer\'s grid', async () => {
    const { grid } = await openTree();
    expect(grid).toHaveAccessibleDescription(/Alt\+Shift\+오른쪽·왼쪽 화살표는 들여쓰기·내어쓰기/);
  });
});

describe('task treegrid: a filtered tree moves only within fully shown sibling groups (review R1)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('blocks an indent under a parent whose children are all hidden, or only some shown, and says why', async () => {
    const { api, grid, user } = await openTree({ location: FILTERED_LIST, tasks: alphaTasks() });
    expect(outline(grid)).toEqual(['1:알파 묶음@1', '1.1:알파 하나@2', '1.3:알파 둘@2', '2:알파 잎묶음@1', '3:알파 단독@1']);

    // 알파 잎묶음's only child is hidden: 알파 단독 would land first, above it.
    await focusRow(user, rowOf(grid, '알파 단독'));
    await user.keyboard('{Alt>}{Shift>}{ArrowRight}{/Shift}{/Alt}');
    expect(liveRegion()).toHaveTextContent(HIDDEN_REASON('알파 단독'));

    // 알파 묶음 shows two of its three children: 알파 잎묶음 would land before the hidden one's later siblings.
    await focusRow(user, rowOf(grid, '알파 잎묶음'));
    await user.keyboard('{Alt>}{Shift>}{ArrowRight}{/Shift}{/Alt}');
    expect(liveRegion()).toHaveTextContent(HIDDEN_REASON('알파 잎묶음'));

    expect(moveBodies(api)).toEqual([]);
    expect(rowOf(grid, '알파 잎묶음')).toHaveFocus();
  });

  it('blocks up and down when siblings are hidden, and every move in the top level of a filtered tree', async () => {
    const { api, grid, user } = await openTree({ location: FILTERED_LIST, tasks: alphaTasks() });
    await focusRow(user, rowOf(grid, '알파 둘'));
    await user.keyboard('{Alt>}{Shift>}{ArrowUp}{/Shift}{/Alt}');
    expect(liveRegion()).toHaveTextContent(HIDDEN_REASON('알파 둘'));
    await focusRow(user, rowOf(grid, '알파 하나'));
    await user.keyboard('{Alt>}{Shift>}{ArrowDown}{/Shift}{/Alt}');
    expect(liveRegion()).toHaveTextContent(HIDDEN_REASON('알파 하나'));
    // Outdent: into the top level, which a filtered tree may not show in full.
    await user.keyboard('{Alt>}{Shift>}{ArrowLeft}{/Shift}{/Alt}');
    expect(liveRegion()).toHaveTextContent(HIDDEN_REASON('알파 하나'));
    await focusRow(user, rowOf(grid, '알파 단독'));
    await user.keyboard('{Alt>}{Shift>}{ArrowUp}{/Shift}{/Alt}');
    expect(liveRegion()).toHaveTextContent(HIDDEN_REASON('알파 단독'));

    expect(moveBodies(api)).toEqual([]);
  });

  it('still moves into a group it shows in full (a task with no children at all)', async () => {
    const { api, grid, user } = await openTree({ location: FILTERED_LIST, tasks: alphaTasks() });
    await focusRow(user, rowOf(grid, '알파 둘'));

    await user.keyboard('{Alt>}{Shift>}{ArrowRight}{/Shift}{/Alt}');

    await waitFor(() => expect(liveRegion()).toHaveTextContent("'알파 둘' 업무를 '알파 하나' 아래 1.1.1 자리로 옮겼습니다."));
    expect(moveBodies(api)).toEqual([[`/tasks/${TWO}/move`, { version: 3, parentTaskId: ONE, afterTaskId: null }]]);
  });

  it('marks the blocked row-menu items with the reason', async () => {
    const { api, grid, user } = await openTree({ location: FILTERED_LIST, tasks: alphaTasks() });
    await focusRow(user, rowOf(grid, '알파 둘'));
    await user.keyboard('{Shift>}{F10}{/Shift}');
    const menu = await screen.findByRole('menu');

    expect(within(menu).getByRole('menuitem', { name: /들여쓰기/ })).not.toHaveAttribute('aria-disabled');
    for (const name of [/내어쓰기/, /위로 옮기기/, /아래로 옮기기/]) {
      const item = within(menu).getByRole('menuitem', { name });
      expect(item).toHaveAttribute('aria-disabled', 'true');
      expect(item).toHaveAccessibleDescription(HIDDEN_REASON('알파 둘'));
    }
    await user.click(within(menu).getByRole('menuitem', { name: /위로 옮기기/ }));
    expect(liveRegion()).toHaveTextContent(HIDDEN_REASON('알파 둘'));
    expect(moveBodies(api)).toEqual([]);
  });

  it('moves as before in the same tree without filters', async () => {
    const { api, grid, user } = await openTree({ tasks: alphaTasks() });
    await focusRow(user, rowOf(grid, '알파 단독'));
    await user.keyboard('{Alt>}{Shift>}{ArrowRight}{/Shift}{/Alt}');
    await waitFor(() => expect(liveRegion()).toHaveTextContent("'알파 단독' 업무를 '알파 잎묶음' 아래 2.2 자리로 옮겼습니다."));

    await focusRow(user, rowOf(grid, '알파 둘'));
    await user.keyboard('{Alt>}{Shift>}{ArrowUp}{/Shift}{/Alt}');
    await waitFor(() => expect(liveRegion()).toHaveTextContent("'알파 둘' 업무를 '알파 묶음' 아래 1.2 자리로 옮겼습니다."));

    expect(moveBodies(api)).toEqual([
      [`/tasks/${ALONE}/move`, { version: 3, parentTaskId: LEAFY, afterTaskId: HIDDEN_CHILD }],
      [`/tasks/${TWO}/move`, { version: 3, parentTaskId: GROUP, afterTaskId: ONE }],
    ]);
  });
});

describe('task treegrid: a tree without filters cut by its 2,000-node cap (WBS-10 review c2)', () => {
  it.each([
    [
      'ko' as const,
      USER,
      "트리가 커서 앞부분 2,000개만 보여 형제 업무가 다 보이지 않으므로 '알파 하나' 업무를 옮길 수 없습니다 — 최상위 업무로 범위를 좁혀 옮기세요.",
    ],
    [
      'en' as const,
      { ...USER, locale: 'en' as const },
      "The tree is large and shows only its first 2,000 tasks, so some sibling tasks are not shown and '알파 하나' cannot be moved there — narrow the tree to a top-level task to move it.",
    ],
  ])('says the cap, not the filters, when the siblings a move needs are past it (%s)', async (language, account, reason) => {
    await changeLanguage(language);
    // The cap here is 2 nodes: 알파 묶음 and 알파 하나 — its two later siblings are cut off.
    const { api, grid, user } = await openTree({ tasks: alphaTasks(), treeLimit: 2, account });
    expect(dataRows(grid)).toHaveLength(2);

    await focusRow(user, rowOf(grid, '알파 하나'));
    await user.keyboard('{Alt>}{Shift>}{ArrowDown}{/Shift}{/Alt}');
    expect(liveRegion()).toHaveTextContent(reason);
    // Not the filters' wording: there are none to clear.
    expect(liveRegion()?.textContent).not.toMatch(/필터|filters/);
    expect(moveBodies(api)).toEqual([]);
    await changeLanguage('ko');
  });
});

describe('task treegrid: the top level of a tree cut at its 2,000-node cap (WBS-13 review R2, WBS-14 review R3)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  /** The top level's own reason: no advice to narrow the tree (a narrowed tree is filtered — moves there are hidden). */
  const TOP_REASON =
    '목록이 2,000개에서 잘려 뒤쪽 최상위 업무가 보이지 않아, 최상위 업무를 늘리거나 마지막으로 보이는 최상위 업무 뒤로 넘기는 이동은 할 수 없습니다.';

  it('1. reorders top-level tasks among the ones shown — right after the last one too — but the last one does not go down', async () => {
    // The cap here is 6 nodes: 3 부록 is cut off, 2 문서 is the last top-level task shown.
    const { api, grid, user } = await openTree({ tasks: cutTasks(), treeLimit: 6 });
    const topLevel = () => outline(grid).filter((line) => line.endsWith('@1'));
    expect(topLevel()).toEqual(['1:출시 준비@1', '2:문서@1']);

    // ↓ lands right after 문서, the last one shown: their order and number stay, 부록 keeps its code.
    await focusRow(user, rowOf(grid, '출시 준비'));
    await user.keyboard('{Alt>}{Shift>}{ArrowDown}{/Shift}{/Alt}');
    await waitFor(() => expect(liveRegion()).toHaveTextContent("'출시 준비' 업무를 맨 위 단계 2 자리로 옮겼습니다."));
    await waitFor(() => expect(topLevel()).toEqual(['1:문서@1', '2:출시 준비@1']));
    // Now the last one shown: its ↓ would pass 부록, past the cap.
    await user.keyboard('{Alt>}{Shift>}{ArrowDown}{/Shift}{/Alt}');
    expect(liveRegion()).toHaveTextContent(TOP_REASON);
    // The last one's ↑ goes.
    await user.keyboard('{Alt>}{Shift>}{ArrowUp}{/Shift}{/Alt}');
    await waitFor(() => expect(liveRegion()).toHaveTextContent("'출시 준비' 업무를 맨 위 단계 1 자리로 옮겼습니다."));
    // The first one's ↑ is "first" again, not the cap.
    await user.keyboard('{Alt>}{Shift>}{ArrowUp}{/Shift}{/Alt}');
    expect(liveRegion()).toHaveTextContent("'출시 준비' 업무는 이미 형제 가운데 맨 앞입니다.");

    await act(() => new Promise((done) => window.setTimeout(done, 10)));
    expect(moveBodies(api)).toEqual([
      [`/tasks/${LAUNCH}/move`, { version: 3, parentTaskId: null, afterTaskId: DOCS }],
      [`/tasks/${LAUNCH}/move`, { version: 4, parentTaskId: null, afterTaskId: null }],
    ]);
  });

  it('2. blocks an outdent into the top level, whatever the parent — by key and in the row menu — and asks the server nothing', async () => {
    // The cap here is 6 nodes: 출시 준비 is not the last top-level task shown (문서 is).
    const { api, grid, user } = await openTree({ tasks: cutTasks(), treeLimit: 6 });
    await focusRow(user, rowOf(grid, '빌드'));
    await user.keyboard('{Alt>}{Shift>}{ArrowLeft}{/Shift}{/Alt}');
    expect(liveRegion()).toHaveTextContent(TOP_REASON);
    expect(rowOf(grid, '빌드')).toHaveFocus();

    // The row menu marks the same item with the reason; up within 출시 준비's whole group stays offered.
    await user.keyboard('{Shift>}{F10}{/Shift}');
    const menu = await screen.findByRole('menu');
    const outdent = within(menu).getByRole('menuitem', { name: /내어쓰기/ });
    expect(outdent).toHaveAttribute('aria-disabled', 'true');
    expect(outdent).toHaveAccessibleDescription(TOP_REASON);
    expect(within(menu).getByRole('menuitem', { name: /위로 옮기기/ })).not.toHaveAttribute('aria-disabled');

    // A deeper outdent is not into the top level: it goes (출시 준비's children are all shown).
    await user.keyboard('{Escape}');
    await focusRow(user, rowOf(grid, '화면 설계'));
    await user.keyboard('{Alt>}{Shift>}{ArrowLeft}{/Shift}{/Alt}');
    await waitFor(() => expect(liveRegion()).toHaveTextContent("'화면 설계' 업무를 '출시 준비' 아래 1.2 자리로 옮겼습니다."));
    expect(moveBodies(api)).toEqual([
      [`/tasks/${SCREENS}/move`, { version: 3, parentTaskId: LAUNCH, afterTaskId: DESIGN }],
    ]);
  });

  it('2. blocks the outdent under the last top-level task shown too (here the only one shown)', async () => {
    // The cap here is 5 nodes: 2 문서 is cut off, so 출시 준비 (its group shown in full) is the only top-level task shown.
    const { api, grid, user } = await openTree({ treeLimit: 5 });
    expect(outline(grid)).toEqual([
      '1:출시 준비@1',
      '1.1:디자인@2',
      '1.1.1:화면 설계@3',
      '1.1.2:문구 다듬기@3',
      '1.2:빌드@2',
    ]);
    await focusRow(user, rowOf(grid, '출시 준비'));
    await user.keyboard('{Alt>}{Shift>}{ArrowDown}{/Shift}{/Alt}');
    expect(liveRegion()).toHaveTextContent(TOP_REASON);
    await user.keyboard('{Alt>}{Shift>}{ArrowUp}{/Shift}{/Alt}');
    expect(liveRegion()).toHaveTextContent("'출시 준비' 업무는 이미 형제 가운데 맨 앞입니다.");
    await focusRow(user, rowOf(grid, '빌드'));
    await user.keyboard('{Alt>}{Shift>}{ArrowLeft}{/Shift}{/Alt}');
    expect(liveRegion()).toHaveTextContent(TOP_REASON);

    await act(() => new Promise((done) => window.setTimeout(done, 10)));
    expect(moveBodies(api)).toEqual([]);
  });

  it.each([
    ['ko' as const, USER, TOP_REASON],
    [
      'en' as const,
      { ...USER, locale: 'en' as const },
      "The tree is cut at 2,000 tasks and later top-level tasks aren't shown, so moves that add a top-level task or pass the last one shown aren't available.",
    ],
  ])('says the top level\'s own reason, without the advice to narrow the tree (%s)', async (language, account, reason) => {
    await changeLanguage(language);
    const { grid, user } = await openTree({ tasks: cutTasks(), treeLimit: 6, account });
    await focusRow(user, rowOf(grid, '문서'));
    await user.keyboard('{Alt>}{Shift>}{ArrowDown}{/Shift}{/Alt}');
    expect(liveRegion()).toHaveTextContent(reason);
    expect(liveRegion()?.textContent).not.toMatch(/좁혀|narrow/);
    // Leaving the top level is allowed (3.), so the text must not say every change to the count is blocked (WBS-15 L1).
    expect(liveRegion()?.textContent).not.toMatch(/업무 수|순서를 바꾸|number of/);
    await changeLanguage('ko');
  });

  it('3. takes a top-level task out of the top level into a group it shows in full', async () => {
    // The cap here is 6 nodes: 출시 준비's two children are both shown.
    const { api, grid, user } = await openTree({ tasks: cutTasks(), treeLimit: 6 });
    await focusRow(user, rowOf(grid, '문서'));
    await user.keyboard('{Alt>}{Shift>}{ArrowRight}{/Shift}{/Alt}');
    await waitFor(() => expect(liveRegion()).toHaveTextContent("'문서' 업무를 '출시 준비' 아래 1.3 자리로 옮겼습니다."));
    expect(moveBodies(api)).toEqual([[`/tasks/${DOCS}/move`, { version: 3, parentTaskId: LAUNCH, afterTaskId: BUILD }]]);
  });

  it('4. keeps the filters\' reason in a cut tree asked with filters — for the first top-level task too', async () => {
    // The cap here is 4 of the filtered tree's 5 nodes: 알파 단독 is cut off.
    const { api, grid, user } = await openTree({ location: FILTERED_LIST, tasks: alphaTasks(), treeLimit: 4 });
    await focusRow(user, rowOf(grid, '알파 묶음'));
    await user.keyboard('{Alt>}{Shift>}{ArrowUp}{/Shift}{/Alt}');
    expect(liveRegion()).toHaveTextContent(HIDDEN_REASON('알파 묶음'));
    await user.keyboard('{Alt>}{Shift>}{ArrowDown}{/Shift}{/Alt}');
    expect(liveRegion()).toHaveTextContent(HIDDEN_REASON('알파 묶음'));
    expect(moveBodies(api)).toEqual([]);
  });

  it('4. moves past the same top-level task and up into the top level as before in a tree that was not cut', async () => {
    const { api, grid, user } = await openTree({ tasks: cutTasks() });
    await focusRow(user, rowOf(grid, '문서'));
    await user.keyboard('{Alt>}{Shift>}{ArrowDown}{/Shift}{/Alt}');
    await waitFor(() => expect(liveRegion()).toHaveTextContent("'문서' 업무를 맨 위 단계 3 자리로 옮겼습니다."));
    await focusRow(user, rowOf(grid, '빌드'));
    await user.keyboard('{Alt>}{Shift>}{ArrowLeft}{/Shift}{/Alt}');
    await waitFor(() => expect(liveRegion()).toHaveTextContent("'빌드' 업무를 맨 위 단계 2 자리로 옮겼습니다."));
    expect(moveBodies(api)).toEqual([
      [`/tasks/${DOCS}/move`, { version: 3, parentTaskId: null, afterTaskId: APPENDIX }],
      [`/tasks/${BUILD}/move`, { version: 3, parentTaskId: null, afterTaskId: LAUNCH }],
    ]);
  });
});

describe('task treegrid: dragging rows with the mouse (D-132, D-068)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  afterEach(() => {
    Reflect.deleteProperty(document, 'elementsFromPoint');
  });

  /** jsdom has no layout: the row under the pointer is `title`'s, 44 px high from y = 0. */
  function pointAt(grid: HTMLElement, title: string) {
    const row = rowOf(grid, title);
    vi.spyOn(row, 'getBoundingClientRect').mockReturnValue(
      DOMRect.fromRect({ x: 0, y: 0, width: 1040, height: TREE_ROW_HEIGHT }),
    );
    Object.defineProperty(document, 'elementsFromPoint', { configurable: true, value: vi.fn(() => [row]) });
  }

  function startDrag(grid: HTMLElement, title: string, y: number) {
    const row = rowOf(grid, title);
    fireEvent.pointerDown(within(row).getAllByRole('gridcell')[2] as HTMLElement, { ...MOUSE, clientX: 10, clientY: 10 });
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 40, clientY: y });
    return row;
  }

  it('shows before, inside and after on the row under the pointer, and drops there with one moveTask call', async () => {
    const { api, grid } = await openTree();
    pointAt(grid, '디자인');
    const row = startDrag(grid, '문서', 2);
    expect(rowOf(grid, '디자인')).toHaveAttribute('data-drop', 'before');
    expect(rowOf(grid, '문서')).toHaveAttribute('data-drag-source');
    const ghost = document.querySelector('.tf-tree-ghost');
    expect(ghost).toHaveTextContent('문서');
    expect(ghost).toHaveAttribute('aria-hidden', 'true');
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 40, clientY: 22 });
    expect(rowOf(grid, '디자인')).toHaveAttribute('data-drop', 'inside');
    // An expanded summary: its bottom is above its first child.
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 40, clientY: 40 });
    expect(rowOf(grid, '디자인')).toHaveAttribute('data-drop', 'first');

    fireEvent.pointerMove(row, { ...MOUSE, clientX: 40, clientY: 22 });
    fireEvent.pointerUp(row, { ...MOUSE, clientX: 40, clientY: 22 });

    await waitFor(() => expect(liveRegion()).toHaveTextContent("'문서' 업무를 '디자인' 아래 1.1.3 자리로 옮겼습니다."));
    expect(moveBodies(api)).toEqual([[`/tasks/${DOCS}/move`, { version: 3, parentTaskId: DESIGN, afterTaskId: COPY }]]);
    expect(document.querySelector('.tf-tree-ghost')).toBeNull();
    expect(rowOf(grid, '디자인')).not.toHaveAttribute('data-drop');
    // A dated leaf went under a summary: no dates to announce.
    expect(liveRegion()).not.toHaveTextContent('요약 업무가 되어');
  });

  it('refuses the dragged task\'s own subtree (no line, the "not allowed" mark) and drops nothing there', async () => {
    const { api, grid } = await openTree();
    pointAt(grid, '화면 설계');
    const row = startDrag(grid, '디자인', 22);
    expect(rowOf(grid, '화면 설계')).toHaveAttribute('data-drop', 'none');
    expect(rowOf(grid, '화면 설계')).toHaveAttribute('data-drag-source');
    // The cursor is the captured row's, inherited from the box: the box says "not allowed" (review R6).
    expect(scrollerOf(grid)).toHaveAttribute('data-refused');
    pointAt(grid, '문서');
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 40, clientY: 22 });
    expect(rowOf(grid, '문서')).toHaveAttribute('data-drop', 'inside');
    expect(scrollerOf(grid)).not.toHaveAttribute('data-refused');
    pointAt(grid, '화면 설계');
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 40, clientY: 24 });
    expect(scrollerOf(grid)).toHaveAttribute('data-refused');
    fireEvent.pointerUp(row, { ...MOUSE, clientX: 40, clientY: 24 });
    expect(moveBodies(api)).toEqual([]);
    expect(scrollerOf(grid)).not.toHaveAttribute('data-refused');
  });

  it('refuses a drop into a sibling group a filtered tree does not show in full (review R1)', async () => {
    const { api, grid } = await openTree({ location: FILTERED_LIST, tasks: alphaTasks() });
    // Inside 알파 잎묶음 (its child is hidden).
    pointAt(grid, '알파 잎묶음');
    const row = startDrag(grid, '알파 단독', 22);
    expect(rowOf(grid, '알파 잎묶음')).toHaveAttribute('data-drop', 'none');
    expect(scrollerOf(grid)).toHaveAttribute('data-refused');
    // Before 알파 하나 (one of its siblings is hidden).
    pointAt(grid, '알파 하나');
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 40, clientY: 2 });
    expect(rowOf(grid, '알파 하나')).toHaveAttribute('data-drop', 'none');
    // Inside 알파 하나 (no children at all): allowed.
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 40, clientY: 22 });
    expect(rowOf(grid, '알파 하나')).toHaveAttribute('data-drop', 'inside');
    expect(scrollerOf(grid)).not.toHaveAttribute('data-refused');
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 40, clientY: 2 });
    fireEvent.pointerUp(row, { ...MOUSE, clientX: 40, clientY: 2 });

    await act(() => new Promise((done) => window.setTimeout(done, 10)));
    expect(moveBodies(api)).toEqual([]);
  });

  it('2. refuses a deeper task dropped into the top level of a tree cut at its 2,000-node cap, before or after any row (WBS-14 review R3)', async () => {
    // The cap here is 6 nodes: 3 부록 is cut off, 2 문서 (a leaf) is the last top-level task shown.
    const { api, grid } = await openTree({ tasks: cutTasks(), treeLimit: 6 });
    // After 문서, before 문서 and before 출시 준비 (first): each would add a top-level task in front of 부록.
    pointAt(grid, '문서');
    const row = startDrag(grid, '빌드', 40);
    expect(rowOf(grid, '문서')).toHaveAttribute('data-drop', 'none');
    expect(scrollerOf(grid)).toHaveAttribute('data-refused');
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 40, clientY: 2 });
    expect(rowOf(grid, '문서')).toHaveAttribute('data-drop', 'none');
    pointAt(grid, '출시 준비');
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 40, clientY: 2 });
    expect(rowOf(grid, '출시 준비')).toHaveAttribute('data-drop', 'none');
    expect(scrollerOf(grid)).toHaveAttribute('data-refused');
    // Inside 문서 (no children at all): not the top level — allowed.
    pointAt(grid, '문서');
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 40, clientY: 22 });
    expect(rowOf(grid, '문서')).toHaveAttribute('data-drop', 'inside');
    expect(scrollerOf(grid)).not.toHaveAttribute('data-refused');
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 40, clientY: 40 });
    fireEvent.pointerUp(row, { ...MOUSE, clientX: 40, clientY: 40 });

    await act(() => new Promise((done) => window.setTimeout(done, 10)));
    expect(moveBodies(api)).toEqual([]);
  });

  it('1. drops a top-level task anywhere among the top-level rows of a cut tree — right after the last one shown too', async () => {
    const { api, grid } = await openTree({ tasks: cutTasks(), treeLimit: 6 });
    pointAt(grid, '문서');
    const row = startDrag(grid, '출시 준비', 40);
    expect(rowOf(grid, '문서')).toHaveAttribute('data-drop', 'after');
    expect(scrollerOf(grid)).not.toHaveAttribute('data-refused');
    fireEvent.pointerUp(row, { ...MOUSE, clientX: 40, clientY: 40 });

    await waitFor(() => expect(liveRegion()).toHaveTextContent("'출시 준비' 업무를 맨 위 단계 2 자리로 옮겼습니다."));
    expect(moveBodies(api)).toEqual([[`/tasks/${LAUNCH}/move`, { version: 3, parentTaskId: null, afterTaskId: DOCS }]]);
  });

  it('4. still refuses a top-level drop in a cut tree asked with filters, the first row included', async () => {
    // Filtered (and cut at 4 of its 5 nodes): the top level is not shown in full, in front of its last task too.
    const { api, grid } = await openTree({ location: FILTERED_LIST, tasks: alphaTasks(), treeLimit: 4 });
    pointAt(grid, '알파 묶음');
    const row = startDrag(grid, '알파 하나', 2);
    expect(rowOf(grid, '알파 묶음')).toHaveAttribute('data-drop', 'none');
    expect(scrollerOf(grid)).toHaveAttribute('data-refused');
    fireEvent.pointerUp(row, { ...MOUSE, clientX: 40, clientY: 2 });
    await act(() => new Promise((done) => window.setTimeout(done, 10)));
    expect(moveBodies(api)).toEqual([]);
  });

  it('cancels with Esc and does not start below 5 px or on the title link', async () => {
    const { api, grid } = await openTree();
    pointAt(grid, '디자인');
    const row = startDrag(grid, '문서', 22);
    expect(rowOf(grid, '디자인')).toHaveAttribute('data-drop', 'inside');
    fireEvent.keyDown(document.body, { key: 'Escape' });
    expect(rowOf(grid, '디자인')).not.toHaveAttribute('data-drop');
    fireEvent.pointerUp(row, { ...MOUSE, clientX: 40, clientY: 22 });

    fireEvent.pointerDown(within(row).getAllByRole('gridcell')[2] as HTMLElement, { ...MOUSE, clientX: 10, clientY: 10 });
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 13, clientY: 13 });
    expect(document.querySelector('.tf-tree-ghost')).toBeNull();
    fireEvent.pointerUp(row, { ...MOUSE, clientX: 13, clientY: 13 });

    fireEvent.pointerDown(within(row).getByRole('link', { name: '문서' }), { ...MOUSE, clientX: 10, clientY: 10 });
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 40, clientY: 22 });
    expect(document.querySelector('.tf-tree-ghost')).toBeNull();
    fireEvent.pointerUp(row, { ...MOUSE, clientX: 40, clientY: 22 });

    expect(moveBodies(api)).toEqual([]);
  });

  it('sends nothing for a drop on the task\'s own place', async () => {
    const { api, grid, user } = await openTree();
    // 디자인 collapsed: the bottom of its row is the place after it — where 빌드 already is.
    await focusRow(user, rowOf(grid, '디자인'));
    await user.keyboard('{ArrowLeft}');
    await waitFor(() => expect(rowOf(grid, '디자인')).toHaveAttribute('aria-expanded', 'false'));
    pointAt(grid, '디자인');
    const row = startDrag(grid, '빌드', 40);
    expect(rowOf(grid, '디자인')).toHaveAttribute('data-drop', 'after');

    fireEvent.pointerUp(row, { ...MOUSE, clientX: 40, clientY: 40 });

    await act(() => new Promise((done) => window.setTimeout(done, 10)));
    expect(moveBodies(api)).toEqual([]);
    expect(liveRegion()).toHaveTextContent('');
  });

  it('does not hold the focus for a drop on the task\'s own place: a later reload takes nothing back (review R4)', async () => {
    const { api, fake, grid, queryClient, user } = await openTree();
    await focusRow(user, rowOf(grid, '디자인'));
    await user.keyboard('{ArrowLeft}');
    await waitFor(() => expect(rowOf(grid, '디자인')).toHaveAttribute('aria-expanded', 'false'));
    pointAt(grid, '디자인');
    const row = startDrag(grid, '빌드', 40);
    fireEvent.pointerUp(row, { ...MOUSE, clientX: 40, clientY: 40 });
    await act(() => new Promise((done) => window.setTimeout(done, 10)));
    expect(moveBodies(api)).toEqual([]);

    // The user leaves the grid; then the tree reloads with a change made elsewhere.
    act(() => (document.activeElement as HTMLElement).blur());
    expect(document.body).toHaveFocus();
    fake.touch('문서', { title: '문서 (개정)' });
    await act(() => queryClient.invalidateQueries());

    await waitFor(() => expect(rowOf(grid, '문서 (개정)')).toBeInTheDocument());
    expect(rowOf(grid, '빌드')).not.toHaveFocus();
    expect(document.body).toHaveFocus();
  });
});

describe('task treegrid: WBS-09 review follow-ups (L1, I1, I3)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  afterEach(() => {
    Reflect.deleteProperty(HTMLElement.prototype, 'clientHeight');
  });

  /** 1 큰 묶음 with 300 children, then 2 끝. */
  const bigTree = () => [
    taskListItem({ id: id(3000), title: '큰 묶음' }),
    ...Array.from({ length: 300 }, (_, index) =>
      taskListItem({ id: id(3001 + index), title: `하위 ${index + 1}`, parentTaskId: id(3000) }),
    ),
    taskListItem({ id: id(3400), title: '끝' }),
  ];

  function stubHeight(height: number) {
    Object.defineProperty(HTMLElement.prototype, 'clientHeight', {
      configurable: true,
      get(this: HTMLElement) {
        return this.classList.contains('tf-tree-scroller') ? height : 0;
      },
    });
  }

  it('L1: rows that shrink while scrolled down follow the clamped scroll position (no blank window)', async () => {
    stubHeight(440);
    // 큰 묶음 (300 children) above 둘째 묶음 (150 children): 453 rows, 153 once 큰 묶음 is collapsed.
    const tasks = [
      ...bigTree(),
      taskListItem({ id: id(4000), title: '둘째 묶음' }),
      ...Array.from({ length: 150 }, (_, index) =>
        taskListItem({ id: id(4001 + index), title: `둘째 하위 ${index + 1}`, parentTaskId: id(4000) }),
      ),
    ];
    const { grid, user } = await openTree({ tasks });
    await focusRow(user, rowOf(grid, '큰 묶음'));
    const scroller = scrollerOf(grid);
    scrollTo(scroller, 400 * TREE_ROW_HEIGHT);
    await waitFor(() => expect(renderedIndexes(grid)).toContain(400));

    // Collapsing 큰 묶음 (the focused row, kept rendered far above) leaves 153 rows: the browser clamps the scroll
    // position to the new bottom (about row 143) without a scroll event. The window must follow it, not stay at
    // row 400 — clamped to the last row, that would leave one row in a box that shows ten.
    Object.defineProperty(scroller, 'scrollTop', { configurable: true, writable: true, value: 143 * TREE_ROW_HEIGHT });
    await user.keyboard('{ArrowLeft}');

    await waitFor(() => expect(rowOf(grid, '큰 묶음')).toHaveAttribute('aria-expanded', 'false'));
    const rendered = renderedIndexes(grid);
    for (const shown of [143, 146, 152]) {
      expect(rendered).toContain(shown);
    }
    expect(rowOf(grid, '큰 묶음')).toHaveFocus();
  });

  it('I1: the row that takes over the focus after a refetch is scrolled into view', async () => {
    stubHeight(440);
    const { fake, grid, queryClient, user } = await openTree({ tasks: bigTree() });
    const scroller = scrollerOf(grid);
    scrollTo(scroller, 200 * TREE_ROW_HEIGHT);
    await waitFor(() => expect(renderedIndexes(grid)).toContain(205));
    await focusRow(user, rowOf(grid, '하위 205'));
    // Archived elsewhere; the tree is fetched again.
    const gone = fake.tasks.find((task) => task.title === '하위 205');
    if (gone) {
      gone.archived = true;
    }

    await act(() => queryClient.invalidateQueries());

    await waitFor(() => expect(rowOf(grid, '큰 묶음')).toHaveFocus());
    // Its parent (row 0) took the focus — and is on screen.
    expect(scroller.scrollTop).toBe(0);
  });

  it('I3: a new child does not take the focus once the focus has left the grid', async () => {
    const { api, fake, grid, queryClient, user } = await openTree();
    let created = false;
    api.on('POST', '/projects/:projectId/tasks', () => {
      created = true;
      return Response.json(taskListItem({ id: id(950), title: '빌드 스크립트', parentTaskId: BUILD }), { status: 201 });
    });
    await focusRow(user, rowOf(grid, '빌드'));
    await user.keyboard('{Shift>}{F10}{/Shift}');
    await user.click(await screen.findByRole('menuitem', { name: '하위 업무 추가' }));
    const dialog = await screen.findByRole('dialog', { name: '하위 업무 추가' });
    await waitFor(() => expect(within(dialog).getByRole('button', { name: '만들기' })).toBeEnabled());
    await user.type(within(dialog).getByRole('textbox', { name: '제목' }), '빌드 스크립트');
    await user.click(within(dialog).getByRole('button', { name: '만들기' }));
    await waitFor(() => expect(created).toBe(true));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());

    // The user goes on to the search box before the child arrives.
    const search = screen.getByRole('searchbox');
    await user.click(search);
    expect(search).toHaveFocus();
    fake.tasks.push(taskListItem({ id: id(950), title: '빌드 스크립트', parentTaskId: BUILD }));

    await act(() => queryClient.invalidateQueries());

    await waitFor(() => expect(rowOf(grid, '빌드 스크립트')).toBeInTheDocument());
    expect(search).toHaveFocus();
  });
});

describe('task treegrid editing in English', () => {
  beforeEach(async () => {
    await changeLanguage('en');
  });

  it('translates the move items and the announcement', async () => {
    const { grid, user } = await openTree({ account: { ...USER, locale: 'en' } });
    await focusRow(user, rowOf(grid, '빌드'));
    await user.keyboard('{Shift>}{F10}{/Shift}');
    const menu = await screen.findByRole('menu');
    expect(within(menu).getAllByRole('menuitem').map((item) => item.textContent)).toEqual([
      'Add subtask',
      'IndentAlt+Shift+→',
      'OutdentAlt+Shift+←',
      'Move upAlt+Shift+↑',
      'Move downAlt+Shift+↓',
    ]);
    await user.click(within(menu).getByRole('menuitem', { name: /Move up/ }));
    await waitFor(() => expect(liveRegion()).toHaveTextContent("Moved '빌드' under '출시 준비', now 1.1."));
    expect(grid).toHaveAccessibleDescription(/Alt\+Shift\+Right and Left indent and outdent the task/);
  });
});
