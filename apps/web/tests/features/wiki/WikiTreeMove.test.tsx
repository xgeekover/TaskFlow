/// <reference types="node" />
import { readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

import type { QueryClient } from '@tanstack/react-query';
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { changeLanguage } from '@/i18n/i18n';

import { installFakeApi, json, problem } from '../../support/fake-api';
import { PERSONAL_WORKSPACE, teamWorkspace } from '../../support/fixtures';
import { installWiki, wikiPage, wikiPageId } from '../../support/fake-wiki';
import { renderRoute } from '../../test-utils';

const DESIGN = wikiPage({ id: wikiPageId(1), title: '설계', position: 0 });
const API_DOC = wikiPage({ id: wikiPageId(11), title: 'API', parentId: DESIGN.id, position: 0 });
const SCREENS = wikiPage({ id: wikiPageId(12), title: '화면', parentId: DESIGN.id, position: 1 });
const TREE_VIEW = wikiPage({ id: wikiPageId(121), title: '트리 보기', parentId: SCREENS.id, position: 0 });
const MINUTES = wikiPage({ id: wikiPageId(2), title: '회의록', position: 1 });
const ONBOARDING = wikiPage({ id: wikiPageId(3), title: '온보딩', position: 2 });
const PAGES = [DESIGN, MINUTES, ONBOARDING, API_DOC, SCREENS, TREE_VIEW];

const MOVE = '/wiki/pages/:pageId/move';
const LIST = '/workspaces/:workspaceId/wiki/pages';

function setup(pages = PAGES) {
  const workspace = teamWorkspace({ myRole: 'MEMBER' });
  const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, workspace] });
  api.on('GET', '/workspaces/:workspaceId', json(workspace));
  const wiki = installWiki(api, workspace.id, pages);
  return { api, wiki, base: `/workspaces/${workspace.id}/wiki` };
}

async function openWiki(path = '', pages = PAGES) {
  const env = setup(pages);
  const view = renderRoute(`${env.base}${path}`);
  await screen.findByRole('tree', { name: '위키 페이지' });
  return { ...env, ...view, user: userEvent.setup() };
}

const tree = () => screen.getByRole('tree', { name: '위키 페이지' });
const item = (name: string) => within(tree()).getByRole('treeitem', { name });
/** The moves' own live region — hidden and polite; the tree's `role="status"` is the filter's count. */
const liveRegion = () => {
  const region = document.querySelector<HTMLElement>('.tf-wiki-tree-moves');
  if (!region) {
    throw new Error('no live region for moves');
  }
  return region;
};
/** The shown items' titles, top to bottom, with their level ("2:API"). */
const outline = () =>
  within(tree())
    .getAllByRole('treeitem')
    .map(
      (element) =>
        `${element.getAttribute('aria-level')}:${document.getElementById(element.getAttribute('aria-labelledby') ?? '')?.textContent}`,
    );
const moveBodies = (api: ReturnType<typeof setup>['api']) => api.callsTo('POST', MOVE).map((call) => [call.path, call.body]);

const MOUSE = { pointerId: 1, pointerType: 'mouse', button: 0 } as const;
/** The row of a tree item: the element that takes the pointer and carries the drop indicator. */
const rowOf = (name: string) => {
  const row = item(name).querySelector<HTMLElement>(':scope > [data-drop-page-id]');
  if (!row) {
    throw new Error(`no row for ${name}`);
  }
  return row;
};

/**
 * No move was asked for, and the screen has settled. A move is a mutation that is pending from the moment it is asked
 * for, before its request leaves — so none pending right after the gesture means none was asked for, without waiting
 * for a request that might come late. Then React's queued work and the microtasks it chains are flushed and every load
 * has ended, so what the gesture caused (a navigation, a reload) is on screen before the test looks.
 */
async function expectNoMove(api: ReturnType<typeof setup>['api'], queryClient: QueryClient) {
  expect(queryClient.isMutating()).toBe(0);
  await act(async () => {});
  await waitFor(() => expect(queryClient.isFetching()).toBe(0));
  expect(api.callsTo('POST', MOVE)).toHaveLength(0);
}

function focus(element: HTMLElement) {
  act(() => element.focus());
}

/** A promise the test resolves itself, to hold a response back. */
function deferred() {
  let release = () => {};
  const promise = new Promise<void>((resolve) => {
    release = resolve;
  });
  return { promise, release };
}

// Read from disk like tests/app/favicon.test.ts: Vitest leaves imported stylesheets out (jsdom would not apply them).
const TREE_CSS = readFileSync(
  resolve(dirname(fileURLToPath(import.meta.url)), '../../../src/features/wiki/tree/wiki-tree.css'),
  'utf8',
);
/** The tree's source, for what its acceptance greps (the key hint, no per-row floating components). */
const TREE_SOURCE = readFileSync(
  resolve(dirname(fileURLToPath(import.meta.url)), '../../../src/features/wiki/tree/WikiTree.tsx'),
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

beforeEach(async () => {
  await changeLanguage('ko');
});

describe('moving pages by keyboard — Alt+Shift+arrows (FR-366, AC-369)', () => {
  it('Alt+Shift+Down and Up reorder among the siblings, keep the focus and announce; at the edges nothing is sent', async () => {
    const { user, api, wiki } = await openWiki();
    focus(item('회의록'));

    await user.keyboard('{Alt>}{Shift>}{ArrowDown}{/Shift}{/Alt}');
    await waitFor(() => expect(liveRegion()).toHaveTextContent("'회의록' 페이지를 맨 위 단계 3개 중 3번째로 옮겼습니다."));
    expect(moveBodies(api)).toEqual([[`/wiki/pages/${MINUTES.id}/move`, { parentId: null, afterPageId: ONBOARDING.id }]]);
    expect(outline()).toEqual(['1:설계', '1:온보딩', '1:회의록']);
    expect(item('회의록')).toHaveAttribute('aria-posinset', '3');
    await waitFor(() => expect(item('회의록')).toHaveFocus());
    expect(wiki.pages.filter((page) => page.parentId === null).map((page) => [page.title, page.position])).toEqual([
      ['설계', 0],
      ['회의록', 2],
      ['온보딩', 1],
    ]);

    // Last already: nothing is sent, and the live region says why.
    await user.keyboard('{Alt>}{Shift>}{ArrowDown}{/Shift}{/Alt}');
    expect(liveRegion()).toHaveTextContent("'회의록' 페이지는 이미 맨 뒤입니다.");
    expect(api.callsTo('POST', MOVE)).toHaveLength(1);

    await user.keyboard('{Alt>}{Shift>}{ArrowUp}{/Shift}{/Alt}');
    await waitFor(() => expect(liveRegion()).toHaveTextContent("'회의록' 페이지를 맨 위 단계 3개 중 2번째로 옮겼습니다."));
    await user.keyboard('{Alt>}{Shift>}{ArrowUp}{/Shift}{/Alt}');
    await waitFor(() => expect(liveRegion()).toHaveTextContent("'회의록' 페이지를 맨 위 단계 3개 중 1번째로 옮겼습니다."));
    expect(moveBodies(api).slice(1)).toEqual([
      [`/wiki/pages/${MINUTES.id}/move`, { parentId: null, afterPageId: DESIGN.id }],
      [`/wiki/pages/${MINUTES.id}/move`, { parentId: null, afterPageId: null }],
    ]);
    expect(outline()).toEqual(['1:회의록', '1:설계', '1:온보딩']);
    await waitFor(() => expect(item('회의록')).toHaveFocus());

    // First already.
    await user.keyboard('{Alt>}{Shift>}{ArrowUp}{/Shift}{/Alt}');
    expect(liveRegion()).toHaveTextContent("'회의록' 페이지는 이미 맨 앞입니다.");
    expect(api.callsTo('POST', MOVE)).toHaveLength(3);
  });

  it('Alt+Shift+Right indents under the previous sibling as its last child, expanding it; the first sibling cannot', async () => {
    const { user, api } = await openWiki();
    focus(item('설계'));
    await user.keyboard('{Alt>}{Shift>}{ArrowRight}{/Shift}{/Alt}');
    expect(liveRegion()).toHaveTextContent("'설계' 페이지 앞에 형제 페이지가 없어 들여 쓸 수 없습니다.");
    expect(api.callsTo('POST', MOVE)).toHaveLength(0);

    focus(item('회의록'));
    await user.keyboard('{Alt>}{Shift>}{ArrowRight}{/Shift}{/Alt}');
    await waitFor(() => expect(liveRegion()).toHaveTextContent("'회의록' 페이지를 '설계' 아래 3개 중 3번째로 옮겼습니다."));
    expect(moveBodies(api)).toEqual([[`/wiki/pages/${MINUTES.id}/move`, { parentId: DESIGN.id, afterPageId: SCREENS.id }]]);
    expect(item('설계')).toHaveAttribute('aria-expanded', 'true');
    expect(outline()).toEqual(['1:설계', '2:API', '2:화면', '2:회의록', '1:온보딩']);
    await waitFor(() => expect(item('회의록')).toHaveFocus());
  });

  it('Alt+Shift+Left outdents to right after the parent, under the grandparent; a root page cannot', async () => {
    const { user, api } = await openWiki(`/pages/${TREE_VIEW.id}`);
    await screen.findByRole('heading', { level: 1, name: '트리 보기' });
    focus(item('트리 보기'));
    await user.keyboard('{Alt>}{Shift>}{ArrowLeft}{/Shift}{/Alt}');
    await waitFor(() => expect(liveRegion()).toHaveTextContent("'트리 보기' 페이지를 '설계' 아래 3개 중 3번째로 옮겼습니다."));
    expect(moveBodies(api)).toEqual([[`/wiki/pages/${TREE_VIEW.id}/move`, { parentId: DESIGN.id, afterPageId: SCREENS.id }]]);
    expect(outline()).toEqual(['1:설계', '2:API', '2:화면', '2:트리 보기', '1:회의록', '1:온보딩']);
    await waitFor(() => expect(item('트리 보기')).toHaveFocus());
    // Still the open page.
    expect(item('트리 보기')).toHaveAttribute('aria-current', 'page');

    await user.keyboard('{Alt>}{Shift>}{ArrowLeft}{/Shift}{/Alt}');
    await waitFor(() => expect(liveRegion()).toHaveTextContent("'트리 보기' 페이지를 맨 위 단계 4개 중 2번째로 옮겼습니다."));
    expect(moveBodies(api)[1]).toEqual([`/wiki/pages/${TREE_VIEW.id}/move`, { parentId: null, afterPageId: DESIGN.id }]);

    await user.keyboard('{Alt>}{Shift>}{ArrowLeft}{/Shift}{/Alt}');
    expect(liveRegion()).toHaveTextContent("'트리 보기' 페이지는 이미 맨 위 단계라 내어 쓸 수 없습니다.");
    expect(api.callsTo('POST', MOVE)).toHaveLength(2);
  });

  it('refuses an indent that would go deeper than 10 levels with its subtree, without a request', async () => {
    // P1 › … › P8, then A and B on level 9 under P8, and C under B on level 10.
    const chain = Array.from({ length: 8 }, (_, index) =>
      wikiPage({ id: wikiPageId(201 + index), title: `P${index + 1}`, parentId: index === 0 ? null : wikiPageId(200 + index) }),
    );
    const a = wikiPage({ id: wikiPageId(301), title: 'A', parentId: wikiPageId(208), position: 0 });
    const b = wikiPage({ id: wikiPageId(302), title: 'B', parentId: wikiPageId(208), position: 1 });
    const c = wikiPage({ id: wikiPageId(303), title: 'C', parentId: b.id });
    const { user, api } = await openWiki(`/pages/${c.id}`, [...chain, a, b, c]);
    await screen.findByRole('heading', { level: 1, name: 'C' });
    expect(item('C')).toHaveAttribute('aria-level', '10');

    focus(item('B'));
    await user.keyboard('{Alt>}{Shift>}{ArrowRight}{/Shift}{/Alt}');
    expect(liveRegion()).toHaveTextContent("페이지 깊이는 10단계까지라 'B' 페이지를 들여 쓸 수 없습니다.");
    expect(api.callsTo('POST', MOVE)).toHaveLength(0);
    expect(item('B')).toHaveFocus();
  });

  it('shows the move at once, and when the server refuses it (422) puts the page back at once and reloads', async () => {
    const { user, api } = await openWiki();
    const gate = deferred();
    api.on('POST', MOVE, async () => {
      await gate.promise;
      return problem(422, 'WIKI_MOVE_INVALID');
    });
    const reloads = api.callsTo('GET', LIST).length;
    focus(item('회의록'));
    await user.keyboard('{Alt>}{Shift>}{ArrowDown}{/Shift}{/Alt}');

    // Optimistic: the new order shows before the server answers.
    await waitFor(() => expect(outline()).toEqual(['1:설계', '1:온보딩', '1:회의록']));
    await waitFor(() => expect(item('회의록')).toHaveFocus());
    gate.release();

    await waitFor(() =>
      expect(liveRegion()).toHaveTextContent(
        "'회의록' 페이지를 자기 자신이나 그 하위 페이지 아래로 옮길 수 없습니다. 원래 자리로 되돌리고 트리를 새로 불러왔습니다.",
      ),
    );
    expect(outline()).toEqual(['1:설계', '1:회의록', '1:온보딩']);
    await waitFor(() => expect(item('회의록')).toHaveFocus());
    // The screen refuses both 422s before asking, so the server knew a tree this screen does not: it is reloaded.
    expect(api.callsTo('GET', LIST).length).toBeGreaterThan(reloads);
  });

  it('a 422 from a tree changed meanwhile: the page goes back at once and the reloaded tree shows the change (review R2)', async () => {
    const { user, api, wiki } = await openWiki();
    // Someone else put 회의록 under 온보딩 meanwhile; this screen still shows both at the root.
    wiki.byTitle('회의록').parentId = ONBOARDING.id;
    wiki.byTitle('회의록').position = 0;
    wiki.byTitle('온보딩').position = 1;
    const reloads = api.callsTo('GET', LIST).length;
    focus(item('온보딩'));
    // Under the previous sibling, 회의록 — on the server one of 온보딩's own subpages.
    await user.keyboard('{Alt>}{Shift>}{ArrowRight}{/Shift}{/Alt}');

    await waitFor(() =>
      expect(liveRegion()).toHaveTextContent(
        "'온보딩' 페이지를 자기 자신이나 그 하위 페이지 아래로 옮길 수 없습니다. 원래 자리로 되돌리고 트리를 새로 불러왔습니다.",
      ),
    );
    expect(moveBodies(api)).toEqual([[`/wiki/pages/${ONBOARDING.id}/move`, { parentId: MINUTES.id, afterPageId: null }]]);
    expect(api.callsTo('GET', LIST).length).toBeGreaterThan(reloads);
    // Not the stale list from before the move: 회의록 is under 온보딩 now, so the message matches what is shown.
    expect(outline()).toEqual(['1:설계', '1:온보딩']);
    expect(item('온보딩')).toHaveAttribute('aria-expanded', 'false');
    await waitFor(() => expect(item('온보딩')).toHaveFocus());
  });

  it('a 422 LIMIT_EXCEEDED says the depth limit, puts the page back and reloads', async () => {
    const { user, api } = await openWiki();
    api.on('POST', MOVE, problem(422, 'LIMIT_EXCEEDED'));
    const reloads = api.callsTo('GET', LIST).length;
    focus(item('온보딩'));
    await user.keyboard('{Alt>}{Shift>}{ArrowRight}{/Shift}{/Alt}');
    await waitFor(() =>
      expect(liveRegion()).toHaveTextContent(
        "페이지 깊이는 10단계까지라 '온보딩' 페이지를 그 자리로 옮길 수 없습니다. 원래 자리로 되돌리고 트리를 새로 불러왔습니다.",
      ),
    );
    expect(outline()).toEqual(['1:설계', '1:회의록', '1:온보딩']);
    expect(api.callsTo('GET', LIST).length).toBeGreaterThan(reloads);
  });

  it('a stale tree (409 — afterPageId no longer a child there) reloads and says so', async () => {
    const { user, api, wiki } = await openWiki();
    // Someone else moved 온보딩 under 설계 meanwhile; this screen still shows it at the root.
    wiki.byTitle('온보딩').parentId = DESIGN.id;
    wiki.byTitle('온보딩').position = 2;
    const reloads = api.callsTo('GET', LIST).length;
    focus(item('회의록'));
    await user.keyboard('{Alt>}{Shift>}{ArrowDown}{/Shift}{/Alt}');

    await waitFor(() =>
      expect(liveRegion()).toHaveTextContent(
        "그사이 트리가 바뀌어 '회의록' 페이지를 옮기지 못했습니다. 트리를 새로 불러왔으니 다시 옮기세요.",
      ),
    );
    expect(moveBodies(api)).toEqual([[`/wiki/pages/${MINUTES.id}/move`, { parentId: null, afterPageId: ONBOARDING.id }]]);
    expect(api.callsTo('GET', LIST).length).toBeGreaterThan(reloads);
    expect(outline()).toEqual(['1:설계', '1:회의록']);
    await waitFor(() => expect(item('회의록')).toHaveFocus());
  });

  it('a page trashed meanwhile (404) reloads, says so and focuses the nearest row', async () => {
    const { user, wiki } = await openWiki();
    wiki.pages = wiki.pages.filter((page) => page.id !== MINUTES.id);
    focus(item('회의록'));
    await user.keyboard('{Alt>}{Shift>}{ArrowDown}{/Shift}{/Alt}');
    await waitFor(() =>
      expect(liveRegion()).toHaveTextContent(
        "'회의록' 페이지나 새 상위 페이지가 휴지통으로 갔거나 없어졌습니다. 트리를 새로 불러왔습니다.",
      ),
    );
    await waitFor(() => expect(screen.queryByRole('treeitem', { name: '회의록' })).not.toBeInTheDocument());
    await waitFor(() => expect(item('온보딩')).toHaveFocus());
  });
  it('one move at a time: another one while the first is on its way sends nothing and says so; no drag starts either', async () => {
    const { user, api } = await openWiki();
    const gate = deferred();
    api.on('POST', MOVE, async () => {
      await gate.promise;
      return problem(422, 'WIKI_MOVE_INVALID');
    });
    focus(item('회의록'));
    await user.keyboard('{Alt>}{Shift>}{ArrowDown}{/Shift}{/Alt}');
    await waitFor(() => expect(outline()).toEqual(['1:설계', '1:온보딩', '1:회의록']));
    await waitFor(() => expect(item('회의록')).toHaveFocus());

    await user.keyboard('{Alt>}{Shift>}{ArrowUp}{/Shift}{/Alt}');
    expect(liveRegion()).toHaveTextContent('앞선 이동을 저장하고 있습니다. 끝난 뒤 다시 옮기세요.');
    expect(api.callsTo('POST', MOVE)).toHaveLength(1);
    expect(item('회의록')).toHaveFocus();
    expect(outline()).toEqual(['1:설계', '1:온보딩', '1:회의록']);

    // A mouse drag is the same move: it does not start while one is on its way.
    Object.defineProperty(document, 'elementsFromPoint', { configurable: true, value: vi.fn(() => [rowOf('설계')]) });
    fireEvent.pointerDown(within(rowOf('온보딩')).getByText('온보딩'), { ...MOUSE, clientX: 10, clientY: 10 });
    fireEvent.pointerMove(rowOf('온보딩'), { ...MOUSE, clientX: 40, clientY: 16 });
    expect(document.querySelector('.tf-wiki-tree-ghost')).toBeNull();
    expect(rowOf('설계')).not.toHaveAttribute('data-drop');
    fireEvent.pointerUp(rowOf('온보딩'), { ...MOUSE, clientX: 40, clientY: 16 });
    Reflect.deleteProperty(document, 'elementsFromPoint');

    gate.release();
    await waitFor(() => expect(liveRegion()).toHaveTextContent('원래 자리로 되돌리고 트리를 새로 불러왔습니다.'));
    expect(api.callsTo('POST', MOVE)).toHaveLength(1);
    // Settled: the next move goes.
    await user.keyboard('{Alt>}{Shift>}{ArrowDown}{/Shift}{/Alt}');
    await waitFor(() => expect(api.callsTo('POST', MOVE)).toHaveLength(2));
  });

  it('the user going to another row while a move is on its way keeps the focus there (review R7)', async () => {
    const { user, api } = await openWiki();
    const gate = deferred();
    api.on('POST', MOVE, async () => {
      await gate.promise;
      return problem(422, 'WIKI_MOVE_INVALID');
    });
    focus(item('회의록'));
    await user.keyboard('{Alt>}{Shift>}{ArrowDown}{/Shift}{/Alt}');
    await waitFor(() => expect(outline()).toEqual(['1:설계', '1:온보딩', '1:회의록']));
    await waitFor(() => expect(item('회의록')).toHaveFocus());
    const reloads = api.callsTo('GET', LIST).length;

    // A mouse press on another row: the pointer goes down on it, then the row takes the focus.
    fireEvent.pointerDown(rowOf('설계'), { ...MOUSE, clientX: 10, clientY: 10 });
    focus(item('설계'));
    fireEvent.pointerUp(rowOf('설계'), { ...MOUSE, clientX: 10, clientY: 10 });
    gate.release();

    // The rollback and the reload re-render the tree (회의록 goes back); the focus stays where the user put it.
    await waitFor(() => expect(liveRegion()).toHaveTextContent('원래 자리로 되돌리고 트리를 새로 불러왔습니다.'));
    expect(api.callsTo('GET', LIST).length).toBeGreaterThan(reloads);
    expect(outline()).toEqual(['1:설계', '1:회의록', '1:온보딩']);
    await act(async () => {});
    expect(item('설계')).toHaveFocus();
  });

  it('opening "New page" while a move is on its way: the reload leaves the focus in the title input (W9 review N1)', async () => {
    const { user, api } = await openWiki();
    const gate = deferred();
    api.on('POST', MOVE, async () => {
      await gate.promise;
      return problem(422, 'WIKI_MOVE_INVALID');
    });
    focus(item('회의록'));
    await user.keyboard('{Alt>}{Shift>}{ArrowDown}{/Shift}{/Alt}');
    await waitFor(() => expect(item('회의록')).toHaveFocus());

    await user.click(screen.getByRole('button', { name: '새 페이지' }));
    const input = await screen.findByRole('textbox', { name: '새 페이지 제목' });
    await waitFor(() => expect(input).toHaveFocus());
    gate.release();

    // The rollback and the reload re-render the tree; the input keeps the focus.
    await waitFor(() => expect(liveRegion()).toHaveTextContent('원래 자리로 되돌리고 트리를 새로 불러왔습니다.'));
    expect(outline()).toContain('1:회의록');
    await act(async () => {});
    expect(screen.getByRole('textbox', { name: '새 페이지 제목' })).toHaveFocus();
  });

  it('renaming the moved page by keyboard while its move is on its way: the reload leaves the focus in the rename input (W9 review N1)', async () => {
    const { user, api } = await openWiki();
    const gate = deferred();
    api.on('POST', MOVE, async () => {
      await gate.promise;
      return problem(422, 'WIKI_MOVE_INVALID');
    });
    focus(item('회의록'));
    await user.keyboard('{Alt>}{Shift>}{ArrowDown}{/Shift}{/Alt}');
    await waitFor(() => expect(item('회의록')).toHaveFocus());

    // Its menu by keyboard (Shift+F10) on the moved row itself — no press on another row gives the focus back.
    await user.keyboard('{Shift>}{F10}{/Shift}');
    await user.click(await screen.findByRole('menuitem', { name: '이름 바꾸기' }));
    const input = await screen.findByRole('textbox', { name: "'회의록'의 새 제목" });
    await waitFor(() => expect(input).toHaveFocus());
    gate.release();

    await waitFor(() => expect(liveRegion()).toHaveTextContent('원래 자리로 되돌리고 트리를 새로 불러왔습니다.'));
    await act(async () => {});
    expect(screen.getByRole('textbox', { name: "'회의록'의 새 제목" })).toHaveFocus();
  });

  it('a page trashed meanwhile (404) after the user went elsewhere: the focus stays where the user put it (W9 review N2)', async () => {
    const { user, api, wiki } = await openWiki();
    const gate = deferred();
    api.on('POST', MOVE, async () => {
      await gate.promise;
      wiki.pages = wiki.pages.filter((page) => page.id !== MINUTES.id);
      return problem(404, 'RESOURCE_NOT_FOUND');
    });
    focus(item('회의록'));
    await user.keyboard('{Alt>}{Shift>}{ArrowDown}{/Shift}{/Alt}');
    await waitFor(() => expect(item('회의록')).toHaveFocus());

    // The user goes to the search box (without typing) while the move is on its way.
    const search = screen.getByRole('searchbox', { name: '제목으로 좁히기' });
    focus(search);
    gate.release();

    await waitFor(() =>
      expect(liveRegion()).toHaveTextContent("'회의록' 페이지나 새 상위 페이지가 휴지통으로 갔거나 없어졌습니다. 트리를 새로 불러왔습니다."),
    );
    await waitFor(() => expect(screen.queryByRole('treeitem', { name: '회의록' })).not.toBeInTheDocument());
    await act(async () => {});
    expect(search).toHaveFocus();
  });

  it('says where a page went in a live region of its own: the filter\'s match count stays on screen (review R8)', async () => {
    const { user } = await openWiki();
    expect(liveRegion()).toHaveAttribute('aria-live', 'polite');
    expect(liveRegion()).toBeEmptyDOMElement();
    await user.type(screen.getByRole('searchbox', { name: '제목으로 좁히기' }), '의');
    await waitFor(() => expect(outline()).toEqual(['1:회의록']));
    expect(screen.getByRole('status')).toHaveTextContent('1개 페이지가 맞습니다.');

    focus(item('회의록'));
    // The siblings the filter hides count too: after 온보딩.
    await user.keyboard('{Alt>}{Shift>}{ArrowDown}{/Shift}{/Alt}');
    await waitFor(() => expect(liveRegion()).toHaveTextContent("'회의록' 페이지를 맨 위 단계 3개 중 3번째로 옮겼습니다."));
    expect(screen.getByRole('status')).toHaveTextContent('1개 페이지가 맞습니다.');
    expect(screen.getByRole('status')).not.toHaveTextContent('옮겼습니다');
    await waitFor(() => expect(item('회의록')).toHaveFocus());
  });
});

describe('the move dialog (FR-366, AC-369)', () => {
  async function openMoveDialog(user: ReturnType<typeof userEvent.setup>, name: string) {
    focus(item(name));
    await user.keyboard('{Shift>}{F10}{/Shift}');
    await waitFor(() => expect(screen.getByRole('menuitem', { name: '하위 페이지 추가' })).toHaveFocus());
    await user.keyboard('{ArrowDown}{ArrowDown}');
    expect(screen.getByRole('menuitem', { name: '이동…' })).toHaveFocus();
    await user.keyboard('{Enter}');
    return screen.findByRole('dialog', { name: `'${name}' 이동` });
  }

  it('moves a page by keyboard alone: a new parent and a position, then the focus is back on the moved page', async () => {
    const { user, api } = await openWiki();
    const dialog = await openMoveDialog(user, '온보딩');
    const parent = within(dialog).getByRole('combobox', { name: '새 상위 페이지' });
    await waitFor(() => expect(parent).toHaveFocus());
    // Its own place first: at the root, after 회의록.
    expect(parent).toHaveValue('');
    const position = within(dialog).getByRole('combobox', { name: '위치' });
    expect(position).toHaveValue(MINUTES.id);
    expect(within(parent).getAllByRole('option').map((option) => option.textContent)).toEqual([
      '(맨 위 단계)',
      '설계',
      '설계 / API',
      '설계 / 화면',
      '설계 / 화면 / 트리 보기',
      '회의록',
    ]);

    await user.selectOptions(parent, '설계');
    // Under another parent the position starts last.
    expect(position).toHaveValue(SCREENS.id);
    expect(within(position).getAllByRole('option').map((option) => option.textContent)).toEqual([
      '맨 앞',
      "'API' 뒤",
      "'화면' 뒤",
    ]);
    await user.tab();
    expect(position).toHaveFocus();
    await user.selectOptions(position, "'API' 뒤");
    await user.tab();
    await user.tab();
    expect(within(dialog).getByRole('button', { name: '옮기기' })).toHaveFocus();
    await user.keyboard('{Enter}');

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    await waitFor(() => expect(liveRegion()).toHaveTextContent("'온보딩' 페이지를 '설계' 아래 3개 중 2번째로 옮겼습니다."));
    expect(moveBodies(api)).toEqual([[`/wiki/pages/${ONBOARDING.id}/move`, { parentId: DESIGN.id, afterPageId: API_DOC.id }]]);
    expect(outline()).toEqual(['1:설계', '2:API', '2:온보딩', '2:화면', '1:회의록']);
    await waitFor(() => expect(item('온보딩')).toHaveFocus());
  });

  it('leaves out the page and its descendants, and Esc closes it without a request, the focus back on the page', async () => {
    const { user, api } = await openWiki();
    const dialog = await openMoveDialog(user, '설계');
    const parent = within(dialog).getByRole('combobox', { name: '새 상위 페이지' });
    expect(within(parent).getAllByRole('option').map((option) => option.textContent)).toEqual([
      '(맨 위 단계)',
      '회의록',
      '온보딩',
    ]);
    await user.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    await waitFor(() => expect(item('설계')).toHaveFocus());
    expect(api.callsTo('POST', MOVE)).toHaveLength(0);
  });

  it('confirmed as it opened, it sends nothing; a parent too deep for the subtree is listed but disabled', async () => {
    const chain = Array.from({ length: 9 }, (_, index) =>
      wikiPage({ id: wikiPageId(201 + index), title: `P${index + 1}`, parentId: index === 0 ? null : wikiPageId(200 + index) }),
    );
    const leafParent = wikiPage({ id: wikiPageId(310), title: '묶음', position: 1 });
    const leaf = wikiPage({ id: wikiPageId(311), title: '잎', parentId: leafParent.id });
    const { user, api } = await openWiki('', [...chain, leafParent, leaf]);
    const dialog = await openMoveDialog(user, '묶음');
    const parent = within(dialog).getByRole('combobox', { name: '새 상위 페이지' });
    // 묶음 spans two levels: under P9 (level 9) it would reach 11.
    const p9 = within(parent).getByRole('option', { name: 'P1 / P2 / P3 / P4 / P5 / P6 / P7 / P8 / P9 — 깊이 10단계 초과' });
    expect(p9).toBeDisabled();
    expect(within(parent).getByRole('option', { name: 'P1 / P2 / P3 / P4 / P5 / P6 / P7 / P8' })).toBeEnabled();
    await user.click(within(dialog).getByRole('button', { name: '옮기기' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(api.callsTo('POST', MOVE)).toHaveLength(0);
    await waitFor(() => expect(item('묶음')).toHaveFocus());
  });
  it('a move into a closed branch opens the new parent and all its ancestors: the row stays shown and focused (review R1)', async () => {
    const { user, api } = await openWiki();
    expect(outline()).toEqual(['1:설계', '1:회의록', '1:온보딩']);
    const dialog = await openMoveDialog(user, '온보딩');
    // 트리 보기 is a grandchild of 설계, which is closed.
    await user.selectOptions(within(dialog).getByRole('combobox', { name: '새 상위 페이지' }), '설계 / 화면 / 트리 보기');
    await user.click(within(dialog).getByRole('button', { name: '옮기기' }));

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(moveBodies(api)).toEqual([[`/wiki/pages/${ONBOARDING.id}/move`, { parentId: TREE_VIEW.id, afterPageId: null }]]);
    expect(outline()).toEqual(['1:설계', '2:API', '2:화면', '3:트리 보기', '4:온보딩', '1:회의록']);
    await waitFor(() => expect(item('온보딩')).toHaveFocus());
    await waitFor(() => expect(liveRegion()).toHaveTextContent("'온보딩' 페이지를 '트리 보기' 아래 1개 중 1번째로 옮겼습니다."));
    expect(item('설계')).toHaveAttribute('aria-expanded', 'true');
    expect(item('화면')).toHaveAttribute('aria-expanded', 'true');
    expect(item('온보딩')).toHaveFocus();
  });

  it('also under the title filter: an ancestor collapsed there opens again for the moved page (review R1)', async () => {
    const { user } = await openWiki();
    await user.type(screen.getByRole('searchbox', { name: '제목으로 좁히기' }), '보');
    await waitFor(() => expect(outline()).toEqual(['1:설계', '2:화면', '3:트리 보기', '1:온보딩']));
    focus(item('설계'));
    await user.keyboard('{ArrowLeft}');
    expect(outline()).toEqual(['1:설계', '1:온보딩']);

    const dialog = await openMoveDialog(user, '온보딩');
    await user.selectOptions(within(dialog).getByRole('combobox', { name: '새 상위 페이지' }), '설계 / 화면 / 트리 보기');
    await user.click(within(dialog).getByRole('button', { name: '옮기기' }));

    await waitFor(() => expect(outline()).toEqual(['1:설계', '2:화면', '3:트리 보기', '4:온보딩']));
    await waitFor(() => expect(item('온보딩')).toHaveFocus());
    await waitFor(() => expect(liveRegion()).toHaveTextContent("'온보딩' 페이지를 '트리 보기' 아래 1개 중 1번째로 옮겼습니다."));
    expect(item('온보딩')).toHaveFocus();
  });
});

describe('dragging pages with the mouse (FR-366, AC-369)', () => {
  /** jsdom has no layout: the row under the pointer is this one, 32 px high from y = 0. */
  function pointAt(name: string) {
    const row = rowOf(name);
    vi.spyOn(row, 'getBoundingClientRect').mockReturnValue({
      x: 0,
      y: 0,
      top: 0,
      left: 0,
      bottom: 32,
      right: 240,
      width: 240,
      height: 32,
      toJSON: () => ({}),
    });
    Object.defineProperty(document, 'elementsFromPoint', { configurable: true, value: vi.fn(() => [row]) });
  }
  /** Presses on the row's title and moves past the start distance to `y` over the row `pointAt` gave. */
  function startDrag(name: string, y: number) {
    const row = rowOf(name);
    fireEvent.pointerDown(within(row).getByText(name), { ...MOUSE, clientX: 10, clientY: 10 });
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 40, clientY: y });
    return row;
  }

  afterEach(() => {
    Reflect.deleteProperty(document, 'elementsFromPoint');
  });

  it('shows before, after and inside by where the pointer is in the row, with the page as a drag image', async () => {
    const { api } = await openWiki();
    pointAt('온보딩');
    const row = startDrag('회의록', 2);
    expect(rowOf('온보딩')).toHaveAttribute('data-drop', 'before');
    expect(rowOf('회의록')).toHaveAttribute('data-drag-source');
    const ghost = document.querySelector('.tf-wiki-tree-ghost');
    expect(ghost).toHaveTextContent('회의록');
    expect(ghost).toHaveAttribute('aria-hidden', 'true');
    // Drawn from the document's body, not inside the sticky side panel (a stacking context under the app header — R3).
    expect(ghost?.parentElement).toBe(document.body);
    expect(screen.getByRole('navigation', { name: '위키 탐색' })).not.toContainElement(ghost as HTMLElement | null);

    fireEvent.pointerMove(row, { ...MOUSE, clientX: 40, clientY: 16 });
    expect(rowOf('온보딩')).toHaveAttribute('data-drop', 'inside');
    // A leaf: its bottom is the place right after it.
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 40, clientY: 30 });
    expect(rowOf('온보딩')).toHaveAttribute('data-drop', 'after');

    fireEvent.pointerUp(row, { ...MOUSE, clientX: 40, clientY: 30 });
    await waitFor(() => expect(liveRegion()).toHaveTextContent("'회의록' 페이지를 맨 위 단계 3개 중 3번째로 옮겼습니다."));
    expect(moveBodies(api)).toEqual([[`/wiki/pages/${MINUTES.id}/move`, { parentId: null, afterPageId: ONBOARDING.id }]]);
    expect(document.querySelector('.tf-wiki-tree-ghost')).toBeNull();
    expect(rowOf('온보딩')).not.toHaveAttribute('data-drop');
  });

  it('drops inside a page as its last child, expanding it, and the click that ends the drag does not open the page', async () => {
    const { api, router } = await openWiki();
    const start = router.state.location.pathname;
    pointAt('온보딩');
    const row = startDrag('회의록', 16);
    fireEvent.pointerUp(row, { ...MOUSE, clientX: 40, clientY: 16 });
    fireEvent.click(row);
    await waitFor(() => expect(liveRegion()).toHaveTextContent("'회의록' 페이지를 '온보딩' 아래 1개 중 1번째로 옮겼습니다."));
    expect(moveBodies(api)).toEqual([[`/wiki/pages/${MINUTES.id}/move`, { parentId: ONBOARDING.id, afterPageId: null }]]);
    expect(item('온보딩')).toHaveAttribute('aria-expanded', 'true');
    expect(outline()).toEqual(['1:설계', '1:온보딩', '2:회의록']);
    expect(router.state.location.pathname).toBe(start);
  });

  it('refuses the dragged page and its descendants as targets: no indicator, no request', async () => {
    const { api, queryClient } = await openWiki(`/pages/${TREE_VIEW.id}`);
    await screen.findByRole('heading', { level: 1, name: '트리 보기' });
    pointAt('트리 보기');
    const row = startDrag('설계', 16);
    expect(rowOf('트리 보기')).toHaveAttribute('data-drop', 'none');
    expect(rowOf('트리 보기')).toHaveAttribute('data-drag-source');
    expect(rowOf('화면')).toHaveAttribute('data-drag-source');
    expect(rowOf('회의록')).not.toHaveAttribute('data-drag-source');

    pointAt('설계');
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 40, clientY: 30 });
    expect(rowOf('설계')).toHaveAttribute('data-drop', 'none');
    fireEvent.pointerUp(row, { ...MOUSE, clientX: 40, clientY: 30 });
    await expectNoMove(api, queryClient);
    expect(document.querySelector('.tf-wiki-tree-ghost')).toBeNull();
  });

  it('Esc cancels a drag without a request, and the release and click after it do nothing', async () => {
    const { api, router, queryClient } = await openWiki();
    const start = router.state.location.pathname;
    pointAt('온보딩');
    const row = startDrag('회의록', 16);
    expect(rowOf('온보딩')).toHaveAttribute('data-drop', 'inside');
    fireEvent.keyDown(window, { key: 'Escape' });
    await waitFor(() => expect(rowOf('온보딩')).not.toHaveAttribute('data-drop'));
    expect(document.querySelector('.tf-wiki-tree-ghost')).toBeNull();

    fireEvent.pointerUp(row, { ...MOUSE, clientX: 40, clientY: 16 });
    fireEvent.click(row);
    await expectNoMove(api, queryClient);
    expect(router.state.location.pathname).toBe(start);
    expect(outline()).toEqual(['1:설계', '1:회의록', '1:온보딩']);
  });

  it('a press that does not travel the start distance stays a click: it opens the page', async () => {
    const { api, router } = await openWiki();
    pointAt('온보딩');
    const row = rowOf('회의록');
    fireEvent.pointerDown(within(row).getByText('회의록'), { ...MOUSE, clientX: 10, clientY: 10 });
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 12, clientY: 11 });
    expect(rowOf('온보딩')).not.toHaveAttribute('data-drop');
    fireEvent.pointerUp(row, { ...MOUSE, clientX: 12, clientY: 11 });
    fireEvent.click(row);
    expect(await screen.findByRole('heading', { level: 1, name: '회의록' })).toBeInTheDocument();
    expect(router.state.location.pathname).toMatch(new RegExp(`/wiki/pages/${MINUTES.id}$`));
    expect(api.callsTo('POST', MOVE)).toHaveLength(0);
  });

  it('the bottom of an expanded parent puts the page above its first child, where the line is drawn (review R4)', async () => {
    const { api } = await openWiki(`/pages/${SCREENS.id}`);
    await screen.findByRole('heading', { level: 1, name: '화면' });
    expect(outline()).toEqual(['1:설계', '2:API', '2:화면', '1:회의록', '1:온보딩']);
    pointAt('설계');
    const row = startDrag('온보딩', 30);
    // The line at the parent row's bottom edge — right above API, its first child — from the children's indent.
    expect(rowOf('설계')).toHaveAttribute('data-drop', 'first');
    expect(rowOf('설계').style.getPropertyValue('--tf-wiki-tree-drop-indent')).toBe('calc(var(--mantine-spacing-md) * 1)');

    fireEvent.pointerUp(row, { ...MOUSE, clientX: 40, clientY: 30 });
    await waitFor(() => expect(liveRegion()).toHaveTextContent("'온보딩' 페이지를 '설계' 아래 3개 중 1번째로 옮겼습니다."));
    expect(moveBodies(api)).toEqual([[`/wiki/pages/${ONBOARDING.id}/move`, { parentId: DESIGN.id, afterPageId: null }]]);
    expect(outline()).toEqual(['1:설계', '2:온보딩', '2:API', '2:화면', '1:회의록']);
    expect(rowOf('설계')).not.toHaveAttribute('data-drop');
  });

  it('the bottom of a collapsed parent stays "after": the page goes right after it, its next sibling (review R4)', async () => {
    const { api } = await openWiki(`/pages/${SCREENS.id}`);
    await screen.findByRole('heading', { level: 1, name: '화면' });
    // 화면 has a child (트리 보기), closed.
    expect(item('화면')).toHaveAttribute('aria-expanded', 'false');
    pointAt('화면');
    const row = startDrag('온보딩', 30);
    expect(rowOf('화면')).toHaveAttribute('data-drop', 'after');

    fireEvent.pointerUp(row, { ...MOUSE, clientX: 40, clientY: 30 });
    await waitFor(() => expect(liveRegion()).toHaveTextContent("'온보딩' 페이지를 '설계' 아래 3개 중 3번째로 옮겼습니다."));
    expect(moveBodies(api)).toEqual([[`/wiki/pages/${ONBOARDING.id}/move`, { parentId: DESIGN.id, afterPageId: SCREENS.id }]]);
    expect(outline()).toEqual(['1:설계', '2:API', '2:화면', '2:온보딩', '1:회의록']);
  });

  it('a drag whose row leaves the tree meanwhile ends when the browser reports the lost capture: no ghost (review R6)', async () => {
    const { api, wiki, queryClient } = await openWiki();
    pointAt('온보딩');
    startDrag('회의록', 16);
    expect(document.querySelector('.tf-wiki-tree-ghost')).not.toBeNull();
    // Someone else trashed 회의록: a reload takes its row away mid-drag.
    wiki.pages = wiki.pages.filter((page) => page.id !== MINUTES.id);
    await act(() => queryClient.invalidateQueries());
    await waitFor(() => expect(screen.queryByRole('treeitem', { name: '회의록' })).not.toBeInTheDocument());

    // The capture went with the row: the browser tells the document, not the (gone) row.
    fireEvent(document, new Event('lostpointercapture'));
    await waitFor(() => expect(document.querySelector('.tf-wiki-tree-ghost')).toBeNull());
    expect(rowOf('온보딩')).not.toHaveAttribute('data-drop');
    await expectNoMove(api, queryClient);
  });

  it('every press starts afresh: after a drag whose row went away, a click with a little jitter opens the page (review R6)', async () => {
    const { api, wiki, queryClient } = await openWiki();
    pointAt('온보딩');
    startDrag('회의록', 16);
    wiki.pages = wiki.pages.filter((page) => page.id !== MINUTES.id);
    await act(() => queryClient.invalidateQueries());
    await waitFor(() => expect(screen.queryByRole('treeitem', { name: '회의록' })).not.toBeInTheDocument());

    // No pointer event reached the tree since: the next press clears what that drag left.
    const row = rowOf('온보딩');
    fireEvent.pointerDown(within(row).getByText('온보딩'), { ...MOUSE, clientX: 10, clientY: 10 });
    expect(document.querySelector('.tf-wiki-tree-ghost')).toBeNull();
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 11, clientY: 11 });
    expect(row).not.toHaveAttribute('data-drop');
    fireEvent.pointerUp(row, { ...MOUSE, clientX: 11, clientY: 11 });
    fireEvent.click(row);
    expect(queryClient.isMutating()).toBe(0);
    expect(await screen.findByRole('heading', { level: 1, name: '온보딩' })).toBeInTheDocument();
    expect(api.callsTo('POST', MOVE)).toHaveLength(0);
  });

  it('a release that no row takes (outside the tree) ends the drag without a request', async () => {
    const { api, queryClient } = await openWiki();
    pointAt('온보딩');
    startDrag('회의록', 16);
    expect(document.querySelector('.tf-wiki-tree-ghost')).not.toBeNull();
    fireEvent.pointerUp(document.body, { ...MOUSE, clientX: 400, clientY: 400 });
    await waitFor(() => expect(document.querySelector('.tf-wiki-tree-ghost')).toBeNull());
    await expectNoMove(api, queryClient);
  });

  it('rows do not select the titles a drag passes over; the inline title input stays selectable (review R5)', async () => {
    expect(cssRule('.tf-wiki-tree-row')).toMatchObject({ 'user-select': 'none', '-webkit-user-select': 'none' });
    expect(cssRule('.tf-wiki-tree-row input')).toMatchObject({ 'user-select': 'text', '-webkit-user-select': 'text' });
    // The rename input is inside its row, so that rule is the one it gets.
    const { user } = await openWiki();
    focus(item('회의록'));
    await user.keyboard('{Shift>}{F10}{/Shift}');
    await waitFor(() => expect(screen.getByRole('menuitem', { name: '하위 페이지 추가' })).toHaveFocus());
    await user.keyboard('{ArrowDown}{Enter}');
    const input = await screen.findByRole('textbox', { name: "'회의록'의 새 제목" });
    expect(input.closest('.tf-wiki-tree-row')).toBe(rowOf('회의록'));
    // The line above the first child sits at the parent row's bottom edge, from the children's indent.
    expect(cssRule(".tf-wiki-tree-row[data-drop='first']::after")).toMatchObject({
      bottom: '0',
      'inset-inline': 'var(--tf-wiki-tree-drop-indent, 0) 0',
    });
  });
});

describe('a parent\'s chevron under the mouse (2026-12-13 — the click used to open the page, D-138)', () => {
  /** jsdom has no pointer capture; a browser's capture would retarget the click to the row (the bug). */
  let capture: ReturnType<typeof vi.fn>;
  beforeEach(() => {
    capture = vi.fn();
    Object.defineProperty(Element.prototype, 'setPointerCapture', { configurable: true, writable: true, value: capture });
  });
  afterEach(() => {
    Reflect.deleteProperty(Element.prototype, 'setPointerCapture');
  });

  const chevronOf = (name: string) => {
    const chevron = rowOf(name).querySelector<HTMLElement>('.tf-wiki-tree-toggle');
    if (!chevron) {
      throw new Error(`no chevron for ${name}`);
    }
    return chevron;
  };

  it('[AC-395] a mouse press on the chevron is not captured by the row and its click folds the page without opening it; a press on the title is captured', async () => {
    const { api, router, queryClient } = await openWiki();
    const start = router.state.location.pathname;
    const chevron = chevronOf('설계');
    expect(chevron).toHaveAttribute('aria-hidden', 'true');
    expect(chevron).not.toHaveAttribute('tabindex');

    fireEvent.pointerDown(chevron, { ...MOUSE, clientX: 10, clientY: 10 });
    expect(capture).not.toHaveBeenCalled();
    fireEvent.pointerUp(chevron, { ...MOUSE, clientX: 10, clientY: 10 });
    fireEvent.click(chevron);
    expect(item('설계')).toHaveAttribute('aria-expanded', 'true');
    expect(item('API')).toBeInTheDocument();
    expect(item('설계')).toHaveFocus();

    fireEvent.pointerDown(chevronOf('설계'), { ...MOUSE, clientX: 10, clientY: 10 });
    fireEvent.pointerUp(chevronOf('설계'), { ...MOUSE, clientX: 10, clientY: 10 });
    fireEvent.click(chevronOf('설계'));
    expect(item('설계')).toHaveAttribute('aria-expanded', 'false');
    expect(within(tree()).queryByRole('treeitem', { name: 'API' })).not.toBeInTheDocument();
    expect(capture).not.toHaveBeenCalled();
    await expectNoMove(api, queryClient);
    expect(router.state.location.pathname).toBe(start);

    // The title: the row captures the press (a drag may start from it), and its click opens the page.
    fireEvent.pointerDown(within(rowOf('설계')).getByText('설계'), { ...MOUSE, clientX: 10, clientY: 10 });
    expect(capture).toHaveBeenCalledTimes(1);
    expect(capture).toHaveBeenCalledWith(MOUSE.pointerId);
    expect(capture.mock.contexts[0]).toBe(rowOf('설계'));
    fireEvent.pointerUp(rowOf('설계'), { ...MOUSE, clientX: 10, clientY: 10 });
    fireEvent.click(rowOf('설계'));
    expect(await screen.findByRole('heading', { level: 1, name: '설계' })).toBeInTheDocument();
    expect(router.state.location.pathname).toMatch(new RegExp(`/wiki/pages/${DESIGN.id}$`));
  });

  it('[AC-395] a leaf\'s empty chevron box is part of its row: a press there is captured and its click opens the page', async () => {
    const { router } = await openWiki();
    const chevron = chevronOf('회의록');
    expect(chevron).not.toHaveAttribute('data-tree-control');
    fireEvent.pointerDown(chevron, { ...MOUSE, clientX: 10, clientY: 10 });
    expect(capture).toHaveBeenCalledTimes(1);
    fireEvent.pointerUp(rowOf('회의록'), { ...MOUSE, clientX: 10, clientY: 10 });
    fireEvent.click(chevron);
    expect(await screen.findByRole('heading', { level: 1, name: '회의록' })).toBeInTheDocument();
    expect(router.state.location.pathname).toMatch(new RegExp(`/wiki/pages/${MINUTES.id}$`));
  });

  it('[AC-395] the row\'s "+" and "…" never start a drag either', async () => {
    const { api, queryClient } = await openWiki();
    fireEvent.pointerDown(within(rowOf('온보딩')).getByRole('button', { name: "'온보딩'에 하위 페이지 추가" }), {
      ...MOUSE,
      clientX: 10,
      clientY: 10,
    });
    fireEvent.pointerDown(within(rowOf('온보딩')).getByRole('button', { name: "'온보딩' 동작" }), {
      ...MOUSE,
      clientX: 10,
      clientY: 10,
    });
    expect(capture).not.toHaveBeenCalled();
    fireEvent.pointerMove(rowOf('온보딩'), { ...MOUSE, clientX: 60, clientY: 40 });
    expect(document.querySelector('.tf-wiki-tree-ghost')).toBeNull();
    await expectNoMove(api, queryClient);
  });
});

describe('the tree\'s look (wiki-tree.css — 2026-12-13, D-138)', () => {
  /** The stylesheet without comments — what the grep acceptance checks read. */
  const css = TREE_CSS.replace(/\/\*[\s\S]*?\*\//g, '');

  it('[AC-405] rows are 14 px text at least 28 px high; the chevron is a 24 px target', () => {
    expect(cssRule('.tf-wiki-tree-row')).toMatchObject({
      'font-size': 'var(--mantine-font-size-sm)',
      'min-height': 'var(--tf-wiki-tree-row-height, 28px)',
    });
    // 28 px, or the 44 px touch target on a phone or with a coarse pointer (global.css), which the guides follow (R5).
    expect(cssRule('.tf-wiki-tree')).toMatchObject({ '--tf-wiki-tree-row-height': 'max(28px, var(--tf-touch-target, 0px))' });
    expect(cssRule('.tf-wiki-tree-toggle')).toMatchObject({ width: '24px', height: '24px' });
  });

  it('[AC-403] nested rows get dotted, decorative guides from logical properties and Mantine colours; the top level none', () => {
    expect(cssRule('.tf-wiki-tree-group > li::before')).toMatchObject({
      'border-inline-start': '1px dotted var(--mantine-color-default-border)',
    });
    expect(cssRule('.tf-wiki-tree-group > li::after')).toMatchObject({
      'border-block-start': '1px dotted var(--mantine-color-default-border)',
    });
    expect(cssRule('.tf-wiki-tree-group > li::before')).toMatchObject({ 'pointer-events': 'none', content: "''" });
    // Only groups' children: no rule draws on the top level's `li`.
    expect(css).not.toMatch(/\.tf-wiki-tree\s*>\s*li/);
    // A row showing a drop indicator is above the guides.
    expect(cssRule('.tf-wiki-tree-row[data-drop]')).toMatchObject({ position: 'relative', 'z-index': '1' });
    // No colour literals; no physical inline properties outside the drag image's rule.
    expect(css).not.toMatch(/#[0-9a-f]{3,8}\b|rgba?\(/i);
    const withoutGhost = css.replace(/\.tf-wiki-tree-ghost\s*\{[^}]*\}/, '');
    expect(withoutGhost).not.toMatch(/(^|[\s;{])(left|right|margin-left|margin-right|padding-left|padding-right)\s*:/);
  });

  it('[AC-406] "+" and "…" fade in on hover, focus, the open page and an open menu; always shown without hover; no transition with reduced motion', () => {
    // Outside the media queries (which turn them on again) the buttons start faded out.
    const base = css.replace(/@media[^{]*\{(?:[^{}]*\{[^{}]*\})*[^{}]*\}/g, '');
    expect(base).toMatch(/\.tf-wiki-tree-row-action\s*\{\s*opacity: 0;\s*transition: opacity 120ms ease;\s*\}/);
    expect(cssRule('.tf-wiki-tree-row:hover .tf-wiki-tree-row-action')).toMatchObject({ opacity: '1' });
    expect(cssRule('.tf-wiki-tree-row:focus-within .tf-wiki-tree-row-action')).toMatchObject({ opacity: '1' });
    expect(cssRule('.tf-wiki-tree-item:focus > .tf-wiki-tree-row .tf-wiki-tree-row-action')).toMatchObject({ opacity: '1' });
    expect(cssRule('.tf-wiki-tree-row[data-current] .tf-wiki-tree-row-action')).toMatchObject({ opacity: '1' });
    expect(cssRule(".tf-wiki-tree-row-action[aria-expanded='true']")).toMatchObject({ opacity: '1' });
    expect(css).toMatch(/@media \(hover: none\), \(pointer: coarse\)\s*\{\s*\.tf-wiki-tree-row-action\s*\{\s*opacity: 1;/);
    expect(css).toMatch(/@media \(prefers-reduced-motion: reduce\)\s*\{[^}]*\.tf-wiki-tree-row-action[^{]*\{\s*transition: none;/);
  });

  it('[AC-399][AC-409] the tree renders the key hint only visually hidden, and no Tooltip, Popover or Collapse', () => {
    expect(TREE_SOURCE.match(/tree\.hint/g)).toHaveLength(1);
    expect(TREE_SOURCE).toMatch(/<VisuallyHidden id=\{`\$\{prefix\}-hint`\}>\{t\('tree\.hint'\)\}<\/VisuallyHidden>/);
    const mantineImport = /import \{([^}]*)\} from '@mantine\/core'/.exec(TREE_SOURCE)?.[1] ?? '';
    expect(mantineImport).not.toMatch(/\b(Tooltip|Popover|Collapse)\b/);
  });
});
