import { render, screen, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { AppProviders } from '@/app/providers/AppProviders';
import { LabelledPagination } from '@/components/LabelledPagination';
import { changeLanguage } from '@/i18n/i18n';

/**
 * DEF-20261221-01: every list with two or more pages failed axe `label-content-name-mismatch` (serious, WCAG 2.5.3
 * Label in Name) in Korean — the page buttons show "1".."5" but were named "1페이지".."5페이지", and "1페이지" is one
 * word, not "1" (the rule of DEF-20261102-01). English ("Page 1") passed. The name is now "1 페이지".
 */

/**
 * The words axe-core 4.14 compares (`curateTokens` in axe.js): NFKD, parenthesised text dropped, anything but a
 * letter or a digit a separator, then words as `Intl.Segmenter` cuts them. The NFKD step matters here: Node's ICU
 * cuts a precomposed "1페이지" into "1" and "페이지", but after NFKD (Hangul as conjoining jamo, as axe sees it in the
 * browser) "1페이지" is one word. Same stand-in as NotificationBell.test.tsx; the rule itself runs in the E2E
 * `checkScreen`.
 */
function axeWords(text: string): string[] {
  let rest = text.toLowerCase().normalize('NFKD');
  for (let previous = ''; previous !== rest; ) {
    previous = rest;
    rest = rest.replace(/\([^()]*\)/g, '');
  }
  rest = rest.replace(/[^\p{L}\p{N}]/gu, ' ');
  return [...new Intl.Segmenter(undefined, { granularity: 'word' }).segment(rest)]
    .map(({ segment }) => segment.trim())
    .filter(Boolean);
}

/** axe's test: the visible text's words stand side by side, in order, among the name's words. */
function axeSaysVisibleTextIsInName(visible: string, name: string): boolean {
  const needle = axeWords(visible);
  const haystack = axeWords(name);
  return needle.length === 0 || haystack.some((_, start) => needle.every((word, i) => haystack[start + i] === word));
}

/** The simpler word rule of DashboardPage.test.tsx (`visibleTextIsInName`): words split at non-letters/digits. */
function visibleTextIsInName(visible: string, name: string): boolean {
  const words = (text: string) => text.toLowerCase().split(/[^\p{L}\p{N}]+/u).filter(Boolean);
  const [shown, named] = [words(visible), words(name)];
  return named.some((_, start) => shown.every((word, offset) => named[start + offset] === word));
}

function renderPagination(props: { page?: number; totalPages: number; onChange?: (page: number) => void }) {
  render(
    <AppProviders env="test">
      <LabelledPagination
        label="Pages"
        page={props.page ?? 1}
        totalPages={props.totalPages}
        onChange={props.onChange ?? (() => undefined)}
      />
    </AppProviders>,
  );
}

/** The numbered page buttons (Mantine marks the previous/next controls, which show only an icon). */
function pageButtons(): HTMLElement[] {
  return within(screen.getByRole('navigation', { name: 'Pages' }))
    .getAllByRole('button')
    .filter((button) => /^\d+$/.test(button.textContent ?? ''));
}

describe('LabelledPagination: a page button\'s name has its number as a word of its own (WCAG 2.5.3, DEF-20261221-01)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it.each([
    { language: 'ko', names: ['1 페이지', '2 페이지', '3 페이지', '4 페이지', '5 페이지'] },
    { language: 'en', names: ['Page 1', 'Page 2', 'Page 3', 'Page 4', 'Page 5'] },
  ] as const)('$language: five pages, each button named by its number', async ({ language, names }) => {
    await changeLanguage(language);
    renderPagination({ totalPages: 5 });

    const buttons = pageButtons();
    expect(buttons.map((button) => button.textContent)).toEqual(['1', '2', '3', '4', '5']);
    expect(buttons.map((button) => button.getAttribute('aria-label'))).toEqual(names);
    for (const button of buttons) {
      const visible = button.textContent ?? '';
      const name = button.getAttribute('aria-label') ?? '';
      expect(axeSaysVisibleTextIsInName(visible, name), `"${visible}" in "${name}"`).toBe(true);
      expect(visibleTextIsInName(visible, name), `"${visible}" in "${name}"`).toBe(true);
    }
  });

  it.each(['ko', 'en'] as const)('%s: many pages (with gaps) — every numbered button passes, two-digit ones too', async (language) => {
    await changeLanguage(language);
    renderPagination({ page: 12, totalPages: 25 });

    const buttons = pageButtons();
    expect(buttons.map((button) => button.textContent)).toContain('12');
    expect(buttons.map((button) => button.textContent)).toContain('25');
    for (const button of buttons) {
      const visible = button.textContent ?? '';
      const name = button.getAttribute('aria-label') ?? '';
      expect(axeSaysVisibleTextIsInName(visible, name), `"${visible}" in "${name}"`).toBe(true);
      expect(visibleTextIsInName(visible, name), `"${visible}" in "${name}"`).toBe(true);
    }
  });

  it('keeps the spoken names for the previous/next controls and reports the clicked page', async () => {
    const onChange = vi.fn();
    renderPagination({ page: 2, totalPages: 3, onChange });
    const user = userEvent.setup();

    const navigation = screen.getByRole('navigation', { name: 'Pages' });
    expect(within(navigation).getByRole('button', { name: '이전 페이지' })).toBeInTheDocument();
    await user.click(within(navigation).getByRole('button', { name: '3 페이지' }));
    expect(onChange).toHaveBeenLastCalledWith(3);
    await user.click(within(navigation).getByRole('button', { name: '다음 페이지' }));
    expect(onChange).toHaveBeenLastCalledWith(3);
  });

  it('renders nothing for a single page', () => {
    renderPagination({ totalPages: 1 });
    expect(screen.queryByRole('navigation', { name: 'Pages' })).not.toBeInTheDocument();
  });

  it('tells the name axe flagged from the one it passes', () => {
    // Before DEF-20261221-01: the counter noun stuck to the number.
    expect(axeSaysVisibleTextIsInName('1', '1페이지')).toBe(false);
    expect(visibleTextIsInName('1', '1페이지')).toBe(false);
    expect(axeSaysVisibleTextIsInName('12', '12페이지')).toBe(false);
    expect(axeSaysVisibleTextIsInName('1', '1 페이지')).toBe(true);
    expect(axeSaysVisibleTextIsInName('1', 'Page 1')).toBe(true);
  });
});
