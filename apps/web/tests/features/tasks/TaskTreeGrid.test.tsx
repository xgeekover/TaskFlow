/// <reference types="node" />
import { readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import type { components } from '@/api/generated/schema';
import { TREE_ROW_HEIGHT } from '@/features/tasks/TaskTreeGrid';
import { changeLanguage } from '@/i18n/i18n';
import type * as VirtualRows from '@/lib/virtual-rows';

/** How often the grid rendered: it asks for its window of rows once per render. */
const gridRenders = vi.hoisted(() => ({ count: 0 }));
vi.mock('@/lib/virtual-rows', async (importOriginal) => {
  const actual = await importOriginal<typeof VirtualRows>();
  return {
    ...actual,
    virtualRows: (input: VirtualRows.VirtualRowsInput) => {
      gridRenders.count += 1;
      return actual.virtualRows(input);
    },
  };
});

import { type FakeApi, installFakeApi, json } from '../../support/fake-api';
import { installNoCollaboration } from '../../support/fake-collaboration';
import { installNoDependencies } from '../../support/fake-dependencies';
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
  task,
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
 * 1 출시 준비            (summary — 1 of 2 leaves done)
 *   1.1 디자인            (summary)
 *     1.1.1 화면 설계     DONE
 *     1.1.2 문구 다듬기   urgent, 김철수
 *   1.2 빌드
 * 2 문서
 */
function treeTasks(): TaskListItem[] {
  return [
    taskListItem({ id: LAUNCH, title: '출시 준비', progress: { done: 1, total: 3 } }),
    taskListItem({ id: DESIGN, title: '디자인', parentTaskId: LAUNCH, progress: { done: 1, total: 2 } }),
    taskListItem({
      id: SCREENS,
      title: '화면 설계',
      parentTaskId: DESIGN,
      statusId: STATUS_IDS.done,
      status: statusRef('done'),
      startDate: '2026-10-01',
      dueDate: '2026-10-10',
    }),
    taskListItem({
      id: COPY,
      title: '문구 다듬기',
      parentTaskId: DESIGN,
      priority: 'URGENT',
      assigneeId: OTHER_MEMBER_ID,
      assignee: { id: OTHER_MEMBER_ID, displayName: '김철수' },
    }),
    taskListItem({ id: BUILD, title: '빌드', parentTaskId: LAUNCH }),
    taskListItem({ id: DOCS, title: '문서' }),
    taskListItem({ id: id(999), title: '옛 업무', archived: true, archivedAt: '2026-10-29T00:00:00Z' }),
  ];
}

interface Setup {
  shown?: Project;
  tasks?: TaskListItem[];
  path?: string;
  account?: CurrentUser;
  options?: Omit<FakeTasksOptions, 'tasks'>;
  prepare?: (api: FakeApi) => void;
}

async function openTree({ shown = project(), tasks = treeTasks(), path = LIST, account = USER, options, prepare }: Setup = {}) {
  const api = installFakeApi({ user: account, workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
  api.on('GET', '/projects/:projectId', json(shown));
  api.on('GET', '/projects/:projectId/members', json({ items: [meAsProjectMember(), projectMember(), VIEWER_MEMBER] }));
  api.on('GET', '/projects/:projectId/workflow-statuses', json({ items: workflowStatuses() }));
  api.on('GET', '/projects/:projectId/custom-fields', json({ items: [] }));
  api.on('GET', '/projects/:projectId/workflow-transitions', json(transitionConfig()));
  const fake = installTasks(api, { ...options, tasks });
  prepare?.(api);
  const view = renderRoute(path);
  const grid = await screen.findByRole('treegrid', { name: account.locale === 'en' ? 'Task tree' : '업무 트리' });
  return { api, fake, grid, ...view, user: userEvent.setup() };
}

/** The data rows of the grid (not the header row), top to bottom. */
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

const titles = (grid: HTMLElement) =>
  dataRows(grid).map((row) => within(row).getAllByRole('link')[0]?.textContent ?? '');

/** Puts the focus on a row the way a click does (on a cell without a link or button). */
async function focusRow(user: ReturnType<typeof userEvent.setup>, row: HTMLElement) {
  const cell = within(row).getAllByRole('gridcell')[2];
  await user.click(cell ?? row);
  expect(row).toHaveFocus();
}

/** The grid's scroll box (it holds the sticky header row and the rows). */
function scrollerOf(grid: HTMLElement): HTMLElement {
  const scroller = grid.closest<HTMLElement>('.tf-tree-scroller');
  if (!scroller) {
    throw new Error('No tree scroller');
  }
  return scroller;
}

/** The rendered rows' 0-based indexes (aria-rowindex 2 is row 0). */
const renderedIndexes = (grid: HTMLElement) =>
  dataRows(grid).map((row) => Number(row.getAttribute('aria-rowindex')) - 2);

/** The spacer rows that stand in for the rows not rendered. */
const spacerRows = (grid: HTMLElement) => [...grid.querySelectorAll<HTMLElement>('tbody > tr:not([data-task-id])')];

/** Scrolls the box as a user does: the position, then the browser's scroll event. */
function scrollTo(scroller: HTMLElement, top: number) {
  Object.defineProperty(scroller, 'scrollTop', { configurable: true, writable: true, value: top });
  fireEvent.scroll(scroller);
}

/** Every row index the box shows at `scrollTop` (the sticky header row covers the top `40` px of the box). */
function shownIndexes(scrollTop: number, boxHeight: number, count: number): number[] {
  const first = Math.floor(scrollTop / TREE_ROW_HEIGHT);
  const last = Math.min(count - 1, Math.floor((scrollTop + boxHeight - 40 - 1) / TREE_ROW_HEIGHT));
  return Array.from({ length: last - first + 1 }, (_, offset) => first + offset);
}

/**
 * Gives the tree's scroll box the height a browser would (jsdom lays nothing out — 0, the grid's fallback): `height`
 * is asked each time it is read. Undone after each test.
 */
function stubScrollerHeight(height: (scroller: HTMLElement) => number) {
  Object.defineProperty(HTMLElement.prototype, 'clientHeight', {
    configurable: true,
    get(this: HTMLElement) {
      return this.classList.contains('tf-tree-scroller') ? height(this) : 0;
    },
  });
}

/**
 * A ResizeObserver whose reports the test sends (the setup's stub never reports): `report` calls every observer that
 * watches `element`, as a browser does when that box changes size.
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

// Read from disk like tests/features/wiki/WikiTreeMove.test.tsx: Vitest leaves imported stylesheets out.
const TREE_CSS = readFileSync(
  resolve(dirname(fileURLToPath(import.meta.url)), '../../../src/features/tasks/task-tree.css'),
  'utf8',
);

/** The declarations of the tree stylesheet's rules with exactly this selector. */
function cssRule(selector: string): Record<string, string> {
  const declarations: Record<string, string> = {};
  const css = TREE_CSS.replace(/\/\*[\s\S]*?\*\//g, '');
  for (const [, selectors = '', body = ''] of css.matchAll(/([^{}]+)\{([^{}]*)\}/g)) {
    if (!selectors.split(',').some((candidate) => candidate.trim() === selector)) {
      continue;
    }
    for (const declaration of body.split(';')) {
      const colon = declaration.indexOf(':');
      if (colon > 0) {
        declarations[declaration.slice(0, colon).trim()] = declaration.slice(colon + 1).trim();
      }
    }
  }
  return declarations;
}

const manyTasks = (count: number, from = 0) =>
  Array.from({ length: count }, (_, index) =>
    taskListItem({ id: id(2000 + from + index), title: `업무 ${from + index + 1}` }),
  );

describe('task treegrid (SCR-09 tree mode — D-132, AC-390(a))', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('is the default view: the active tree in WBS order with codes, indent levels and the D-132 columns', async () => {
    const { api, grid } = await openTree();

    expect(api.callsTo('GET', '/projects/:projectId/task-tree')).toHaveLength(1);
    expect(api.callsTo('GET', '/projects/:projectId/tasks')).toHaveLength(0);
    expect(within(grid).getAllByRole('columnheader').map((header) => header.textContent)).toEqual([
      'WBS 코드',
      '제목',
      '상태',
      '담당자',
      '우선순위',
      '시작일',
      '마감일',
      '진척',
    ]);
    expect(titles(grid)).toEqual(['출시 준비', '디자인', '화면 설계', '문구 다듬기', '빌드', '문서']);
    expect(dataRows(grid).map((row) => within(row).getAllByRole('gridcell')[0]?.textContent)).toEqual([
      '1',
      '1.1',
      '1.1.1',
      '1.1.2',
      '1.2',
      '2',
    ]);
    const copy = rowOf(grid, '문구 다듬기');
    expect(copy).toHaveTextContent('김철수');
    expect(copy).toHaveTextContent('긴급');
    expect(rowOf(grid, '화면 설계')).toHaveTextContent('완료');
    // Progress as text (the bar is only a picture of it); a leaf has none.
    expect(rowOf(grid, '출시 준비')).toHaveTextContent('1/3 완료');
    expect(within(rowOf(grid, '문서')).getAllByRole('gridcell').at(-1)).toHaveTextContent('—');
    expect(within(rowOf(grid, '화면 설계')).getByRole('link', { name: '화면 설계' })).toHaveAttribute(
      'href',
      `/tasks/${SCREENS}`,
    );
    expect(screen.getByText('총 6개')).toBeInTheDocument();
    expect(screen.queryByText('옛 업무')).not.toBeInTheDocument();
    // The flat table's controls are not there in the tree.
    expect(screen.queryByRole('region', { name: '정렬' })).not.toBeInTheDocument();
  });

  it('gives every row its level, set size, position and row index; aria-expanded on summaries only', async () => {
    const { grid } = await openTree();

    expect(grid).toHaveAttribute('aria-rowcount', '7');
    expect(grid).toHaveAccessibleDescription(/위·아래 화살표로 행을 옮기고/);
    // A writer's rows have a menu, so the instructions name its key.
    expect(grid).toHaveAccessibleDescription(/Shift\+F10 은 행 메뉴를 엽니다/);
    expect(
      dataRows(grid).map((row) => [
        row.getAttribute('aria-level'),
        row.getAttribute('aria-setsize'),
        row.getAttribute('aria-posinset'),
        row.getAttribute('aria-expanded'),
        row.getAttribute('aria-rowindex'),
      ]),
    ).toEqual([
      ['1', '2', '1', 'true', '2'],
      ['2', '2', '1', 'true', '3'],
      ['3', '2', '1', null, '4'],
      ['3', '2', '2', null, '5'],
      ['2', '2', '2', null, '6'],
      ['1', '2', '2', null, '7'],
    ]);
    // One tab stop: the first row.
    expect(dataRows(grid).map((row) => row.tabIndex)).toEqual([0, -1, -1, -1, -1, -1]);
    for (const row of dataRows(grid)) {
      for (const control of [...within(row).queryAllByRole('link'), ...within(row).queryAllByRole('button')]) {
        expect(control).toHaveAttribute('tabindex', '-1');
      }
    }
  });

  it('moves with ↑ ↓ Home End, expands and collapses with → ←, and keeps one tab stop on the focused row', async () => {
    const { grid, user } = await openTree();
    await focusRow(user, rowOf(grid, '출시 준비'));

    await user.keyboard('{ArrowDown}');
    expect(rowOf(grid, '디자인')).toHaveFocus();
    expect(rowOf(grid, '디자인').tabIndex).toBe(0);
    expect(rowOf(grid, '출시 준비').tabIndex).toBe(-1);

    // → on an expanded summary: its first child.
    await user.keyboard('{ArrowRight}');
    expect(rowOf(grid, '화면 설계')).toHaveFocus();
    // → on a leaf: nothing.
    await user.keyboard('{ArrowRight}');
    expect(rowOf(grid, '화면 설계')).toHaveFocus();
    // ← on a leaf: its parent.
    await user.keyboard('{ArrowLeft}');
    expect(rowOf(grid, '디자인')).toHaveFocus();
    // ← on an expanded summary: collapses it (its children leave the grid), the focus stays.
    await user.keyboard('{ArrowLeft}');
    expect(rowOf(grid, '디자인')).toHaveAttribute('aria-expanded', 'false');
    expect(titles(grid)).toEqual(['출시 준비', '디자인', '빌드', '문서']);
    expect(grid).toHaveAttribute('aria-rowcount', '5');
    expect(rowOf(grid, '디자인')).toHaveFocus();
    // ↓ skips the hidden rows.
    await user.keyboard('{ArrowDown}');
    expect(rowOf(grid, '빌드')).toHaveFocus();
    expect(rowOf(grid, '빌드')).toHaveAttribute('aria-rowindex', '4');
    await user.keyboard('{ArrowUp}');
    // → on a collapsed summary: expands it.
    await user.keyboard('{ArrowRight}');
    expect(rowOf(grid, '디자인')).toHaveAttribute('aria-expanded', 'true');
    expect(titles(grid)).toHaveLength(6);

    await user.keyboard('{End}');
    expect(rowOf(grid, '문서')).toHaveFocus();
    await user.keyboard('{ArrowDown}');
    expect(rowOf(grid, '문서')).toHaveFocus();
    await user.keyboard('{Home}');
    expect(rowOf(grid, '출시 준비')).toHaveFocus();
    await user.keyboard('{ArrowUp}');
    expect(rowOf(grid, '출시 준비')).toHaveFocus();
  });

  it('collapses and expands with the row button too, the focus on that row', async () => {
    const { grid, user } = await openTree();

    await user.click(within(rowOf(grid, '출시 준비')).getByRole('button', { name: '출시 준비 접기' }));

    expect(titles(grid)).toEqual(['출시 준비', '문서']);
    expect(rowOf(grid, '출시 준비')).toHaveFocus();
    await user.click(within(rowOf(grid, '출시 준비')).getByRole('button', { name: '출시 준비 펼치기' }));
    expect(titles(grid)).toHaveLength(6);
  });

  it('opens the task with Enter', async () => {
    const { grid, router, user } = await openTree({
      prepare: (api) => {
        api.on('GET', '/tasks/:taskId', json(task({ id: BUILD, title: '빌드', parentTaskId: LAUNCH })));
        installNoDependencies(api);
        installNoCollaboration(api);
      },
    });
    await focusRow(user, rowOf(grid, '빌드'));

    await user.keyboard('{Enter}');

    await waitFor(() => expect(router.state.location.pathname).toBe(`/tasks/${BUILD}`));
    expect(await screen.findByRole('heading', { level: 1, name: '빌드' })).toBeInTheDocument();
  });

  it('adds a subtask from the row menu (Shift+F10) with the usual form, and shows and focuses it', async () => {
    const { api, fake, grid, user } = await openTree();
    const childId = id(950);
    api.on('POST', '/projects/:projectId/tasks', () => {
      fake.tasks.push(taskListItem({ id: childId, title: '빌드 스크립트', parentTaskId: BUILD }));
      return json(task({ id: childId, title: '빌드 스크립트', parentTaskId: BUILD }), 201);
    });
    await focusRow(user, rowOf(grid, '빌드'));

    await user.keyboard('{Shift>}{F10}{/Shift}');
    const item = await screen.findByRole('menuitem', { name: '하위 업무 추가' });
    // The menu opens on its first item (WBS-13 F-a): Mantine's hidden focus placeholder, which would take the focus
    // first and cost an extra ↓, is off (`withInitialFocusPlaceholder={false}`).
    expect(screen.getByRole('menu').querySelector('[role="presentation"][data-autofocus]')).toBeNull();
    await waitFor(() => expect(item).toHaveFocus());
    await user.click(item);
    const dialog = await screen.findByRole('dialog', { name: '하위 업무 추가' });
    expect(dialog).toHaveTextContent('상위 업무: 빌드');
    await waitFor(() => expect(within(dialog).getByRole('button', { name: '만들기' })).toBeEnabled());
    await user.type(within(dialog).getByRole('textbox', { name: '제목' }), '빌드 스크립트');
    await user.click(within(dialog).getByRole('button', { name: '만들기' }));

    expect(await screen.findByText("'빌드 스크립트' 하위 업무를 만들었습니다.")).toBeInTheDocument();
    expect(api.callsTo('POST', '/projects/:projectId/tasks')[0]?.body).toEqual({
      title: '빌드 스크립트',
      priority: 'NONE',
      parentTaskId: BUILD,
    });
    await waitFor(() => expect(rowOf(grid, '빌드 스크립트')).toHaveFocus());
    expect(rowOf(grid, '빌드 스크립트')).toHaveAttribute('aria-level', '3');
    expect(rowOf(grid, '빌드')).toHaveAttribute('aria-expanded', 'true');
  });

  it('has no "add subtask" on a level-5 row: its row menu only moves the task (D-128; the move items are WBS-10)', async () => {
    const chain = [0, 1, 2, 3, 4].map((depth) =>
      taskListItem({ id: id(960 + depth), title: `단계 ${depth + 1}`, parentTaskId: depth === 0 ? null : id(959 + depth) }),
    );
    const { grid, user } = await openTree({ tasks: chain });

    expect(rowOf(grid, '단계 5')).toHaveAttribute('aria-level', '5');
    expect(within(rowOf(grid, '단계 4')).getByRole('button', { name: '단계 4 행 메뉴' })).toBeInTheDocument();
    await focusRow(user, rowOf(grid, '단계 5'));
    await user.keyboard('{Shift>}{F10}{/Shift}');
    const menu = await screen.findByRole('menu');
    expect(within(menu).queryByRole('menuitem', { name: '하위 업무 추가' })).not.toBeInTheDocument();
    expect(within(menu).getByRole('menuitem', { name: /내어쓰기/ })).not.toHaveAttribute('aria-disabled');
    // Without "add subtask" the menu opens on the first move it allows (WBS-13 F-a — no focus placeholder first).
    await waitFor(() => expect(within(menu).getByRole('menuitem', { name: /내어쓰기/ })).toHaveFocus());
    // Its only sibling-less, deepest place: nothing to indent under, nothing to swap with. The blocked items stay in
    // the arrow-key order, marked unavailable with the reason (WBS-10 review R5).
    const blocked = {
      들여쓰기: "'단계 5' 업무 앞에 형제 업무가 없어 들여 쓸 수 없습니다.",
      '위로 옮기기': "'단계 5' 업무는 이미 형제 가운데 맨 앞입니다.",
      '아래로 옮기기': "'단계 5' 업무는 이미 형제 가운데 맨 뒤입니다.",
    };
    for (const [name, reason] of Object.entries(blocked)) {
      const item = within(menu).getByRole('menuitem', { name: new RegExp(name) });
      expect(item).toHaveAttribute('aria-disabled', 'true');
      expect(item).toHaveAccessibleDescription(reason);
    }
  });

  it('gives a VIEWER no row menu, and instructions that do not mention one', async () => {
    const { grid, user } = await openTree({ shown: project({ myRole: 'VIEWER' }) });

    expect(within(grid).queryAllByRole('button', { name: /행 메뉴/ })).toHaveLength(0);
    expect(within(grid).getAllByRole('button', { name: /접기/ })).toHaveLength(2);
    expect(grid).toHaveAccessibleDescription(
      '위·아래 화살표로 행을 옮기고, 오른쪽·왼쪽 화살표로 펼치거나 접고, Enter 로 업무를 엽니다. Home·End 는 처음·마지막 행으로 갑니다.',
    );
    await focusRow(user, rowOf(grid, '빌드'));
    await user.keyboard('{ContextMenu}');
    expect(screen.queryByRole('menu')).not.toBeInTheDocument();
  });

  it('mentions no row menu in an archived project either (nobody may add subtasks there)', async () => {
    const { grid } = await openTree({
      shown: project({ archived: true, archivedAt: '2026-11-01T00:00:00Z' }),
    });

    expect(within(grid).queryAllByRole('button', { name: /행 메뉴/ })).toHaveLength(0);
    expect(grid).toHaveAccessibleDescription(expect.not.stringContaining('Shift+F10'));
  });

  it('opens the row menu with the context menu key too, and gives the focus back to the row on Escape', async () => {
    const { grid, user } = await openTree();
    await focusRow(user, rowOf(grid, '빌드'));

    await user.keyboard('{ContextMenu}');

    expect(await screen.findByRole('menuitem', { name: '하위 업무 추가' })).toBeInTheDocument();
    await user.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('menu')).not.toBeInTheDocument());
    await waitFor(() => expect(rowOf(grid, '빌드')).toHaveFocus());
  });

  it('draws the focused row with the app focus ring (--tf-focus-ring), not an inline style (NFR-083, D-121)', async () => {
    const { grid } = await openTree();

    expect(scrollerOf(grid)).toBeInTheDocument();
    expect(cssRule('.tf-tree-scroller tr[tabindex]:focus-visible')).toEqual({
      outline: '2px solid var(--tf-focus-ring)',
      'outline-offset': '-2px',
    });
    for (const row of dataRows(grid)) {
      expect(row.style.outline).toBe('');
      expect(row.style.outlineOffset).toBe('');
    }
  });

  it('moves the focus to the fallback row when a refetch drops the focused row (focus stays in the grid)', async () => {
    const { fake, grid, queryClient, user } = await openTree();
    await focusRow(user, rowOf(grid, '빌드'));
    // Archived in another tab; the tree is fetched again (window focus, another change).
    const build = fake.tasks.find((candidate) => candidate.id === BUILD);
    if (build) {
      build.archived = true;
    }

    await act(() => queryClient.invalidateQueries());

    await waitFor(() => expect(titles(grid)).not.toContain('빌드'));
    // Its nearest visible ancestor takes the tab stop and the focus.
    expect(rowOf(grid, '출시 준비')).toHaveFocus();
    expect(rowOf(grid, '출시 준비').tabIndex).toBe(0);
  });

  it('leaves the focus alone when a refetch drops the row the focus had already left', async () => {
    const { fake, grid, queryClient, user } = await openTree();
    await focusRow(user, rowOf(grid, '빌드'));
    // The user clicked outside any control: the focus went to the page, the row kept the tab stop.
    act(() => rowOf(grid, '빌드').blur());
    await act(() => new Promise((done) => window.setTimeout(done, 10)));
    expect(document.body).toHaveFocus();
    const build = fake.tasks.find((candidate) => candidate.id === BUILD);
    if (build) {
      build.archived = true;
    }

    await act(() => queryClient.invalidateQueries());

    await waitFor(() => expect(titles(grid)).not.toContain('빌드'));
    expect(document.body).toHaveFocus();
    expect(rowOf(grid, '출시 준비').tabIndex).toBe(0);
  });

  it('marks the context rows of a filtered tree in text and counts only the matches', async () => {
    const { api, grid } = await openTree({ path: `${LIST}?priority=URGENT` });

    expect(api.callsTo('GET', '/projects/:projectId/task-tree')[0]?.query.getAll('priority')).toEqual(['URGENT']);
    expect(titles(grid)).toEqual(['출시 준비', '디자인', '문구 다듬기']);
    expect(rowOf(grid, '출시 준비')).toHaveTextContent('상위 업무(조건 밖)');
    expect(rowOf(grid, '디자인')).toHaveTextContent('상위 업무(조건 밖)');
    expect(rowOf(grid, '문구 다듬기')).not.toHaveTextContent('상위 업무(조건 밖)');
    expect(screen.getByText('조건에 맞는 업무 1개')).toBeInTheDocument();
  });

  it('says when the tree was cut at the response limit', async () => {
    await openTree({ options: { treeLimit: 3 } });

    expect(screen.getByText('업무가 많아 트리의 앞부분 2,000개만 보입니다. 필터로 범위를 좁히세요.')).toBeInTheDocument();
  });

  it('virtualises a large tree: aria-rowcount counts every row, End reaches the last one, rendered on demand', async () => {
    const many = Array.from({ length: 300 }, (_, index) =>
      taskListItem({ id: id(2000 + index), title: `업무 ${index + 1}` }),
    );
    const { grid, user } = await openTree({ tasks: many });

    expect(grid).toHaveAttribute('aria-rowcount', '301');
    expect(dataRows(grid).length).toBeLessThan(100);
    await focusRow(user, rowOf(grid, '업무 1'));

    await user.keyboard('{End}');

    const last = rowOf(grid, '업무 300');
    expect(last).toHaveFocus();
    expect(last).toHaveAttribute('aria-rowindex', '301');
    expect(last).toHaveAttribute('aria-posinset', '300');
    expect(last).toHaveAttribute('aria-setsize', '300');
  });

  it('hides the spacer rows from assistive technology: only the header and the task rows are rows', async () => {
    const { grid, user } = await openTree({ tasks: manyTasks(300) });

    // The window at the top, one spacer for the rows below it.
    expect(spacerRows(grid)).toHaveLength(1);
    expect(spacerRows(grid)[0]).toHaveAttribute('aria-hidden', 'true');
    await focusRow(user, rowOf(grid, '업무 1'));
    await user.keyboard('{End}');
    // The window at the bottom, one spacer for the rows above it.
    expect(spacerRows(grid)).toHaveLength(1);
    expect(renderedIndexes(grid).at(-1)).toBe(299);
    for (const spacer of spacerRows(grid)) {
      expect(spacer).toHaveAttribute('aria-hidden', 'true');
      expect(spacer.querySelectorAll('[role="gridcell"], th')).toHaveLength(0);
    }
    expect(within(grid).getAllByRole('row')).toHaveLength(1 + dataRows(grid).length);
  });

  it('keeps the focused row rendered and focused when it is scrolled out of the window, between two spacers', async () => {
    const { grid, user } = await openTree({ tasks: manyTasks(300) });
    await focusRow(user, rowOf(grid, '업무 1'));
    const first = rowOf(grid, '업무 1');

    scrollTo(scrollerOf(grid), 200 * TREE_ROW_HEIGHT);

    await waitFor(() => expect(renderedIndexes(grid)).toContain(200));
    expect(rowOf(grid, '업무 1')).toBe(first);
    expect(document.activeElement).toBe(first);
    expect(first.tabIndex).toBe(0);
    expect(renderedIndexes(grid)).not.toContain(100);
    // Row 0, a spacer for the rows 1… before the window, the window, a spacer for the rest.
    expect(spacerRows(grid)).toHaveLength(2);
    // The keys go on from the focused row (scrolled back to it).
    await user.keyboard('{ArrowDown}');
    expect(rowOf(grid, '업무 2')).toHaveFocus();
  });
});

describe('task treegrid: the rendered rows always cover the scroll box (virtualisation, R1)', () => {
  const setupObserver = window.ResizeObserver;

  beforeEach(async () => {
    await changeLanguage('ko');
  });

  afterEach(() => {
    window.ResizeObserver = setupObserver;
    Reflect.deleteProperty(HTMLElement.prototype, 'clientHeight');
  });

  it('measures the box again when the data grows without a remount (a few rows first, then hundreds)', async () => {
    // As in a browser: the box is as tall as its header and rows, up to its maximum (720 px).
    stubScrollerHeight((scroller) => {
      const count = Number(scroller.querySelector('[role="treegrid"]')?.getAttribute('aria-rowcount') ?? 1) - 1;
      return Math.min(720, 40 + count * TREE_ROW_HEIGHT);
    });
    const { fake, grid, queryClient } = await openTree({ tasks: manyTasks(1) });
    expect(scrollerOf(grid).clientHeight).toBe(84);

    fake.tasks.push(...manyTasks(299, 1));
    await act(() => queryClient.invalidateQueries());

    await waitFor(() => expect(grid).toHaveAttribute('aria-rowcount', '301'));
    // The same grid (not mounted again), now in a full box: every row the box shows is rendered.
    expect(screen.getByRole('treegrid', { name: '업무 트리' })).toBe(grid);
    expect(scrollerOf(grid).clientHeight).toBe(720);
    expect(renderedIndexes(grid)).toEqual(expect.arrayContaining(shownIndexes(0, 720, 300)));
    expect(shownIndexes(0, 720, 300)).toHaveLength(16);

    // Anywhere in the list, a row partly scrolled out at the top included.
    const top = 120 * TREE_ROW_HEIGHT + 30;
    scrollTo(scrollerOf(grid), top);
    await waitFor(() => expect(renderedIndexes(grid)).toEqual(expect.arrayContaining(shownIndexes(top, 720, 300))));
  });

  it('measures the box again when it changes size with the same rows (the ResizeObserver reports it)', async () => {
    const resize = reportingResizeObserver();
    window.ResizeObserver = resize.ResizeObserver;
    let box = 260;
    stubScrollerHeight(() => box);
    const { grid } = await openTree({ tasks: manyTasks(300) });
    expect(renderedIndexes(grid)).toEqual(expect.arrayContaining(shownIndexes(0, 260, 300)));
    const before = dataRows(grid).length;

    // The window grows (or the layout around the box changes): no row came or went.
    box = 720;
    resize.report(scrollerOf(grid));

    expect(renderedIndexes(grid)).toEqual(expect.arrayContaining(shownIndexes(0, 720, 300)));
    expect(dataRows(grid).length).toBeGreaterThan(before);
  });

  it('renders the grid again only when the scroll reaches another row, not for every pixel (R3)', async () => {
    stubScrollerHeight(() => 720);
    const { grid } = await openTree({ tasks: manyTasks(300) });
    const scroller = scrollerOf(grid);
    // The window's first row (row 0 stays rendered: it holds the tab stop), `OVERSCAN_ROWS` (8) above the top one.
    const windowStart = () => renderedIndexes(grid).filter((index) => index > 0)[0];
    scrollTo(scroller, 50 * TREE_ROW_HEIGHT);
    await waitFor(() => expect(windowStart()).toBe(50 - 8));
    // React may call a component once more after a state change before it bails out on an equal state.
    scrollTo(scroller, 50 * TREE_ROW_HEIGHT + 5);
    scrollTo(scroller, 50 * TREE_ROW_HEIGHT + 10);
    const renders = gridRenders.count;

    scrollTo(scroller, 50 * TREE_ROW_HEIGHT + 20);
    scrollTo(scroller, 50 * TREE_ROW_HEIGHT + 43);

    expect(gridRenders.count).toBe(renders);
    scrollTo(scroller, 51 * TREE_ROW_HEIGHT);
    expect(gridRenders.count).toBeGreaterThan(renders);
    expect(windowStart()).toBe(51 - 8);
  });
});

describe('task treegrid in English', () => {
  beforeEach(async () => {
    await changeLanguage('en');
  });

  it('translates the grid, its instructions and the row controls', async () => {
    const { grid } = await openTree({ account: { ...USER, locale: 'en' } });

    expect(within(grid).getAllByRole('columnheader').map((header) => header.textContent)).toEqual([
      'WBS code',
      'Title',
      'Status',
      'Assignee',
      'Priority',
      'Start date',
      'Due date',
      'Progress',
    ]);
    expect(grid).toHaveAccessibleDescription(/Up and Down arrows move between rows/);
    expect(rowOf(grid, '출시 준비')).toHaveTextContent('1 of 3 done');
    expect(within(rowOf(grid, '디자인')).getByRole('button', { name: 'Collapse 디자인' })).toBeInTheDocument();
    expect(within(rowOf(grid, '빌드')).getByRole('button', { name: 'Row menu of 빌드' })).toBeInTheDocument();
  });
});
