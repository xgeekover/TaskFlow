import { screen } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import { changeLanguage } from '@/i18n/i18n';

import { installFakeApi, noContent, problem } from '../../support/fake-api';
import { passwordInput, textbox } from '../../support/forms';
import { renderRoute } from '../../test-utils';

const TOKEN = 'abcDEF123_-xyz';

describe('password reset request (SCR-03)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('answers the same way whether or not the email is registered (contract: always 202)', async () => {
    const api = installFakeApi({ user: null });
    api.on('POST', '/auth/password-reset/request', noContent(202));
    const user = userEvent.setup();
    renderRoute('/password-reset');
    await screen.findByRole('heading', { level: 1, name: '비밀번호 재설정' });

    await user.type(textbox('이메일'), ' Nobody@Example.com ');
    await user.click(screen.getByRole('button', { name: '재설정 링크 보내기' }));

    expect(await screen.findByRole('status')).toHaveTextContent(
      '입력한 이메일이 가입돼 있다면 재설정 링크를 보냈습니다.',
    );
    expect(api.callsTo('POST', '/auth/password-reset/request')[0]?.body).toEqual({ email: 'Nobody@Example.com' });
    expect(screen.getByRole('link', { name: '로그인으로 돌아가기' })).toHaveAttribute('href', '/login');
  });

  it('tells when to try again after 429', async () => {
    const api = installFakeApi({ user: null });
    api.on('POST', '/auth/password-reset/request', () => problem(429, 'RATE_LIMITED', {}, { 'Retry-After': '120' }));
    const user = userEvent.setup();
    renderRoute('/password-reset');
    await screen.findByRole('heading', { level: 1, name: '비밀번호 재설정' });

    await user.type(textbox('이메일'), 'user@example.com');
    await user.click(screen.getByRole('button', { name: '재설정 링크 보내기' }));

    expect(await screen.findByRole('alert')).toHaveTextContent(/이후에 다시 시도해 주세요/);
  });
});

describe('password reset confirmation (SCR-03, D-044)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  async function openConfirm(hash = `#token=${TOKEN}`) {
    const api = installFakeApi({ user: null });
    // The path the API puts into the mail link (PasswordResetMailComposer.CONFIRM_PATH).
    const view = renderRoute({ pathname: '/password-reset/confirm', hash });
    await screen.findByRole('heading', { level: 1, name: '새 비밀번호 설정' });
    return { api, ...view, user: userEvent.setup() };
  }

  it('reads the token from the URL fragment, removes it from the address, and sends it in the body', async () => {
    const { api, router, user } = await openConfirm();
    api.on('POST', '/auth/password-reset/confirm', noContent());

    // The token left the address bar (and the history entry) right away.
    expect(router.state.location.hash).toBe('');
    expect(router.state.historyAction).toBe('REPLACE');

    await user.type(passwordInput('새 비밀번호'), 'brand new secret');
    await user.type(passwordInput('새 비밀번호 확인'), 'brand new secret');
    await user.click(screen.getByRole('button', { name: '비밀번호 바꾸기' }));

    expect(await screen.findByText('비밀번호를 바꿨습니다. 새 비밀번호로 로그인하세요.')).toBeInTheDocument();
    expect(router.state.location.pathname).toBe('/login');
    const [confirm] = api.callsTo('POST', '/auth/password-reset/confirm');
    expect(confirm?.body).toEqual({ token: TOKEN, newPassword: 'brand new secret' });
    expect(confirm?.query.toString()).toBe('');
  });

  it('explains an expired or used link and offers a new request', async () => {
    const { api, user } = await openConfirm();
    api.on('POST', '/auth/password-reset/confirm', problem(400, 'PASSWORD_RESET_TOKEN_INVALID'));

    await user.type(passwordInput('새 비밀번호'), 'brand new secret');
    await user.type(passwordInput('새 비밀번호 확인'), 'brand new secret');
    await user.click(screen.getByRole('button', { name: '비밀번호 바꾸기' }));

    expect(
      await screen.findByText('재설정 링크가 만료되었거나 이미 사용됐습니다. 재설정을 다시 요청해 주세요.'),
    ).toBeInTheDocument();
    expect(screen.getByRole('link', { name: '재설정 다시 요청' })).toHaveAttribute('href', '/password-reset');
    expect(screen.queryByRole('button', { name: '비밀번호 바꾸기' })).not.toBeInTheDocument();
  });

  it('shows a server policy violation under the new password', async () => {
    const { api, user } = await openConfirm();
    api.on('POST', '/auth/password-reset/confirm', problem(400, 'PASSWORD_POLICY_VIOLATION'));

    await user.type(passwordInput('새 비밀번호'), 'member@example.com');
    await user.type(passwordInput('새 비밀번호 확인'), 'member@example.com');
    await user.click(screen.getByRole('button', { name: '비밀번호 바꾸기' }));

    expect(await screen.findByText(/비밀번호가 정책에 맞지 않습니다/)).toBeInTheDocument();
    expect(passwordInput('새 비밀번호')).toHaveAttribute('aria-invalid', 'true');
  });

  it('does not read a token from the query string and says the link is not valid', async () => {
    installFakeApi({ user: null });
    renderRoute(`/password-reset/confirm?token=${TOKEN}`);

    expect(
      await screen.findByText('재설정 링크가 올바르지 않습니다. 메일의 링크를 다시 열거나 재설정을 새로 요청하세요.'),
    ).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '비밀번호 바꾸기' })).not.toBeInTheDocument();
  });
});
