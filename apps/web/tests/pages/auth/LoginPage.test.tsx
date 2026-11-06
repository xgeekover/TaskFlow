import { screen } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import { changeLanguage } from '@/i18n/i18n';

import { installFakeApi, json, problem } from '../../support/fake-api';
import { installEmptyDashboard } from '../../support/fake-dashboard';
import { USER } from '../../support/fixtures';
import { passwordInput, textbox } from '../../support/forms';
import { renderRoute } from '../../test-utils';

describe('sign-in screen (SCR-01)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  async function openLogin() {
    const api = installFakeApi({ user: null });
    const view = renderRoute('/login');
    await screen.findByRole('heading', { level: 1, name: '로그인' });
    return { api, ...view, user: userEvent.setup() };
  }

  it('validates before sending and moves focus to the first invalid input', async () => {
    const { api, user } = await openLogin();

    await user.click(screen.getByRole('button', { name: '로그인' }));

    expect(textbox('이메일')).toHaveAccessibleDescription('이메일을 입력하세요.');
    expect(passwordInput('비밀번호')).toHaveAccessibleDescription('비밀번호를 입력하세요.');
    expect(textbox('이메일')).toHaveFocus();
    expect(api.callsTo('POST', '/auth/login')).toHaveLength(0);

    await user.type(textbox('이메일'), 'not-an-email');
    await user.click(screen.getByRole('button', { name: '로그인' }));
    expect(textbox('이메일')).toHaveAccessibleDescription('올바른 이메일 형식이 아닙니다.');
  });

  it('says only "email or password is incorrect" for 401 INVALID_CREDENTIALS, without blaming one field', async () => {
    const { api, user } = await openLogin();
    api.on('POST', '/auth/login', problem(401, 'INVALID_CREDENTIALS'));

    await user.type(textbox('이메일'), USER.email);
    await user.type(passwordInput('비밀번호'), 'wrong password');
    await user.click(screen.getByRole('button', { name: '로그인' }));

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('이메일 또는 비밀번호가 올바르지 않습니다.');
    expect(alert).toHaveFocus();
    expect(textbox('이메일')).not.toHaveAttribute('aria-invalid');
    expect(passwordInput('비밀번호')).not.toHaveAttribute('aria-invalid');
    // A failed sign-in is not a lost session: the visitor stays on the form with the email kept.
    expect(textbox('이메일')).toHaveValue(USER.email);
  });

  it('tells when to try again after 429 RATE_LIMITED, from Retry-After', async () => {
    const { api, user } = await openLogin();
    api.on('POST', '/auth/login', () => problem(429, 'RATE_LIMITED', {}, { 'Retry-After': '90' }));

    await user.type(textbox('이메일'), USER.email);
    await user.type(passwordInput('비밀번호'), 'whatever');
    await user.click(screen.getByRole('button', { name: '로그인' }));

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent(/요청이 너무 많습니다\. 오(전|후) \d{1,2}:\d{2}:\d{2} 이후에 다시 시도해 주세요\./);
  });

  it('shows server field errors under the input they concern', async () => {
    const { api, user } = await openLogin();
    api.on(
      'POST',
      '/auth/login',
      problem(400, 'VALIDATION_FAILED', { fieldErrors: [{ field: 'email', code: 'INVALID_FORMAT', message: 'x' }] }),
    );

    await user.type(textbox('이메일'), 'odd@example.com');
    await user.type(passwordInput('비밀번호'), 'whatever');
    await user.click(screen.getByRole('button', { name: '로그인' }));

    expect(await screen.findByText('형식이 올바르지 않습니다.')).toBeInTheDocument();
    expect(textbox('이메일')).toHaveAccessibleDescription('형식이 올바르지 않습니다.');
    expect(textbox('이메일')).toHaveFocus();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('signs in with the trimmed email and lands on the dashboard', async () => {
    const { api, router, user } = await openLogin();
    api.on('POST', '/auth/login', json(USER));
    installEmptyDashboard(api);

    await user.type(textbox('이메일'), `  ${USER.email} `);
    await user.type(passwordInput('비밀번호'), ' secret with spaces ');
    await user.click(screen.getByRole('button', { name: '로그인' }));

    expect(await screen.findByRole('heading', { level: 1, name: '대시보드' })).toBeInTheDocument();
    expect(router.state.location.pathname).toBe('/');
    // The password is sent exactly as typed; only the email is trimmed.
    expect(api.callsTo('POST', '/auth/login')[0]?.body).toEqual({
      email: USER.email,
      password: ' secret with spaces ',
    });
  });

  it('shows why the sign-in screen appeared (password reset done)', async () => {
    installFakeApi({ user: null });
    renderRoute({ pathname: '/login', state: { notice: 'passwordReset' } });

    expect(await screen.findByText('비밀번호를 바꿨습니다. 새 비밀번호로 로그인하세요.')).toBeInTheDocument();
  });

  it('lets the password be shown with the keyboard (focusable, translated toggle)', async () => {
    const { user } = await openLogin();
    await user.type(passwordInput('비밀번호'), 'abc');

    await user.tab();
    const toggle = screen.getByRole('button', { name: '비밀번호 보기' });
    expect(toggle).toHaveFocus();
    await user.keyboard('{Enter}');

    expect(passwordInput('비밀번호')).toHaveAttribute('type', 'text');
    expect(toggle).toHaveAttribute('aria-pressed', 'true');
  });
});
