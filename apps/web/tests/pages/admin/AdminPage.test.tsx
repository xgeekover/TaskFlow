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

  it('shows a system administrator the admin page with every project, read-only', async () => {
    const api = installAdminApi(ADMIN, () => json(adminPage([adminProject(), PERSONAL_ARCHIVED])));
    renderRoute('/admin');

    expect(await screen.findByRole('heading', { level: 1, name: '시스템 관리' })).toBeInTheDocument();
    expect(document.title).toBe('시스템 관리 · TaskFlow');
    const table = await screen.findByRole('table', { name: '모든 워크스페이스의 프로젝트(읽기 전용)' });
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
    // Read-only: no buttons or form fields in the table, and nothing but reads went out.
    expect(within(table).queryByRole('button')).not.toBeInTheDocument();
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
    expect(await screen.findByRole('table', { name: 'Projects of every workspace (read-only)' })).toBeInTheDocument();
    expect(screen.getByRole('rowheader', { name: 'Campaign' })).toBeInTheDocument();
    expect(screen.getByText('1 project in total')).toBeInTheDocument();
    expect(
      within(screen.getByRole('navigation', { name: 'Main menu' })).getByRole('link', { name: 'System administration' }),
    ).toBeInTheDocument();
  });
});
