import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import { wikiKeys } from '@/features/wiki/api';
import { changeLanguage } from '@/i18n/i18n';
import koCommon from '@/i18n/ko/common.json';
import koWiki from '@/i18n/ko/wiki.json';

import { installFakeApi, json, problem } from '../../support/fake-api';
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

/** A promise the test resolves itself, to hold a response back. */
function deferred() {
  let release = () => {};
  const promise = new Promise<void>((resolve) => {
    release = resolve;
  });
  return { promise, release };
}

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

describe('WikiTree — Confluence-like usability (2026-12-13, FR-366 amendment, D-138)', () => {
  const plusOf = (name: string) => within(item(name)).getByRole('button', { name: `'${name}'에 하위 페이지 추가` });
  const filterToggle = () => screen.getByRole('button', { name: '제목 필터' });

  it('[AC-396] every row has a "+" out of the Tab order: it types a child page into that page\'s group, without opening it', async () => {
    const { user, router, api } = await openWiki();
    const start = router.state.location.pathname;
    ['설계', '회의록', '온보딩'].forEach((name) => {
      expect(plusOf(name)).toHaveAttribute('tabindex', '-1');
      expect(plusOf(name)).toHaveAttribute('type', 'button');
    });

    await user.click(plusOf('회의록'));
    const input = await screen.findByRole('textbox', { name: '새 페이지 제목' });
    await waitFor(() => expect(input).toHaveFocus());
    const draft = within(tree()).getByRole('treeitem', { name: '새 페이지 제목' });
    expect(item('회의록')).toHaveAttribute('aria-expanded', 'true');
    expect(draft).toHaveAttribute('aria-level', '2');
    // In that page's group (its `li`), not at the root.
    expect(item('회의록').parentElement?.querySelector(':scope > [role="group"]')).toContainElement(draft);
    // The draft row has no "+" or "…" of its own.
    expect(within(draft).queryByRole('button', { name: /하위 페이지 추가|동작/ })).not.toBeInTheDocument();
    expect(router.state.location.pathname).toBe(start);

    await user.keyboard('11월 회의{Enter}');
    await waitFor(() => expect(item('11월 회의')).toHaveFocus());
    expect(api.callsTo('POST', '/workspaces/:workspaceId/wiki/pages').map((call) => call.body)).toEqual([
      { title: '11월 회의', parentId: MINUTES.id },
    ]);
    expect(item('11월 회의')).toHaveAttribute('aria-level', '2');
    expect(router.state.location.pathname).toBe(start);

    // A row being renamed shows its input instead of the buttons.
    await openMenuOf(user, '온보딩');
    await user.keyboard('{ArrowDown}{Enter}');
    await screen.findByRole('textbox', { name: "'온보딩'의 새 제목" });
    expect(within(item('온보딩')).queryByRole('button', { name: "'온보딩'에 하위 페이지 추가" })).not.toBeInTheDocument();
  });

  it('[AC-408] the inline title form shows no words inside its treeitem: "Save" and "Cancel" are named icon buttons (axe label-content-name-mismatch)', async () => {
    const { user } = await openWiki();
    await user.click(plusOf('회의록'));
    const draft = await within(tree()).findByRole('treeitem', { name: '새 페이지 제목' });
    const save = within(draft).getByRole('button', { name: '저장' });
    const cancel = within(draft).getByRole('button', { name: '취소' });
    expect(save).toHaveAttribute('type', 'submit');
    expect(cancel).toHaveAttribute('type', 'button');
    // Visible words in a treeitem named "새 페이지 제목" must be part of that name; there are none.
    expect(draft.textContent?.trim()).toBe('');
    await user.click(cancel);
    expect(within(tree()).queryByRole('treeitem', { name: '새 페이지 제목' })).not.toBeInTheDocument();

    // The rename form inside a page's treeitem (named by its title) is the same.
    await openMenuOf(user, '온보딩');
    await user.keyboard('{ArrowDown}{Enter}');
    await screen.findByRole('textbox', { name: "'온보딩'의 새 제목" });
    expect(within(item('온보딩')).getByRole('button', { name: '저장' })).toBeInTheDocument();
    expect(item('온보딩').textContent?.trim()).toBe('온보딩');
  });

  it('[AC-397] is one Tab stop after the header: one treeitem, then out of the tree; row buttons out of the Tab order, chevrons aria-hidden without tabindex', async () => {
    const { user } = await openWiki(`/pages/${TREE_VIEW.id}`);
    await screen.findByRole('heading', { level: 1, name: '트리 보기' });
    // The filter shown: its search box is the last control before the tree.
    focus(searchBox());
    await user.tab();
    expect(item('트리 보기')).toHaveFocus();
    await user.tab();
    expect(tree()).not.toContainElement(document.activeElement as HTMLElement);
    expect(screen.getByRole('link', { name: '휴지통' })).toHaveFocus();

    // The filter folded: "Collapse all" is the last header control.
    await user.click(filterToggle());
    focus(screen.getByRole('button', { name: '모두 접기' }));
    await user.tab();
    expect(within(tree()).getAllByRole('treeitem').filter((element) => element === document.activeElement)).toHaveLength(1);
    await user.tab();
    expect(screen.getByRole('link', { name: '휴지통' })).toHaveFocus();

    const buttons = Array.from(tree().querySelectorAll('button'));
    expect(buttons.length).toBeGreaterThan(0);
    buttons.forEach((button) => expect(button).toHaveAttribute('tabindex', '-1'));
    const chevrons = Array.from(tree().querySelectorAll('.tf-wiki-tree-toggle'));
    expect(chevrons.length).toBeGreaterThan(0);
    chevrons.forEach((chevron) => {
      expect(chevron).toHaveAttribute('aria-hidden', 'true');
      expect(chevron).not.toHaveAttribute('tabindex');
    });
  });

  it('[AC-398] "Expand all" opens every page with children, "Collapse all" leaves the top level; the pressed button keeps the focus', async () => {
    const { user } = await openWiki();
    const expandAll = screen.getByRole('button', { name: '모두 펼치기' });
    const collapseAll = screen.getByRole('button', { name: '모두 접기' });
    await user.click(expandAll);
    expect(expandAll).toHaveFocus();
    expect(itemNames()).toEqual(['설계', 'API', '화면', '트리 보기', '회의록', '온보딩']);
    expect(item('설계')).toHaveAttribute('aria-expanded', 'true');
    expect(item('화면')).toHaveAttribute('aria-expanded', 'true');

    await user.click(collapseAll);
    expect(collapseAll).toHaveFocus();
    expect(within(tree()).getAllByRole('treeitem').map((element) => element.getAttribute('aria-level'))).toEqual(['1', '1', '1']);
    expect(item('설계')).toHaveAttribute('aria-expanded', 'false');
    // Still one Tab stop.
    expect(within(tree()).getAllByRole('treeitem').filter((element) => element.tabIndex === 0)).toHaveLength(1);
  });

  it('[AC-398] under a title filter too: collapse all closes every parent it shows, expand all opens them again; the query stays', async () => {
    const { user } = await openWiki();
    await user.type(searchBox(), '트리');
    await waitFor(() => expect(itemNames()).toEqual(['설계', '화면', '트리 보기']));
    await user.click(screen.getByRole('button', { name: '모두 접기' }));
    expect(itemNames()).toEqual(['설계']);
    expect(item('설계')).toHaveAttribute('aria-expanded', 'false');
    await user.click(screen.getByRole('button', { name: '모두 펼치기' }));
    expect(itemNames()).toEqual(['설계', '화면', '트리 보기']);
    expect(item('설계')).toHaveAttribute('aria-expanded', 'true');
    expect(item('화면')).toHaveAttribute('aria-expanded', 'true');
    expect(searchBox()).toHaveValue('트리');
    expect(screen.getByRole('status')).toHaveTextContent('1개 페이지가 맞습니다.');
  });

  /** The chevron of a parent's row (aria-hidden, no button — a mouse click folds it). */
  const chevronOf = (name: string) => {
    const chevron = item(name).querySelector<HTMLElement>('.tf-wiki-tree-toggle');
    if (!chevron) {
      throw new Error(`no chevron for ${name}`);
    }
    return chevron;
  };

  it('[AC-398] "Collapse all" ends an open inline input below the top level as Esc does — no hidden draft comes back with its branch; the button keeps the focus (UX-01 review R4)', async () => {
    const { user, api } = await openWiki();
    const expandAll = screen.getByRole('button', { name: '모두 펼치기' });
    const collapseAll = screen.getByRole('button', { name: '모두 접기' });
    await user.click(expandAll);
    // A new page under a level-2 page (its draft at level 3).
    await user.click(plusOf('API'));
    await waitFor(() => expect(screen.getByRole('textbox', { name: '새 페이지 제목' })).toHaveFocus());
    await user.keyboard('버릴 제목');
    await user.click(collapseAll);
    expect(collapseAll).toHaveFocus();
    expect(within(tree()).getAllByRole('treeitem').map((element) => element.getAttribute('aria-level'))).toEqual(['1', '1', '1']);
    await user.click(expandAll);
    expect(item('API')).toBeInTheDocument();
    expect(screen.queryByRole('textbox', { name: '새 페이지 제목' })).not.toBeInTheDocument();
    expect(item('API')).not.toHaveAttribute('aria-expanded');

    // A rename at level 3 the same way.
    await openMenuOf(user, '트리 보기');
    await user.keyboard('{ArrowDown}{Enter}');
    await screen.findByRole('textbox', { name: "'트리 보기'의 새 제목" });
    await user.click(collapseAll);
    expect(collapseAll).toHaveFocus();
    await user.click(expandAll);
    expect(item('트리 보기')).toBeInTheDocument();
    expect(screen.queryByRole('textbox', { name: "'트리 보기'의 새 제목" })).not.toBeInTheDocument();

    // A new page at the top level stays: "Collapse all" does not hide it.
    await user.click(screen.getByRole('button', { name: '새 페이지' }));
    await waitFor(() => expect(screen.getByRole('textbox', { name: '새 페이지 제목' })).toHaveFocus());
    await user.keyboard('맨 위');
    await user.click(collapseAll);
    expect(screen.getByRole('textbox', { name: '새 페이지 제목' })).toHaveValue('맨 위');
    expect(api.callsTo('POST', '/workspaces/:workspaceId/wiki/pages')).toHaveLength(0);
  });

  it('[AC-395] a chevron or Left that folds the branch of an open inline input ends it as Esc does: the focus goes to the folded row and the input does not come back (UX-01 review R4)', async () => {
    const { user, api } = await openWiki();
    await user.click(screen.getByRole('button', { name: '모두 펼치기' }));
    await user.click(plusOf('API'));
    await waitFor(() => expect(screen.getByRole('textbox', { name: '새 페이지 제목' })).toHaveFocus());
    await user.keyboard('버릴 제목');
    fireEvent.click(chevronOf('설계'));
    await waitFor(() => expect(item('설계')).toHaveFocus());
    expect(item('설계')).toHaveAttribute('aria-expanded', 'false');
    fireEvent.click(chevronOf('설계'));
    expect(item('API')).toBeInTheDocument();
    expect(screen.queryByRole('textbox', { name: '새 페이지 제목' })).not.toBeInTheDocument();

    // A rename at level 3, its parent folded with Left.
    await user.click(screen.getByRole('button', { name: '모두 펼치기' }));
    await openMenuOf(user, '트리 보기');
    await user.keyboard('{ArrowDown}{Enter}');
    await screen.findByRole('textbox', { name: "'트리 보기'의 새 제목" });
    focus(item('화면'));
    await user.keyboard('{ArrowLeft}');
    await waitFor(() => expect(item('화면')).toHaveFocus());
    expect(item('화면')).toHaveAttribute('aria-expanded', 'false');
    await user.keyboard('{ArrowRight}');
    expect(item('트리 보기')).toBeInTheDocument();
    expect(screen.queryByRole('textbox', { name: "'트리 보기'의 새 제목" })).not.toBeInTheDocument();
    expect(api.callsTo('POST', '/workspaces/:workspaceId/wiki/pages')).toHaveLength(0);
  });

  it('a rename whose save answers 409 after its branch was folded says so in a notification and does not reopen on the hidden row (FU-02 — F-UX01-3)', async () => {
    const { user, api, wiki } = await openWiki();
    await user.click(screen.getByRole('button', { name: '모두 펼치기' }));
    await openMenuOf(user, 'API');
    await user.keyboard('{ArrowDown}{Enter}');
    const input = await screen.findByRole('textbox', { name: "'API'의 새 제목" });
    await waitFor(() => expect(input).toHaveFocus());

    // Someone else changed it meanwhile; the save's answer is held back until the branch is folded.
    wiki.bump('API');
    const gate = deferred();
    api.on('PATCH', '/wiki/pages/:pageId', async () => {
      await gate.promise;
      return problem(409, 'VERSION_CONFLICT', { currentVersion: 1 });
    });
    await user.clear(input);
    await user.keyboard('API 명세{Enter}');
    await waitFor(() => expect(api.callsTo('PATCH', '/wiki/pages/:pageId')).toHaveLength(1));
    fireEvent.click(chevronOf('설계'));
    await waitFor(() => expect(item('설계')).toHaveFocus());
    expect(screen.queryByRole('textbox', { name: "'API'의 새 제목" })).not.toBeInTheDocument();
    gate.release();

    // The input is gone, so the conflict is told in a notification (role=alert) …
    const message = await screen.findByText(koWiki.form.conflict);
    expect(message.closest('[role="alert"]')).not.toBeNull();
    // … and the rename does not come back with its branch.
    fireEvent.click(chevronOf('설계'));
    expect(item('API')).toBeInTheDocument();
    expect(screen.queryByRole('textbox', { name: "'API'의 새 제목" })).not.toBeInTheDocument();
    expect(api.callsTo('PATCH', '/wiki/pages/:pageId').map((call) => call.body)).toEqual([{ version: 0, title: 'API 명세' }]);
  });

  /**
   * Holds every rename's answer back until the test releases it; then it answers as the server would — the page
   * renamed, or 404 when it is no longer live (moved to the trash meanwhile). No fixed waits (F-FU02-2).
   */
  const holdRenames = ({ api, wiki }: Pick<ReturnType<typeof setup>, 'api' | 'wiki'>) => {
    const gate = deferred();
    api.on('PATCH', '/wiki/pages/:pageId', async (call, { pageId }) => {
      await gate.promise;
      const page = wiki.pages.find((candidate) => candidate.id === pageId);
      if (!page) {
        return problem(404, 'RESOURCE_NOT_FOUND');
      }
      page.title = (call.body as { title: string }).title;
      page.version += 1;
      return json(page);
    });
    return gate;
  };

  /** Opens the rename of a row from its menu (Shift+F10) and saves `title`; the save's answer is held back. */
  async function saveHeldRename(env: Awaited<ReturnType<typeof openWiki>>, name: string, title: string) {
    await openMenuOf(env.user, name);
    await env.user.keyboard('{ArrowDown}{Enter}');
    const input = await screen.findByRole('textbox', { name: `'${name}'의 새 제목` });
    await waitFor(() => expect(input).toHaveFocus());
    const gate = holdRenames(env);
    await env.user.clear(input);
    await env.user.keyboard(`${title}{Enter}`);
    await waitFor(() => expect(env.api.callsTo('PATCH', '/wiki/pages/:pageId')).toHaveLength(1));
    return gate;
  }

  it('a rename whose save succeeds after a new page\'s input was opened ("New page") says so and leaves that input open, with its text and the focus (F-FU02-2)', async () => {
    const env = await openWiki();
    const { user, api } = env;
    const gate = await saveHeldRename(env, '회의록', '주간 회의록');

    // While the save is out (its input is read-only), the header's "New page" opens another inline input.
    await user.click(screen.getByRole('button', { name: '새 페이지' }));
    const newTitle = await screen.findByRole('textbox', { name: '새 페이지 제목' });
    await waitFor(() => expect(newTitle).toHaveFocus());
    expect(screen.queryByRole('textbox', { name: "'회의록'의 새 제목" })).not.toBeInTheDocument();
    await user.keyboard('새 안내서');
    gate.release();

    expect(await screen.findByText("이름을 '주간 회의록'(으)로 바꿨습니다.")).toBeInTheDocument();
    await waitFor(() => expect(item('주간 회의록')).toBeInTheDocument());
    // The newer input is still the open one, with what was typed and the focus.
    expect(screen.getByRole('textbox', { name: '새 페이지 제목' })).toBe(newTitle);
    expect(newTitle).toHaveValue('새 안내서');
    expect(newTitle).toHaveFocus();
    expect(api.callsTo('POST', '/workspaces/:workspaceId/wiki/pages')).toHaveLength(0);
  });

  it('a rename whose save answers 404 after another page\'s rename was opened (its menu) says so and leaves that input open, with its text and the focus (F-FU02-2)', async () => {
    const env = await openWiki();
    const { user, api, wiki } = env;
    const gate = await saveHeldRename(env, '회의록', '주간 회의록');

    // While the save is out, the rename of another page is opened from that row's menu (Shift+F10) …
    await openMenuOf(user, '온보딩');
    await user.keyboard('{ArrowDown}{Enter}');
    const other = await screen.findByRole('textbox', { name: "'온보딩'의 새 제목" });
    await waitFor(() => expect(other).toHaveFocus());
    await user.clear(other);
    await user.keyboard('신입 안내');
    // … and someone else moves 회의록 to the trash: the save answers 404.
    wiki.pages = wiki.pages.filter((page) => page.id !== MINUTES.id);
    gate.release();

    expect(await screen.findByText(koWiki.form.pageGone)).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('treeitem', { name: '회의록' })).not.toBeInTheDocument());
    expect(screen.getByRole('textbox', { name: "'온보딩'의 새 제목" })).toBe(other);
    expect(other).toHaveValue('신입 안내');
    expect(other).toHaveFocus();
    expect(api.callsTo('PATCH', '/wiki/pages/:pageId')).toHaveLength(1);
  });

  it('a rename ended with Esc whose save then answers 404 (trashed meanwhile) says so, does not reopen and focuses the nearest row still there, not <body> (F-FU02-2)', async () => {
    const env = await openWiki();
    const { user, wiki } = env;
    const gate = await saveHeldRename(env, '회의록', '주간 회의록');

    // Esc ends the input while the save is out (read-only, but Esc still cancels): the focus goes to its row.
    await user.keyboard('{Escape}');
    await waitFor(() => expect(item('회의록')).toHaveFocus());
    expect(screen.queryByRole('textbox', { name: "'회의록'의 새 제목" })).not.toBeInTheDocument();
    // Someone else moves 회의록 to the trash: the save answers 404 and the reloaded tree has no row for it.
    wiki.pages = wiki.pages.filter((page) => page.id !== MINUTES.id);
    gate.release();

    expect(await screen.findByText(koWiki.form.pageGone)).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('treeitem', { name: '회의록' })).not.toBeInTheDocument());
    await waitFor(() => expect(item('온보딩')).toHaveFocus());
    expect(document.activeElement).not.toBe(document.body);
    expect(within(tree()).queryByRole('textbox')).not.toBeInTheDocument();
  });

  it('a rename whose save succeeds after its branch was folded leaves the focus on the folded row, also when Right opens it again (F-FU02-2)', async () => {
    const env = await openWiki();
    const { user } = env;
    await user.click(screen.getByRole('button', { name: '모두 펼치기' }));
    const gate = await saveHeldRename(env, 'API', 'API 명세');

    // Folding the branch ends the input (UX-01 review R4); the focus is on the folded row.
    fireEvent.click(chevronOf('설계'));
    await waitFor(() => expect(item('설계')).toHaveFocus());
    gate.release();

    expect(await screen.findByText("이름을 'API 명세'(으)로 바꿨습니다.")).toBeInTheDocument();
    expect(item('설계')).toHaveFocus();
    // Right opens the branch and the focus stays on its row (APG) — no focus left waiting for the renamed row.
    await user.keyboard('{ArrowRight}');
    expect(item('설계')).toHaveAttribute('aria-expanded', 'true');
    expect(item('API 명세')).toBeInTheDocument();
    expect(item('설계')).toHaveFocus();
    expect(within(tree()).queryByRole('textbox')).not.toBeInTheDocument();
  });

  /** A mouse press (`use-tree-drag` drags with the mouse only). */
  const MOUSE = { pointerId: 1, pointerType: 'mouse', button: 0 } as const;

  /**
   * Whether no inline input is left open, seen from the mouse: a press and a move on the row start a drag (any open
   * input — also one whose row went away — keeps the drag off, `canStart`). The drag ends without a drop (jsdom has
   * no `elementsFromPoint`, so there is no target).
   */
  function expectDragStarts(name: string) {
    const row = item(name).querySelector<HTMLElement>(':scope > [data-drop-page-id]');
    if (!row) {
      throw new Error(`no row for ${name}`);
    }
    fireEvent.pointerDown(within(row).getByText(name), { ...MOUSE, clientX: 10, clientY: 10 });
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 40, clientY: 40 });
    expect(row).toHaveAttribute('data-drag-source');
    fireEvent.pointerUp(row, { ...MOUSE, clientX: 40, clientY: 40 });
    expect(row).not.toHaveAttribute('data-drag-source');
  }

  it('a rename ended with Esc and opened again on the same page, whose first save then answers 404 (trashed meanwhile), ends that newer input too: no input is left without its row, the drag works again (F-FU02-2 review R1)', async () => {
    const env = await openWiki();
    const { user, wiki } = env;
    const gate = await saveHeldRename(env, '회의록', '주간 회의록');
    await user.keyboard('{Escape}');
    await waitFor(() => expect(item('회의록')).toHaveFocus());
    // The same page's rename again (its menu): a newer input inside the page whose first save is still out.
    await openMenuOf(user, '회의록');
    await user.keyboard('{ArrowDown}{Enter}');
    const again = await screen.findByRole('textbox', { name: "'회의록'의 새 제목" });
    await waitFor(() => expect(again).toHaveFocus());
    // Someone else moves 회의록 to the trash: the first save answers 404.
    wiki.pages = wiki.pages.filter((page) => page.id !== MINUTES.id);
    gate.release();

    expect(await screen.findByText(koWiki.form.pageGone)).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('treeitem', { name: '회의록' })).not.toBeInTheDocument());
    await waitFor(() => expect(item('온보딩')).toHaveFocus());
    expect(within(tree()).queryByRole('textbox')).not.toBeInTheDocument();
    expectDragStarts('온보딩');
  });

  it('a rename ended with Esc whose save answers 404 after "+" opened a new page below it (its subtree trashed meanwhile) ends that new page\'s input too: the drag works again (F-FU02-2 review R1)', async () => {
    const env = await openWiki();
    const { user, wiki } = env;
    await user.click(screen.getByRole('button', { name: '모두 펼치기' }));
    const gate = await saveHeldRename(env, '설계', '설계 문서');
    await user.keyboard('{Escape}');
    await waitFor(() => expect(item('설계')).toHaveFocus());
    // "+" on a page below it: a new page's input inside the subtree of the page whose save is still out.
    await user.click(plusOf('화면'));
    const newTitle = await screen.findByRole('textbox', { name: '새 페이지 제목' });
    await waitFor(() => expect(newTitle).toHaveFocus());
    await user.keyboard('버릴 제목');
    // Someone else moves 설계 to the trash, its subtree with it: the save answers 404.
    const gone = new Set([DESIGN.id, API_DOC.id, SCREENS.id, TREE_VIEW.id]);
    wiki.pages = wiki.pages.filter((page) => !gone.has(page.id));
    gate.release();

    expect(await screen.findByText(koWiki.form.pageGone)).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('treeitem', { name: '설계' })).not.toBeInTheDocument());
    await waitFor(() => expect(item('회의록')).toHaveFocus());
    expect(within(tree()).queryByRole('textbox')).not.toBeInTheDocument();
    expectDragStarts('회의록');
  });

  it('a rename whose save answers 404 after another branch was folded focuses the nearest row still shown, not one hidden in that branch (F-FU02-2 review R4)', async () => {
    const env = await openWiki();
    const { user, wiki } = env;
    await user.click(screen.getByRole('button', { name: '모두 펼치기' }));
    const gate = await saveHeldRename(env, '회의록', '주간 회의록');
    // Folding 설계 hides the rows just above 회의록 and leaves its input open (not its branch); the focus goes to 설계.
    fireEvent.click(chevronOf('설계'));
    await waitFor(() => expect(item('설계')).toHaveFocus());
    expect(screen.getByRole('textbox', { name: "'회의록'의 새 제목" })).toBeInTheDocument();
    // Someone else moves 회의록 and the row below it to the trash: the save answers 404.
    wiki.pages = wiki.pages.filter((page) => page.id !== MINUTES.id && page.id !== ONBOARDING.id);
    gate.release();

    expect(await screen.findByText(koWiki.form.pageGone)).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('treeitem', { name: '회의록' })).not.toBeInTheDocument());
    expect(within(tree()).queryByRole('textbox')).not.toBeInTheDocument();
    await waitFor(() => expect(item('설계')).toHaveFocus());
    // Right opens the branch and the focus stays on its row — none was left waiting for a hidden row.
    await user.keyboard('{ArrowRight}');
    expect(item('설계')).toHaveAttribute('aria-expanded', 'true');
    expect(item('트리 보기')).toBeInTheDocument();
    expect(item('설계')).toHaveFocus();
  });

  it('[AC-399] the keys are the tree\'s description only: a visually hidden element, no visible hint', async () => {
    await openWiki();
    expect(tree()).toHaveAccessibleDescription(koWiki.tree.hint);
    const hint = document.getElementById(tree().getAttribute('aria-describedby') ?? '');
    expect(hint).toHaveClass('mantine-VisuallyHidden-root');
    expect(hint).toHaveTextContent(koWiki.tree.hint);
    // The only element with that text is the hidden one.
    expect(screen.getAllByText(koWiki.tree.hint)).toEqual([hint]);
  });

  it('[AC-400] the title filter folds behind its toggle: folding clears it and keeps the focus there, unfolding focuses the box, a remount remembers it', async () => {
    const env = setup();
    const view = renderRoute(env.base);
    await screen.findByRole('tree', { name: '위키 페이지' });
    const user = userEvent.setup();
    const toggle = filterToggle();
    expect(toggle).toHaveAttribute('aria-expanded', 'true');
    expect(document.getElementById(toggle.getAttribute('aria-controls') ?? '')).toContainElement(searchBox());
    const status = screen.getByRole('status');
    const moves = document.querySelector('.tf-wiki-tree-moves');

    await user.type(searchBox(), '트리');
    await waitFor(() => expect(itemNames()).toEqual(['설계', '화면', '트리 보기']));
    await user.click(toggle);
    expect(toggle).toHaveAttribute('aria-expanded', 'false');
    expect(toggle).toHaveFocus();
    expect(screen.queryByRole('searchbox')).not.toBeInTheDocument();
    expect(document.getElementById(toggle.getAttribute('aria-controls') ?? '')).toBeInTheDocument();
    // Every row is back; the count's region and the moves' live region are still the same elements, empty.
    expect(itemNames()).toEqual(['설계', '회의록', '온보딩']);
    expect(screen.getByRole('status')).toBe(status);
    expect(status).toBeEmptyDOMElement();
    expect(document.querySelector('.tf-wiki-tree-moves')).toBe(moves);
    expect(window.localStorage.getItem('taskflow.wiki.filterShown')).toBe('false');

    await user.click(toggle);
    expect(toggle).toHaveAttribute('aria-expanded', 'true');
    await waitFor(() => expect(searchBox()).toHaveFocus());
    expect(searchBox()).toHaveValue('');
    await user.click(toggle);

    // Another visit (a remount) starts with the filter folded.
    view.unmount();
    renderRoute(env.base);
    await screen.findByRole('tree', { name: '위키 페이지' });
    expect(filterToggle()).toHaveAttribute('aria-expanded', 'false');
    expect(screen.queryByRole('searchbox')).not.toBeInTheDocument();
  });

  it('[AC-409] 2,000 pages expanded at once render 2,000 rows without a menu, tooltip or popover each', async () => {
    const roots = Array.from({ length: 20 }, (_, index) =>
      wikiPage({ id: wikiPageId(5000 + index), title: `묶음 ${index}`, position: index }),
    );
    const children = roots.flatMap((root, rootIndex) =>
      Array.from({ length: 99 }, (_, index) =>
        wikiPage({ id: wikiPageId(10000 + rootIndex * 100 + index), title: `쪽 ${rootIndex}-${index}`, parentId: root.id, position: index }),
      ),
    );
    const workspace = teamWorkspace({ myRole: 'MEMBER' });
    const api = installFakeApi({ user: USER, workspaces: [PERSONAL_WORKSPACE, workspace] });
    api.on('GET', '/workspaces/:workspaceId', json(workspace));
    installWiki(api, workspace.id, [...roots, ...children]);
    renderRoute(`/workspaces/${workspace.id}/wiki`);
    await screen.findByRole('tree', { name: '위키 페이지' });
    const popoversBefore = document.querySelectorAll('.mantine-Popover-dropdown').length;
    fireEvent.click(screen.getByRole('button', { name: '모두 펼치기' }));
    await waitFor(() => expect(tree().querySelectorAll('[role="treeitem"]')).toHaveLength(2000));
    // No row mounts a floating component: no menu, tooltip or popover — the app header's own select keeps its
    // (closed) dropdown, so the popovers are counted outside the tree's panel and compared with before the expand.
    expect(document.querySelectorAll('.mantine-Menu-dropdown')).toHaveLength(0);
    expect(document.querySelectorAll('[role="tooltip"]')).toHaveLength(0);
    expect(screen.getByRole('navigation', { name: '위키 탐색' }).querySelectorAll('.mantine-Popover-dropdown')).toHaveLength(0);
    expect(document.querySelectorAll('.mantine-Popover-dropdown')).toHaveLength(popoversBefore);
  }, 60_000);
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
