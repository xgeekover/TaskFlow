import { screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import type { components } from '@/api/generated/schema';
import { changeLanguage } from '@/i18n/i18n';
import koCommon from '@/i18n/ko/common.json';
import koPages from '@/i18n/ko/pages.json';

import { type FakeApi, installFakeApi, json, problem } from '../../support/fake-api';
import { PERSONAL_WORKSPACE, USER } from '../../support/fixtures';
import { renderRoute } from '../../test-utils';

type AdminProjectSummary = components['schemas']['AdminProjectSummary'];
type AdminProjectPage = components['schemas']['AdminProjectPage'];

const ADMIN = { ...USER, systemAdmin: true };

function adminProject(overrides: Partial<AdminProjectSummary> = {}): AdminProjectSummary {
  return {
    id: '0192f5d0-0000-7000-8000-0000000000e1',
    name: '마케팅 캠페인',
    workspace: { id: '0192f5d0-0000-7000-8000-0000000000e2', name: '마케팅팀', type: 'TEAM' },
    owner: { id: '0192f5d0-0000-7000-8000-0000000000e3', displayName: '김철수' },
    archived: false,
    archivedAt: null,
    version: 0,
    attachmentMaxFileSizeBytes: null,
    workspaceAttachmentMaxFileSizeBytes: 20 * 1024 * 1024,
    effectiveAttachmentMaxFileSizeBytes: 20 * 1024 * 1024,
    ...overrides,
  };
}

const PERSONAL_ARCHIVED = adminProject({
  id: '0192f5d0-0000-7000-8000-0000000000e4',
  name: '지난 할 일',
  workspace: { id: '0192f5d0-0000-7000-8000-0000000000e5', name: 'Personal', type: 'PERSONAL' },
  owner: { id: '0192f5d0-0000-7000-8000-0000000000e6', displayName: '이영희' },
  archived: true,
  archivedAt: '2026-12-01T03:00:00Z',
});

function adminPage(items: AdminProjectSummary[], page = 0, totalPages = 1): AdminProjectPage {
  return { items, page, size: 20, totalElements: totalPages * 20 - (20 - items.length), totalPages };
}

function installAdminApi(account = ADMIN, response: (page: number) => Response = () => json(adminPage([]))): FakeApi {
  const api = installFakeApi({ user: account, workspaces: [PERSONAL_WORKSPACE] });
  api.on('GET', '/admin/projects', (call) => response(Number(call.query.get('page') ?? '0')));
  return api;
}

const mainNavigation = () => screen.getByRole('navigation', { name: '주 메뉴' });

describe('system administration (D-147)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('shows a system administrator the admin page with every project and its file limit', async () => {
    const api = installAdminApi(ADMIN, () => json(adminPage([adminProject(), PERSONAL_ARCHIVED])));
    renderRoute('/admin');

    expect(await screen.findByRole('heading', { level: 1, name: '시스템 관리' })).toBeInTheDocument();
    expect(document.title).toBe('시스템 관리 · TaskFlow');
    const table = await screen.findByRole('table', { name: '모든 워크스페이스의 프로젝트' });
    const rows = within(table).getAllByRole('row').slice(1);
    expect(rows).toHaveLength(2);
    // Project, workspace (a personal one by its type), workspace type, owner's display name, state in words.
    expect(within(rows[0]!).getByRole('rowheader', { name: '마케팅 캠페인' })).toBeInTheDocument();
    expect(rows[0]).toHaveTextContent('마케팅팀');
    expect(rows[0]).toHaveTextContent('팀');
    expect(rows[0]).toHaveTextContent('김철수');
    expect(rows[0]).toHaveTextContent('사용 중');
    expect(within(rows[1]!).getByRole('rowheader', { name: '지난 할 일' })).toBeInTheDocument();
    expect(rows[1]).toHaveTextContent('개인 워크스페이스');
    expect(rows[1]).toHaveTextContent('이영희');
    expect(rows[1]).toHaveTextContent('보관됨');
    expect(screen.getByText('총 2개')).toBeInTheDocument();
    // The only controls in the table are the change buttons (one per row); nothing but reads went out.
    expect(within(table).getAllByRole('button').map((button) => button.textContent)).toEqual(['변경', '변경']);
    expect(within(table).queryByRole('textbox')).not.toBeInTheDocument();
    expect(api.calls.filter((call) => call.method !== 'GET')).toEqual([]);
    expect(api.callsTo('GET', '/admin/projects')[0]?.query.get('page')).toBe('0');
  });

  it('keeps the page in the URL and asks the server for it (0-based)', async () => {
    const api = installAdminApi(ADMIN, (page) =>
      json(adminPage([adminProject({ name: page === 1 ? '두 번째 쪽 프로젝트' : '첫 쪽 프로젝트' })], page, 2)),
    );
    const { router } = renderRoute('/admin?page=2');

    expect(await screen.findByRole('rowheader', { name: '두 번째 쪽 프로젝트' })).toBeInTheDocument();
    expect(api.callsTo('GET', '/admin/projects').at(-1)?.query.get('page')).toBe('1');

    const user = userEvent.setup();
    const pagination = screen.getByRole('navigation', { name: '프로젝트 목록 페이지' });
    await user.click(within(pagination).getByRole('button', { name: '1 페이지' }));

    expect(await screen.findByRole('rowheader', { name: '첫 쪽 프로젝트' })).toBeInTheDocument();
    expect(router.state.location.search).toBe('');
    expect(api.callsTo('GET', '/admin/projects').at(-1)?.query.get('page')).toBe('0');
  });

  it('says so when there are no projects', async () => {
    installAdminApi(ADMIN, () => json(adminPage([])));
    renderRoute('/admin');

    expect(await screen.findByText('프로젝트가 없습니다.')).toBeInTheDocument();
    expect(screen.queryByRole('table')).not.toBeInTheDocument();
  });

  it('shows a non-admin the not-found panel at /admin and never asks for the list', async () => {
    const api = installAdminApi(USER);
    renderRoute('/admin');

    expect(await screen.findByRole('heading', { level: 1, name: koCommon.inaccessible.title })).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: '시스템 관리' })).not.toBeInTheDocument();
    expect(api.callsTo('GET', '/admin/projects')).toEqual([]);
  });

  it('shows the not-found panel when the server no longer counts the user as an administrator (404)', async () => {
    installAdminApi(ADMIN, () => problem(404, 'RESOURCE_NOT_FOUND'));
    renderRoute('/admin');

    expect(await screen.findByRole('heading', { level: 1, name: koCommon.inaccessible.title })).toBeInTheDocument();
    expect(screen.queryByRole('table')).not.toBeInTheDocument();
  });

  it('shows the main navigation entry only to system administrators', async () => {
    installAdminApi(USER);
    const member = renderRoute('/workspaces');
    await screen.findByRole('heading', { level: 1, name: koPages.workspaces.title });
    await waitFor(() => expect(within(mainNavigation()).getByRole('link', { name: '설정' })).toBeInTheDocument());
    expect(within(mainNavigation()).queryByRole('link', { name: '시스템 관리' })).not.toBeInTheDocument();
    member.unmount();

    installAdminApi(ADMIN);
    renderRoute('/workspaces');
    await screen.findByRole('heading', { level: 1, name: koPages.workspaces.title });
    expect(await within(mainNavigation()).findByRole('link', { name: '시스템 관리' })).toHaveAttribute('href', '/admin');
  });

  it('marks the entry as the current section on the admin page', async () => {
    installAdminApi(ADMIN);
    renderRoute('/admin');
    await screen.findByRole('heading', { level: 1, name: '시스템 관리' });

    const link = within(mainNavigation()).getByRole('link', { name: '시스템 관리' });
    await waitFor(() => expect(link).toHaveAttribute('aria-current', 'page'));
    expect(mainNavigation().querySelectorAll('[aria-current="page"]')).toHaveLength(1);
  });

  it('speaks English for an English account', async () => {
    installAdminApi({ ...ADMIN, locale: 'en' }, () => json(adminPage([adminProject({ name: 'Campaign' })])));
    renderRoute('/admin');

    expect(await screen.findByRole('heading', { level: 1, name: 'System administration' })).toBeInTheDocument();
    const table = await screen.findByRole('table', { name: 'Projects of every workspace' });
    expect(screen.getByRole('rowheader', { name: 'Campaign' })).toBeInTheDocument();
    expect(screen.getByText('1 project in total')).toBeInTheDocument();
    expect(within(table).getByRole('columnheader', { name: 'File limit (project)' })).toBeInTheDocument();
    expect(within(table).getByRole('columnheader', { name: 'Applies now' })).toBeInTheDocument();
    expect(table).toHaveTextContent('Follows the workspace');
    const change = within(table).getByRole('button', { name: 'Change the file limit of Campaign' });
    expect(change).toHaveTextContent('Change');
    await userEvent.setup().click(change);
    const dialog = await screen.findByRole('dialog', { name: 'Project file limit — Campaign' });
    expect(within(dialog).getByRole('textbox', { name: 'File limit (MB)' })).toHaveAccessibleDescription(
      'Enter a whole number up to the workspace file limit of 20 MB. Leave it empty to follow the workspace.',
    );
    expect(
      within(screen.getByRole('navigation', { name: 'Main menu' })).getByRole('link', { name: 'System administration' }),
    ).toBeInTheDocument();
  });
});

const MIB = 1024 * 1024;

/**
 * An admin API that keeps its rows: a PUT changes the stored row (version + 1) and answers it, so a refetch after a
 * save shows what the server holds. `put` can answer otherwise (409, 422, 404); `list` overrides a GET.
 */
function installStatefulAdminApi(
  rows: AdminProjectSummary[],
  {
    account = ADMIN,
    put,
    list,
  }: {
    account?: typeof ADMIN;
    put?: (call: { body: unknown }, row: AdminProjectSummary) => Response | null;
    list?: (page: number) => Response | Promise<Response> | null;
  } = {},
) {
  const state = { rows: rows.map((row) => ({ ...row })) };
  const api = installFakeApi({ user: account, workspaces: [PERSONAL_WORKSPACE] });
  api.on('GET', '/admin/projects', (call) => {
    const page = Number(call.query.get('page') ?? '0');
    return list?.(page) ?? json(adminPage(state.rows));
  });
  api.on('PUT', '/admin/projects/:projectId/attachment-limits', (call, params) => {
    const index = state.rows.findIndex((row) => row.id === params['projectId']);
    const row = state.rows[index]!;
    const answer = put?.(call, row);
    if (answer) {
      return answer;
    }
    const { maxFileSizeBytes } = call.body as { maxFileSizeBytes: number | null };
    const saved: AdminProjectSummary = {
      ...row,
      version: row.version + 1,
      attachmentMaxFileSizeBytes: maxFileSizeBytes,
      effectiveAttachmentMaxFileSizeBytes: maxFileSizeBytes ?? row.workspaceAttachmentMaxFileSizeBytes,
    };
    state.rows[index] = saved;
    return json(saved);
  });
  return { api, state };
}

async function openLimitDialog(projectName: string) {
  const user = userEvent.setup();
  const table = await screen.findByRole('table', { name: '모든 워크스페이스의 프로젝트' });
  const button = within(table).getByRole('button', { name: `${projectName} 파일 상한 변경` });
  await user.click(button);
  const dialog = await screen.findByRole('dialog', { name: `프로젝트 파일 상한 — ${projectName}` });
  const input = within(dialog).getByRole('textbox', { name: '파일 상한(MB)' });
  return { user, table, button, dialog, input };
}

const rowOf = (table: HTMLElement, projectName: string) =>
  within(table).getByRole('rowheader', { name: projectName }).closest('tr')!;

describe('system administration — project file limit (D-149, AC7)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('shows each project override (or "follows the workspace") and the value that applies now', async () => {
    installStatefulAdminApi([
      adminProject(),
      adminProject({
        id: '0192f5d0-0000-7000-8000-0000000000f1',
        name: '디자인 시안',
        attachmentMaxFileSizeBytes: 5 * MIB,
        effectiveAttachmentMaxFileSizeBytes: 5 * MIB,
      }),
    ]);
    renderRoute('/admin');

    const table = await screen.findByRole('table', { name: '모든 워크스페이스의 프로젝트' });
    expect(within(table).getByRole('columnheader', { name: '파일 상한(프로젝트)' })).toBeInTheDocument();
    expect(within(table).getByRole('columnheader', { name: '지금 적용되는 값' })).toBeInTheDocument();
    const [, fileCell, effectiveCell] = within(rowOf(table, '마케팅 캠페인')).getAllByRole('cell').slice(3);
    expect(fileCell).toHaveTextContent('워크스페이스 값을 따름');
    expect(effectiveCell).toHaveTextContent('20 MB');
    const [, overrideCell, appliedCell] = within(rowOf(table, '디자인 시안')).getAllByRole('cell').slice(3);
    expect(overrideCell).toHaveTextContent('5 MB');
    expect(appliedCell).toHaveTextContent('5 MB');
  });

  it("names each row's change button by its visible word and the project, with no number", async () => {
    installStatefulAdminApi([adminProject({ name: '캠페인' }), PERSONAL_ARCHIVED]);
    renderRoute('/admin');

    const table = await screen.findByRole('table', { name: '모든 워크스페이스의 프로젝트' });
    const buttons = within(table).getAllByRole('button');
    expect(buttons.map((button) => button.getAttribute('aria-label'))).toEqual([
      '캠페인 파일 상한 변경',
      '지난 할 일 파일 상한 변경',
    ]);
    for (const button of buttons) {
      expect(button.getAttribute('aria-label')?.split(' ')).toContain(button.textContent);
      expect(button.getAttribute('aria-label')).not.toMatch(/\d/);
    }
  });

  it('opens a dialog with the stored value, the workspace bound and the focus in the input', async () => {
    const { api } = installStatefulAdminApi([adminProject({ attachmentMaxFileSizeBytes: 5 * MIB })]);
    renderRoute('/admin');

    const { dialog, input } = await openLimitDialog('마케팅 캠페인');
    expect(input).toHaveValue('5');
    expect(input).toHaveAccessibleDescription(
      '워크스페이스 파일 상한 20 MB 이하의 정수로 입력하세요. 비우면 워크스페이스 값을 따릅니다.',
    );
    expect(dialog).toHaveTextContent('지금 설정: 5 MB · 지금 적용되는 값: 20 MB');
    await waitFor(() => expect(input).toHaveFocus());
    expect(api.callsTo('PUT', '/admin/projects/:projectId/attachment-limits')).toEqual([]);
  });

  it('saves 2 MB as {version, maxFileSizeBytes: 2097152}, closes, and the row shows the returned value', async () => {
    const { api } = installStatefulAdminApi([adminProject({ version: 4 })]);
    renderRoute('/admin');

    const { user, table, button, dialog, input } = await openLimitDialog('마케팅 캠페인');
    await user.type(input, '2');
    await user.click(within(dialog).getByRole('button', { name: '저장' }));

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    const puts = api.callsTo('PUT', '/admin/projects/:projectId/attachment-limits');
    expect(puts).toHaveLength(1);
    expect(puts[0]!.path).toBe('/admin/projects/0192f5d0-0000-7000-8000-0000000000e1/attachment-limits');
    expect(puts[0]!.body).toEqual({ version: 4, maxFileSizeBytes: 2097152 });
    const [, fileCell, effectiveCell] = within(rowOf(table, '마케팅 캠페인')).getAllByRole('cell').slice(3);
    expect(fileCell).toHaveTextContent('2 MB');
    expect(effectiveCell).toHaveTextContent('2 MB');
    expect(await screen.findByText('프로젝트 파일 상한을 저장했습니다.')).toBeInTheDocument();
    await waitFor(() => expect(button).toHaveFocus());
  });

  it('writes the returned row into the cached page at once, then reads the list again', async () => {
    // After the PUT the list read hangs until released: what the row shows meanwhile is the PUT's answer.
    let saved = false;
    let release: (response: Response) => void = () => undefined;
    const { api, state } = installStatefulAdminApi([adminProject()], {
      list: () => (saved ? new Promise<Response>((resolve) => (release = resolve)) : null),
      put: () => {
        saved = true;
        return null;
      },
    });
    renderRoute('/admin');

    const { user, table, dialog, input } = await openLimitDialog('마케팅 캠페인');
    const before = api.callsTo('GET', '/admin/projects').length;
    await user.type(input, '3');
    await user.click(within(dialog).getByRole('button', { name: '저장' }));

    await waitFor(() => expect(within(rowOf(table, '마케팅 캠페인')).getAllByRole('cell')[4]).toHaveTextContent('3 MB'));
    await waitFor(() => expect(api.callsTo('GET', '/admin/projects').length).toBeGreaterThan(before));
    release(json(adminPage(state.rows)));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(within(rowOf(table, '마케팅 캠페인')).getAllByRole('cell')[5]).toHaveTextContent('3 MB');
  });

  it('sends maxFileSizeBytes null when the input is emptied (follow the workspace)', async () => {
    const { api } = installStatefulAdminApi([
      adminProject({ attachmentMaxFileSizeBytes: 5 * MIB, effectiveAttachmentMaxFileSizeBytes: 5 * MIB }),
    ]);
    renderRoute('/admin');

    const { user, table, dialog, input } = await openLimitDialog('마케팅 캠페인');
    await user.clear(input);
    await user.click(within(dialog).getByRole('button', { name: '저장' }));

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(api.callsTo('PUT', '/admin/projects/:projectId/attachment-limits')[0]!.body).toEqual({
      version: 0,
      maxFileSizeBytes: null,
    });
    expect(within(rowOf(table, '마케팅 캠페인')).getAllByRole('cell')[4]).toHaveTextContent('워크스페이스 값을 따름');
  });

  it('refuses a value above the workspace bound, or not a whole number, with a field error and sends nothing', async () => {
    const { api } = installStatefulAdminApi([adminProject()]);
    renderRoute('/admin');

    const { user, dialog, input } = await openLimitDialog('마케팅 캠페인');
    await user.type(input, '21');
    await user.click(within(dialog).getByRole('button', { name: '저장' }));
    expect(await within(dialog).findByText('워크스페이스 파일 상한 20 MB보다 클 수 없습니다.')).toBeInTheDocument();
    expect(input).toHaveAttribute('aria-invalid', 'true');
    expect(input).toHaveFocus();

    await user.clear(input);
    await user.type(input, '1.5');
    await user.click(within(dialog).getByRole('button', { name: '저장' }));
    expect(await within(dialog).findByText('1 이상의 정수를 입력하세요.')).toBeInTheDocument();

    expect(api.callsTo('PUT', '/admin/projects/:projectId/attachment-limits')).toEqual([]);
    expect(screen.getByRole('dialog')).toBeInTheDocument();
  });

  it('allows exactly the workspace bound', async () => {
    const { api } = installStatefulAdminApi([adminProject()]);
    renderRoute('/admin');

    const { user, dialog, input } = await openLimitDialog('마케팅 캠페인');
    await user.type(input, '20');
    await user.click(within(dialog).getByRole('button', { name: '저장' }));

    await waitFor(() => expect(api.callsTo('PUT', '/admin/projects/:projectId/attachment-limits')).toHaveLength(1));
    expect(api.callsTo('PUT', '/admin/projects/:projectId/attachment-limits')[0]!.body).toEqual({
      version: 0,
      maxFileSizeBytes: 20 * MIB,
    });
  });

  it('shows a 422 under the input, naming the workspace bound read again', async () => {
    let bound = 20 * MIB;
    const { api } = installStatefulAdminApi([adminProject()], {
      list: () => json(adminPage([adminProject({ workspaceAttachmentMaxFileSizeBytes: bound })])),
      put: () => {
        // The workspace value was lowered meanwhile.
        bound = 8 * MIB;
        return problem(422, 'LIMIT_EXCEEDED', {
          fieldErrors: [{ field: 'maxFileSizeBytes', code: 'OUT_OF_RANGE', message: 'above the workspace' }],
        });
      },
    });
    renderRoute('/admin');

    const { user, dialog, input } = await openLimitDialog('마케팅 캠페인');
    await user.type(input, '10');
    await user.click(within(dialog).getByRole('button', { name: '저장' }));

    expect(
      await within(dialog).findByText(
        '워크스페이스 파일 상한 8 MB보다 커서 저장할 수 없습니다. 그사이 워크스페이스나 서버의 값이 낮아졌을 수 있습니다.',
      ),
    ).toBeInTheDocument();
    expect(input).toHaveValue('10');
    expect(input).toHaveFocus();
    expect(input).toHaveAccessibleDescription(expect.stringContaining('8 MB'));
    expect(api.callsTo('PUT', '/admin/projects/:projectId/attachment-limits')).toHaveLength(1);
  });

  it('on 409 reads the list again, says someone else changed it, and saves again over the latest version', async () => {
    let conflict = true;
    const { api, state } = installStatefulAdminApi([adminProject({ version: 2 })], {
      put: (_call, row) => {
        if (!conflict) {
          return null;
        }
        conflict = false;
        // Someone else saved 4 MB first.
        Object.assign(row, {
          version: 3,
          attachmentMaxFileSizeBytes: 4 * MIB,
          effectiveAttachmentMaxFileSizeBytes: 4 * MIB,
        });
        return problem(409, 'VERSION_CONFLICT', { currentVersion: 3 });
      },
    });
    renderRoute('/admin');

    const { user, table, dialog, input } = await openLimitDialog('마케팅 캠페인');
    const before = api.callsTo('GET', '/admin/projects').length;
    await user.type(input, '6');
    await user.click(within(dialog).getByRole('button', { name: '저장' }));

    expect(
      await within(dialog).findByText(
        '다른 곳에서 먼저 바뀌어 저장하지 않았습니다. 최신 값을 다시 불러왔으니 확인하고 다시 저장하세요.',
      ),
    ).toBeInTheDocument();
    await waitFor(() => expect(api.callsTo('GET', '/admin/projects').length).toBeGreaterThan(before));
    await waitFor(() => expect(within(rowOf(table, '마케팅 캠페인')).getAllByRole('cell')[4]).toHaveTextContent('4 MB'));
    expect(dialog).toHaveTextContent('지금 설정: 4 MB');
    expect(input).toHaveValue('6');

    await user.click(within(dialog).getByRole('button', { name: '저장' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    const puts = api.callsTo('PUT', '/admin/projects/:projectId/attachment-limits');
    expect(puts.map((call) => call.body)).toEqual([
      { version: 2, maxFileSizeBytes: 6 * MIB },
      { version: 3, maxFileSizeBytes: 6 * MIB },
    ]);
    expect(state.rows[0]!.attachmentMaxFileSizeBytes).toBe(6 * MIB);
  });

  it('shows the not-found panel when a save answers 404 because the user is no longer an administrator', async () => {
    let admin = true;
    installStatefulAdminApi([adminProject()], {
      list: () => (admin ? null : problem(404, 'RESOURCE_NOT_FOUND')),
      put: () => {
        admin = false;
        return problem(404, 'RESOURCE_NOT_FOUND');
      },
    });
    renderRoute('/admin');

    const { user, dialog, input } = await openLimitDialog('마케팅 캠페인');
    await user.type(input, '2');
    await user.click(within(dialog).getByRole('button', { name: '저장' }));

    expect(await screen.findByRole('heading', { level: 1, name: koCommon.inaccessible.title })).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.queryByRole('table')).not.toBeInTheDocument();
  });

  it('lets an archived project be changed too', async () => {
    const { api } = installStatefulAdminApi([PERSONAL_ARCHIVED]);
    renderRoute('/admin');

    const { user, dialog, input } = await openLimitDialog('지난 할 일');
    await user.type(input, '1');
    await user.click(within(dialog).getByRole('button', { name: '저장' }));

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(api.callsTo('PUT', '/admin/projects/:projectId/attachment-limits')[0]!.body).toEqual({
      version: 0,
      maxFileSizeBytes: MIB,
    });
  });

  it('closes without a request when the value is unchanged, and cancel sends nothing', async () => {
    const { api } = installStatefulAdminApi([adminProject({ attachmentMaxFileSizeBytes: 5 * MIB })]);
    renderRoute('/admin');

    const first = await openLimitDialog('마케팅 캠페인');
    await first.user.click(within(first.dialog).getByRole('button', { name: '저장' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());

    const second = await openLimitDialog('마케팅 캠페인');
    await second.user.type(second.input, '0');
    await second.user.click(within(second.dialog).getByRole('button', { name: '취소' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(api.callsTo('PUT', '/admin/projects/:projectId/attachment-limits')).toEqual([]);
  });
});

describe('system administration — a page past the last one (D-147 B-B1, AC8)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('says the page is empty and goes back to the first page (0 items, 3 in total)', async () => {
    const api = installAdminApi(ADMIN, (page) =>
      page === 0
        ? json({ ...adminPage([adminProject(), PERSONAL_ARCHIVED]), totalElements: 3, totalPages: 1 })
        : json({ items: [], page, size: 20, totalElements: 3, totalPages: 1 }),
    );
    const { router } = renderRoute('/admin?page=99');

    expect(await screen.findByText('이 페이지에는 프로젝트가 없습니다.')).toBeInTheDocument();
    expect(api.callsTo('GET', '/admin/projects').at(-1)?.query.get('page')).toBe('98');
    expect(screen.queryByText('프로젝트가 없습니다.')).not.toBeInTheDocument();
    expect(screen.queryByRole('table')).not.toBeInTheDocument();

    await userEvent.setup().click(screen.getByRole('button', { name: '첫 페이지로' }));

    expect(await screen.findByRole('rowheader', { name: '마케팅 캠페인' })).toBeInTheDocument();
    expect(router.state.location.search).toBe('');
    expect(new URLSearchParams(router.state.location.search).get('page')).toBeNull();
    expect(screen.getByRole('rowheader', { name: '지난 할 일' })).toBeInTheDocument();
    expect(api.callsTo('GET', '/admin/projects').at(-1)?.query.get('page')).toBe('0');
  });

  it('keeps the pagination on an empty page past the last when there is more than one page', async () => {
    installAdminApi(ADMIN, (page) => json({ items: [], page, size: 20, totalElements: 25, totalPages: 2 }));
    renderRoute('/admin?page=5');

    expect(await screen.findByText('이 페이지에는 프로젝트가 없습니다.')).toBeInTheDocument();
    const pagination = screen.getByRole('navigation', { name: '프로젝트 목록 페이지' });
    expect(within(pagination).getByRole('button', { name: '2 페이지' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '첫 페이지로' })).toBeInTheDocument();
  });
});
