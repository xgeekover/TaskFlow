import { act, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { NOTIFICATION_POLL_INTERVAL_MS } from '@/features/notifications/api';
import { changeLanguage } from '@/i18n/i18n';

import { type FakeApi, installFakeApi } from '../../support/fake-api';
import { installNotifications, notification } from '../../support/fake-notifications';
import { USER } from '../../support/fixtures';
import { renderRoute } from '../../test-utils';

/** What the browser does when the tab is hidden or shown again (TanStack Query listens for `visibilitychange`). */
function setVisibility(state: DocumentVisibilityState) {
  Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => state });
  act(() => {
    document.dispatchEvent(new Event('visibilitychange', { bubbles: true }));
  });
}

function polls(api: FakeApi): number {
  return api.callsTo('GET', '/notifications/unread-count').length;
}

/** Moves the clock on and lets the requests it started settle. */
async function wait(ms: number) {
  await act(() => vi.advanceTimersByTimeAsync(ms));
}

/**
 * The words axe-core 4.14 compares for `label-content-name-mismatch` (WCAG 2.5.3 Label in Name — `curateTokens` in
 * axe.js): parenthesised text is dropped, anything but a letter or a digit separates words, and words are cut as
 * `Intl.Segmenter` cuts them — so "3개" is one word, not "3" and "개" (axe also drops emoji; there are none here).
 * jsdom has neither axe nor a layout to tell what is on screen, so this stands in for the rule; the rule itself runs
 * in the browser in the E2E `checkScreen` (DEF-20261102-01).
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

/** axe's test: the visible text's words stand side by side, in order, among the name's words (no text — nothing to match). */
function nameSaysVisibleText(name: string, visible: string): boolean {
  const needle = axeWords(visible);
  const haystack = axeWords(name);
  return needle.length === 0 || haystack.some((_, start) => needle.every((word, i) => haystack[start + i] === word));
}

describe('header notification badge (SCR-16, D-026, FR-287)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  afterEach(() => {
    vi.useRealTimers();
    // Back to the document's own (visible) state.
    Reflect.deleteProperty(document, 'visibilityState');
  });

  it('shows the unread count as a number that is also in the link\'s name', async () => {
    const api = installFakeApi();
    installNotifications(api, [notification(), notification(), notification({ read: true })]);
    renderRoute('/workspaces');

    const bell = await screen.findByRole('link', { name: '알림, 읽지 않음 2' });
    expect(bell).toHaveAttribute('href', '/notifications');
    expect(bell).toHaveTextContent('2');
  });

  it('caps the badge at 99+ and shows no number when nothing is unread', async () => {
    const api = installFakeApi();
    const notes = installNotifications(api, Array.from({ length: 120 }, () => notification()));
    const { queryClient } = renderRoute('/workspaces');

    expect(await screen.findByRole('link', { name: '알림, 읽지 않음 99+ (정확히 120개)' })).toHaveTextContent('99+');
    notes.notifications = [];
    await act(() => queryClient.invalidateQueries({ queryKey: ['notifications'] }));
    // The main navigation has a link of the same name; the badge is the header's.
    const bell = await within(screen.getByRole('banner')).findByRole('link', { name: '알림' });
    expect(bell).toHaveTextContent(/^$/);
  });

  it(`asks again every ${NOTIFICATION_POLL_INTERVAL_MS / 1000} s while the tab is visible`, async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const api = installFakeApi();
    const notes = installNotifications(api, [notification(), notification()]);
    renderRoute('/workspaces');
    await screen.findByRole('link', { name: '알림, 읽지 않음 2' });
    expect(polls(api)).toBe(1);
    notes.notifications.push(notification());

    await wait(30_000);
    expect(polls(api)).toBe(1);
    await wait(30_000);

    await waitFor(() => expect(polls(api)).toBe(2));
    expect(await screen.findByRole('link', { name: '알림, 읽지 않음 3' })).toHaveTextContent('3');
  });

  it('sends nothing while the tab is hidden and asks at once when it is visible again', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const api = installFakeApi();
    const notes = installNotifications(api, [notification()]);
    renderRoute('/workspaces');
    await screen.findByRole('link', { name: '알림, 읽지 않음 1' });

    setVisibility('hidden');
    await wait(5 * NOTIFICATION_POLL_INTERVAL_MS);
    expect(polls(api)).toBe(1);

    notes.notifications.push(notification());
    setVisibility('visible');
    await waitFor(() => expect(polls(api)).toBe(2));
    expect(await screen.findByRole('link', { name: '알림, 읽지 않음 2' })).toBeInTheDocument();
    // And the 60-second rhythm goes on.
    await wait(NOTIFICATION_POLL_INTERVAL_MS);
    await waitFor(() => expect(polls(api)).toBe(3));
  });

  it('keeps the last count when a poll fails and catches up at the next one, quietly', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const api = installFakeApi();
    const notes = installNotifications(api, [notification(), notification()]);
    renderRoute('/workspaces');
    await screen.findByRole('link', { name: '알림, 읽지 않음 2' });

    notes.failCount = true;
    await wait(NOTIFICATION_POLL_INTERVAL_MS);
    await waitFor(() => expect(polls(api)).toBe(2));
    expect(screen.getByRole('link', { name: '알림, 읽지 않음 2' })).toHaveTextContent('2');
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();

    notes.failCount = false;
    notes.notifications.push(notification());
    await wait(NOTIFICATION_POLL_INTERVAL_MS);
    expect(await screen.findByRole('link', { name: '알림, 읽지 않음 3' })).toBeInTheDocument();
  });
});

describe('header notification badge: its text is a word of the link\'s name, outside parentheses (WCAG 2.5.3, DEF-20261102-01)', () => {
  // Above 99 the badge says "99+" and the name says it too, then the exact number (in parentheses).
  const cases = [
    { language: 'ko', unread: 0, name: '알림', badge: '' },
    { language: 'ko', unread: 1, name: '알림, 읽지 않음 1', badge: '1' },
    { language: 'ko', unread: 99, name: '알림, 읽지 않음 99', badge: '99' },
    { language: 'ko', unread: 100, name: '알림, 읽지 않음 99+ (정확히 100개)', badge: '99+' },
    { language: 'ko', unread: 150, name: '알림, 읽지 않음 99+ (정확히 150개)', badge: '99+' },
    { language: 'en', unread: 0, name: 'Notifications', badge: '' },
    { language: 'en', unread: 1, name: 'Notifications, 1 unread', badge: '1' },
    { language: 'en', unread: 99, name: 'Notifications, 99 unread', badge: '99' },
    { language: 'en', unread: 100, name: 'Notifications, 99+ unread (exactly 100)', badge: '99+' },
    { language: 'en', unread: 150, name: 'Notifications, 99+ unread (exactly 150)', badge: '99+' },
  ] as const;

  it.each(cases)('$language, $unread unread: "$name", badge "$badge"', async ({ language, unread, name, badge }) => {
    await changeLanguage(language);
    const api = installFakeApi({ user: { ...USER, locale: language } });
    installNotifications(api, Array.from({ length: unread }, () => notification()));
    renderRoute('/workspaces');
    await waitFor(() => expect(polls(api)).toBe(1));

    const bell = await within(await screen.findByRole('banner')).findByRole('link', { name });
    expect(bell.textContent).toBe(badge);
    expect(nameSaysVisibleText(name, badge)).toBe(true);
  });

  it('tells the names axe flagged from the ones it passes', () => {
    // Before DEF-20261102-01: the number was only inside parentheses.
    expect(nameSaysVisibleText('알림 (읽지 않은 알림 1개)', '1')).toBe(false);
    expect(nameSaysVisibleText('Notifications (1 unread)', '1')).toBe(false);
    // A Korean counter sticks to the number: "1개" is one word.
    expect(nameSaysVisibleText('알림, 읽지 않은 알림 1개', '1')).toBe(false);
    // Above 99 the exact number alone is not what the badge shows.
    expect(nameSaysVisibleText('Notifications, 150 unread (99+)', '99+')).toBe(false);
    expect(nameSaysVisibleText('Notifications, 1 unread', '1')).toBe(true);
    expect(nameSaysVisibleText('알림, 읽지 않음 99+ (정확히 150개)', '99+')).toBe(true);
  });
});
