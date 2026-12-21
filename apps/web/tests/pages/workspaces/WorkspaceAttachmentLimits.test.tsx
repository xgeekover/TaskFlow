import { screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import { changeLanguage } from '@/i18n/i18n';

import { type ApiCall, installFakeApi, json, problem } from '../../support/fake-api';
import {
  attachmentLimits,
  meAsMember,
  member,
  memberPage,
  MIB,
  PERSONAL_WORKSPACE,
  teamWorkspace,
  USER,
} from '../../support/fixtures';
import { renderRoute } from '../../test-utils';

type Workspace = ReturnType<typeof teamWorkspace>;

const GIB = 1024 * MIB;

interface Setup {
  workspace?: Workspace;
  limits?: Parameters<typeof attachmentLimits>[0];
}

/**
 * SCR-06 attachment limits (D-149, AC6): owners and admins of TEAM and PERSONAL workspaces set the per-file limit (whole
 * MB) and the quota (whole MB or GB — OQ1); members see no section and send no request (OQ4).
 */
async function openWorkspace({ workspace = teamWorkspace(), limits = {} }: Setup = {}) {
  const workspaces = workspace.id === PERSONAL_WORKSPACE.id ? [PERSONAL_WORKSPACE] : [PERSONAL_WORKSPACE, workspace];
  const api = installFakeApi({ workspaces });
  api.on('GET', '/workspaces/:workspaceId', json(workspace));
  api.on('GET', '/workspaces/:workspaceId/members', json(memberPage([meAsMember({ role: workspace.myRole }), member()])));
  api.on('GET', '/workspaces/:workspaceId/teams', json({ items: [] }));
  api.on('GET', '/workspaces/:workspaceId/attachment-limits', json(attachmentLimits(limits)));
  const view = renderRoute(`/workspaces/${workspace.id}`);
  await screen.findByRole('heading', { level: 1 });
  await screen.findByRole('table', { name: '구성원 목록' });
  return { api, ...view, user: userEvent.setup() };
}

function region(): HTMLElement {
  return screen.getByRole('region', { name: '첨부 한도' });
}

async function fileInput(): Promise<HTMLInputElement> {
  return within(await screen.findByRole('region', { name: '첨부 한도' })).findByRole('textbox', {
    name: '파일 하나의 상한(MB)',
  });
}

function quotaInput(): HTMLInputElement {
  return within(region()).getByRole('textbox', { name: '첨부 저장 용량' });
}

function unitSelect(): HTMLSelectElement {
  return within(region()).getByRole('combobox', { name: '용량 단위' });
}

function save(user: ReturnType<typeof userEvent.setup>) {
  return user.click(within(region()).getByRole('button', { name: '저장' }));
}

function patches(api: Awaited<ReturnType<typeof openWorkspace>>['api']): ApiCall[] {
  return api.callsTo('PATCH', '/workspaces/:workspaceId');
}

/** The PATCH answer: the workspace with what was sent applied and the next version. */
function savedEcho(base: Workspace) {
  return (call: ApiCall) => json({ ...base, ...(call.body as object), version: base.version + 1 });
}

describe('workspace attachment limits (SCR-06, D-149, AC6)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it.each([
    ['a TEAM OWNER', teamWorkspace()],
    ['a TEAM ADMIN', teamWorkspace({ myRole: 'ADMIN' })],
    ['a PERSONAL OWNER', PERSONAL_WORKSPACE],
  ])('shows %s the section with the usage and the server values as hints', async (_who, workspace) => {
    await openWorkspace({ workspace, limits: { maxFileSizeBytes: 10 * MIB, quotaBytes: GIB, usedBytes: 300 * MIB } });

    const file = await fileInput();
    expect(within(region()).getByText('첨부 저장 용량 1 GB 중 300 MB를 쓰고 있습니다.')).toBeInTheDocument();
    expect(file).toHaveAccessibleDescription('서버 상한 20 MB, 지금 적용되는 값 10 MB');
    expect(quotaInput()).toHaveAccessibleDescription('서버 상한 2 GB, 지금 적용되는 값 1 GB');
    expect(unitSelect()).toHaveAccessibleDescription('저장 용량을 MB와 GB 중 어느 단위로 적을지 고릅니다.');
    // Nothing set yet: empty inputs (the server values apply), the quota unit GB.
    expect(file).toHaveValue('');
    expect(quotaInput()).toHaveValue('');
    expect(unitSelect()).toHaveValue('GB');
  });

  it('shows a MEMBER no section at all and asks for no limits', async () => {
    const { api } = await openWorkspace({ workspace: teamWorkspace({ myRole: 'MEMBER' }) });

    expect(screen.queryByRole('heading', { name: '첨부 한도' })).not.toBeInTheDocument();
    expect(screen.queryByRole('textbox', { name: '파일 하나의 상한(MB)' })).not.toBeInTheDocument();
    expect(screen.queryByRole('textbox', { name: '첨부 저장 용량' })).not.toBeInTheDocument();
    expect(api.callsTo('GET', '/workspaces/:workspaceId/attachment-limits')).toHaveLength(0);
  });

  it.each([
    [2 * GIB, '2', 'GB'],
    [1500 * MIB, '1500', 'MB'],
  ])('shows a stored quota of %i bytes as %s %s', async (bytes, value, unit) => {
    await openWorkspace({ workspace: teamWorkspace({ attachmentQuotaBytes: bytes, attachmentMaxFileSizeBytes: 7 * MIB }) });

    expect(await fileInput()).toHaveValue('7');
    expect(quotaInput()).toHaveValue(value);
    expect(unitSelect()).toHaveValue(unit);
  });

  it('sends only the changed file limit in bytes with the workspace version, then reads the limits again', async () => {
    const workspace = teamWorkspace();
    const { api, user } = await openWorkspace({ workspace });
    api.on('PATCH', '/workspaces/:workspaceId', savedEcho(workspace));
    const file = await fileInput();
    const reads = api.callsTo('GET', '/workspaces/:workspaceId/attachment-limits').length;

    await user.type(file, '3');
    await save(user);

    expect(await screen.findByText('첨부 한도를 저장했습니다.')).toBeInTheDocument();
    expect(patches(api).map((call) => call.body)).toEqual([{ version: 4, attachmentMaxFileSizeBytes: 3145728 }]);
    await waitFor(() =>
      expect(api.callsTo('GET', '/workspaces/:workspaceId/attachment-limits').length).toBeGreaterThan(reads),
    );
  });

  it.each([
    ['GB', 3221225472],
    ['MB', 3145728],
  ])('sends a quota of 3 %s as %i bytes', async (unit, bytes) => {
    const workspace = teamWorkspace();
    // A server quota above 3 GB, so both are allowed.
    const { api, user } = await openWorkspace({ workspace, limits: { serverQuotaBytes: 10 * GIB } });
    api.on('PATCH', '/workspaces/:workspaceId', savedEcho(workspace));
    await fileInput();

    await user.selectOptions(unitSelect(), unit);
    await user.type(quotaInput(), '3');
    await save(user);

    expect(await screen.findByText('첨부 한도를 저장했습니다.')).toBeInTheDocument();
    expect(patches(api).map((call) => call.body)).toEqual([{ version: 4, attachmentQuotaBytes: bytes }]);
  });

  it('sends null for an emptied input (the server value applies again)', async () => {
    const workspace = teamWorkspace({ attachmentMaxFileSizeBytes: 5 * MIB, attachmentQuotaBytes: GIB });
    const { api, user } = await openWorkspace({ workspace });
    api.on('PATCH', '/workspaces/:workspaceId', savedEcho(workspace));

    await user.clear(await fileInput());
    await save(user);

    expect(await screen.findByText('첨부 한도를 저장했습니다.')).toBeInTheDocument();
    expect(patches(api).map((call) => call.body)).toEqual([{ version: 4, attachmentMaxFileSizeBytes: null }]);
  });

  it('does not send a quota that only changed its unit (2048 MB is the stored 2 GB)', async () => {
    const { api, user } = await openWorkspace({ workspace: teamWorkspace({ attachmentQuotaBytes: 2 * GIB }) });
    await fileInput();

    await user.selectOptions(unitSelect(), 'MB');
    await user.clear(quotaInput());
    await user.type(quotaInput(), '2048');
    await save(user);

    // The form is back to the stored values, and nothing was sent.
    await waitFor(() => expect(unitSelect()).toHaveValue('GB'));
    expect(quotaInput()).toHaveValue('2');
    expect(patches(api)).toHaveLength(0);
  });

  it.each([
    ['above the server value', '21', '서버 상한 20 MB보다 클 수 없습니다.'],
    ['zero', '0', '1 이상의 정수를 입력하세요.'],
    ['a fraction', '1.5', '1 이상의 정수를 입력하세요.'],
  ])('refuses a file limit %s under the input and sends nothing', async (_case, typed, message) => {
    const { api, user } = await openWorkspace();
    const file = await fileInput();

    await user.type(file, typed);
    await save(user);

    expect(await within(region()).findByText(message)).toBeInTheDocument();
    expect(file).toHaveAccessibleDescription(expect.stringContaining(message));
    expect(file).toHaveValue(typed);
    expect(patches(api)).toHaveLength(0);
  });

  it('refuses a quota above the server value in the chosen unit (3 GB > 2 GB) and sends nothing', async () => {
    const { api, user } = await openWorkspace();
    await fileInput();

    await user.type(quotaInput(), '3');
    await save(user);

    expect(await within(region()).findByText('서버 상한 2 GB보다 클 수 없습니다.')).toBeInTheDocument();
    expect(patches(api)).toHaveLength(0);
  });

  it('keeps a stored file limit above a since-lowered server value: a quota-only edit sends the quota only', async () => {
    // An operator lowered the server value (20 MB) below the stored 50 MB; the unchanged value is not refused.
    const workspace = teamWorkspace({ attachmentMaxFileSizeBytes: 50 * MIB });
    const { api, user } = await openWorkspace({ workspace });
    api.on('PATCH', '/workspaces/:workspaceId', savedEcho(workspace));
    expect(await fileInput()).toHaveValue('50');

    await user.type(quotaInput(), '1');
    await save(user);

    expect(await screen.findByText('첨부 한도를 저장했습니다.')).toBeInTheDocument();
    expect(patches(api).map((call) => call.body)).toEqual([{ version: 4, attachmentQuotaBytes: GIB }]);
    expect(within(region()).queryByText('서버 상한 20 MB보다 클 수 없습니다.')).not.toBeInTheDocument();
  });

  it('keeps a stored quota above a since-lowered server value: a file-limit edit sends the file limit only', async () => {
    // Stored 3 GB, server quota 2 GB — typed in MB it is still the stored value.
    const workspace = teamWorkspace({ attachmentQuotaBytes: 3 * GIB });
    const { api, user } = await openWorkspace({ workspace });
    api.on('PATCH', '/workspaces/:workspaceId', savedEcho(workspace));
    await fileInput();
    expect(quotaInput()).toHaveValue('3');
    expect(unitSelect()).toHaveValue('GB');

    await user.selectOptions(unitSelect(), 'MB');
    await user.clear(quotaInput());
    await user.type(quotaInput(), '3072');
    await user.type(await fileInput(), '5');
    await save(user);

    expect(await screen.findByText('첨부 한도를 저장했습니다.')).toBeInTheDocument();
    expect(patches(api).map((call) => call.body)).toEqual([{ version: 4, attachmentMaxFileSizeBytes: 5 * MIB }]);
  });

  it.each([
    ['file limit', '60', '서버 상한 20 MB보다 클 수 없습니다.'],
    ['file limit (below the stored value)', '30', '서버 상한 20 MB보다 클 수 없습니다.'],
  ])('still refuses a changed %s above the server value when the stored value is above it', async (_case, typed, message) => {
    const { api, user } = await openWorkspace({ workspace: teamWorkspace({ attachmentMaxFileSizeBytes: 50 * MIB }) });
    const file = await fileInput();

    await user.clear(file);
    await user.type(file, typed);
    await save(user);

    expect(await within(region()).findByText(message)).toBeInTheDocument();
    expect(patches(api)).toHaveLength(0);
  });

  it('still refuses a changed quota above the server value when the stored quota is above it', async () => {
    const { api, user } = await openWorkspace({ workspace: teamWorkspace({ attachmentQuotaBytes: 3 * GIB }) });
    await fileInput();

    await user.clear(quotaInput());
    await user.type(quotaInput(), '4');
    await save(user);

    expect(await within(region()).findByText('서버 상한 2 GB보다 클 수 없습니다.')).toBeInTheDocument();
    expect(patches(api)).toHaveLength(0);
  });

  it('shows a 422 on the file limit under that input, naming both possible causes, and keeps the value', async () => {
    const { api, user } = await openWorkspace({ workspace: teamWorkspace({ attachmentMaxFileSizeBytes: 10 * MIB }) });
    api.on(
      'PATCH',
      '/workspaces/:workspaceId',
      problem(422, 'LIMIT_EXCEEDED', {
        fieldErrors: [{ field: 'attachmentMaxFileSizeBytes', code: 'OUT_OF_RANGE', message: 'below an override' }],
      }),
    );
    const file = await fileInput();

    await user.clear(file);
    await user.type(file, '5');
    await save(user);

    const text =
      '이 파일 상한은 저장할 수 없습니다. 시스템 관리자가 이 워크스페이스의 어느 프로젝트에 이보다 큰 파일 상한을 두었거나, 그사이 서버 상한이 이 값보다 낮아졌을 수 있습니다.';
    expect(await within(region()).findByText(text)).toBeInTheDocument();
    expect(file).toHaveAccessibleDescription(expect.stringContaining(text));
    expect(file).toHaveValue('5');
    expect(file).toHaveFocus();
    expect(patches(api).map((call) => call.body)).toEqual([{ version: 4, attachmentMaxFileSizeBytes: 5 * MIB }]);
  });

  it('shows a 422 on the quota under the quota input', async () => {
    const { api, user } = await openWorkspace();
    api.on(
      'PATCH',
      '/workspaces/:workspaceId',
      problem(422, 'LIMIT_EXCEEDED', {
        fieldErrors: [{ field: 'attachmentQuotaBytes', code: 'OUT_OF_RANGE', message: 'above the server value' }],
      }),
    );
    await fileInput();

    await user.type(quotaInput(), '1');
    await save(user);

    expect(
      await within(region()).findByText('이 저장 용량은 저장할 수 없습니다. 그사이 서버 상한이 이 값보다 낮아졌을 수 있습니다.'),
    ).toBeInTheDocument();
    expect(quotaInput()).toHaveValue('1');
  });

  it('opens the conflict dialog on 409 and re-applies with the latest version when asked', async () => {
    const { api, user } = await openWorkspace();
    api.on('PATCH', '/workspaces/:workspaceId', problem(409, 'VERSION_CONFLICT', { currentVersion: 5 }));
    api.on('GET', '/workspaces/:workspaceId', json(teamWorkspace({ name: '디자인본부', version: 5 })));

    await user.type(await fileInput(), '3');
    await save(user);

    expect(await screen.findByRole('dialog', { name: '다른 곳에서 먼저 변경되었습니다' })).toBeInTheDocument();
    api.on('PATCH', '/workspaces/:workspaceId', savedEcho(teamWorkspace({ name: '디자인본부', version: 5 })));
    await user.click(screen.getByRole('button', { name: '내 변경 다시 적용' }));

    expect(await screen.findByText('첨부 한도를 저장했습니다.')).toBeInTheDocument();
    expect(patches(api).map((call) => call.body)).toEqual([
      { version: 4, attachmentMaxFileSizeBytes: 3 * MIB },
      { version: 5, attachmentMaxFileSizeBytes: 3 * MIB },
    ]);
  });

  it('reloads the workspace on 403: an ADMIN who lost the role no longer sees the section', async () => {
    const { api, user } = await openWorkspace({ workspace: teamWorkspace({ myRole: 'ADMIN' }) });
    api.on('PATCH', '/workspaces/:workspaceId', problem(403, 'ACCESS_DENIED'));
    await user.type(await fileInput(), '3');
    api.on('GET', '/workspaces/:workspaceId', json(teamWorkspace({ myRole: 'MEMBER', version: 5 })));

    await save(user);

    await waitFor(() => expect(screen.queryByRole('region', { name: '첨부 한도' })).not.toBeInTheDocument());
  });

  it('leaves the details form on its own: a rename after saving the limits sends the new version and the name only', async () => {
    const workspace = teamWorkspace();
    const { api, user } = await openWorkspace({ workspace });
    api.on('PATCH', '/workspaces/:workspaceId', savedEcho(workspace));

    await user.type(await fileInput(), '3');
    await save(user);
    await screen.findByText('첨부 한도를 저장했습니다.');

    api.on('PATCH', '/workspaces/:workspaceId', savedEcho({ ...workspace, attachmentMaxFileSizeBytes: 3 * MIB, version: 5 }));
    const name = screen.getByRole('textbox', { name: '이름' });
    await user.clear(name);
    await user.type(name, '디자인실');
    await user.click(within(screen.getByRole('region', { name: '기본 정보' })).getByRole('button', { name: '저장' }));

    expect(await screen.findByText('워크스페이스 정보를 저장했습니다.')).toBeInTheDocument();
    expect(patches(api).map((call) => call.body)).toEqual([
      { version: 4, attachmentMaxFileSizeBytes: 3 * MIB },
      { version: 5, name: '디자인실' },
    ]);
    // The limits form still shows the saved value.
    expect(await fileInput()).toHaveValue('3');
  });

  it('keeps a dirty details form when the limits are saved; its save then needs the version it was rebased to', async () => {
    // A server that checks the version like the real one: a stale version is answered with 409.
    let current = teamWorkspace();
    const { api, user } = await openWorkspace({ workspace: current });
    api.on('GET', '/workspaces/:workspaceId', () => json(current));
    api.on('PATCH', '/workspaces/:workspaceId', (call) => {
      const { version, ...changes } = call.body as { version: number };
      if (version !== current.version) {
        return problem(409, 'VERSION_CONFLICT', { currentVersion: current.version });
      }
      current = { ...current, ...changes, version: current.version + 1 };
      return json(current);
    });
    const details = screen.getByRole('region', { name: '기본 정보' });
    const name = within(details).getByRole('textbox', { name: '이름' });

    // The details form is dirty while the limits are saved (version 4 → 5).
    await user.clear(name);
    await user.type(name, '디자인실');
    await user.type(await fileInput(), '3');
    await save(user);
    await screen.findByText('첨부 한도를 저장했습니다.');
    expect(name).toHaveValue('디자인실');

    // Someone else changes the description meanwhile (version 5 → 6): the details save is a conflict.
    current = { ...current, description: '다른 곳에서 바꾼 설명', version: current.version + 1 };
    await user.click(within(details).getByRole('button', { name: '저장' }));

    expect(await screen.findByRole('dialog', { name: '다른 곳에서 먼저 변경되었습니다' })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '내 변경 다시 적용' }));

    expect(await screen.findByText('워크스페이스 정보를 저장했습니다.')).toBeInTheDocument();
    expect(patches(api).map((call) => call.body)).toEqual([
      { version: 4, attachmentMaxFileSizeBytes: 3 * MIB },
      // The limits save moved the dirty details form to version 5 (only fields it does not edit had changed) ...
      { version: 5, name: '디자인실' },
      // ... and re-apply sends the latest version.
      { version: 6, name: '디자인실' },
    ]);
    expect(name).toHaveValue('디자인실');
    expect(await fileInput()).toHaveValue('3');
  });

  it('saves a dirty details form after the limits without a conflict when nothing else changed', async () => {
    let current = teamWorkspace();
    const { api, user } = await openWorkspace({ workspace: current });
    api.on('GET', '/workspaces/:workspaceId', () => json(current));
    api.on('PATCH', '/workspaces/:workspaceId', (call) => {
      const { version, ...changes } = call.body as { version: number };
      if (version !== current.version) {
        return problem(409, 'VERSION_CONFLICT', { currentVersion: current.version });
      }
      current = { ...current, ...changes, version: current.version + 1 };
      return json(current);
    });
    const details = screen.getByRole('region', { name: '기본 정보' });
    const name = within(details).getByRole('textbox', { name: '이름' });

    await user.clear(name);
    await user.type(name, '디자인실');
    await user.type(await fileInput(), '3');
    await save(user);
    await screen.findByText('첨부 한도를 저장했습니다.');
    await user.click(within(details).getByRole('button', { name: '저장' }));

    expect(await screen.findByText('워크스페이스 정보를 저장했습니다.')).toBeInTheDocument();
    expect(screen.queryByRole('dialog', { name: '다른 곳에서 먼저 변경되었습니다' })).not.toBeInTheDocument();
    expect(patches(api).map((call) => call.body)).toEqual([
      { version: 4, attachmentMaxFileSizeBytes: 3 * MIB },
      { version: 5, name: '디자인실' },
    ]);
  });

  it('names the values in English with a space between number and unit', async () => {
    await changeLanguage('en');
    const workspaces = [PERSONAL_WORKSPACE, teamWorkspace()];
    const api = installFakeApi({ user: { ...USER, locale: 'en' }, workspaces });
    api.on('GET', '/workspaces/:workspaceId', json(teamWorkspace()));
    api.on('GET', '/workspaces/:workspaceId/members', json(memberPage([meAsMember(), member()])));
    api.on('GET', '/workspaces/:workspaceId/teams', json({ items: [] }));
    renderRoute(`/workspaces/${teamWorkspace().id}`);

    const limits = await screen.findByRole('region', { name: 'Attachment limits' });
    const file = await within(limits).findByRole('textbox', { name: 'Limit per file (MB)' });
    expect(file).toHaveAccessibleDescription('Server limit 20 MB; applies now: 20 MB');
    expect(within(limits).getByText('0 B used of 2 GB attachment storage.')).toBeInTheDocument();
    expect(within(limits).getByRole('combobox', { name: 'Storage unit' })).toHaveValue('GB');
  });
});
