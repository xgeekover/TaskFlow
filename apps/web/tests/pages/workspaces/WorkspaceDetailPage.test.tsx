import { screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import { changeLanguage } from '@/i18n/i18n';

import { type FakeApi, installFakeApi, json, noContent, problem } from '../../support/fake-api';
import {
  meAsMember,
  member,
  memberPage,
  OTHER_MEMBER_ID,
  PERSONAL_WORKSPACE,
  TEAM_WORKSPACE_ID,
  teamWorkspace,
  USER,
} from '../../support/fixtures';
import { normalizeSpaces, renderRoute } from '../../test-utils';

type Workspace = ReturnType<typeof teamWorkspace>;
type Member = ReturnType<typeof member>;

interface Setup {
  workspace?: Workspace;
  members?: Member[];
}

async function openWorkspace({ workspace = teamWorkspace(), members = [meAsMember(), member()] }: Setup = {}) {
  const workspaces = workspace.id === PERSONAL_WORKSPACE.id ? [PERSONAL_WORKSPACE] : [PERSONAL_WORKSPACE, workspace];
  const api = installFakeApi({ workspaces });
  api.on('GET', '/workspaces/:workspaceId', json(workspace));
  api.on('GET', '/workspaces/:workspaceId/members', json(memberPage(members)));
  api.on('GET', '/workspaces/:workspaceId/teams', json({ items: [] }));
  const view = renderRoute(`/workspaces/${workspace.id}`);
  await screen.findByRole('heading', { level: 1 });
  await screen.findByRole('table', { name: '구성원 목록' });
  return { api, ...view, user: userEvent.setup() };
}

function membersRegion() {
  return screen.getByRole('region', { name: '구성원' });
}

function row(name: string): HTMLElement {
  const cell = within(membersRegion()).getByRole('rowheader', { name: new RegExp(`^${name}`) });
  const tableRow = cell.closest('tr');
  if (!tableRow) {
    throw new Error(`No row for ${name}`);
  }
  return tableRow;
}

async function chooseRole(api: FakeApi, user: ReturnType<typeof userEvent.setup>, label: string) {
  await user.click(screen.getByRole('combobox', { name: '김철수의 역할' }));
  await user.click(await screen.findByRole('option', { name: label }));
  return api;
}

describe('workspace management by role (SCR-06, D-013, AC-006)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('gives an OWNER every control, including making someone an owner', async () => {
    const { user } = await openWorkspace();

    expect(screen.getByRole('heading', { level: 1, name: '디자인팀' })).toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: '이름' })).toHaveValue('디자인팀');
    expect(within(membersRegion()).getByRole('button', { name: '구성원 추가' })).toBeInTheDocument();
    expect(row('홍길동')).toHaveTextContent('(나)');

    await user.click(screen.getByRole('combobox', { name: '김철수의 역할' }));
    const options = within(await screen.findByRole('listbox')).getAllByRole('option');
    expect(options.map((option) => option.textContent)).toEqual(['소유자', '관리자', '구성원']);
  });

  it('lets an ADMIN switch MEMBER ↔ ADMIN only, and shows owners as text', async () => {
    const { user } = await openWorkspace({
      workspace: teamWorkspace({ myRole: 'ADMIN' }),
      members: [
        meAsMember({ role: 'ADMIN' }),
        member(),
        member({ userId: '0192f5d0-0000-7000-8000-0000000000a3', displayName: '오너', role: 'OWNER' }),
      ],
    });

    expect(within(row('오너')).queryByRole('combobox')).not.toBeInTheDocument();
    expect(row('오너')).toHaveTextContent('소유자');
    expect(screen.getByText('소유자 지정과 소유자의 역할 변경은 소유자만 할 수 있습니다.')).toBeInTheDocument();

    await user.click(screen.getByRole('combobox', { name: '김철수의 역할' }));
    const options = within(await screen.findByRole('listbox')).getAllByRole('option');
    expect(options.map((option) => option.textContent)).toEqual(['관리자', '구성원']);
  });

  it('shows a MEMBER the workspace read-only, without management controls', async () => {
    await openWorkspace({ workspace: teamWorkspace({ myRole: 'MEMBER' }), members: [meAsMember({ role: 'MEMBER' })] });

    expect(screen.queryByRole('textbox', { name: '이름' })).not.toBeInTheDocument();
    expect(screen.getByText('디자인 작업 공간')).toBeInTheDocument();
    expect(screen.getByText('이름과 설명은 소유자와 관리자만 바꿀 수 있습니다.')).toBeInTheDocument();
    expect(within(membersRegion()).queryByRole('button', { name: '구성원 추가' })).not.toBeInTheDocument();
    expect(within(membersRegion()).queryByRole('combobox')).not.toBeInTheDocument();
    expect(screen.getByText('구성원 추가와 역할 변경은 소유자와 관리자만 할 수 있습니다.')).toBeInTheDocument();
  });

  it('explains instead of offering member management in a PERSONAL workspace (FR-002)', async () => {
    await openWorkspace({ workspace: PERSONAL_WORKSPACE, members: [meAsMember()] });

    expect(screen.getByRole('heading', { level: 1, name: '개인 워크스페이스' })).toBeInTheDocument();
    expect(
      screen.getByText(
        '개인 워크스페이스에는 구성원을 추가하거나 역할을 바꿀 수 없습니다. 함께 일하려면 팀 워크스페이스를 만드세요.',
      ),
    ).toBeInTheDocument();
    expect(within(membersRegion()).queryByRole('button', { name: '구성원 추가' })).not.toBeInTheDocument();
    expect(within(membersRegion()).queryByRole('combobox')).not.toBeInTheDocument();
    expect(screen.queryByRole('textbox', { name: '이름' })).not.toBeInTheDocument();
  });

  it('shows "not found or no access" for a workspace I cannot read, revealing nothing (D-010)', async () => {
    const api = installFakeApi();
    api.on('GET', '/workspaces/:workspaceId', problem(404, 'RESOURCE_NOT_FOUND'));
    api.on('GET', '/workspaces/:workspaceId/members', problem(404, 'RESOURCE_NOT_FOUND'));
    renderRoute(`/workspaces/${TEAM_WORKSPACE_ID}`);

    expect(
      await screen.findByRole('heading', { level: 1, name: '찾을 수 없거나 접근 권한이 없습니다' }),
    ).toBeInTheDocument();
    expect(screen.getByRole('link', { name: '대시보드로 이동' })).toHaveAttribute('href', '/');
    expect(screen.queryByRole('table')).not.toBeInTheDocument();
  });

  it('shows join times in the user time zone and language (D-007)', async () => {
    await openWorkspace();

    expect(normalizeSpaces(row('김철수').textContent)).toContain('2026. 10. 26. 오전 12:30');
  });
});

describe('adding a member (FR-006, AC-005)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  async function submitAdd(user: ReturnType<typeof userEvent.setup>, email = 'newbie@example.com') {
    await user.click(within(membersRegion()).getByRole('button', { name: '구성원 추가' }));
    const dialog = await screen.findByRole('dialog', { name: '구성원 추가' });
    await user.type(within(dialog).getByRole('textbox', { name: '이메일' }), email);
    await user.click(within(dialog).getByRole('radio', { name: '관리자' }));
    await user.click(within(dialog).getByRole('button', { name: '추가' }));
    return dialog;
  }

  it('adds a registered user with a role, confirms and refreshes the list', async () => {
    const { api, user } = await openWorkspace();
    const added = member({ userId: '0192f5d0-0000-7000-8000-0000000000a4', displayName: '뉴비', role: 'ADMIN' });
    api.on('POST', '/workspaces/:workspaceId/members', json(added, 201));
    const addButton = within(membersRegion()).getByRole('button', { name: '구성원 추가' });
    const listRequests = api.callsTo('GET', '/workspaces/:workspaceId/members').length;

    await submitAdd(user);

    expect(await screen.findByText('뉴비 님을 구성원으로 추가했습니다.')).toBeInTheDocument();
    expect(api.callsTo('POST', '/workspaces/:workspaceId/members')[0]?.body).toEqual({
      email: 'newbie@example.com',
      role: 'ADMIN',
    });
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    await waitFor(() => expect(addButton).toHaveFocus());
    expect(api.callsTo('GET', '/workspaces/:workspaceId/members').length).toBeGreaterThan(listRequests);
  });

  it.each([
    [422, 'USER_NOT_REGISTERED', '이 이메일로 가입한 사용자가 없습니다. 상대방이 먼저 가입해야 추가할 수 있습니다.'],
    [409, 'MEMBER_ALREADY_EXISTS', '이미 구성원입니다.'],
  ] as const)('shows %i %s under the email input', async (status, code, message) => {
    const { api, user } = await openWorkspace();
    api.on('POST', '/workspaces/:workspaceId/members', problem(status, code));

    const dialog = await submitAdd(user);

    const email = within(dialog).getByRole('textbox', { name: '이메일' });
    await waitFor(() => expect(email).toHaveAccessibleDescription(expect.stringContaining(message)));
    expect(email).toHaveFocus();
  });

  it('names the limit that was hit (422 LIMIT_EXCEEDED)', async () => {
    const { api, user } = await openWorkspace();
    api.on('POST', '/workspaces/:workspaceId/members', problem(422, 'LIMIT_EXCEEDED'));

    const dialog = await submitAdd(user);

    expect(await within(dialog).findByRole('alert')).toHaveTextContent(
      '구성원이 이미 1000명이거나, 상대방이 이미 워크스페이스 100개에 속해 있어 추가할 수 없습니다.',
    );
  });

  it('tells when to try again after 429 (member-add limit)', async () => {
    const { api, user } = await openWorkspace();
    api.on('POST', '/workspaces/:workspaceId/members', () => problem(429, 'RATE_LIMITED', {}, { 'Retry-After': '600' }));

    const dialog = await submitAdd(user);

    expect(await within(dialog).findByRole('alert')).toHaveTextContent(/이후에 다시 시도해 주세요/);
  });
});

describe('changing a role (FR-007, AC-007)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('sends the new role with the member row version and confirms', async () => {
    const { api, user } = await openWorkspace();
    api.on('PATCH', '/workspaces/:workspaceId/members/:userId', json(member({ role: 'ADMIN', version: 2 })));

    await chooseRole(api, user, '관리자');

    expect(await screen.findByText("김철수 님의 역할을 '관리자'(으)로 바꿨습니다.")).toBeInTheDocument();
    const [request] = api.callsTo('PATCH', '/workspaces/:workspaceId/members/:userId');
    expect(request?.path).toBe(`/workspaces/${TEAM_WORKSPACE_ID}/members/${OTHER_MEMBER_ID}`);
    expect(request?.body).toEqual({ role: 'ADMIN', version: 1 });
  });

  it('on 409 loads the latest roles, then re-applies with the server version only when asked', async () => {
    const { api, user } = await openWorkspace();
    api.on('PATCH', '/workspaces/:workspaceId/members/:userId', problem(409, 'VERSION_CONFLICT', { currentVersion: 5 }));

    await chooseRole(api, user, '관리자');

    expect(await screen.findByRole('dialog', { name: '다른 곳에서 먼저 변경되었습니다' })).toBeInTheDocument();
    expect(api.callsTo('PATCH', '/workspaces/:workspaceId/members/:userId')).toHaveLength(1);
    api.on('PATCH', '/workspaces/:workspaceId/members/:userId', json(member({ role: 'ADMIN', version: 6 })));

    await user.click(screen.getByRole('button', { name: '내 변경 다시 적용' }));

    expect(await screen.findByText("김철수 님의 역할을 '관리자'(으)로 바꿨습니다.")).toBeInTheDocument();
    expect(api.callsTo('PATCH', '/workspaces/:workspaceId/members/:userId')[1]?.body).toEqual({
      role: 'ADMIN',
      version: 5,
    });
  });

  it('explains 422 LAST_OWNER_REQUIRED', async () => {
    const { api, user } = await openWorkspace();
    api.on('PATCH', '/workspaces/:workspaceId/members/:userId', problem(422, 'LAST_OWNER_REQUIRED'));

    await chooseRole(api, user, '관리자');

    expect(
      await screen.findByText(
        '워크스페이스에는 소유자가 한 명 이상 있어야 합니다. 먼저 다른 구성원을 소유자로 지정하세요.',
      ),
    ).toBeInTheDocument();
  });

  it('on 403 says so and reloads the workspace (my role may have changed)', async () => {
    const { api, user } = await openWorkspace();
    api.on('PATCH', '/workspaces/:workspaceId/members/:userId', problem(403, 'ACCESS_DENIED'));
    const loads = api.callsTo('GET', '/workspaces/:workspaceId').length;
    api.on('GET', '/workspaces/:workspaceId', json(teamWorkspace({ myRole: 'MEMBER' })));

    await chooseRole(api, user, '관리자');

    expect(await screen.findByText('이 작업을 할 권한이 없습니다.')).toBeInTheDocument();
    await waitFor(() => expect(api.callsTo('GET', '/workspaces/:workspaceId').length).toBeGreaterThan(loads));
    await waitFor(() =>
      expect(within(membersRegion()).queryByRole('button', { name: '구성원 추가' })).not.toBeInTheDocument(),
    );
  });
});

describe('renaming a workspace (FR-005, AC-014)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('saves with the workspace version and offers re-apply / discard on 409', async () => {
    const { api, user } = await openWorkspace();
    api.on('PATCH', '/workspaces/:workspaceId', problem(409, 'VERSION_CONFLICT', { currentVersion: 5 }));
    api.on('GET', '/workspaces/:workspaceId', json(teamWorkspace({ name: '디자인본부', version: 5 })));

    await user.clear(screen.getByRole('textbox', { name: '이름' }));
    await user.type(screen.getByRole('textbox', { name: '이름' }), '디자인실');
    await user.click(within(screen.getByRole('region', { name: '기본 정보' })).getByRole('button', { name: '저장' }));

    expect(await screen.findByRole('dialog', { name: '다른 곳에서 먼저 변경되었습니다' })).toBeInTheDocument();
    expect(api.callsTo('PATCH', '/workspaces/:workspaceId')[0]?.body).toEqual({ version: 4, name: '디자인실' });

    await user.click(screen.getByRole('button', { name: '버리기' }));

    expect(screen.getByRole('textbox', { name: '이름' })).toHaveValue('디자인본부');
    expect(api.callsTo('PATCH', '/workspaces/:workspaceId')).toHaveLength(1);
  });

  it('clears the description with null', async () => {
    const { api, user } = await openWorkspace();
    api.on('PATCH', '/workspaces/:workspaceId', (call) => json({ ...teamWorkspace(), ...(call.body as object), version: 5 }));

    await user.clear(screen.getByRole('textbox', { name: '설명' }));
    await user.click(within(screen.getByRole('region', { name: '기본 정보' })).getByRole('button', { name: '저장' }));

    expect(await screen.findByText('워크스페이스 정보를 저장했습니다.')).toBeInTheDocument();
    expect(api.callsTo('PATCH', '/workspaces/:workspaceId')[0]?.body).toEqual({ version: 4, description: null });
  });
});

describe('member search and pages live in the URL', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('searches by name or email and offers to clear an empty result', async () => {
    const { api, router, user } = await openWorkspace();
    api.on('GET', '/workspaces/:workspaceId/members', (call) =>
      json(memberPage(call.query.get('q') === 'nobody' ? [] : [meAsMember(), member()])),
    );

    await user.type(screen.getByRole('searchbox', { name: '구성원 검색' }), 'nobody');

    expect(await screen.findByText('검색어와 일치하는 구성원이 없습니다.')).toBeInTheDocument();
    expect(router.state.location.search).toBe('?q=nobody');
    expect(api.callsTo('GET', '/workspaces/:workspaceId/members').at(-1)?.query.get('q')).toBe('nobody');

    await user.click(screen.getByRole('button', { name: '검색어 지우기' }));
    expect(await screen.findByRole('table', { name: '구성원 목록' })).toBeInTheDocument();
    expect(router.state.location.search).toBe('');
  });

  it('pages with labelled controls; the URL page is 1-based, the API page 0-based', async () => {
    const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
    api.on('GET', '/workspaces/:workspaceId', json(teamWorkspace()));
    api.on('GET', '/workspaces/:workspaceId/teams', json({ items: [] }));
    api.on('GET', '/workspaces/:workspaceId/members', (call) =>
      json(memberPage([meAsMember(), member()], { page: Number(call.query.get('page')), totalElements: 25, totalPages: 2 })),
    );
    const user = userEvent.setup();
    const { router } = renderRoute(`/workspaces/${TEAM_WORKSPACE_ID}`);

    const pages = await screen.findByRole('navigation', { name: '구성원 목록 페이지' });
    await user.click(within(pages).getByRole('button', { name: '2 페이지' }));

    await waitFor(() => expect(router.state.location.search).toBe('?page=2'));
    await waitFor(() =>
      expect(api.callsTo('GET', '/workspaces/:workspaceId/members').at(-1)?.query.get('page')).toBe('1'),
    );
    expect(within(pages).getByRole('button', { name: '이전 페이지' })).toBeInTheDocument();
  });
});

describe('removing a member and leaving (FR-008, D-019a)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('removes a member after a confirmation that names the consequences', async () => {
    const { api, user } = await openWorkspace();
    api.on('DELETE', '/workspaces/:workspaceId/members/:userId', noContent());

    await user.click(within(row('김철수')).getByRole('button', { name: '김철수 제거' }));
    const dialog = await screen.findByRole('dialog', { name: '구성원 제거' });
    expect(dialog).toHaveTextContent('김철수 님을 이 워크스페이스에서 제거할까요?');
    expect(dialog).toHaveTextContent('담당이 해제되고 참여자 목록·프로젝트 구성원·팀에서 빠집니다');
    expect(within(dialog).getByRole('button', { name: '취소' })).toHaveFocus();
    await user.click(within(dialog).getByRole('button', { name: '제거' }));

    expect(await screen.findByText('김철수 님을 워크스페이스에서 제거했습니다.')).toBeInTheDocument();
    expect(api.callsTo('DELETE', '/workspaces/:workspaceId/members/:userId')[0]?.path).toBe(
      `/workspaces/${TEAM_WORKSPACE_ID}/members/${OTHER_MEMBER_ID}`,
    );
    await waitFor(() => expect(screen.getByRole('heading', { name: '구성원' })).toHaveFocus());
  });

  it('explains that a project owner cannot be removed before handing ownership over (422 PROJECT_OWNER_NOT_MANAGER)', async () => {
    const { api, user } = await openWorkspace();
    api.on('DELETE', '/workspaces/:workspaceId/members/:userId', problem(422, 'PROJECT_OWNER_NOT_MANAGER'));

    await user.click(within(row('김철수')).getByRole('button', { name: '김철수 제거' }));
    const dialog = await screen.findByRole('dialog', { name: '구성원 제거' });
    await user.click(within(dialog).getByRole('button', { name: '제거' }));

    expect(await within(dialog).findByRole('alert')).toHaveTextContent(
      '이 구성원이 소유자인 프로젝트가 있어 제거할 수 없습니다. 먼저 그 프로젝트의 소유권을 다른 관리자에게 넘기세요.',
    );
    expect(row('김철수')).toBeInTheDocument();
  });

  it('lets a member leave a team workspace, then shows the workspace list', async () => {
    const { api, router, user } = await openWorkspace({
      workspace: teamWorkspace({ myRole: 'MEMBER' }),
      members: [meAsMember({ role: 'MEMBER' }), member()],
    });
    api.on('DELETE', '/workspaces/:workspaceId/members/:userId', noContent());

    expect(within(row('김철수')).queryByRole('button')).not.toBeInTheDocument();
    await user.click(within(row('홍길동')).getByRole('button', { name: '탈퇴' }));
    const dialog = await screen.findByRole('dialog', { name: '워크스페이스 탈퇴' });
    expect(dialog).toHaveTextContent("'디자인팀' 워크스페이스에서 탈퇴할까요?");
    await user.click(within(dialog).getByRole('button', { name: '탈퇴' }));

    await waitFor(() => expect(router.state.location.pathname).toBe('/workspaces'));
    expect(await screen.findByText("'디자인팀' 워크스페이스에서 탈퇴했습니다.")).toBeInTheDocument();
    expect(api.callsTo('DELETE', '/workspaces/:workspaceId/members/:userId')[0]?.path).toBe(
      `/workspaces/${TEAM_WORKSPACE_ID}/members/${USER.id}`,
    );
  });

  it('says why I cannot leave when I own a project (422 PROJECT_OWNER_NOT_MANAGER)', async () => {
    const { api, user } = await openWorkspace();
    api.on('DELETE', '/workspaces/:workspaceId/members/:userId', problem(422, 'PROJECT_OWNER_NOT_MANAGER'));

    await user.click(within(row('홍길동')).getByRole('button', { name: '탈퇴' }));
    const dialog = await screen.findByRole('dialog', { name: '워크스페이스 탈퇴' });
    await user.click(within(dialog).getByRole('button', { name: '탈퇴' }));

    expect(await within(dialog).findByRole('alert')).toHaveTextContent(
      '내가 소유자인 프로젝트가 있어 탈퇴할 수 없습니다. 먼저 그 프로젝트의 소유권을 다른 관리자에게 넘기세요.',
    );
  });

  it('does not offer an ADMIN to remove an owner, nor anything in a PERSONAL workspace', async () => {
    await openWorkspace({
      workspace: teamWorkspace({ myRole: 'ADMIN' }),
      members: [
        meAsMember({ role: 'ADMIN' }),
        member(),
        member({ userId: '0192f5d0-0000-7000-8000-0000000000a3', displayName: '오너', role: 'OWNER' }),
      ],
    });
    expect(within(row('오너')).queryByRole('button')).not.toBeInTheDocument();
    expect(within(row('김철수')).getByRole('button', { name: '김철수 제거' })).toBeInTheDocument();
  });

  it('offers no leave or remove in a PERSONAL workspace', async () => {
    await openWorkspace({ workspace: PERSONAL_WORKSPACE, members: [meAsMember()] });

    expect(within(membersRegion()).queryByRole('button', { name: '탈퇴' })).not.toBeInTheDocument();
    expect(within(membersRegion()).queryByRole('button', { name: /제거$/ })).not.toBeInTheDocument();
  });

  it('has no actions column in a PERSONAL workspace: the join time stays the last cell (E2E-01 reads it there)', async () => {
    await openWorkspace({ workspace: PERSONAL_WORKSPACE, members: [meAsMember()] });

    expect(within(membersRegion()).queryByRole('columnheader', { name: '작업' })).not.toBeInTheDocument();
    const cells = within(row('홍길동')).getAllByRole('cell');
    expect(normalizeSpaces(cells.at(-1)?.textContent)).toBe('2026. 10. 26. 오전 12:30');
  });
});
