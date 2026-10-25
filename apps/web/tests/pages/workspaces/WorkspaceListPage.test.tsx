import { screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import { changeLanguage } from '@/i18n/i18n';

import { installFakeApi, json, problem } from '../../support/fake-api';
import { PERSONAL_WORKSPACE, teamWorkspace } from '../../support/fixtures';
import { textbox } from '../../support/forms';
import { renderRoute } from '../../test-utils';

const NEW_TEAM = teamWorkspace({ id: '0192f5d0-0000-7000-8000-0000000000c9', name: '디자인팀', memberCount: 1 });

function main() {
  return screen.getByRole('main');
}

describe('workspace list (SCR-06)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('lists PERSONAL first and states type, my role and size in text, not colour (E2E-03)', async () => {
    installFakeApi({
      workspaces: [PERSONAL_WORKSPACE, teamWorkspace({ myRole: 'ADMIN', memberCount: 5 })],
    });
    renderRoute('/workspaces');
    await screen.findByRole('heading', { level: 1, name: '워크스페이스' });

    const items = await within(main()).findAllByRole('listitem');
    expect(items).toHaveLength(2);
    expect(items[0]).toHaveTextContent('개인 워크스페이스');
    expect(items[0]).toHaveTextContent('개인');
    expect(items[0]).toHaveTextContent('내 역할: 소유자');
    expect(items[0]).toHaveTextContent('구성원 1명');
    expect(items[1]).toHaveTextContent('디자인팀');
    expect(items[1]).toHaveTextContent('팀');
    expect(items[1]).toHaveTextContent('내 역할: 관리자');
    expect(within(items[1] as HTMLElement).getByRole('link', { name: '디자인팀' })).toHaveAttribute(
      'href',
      '/workspaces/0192f5d0-0000-7000-8000-0000000000c1',
    );
  });

  it('suggests creating a team workspace when there is none', async () => {
    installFakeApi();
    renderRoute('/workspaces');

    expect(await screen.findByText('아직 팀 워크스페이스가 없습니다')).toBeInTheDocument();
    expect(within(main()).getAllByRole('button', { name: '팀 워크스페이스 만들기' })).toHaveLength(2);
  });

  it('creates a team workspace: validation, toast, the new item marked in the list (AC-003, AC-004)', async () => {
    const api = installFakeApi();
    let created = false;
    api.on('GET', '/workspaces', () => json({ items: created ? [PERSONAL_WORKSPACE, NEW_TEAM] : [PERSONAL_WORKSPACE] }));
    api.on('POST', '/workspaces', () => {
      created = true;
      return json(NEW_TEAM, 201);
    });
    const user = userEvent.setup();
    renderRoute('/workspaces');
    await screen.findByText('아직 팀 워크스페이스가 없습니다');

    const openButton = within(main()).getAllByRole('button', { name: '팀 워크스페이스 만들기' })[0] as HTMLElement;
    await user.click(openButton);
    const dialog = await screen.findByRole('dialog', { name: '팀 워크스페이스 만들기' });
    expect(within(dialog).getByRole('textbox', { name: '이름' })).toHaveFocus();

    await user.type(within(dialog).getByRole('textbox', { name: '이름' }), '   ');
    await user.click(within(dialog).getByRole('button', { name: '만들기' }));
    expect(within(dialog).getByRole('textbox', { name: '이름' })).toHaveAccessibleDescription('이름을 입력하세요.');
    expect(api.callsTo('POST', '/workspaces')).toHaveLength(0);

    await user.clear(within(dialog).getByRole('textbox', { name: '이름' }));
    await user.type(within(dialog).getByRole('textbox', { name: '이름' }), ' 디자인팀 ');
    await user.click(within(dialog).getByRole('button', { name: '만들기' }));

    expect(await screen.findByText("'디자인팀' 워크스페이스를 만들었습니다.")).toBeInTheDocument();
    expect(api.callsTo('POST', '/workspaces')[0]?.body).toEqual({ name: '디자인팀', description: null });
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    const items = within(main()).getAllByRole('listitem');
    expect(items[1]).toHaveTextContent('디자인팀');
    expect(items[1]).toHaveTextContent('새로 만듦');
    await waitFor(() => expect(openButton).toHaveFocus());
  });

  it('explains the 100-workspace limit (422 LIMIT_EXCEEDED) inside the dialog', async () => {
    const api = installFakeApi();
    api.on('POST', '/workspaces', problem(422, 'LIMIT_EXCEEDED'));
    const user = userEvent.setup();
    renderRoute('/workspaces');
    await screen.findByText('아직 팀 워크스페이스가 없습니다');

    await user.click(within(main()).getAllByRole('button', { name: '팀 워크스페이스 만들기' })[0] as HTMLElement);
    const dialog = await screen.findByRole('dialog', { name: '팀 워크스페이스 만들기' });
    await user.type(textbox('이름'), '하나 더');
    await user.click(within(dialog).getByRole('button', { name: '만들기' }));

    const alert = await within(dialog).findByRole('alert');
    expect(alert).toHaveTextContent('이미 워크스페이스 100개(개인 워크스페이스 포함)에 속해 있어 더 만들 수 없습니다.');
    expect(alert).toHaveFocus();
  });

  it('shows user-entered names literally, also inside translated messages (ADR-007 §3.5)', async () => {
    const odd = teamWorkspace({ id: NEW_TEAM.id, name: 'R&D <b>x</b>' });
    const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, odd] });
    api.on('POST', '/workspaces', json(odd, 201));
    const user = userEvent.setup();
    renderRoute('/workspaces');

    expect(await screen.findByRole('link', { name: 'R&D <b>x</b>' })).toBeInTheDocument();
    await user.click(within(main()).getByRole('button', { name: '팀 워크스페이스 만들기' }));
    const dialog = await screen.findByRole('dialog', { name: '팀 워크스페이스 만들기' });
    await user.type(within(dialog).getByRole('textbox', { name: '이름' }), 'R&D <b>x</b>');
    await user.click(within(dialog).getByRole('button', { name: '만들기' }));

    expect(await screen.findByText("'R&D <b>x</b>' 워크스페이스를 만들었습니다.")).toBeInTheDocument();
    expect(document.querySelector('b')).toBeNull();
  });

  it('offers a retry when the list cannot be loaded', async () => {
    const api = installFakeApi();
    api.on('GET', '/workspaces', problem(500, 'INTERNAL_ERROR', { traceId: 'trace-500' }));
    renderRoute('/workspaces');
    await screen.findByRole('heading', { level: 1, name: '워크스페이스' });

    const alert = await within(main()).findByRole('alert');
    expect(alert).toHaveTextContent('서버에서 예상하지 못한 오류가 발생했습니다.');
    expect(alert).toHaveTextContent('오류 추적 ID: trace-500');
    expect(within(alert).getByRole('button', { name: '다시 시도' })).toBeInTheDocument();
  });
});
