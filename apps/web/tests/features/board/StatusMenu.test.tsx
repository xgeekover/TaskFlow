import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import type { components } from '@/api/generated/schema';
import { changeLanguage } from '@/i18n/i18n';

import { installFakeApi, json } from '../../support/fake-api';
import { type FakeTasksOptions, installTasks } from '../../support/fake-tasks';
import {
  meAsProjectMember,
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
import { renderRoute } from '../../test-utils';

type Project = components['schemas']['Project'];
type TaskListItem = components['schemas']['TaskListItem'];

/**
 * Every Mantine `Menu` that is mounted right now, wherever it is on the page. A closed Mantine menu leaves no element
 * of its own in the document (its dropdown is rendered only while open), so what a menu per card costs — the floating
 * position, three document listeners for "click outside", the portal and transition of its dropdown (D-085 F-1:
 * 2,000 of them on a full board) — is seen by counting the mounted menus, not in the DOM.
 */
const menus = vi.hoisted(() => ({ live: 0 }));

vi.mock('@mantine/core', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@mantine/core')>();
  const { createElement, useLayoutEffect } = await import('react');
  function CountedMenu(props: import('@mantine/core').MenuProps) {
    useLayoutEffect(() => {
      menus.live += 1;
      return () => {
        menus.live -= 1;
      };
    }, []);
    return createElement(actual.Menu, props);
  }
  return { ...actual, Menu: Object.assign(CountedMenu, actual.Menu) };
});

const BOARD = `/projects/${PROJECT_ID}/board`;
const COLUMNS = ['todo', 'doing', 'done', 'cancelled'] as const;
const CARDS_PER_COLUMN = 10;
const CARDS = COLUMNS.length * CARDS_PER_COLUMN;
/** Whatever a menu leaves in the document while it is open: the dropdown, its items. */
const MENU_ELEMENTS =
  '[role="menu"], [role="menuitem"], [role="menuitemradio"], [data-menu-dropdown], [data-menu-item]';

/** Ten cards in each of the four columns, titled "카드 <column>-<n>". */
function manyTasks(): TaskListItem[] {
  return COLUMNS.flatMap((key, column) =>
    Array.from({ length: CARDS_PER_COLUMN }, (_, index) =>
      taskListItem({
        id: `0192f5d0-0000-7000-8000-0000000007${column}${index}`,
        title: `카드 ${column + 1}-${index + 1}`,
        statusId: STATUS_IDS[key],
        status: statusRef(key),
        version: 1,
      }),
    ),
  );
}

async function openBoard({ shown = project(), ...options }: FakeTasksOptions & { shown?: Project } = {}) {
  const api = installFakeApi({ user: USER, workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
  api.on('GET', '/projects/:projectId', json(shown));
  api.on('GET', '/projects/:projectId/members', json({ items: [meAsProjectMember(), projectMember(), VIEWER_MEMBER] }));
  const fake = installTasks(api, { tasks: manyTasks(), ...options });
  const view = renderRoute(BOARD);
  await screen.findByRole('heading', { level: 1, name: '칸반 보드' });
  await screen.findByRole('region', { name: '보드 열' });
  return { api, fake, ...view, user: userEvent.setup() };
}

/** The menus the page has without any card (header, filters): what a board's cards must not add to. */
async function menusWithoutCards(): Promise<number> {
  const { unmount } = await openBoard({ tasks: [] });
  expect(screen.getAllByText('카드 없음')).toHaveLength(COLUMNS.length);
  const count = menus.live;
  unmount();
  return count;
}

function column(name: string): HTMLElement {
  return within(screen.getByRole('region', { name: '보드 열' })).getByRole('region', { name });
}

/** Looked up each time: the button is a new element once its menu has been created. */
function statusButton(title: string): HTMLElement {
  return screen.getByRole('button', { name: `'${title}' 상태 변경` });
}

function menuElements(): Element[] {
  return Array.from(document.querySelectorAll(MENU_ELEMENTS));
}

function liveRegion(): HTMLElement {
  const region = document.querySelector('[aria-live="polite"]');
  if (!(region instanceof HTMLElement)) {
    throw new Error('No polite live region');
  }
  return region;
}

describe('status menus are created on first open (P8-T10, D-085 F-1)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('creates no menu for a card until it is opened, and one when it is', async () => {
    const outside = await menusWithoutCards();
    const { user } = await openBoard();

    expect(screen.getAllByRole('button', { name: /^'카드 \d-\d+' 상태 변경$/ })).toHaveLength(CARDS);
    expect(menuElements()).toHaveLength(0);
    expect(menus.live).toBe(outside);

    await user.click(statusButton('카드 1-1'));
    expect(await screen.findByRole('menu')).toBeInTheDocument();
    expect(menus.live).toBe(outside + 1);
  });

  it('keeps the button semantics before the first open: a collapsed menu button, controlling nothing', async () => {
    const { user } = await openBoard();

    const before = statusButton('카드 1-1');
    expect(before).toHaveAttribute('aria-haspopup', 'menu');
    expect(before).toHaveAttribute('aria-expanded', 'false');
    expect(before).not.toHaveAttribute('aria-controls');
    expect(before).toHaveTextContent('상태 변경');

    await user.click(before);
    const menu = await screen.findByRole('menu');
    const opened = statusButton('카드 1-1');
    expect(opened).toHaveAttribute('aria-expanded', 'true');
    expect(opened).toHaveAttribute('aria-controls', menu.id);
    expect(menu).toHaveAttribute('aria-labelledby', opened.id);
  });

  it('opens on the first click on the current status, closes with Esc back to the button, opens again', async () => {
    const outside = await menusWithoutCards();
    const { user } = await openBoard();

    await user.click(statusButton('카드 2-3'));
    const menu = await screen.findByRole('menu');
    const current = within(menu).getByRole('menuitemradio', { name: '진행 중' });
    expect(current).toHaveAttribute('aria-checked', 'true');
    await waitFor(() => expect(current).toHaveFocus());
    // While it is open the board marks nothing (no rules), and only this card has a menu.
    expect(within(menu).getAllByRole('menuitemradio').map((item) => item.textContent)).toEqual([
      '할 일',
      '진행 중',
      '완료',
      '취소',
    ]);

    await user.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('menu')).not.toBeInTheDocument());
    await waitFor(() => expect(statusButton('카드 2-3')).toHaveFocus());
    expect(statusButton('카드 2-3')).toHaveAttribute('aria-expanded', 'false');

    await user.click(statusButton('카드 2-3'));
    const again = await screen.findByRole('menu');
    await waitFor(() => expect(within(again).getByRole('menuitemradio', { name: '진행 중' })).toHaveFocus());
    // Reopened, not created again: still one menu for the one card that was opened.
    expect(menus.live).toBe(outside + 1);
    await user.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('menu')).not.toBeInTheDocument());
  });

  it('opens on the first Enter or Space, moves with the arrows, Esc puts the focus back on the button', async () => {
    const { user } = await openBoard();

    within(column('할 일')).getByRole('link', { name: '카드 1-1' }).focus();
    await user.tab();
    expect(statusButton('카드 1-1')).toHaveFocus();
    expect(menuElements()).toHaveLength(0);
    await user.keyboard('{Enter}');
    const menu = await screen.findByRole('menu');
    await waitFor(() => expect(within(menu).getByRole('menuitemradio', { name: '할 일' })).toHaveFocus());
    await user.keyboard('{ArrowDown}');
    expect(within(menu).getByRole('menuitemradio', { name: '진행 중' })).toHaveFocus();
    await user.keyboard('{ArrowDown}');
    expect(within(menu).getByRole('menuitemradio', { name: '완료' })).toHaveFocus();
    await user.keyboard('{ArrowUp}');
    expect(within(menu).getByRole('menuitemradio', { name: '진행 중' })).toHaveFocus();
    await user.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('menu')).not.toBeInTheDocument());
    await waitFor(() => expect(statusButton('카드 1-1')).toHaveFocus());

    // Space as the very first key on another card's button.
    within(column('완료')).getByRole('link', { name: '카드 3-2' }).focus();
    await user.tab();
    expect(statusButton('카드 3-2')).toHaveFocus();
    await user.keyboard(' ');
    const other = await screen.findByRole('menu');
    expect(other).toHaveAttribute('aria-labelledby', statusButton('카드 3-2').id);
    await waitFor(() => expect(within(other).getByRole('menuitemradio', { name: '완료' })).toHaveFocus());
    await user.keyboard('{Escape}');
    await waitFor(() => expect(statusButton('카드 3-2')).toHaveFocus());
  });

  it('keeps the ↓ move when the menu repeats its first focus late (DEF-20261114-01)', async () => {
    const { user } = await openBoard();
    within(column('할 일')).getByRole('link', { name: '카드 1-1' }).focus();
    await user.tab();
    const button = statusButton('카드 1-1');
    expect(button).toHaveFocus();
    // Mantine's focus trap puts the focus on `[data-autofocus]` — the current status — from two separate timers once
    // the menu opens (when its dropdown attaches, and when the trap turns active). On a loaded machine a fast arrow key
    // can come between the two. The test holds every timer from the opening on and runs them one by one in their
    // order, as the browser's event loop does, with the arrow key right after the first focus. (Vitest's fake clock
    // cannot: it fires all timers due at the same moment together.) The keys go in by `fireEvent`, as `user-event`
    // waits on a timer of its own.
    const held = new Map<number, () => void>();
    let nextId = 0;
    const realClearTimeout = globalThis.clearTimeout;
    const setTimeoutSpy = vi.spyOn(globalThis, 'setTimeout').mockImplementation(((handler: TimerHandler) => {
      nextId += 1;
      if (typeof handler === 'function') {
        held.set(nextId, handler as () => void);
      }
      return nextId;
    }) as unknown as typeof setTimeout);
    const clearTimeoutSpy = vi.spyOn(globalThis, 'clearTimeout').mockImplementation((id) => {
      if (typeof id === 'number' && held.delete(id)) {
        return;
      }
      realClearTimeout(id);
    });
    /** Runs the oldest held timer; `false` when none is left. */
    const runOne = (): boolean => {
      const first = held.entries().next();
      if (first.done) {
        return false;
      }
      held.delete(first.value[0]);
      act(() => {
        first.value[1]();
      });
      return true;
    };
    try {
      // Enter on a button: the key, and the click the browser makes of it.
      fireEvent.keyDown(button, { key: 'Enter', code: 'Enter' });
      fireEvent.click(button);
      fireEvent.keyUp(document.activeElement ?? button, { key: 'Enter', code: 'Enter' });
      const menu = screen.getByRole('menu');
      const current = within(menu).getByRole('menuitemradio', { name: '할 일' });
      const next = within(menu).getByRole('menuitemradio', { name: '진행 중' });
      for (let step = 0; step < 50 && document.activeElement !== current && runOne(); step += 1) {
        // until the first focus
      }
      expect(current).toHaveFocus();
      expect(held.size, 'a timer of the opening is still to come after the first focus').toBeGreaterThan(0);
      fireEvent.keyDown(current, { key: 'ArrowDown', code: 'ArrowDown' });
      fireEvent.keyUp(next, { key: 'ArrowDown', code: 'ArrowDown' });
      expect(next).toHaveFocus();
      for (let step = 0; step < 50 && runOne(); step += 1) {
        // the rest of the opening's timers
      }
      expect(next, 'the ↓ move is not undone').toHaveFocus();
      expect(current).toHaveAttribute('aria-checked', 'true');
    } finally {
      setTimeoutSpy.mockRestore();
      clearTimeoutSpy.mockRestore();
      for (let step = 0; step < 50 && runOne(); step += 1) {
        // nothing held is left behind
      }
    }

    // The next opening starts from the current status again, not from where the focus was.
    await user.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('menu')).not.toBeInTheDocument());
    await waitFor(() => expect(statusButton('카드 1-1')).toHaveFocus());
    await user.keyboard('{Enter}');
    const again = await screen.findByRole('menu');
    await waitFor(() => expect(within(again).getByRole('menuitemradio', { name: '할 일' })).toHaveFocus());
    await user.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('menu')).not.toBeInTheDocument());
  });

  it('changes the status from a menu opened for the first time, and the moved card opens its menu again', async () => {
    const { api, user } = await openBoard();

    await user.click(statusButton('카드 1-1'));
    await user.click(await screen.findByRole('menuitemradio', { name: '진행 중' }));

    await waitFor(() => expect(liveRegion()).toHaveTextContent("'진행 중'으로 이동했습니다"));
    expect(api.callsTo('PATCH', '/tasks/:taskId/status').map((call) => call.body)).toEqual([
      { statusId: STATUS_IDS.doing, version: 1 },
    ]);
    expect(within(column('진행 중')).getByRole('link', { name: '카드 1-1' })).toBeInTheDocument();
    expect(column('할 일')).toHaveTextContent(`${CARDS_PER_COLUMN - 1}개`);
    await waitFor(() => expect(statusButton('카드 1-1')).toHaveFocus());

    await user.keyboard('{Enter}');
    const menu = await screen.findByRole('menu');
    const current = within(menu).getByRole('menuitemradio', { name: '진행 중' });
    expect(current).toHaveAttribute('aria-checked', 'true');
    await waitFor(() => expect(current).toHaveFocus());
    await user.keyboard('{ArrowDown}{Enter}');

    await waitFor(() => expect(liveRegion()).toHaveTextContent("'완료'로 이동했습니다"));
    expect(within(column('완료')).getByRole('link', { name: '카드 1-1' })).toBeInTheDocument();
    expect(api.callsTo('PATCH', '/tasks/:taskId/status')).toHaveLength(2);
  });

  it('marks the columns the rules forbid while a first-opened menu is open (FR-068)', async () => {
    const { user } = await openBoard({
      enforceTransitions: true,
      transitions: [{ fromStatusId: STATUS_IDS.todo, toStatusId: STATUS_IDS.doing }],
    });

    await user.click(statusButton('카드 1-1'));
    const menu = await screen.findByRole('menu');
    expect(within(menu).getByRole('menuitemradio', { name: '완료 (이동 불가)' })).toBeInTheDocument();
    expect(column('완료')).toHaveTextContent('이동 불가');
    expect(column('진행 중')).not.toHaveTextContent('이동 불가');

    await user.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('menu')).not.toBeInTheDocument());
    expect(column('완료')).not.toHaveTextContent('이동 불가');
  });

  it('creates no menu for a VIEWER, nor for a card whose move is on its way', async () => {
    const outside = await menusWithoutCards();
    const viewer = await openBoard({ shown: project({ myRole: 'VIEWER' }) });

    expect(statusButton('카드 1-1')).toBeDisabled();
    await viewer.user.click(statusButton('카드 1-1'));
    expect(menuElements()).toHaveLength(0);
    expect(menus.live).toBe(outside);
    viewer.unmount();

    const { fake, user } = await openBoard();
    const release = fake.hold();
    await user.click(statusButton('카드 1-1'));
    await user.click(await screen.findByRole('menuitemradio', { name: '완료' }));
    await waitFor(() => expect(within(column('완료')).getByRole('link', { name: '카드 1-1' })).toBeInTheDocument());
    expect(statusButton('카드 1-1')).toHaveAttribute('aria-disabled', 'true');
    await user.click(statusButton('카드 1-1'));
    expect(menuElements()).toHaveLength(0);
    // The moved card is a new card in its new column: no menu until it is opened.
    expect(menus.live).toBe(outside);

    release();
    await waitFor(() => expect(statusButton('카드 1-1')).not.toHaveAttribute('aria-disabled'));
    await user.click(statusButton('카드 1-1'));
    expect(await screen.findByRole('menu')).toBeInTheDocument();
  });

  it('leaves dragging as it was: the button never starts a drag, opened or not, and the card still drags', async () => {
    const { api, user } = await openBoard();
    const MOUSE = { pointerId: 1, pointerType: 'mouse', button: 0 } as const;
    const pointAt = (element: HTMLElement) =>
      Object.defineProperty(document, 'elementsFromPoint', { configurable: true, value: vi.fn(() => [element]) });

    try {
      await user.click(statusButton('카드 1-2'));
      await screen.findByRole('menu');
      await user.keyboard('{Escape}');
      await waitFor(() => expect(screen.queryByRole('menu')).not.toBeInTheDocument());

      const item = within(column('할 일'))
        .getAllByRole('listitem')
        .find((candidate) => within(candidate).queryByRole('link', { name: '카드 1-2' }));
      if (!item) {
        throw new Error('No card 카드 1-2');
      }
      pointAt(column('진행 중'));
      for (const title of ['카드 1-2', '카드 1-3']) {
        const card = within(column('할 일'))
          .getAllByRole('listitem')
          .find((candidate) => within(candidate).queryByRole('link', { name: title }));
        if (!card) {
          throw new Error(`No card ${title}`);
        }
        fireEvent.pointerDown(statusButton(title), { ...MOUSE, clientX: 10, clientY: 10 });
        fireEvent.pointerMove(card, { ...MOUSE, clientX: 60, clientY: 10 });
        fireEvent.pointerUp(card, { ...MOUSE, clientX: 60, clientY: 10 });
      }
      await new Promise((resolve) => setTimeout(resolve, 50));
      expect(api.callsTo('PATCH', '/tasks/:taskId/status')).toHaveLength(0);

      // The card whose menu was created still drags by its body.
      fireEvent.pointerDown(within(item).getByText(/^담당자:/), { ...MOUSE, clientX: 10, clientY: 10 });
      fireEvent.pointerMove(item, { ...MOUSE, clientX: 40, clientY: 14 });
      fireEvent.pointerUp(item, { ...MOUSE, clientX: 40, clientY: 14 });
      await waitFor(() => expect(liveRegion()).toHaveTextContent("'진행 중'으로 이동했습니다"));
      expect(api.callsTo('PATCH', '/tasks/:taskId/status').map((call) => call.body)).toEqual([
        { statusId: STATUS_IDS.doing, version: 1 },
      ]);
    } finally {
      Reflect.deleteProperty(document, 'elementsFromPoint');
    }
  });
});
