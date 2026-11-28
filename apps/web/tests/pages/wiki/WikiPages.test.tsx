import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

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
});
