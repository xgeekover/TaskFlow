import { keepPreviousData, type QueryClient, queryOptions, useMutation, useQueryClient } from '@tanstack/react-query';

import { api, unwrap } from '@/api/client';
import type { components } from '@/api/generated/schema';

export type Notification = components['schemas']['Notification'];
export type NotificationType = components['schemas']['NotificationType'];
export type NotificationPage = components['schemas']['NotificationPage'];

/** Notifications per page (the contract's default `size`). */
export const NOTIFICATIONS_PAGE_SIZE = 20;

/** How often the unread count (and an open notification list) is fetched again — D-026, ADR-006 §3.3. */
export const NOTIFICATION_POLL_INTERVAL_MS = 60_000;

/** Notifications are the signed-in user's own — not task data, so they have a root of their own. */
export const notificationKeys = {
  all: ['notifications'] as const,
  unreadCount: () => [...notificationKeys.all, 'unread-count'] as const,
  lists: () => [...notificationKeys.all, 'list'] as const,
  list: (params: { unreadOnly: boolean; page: number }) => [...notificationKeys.lists(), params] as const,
};

/**
 * Polling as ADR-006 §3.3 has it: every 60 s while the tab is visible — a hidden tab sends nothing
 * (`refetchIntervalInBackground: false`; TanStack Query reads `document.visibilityState`) — and once at once when the
 * tab becomes visible again (`refetchOnWindowFocus: 'always'`, however fresh the last answer). A failed poll is
 * retried quietly by the next one; the last answer stays on screen meanwhile.
 */
const polling = {
  refetchInterval: NOTIFICATION_POLL_INTERVAL_MS,
  refetchIntervalInBackground: false,
  refetchOnWindowFocus: 'always',
} as const;

/** The header badge's number (contract `getUnreadNotificationCount` — the same notifications as the list). */
export function unreadCountQuery() {
  return queryOptions({
    queryKey: notificationKeys.unreadCount(),
    queryFn: async ({ signal }) => unwrap(await api.GET('/notifications/unread-count', { signal })).count,
    ...polling,
  });
}

/**
 * One page of my notifications, newest first (`createdAt desc → id desc`, fixed — D-048 A-22); `unreadOnly` for the
 * unread ones. Notifications of projects I can no longer open are left out by the server (FR-285). `page` is 0-based.
 */
export function notificationsQuery(params: { unreadOnly: boolean; page: number }) {
  return queryOptions({
    queryKey: notificationKeys.list(params),
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/notifications', {
          params: {
            query: { unreadOnly: params.unreadOnly || undefined, page: params.page, size: NOTIFICATIONS_PAGE_SIZE },
          },
          signal,
        }),
      ),
    placeholderData: keepPreviousData,
    ...polling,
  });
}

/** After a read state changed: the badge and every list. */
export function refreshNotifications(queryClient: QueryClient) {
  return queryClient.invalidateQueries({ queryKey: notificationKeys.all });
}

/**
 * `markNotificationRead` (idempotent; someone else's id is 404 — FR-286). The refresh is part of the mutation, so it
 * also happens when the notification was opened and the screen has moved on to the task.
 */
export function useMarkNotificationRead() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (notificationId: string) => {
      await api.POST('/notifications/{notificationId}/read', { params: { path: { notificationId } } });
    },
    onSettled: () => refreshNotifications(queryClient),
  });
}

/** `markAllNotificationsRead` — everything created up to now; newer ones stay unread. */
export function useMarkAllNotificationsRead() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async () => {
      await api.POST('/notifications/read-all');
    },
    onSettled: () => refreshNotifications(queryClient),
  });
}
