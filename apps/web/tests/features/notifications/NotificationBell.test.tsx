import { act, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { NOTIFICATION_POLL_INTERVAL_MS } from '@/features/notifications/api';
import { changeLanguage } from '@/i18n/i18n';

import { type FakeApi, installFakeApi } from '../../support/fake-api';
import { installNotifications, notification } from '../../support/fake-notifications';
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

    const bell = await screen.findByRole('link', { name: '알림 (읽지 않은 알림 2개)' });
    expect(bell).toHaveAttribute('href', '/notifications');
    expect(bell).toHaveTextContent('2');
  });

  it('caps the badge at 99+ and shows no number when nothing is unread', async () => {
    const api = installFakeApi();
    const notes = installNotifications(api, Array.from({ length: 120 }, () => notification()));
    const { queryClient } = renderRoute('/workspaces');

    expect(await screen.findByRole('link', { name: '알림 (읽지 않은 알림 120개)' })).toHaveTextContent('99+');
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
    await screen.findByRole('link', { name: '알림 (읽지 않은 알림 2개)' });
    expect(polls(api)).toBe(1);
    notes.notifications.push(notification());

    await wait(30_000);
    expect(polls(api)).toBe(1);
    await wait(30_000);

    await waitFor(() => expect(polls(api)).toBe(2));
    expect(await screen.findByRole('link', { name: '알림 (읽지 않은 알림 3개)' })).toHaveTextContent('3');
  });

  it('sends nothing while the tab is hidden and asks at once when it is visible again', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const api = installFakeApi();
    const notes = installNotifications(api, [notification()]);
    renderRoute('/workspaces');
    await screen.findByRole('link', { name: '알림 (읽지 않은 알림 1개)' });

    setVisibility('hidden');
    await wait(5 * NOTIFICATION_POLL_INTERVAL_MS);
    expect(polls(api)).toBe(1);

    notes.notifications.push(notification());
    setVisibility('visible');
    await waitFor(() => expect(polls(api)).toBe(2));
    expect(await screen.findByRole('link', { name: '알림 (읽지 않은 알림 2개)' })).toBeInTheDocument();
    // And the 60-second rhythm goes on.
    await wait(NOTIFICATION_POLL_INTERVAL_MS);
    await waitFor(() => expect(polls(api)).toBe(3));
  });

  it('keeps the last count when a poll fails and catches up at the next one, quietly', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const api = installFakeApi();
    const notes = installNotifications(api, [notification(), notification()]);
    renderRoute('/workspaces');
    await screen.findByRole('link', { name: '알림 (읽지 않은 알림 2개)' });

    notes.failCount = true;
    await wait(NOTIFICATION_POLL_INTERVAL_MS);
    await waitFor(() => expect(polls(api)).toBe(2));
    expect(screen.getByRole('link', { name: '알림 (읽지 않은 알림 2개)' })).toHaveTextContent('2');
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();

    notes.failCount = false;
    notes.notifications.push(notification());
    await wait(NOTIFICATION_POLL_INTERVAL_MS);
    expect(await screen.findByRole('link', { name: '알림 (읽지 않은 알림 3개)' })).toBeInTheDocument();
  });
});
