import { screen, within } from '@testing-library/react';
import { beforeEach, describe, expect, it } from 'vitest';

import { changeLanguage } from '@/i18n/i18n';
import enCommon from '@/i18n/en/common.json';
import enPages from '@/i18n/en/pages.json';
import koCommon from '@/i18n/ko/common.json';
import koPages from '@/i18n/ko/pages.json';

import { installFakeApi } from '../support/fake-api';
import { renderRoute } from '../test-utils';

/**
 * D-122, login layout 1: on the sign-in, registration and password-reset pages the banner holds the language select
 * and the theme button in a row of their own and, under it, the brand block — the mark and the app name as one link
 * to the sign-in page, the tagline under the link. The name is no heading; the page keeps its single h1.
 */

const LANGUAGES = {
  ko: { common: koCommon, pages: koPages, language: '언어', theme: '테마' },
  en: { common: enCommon, pages: enPages, language: 'Language', theme: 'Theme' },
} as const;

type Language = keyof typeof LANGUAGES;

const SCREENS = [
  { path: '/login', title: (language: Language) => LANGUAGES[language].pages.login.title },
  { path: '/register', title: (language: Language) => LANGUAGES[language].pages.register.title },
  { path: '/password-reset', title: (language: Language) => LANGUAGES[language].pages.passwordReset.title },
];

async function authScreen(path: string, title: string) {
  installFakeApi({ user: null });
  renderRoute(path);
  await screen.findByRole('heading', { level: 1, name: title });
  return { banner: screen.getByRole('banner') };
}

describe.each(['ko', 'en'] as const)('AuthLayout (%s): the brand block of login layout 1 (D-122)', (language) => {
  const strings = LANGUAGES[language];

  beforeEach(async () => {
    await changeLanguage(language);
  });

  it.each(SCREENS)('$path: the banner holds the language select, the theme button and the TaskFlow link', async ({
    path,
    title,
  }) => {
    const { banner } = await authScreen(path, title(language));

    expect(within(banner).getByRole('combobox', { name: strings.language })).toBeInTheDocument();
    expect(within(banner).getByRole('button', { name: strings.theme })).toBeInTheDocument();
    const brand = within(banner).getByRole('link', { name: strings.common.appName });
    expect(brand).toHaveAccessibleName('TaskFlow');
    expect(brand).toHaveAttribute('href', '/login');
    const mark = brand.querySelector('svg');
    expect(mark).not.toBeNull();
    expect(mark).toHaveAttribute('aria-hidden', 'true');
    expect(mark).toHaveAttribute('width', '56');
    expect(mark).toHaveAttribute('height', '56');
  });

  it.each(SCREENS)('$path: the tagline is under the link, not inside it', async ({ path, title }) => {
    const { banner } = await authScreen(path, title(language));

    const tagline = within(banner).getByText(strings.common.tagline);
    expect(tagline).toHaveTextContent(
      language === 'ko' ? '할 일과 일정을 한 흐름으로' : 'Tasks and schedules in one flow',
    );
    const brand = within(banner).getByRole('link', { name: strings.common.appName });
    expect(brand).not.toContainElement(tagline);
    expect(tagline.closest('a')).toBeNull();
    expect(brand.compareDocumentPosition(tagline) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it.each(SCREENS)('$path: exactly one h1 (the page title) and no heading named TaskFlow', async ({ path, title }) => {
    await authScreen(path, title(language));

    const h1 = screen.getAllByRole('heading', { level: 1 });
    expect(h1).toHaveLength(1);
    expect(h1[0]).toHaveAccessibleName(title(language));
    expect(screen.queryByRole('heading', { name: strings.common.appName })).not.toBeInTheDocument();
  });

  it('puts the controls before the brand link in the DOM, as on the screen (Tab: language, theme, TaskFlow)', async () => {
    const { banner } = await authScreen('/login', strings.pages.login.title);

    const language = within(banner).getByRole('combobox', { name: strings.language });
    const theme = within(banner).getByRole('button', { name: strings.theme });
    const brand = within(banner).getByRole('link', { name: strings.common.appName });
    expect(language.compareDocumentPosition(theme) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(theme.compareDocumentPosition(brand) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    // The card comes after the whole banner.
    const main = screen.getByRole('main');
    expect(banner.compareDocumentPosition(main) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(banner).not.toContainElement(main);
  });
});
