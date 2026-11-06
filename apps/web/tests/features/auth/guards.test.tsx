import { screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import { CSRF_HEADER_NAME } from '@/api/csrf';
import { changeLanguage, getCurrentLanguage } from '@/i18n/i18n';

import { installFakeApi, json, noContent, problem } from '../../support/fake-api';
import { installEmptyDashboard } from '../../support/fake-dashboard';
import { installTasks } from '../../support/fake-tasks';
import { meAsProjectMember, project, USER } from '../../support/fixtures';
import { passwordInput, textbox } from '../../support/forms';
import { renderRoute } from '../../test-utils';

const BOARD = '/projects/0192f5d0-0000-7000-8000-000000000002/board';

async function signIn(user = userEvent.setup()) {
  await user.type(textbox('이메일'), USER.email);
  await user.type(passwordInput('비밀번호'), 'correct horse battery');
  await user.click(screen.getByRole('button', { name: '로그인' }));
}

describe('authentication guards (FR-309, FR-310)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('sends a signed-out visitor to sign-in and back to the requested page afterwards (AC-307)', async () => {
    const api = installFakeApi({ user: null });
    api.on('POST', '/auth/login', json(USER));
    // The board itself, once signed in.
    api.on('GET', '/projects/:projectId', json(project()));
    api.on('GET', '/projects/:projectId/members', json({ items: [meAsProjectMember()] }));
    installTasks(api);
    const { router } = renderRoute(BOARD);

    expect(await screen.findByRole('heading', { level: 1, name: '로그인' })).toBeInTheDocument();
    expect(router.state.location.pathname).toBe('/login');
    expect(router.state.location.search).toBe(`?returnTo=${encodeURIComponent(BOARD)}`);

    await signIn();

    expect(await screen.findByRole('heading', { level: 1, name: '칸반 보드' })).toBeInTheDocument();
    expect(router.state.location.pathname).toBe(BOARD);
    // The login carried a CSRF token, and a fresh token was fetched after it (sign-in rotates it).
    const [login] = api.callsTo('POST', '/auth/login');
    expect(login?.headers.get(CSRF_HEADER_NAME)).toBe('csrf-token-1');
    expect(login?.body).toEqual({ email: USER.email, password: 'correct horse battery' });
    expect(api.callsTo('GET', '/auth/csrf')).toHaveLength(2);
  });

  it.each([['https://evil.example'], ['//evil.example'], ['javascript:alert(1)']])(
    'ignores the external returnTo %s and goes to the dashboard',
    async (returnTo) => {
      const api = installFakeApi({ user: null });
      api.on('POST', '/auth/login', json(USER));
      installEmptyDashboard(api);
      const { router } = renderRoute(`/login?returnTo=${encodeURIComponent(returnTo)}`);
      await screen.findByRole('heading', { level: 1, name: '로그인' });

      await signIn();

      expect(await screen.findByRole('heading', { level: 1, name: '대시보드' })).toBeInTheDocument();
      expect(router.state.location.pathname).toBe('/');
    },
  );

  it('sends a signed-in user away from sign-in to returnTo, and from registration to the dashboard', async () => {
    installEmptyDashboard(installFakeApi());
    const first = renderRoute('/login?returnTo=%2Fsettings');
    expect(await screen.findByRole('heading', { level: 1, name: '계정 및 언어 설정' })).toBeInTheDocument();
    expect(first.router.state.location.pathname).toBe('/settings');
    first.unmount();

    const second = renderRoute('/register');
    expect(await screen.findByRole('heading', { level: 1, name: '대시보드' })).toBeInTheDocument();
    expect(second.router.state.location.pathname).toBe('/');
  });

  it('treats a 401 during use as an expired session: sign-in with a notice and the page kept (AC-308)', async () => {
    const api = installFakeApi();
    api.on('PATCH', '/auth/me', problem(401, 'AUTHENTICATION_REQUIRED'));
    const user = userEvent.setup();
    const { router } = renderRoute('/settings');
    const displayName = await screen.findByRole('textbox', { name: '표시 이름' });

    await user.clear(displayName);
    await user.type(displayName, '길동');
    await user.click(screen.getByRole('button', { name: '저장' }));

    expect(await screen.findByText('세션이 만료되었습니다. 다시 로그인하세요.')).toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 1, name: '로그인' })).toBeInTheDocument();
    expect(router.state.location.pathname).toBe('/login');
    expect(router.state.location.search).toBe('?returnTo=%2Fsettings');
  });

  it('also notices an expired session when the session itself is re-checked', async () => {
    const api = installFakeApi();
    const { router, queryClient } = renderRoute('/settings');
    await screen.findByRole('heading', { level: 1, name: '계정 및 언어 설정' });

    api.on('GET', '/auth/me', problem(401, 'AUTHENTICATION_REQUIRED'));
    await queryClient.refetchQueries({ queryKey: ['auth', 'session'] });

    expect(await screen.findByText('세션이 만료되었습니다. 다시 로그인하세요.')).toBeInTheDocument();
    expect(router.state.location.search).toBe('?returnTo=%2Fsettings');
  });

  it('signs out from the user menu: plain sign-in screen, new CSRF token', async () => {
    const api = installFakeApi();
    api.on('POST', '/auth/logout', noContent());
    const user = userEvent.setup();
    const { router } = renderRoute('/settings');
    await screen.findByRole('heading', { level: 1, name: '계정 및 언어 설정' });

    await user.click(screen.getByRole('button', { name: '사용자 메뉴' }));
    const menu = await screen.findByRole('menu');
    expect(within(menu).getByText(USER.email)).toBeInTheDocument();
    await user.click(within(menu).getByRole('menuitem', { name: '로그아웃' }));

    expect(await screen.findByText('로그아웃되었습니다.')).toBeInTheDocument();
    expect(router.state.location.pathname).toBe('/login');
    expect(router.state.location.search).toBe('');
    const [logout] = api.callsTo('POST', '/auth/logout');
    expect(logout?.headers.has(CSRF_HEADER_NAME)).toBe(true);
    await waitFor(() => expect(api.callsTo('GET', '/auth/csrf').length).toBeGreaterThanOrEqual(2));
  });

  it('does not guess when the session cannot be checked, and offers a retry', async () => {
    const api = installFakeApi();
    api.on('GET', '/auth/me', problem(503, 'INTERNAL_ERROR'));
    const user = userEvent.setup();
    renderRoute('/settings');

    expect(await screen.findByRole('heading', { level: 1, name: '로그인 상태를 확인하지 못했습니다' })).toBeInTheDocument();
    api.on('GET', '/auth/me', json(USER));
    await user.click(screen.getByRole('button', { name: '다시 시도' }));

    expect(await screen.findByRole('heading', { level: 1, name: '계정 및 언어 설정' })).toBeInTheDocument();
  });

  it('applies the account language after sign-in, over the one chosen before (D-043)', async () => {
    const api = installFakeApi({ user: null });
    api.on('POST', '/auth/login', json({ ...USER, locale: 'en' }));
    installEmptyDashboard(api);
    renderRoute('/login');
    await screen.findByRole('heading', { level: 1, name: '로그인' });

    await signIn();

    expect(await screen.findByRole('heading', { level: 1, name: 'Dashboard' })).toBeInTheDocument();
    expect(getCurrentLanguage()).toBe('en');
    expect(document.documentElement).toHaveAttribute('lang', 'en');
  });
});
