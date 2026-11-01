import { screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import type { components } from '@/api/generated/schema';
import { changeLanguage } from '@/i18n/i18n';

import { installFakeApi, json, problem } from '../../support/fake-api';
import { installNoCollaboration } from '../../support/fake-collaboration';
import { installNoDependencies } from '../../support/fake-dependencies';
import { installNotifications, notification } from '../../support/fake-notifications';
import {
  meAsProjectMember,
  PERSONAL_WORKSPACE,
  project,
  task,
  TASK_ID,
  teamWorkspace,
  transitionConfig,
  USER,
  workflowStatuses,
} from '../../support/fixtures';
import { normalizeSpaces, renderRoute } from '../../test-utils';

type Notification = components['schemas']['Notification'];

const LEE = { id: '0192f5d0-0000-7000-8000-0000000000a3', displayName: '이영희' };
const ASSIGNED = "김철수 님이 '로그인 화면 설계' 업무를 나에게 배정했습니다.";

async function openNotifications(list: Notification[], path = '/notifications', account = USER) {
  const api = installFakeApi({ user: account, workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
  const notes = installNotifications(api, list);
  // The task screen a notification leads to.
  api.on('GET', '/tasks/:taskId', json(task()));
  installNoDependencies(api);
  installNoCollaboration(api);
  api.on('GET', '/projects/:projectId', json(project()));
  api.on('GET', '/projects/:projectId/members', json({ items: [meAsProjectMember()] }));
  api.on('GET', '/projects/:projectId/workflow-statuses', json({ items: workflowStatuses() }));
  api.on('GET', '/projects/:projectId/custom-fields', json({ items: [] }));
  api.on('GET', '/projects/:projectId/workflow-transitions', json(transitionConfig()));
  const view = renderRoute(path);
  await screen.findByRole('heading', { level: 1, name: account.locale === 'en' ? 'Notifications' : '알림' });
  return { api, notes, ...view, user: userEvent.setup() };
}

function items(): HTMLElement[] {
  return within(screen.getByRole('list', { name: /^알림 목록|^Notifications \(/ })).getAllByRole('listitem');
}

/** The header's notification link (the main navigation has one of the same name, without the count). */
function bell() {
  return within(screen.getByRole('banner')).getByRole('link', { name: /^알림/ });
}

describe('notifications (SCR-16, FR-285~287)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('lists mine newest first: a sentence per type with who caused it, the project, the time and whether it is read', async () => {
    await openNotifications([
      notification({ type: 'TASK_OVERDUE', actor: null, createdAt: '2026-11-01T01:00:00Z' }),
      notification({ type: 'TASK_ASSIGNED', createdAt: '2026-11-01T05:00:00Z' }),
      notification({
        type: 'COMMENT_REPLIED',
        actor: LEE,
        commentId: '0192f5d0-0000-7000-8000-000000000301',
        read: true,
        readAt: '2026-11-01T04:30:00Z',
        createdAt: '2026-11-01T03:00:00Z',
      }),
      notification({ type: 'TASK_COMMENTED', actor: LEE, createdAt: '2026-11-01T04:00:00Z' }),
      notification({ type: 'TASK_DUE_SOON', actor: null, createdAt: '2026-11-01T02:00:00Z' }),
    ]);
    await screen.findByRole('list', { name: '알림 목록(최신순)' });

    expect(items().map((item) => normalizeSpaces(item.textContent))).toEqual([
      `${ASSIGNED}프로젝트: 모바일 앱2026. 11. 1. 오후 2:00읽지 않음읽음으로 표시`,
      "이영희 님이 '로그인 화면 설계' 업무에 댓글을 남겼습니다.프로젝트: 모바일 앱2026. 11. 1. 오후 1:00읽지 않음읽음으로 표시",
      "이영희 님이 '로그인 화면 설계' 업무의 내 댓글에 답글을 남겼습니다.프로젝트: 모바일 앱2026. 11. 1. 오후 12:00읽음",
      "'로그인 화면 설계' 업무의 마감일이 다가옵니다.프로젝트: 모바일 앱2026. 11. 1. 오전 11:00읽지 않음읽음으로 표시",
      "'로그인 화면 설계' 업무의 마감일이 지났습니다.프로젝트: 모바일 앱2026. 11. 1. 오전 10:00읽지 않음읽음으로 표시",
    ]);
    expect(within(items()[0] as HTMLElement).getByRole('link', { name: ASSIGNED })).toHaveAttribute(
      'href',
      `/tasks/${TASK_ID}`,
    );
  });

  it('opens the task of a notification and marks it read — the badge follows (FR-287)', async () => {
    const { api, router, user } = await openNotifications([
      notification({ type: 'TASK_ASSIGNED' }),
      notification({ type: 'TASK_COMMENTED', createdAt: '2026-11-01T02:00:00Z' }),
    ]);
    await waitFor(() => expect(bell()).toHaveAccessibleName('알림 (읽지 않은 알림 2개)'));

    await user.click(await screen.findByRole('link', { name: ASSIGNED }));

    expect(await screen.findByRole('heading', { level: 1, name: task().title })).toBeInTheDocument();
    expect(router.state.location.pathname).toBe(`/tasks/${TASK_ID}`);
    expect(api.callsTo('POST', '/notifications/:notificationId/read')).toHaveLength(1);
    await waitFor(() => expect(bell()).toHaveAccessibleName('알림 (읽지 않은 알림 1개)'));
  });

  it('opens a read notification without marking it again', async () => {
    const { api, user } = await openNotifications([notification({ read: true, readAt: '2026-11-01T04:00:00Z' })]);

    await user.click(await screen.findByRole('link', { name: ASSIGNED }));

    await screen.findByRole('heading', { level: 1, name: task().title });
    expect(api.callsTo('POST', '/notifications/:notificationId/read')).toHaveLength(0);
  });

  it('marks one as read without leaving the page', async () => {
    const { api, user } = await openNotifications([notification()]);

    await user.click(await screen.findByRole('button', { name: `읽음으로 표시: ${ASSIGNED}` }));

    expect(await screen.findByText('알림을 읽음으로 표시했습니다.')).toBeInTheDocument();
    await waitFor(() => expect(items()[0]).toHaveTextContent('읽음'));
    expect(within(items()[0] as HTMLElement).queryByRole('button')).not.toBeInTheDocument();
    expect(api.callsTo('POST', '/notifications/:notificationId/read')).toHaveLength(1);
    await waitFor(() => expect(bell()).toHaveAccessibleName('알림'));
  });

  it('marks all as read at once', async () => {
    const { api, user } = await openNotifications([notification(), notification({ type: 'TASK_DUE_SOON', actor: null })]);
    await waitFor(() => expect(bell()).toHaveAccessibleName('알림 (읽지 않은 알림 2개)'));

    await user.click(screen.getByRole('button', { name: '모두 읽음으로 표시' }));

    expect(await screen.findByText('모든 알림을 읽음으로 표시했습니다.')).toBeInTheDocument();
    expect(api.callsTo('POST', '/notifications/read-all')).toHaveLength(1);
    await waitFor(() => expect(screen.queryByText('읽지 않음')).not.toBeInTheDocument());
    await waitFor(() => expect(bell()).toHaveAccessibleName('알림'));
    expect(screen.getByRole('button', { name: '모두 읽음으로 표시' })).toBeDisabled();
  });

  it('shows unread ones only through the URL, and says when none is left', async () => {
    const { api, router, user } = await openNotifications([
      notification(),
      notification({ type: 'TASK_DUE_SOON', actor: null, read: true, readAt: '2026-11-01T04:00:00Z' }),
    ]);
    await screen.findByRole('list', { name: '알림 목록(최신순)' });

    await user.click(screen.getByRole('checkbox', { name: '읽지 않은 알림만 보기' }));

    await waitFor(() => expect(items()).toHaveLength(1));
    expect(router.state.location.search).toBe('?unreadOnly=true');
    expect(api.callsTo('GET', '/notifications').at(-1)?.query.get('unreadOnly')).toBe('true');

    await user.click(screen.getByRole('button', { name: '모두 읽음으로 표시' }));
    expect(await screen.findByText('읽지 않은 알림이 없습니다.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '모든 알림 보기' }));
    await waitFor(() => expect(items()).toHaveLength(2));
    expect(router.state.location.search).toBe('');
  });

  it('says "새 알림이 없습니다" when there is none', async () => {
    await openNotifications([]);

    expect(await screen.findByText('새 알림이 없습니다')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '모두 읽음으로 표시' })).toBeDisabled();
  });

  it('shows a failed load with a retry', async () => {
    const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
    const notes = installNotifications(api, [notification()]);
    api.on('GET', '/notifications', problem(500, 'INTERNAL_ERROR', { traceId: 'trace-notifications' }));
    renderRoute('/notifications');
    const user = userEvent.setup();

    expect(
      await screen.findByText('서버에서 예상하지 못한 오류가 발생했습니다. 잠시 후 다시 시도해 주세요.'),
    ).toBeInTheDocument();
    expect(screen.getByText('오류 추적 ID: trace-notifications')).toBeInTheDocument();
    installNotifications(api, notes.notifications);
    await user.click(screen.getByRole('button', { name: '다시 시도' }));

    expect(await screen.findByRole('link', { name: ASSIGNED })).toBeInTheDocument();
  });

  it('pages through notifications with the page in the URL', async () => {
    const many = Array.from({ length: 21 }, (_, index) =>
      notification({ createdAt: `2026-11-01T05:${String(59 - index).padStart(2, '0')}:00Z` }),
    );
    const { api, router, user } = await openNotifications(many);
    await screen.findByRole('list', { name: '알림 목록(최신순)' });
    expect(items()).toHaveLength(20);

    await user.click(within(screen.getByRole('navigation', { name: '알림 페이지' })).getByRole('button', { name: '2페이지' }));

    await waitFor(() => expect(items()).toHaveLength(1));
    expect(router.state.location.search).toBe('?page=2');
    expect(api.callsTo('GET', '/notifications').at(-1)?.query.get('page')).toBe('1');
  });

  it('writes a notification of a task I cannot see without a link', async () => {
    await openNotifications([notification({ task: null, project: null })]);

    const [item] = await waitFor(() => items());
    expect(item).toHaveTextContent("김철수 님이 '(볼 수 없는 업무)' 업무를 나에게 배정했습니다.");
    expect(within(item as HTMLElement).queryByRole('link')).not.toBeInTheDocument();
  });

  it('writes the sentences in English', async () => {
    await changeLanguage('en');
    await openNotifications(
      [
        notification({ type: 'COMMENT_REPLIED', actor: LEE }),
        notification({ type: 'TASK_OVERDUE', actor: null, createdAt: '2026-11-01T01:00:00Z' }),
      ],
      '/notifications',
      { ...USER, locale: 'en' },
    );

    await screen.findByRole('list', { name: 'Notifications (newest first)' });
    expect(items().map((item) => normalizeSpaces(item.textContent))).toEqual([
      "이영희 replied to your comment on '로그인 화면 설계'.Project: 모바일 앱Nov 1, 2026, 12:00 PMUnreadMark as read",
      "'로그인 화면 설계' is overdue.Project: 모바일 앱Nov 1, 2026, 10:00 AMUnreadMark as read",
    ]);
  });
});
