import { Calendar } from '@mantine/dates';
import { act, render, screen } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import dayjs from 'dayjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { AppProviders } from '@/app/providers/AppProviders';
import { LANGUAGE_STORAGE_KEY } from '@/i18n/config';
import { changeLanguage, getCurrentLanguage } from '@/i18n/i18n';

import { installFakeApi } from '../support/fake-api';
import { renderRoute } from '../test-utils';

describe('language switching', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
    window.localStorage.clear();
  });

  it('starts in Korean with matching <html lang> and dayjs locale', () => {
    expect(getCurrentLanguage()).toBe('ko');
    expect(document.documentElement).toHaveAttribute('lang', 'ko');
    expect(dayjs.locale()).toBe('ko');
  });

  it('switches the screen from Korean to English and remembers the choice', async () => {
    installFakeApi({ user: null });
    const user = userEvent.setup();
    renderRoute('/login');
    expect(await screen.findByRole('heading', { level: 1, name: '로그인' })).toBeInTheDocument();

    await user.selectOptions(screen.getByRole('combobox', { name: '언어' }), 'en');

    expect(await screen.findByRole('heading', { level: 1, name: 'Sign in' })).toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: 'Email' })).toBeInTheDocument();
    expect(screen.getByRole('combobox', { name: 'Language' })).toHaveValue('en');
    expect(screen.queryByRole('heading', { name: '로그인' })).not.toBeInTheDocument();
    expect(document.documentElement).toHaveAttribute('lang', 'en');
    expect(dayjs.locale()).toBe('en');
    expect(window.localStorage.getItem(LANGUAGE_STORAGE_KEY)).toBe('en');
  });

  it('formats Mantine date components in the active language', async () => {
    render(
      <AppProviders env="test">
        <Calendar defaultDate="2026-10-01" />
      </AppProviders>,
    );
    expect(screen.getByText('10월 2026')).toBeInTheDocument();

    await act(() => changeLanguage('en'));

    expect(screen.getByText('October 2026')).toBeInTheDocument();
  });

  it('still switches when the browser blocks storage', async () => {
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new DOMException('Storage is disabled', 'SecurityError');
    });

    await expect(changeLanguage('en')).resolves.toBeUndefined();

    expect(getCurrentLanguage()).toBe('en');
    expect(document.documentElement).toHaveAttribute('lang', 'en');
  });
});
