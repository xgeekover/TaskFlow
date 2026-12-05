import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import { wikiKeys } from '@/features/wiki/api';
import { changeLanguage } from '@/i18n/i18n';
import koCommon from '@/i18n/ko/common.json';

import { installFakeApi, json } from '../../support/fake-api';
import { PERSONAL_WORKSPACE, teamWorkspace, USER } from '../../support/fixtures';
import { installWiki, OTHER, wikiPage, wikiPageId } from '../../support/fake-wiki';
import { renderRoute } from '../../test-utils';

type Role = 'OWNER' | 'ADMIN' | 'MEMBER';

const DESIGN = wikiPage({ id: wikiPageId(1), title: '설계', position: 0 });
const API_DOC = wikiPage({ id: wikiPageId(11), title: 'API', parentId: DESIGN.id, position: 0 });
const SCREENS = wikiPage({ id: wikiPageId(12), title: '화면', parentId: DESIGN.id, position: 1 });
const TREE_VIEW = wikiPage({ id: wikiPageId(121), title: '트리 보기', parentId: SCREENS.id, position: 0 });
const MINUTES = wikiPage({ id: wikiPageId(2), title: '회의록', position: 1, createdBy: OTHER });
const ONBOARDING = wikiPage({ id: wikiPageId(3), title: '온보딩', position: 2 });
const PAGES = [DESIGN, MINUTES, ONBOARDING, API_DOC, SCREENS, TREE_VIEW];

function setup({ role = 'MEMBER', user = USER }: { role?: Role; user?: typeof USER } = {}) {
  const workspace = teamWorkspace({ myRole: role });
  const api = installFakeApi({ user, workspaces: [PERSONAL_WORKSPACE, workspace] });
  api.on('GET', '/workspaces/:workspaceId', json(workspace));
  const wiki = installWiki(api, workspace.id, PAGES);
  return { api, wiki, base: `/workspaces/${workspace.id}/wiki` };
}

const tree = () => screen.getByRole('tree', { name: '위키 페이지' });
const item = (name: string) => within(tree()).getByRole('treeitem', { name });
/** The items' accessible names (each is labelled by its title only, not by its children's). */
const itemNames = () =>
  within(tree())
    .getAllByRole('treeitem')
    .map((element) => document.getElementById(element.getAttribute('aria-labelledby') ?? '')?.textContent);

async function openWiki(path = '') {
  const env = setup();
  const view = renderRoute(`${env.base}${path}`);
  await screen.findByRole('tree', { name: '위키 페이지' });
  return { ...env, ...view, user: userEvent.setup() };
}

function focus(element: HTMLElement) {
  act(() => element.focus());
}

const searchBox = () => screen.getByRole('searchbox', { name: '제목으로 좁히기' });

/** Opens the item's actions menu by keyboard and waits for its first item to take the focus. */
async function openMenuOf(user: ReturnType<typeof userEvent.setup>, name: string) {
  focus(item(name));
  await user.keyboard('{Shift>}{F10}{/Shift}');
  await waitFor(() => expect(screen.getByRole('menuitem', { name: '하위 페이지 추가' })).toHaveFocus());
}

/** Opens the trash dialog of an item from its actions menu (the last menu item for a page I created). */
async function openTrashDialog(user: ReturnType<typeof userEvent.setup>, name: string) {
  await openMenuOf(user, name);
  await user.keyboard('{End}{Enter}');
  return screen.findByRole('dialog', { name: '휴지통으로 보낼까요?' });
}

/** Observers still watching; every test ends with none (afterEach), also one that failed before its `stop()`. */
const watchers = new Set<MutationObserver>();

/**
 * Whether a heading with this text was ever put on the screen while watching — a flash counts too: the nodes each
 * mutation added are inspected themselves (an h1 added and removed again before the observer ran is still in its
 * records), as are changed texts inside an h1.
 */
function watchHeading(text: string) {
  let seen = false;
  const isHeading = (node: Node | null) => node instanceof HTMLHeadingElement && node.tagName === 'H1' && node.textContent === text;
  const within = (node: Node) =>
    isHeading(node) || (node instanceof Element && [...node.querySelectorAll('h1')].some((heading) => isHeading(heading)));
  const check = (records: readonly MutationRecord[]) => {
    for (const record of records) {
      if (
        [...record.addedNodes].some(within) ||
        (record.type === 'characterData' && isHeading(record.target.parentElement?.closest('h1') ?? null))
      ) {
        seen = true;
      }
    }
    if (within(document.body)) {
      seen = true;
    }
  };
  const observer = new MutationObserver(check);
  observer.observe(document.body, { childList: true, subtree: true, characterData: true });
  watchers.add(observer);
  check([]);
  return {
    seen: () => {
      check(observer.takeRecords());
      return seen;
    },
    stop: () => {
      observer.disconnect();
      watchers.delete(observer);
    },
  };
}

beforeEach(async () => {
  await changeLanguage('ko');
});

afterEach(() => {
  watchers.forEach((observer) => observer.disconnect());
  watchers.clear();
});

describe('WikiTree — the APG tree view (FR-366, AC-368)', () => {
  it('is a named role=tree whose items carry aria-level, aria-setsize, aria-posinset and aria-expanded', async () => {
    renderRoute(`${setup().base}/pages/${TREE_VIEW.id}`);
    await screen.findByRole('heading', { level: 1, name: '트리 보기' });
    const roots = [item('설계'), item('회의록'), item('온보딩')];
    roots.forEach((root, index) => {
      expect(root).toHaveAttribute('aria-level', '1');
      expect(root).toHaveAttribute('aria-setsize', '3');
      expect(root).toHaveAttribute('aria-posinset', String(index + 1));
    });
    // The open page's ancestors are expanded; leaves carry no aria-expanded.
    expect(item('설계')).toHaveAttribute('aria-expanded', 'true');
    expect(item('회의록')).not.toHaveAttribute('aria-expanded');
    expect(item('API')).toHaveAttribute('aria-level', '2');
    expect(item('화면')).toHaveAttribute('aria-posinset', '2');
    expect(item('화면')).toHaveAttribute('aria-setsize', '2');
    expect(item('트리 보기')).toHaveAttribute('aria-level', '3');
    expect(item('트리 보기')).toHaveAttribute('aria-current', 'page');
    expect(item('설계')).not.toHaveAttribute('aria-current');
    // APG single selection: only the open page is the selected item; the others carry no aria-selected at all.
    expect(item('트리 보기')).toHaveAttribute('aria-selected', 'true');
    expect(within(tree()).getAllByRole('treeitem').filter((element) => element.hasAttribute('aria-selected'))).toEqual([
      item('트리 보기'),
    ]);
    // Children sit in role=group, beside their parent's treeitem (not inside it: a treeitem's visible text is its own
    // title only — axe label-content-name-mismatch, W14); one item is in the Tab order (the open page).
    expect(item('설계').querySelector('[role="group"]')).toBeNull();
    expect(item('설계').closest('li')).toHaveAttribute('role', 'none');
    expect(item('설계').textContent).toBe('설계');
    expect(within(item('설계').closest('li')!).getAllByRole('group')).toHaveLength(2);
    expect(within(tree()).getAllByRole('treeitem').filter((element) => element.tabIndex === 0)).toEqual([item('트리 보기')]);
  });

  it('walks with Up, Down, Home, End, Right and Left, and opens with Enter, as the APG describes', async () => {
    const { user, router } = await openWiki();
    expect(item('설계')).toHaveAttribute('tabindex', '0');
    expect(item('설계')).toHaveAttribute('aria-expanded', 'false');
    focus(item('설계'));

    await user.keyboard('{ArrowDown}');
    expect(item('회의록')).toHaveFocus();
    await user.keyboard('{End}');
    expect(item('온보딩')).toHaveFocus();
    await user.keyboard('{ArrowDown}');
    expect(item('온보딩')).toHaveFocus();
    await user.keyboard('{Home}');
    expect(item('설계')).toHaveFocus();
    await user.keyboard('{ArrowUp}');
    expect(item('설계')).toHaveFocus();

    // Right: a closed parent opens (the focus stays), an open one moves to its first child; a leaf does nothing.
    await user.keyboard('{ArrowRight}');
    expect(item('설계')).toHaveAttribute('aria-expanded', 'true');
    expect(item('설계')).toHaveFocus();
    await user.keyboard('{ArrowRight}');
    expect(item('API')).toHaveFocus();
    await user.keyboard('{ArrowRight}');
    expect(item('API')).toHaveFocus();
    await user.keyboard('{ArrowDown}{ArrowRight}{ArrowRight}');
    expect(item('트리 보기')).toHaveFocus();
    // Left: a child moves to its parent, an open parent closes, a closed root stays.
    await user.keyboard('{ArrowLeft}');
    expect(item('화면')).toHaveFocus();
    await user.keyboard('{ArrowLeft}');
    expect(item('화면')).toHaveAttribute('aria-expanded', 'false');
    expect(item('화면')).toHaveFocus();
    await user.keyboard('{ArrowLeft}');
    expect(item('설계')).toHaveFocus();
    await user.keyboard('{ArrowLeft}');
    expect(item('설계')).toHaveAttribute('aria-expanded', 'false');
    await user.keyboard('{ArrowLeft}');
    expect(item('설계')).toHaveFocus();

    // Roving tabindex: only the focused item is in the Tab order.
    await user.keyboard('{ArrowDown}');
    expect(within(tree()).getAllByRole('treeitem').filter((element) => element.tabIndex === 0)).toEqual([item('회의록')]);

    await user.keyboard('{Enter}');
    expect(await screen.findByRole('heading', { level: 1, name: '회의록' })).toBeInTheDocument();
    expect(router.state.location.pathname).toMatch(new RegExp(`/wiki/pages/${MINUTES.id}$`));
    await waitFor(() => expect(item('회의록')).toHaveAttribute('aria-current', 'page'));
  });

  it('creates a root page and a child page by keyboard alone, with the server title rules', async () => {
    const { user, api } = await openWiki();
    const newPage = screen.getByRole('button', { name: '새 페이지' });
    focus(newPage);
    await user.keyboard('{Enter}');
    const input = await screen.findByRole('textbox', { name: '새 페이지 제목' });
    await waitFor(() => expect(input).toHaveFocus());

    // Blank (spaces only) is refused on the screen, like the server would (FR-350) — nothing is sent.
    await user.keyboard('   {Enter}');
    expect(await screen.findByText('제목을 입력하세요.')).toBeInTheDocument();
    expect(api.callsTo('POST', '/workspaces/:workspaceId/wiki/pages')).toHaveLength(0);

    await user.clear(input);
    await user.keyboard('  새 안내서 {Enter}');
    await waitFor(() => expect(item('새 안내서')).toHaveFocus());
    expect(api.callsTo('POST', '/workspaces/:workspaceId/wiki/pages').map((call) => call.body)).toEqual([
      { title: '새 안내서' },
    ]);
    expect(item('새 안내서')).toHaveAttribute('aria-posinset', '4');

    // A child page: Shift+F10 opens the item's actions menu; its first item adds a child page.
    focus(item('회의록'));
    await user.keyboard('{Shift>}{F10}{/Shift}');
    const menu = await screen.findByRole('menu');
    await waitFor(() => expect(within(menu).getByRole('menuitem', { name: '하위 페이지 추가' })).toHaveFocus());
    await user.keyboard('{Enter}');
    await waitFor(() => expect(screen.getByRole('textbox', { name: '새 페이지 제목' })).toHaveFocus());
    await user.keyboard('11월 회의{Enter}');
    await waitFor(() => expect(item('11월 회의')).toHaveFocus());
    expect(api.callsTo('POST', '/workspaces/:workspaceId/wiki/pages').at(-1)?.body).toEqual({
      title: '11월 회의',
      parentId: MINUTES.id,
    });
    expect(item('회의록')).toHaveAttribute('aria-expanded', 'true');
    expect(item('11월 회의')).toHaveAttribute('aria-level', '2');
  });

  it('Esc cancels a new page and returns the focus to the item', async () => {
    const { user, api } = await openWiki();
    focus(item('온보딩'));
    await user.keyboard('{Shift>}{F10}{/Shift}');
    await waitFor(() => expect(screen.getByRole('menuitem', { name: '하위 페이지 추가' })).toHaveFocus());
    await user.keyboard('{Enter}');
    await waitFor(() => expect(screen.getByRole('textbox', { name: '새 페이지 제목' })).toHaveFocus());
    await user.keyboard('버릴 제목{Escape}');
    await waitFor(() => expect(item('온보딩')).toHaveFocus());
    expect(screen.queryByRole('textbox', { name: '새 페이지 제목' })).not.toBeInTheDocument();
    expect(api.callsTo('POST', '/workspaces/:workspaceId/wiki/pages')).toHaveLength(0);

    // Esc in the menu closes it and the focus goes back to the item.
    await user.keyboard('{Shift>}{F10}{/Shift}');
    await screen.findByRole('menu');
    await user.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('menu')).not.toBeInTheDocument());
    await waitFor(() => expect(item('온보딩')).toHaveFocus());
  });

  it('renames by keyboard alone with the version it started from; a 409 reloads and the next save goes through', async () => {
    const { user, api, wiki } = await openWiki();
    focus(item('회의록'));
    await user.keyboard('{Shift>}{F10}{/Shift}');
    await waitFor(() => expect(screen.getByRole('menuitem', { name: '하위 페이지 추가' })).toHaveFocus());
    await user.keyboard('{ArrowDown}');
    expect(screen.getByRole('menuitem', { name: '이름 바꾸기' })).toHaveFocus();
    await user.keyboard('{Enter}');
    const input = await screen.findByRole('textbox', { name: "'회의록'의 새 제목" });
    await waitFor(() => expect(input).toHaveFocus());
    expect(input).toHaveValue('회의록');

    // Someone else renamed it meanwhile.
    wiki.bump('회의록');
    await user.clear(input);
    await user.keyboard(' 주간 회의록 {Enter}');
    expect(await screen.findByText(/다른 사람이 먼저 이 페이지를 바꿨습니다/)).toBeInTheDocument();
    expect(api.callsTo('PATCH', '/wiki/pages/:pageId').map((call) => call.body)).toEqual([
      { version: 0, title: '주간 회의록' },
    ]);
    expect(input).toHaveValue(' 주간 회의록 ');

    await user.keyboard('{Enter}');
    await waitFor(() => expect(item('주간 회의록')).toHaveFocus());
    expect(api.callsTo('PATCH', '/wiki/pages/:pageId').at(-1)?.body).toEqual({ version: 1, title: '주간 회의록' });
  });

  it('moves a page and its subtree to the trash by keyboard alone; a MEMBER sees it only on pages they created', async () => {
    const { user, api } = await openWiki();
    // Not my page (created by someone else) and I am a MEMBER: no "move to trash".
    focus(item('회의록'));
    await user.keyboard('{Shift>}{F10}{/Shift}');
    const others = await screen.findByRole('menu');
    expect(within(others).getAllByRole('menuitem').map((element) => element.textContent)).toEqual([
      '하위 페이지 추가',
      '이름 바꾸기',
      '이동…',
    ]);
    await user.keyboard('{Escape}');
    await waitFor(() => expect(item('회의록')).toHaveFocus());

    focus(item('설계'));
    await user.keyboard('{Shift>}{F10}{/Shift}');
    await waitFor(() => expect(screen.getByRole('menuitem', { name: '하위 페이지 추가' })).toHaveFocus());
    await user.keyboard('{End}');
    expect(screen.getByRole('menuitem', { name: '휴지통으로' })).toHaveFocus();
    await user.keyboard('{Enter}');
    const dialog = await screen.findByRole('dialog', { name: '휴지통으로 보낼까요?' });
    expect(dialog).toHaveTextContent("'설계' 페이지와 그 아래 페이지 3개를 함께 휴지통으로 보냅니다.");
    // A risky action: the cancel button has the first focus; Tab reaches the confirm button.
    await waitFor(() => expect(within(dialog).getByRole('button', { name: '취소' })).toHaveFocus());
    await user.tab();
    expect(within(dialog).getByRole('button', { name: '휴지통으로' })).toHaveFocus();
    await user.keyboard('{Enter}');

    await waitFor(() => expect(screen.queryByRole('treeitem', { name: '설계' })).not.toBeInTheDocument());
    expect(api.callsTo('POST', '/wiki/pages/:pageId/trash').map((call) => [call.path, call.body])).toEqual([
      [`/wiki/pages/${DESIGN.id}/trash`, { version: 0 }],
    ]);
    expect(screen.queryByRole('treeitem', { name: 'API' })).not.toBeInTheDocument();
    await waitFor(() => expect(item('회의록')).toHaveFocus());
    expect(item('회의록')).toHaveAttribute('aria-posinset', '1');
  });

  it('offers "move to trash" on every page to an ADMIN', async () => {
    const env = setup({ role: 'ADMIN' });
    renderRoute(env.base);
    await screen.findByRole('tree', { name: '위키 페이지' });
    const user = userEvent.setup();
    focus(item('회의록'));
    await user.keyboard('{Shift>}{F10}{/Shift}');
    expect(await screen.findByRole('menuitem', { name: '휴지통으로' })).toBeInTheDocument();
  });

  it('opens the same menu from the row\'s button for a pointer', async () => {
    const { user } = await openWiki();
    await user.click(within(item('온보딩')).getByRole('button', { name: "'온보딩' 동작" }));
    expect(await screen.findByRole('menuitem', { name: '이름 바꾸기' })).toBeInTheDocument();
  });

  it('narrows the tree with the title filter, keeping the ancestors of a match', async () => {
    const { user } = await openWiki();
    // The live region is there (empty) before the first count, so that count is announced too.
    const status = screen.getByRole('status');
    expect(status).toBeEmptyDOMElement();
    await user.type(screen.getByRole('searchbox', { name: '제목으로 좁히기' }), '트리');
    await waitFor(() => expect(within(tree()).getAllByRole('treeitem')).toHaveLength(3));
    expect(itemNames()).toEqual(['설계', '화면', '트리 보기']);
    expect(screen.getByRole('status')).toBe(status);
    expect(status).toHaveTextContent('1개 페이지가 맞습니다.');
    expect(item('설계')).toHaveAttribute('aria-setsize', '1');
    expect(item('설계')).toHaveAttribute('aria-expanded', 'true');

    await user.clear(screen.getByRole('searchbox', { name: '제목으로 좁히기' }));
    await user.type(screen.getByRole('searchbox', { name: '제목으로 좁히기' }), '없는 제목');
    expect(await screen.findByText('제목이 맞는 페이지가 없습니다.')).toBe(status);
    expect(screen.queryByRole('tree')).not.toBeInTheDocument();

    await user.clear(screen.getByRole('searchbox', { name: '제목으로 좁히기' }));
    await waitFor(() => expect(within(tree()).getAllByRole('treeitem')).toHaveLength(3));
    expect(item('설계')).toHaveAttribute('aria-expanded', 'false');
    expect(status).toBeEmptyDOMElement();
  });
});

describe('WikiTree — keys, the context menu and the draft row (FR-366)', () => {
  it('opens the actions menu with the context-menu key, and with a right-click instead of the browser\'s menu', async () => {
    const { user } = await openWiki();
    focus(item('온보딩'));
    await user.keyboard('{ContextMenu}');
    await waitFor(() => expect(screen.getByRole('menuitem', { name: '하위 페이지 추가' })).toHaveFocus());
    await user.keyboard('{Escape}');
    await waitFor(() => expect(item('온보딩')).toHaveFocus());

    // A right-click on a nested row opens that row's menu only, and the browser's menu is prevented.
    focus(item('설계'));
    await user.keyboard('{ArrowRight}');
    expect(fireEvent.contextMenu(within(item('API')).getByText('API'))).toBe(false);
    expect(await screen.findByRole('menu')).toBeInTheDocument();
    expect(within(item('API')).getByRole('button', { name: "'API' 동작" })).toHaveAttribute('aria-expanded', 'true');
    expect(within(item('설계')).getByRole('button', { name: "'설계' 동작" })).toHaveAttribute('aria-expanded', 'false');
    await user.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('menu')).not.toBeInTheDocument());

    // In the rename input the browser's own menu stays (paste …).
    await openMenuOf(user, '회의록');
    await user.keyboard('{ArrowDown}{Enter}');
    const input = await screen.findByRole('textbox', { name: "'회의록'의 새 제목" });
    expect(fireEvent.contextMenu(input)).toBe(true);
    expect(screen.queryByRole('menu')).not.toBeInTheDocument();
  });

  it('counts a new page\'s draft among its siblings and marks a parent expanded while its group shows', async () => {
    const { user } = await openWiki();
    // Under a page without children: its group shows the draft only, and it reads as expanded.
    expect(item('온보딩')).not.toHaveAttribute('aria-expanded');
    await openMenuOf(user, '온보딩');
    await user.keyboard('{Enter}');
    const childDraft = await within(tree()).findByRole('treeitem', { name: '새 페이지 제목' });
    expect(item('온보딩')).toHaveAttribute('aria-expanded', 'true');
    expect(childDraft).toHaveAttribute('aria-level', '2');
    expect(childDraft).toHaveAttribute('aria-setsize', '1');
    expect(childDraft).toHaveAttribute('aria-posinset', '1');
    expect(childDraft).not.toHaveAttribute('aria-selected');
    await user.keyboard('{Escape}');
    await waitFor(() => expect(item('온보딩')).toHaveFocus());
    expect(item('온보딩')).not.toHaveAttribute('aria-expanded');

    // At the root: the three pages and the draft are a set of four.
    await user.click(screen.getByRole('button', { name: '새 페이지' }));
    const rootDraft = await within(tree()).findByRole('treeitem', { name: '새 페이지 제목' });
    expect(rootDraft).toHaveAttribute('aria-posinset', '4');
    expect(rootDraft).toHaveAttribute('aria-setsize', '4');
    ['설계', '회의록', '온보딩'].forEach((name) => expect(item(name)).toHaveAttribute('aria-setsize', '4'));
  });

  it('a right-click on a new page\'s draft opens no menu — not the parent row\'s either (W8 review N3)', async () => {
    const { user } = await openWiki();
    await openMenuOf(user, '온보딩');
    await user.keyboard('{Enter}');
    const draft = await within(tree()).findByRole('treeitem', { name: '새 페이지 제목' });
    await waitFor(() => expect(screen.queryByRole('menu')).not.toBeInTheDocument());
    // On the draft's buttons and on the draft row itself; the browser's own menu stays.
    expect(fireEvent.contextMenu(within(draft).getByRole('button', { name: '취소' }))).toBe(true);
    expect(fireEvent.contextMenu(draft)).toBe(true);
    expect(screen.queryByRole('menu')).not.toBeInTheDocument();
    expect(within(item('온보딩')).getByRole('button', { name: "'온보딩' 동작" })).toHaveAttribute('aria-expanded', 'false');
    expect(screen.getByRole('textbox', { name: '새 페이지 제목' })).toBeInTheDocument();
  });

  it('keeps the focus in the search box when a page created under a filter shows up later', async () => {
    const { user, api } = await openWiki();
    await user.type(searchBox(), '트리');
    await user.click(screen.getByRole('button', { name: '새 페이지' }));
    await waitFor(() => expect(screen.getByRole('textbox', { name: '새 페이지 제목' })).toHaveFocus());
    await user.keyboard('Alpha{Enter}');
    await waitFor(() => expect(api.callsTo('POST', '/workspaces/:workspaceId/wiki/pages')).toHaveLength(1));
    // The filter hides the new page: the focus does not wait for its row, it goes back to the "New page" button.
    await waitFor(() => expect(screen.getByRole('button', { name: '새 페이지' })).toHaveFocus());
    expect(within(tree()).queryByRole('treeitem', { name: 'Alpha' })).not.toBeInTheDocument();

    await user.clear(searchBox());
    expect(await within(tree()).findByRole('treeitem', { name: 'Alpha' })).toBeInTheDocument();
    expect(searchBox()).toHaveFocus();
  });
});

describe('WikiTree — one tree for the wiki screens (the layout route)', () => {
  it('keeps its expanded branches, its filter and its rows while pages are opened and the trash is visited', async () => {
    const { user, router } = await openWiki();
    const treeElement = tree();
    focus(item('설계'));
    await user.keyboard('{ArrowRight}');
    expect(item('설계')).toHaveAttribute('aria-expanded', 'true');
    await user.keyboard('{ArrowDown}{Enter}');
    const title = await screen.findByRole('heading', { level: 1, name: 'API' });
    expect(router.state.location.pathname).toMatch(new RegExp(`/wiki/pages/${API_DOC.id}$`));
    // The same tree, not a new one: the branch is still open and the opened page is current. The title has the focus.
    expect(tree()).toBe(treeElement);
    expect(item('설계')).toHaveAttribute('aria-expanded', 'true');
    await waitFor(() => expect(item('API')).toHaveAttribute('aria-current', 'page'));
    await waitFor(() => expect(title).toHaveFocus());

    // A filter survives opening one of its matches (FR-366).
    await user.type(searchBox(), '회의');
    await waitFor(() => expect(itemNames()).toEqual(['회의록']));
    await user.click(within(item('회의록')).getByText('회의록'));
    expect(await screen.findByRole('heading', { level: 1, name: '회의록' })).toBeInTheDocument();
    expect(searchBox()).toHaveValue('회의');
    expect(itemNames()).toEqual(['회의록']);
    expect(tree()).toBe(treeElement);

    await user.click(screen.getByRole('link', { name: '휴지통' }));
    expect(await screen.findByRole('heading', { level: 1, name: '위키 휴지통' })).toBeInTheDocument();
    expect(searchBox()).toHaveValue('회의');
    await user.clear(searchBox());
    await waitFor(() => expect(item('API')).toBeInTheDocument());
    expect(item('설계')).toHaveAttribute('aria-expanded', 'true');
  });

  it('shows a page opened elsewhere (a breadcrumb): its ancestors expand again and it becomes the active row', async () => {
    const { base } = setup();
    renderRoute(`${base}/pages/${TREE_VIEW.id}`);
    await screen.findByRole('heading', { level: 1, name: '트리 보기' });
    const user = userEvent.setup();
    focus(item('설계'));
    await user.keyboard('{ArrowLeft}');
    expect(item('설계')).toHaveAttribute('aria-expanded', 'false');

    const crumbs = screen.getByRole('navigation', { name: '위치' });
    await user.click(within(crumbs).getByRole('link', { name: '화면' }));
    expect(await screen.findByRole('heading', { level: 1, name: '화면' })).toBeInTheDocument();
    expect(item('설계')).toHaveAttribute('aria-expanded', 'true');
    expect(item('화면')).toHaveAttribute('aria-current', 'page');
    expect(within(tree()).getAllByRole('treeitem').filter((element) => element.tabIndex === 0)).toEqual([item('화면')]);
  });

  it('another workspace is another wiki: only its rows, no expanded branch and an empty filter (W8 review N5)', async () => {
    const workspaceA = teamWorkspace({ myRole: 'MEMBER' });
    const workspaceB = teamWorkspace({ id: '0192f5d0-0000-7000-8000-0000000000c2', name: '마케팅팀', myRole: 'MEMBER' });
    const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, workspaceA, workspaceB] });
    api.on('GET', `/workspaces/${workspaceA.id}`, json(workspaceA));
    api.on('GET', `/workspaces/${workspaceB.id}`, json(workspaceB));
    installWiki(api, workspaceA.id, PAGES);
    installWiki(api, workspaceB.id, [
      wikiPage({ id: wikiPageId(501), title: '캠페인', position: 0 }),
      wikiPage({ id: wikiPageId(502), title: '설계 노트', position: 1 }),
      // A parent whose child matches A's filter: were that filter (all open) carried over, 캠페인 would show open.
      wikiPage({ id: wikiPageId(503), title: '설계 초안', parentId: wikiPageId(501), position: 0 }),
    ]);
    const { router } = renderRoute(`/workspaces/${workspaceA.id}/wiki`);
    await screen.findByRole('tree', { name: '위키 페이지' });
    const user = userEvent.setup();
    focus(item('설계'));
    await user.keyboard('{ArrowRight}');
    expect(item('설계')).toHaveAttribute('aria-expanded', 'true');
    await user.type(searchBox(), '설계');
    await waitFor(() => expect(itemNames()).toEqual(['설계']));

    await act(() => router.navigate(`/workspaces/${workspaceB.id}/wiki`));
    await waitFor(() => expect(itemNames()).toEqual(['캠페인', '설계 노트']));
    expect(searchBox()).toHaveValue('');
    expect(screen.getByRole('status')).toBeEmptyDOMElement();
    expect(item('캠페인')).toHaveAttribute('aria-expanded', 'false');
    expect(item('설계 노트')).not.toHaveAttribute('aria-expanded');
  });
});

describe('WikiTree — rows that go away (trashed here or by someone else meanwhile)', () => {
  it('trashing an ancestor of the open page leaves for the wiki home: no 404 panel, the same tree, the next row focused', async () => {
    const { base, wiki } = setup();
    const { queryClient, router } = renderRoute(`${base}/pages/${TREE_VIEW.id}`);
    await screen.findByRole('heading', { level: 1, name: '트리 보기' });
    const user = userEvent.setup();
    const treeElement = tree();
    const panel = watchHeading(koCommon.inaccessible.title);
    const workspaceId = base.split('/')[2] ?? '';

    const dialog = await openTrashDialog(user, '설계');
    expect(dialog).toHaveTextContent("'설계' 페이지와 그 아래 페이지 3개를 함께 휴지통으로 보냅니다.");
    await user.click(within(dialog).getByRole('button', { name: '휴지통으로' }));

    expect(await screen.findByRole('heading', { level: 1, name: '위키' })).toBeInTheDocument();
    expect(router.state.location.pathname).toBe(base);
    // In place of the gone page's history entry.
    expect(router.state.historyAction).toBe('REPLACE');
    await waitFor(() => expect(item('회의록')).toHaveFocus());
    expect(tree()).toBe(treeElement);
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(panel.seen()).toBe(false);
    panel.stop();
    expect(wiki.pages.map((page) => page.title)).toEqual(['회의록', '온보딩']);
    // Nothing of the gone pages stays cached for a later visit.
    expect(queryClient.getQueryState(wikiKeys.page(workspaceId, TREE_VIEW.id))).toBeUndefined();
  });

  it('trashing the open page leaves for its parent\'s page, with the next row focused', async () => {
    const { base } = setup();
    const { router } = renderRoute(`${base}/pages/${SCREENS.id}`);
    await screen.findByRole('heading', { level: 1, name: '화면' });
    const user = userEvent.setup();
    const panel = watchHeading(koCommon.inaccessible.title);

    const dialog = await openTrashDialog(user, '화면');
    await user.click(within(dialog).getByRole('button', { name: '휴지통으로' }));

    expect(await screen.findByRole('heading', { level: 1, name: '설계' })).toBeInTheDocument();
    expect(router.state.location.pathname).toBe(`${base}/pages/${DESIGN.id}`);
    await waitFor(() => expect(item('설계')).toHaveAttribute('aria-current', 'page'));
    await waitFor(() => expect(item('회의록')).toHaveFocus());
    expect(screen.queryByRole('treeitem', { name: '화면' })).not.toBeInTheDocument();
    expect(panel.seen()).toBe(false);
    panel.stop();
  });

  it('a trashed page visited before shows no stale title when Back returns to it, only the 404 panel (W8 review N2)', async () => {
    const { base } = setup();
    const { router } = renderRoute(`${base}/pages/${ONBOARDING.id}`);
    await screen.findByRole('heading', { level: 1, name: '온보딩' });
    const user = userEvent.setup();
    await user.click(within(item('회의록')).getByText('회의록'));
    await screen.findByRole('heading', { level: 1, name: '회의록' });

    const dialog = await openTrashDialog(user, '온보딩');
    await user.click(within(dialog).getByRole('button', { name: '휴지통으로' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    // Trashing a page that is not open moves no screen.
    expect(router.state.location.pathname).toBe(`${base}/pages/${MINUTES.id}`);

    const stale = watchHeading('온보딩');
    await act(() => router.navigate(-1));
    expect(await screen.findByRole('heading', { level: 1, name: koCommon.inaccessible.title })).toBeInTheDocument();
    expect(router.state.location.pathname).toBe(`${base}/pages/${ONBOARDING.id}`);
    expect(stale.seen()).toBe(false);
    stale.stop();
  });

  it('a new page under a parent trashed meanwhile (404) says so, ends the draft and focuses the nearest row', async () => {
    const { user, wiki, api } = await openWiki();
    await openMenuOf(user, '온보딩');
    await user.keyboard('{Enter}');
    await waitFor(() => expect(screen.getByRole('textbox', { name: '새 페이지 제목' })).toHaveFocus());
    await user.keyboard('하위 문서');
    // Someone else moved 온보딩 to the trash meanwhile.
    wiki.pages = wiki.pages.filter((page) => page.id !== ONBOARDING.id);
    await user.keyboard('{Enter}');

    expect(await screen.findByText('상위 페이지가 휴지통으로 갔거나 없어졌습니다. 트리를 새로 불러왔습니다.')).toBeInTheDocument();
    await waitFor(() => expect(item('회의록')).toHaveFocus());
    expect(screen.queryByRole('textbox', { name: '새 페이지 제목' })).not.toBeInTheDocument();
    expect(screen.queryByRole('treeitem', { name: '온보딩' })).not.toBeInTheDocument();
    expect(api.callsTo('POST', '/workspaces/:workspaceId/wiki/pages')).toHaveLength(1);
  });

  it('a rename of a page trashed meanwhile (404) says so, ends the input and focuses the nearest row', async () => {
    const { user, wiki } = await openWiki();
    await openMenuOf(user, '회의록');
    await user.keyboard('{ArrowDown}{Enter}');
    const input = await screen.findByRole('textbox', { name: "'회의록'의 새 제목" });
    await waitFor(() => expect(input).toHaveFocus());
    wiki.pages = wiki.pages.filter((page) => page.id !== MINUTES.id);
    await user.clear(input);
    await user.keyboard('주간 회의록{Enter}');

    expect(await screen.findByText('이 페이지가 휴지통으로 갔거나 없어졌습니다. 트리를 새로 불러왔습니다.')).toBeInTheDocument();
    await waitFor(() => expect(item('온보딩')).toHaveFocus());
    expect(screen.queryByRole('textbox', { name: "'회의록'의 새 제목" })).not.toBeInTheDocument();
  });

  it('a trash over a version changed meanwhile (409) says so, takes the new version, and the next confirmation goes through', async () => {
    const { user, wiki, api } = await openWiki();
    const dialog = await openTrashDialog(user, '온보딩');
    wiki.bump('온보딩');
    await user.click(within(dialog).getByRole('button', { name: '휴지통으로' }));
    expect(
      await within(dialog).findByText('다른 사람이 먼저 이 페이지를 바꿨습니다. 트리를 새로 불러왔으니 확인한 뒤 다시 휴지통으로 보내세요.'),
    ).toBeInTheDocument();

    await user.click(within(dialog).getByRole('button', { name: '휴지통으로' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(api.callsTo('POST', '/wiki/pages/:pageId/trash').map((call) => call.body)).toEqual([
      { version: 0 },
      { version: 1 },
    ]);
    await waitFor(() => expect(item('회의록')).toHaveFocus());
  });

  it('a trash of a page someone else trashed first (404) closes the dialog, says so and focuses the nearest row', async () => {
    const { user, wiki } = await openWiki();
    const dialog = await openTrashDialog(user, '온보딩');
    wiki.pages = wiki.pages.filter((page) => page.id !== ONBOARDING.id);
    await user.click(within(dialog).getByRole('button', { name: '휴지통으로' }));

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(await screen.findByText('이 페이지는 이미 휴지통으로 갔거나 없어졌습니다. 트리를 새로 불러왔습니다.')).toBeInTheDocument();
    await waitFor(() => expect(item('회의록')).toHaveFocus());
    expect(screen.queryByRole('treeitem', { name: '온보딩' })).not.toBeInTheDocument();
  });

  it('cancelling the trash dialog after its row left the reloaded tree focuses the nearest row, not <body>', async () => {
    const { user, wiki, queryClient } = await openWiki();
    const dialog = await openTrashDialog(user, '온보딩');
    wiki.pages = wiki.pages.filter((page) => page.id !== ONBOARDING.id);
    await act(() => queryClient.invalidateQueries({ queryKey: wikiKeys.all }));
    await waitFor(() => expect(screen.queryByRole('treeitem', { name: '온보딩' })).not.toBeInTheDocument());

    await user.click(within(dialog).getByRole('button', { name: '취소' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    await waitFor(() => expect(item('회의록')).toHaveFocus());
  });
});

describe('MainNavigation — the wiki item (AC-368)', () => {
  const navigation = () => screen.getByRole('navigation', { name: '주 메뉴' });

  it('shows 위키 and links to the current workspace\'s wiki — the personal one by default', async () => {
    setup();
    renderRoute('/workspaces');
    const link = await within(await screen.findByRole('navigation', { name: '주 메뉴' })).findByRole('link', {
      name: '위키',
    });
    expect(link).toHaveAttribute('href', `/workspaces/${USER.personalWorkspaceId}/wiki`);
  });

  it('follows the workspace in the address and marks the wiki section as current', async () => {
    const { base } = setup();
    renderRoute(`${base}/pages/${MINUTES.id}`);
    await screen.findByRole('heading', { level: 1, name: '회의록' });
    const link = within(navigation()).getByRole('link', { name: '위키' });
    expect(link).toHaveAttribute('href', base);
    await waitFor(() => expect(link).toHaveAttribute('aria-current', 'page'));
    expect(navigation().querySelectorAll('[aria-current="page"]')).toHaveLength(1);
  });

  it('is called Wiki in English', async () => {
    await changeLanguage('en');
    const { base } = setup({ user: { ...USER, locale: 'en' } });
    renderRoute(base);
    await screen.findByRole('tree', { name: 'Wiki pages' });
    expect(within(screen.getByRole('navigation', { name: 'Main menu' })).getByRole('link', { name: 'Wiki' })).toHaveAttribute(
      'href',
      base,
    );
  });
});
