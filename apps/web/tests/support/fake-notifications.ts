import type { components } from '@/api/generated/schema';

import { type ApiCall, type FakeApi, json, noContent, problem } from './fake-api';
import { PROJECT_ID, TASK_ID, TEAM_WORKSPACE_ID } from './fixtures';

type Notification = components['schemas']['Notification'];

let sequence = 0;

/** A notification of mine (contract `Notification`) — unread `TASK_ASSIGNED` by 김철수 on the fixtures' task. */
export function notification(overrides: Partial<Notification> = {}): Notification {
  sequence += 1;
  return {
    id: `0192f5d0-0000-7000-8000-${String(0x400000 + sequence).padStart(12, '0')}`,
    type: 'TASK_ASSIGNED',
    read: false,
    readAt: null,
    actor: { id: '0192f5d0-0000-7000-8000-0000000000a2', displayName: '김철수' },
    project: { id: PROJECT_ID, name: '모바일 앱', workspaceId: TEAM_WORKSPACE_ID },
    task: { id: TASK_ID, title: '로그인 화면 설계', statusCategory: 'NOT_STARTED', archived: false },
    commentId: null,
    createdAt: '2026-11-01T03:00:00Z',
    ...overrides,
  };
}

export interface FakeNotifications {
  notifications: Notification[];
  unreadCount(): number;
  /** While `true`, the unread count answers 500 (a poll that fails). */
  failCount: boolean;
}

/**
 * `listNotifications` (newest first — `createdAt desc → id desc`, `unreadOnly`, pages), `getUnreadNotificationCount`,
 * `markNotificationRead` (unknown id → 404, idempotent) and `markAllNotificationsRead` over a list of my notifications.
 */
export function installNotifications(api: FakeApi, initial: Notification[] = []): FakeNotifications {
  const state: FakeNotifications = {
    notifications: [...initial],
    unreadCount: () => state.notifications.filter((item) => !item.read).length,
    failCount: false,
  };
  const at = '2026-11-01T06:00:00Z';
  const newestFirst = (a: Notification, b: Notification) =>
    b.createdAt.localeCompare(a.createdAt) || b.id.localeCompare(a.id);

  api.on('GET', '/notifications/unread-count', () =>
    state.failCount ? problem(500, 'INTERNAL_ERROR') : json({ count: state.unreadCount() }),
  );

  api.on('GET', '/notifications', (call: ApiCall) => {
    const unreadOnly = call.query.get('unreadOnly') === 'true';
    const page = Number(call.query.get('page') ?? '0');
    const size = Number(call.query.get('size') ?? '20');
    const all = state.notifications.filter((item) => !unreadOnly || !item.read).sort(newestFirst);
    return json({
      items: all.slice(page * size, page * size + size),
      page,
      size,
      totalElements: all.length,
      totalPages: Math.ceil(all.length / size),
    });
  });

  api.on('POST', '/notifications/:notificationId/read', (_call: ApiCall, params) => {
    const target = state.notifications.find((item) => item.id === params['notificationId']);
    if (!target) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    state.notifications = state.notifications.map((item) =>
      item === target ? { ...item, read: true, readAt: item.readAt ?? at } : item,
    );
    return noContent();
  });

  api.on('POST', '/notifications/read-all', () => {
    state.notifications = state.notifications.map((item) => ({ ...item, read: true, readAt: item.readAt ?? at }));
    return noContent();
  });

  return state;
}
