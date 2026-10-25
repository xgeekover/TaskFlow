import { screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import { CSRF_HEADER_NAME } from '@/api/csrf';
import { changeLanguage, getCurrentLanguage } from '@/i18n/i18n';

import { installFakeApi, json, noContent, problem } from '../../support/fake-api';
import { USER } from '../../support/fixtures';
import { passwordInput, textbox } from '../../support/forms';
import { renderRoute } from '../../test-utils';

async function openSettings() {
  const api = installFakeApi();
  const view = renderRoute('/settings');
  await screen.findByRole('heading', { level: 1, name: '계정 및 언어 설정' });
  return { api, ...view, user: userEvent.setup() };
}

function profileSection() {
  return screen.getByRole('region', { name: '프로필' });
}

describe('account settings: profile (SCR-17, FR-312)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('saves only the changed field with the account version and confirms with a toast', async () => {
    const { api, user } = await openSettings();
    api.on('PATCH', '/auth/me', (call) => json({ ...USER, ...(call.body as object), version: USER.version + 1 }));
    const save = within(profileSection()).getByRole('button', { name: '저장' });
    expect(textbox('이메일')).toHaveAttribute('readonly');

    // Nothing changed: nothing is sent.
    await user.click(save);
    expect(api.callsTo('PATCH', '/auth/me')).toHaveLength(0);

    await user.clear(textbox('표시 이름'));
    await user.type(textbox('표시 이름'), '  길동  ');
    await user.click(save);

    expect(await screen.findByText('계정 설정을 저장했습니다.')).toBeInTheDocument();
    expect(api.callsTo('PATCH', '/auth/me')).toHaveLength(1);
    expect(api.callsTo('PATCH', '/auth/me')[0]?.body).toEqual({ version: USER.version, displayName: '길동' });
    expect(textbox('표시 이름')).toHaveValue('길동');
  });

  it('changes the time zone from the searchable list', async () => {
    const { api, user } = await openSettings();
    api.on('PATCH', '/auth/me', (call) => json({ ...USER, ...(call.body as object), version: USER.version + 1 }));

    const timeZone = screen.getByRole('combobox', { name: '시간대' });
    expect(timeZone).toHaveValue('Asia/Seoul');
    await user.clear(timeZone);
    await user.type(timeZone, 'New_York');
    await user.click(await screen.findByRole('option', { name: 'America/New_York' }));
    await user.click(within(profileSection()).getByRole('button', { name: '저장' }));

    await waitFor(() =>
      expect(api.callsTo('PATCH', '/auth/me')[0]?.body).toEqual({ version: USER.version, timeZone: 'America/New_York' }),
    );
  });

  it('shows a server field error under its input (400 VALIDATION_FAILED)', async () => {
    const { api, user } = await openSettings();
    api.on(
      'PATCH',
      '/auth/me',
      problem(400, 'VALIDATION_FAILED', { fieldErrors: [{ field: 'displayName', code: 'TOO_LONG', message: 'x' }] }),
    );

    await user.type(textbox('표시 이름'), '!');
    await user.click(within(profileSection()).getByRole('button', { name: '저장' }));

    expect(await screen.findByText('너무 깁니다.')).toBeInTheDocument();
    expect(textbox('표시 이름')).toHaveAccessibleDescription('너무 깁니다.');
  });

  describe('409 VERSION_CONFLICT (D-009, FR-345)', () => {
    const NEWER = { ...USER, displayName: '다른 탭에서 바꾼 이름', version: USER.version + 1 };

    async function conflict() {
      const opened = await openSettings();
      const { api, user } = opened;
      api.on('PATCH', '/auth/me', problem(409, 'VERSION_CONFLICT', { currentVersion: NEWER.version }));
      api.on('GET', '/auth/me', json(NEWER));

      await user.clear(textbox('표시 이름'));
      await user.type(textbox('표시 이름'), '내가 바꾼 이름');
      await user.click(within(profileSection()).getByRole('button', { name: '저장' }));
      expect(await screen.findByRole('dialog', { name: '다른 곳에서 먼저 변경되었습니다' })).toBeInTheDocument();
      return opened;
    }

    it('loads the latest settings before asking, and saves nothing until the user chooses', async () => {
      const { api } = await conflict();

      expect(api.callsTo('PATCH', '/auth/me')).toHaveLength(1);
      expect(api.callsTo('GET', '/auth/me').length).toBeGreaterThanOrEqual(2);
      // My edit is still in the form behind the dialog.
      expect(textbox('표시 이름')).toHaveValue('내가 바꾼 이름');
    });

    it('"apply my changes again" resends my change with the latest version', async () => {
      const { api, user } = await conflict();
      api.on('PATCH', '/auth/me', (call) =>
        json({ ...NEWER, ...(call.body as object), version: NEWER.version + 1 }),
      );

      await user.click(screen.getByRole('button', { name: '내 변경 다시 적용' }));

      expect(await screen.findByText('계정 설정을 저장했습니다.')).toBeInTheDocument();
      expect(api.callsTo('PATCH', '/auth/me')[1]?.body).toEqual({ version: NEWER.version, displayName: '내가 바꾼 이름' });
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    });

    it('"discard" shows the latest values and returns focus', async () => {
      const { api, user } = await conflict();

      await user.click(screen.getByRole('button', { name: '버리기' }));

      expect(textbox('표시 이름')).toHaveValue(NEWER.displayName);
      await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
      expect(within(profileSection()).getByRole('button', { name: '저장' })).toHaveFocus();
      expect(api.callsTo('PATCH', '/auth/me')).toHaveLength(1);
    });
  });
});

describe('account settings: password (FR-311)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  async function changePassword(user: ReturnType<typeof userEvent.setup>, current = 'old secret 1') {
    await user.type(passwordInput('현재 비밀번호'), current);
    await user.type(passwordInput('새 비밀번호'), 'new secret 22');
    await user.type(passwordInput('새 비밀번호 확인'), 'new secret 22');
    await user.click(screen.getByRole('button', { name: '비밀번호 바꾸기' }));
  }

  it('shows a wrong current password under that input and keeps the session (400, not 401)', async () => {
    const { api, router, user } = await openSettings();
    api.on(
      'POST',
      '/auth/me/password',
      problem(400, 'CURRENT_PASSWORD_MISMATCH', {
        fieldErrors: [{ field: 'currentPassword', code: 'INVALID_VALUE', message: 'x' }],
      }),
    );

    await changePassword(user);

    expect(await screen.findByText('현재 비밀번호가 올바르지 않습니다.')).toBeInTheDocument();
    expect(passwordInput('현재 비밀번호')).toHaveAttribute('aria-invalid', 'true');
    expect(passwordInput('현재 비밀번호')).toHaveFocus();
    expect(router.state.location.pathname).toBe('/settings');
  });

  it('rejects a new password equal to the email before sending', async () => {
    const { api, user } = await openSettings();

    await user.type(passwordInput('현재 비밀번호'), 'old secret 1');
    await user.type(passwordInput('새 비밀번호'), USER.email);
    await user.type(passwordInput('새 비밀번호 확인'), USER.email);
    await user.click(screen.getByRole('button', { name: '비밀번호 바꾸기' }));

    expect(passwordInput('새 비밀번호')).toHaveAccessibleDescription(
      expect.stringContaining('비밀번호는 이메일과 달라야 합니다.'),
    );
    expect(api.callsTo('POST', '/auth/me/password')).toHaveLength(0);
  });

  it('changes the password, clears the form and fetches the rotated CSRF token', async () => {
    const { api, user } = await openSettings();
    api.on('POST', '/auth/me/password', noContent());

    await changePassword(user);

    expect(await screen.findByText('비밀번호를 바꿨습니다. 다른 기기의 로그인은 모두 해제되었습니다.')).toBeInTheDocument();
    expect(passwordInput('현재 비밀번호')).toHaveValue('');
    const [request] = api.callsTo('POST', '/auth/me/password');
    expect(request?.body).toEqual({ currentPassword: 'old secret 1', newPassword: 'new secret 22' });
    expect(request?.headers.has(CSRF_HEADER_NAME)).toBe(true);
    expect(api.callsTo('GET', '/auth/csrf').length).toBeGreaterThanOrEqual(2);
  });

  it('tells when to try again after 429 (password-change limit)', async () => {
    const { api, user } = await openSettings();
    api.on('POST', '/auth/me/password', () => problem(429, 'RATE_LIMITED', {}, { 'Retry-After': '900' }));

    await changePassword(user);

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent(/요청이 너무 많습니다\..*이후에 다시 시도해 주세요\./);
    expect(alert).toHaveFocus();
  });
});

describe('account settings: language (FR-323, AC-322)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('applies the language at once and saves it to the account', async () => {
    const { api, user } = await openSettings();
    api.on('PATCH', '/auth/me', (call) => json({ ...USER, ...(call.body as object), version: USER.version + 1 }));

    await user.selectOptions(screen.getByRole('combobox', { name: '화면 언어' }), 'en');

    expect(await screen.findByRole('heading', { level: 1, name: 'Account & language settings' })).toBeInTheDocument();
    await waitFor(() =>
      expect(api.callsTo('PATCH', '/auth/me')[0]?.body).toEqual({ version: USER.version, locale: 'en' }),
    );
    expect(getCurrentLanguage()).toBe('en');
  });

  it('switches back and explains when the language cannot be saved', async () => {
    const { api, user } = await openSettings();
    api.on('PATCH', '/auth/me', problem(500, 'INTERNAL_ERROR'));

    await user.selectOptions(screen.getByRole('combobox', { name: '화면 언어' }), 'en');

    expect(await screen.findByText(/언어 설정을 계정에 저장하지 못했습니다\./)).toBeInTheDocument();
    expect(getCurrentLanguage()).toBe('ko');
  });

  it('on 409 loads the latest settings and asks to choose again', async () => {
    const { api, user } = await openSettings();
    api.on('PATCH', '/auth/me', problem(409, 'VERSION_CONFLICT', { currentVersion: USER.version + 1 }));
    api.on('GET', '/auth/me', json({ ...USER, version: USER.version + 1 }));

    await user.selectOptions(screen.getByRole('combobox', { name: '화면 언어' }), 'en');

    expect(await screen.findByText(/다른 곳에서 계정 설정이 먼저 바뀌어 언어를 저장하지 못했습니다/)).toBeInTheDocument();
    expect(getCurrentLanguage()).toBe('ko');
  });
});
