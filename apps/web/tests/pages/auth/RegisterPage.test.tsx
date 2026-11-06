import { screen } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import { LAST_WORKSPACE_STORAGE_KEY } from '@/features/workspaces/current-workspace';
import { changeLanguage } from '@/i18n/i18n';

import { installFakeApi, json, problem } from '../../support/fake-api';
import { installEmptyDashboard } from '../../support/fake-dashboard';
import { USER } from '../../support/fixtures';
import { passwordInput, textbox } from '../../support/forms';
import { renderRoute } from '../../test-utils';

const EMAIL = 'new.user@example.com';

describe('registration screen (SCR-02)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  async function openRegister() {
    const api = installFakeApi({ user: null });
    const view = renderRoute('/register');
    await screen.findByRole('heading', { level: 1, name: '회원가입' });
    return { api, ...view, user: userEvent.setup() };
  }

  async function fill(user: ReturnType<typeof userEvent.setup>, password: string, confirmation = password) {
    await user.type(textbox('이메일'), EMAIL);
    await user.type(textbox('표시 이름'), '새 사용자');
    await user.type(passwordInput('비밀번호'), password);
    await user.type(passwordInput('비밀번호 확인'), confirmation);
    await user.click(screen.getByRole('button', { name: '가입하기' }));
  }

  it('explains the password policy next to the input', async () => {
    await openRegister();

    expect(passwordInput('비밀번호')).toHaveAccessibleDescription(
      '8~64자, UTF-8 기준 72바이트 이하(한글은 한 글자에 3바이트)이며 이메일과 달라야 합니다.',
    );
  });

  it.each([
    ['7 characters', 'a'.repeat(7), '비밀번호는 8~64자여야 합니다.'],
    ['25 Korean characters (75 bytes)', '가'.repeat(25), 'UTF-8 기준 72바이트 이하여야 합니다'],
    ['the email itself', EMAIL, '비밀번호는 이메일과 달라야 합니다.'],
  ])('rejects a password of %s before sending (AC-303)', async (_, password, message) => {
    const { api, user } = await openRegister();

    await fill(user, password);

    // The error is announced first, then the policy hint (both are linked with aria-describedby).
    expect(passwordInput('비밀번호')).toHaveAccessibleDescription(expect.stringContaining(message));
    expect(passwordInput('비밀번호')).toHaveAttribute('aria-invalid', 'true');
    expect(passwordInput('비밀번호')).toHaveFocus();
    expect(api.callsTo('POST', '/auth/register')).toHaveLength(0);
  });

  it('requires the confirmation to match', async () => {
    const { user } = await openRegister();

    await fill(user, 'long enough 1', 'long enough 2');

    expect(passwordInput('비밀번호 확인')).toHaveAccessibleDescription('비밀번호가 일치하지 않습니다.');
  });

  it('shows 409 EMAIL_ALREADY_REGISTERED under the email input', async () => {
    const { api, user } = await openRegister();
    api.on('POST', '/auth/register', problem(409, 'EMAIL_ALREADY_REGISTERED'));

    await fill(user, 'long enough 1');

    expect(await screen.findByText('이미 가입된 이메일입니다. 로그인하거나 비밀번호를 재설정하세요.')).toBeInTheDocument();
    expect(textbox('이메일')).toHaveAccessibleDescription('이미 가입된 이메일입니다. 로그인하거나 비밀번호를 재설정하세요.');
    expect(textbox('이메일')).toHaveFocus();
    expect(textbox('이메일')).toHaveValue(EMAIL);
  });

  it('shows 400 PASSWORD_POLICY_VIOLATION under the password input', async () => {
    const { api, user } = await openRegister();
    api.on('POST', '/auth/register', problem(400, 'PASSWORD_POLICY_VIOLATION'));

    await fill(user, 'long enough 1');

    expect(await screen.findByText(/비밀번호가 정책에 맞지 않습니다/)).toBeInTheDocument();
    expect(passwordInput('비밀번호')).toHaveAccessibleDescription(
      expect.stringContaining('비밀번호가 정책에 맞지 않습니다. UTF-8 기준 72바이트 이하이고 이메일과 달라야 합니다.'),
    );
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('shows 429 RATE_LIMITED above the form with the retry time', async () => {
    const { api, user } = await openRegister();
    api.on('POST', '/auth/register', () => problem(429, 'RATE_LIMITED', {}, { 'Retry-After': '3600' }));

    await fill(user, 'long enough 1');

    expect(await screen.findByRole('alert')).toHaveTextContent(/이후에 다시 시도해 주세요/);
  });

  it('registers in the screen language, signs in and opens the dashboard with the personal workspace', async () => {
    const { api, router, user } = await openRegister();
    // Like the server, the new account keeps the language it was registered with.
    api.on('POST', '/auth/register', (call) =>
      json({ ...USER, email: EMAIL, displayName: '새 사용자', locale: (call.body as { locale: 'ko' | 'en' }).locale }, 201),
    );
    installEmptyDashboard(api);

    await user.selectOptions(screen.getByRole('combobox', { name: '계정 언어' }), 'en');
    // Switching the account language switched the screen too.
    expect(await screen.findByRole('heading', { level: 1, name: 'Create account' })).toBeInTheDocument();
    await user.type(screen.getByRole('textbox', { name: 'Email' }), EMAIL);
    await user.type(screen.getByRole('textbox', { name: 'Display name' }), '새 사용자');
    await user.type(passwordInput('Password'), 'long enough 1');
    await user.type(passwordInput('Confirm password'), 'long enough 1');
    await user.click(screen.getByRole('button', { name: 'Create account' }));

    expect(await screen.findByRole('heading', { level: 1, name: 'Dashboard' })).toBeInTheDocument();
    expect(router.state.location.pathname).toBe('/');
    const [request] = api.callsTo('POST', '/auth/register');
    expect(request?.body).toMatchObject({
      email: EMAIL,
      displayName: '새 사용자',
      password: 'long enough 1',
      locale: 'en',
    });
    expect(request?.body).toHaveProperty('timeZone');
    expect(window.localStorage.getItem(LAST_WORKSPACE_STORAGE_KEY)).toBe(USER.personalWorkspaceId);
    expect(api.callsTo('GET', '/auth/csrf').length).toBeGreaterThanOrEqual(2);
  });
});
