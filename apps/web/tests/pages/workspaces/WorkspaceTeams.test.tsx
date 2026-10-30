import { screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import type { components } from '@/api/generated/schema';
import { changeLanguage } from '@/i18n/i18n';

import { installFakeApi, json, noContent, problem } from '../../support/fake-api';
import {
  meAsMember,
  member,
  memberPage,
  OTHER_MEMBER_ID,
  PERSONAL_WORKSPACE,
  team,
  TEAM_ID,
  teamMember,
  teamWorkspace,
} from '../../support/fixtures';
import { renderRoute } from '../../test-utils';

type Workspace = components['schemas']['Workspace'];
type Team = components['schemas']['Team'];
type TeamMember = components['schemas']['TeamMember'];

const NEWBIE_ID = '0192f5d0-0000-7000-8000-0000000000a9';

interface Setup {
  workspace?: Workspace;
  teams?: Team[];
  teamMembers?: TeamMember[];
}

async function openTeams({ workspace = teamWorkspace(), teams = [team()], teamMembers = [teamMember()] }: Setup = {}) {
  const workspaces = workspace.id === PERSONAL_WORKSPACE.id ? [PERSONAL_WORKSPACE] : [PERSONAL_WORKSPACE, workspace];
  const api = installFakeApi({ workspaces });
  api.on('GET', '/workspaces/:workspaceId', json(workspace));
  api.on('GET', '/workspaces/:workspaceId/members', (call) => {
    const everyone = [
      meAsMember(),
      member(),
      member({ userId: NEWBIE_ID, email: 'park@example.com', displayName: '박민수' }),
    ];
    const q = call.query.get('q') ?? '';
    return json(memberPage(everyone.filter((item) => item.displayName.includes(q) || item.email.includes(q))));
  });
  api.on('GET', '/workspaces/:workspaceId/teams', json({ items: teams }));
  api.on('GET', '/teams/:teamId/members', json({ items: teamMembers }));
  renderRoute(`/workspaces/${workspace.id}`);
  await screen.findByRole('heading', { level: 1 });
  const region = screen.getByRole('region', { name: '팀' });
  return { api, region, user: userEvent.setup() };
}

describe('teams on the workspace screen (FR-009, SCR-06)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('lets any member see teams and their members, read-only for a MEMBER', async () => {
    const { region, user } = await openTeams({ workspace: teamWorkspace({ myRole: 'MEMBER' }) });

    const list = await within(region).findByRole('list', { name: '팀 목록' });
    expect(list).toHaveTextContent('백엔드');
    expect(list).toHaveTextContent('서버 개발');
    expect(list).toHaveTextContent('팀원 2명');
    expect(within(region).queryByRole('button', { name: '팀 만들기' })).not.toBeInTheDocument();
    expect(within(region).queryByRole('button', { name: '백엔드 편집' })).not.toBeInTheDocument();
    expect(region).toHaveTextContent('팀을 만들거나 바꾸는 것은 소유자와 관리자만 할 수 있습니다.');

    await user.click(within(region).getByRole('button', { name: '백엔드 팀원' }));
    const dialog = await screen.findByRole('dialog', { name: '백엔드 팀원' });
    expect(await within(dialog).findByText('김철수 (kim@example.com)')).toBeInTheDocument();
    expect(within(dialog).queryByRole('button', { name: '팀원 추가' })).not.toBeInTheDocument();
    expect(dialog).toHaveTextContent('팀원 관리는 소유자와 관리자만 할 수 있습니다.');
  });

  it('creates a team: a name is required (FR-009)', async () => {
    const { api, region, user } = await openTeams({ teams: [] });
    api.on('POST', '/workspaces/:workspaceId/teams', json(team({ name: '플랫폼', memberCount: 0 }), 201));
    expect(await within(region).findByText('아직 팀이 없습니다.')).toBeInTheDocument();
    const loads = api.callsTo('GET', '/workspaces/:workspaceId/teams').length;

    await user.click(within(region).getByRole('button', { name: '팀 만들기' }));
    const dialog = await screen.findByRole('dialog', { name: '팀 만들기' });
    const name = within(dialog).getByRole('textbox', { name: '이름' });
    expect(name).toHaveFocus();
    await user.click(within(dialog).getByRole('button', { name: '만들기' }));
    expect(name).toHaveAccessibleDescription('이름을 입력하세요.');

    await user.type(name, '플랫폼');
    await user.click(within(dialog).getByRole('button', { name: '만들기' }));

    expect(await screen.findByText("'플랫폼' 팀을 만들었습니다.")).toBeInTheDocument();
    expect(api.callsTo('POST', '/workspaces/:workspaceId/teams')[0]?.body).toEqual({ name: '플랫폼', description: null });
    await waitFor(() => expect(api.callsTo('GET', '/workspaces/:workspaceId/teams').length).toBeGreaterThan(loads));
  });

  it('names the 200-team limit (422 LIMIT_EXCEEDED, AC-016)', async () => {
    const { api, region, user } = await openTeams();
    api.on('POST', '/workspaces/:workspaceId/teams', problem(422, 'LIMIT_EXCEEDED'));

    await user.click(within(region).getByRole('button', { name: '팀 만들기' }));
    const dialog = await screen.findByRole('dialog', { name: '팀 만들기' });
    await user.type(within(dialog).getByRole('textbox', { name: '이름' }), '플랫폼');
    await user.click(within(dialog).getByRole('button', { name: '만들기' }));

    expect(await within(dialog).findByRole('alert')).toHaveTextContent(
      '워크스페이스에는 팀을 최대 200개까지 만들 수 있습니다.',
    );
  });

  it('renames with the team version; on 409 loads the latest and re-applies only when asked (AC-016)', async () => {
    const { api, region, user } = await openTeams();
    api.on('PATCH', '/teams/:teamId', problem(409, 'VERSION_CONFLICT', { currentVersion: 1 }));

    await user.click(await within(region).findByRole('button', { name: '백엔드 편집' }));
    const dialog = await screen.findByRole('dialog', { name: '팀 편집' });
    const name = within(dialog).getByRole('textbox', { name: '이름' });
    expect(name).toHaveValue('백엔드');
    await user.clear(name);
    await user.type(name, '플랫폼');
    api.on('GET', '/workspaces/:workspaceId/teams', json({ items: [team({ name: '백엔드팀', version: 1 })] }));
    await user.click(within(dialog).getByRole('button', { name: '저장' }));

    expect(await screen.findByRole('dialog', { name: '다른 곳에서 먼저 변경되었습니다' })).toBeInTheDocument();
    expect(api.callsTo('PATCH', '/teams/:teamId')[0]?.body).toEqual({ version: 0, name: '플랫폼' });
    api.on('PATCH', '/teams/:teamId', json(team({ name: '플랫폼', version: 2 })));
    await user.click(screen.getByRole('button', { name: '내 변경 다시 적용' }));

    expect(await screen.findByText('팀 정보를 저장했습니다.')).toBeInTheDocument();
    expect(api.callsTo('PATCH', '/teams/:teamId')[1]?.body).toEqual({ version: 1, name: '플랫폼' });
  });

  it('adds a workspace member to a team and removes one — team membership only', async () => {
    const { api, region, user } = await openTeams();
    api.on('POST', '/teams/:teamId/members', json(teamMember({ userId: NEWBIE_ID, displayName: '박민수' }), 201));
    api.on('DELETE', '/teams/:teamId/members/:userId', noContent());

    await user.click(await within(region).findByRole('button', { name: '백엔드 팀원' }));
    const dialog = await screen.findByRole('dialog', { name: '백엔드 팀원' });
    await within(dialog).findByText('김철수 (kim@example.com)');
    await user.click(within(dialog).getByRole('button', { name: '팀원 추가' }));
    const picker = within(dialog).getByRole('combobox', { name: '추가할 구성원' });
    expect(picker).toHaveAccessibleDescription(expect.stringContaining('구성원을 선택하세요.'));

    await user.type(picker, '박');
    await user.click(await within(dialog).findByRole('option', { name: '박민수 (park@example.com)' }));
    await user.click(within(dialog).getByRole('button', { name: '팀원 추가' }));

    expect(await screen.findByText('박민수 님을 팀원으로 추가했습니다.')).toBeInTheDocument();
    expect(api.callsTo('POST', '/teams/:teamId/members')[0]?.body).toEqual({ userId: NEWBIE_ID });

    await user.click(within(dialog).getByRole('button', { name: '김철수 팀에서 제거' }));

    expect(await screen.findByText('김철수 님을 팀에서 뺐습니다.')).toBeInTheDocument();
    expect(api.callsTo('DELETE', '/teams/:teamId/members/:userId')[0]?.path).toBe(
      `/teams/${TEAM_ID}/members/${OTHER_MEMBER_ID}`,
    );
  });

  it('shows 422 NOT_WORKSPACE_MEMBER under the picker', async () => {
    const { api, region, user } = await openTeams({ teamMembers: [] });
    api.on('POST', '/teams/:teamId/members', problem(422, 'NOT_WORKSPACE_MEMBER'));

    await user.click(await within(region).findByRole('button', { name: '백엔드 팀원' }));
    const dialog = await screen.findByRole('dialog', { name: '백엔드 팀원' });
    const picker = within(dialog).getByRole('combobox', { name: '추가할 구성원' });
    await user.click(picker);
    await user.click(await within(dialog).findByRole('option', { name: '김철수 (kim@example.com)' }));
    await user.click(within(dialog).getByRole('button', { name: '팀원 추가' }));

    await waitFor(() =>
      expect(picker).toHaveAccessibleDescription(expect.stringContaining('워크스페이스 구성원이 아닌 사용자입니다.')),
    );
  });

  it('explains that a personal workspace has no teams, without asking the server', async () => {
    const { api, region } = await openTeams({ workspace: PERSONAL_WORKSPACE });

    expect(region).toHaveTextContent('개인 워크스페이스에서는 팀을 만들 수 없습니다.');
    expect(api.callsTo('GET', '/workspaces/:workspaceId/teams')).toHaveLength(0);
  });
});
