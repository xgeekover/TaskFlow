import { render, screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { AppProviders } from '@/app/providers/AppProviders';
import { COLOR_SCHEME_STORAGE_KEY } from '@/app/providers/color-scheme-config';
import { ColorSchemeMenu } from '@/components/ColorSchemeMenu';
import { changeLanguage } from '@/i18n/i18n';

/** D-121: the header's theme menu — 다크 / 라이트 / 시스템, applied at once, stored in this browser only. */

const ATTRIBUTE = 'data-mantine-color-scheme';

function renderMenu() {
  render(
    <AppProviders env="test">
      <ColorSchemeMenu />
    </AppProviders>,
  );
  return userEvent.setup();
}

async function openMenu(user: ReturnType<typeof userEvent.setup>, name = '테마') {
  await user.click(screen.getByRole('button', { name }));
  return screen.findByRole('menu');
}

/** The radio items' names and their `aria-checked`, in menu order. */
function items(menu: HTMLElement) {
  return within(menu)
    .getAllByRole('menuitemradio')
    .map((item) => [item.textContent, item.getAttribute('aria-checked')]);
}

describe('ColorSchemeMenu', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('is a button named 테마 whatever the setting, opening exactly 다크 / 라이트 / 시스템 with 다크 checked by default', async () => {
    const user = renderMenu();
    const trigger = screen.getByRole('button', { name: '테마' });
    expect(trigger).toHaveAttribute('aria-haspopup', 'menu');

    const menu = await openMenu(user);

    expect(items(menu)).toEqual([
      ['다크', 'true'],
      ['라이트', 'false'],
      ['시스템', 'false'],
    ]);
    expect(document.documentElement).toHaveAttribute(ATTRIBUTE, 'dark');
  });

  it('applies 라이트 at once, stores it in this browser and closes; reopened, 라이트 is the checked item', async () => {
    const user = renderMenu();
    const menu = await openMenu(user);

    await user.click(within(menu).getByRole('menuitemradio', { name: '라이트' }));

    await waitFor(() => expect(screen.queryByRole('menu')).not.toBeInTheDocument());
    expect(document.documentElement).toHaveAttribute(ATTRIBUTE, 'light');
    expect(window.localStorage.getItem(COLOR_SCHEME_STORAGE_KEY)).toBe('light');
    expect(screen.getByRole('button', { name: '테마' })).toBeInTheDocument();
    expect(items(await openMenu(user))).toEqual([
      ['다크', 'false'],
      ['라이트', 'true'],
      ['시스템', 'false'],
    ]);

    await user.click(screen.getByRole('menuitemradio', { name: '다크' }));
    expect(document.documentElement).toHaveAttribute(ATTRIBUTE, 'dark');
    expect(window.localStorage.getItem(COLOR_SCHEME_STORAGE_KEY)).toBe('dark');
  });

  it.each([
    { osDark: true, expected: 'dark' },
    { osDark: false, expected: 'light' },
  ])('stores 시스템 as "auto" and shows what the OS prefers (OS dark: $osDark → $expected)', async ({ osDark, expected }) => {
    const setupMatchMedia = window.matchMedia.bind(window);
    vi.spyOn(window, 'matchMedia').mockImplementation((query: string) => ({
      ...setupMatchMedia(query),
      matches: query === '(prefers-color-scheme: dark)' && osDark,
    }));
    window.localStorage.setItem(COLOR_SCHEME_STORAGE_KEY, osDark ? 'light' : 'dark');
    const user = renderMenu();

    await user.click(within(await openMenu(user)).getByRole('menuitemradio', { name: '시스템' }));

    expect(window.localStorage.getItem(COLOR_SCHEME_STORAGE_KEY)).toBe('auto');
    expect(document.documentElement).toHaveAttribute(ATTRIBUTE, expected);
    expect(items(await openMenu(user))).toEqual([
      ['다크', 'false'],
      ['라이트', 'false'],
      ['시스템', 'true'],
    ]);
  });

  it('Escape closes the menu without changing the setting and gives the focus back to the button', async () => {
    window.localStorage.setItem(COLOR_SCHEME_STORAGE_KEY, 'light');
    const user = renderMenu();
    await openMenu(user);

    await user.keyboard('{Escape}');

    await waitFor(() => expect(screen.queryByRole('menu')).not.toBeInTheDocument());
    expect(screen.getByRole('button', { name: '테마' })).toHaveFocus();
    expect(document.documentElement).toHaveAttribute(ATTRIBUTE, 'light');
    expect(window.localStorage.getItem(COLOR_SCHEME_STORAGE_KEY)).toBe('light');
  });

  it('opens on ArrowDown from the button, on the checked item; the arrows walk and Enter picks and closes', async () => {
    const user = renderMenu();
    await user.tab();
    const trigger = screen.getByRole('button', { name: '테마' });
    expect(trigger).toHaveFocus();

    await user.keyboard('{ArrowDown}');

    const menu = await screen.findByRole('menu');
    await waitFor(() => expect(within(menu).getByRole('menuitemradio', { name: '다크' })).toHaveFocus());
    await user.keyboard('{ArrowDown}');
    expect(within(menu).getByRole('menuitemradio', { name: '라이트' })).toHaveFocus();
    await user.keyboard('{Enter}');

    await waitFor(() => expect(screen.queryByRole('menu')).not.toBeInTheDocument());
    expect(document.documentElement).toHaveAttribute(ATTRIBUTE, 'light');
    expect(window.localStorage.getItem(COLOR_SCHEME_STORAGE_KEY)).toBe('light');
  });

  it('speaks English in English: Theme, Dark / Light / System', async () => {
    await changeLanguage('en');
    const user = renderMenu();

    const menu = await openMenu(user, 'Theme');

    expect(items(menu)).toEqual([
      ['Dark', 'true'],
      ['Light', 'false'],
      ['System', 'false'],
    ]);
  });
});
