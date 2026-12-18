/// <reference types="node" />
import { readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import { wikiKeys } from '@/features/wiki/api';
import { changeLanguage } from '@/i18n/i18n';
import koCommon from '@/i18n/ko/common.json';

import { installFakeApi, json, problem } from '../../support/fake-api';
import { PERSONAL_WORKSPACE, TEAM_WORKSPACE_ID, teamWorkspace } from '../../support/fixtures';
import { installWiki, ME, OTHER, trashEntry, wikiPage, wikiPageId } from '../../support/fake-wiki';
import { renderRoute } from '../../test-utils';

type Role = 'OWNER' | 'ADMIN' | 'MEMBER';

const BASE = `/workspaces/${TEAM_WORKSPACE_ID}/wiki`;
const DESIGN = wikiPage({ id: wikiPageId(1), title: '설계' });
const SCREENS = wikiPage({ id: wikiPageId(12), title: '화면', parentId: DESIGN.id, updatedBy: OTHER });
const MINE = trashEntry({ id: wikiPageId(50), title: '지난 계획', pageCount: 3, deletedBy: ME });
const THEIRS = trashEntry({ id: wikiPageId(51), title: '옛 회의록', deletedBy: OTHER });

// Read from disk like WikiTreeMove.test.tsx: Vitest leaves imported stylesheets out (jsdom would not apply them).
const LAYOUT_CSS = readFileSync(resolve(dirname(fileURLToPath(import.meta.url)), '../../../src/pages/wiki/wiki-layout.css'), 'utf8');
const TREE_CSS_FOR_LAYOUT = readFileSync(
  resolve(dirname(fileURLToPath(import.meta.url)), '../../../src/features/wiki/tree/wiki-tree.css'),
  'utf8',
);

function setup({ role = 'MEMBER' }: { role?: Role } = {}) {
  const workspace = teamWorkspace({ myRole: role });
  const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, workspace] });
  api.on('GET', '/workspaces/:workspaceId', json(workspace));
  const wiki = installWiki(api, workspace.id, [DESIGN, SCREENS], { trash: [MINE, THEIRS] });
  return { api, wiki };
}

beforeEach(async () => {
  await changeLanguage('ko');
});

describe('wiki screens (W8)', () => {
  it('the landing page shows the title, the breadcrumbs and the tree', async () => {
    setup();
    renderRoute(BASE);
    const title = await screen.findByRole('heading', { level: 1, name: '위키' });
    const crumbs = screen.getByRole('navigation', { name: '위치' });
    expect(within(crumbs).getByRole('link', { name: '디자인팀' })).toHaveAttribute('href', `/workspaces/${TEAM_WORKSPACE_ID}`);
    // The tree is a left sidebar: a navigation landmark of its own, before the screen's breadcrumbs and title.
    const sidebar = screen.getByRole('navigation', { name: '위키 탐색' });
    expect(await within(sidebar).findByRole('tree', { name: '위키 페이지' })).toBeInTheDocument();
    expect(within(sidebar).getByRole('link', { name: '휴지통' })).toHaveAttribute('href', `${BASE}/trash`);
    expect(sidebar.compareDocumentPosition(crumbs) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(sidebar.compareDocumentPosition(title) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it('a page shows its ancestors in the breadcrumbs, its title and who changed it last', async () => {
    setup();
    renderRoute(`${BASE}/pages/${SCREENS.id}`);
    expect(await screen.findByRole('heading', { level: 1, name: '화면' })).toBeInTheDocument();
    const crumbs = screen.getByRole('navigation', { name: '위치' });
    await waitFor(() => expect(within(crumbs).getByRole('link', { name: '설계' })).toHaveAttribute('href', `${BASE}/pages/${DESIGN.id}`));
    expect(within(crumbs).getByRole('link', { name: '위키' })).toHaveAttribute('href', BASE);
    expect(within(crumbs).getByText('화면')).toHaveAttribute('aria-current', 'page');
    expect(screen.getByText(/마지막 수정: 김철수/)).toBeInTheDocument();
  });

  it('the sidebar starts with "skip to page content": it puts the focus on the page h1, as a page change does (W8 review N6)', async () => {
    setup();
    renderRoute(`${BASE}/pages/${SCREENS.id}`);
    const title = await screen.findByRole('heading', { level: 1, name: '화면' });
    const sidebar = screen.getByRole('navigation', { name: '위키 탐색' });
    await within(sidebar).findByRole('tree', { name: '위키 페이지' });
    const skip = within(sidebar).getByRole('link', { name: '페이지 본문으로 건너뛰기' });
    // The sidebar's first stop for Tab, before the tree and its buttons; hidden until focused (the app's skip-link style).
    expect(skip).toHaveClass('skip-link');
    const focusable = Array.from(sidebar.querySelectorAll<HTMLElement>('a[href], button, input, [tabindex]')).filter((element) => element.tabIndex >= 0);
    expect(focusable[0]).toBe(skip);
    act(() => {
      within(sidebar).getByRole('button', { name: '새 페이지' }).focus();
    });
    await userEvent.click(skip);
    expect(title).toHaveFocus();
    // The URL is the router's: the link does not add a hash.
    expect(window.location.hash).toBe('');
  });

  it('"skip to page content" goes to the screen column while the screen has no h1 yet (W8 review N6)', async () => {
    const { api } = setup();
    let release = () => {};
    const held = new Promise<void>((resolve) => {
      release = resolve;
    });
    api.on('GET', '/wiki/pages/:pageId', async () => {
      await held;
      return json(SCREENS);
    });
    renderRoute(`${BASE}/pages/${SCREENS.id}`);
    const sidebar = await screen.findByRole('navigation', { name: '위키 탐색' });
    await userEvent.click(within(sidebar).getByRole('link', { name: '페이지 본문으로 건너뛰기' }));
    expect(screen.queryByRole('heading', { level: 1 })).not.toBeInTheDocument();
    const column = document.activeElement as HTMLElement;
    expect(column).toHaveClass('tf-wiki-screen');
    expect(sidebar.contains(column)).toBe(false);
    release();
  });

  it('a trashed or unknown page is the "not found or no access" panel (D-010), beside the tree of the workspace', async () => {
    setup();
    renderRoute(`${BASE}/pages/${wikiPageId(999)}`);
    expect(await screen.findByRole('heading', { level: 1, name: koCommon.inaccessible.title })).toBeInTheDocument();
    // The panel says nothing about the page; the tree (the wiki layout's) shows only what I can read anyway.
    expect(screen.queryByRole('navigation', { name: '위치' })).not.toBeInTheDocument();
    expect(await screen.findByRole('tree', { name: '위키 페이지' })).toBeInTheDocument();
    expect(screen.queryByRole('treeitem', { name: /999/ })).not.toBeInTheDocument();
  });

  it('a workspace I do not belong to is the same 404 screen', async () => {
    const api = installFakeApi();
    api.on('GET', '/workspaces/:workspaceId', problem(404, 'RESOURCE_NOT_FOUND'));
    renderRoute(BASE);
    expect(await screen.findByRole('heading', { level: 1, name: koCommon.inaccessible.title })).toBeInTheDocument();
    expect(api.callsTo('GET', '/workspaces/:workspaceId/wiki/pages')).toHaveLength(0);
  });
});

describe('the wiki trash page (FR-354, FR-364, AC-368)', () => {
  const table = () => screen.getByRole('table', { name: '휴지통 묶음' });
  const row = (title: string) => within(table()).getByRole('row', { name: new RegExp(title) });

  it('lists the groups; a MEMBER restores only what they trashed and cannot purge', async () => {
    setup();
    renderRoute(`${BASE}/trash`);
    expect(await screen.findByRole('heading', { level: 1, name: '위키 휴지통' })).toBeInTheDocument();
    await screen.findByRole('table', { name: '휴지통 묶음' });
    expect(within(row('지난 계획')).getByRole('cell', { name: '3개' })).toBeInTheDocument();
    expect(within(row('지난 계획')).getByRole('button', { name: "'지난 계획' 복원" })).toBeInTheDocument();
    expect(within(row('옛 회의록')).queryByRole('button', { name: "'옛 회의록' 복원" })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /영구 삭제/ })).not.toBeInTheDocument();
  });

  it('restores by keyboard: the group leaves the list and returns to the tree', async () => {
    const { api } = setup();
    renderRoute(`${BASE}/trash`);
    const restore = await screen.findByRole('button', { name: "'지난 계획' 복원" });
    const user = userEvent.setup();
    restore.focus();
    await user.keyboard('{Enter}');
    await waitFor(() => expect(screen.queryByRole('row', { name: /지난 계획/ })).not.toBeInTheDocument());
    // Restore takes no body (no VersionRequest — README §17.5).
    expect(api.callsTo('POST', '/wiki/trash/:pageId/restore').map((call) => [call.path, call.body])).toEqual([
      [`/wiki/trash/${MINE.id}/restore`, null],
    ]);
    expect(await screen.findByRole('treeitem', { name: '지난 계획' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 1, name: '위키 휴지통' })).toHaveFocus();
  });

  it('a restore that comes too late (404 — not idempotent) explains it and reloads the list', async () => {
    const { api, wiki } = setup();
    renderRoute(`${BASE}/trash`);
    const restore = await screen.findByRole('button', { name: "'지난 계획' 복원" });
    // Someone else restored it meanwhile.
    wiki.trash.splice(0, 1);
    await userEvent.setup().click(restore);
    expect(await screen.findByText('이미 처리된 항목입니다. 목록을 새로 불러왔습니다.')).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('row', { name: /지난 계획/ })).not.toBeInTheDocument());
    expect(api.callsTo('GET', '/workspaces/:workspaceId/wiki/trash').length).toBeGreaterThanOrEqual(2);
  });

  it.each(['ADMIN', 'OWNER'] as const)('as %s, purges any group after a confirmation', async (role) => {
    const { api } = setup({ role });
    renderRoute(`${BASE}/trash`);
    await screen.findByRole('table', { name: '휴지통 묶음' });
    // Managers restore what others trashed too.
    expect(within(row('옛 회의록')).getByRole('button', { name: "'옛 회의록' 복원" })).toBeInTheDocument();
    const user = userEvent.setup();
    within(row('지난 계획')).getByRole('button', { name: "'지난 계획' 영구 삭제" }).focus();
    await user.keyboard('{Enter}');
    const dialog = await screen.findByRole('dialog', { name: '영구 삭제할까요?' });
    expect(dialog).toHaveTextContent("'지난 계획' 묶음의 페이지 3개와 그 파일을 영구히 지웁니다. 되돌릴 수 없습니다.");
    await waitFor(() => expect(within(dialog).getByRole('button', { name: '취소' })).toHaveFocus());
    await user.tab();
    await user.keyboard('{Enter}');
    await waitFor(() => expect(screen.queryByRole('row', { name: /지난 계획/ })).not.toBeInTheDocument());
    expect(api.callsTo('DELETE', '/wiki/trash/:pageId').map((call) => call.path)).toEqual([`/wiki/trash/${MINE.id}`]);
    expect(screen.getByRole('row', { name: /옛 회의록/ })).toBeInTheDocument();
  });

  it('a purge that comes too late (404) closes the dialog, explains it, takes the focus and reloads the list', async () => {
    const { api, wiki } = setup({ role: 'ADMIN' });
    renderRoute(`${BASE}/trash`);
    await screen.findByRole('table', { name: '휴지통 묶음' });
    const user = userEvent.setup();
    await user.click(within(row('지난 계획')).getByRole('button', { name: "'지난 계획' 영구 삭제" }));
    const dialog = await screen.findByRole('dialog', { name: '영구 삭제할까요?' });
    // Someone else restored it meanwhile.
    wiki.trash.splice(0, 1);
    await user.click(within(dialog).getByRole('button', { name: '영구 삭제' }));

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    const message = await screen.findByText('이미 처리된 항목입니다. 목록을 새로 불러왔습니다.');
    // Its row (the dialog's opener) is gone with the reload: the alert takes the focus, not <body>.
    await waitFor(() => expect(message.closest('[role="alert"]')).toHaveFocus());
    await waitFor(() => expect(screen.queryByRole('row', { name: /지난 계획/ })).not.toBeInTheDocument());
    expect(api.callsTo('DELETE', '/wiki/trash/:pageId').map((call) => call.path)).toEqual([`/wiki/trash/${MINE.id}`]);
    expect(screen.getByRole('row', { name: /옛 회의록/ })).toBeInTheDocument();
  });

  it('says so when the trash is empty', async () => {
    const workspace = teamWorkspace({ myRole: 'ADMIN' });
    const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, workspace] });
    api.on('GET', '/workspaces/:workspaceId', json(workspace));
    installWiki(api, workspace.id, []);
    renderRoute(`${BASE}/trash`);
    expect(await screen.findByText('휴지통이 비어 있습니다.')).toBeInTheDocument();
    expect(screen.queryByRole('table')).not.toBeInTheDocument();
  });

  it('marks the sidebar trash link as the current page on the trash screen only (W8 review N9)', async () => {
    setup();
    const { router } = renderRoute(`${BASE}/trash`);
    await screen.findByRole('heading', { level: 1, name: '위키 휴지통' });
    const sidebar = screen.getByRole('navigation', { name: '위키 탐색' });
    expect(within(sidebar).getByRole('link', { name: '휴지통' })).toHaveAttribute('aria-current', 'page');

    await act(() => router.navigate(BASE));
    await screen.findByRole('heading', { level: 1, name: '위키' });
    expect(within(sidebar).getByRole('link', { name: '휴지통' })).not.toHaveAttribute('aria-current');
  });
});

describe('trashing the open page while the screen moves on meanwhile (W8 review N1)', () => {
  /** Holds the trash of 화면 back until `release()`, then answers like the server. */
  function holdTrash(api: ReturnType<typeof setup>['api'], wiki: ReturnType<typeof setup>['wiki']) {
    let release = () => {};
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    api.on('POST', '/wiki/pages/:pageId/trash', async () => {
      await gate;
      wiki.pages = wiki.pages.filter((page) => page.id !== SCREENS.id);
      return json({ id: SCREENS.id, title: '화면', deletedAt: '2026-11-21T03:00:00Z', deletedBy: ME, pageCount: 1 });
    });
    return () => release();
  }

  async function confirmTrashOf(name: string) {
    const user = userEvent.setup();
    const tree = screen.getByRole('tree', { name: '위키 페이지' });
    act(() => within(tree).getByRole('treeitem', { name }).focus());
    await user.keyboard('{Shift>}{F10}{/Shift}');
    await waitFor(() => expect(screen.getByRole('menuitem', { name: '하위 페이지 추가' })).toHaveFocus());
    await user.keyboard('{End}{Enter}');
    const dialog = await screen.findByRole('dialog', { name: '휴지통으로 보낼까요?' });
    await user.click(within(dialog).getByRole('button', { name: '휴지통으로' }));
    return dialog;
  }

  it('Back to another screen before the trash settles: no replace-navigation over the entry the user went to', async () => {
    const { api, wiki } = setup();
    const { router } = renderRoute(BASE);
    await screen.findByRole('heading', { level: 1, name: '위키' });
    await act(() => router.navigate(`${BASE}/pages/${SCREENS.id}`));
    await screen.findByRole('heading', { level: 1, name: '화면' });
    const release = holdTrash(api, wiki);
    await confirmTrashOf('화면');

    await act(() => router.navigate(-1));
    await screen.findByRole('heading', { level: 1, name: '위키' });
    release();
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(router.state.location.pathname).toBe(BASE);
    expect(router.state.historyAction).toBe('POP');
    await waitFor(() => expect(screen.queryByRole('treeitem', { name: '화면' })).not.toBeInTheDocument());
  });

  it('already at the trashed page\'s parent when the trash settles: the dialog closes at once instead of waiting', async () => {
    const { api, wiki } = setup();
    const { router } = renderRoute(`${BASE}/pages/${SCREENS.id}`);
    await screen.findByRole('heading', { level: 1, name: '화면' });
    const release = holdTrash(api, wiki);
    await confirmTrashOf('화면');

    await act(() => router.navigate(`${BASE}/pages/${DESIGN.id}`));
    await screen.findByRole('heading', { level: 1, name: '설계' });
    release();
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(router.state.location.pathname).toBe(`${BASE}/pages/${DESIGN.id}`);
    expect(router.state.historyAction).toBe('PUSH');
  });

  it('Back while the tree reloads after the trash: the page left behind is dropped too, so Forward shows no stale title (review R9)', async () => {
    const { api, wiki } = setup();
    const { router, queryClient } = renderRoute(BASE);
    await screen.findByRole('heading', { level: 1, name: '위키' });
    await act(() => router.navigate(`${BASE}/pages/${SCREENS.id}`));
    await screen.findByRole('heading', { level: 1, name: '화면' });
    // The trash answers at once; the reload of the tree it causes is held back.
    const list = `/workspaces/${TEAM_WORKSPACE_ID}/wiki/pages`;
    let release = () => {};
    const reload = new Promise<void>((resolve) => {
      release = resolve;
    });
    api.on('GET', list, async () => {
      await reload;
      return json({ items: wiki.pages });
    });
    const lists = api.callsTo('GET', list).length;
    await confirmTrashOf('화면');
    // The trash succeeded while 화면 was still open (so its data was kept), and the tree is reloading.
    await waitFor(() => expect(api.callsTo('GET', list).length).toBeGreaterThan(lists));
    expect(queryClient.getQueryData(wikiKeys.page(TEAM_WORKSPACE_ID, SCREENS.id))).toBeDefined();

    await act(() => router.navigate(-1));
    await screen.findByRole('heading', { level: 1, name: '위키' });
    release();
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(router.state.location.pathname).toBe(BASE);
    // No screen shows 화면 now: its last data is gone with it.
    expect(queryClient.getQueryData(wikiKeys.page(TEAM_WORKSPACE_ID, SCREENS.id))).toBeUndefined();

    await act(() => router.navigate(1));
    expect(await screen.findByRole('heading', { level: 1, name: koCommon.inaccessible.title })).toBeInTheDocument();
    expect(screen.queryByRole('heading', { level: 1, name: '화면' })).not.toBeInTheDocument();
  });
});

describe('the wiki side panel folds (2026-12-13, D-138, FR-366 amendment)', () => {
  const sidebar = () => screen.getByRole('navigation', { name: '위키 탐색' });
  const panelToggle = () => within(sidebar()).getByRole('button', { name: '페이지 트리 패널' });

  it('[AC-401] folds into its toggle: the tree and the trash link leave the accessibility tree but stay mounted, and the toggle keeps the focus', async () => {
    setup();
    renderRoute(`${BASE}/pages/${SCREENS.id}`);
    await screen.findByRole('heading', { level: 1, name: '화면' });
    const tree = await within(sidebar()).findByRole('tree', { name: '위키 페이지' });
    const toggle = panelToggle();
    expect(toggle).toHaveAttribute('aria-expanded', 'true');
    const body = document.getElementById(toggle.getAttribute('aria-controls') ?? '');
    expect(body).toContainElement(tree);
    expect(body).toContainElement(within(sidebar()).getByRole('link', { name: '휴지통' }));
    // A filter typed and a branch open before folding.
    await userEvent.type(within(sidebar()).getByRole('searchbox', { name: '제목으로 좁히기' }), '화');
    await waitFor(() => expect(within(tree).getByRole('treeitem', { name: '설계' })).toHaveAttribute('aria-expanded', 'true'));

    await userEvent.click(toggle);
    expect(toggle).toHaveAttribute('aria-expanded', 'false');
    expect(toggle).toHaveFocus();
    expect(sidebar()).toHaveAttribute('data-folded');
    expect(within(sidebar()).queryByRole('tree')).not.toBeInTheDocument();
    expect(within(sidebar()).queryByRole('link', { name: '휴지통' })).not.toBeInTheDocument();
    expect(tree).toBeInTheDocument();
    // What is left is the bar (the rail from md up): the toggle, and the skip link that is still the first stop.
    expect(within(sidebar()).getAllByRole('button')).toEqual([toggle]);
    expect(within(sidebar()).getAllByRole('link')).toEqual([
      within(sidebar()).getByRole('link', { name: '페이지 본문으로 건너뛰기' }),
    ]);
    expect(window.localStorage.getItem('taskflow.wiki.treePanelFolded')).toBe('true');

    await userEvent.click(toggle);
    expect(toggle).toHaveAttribute('aria-expanded', 'true');
    expect(toggle).toHaveFocus();
    // The same tree: its filter and open branch are still there.
    expect(within(sidebar()).getByRole('tree', { name: '위키 페이지' })).toBe(tree);
    expect(within(sidebar()).getByRole('searchbox', { name: '제목으로 좁히기' })).toHaveValue('화');
    expect(within(tree).getByRole('treeitem', { name: '설계' })).toHaveAttribute('aria-expanded', 'true');
  });

  it('[AC-401] stays folded on the next visit and from page to page (remembered in the browser)', async () => {
    setup();
    const view = renderRoute(`${BASE}/pages/${SCREENS.id}`);
    await screen.findByRole('heading', { level: 1, name: '화면' });
    await within(sidebar()).findByRole('tree', { name: '위키 페이지' });
    await userEvent.click(panelToggle());
    await userEvent.click(screen.getByRole('link', { name: '설계' }));
    expect(await screen.findByRole('heading', { level: 1, name: '설계' })).toBeInTheDocument();
    expect(panelToggle()).toHaveAttribute('aria-expanded', 'false');

    view.unmount();
    renderRoute(BASE);
    await screen.findByRole('heading', { level: 1, name: '위키' });
    expect(panelToggle()).toHaveAttribute('aria-expanded', 'false');
    expect(within(sidebar()).queryByRole('tree')).not.toBeInTheDocument();
    await userEvent.click(panelToggle());
    expect(await within(sidebar()).findByRole('tree', { name: '위키 페이지' })).toBeInTheDocument();
  });

  it('[AC-401][AC-407] the stylesheet: a rail of 48 px from md up, sticky below the app header with the tree scrolling inside', () => {
    const css = LAYOUT_CSS.replace(/\/\*[\s\S]*?\*\//g, '');
    const desktop = /@media \(min-width: 62em\)\s*\{([\s\S]*)\}\s*$/.exec(css)?.[1] ?? '';
    expect(desktop).toMatch(/\.tf-wiki-nav\s*\{[^}]*position: sticky;[^}]*inset-block-start: calc\(56px \+ var\(--mantine-spacing-md\)\);/);
    expect(desktop).toMatch(/\.tf-wiki-nav\s*\{[^}]*max-block-size: calc\(100dvh - 56px - 2 \* var\(--mantine-spacing-md\)\);/);
    expect(desktop).toMatch(/\.tf-wiki-nav\[data-folded\]\s*\{[^}]*inline-size: 48px;/);
    expect(css).toMatch(/\.tf-wiki-nav-body\[hidden\]\s*\{\s*display: none;/);
    // Unfolded, the toggle overlays the start of the tree's header row, which keeps room for it (no row of its own).
    expect(css).toMatch(
      /\.tf-wiki-nav:not\(\[data-folded\]\):has\(\.tf-wiki-tree-header\) \.tf-wiki-nav-header\s*\{[^}]*position: absolute;/,
    );
    // The room is the toggle's real width: 44 px on a phone or with a coarse pointer (global.css touch rule — R2).
    expect(css).toMatch(
      /\.tf-wiki-nav \.tf-wiki-tree-header\s*\{\s*padding-inline-start: calc\(max\(28px, var\(--tf-touch-target, 0px\)\) \+ 4px\);/,
    );
    // While its skip link has the focus the panel is above the app header (W8 review N6 — R1): the header's z-index,
    // later in the DOM. No higher — the opened navigation drawer (`--mantine-z-index-app` + 1) stays above it (FU-02 —
    // F-UX01-2; the drawer itself is checked in E2E-15).
    expect(css).toMatch(/\.tf-wiki-nav:has\(\.skip-link:focus\)\s*\{\s*z-index: var\(--mantine-z-index-app\);/);
    expect(css).not.toMatch(/\.tf-wiki-nav:has\(\.skip-link:focus\)\s*\{[^}]*calc\(/);
    expect(css).not.toMatch(/transform:\s*(translate|scale\(|matrix)/);
    expect(TREE_CSS_FOR_LAYOUT).toMatch(/\.tf-wiki-tree-scroll\s*\{[^}]*overflow-y: auto;/);
  });
});
