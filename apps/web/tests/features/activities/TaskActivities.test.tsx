import { screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import type { components } from '@/api/generated/schema';
import { changeLanguage } from '@/i18n/i18n';

import { installFakeApi, json, problem } from '../../support/fake-api';
import { activity, installCollaboration, KIM, ME } from '../../support/fake-collaboration';
import { installNoDependencies } from '../../support/fake-dependencies';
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

type TaskActivity = components['schemas']['TaskActivity'];

async function openTask(activities: TaskActivity[], path = `/tasks/${TASK_ID}`, account = USER) {
  const api = installFakeApi({ user: account, workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
  api.on('GET', '/tasks/:taskId', json(task()));
  installNoDependencies(api);
  api.on('GET', '/projects/:projectId', json(project()));
  api.on('GET', '/projects/:projectId/members', json({ items: [meAsProjectMember()] }));
  api.on('GET', '/projects/:projectId/workflow-statuses', json({ items: workflowStatuses() }));
  api.on('GET', '/projects/:projectId/custom-fields', json({ items: [] }));
  api.on('GET', '/projects/:projectId/workflow-transitions', json(transitionConfig()));
  const server = installCollaboration(api, { activities });
  const view = renderRoute(path);
  await screen.findByRole('heading', { level: 1, name: task().title });
  return { api, server, ...view, user: userEvent.setup() };
}

const STATUS_TODO = { id: 's1', category: 'NOT_STARTED', nameKo: '할 일', nameEn: 'To Do' };
const STATUS_DOING = { id: 's2', category: 'IN_PROGRESS', nameKo: '진행 중', nameEn: 'In Progress' };

/** Newest first, as the server sends them: one entry of each cause (D-044, contract `TaskActivityCause`). */
function history(): TaskActivity[] {
  return [
    activity({
      type: 'UPDATED',
      field: 'ASSIGNEE',
      cause: 'MEMBER_REMOVED',
      oldValue: { id: KIM.id, displayName: '김철수' },
      newValue: null,
      actor: ME,
      createdAt: '2026-11-01T06:00:00Z',
    }),
    activity({
      type: 'UPDATED',
      field: 'ASSIGNEE',
      cause: 'ROLE_CHANGED',
      oldValue: { id: KIM.id, displayName: '김철수' },
      newValue: null,
      actor: ME,
      createdAt: '2026-11-01T05:00:00Z',
    }),
    activity({
      type: 'UPDATED',
      field: 'STATUS',
      cause: 'STATUS_ARCHIVED',
      oldValue: STATUS_DOING,
      newValue: STATUS_TODO,
      actor: KIM,
      createdAt: '2026-11-01T04:00:00Z',
    }),
    activity({ type: 'RESTORED', cause: 'PARENT_RESTORED', actor: KIM, createdAt: '2026-11-01T03:30:00Z' }),
    activity({ type: 'ARCHIVED', cause: 'PARENT_ARCHIVED', actor: KIM, createdAt: '2026-11-01T03:00:00Z' }),
    activity({ type: 'UPDATED', field: 'DESCRIPTION', actor: ME, createdAt: '2026-11-01T02:00:00Z' }),
    activity({
      type: 'UPDATED',
      field: 'STATUS',
      oldValue: STATUS_TODO,
      newValue: STATUS_DOING,
      actor: ME,
      createdAt: '2026-11-01T01:00:00Z',
    }),
    activity({ type: 'CREATED', actor: null, createdAt: '2026-11-01T00:00:00Z' }),
  ];
}

function entries(): string[] {
  const list = screen.getByRole('list', { name: /^활동 이력|^Activity history/ });
  return within(list)
    .getAllByRole('listitem')
    .map((item) => normalizeSpaces(item.textContent));
}

describe('activity history tab (FR-282, SCR-14)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('loads the history only once its tab is opened, and keeps the tab in the URL', async () => {
    const { api, router, user } = await openTask(history());
    await screen.findByRole('tabpanel', { name: '댓글' });
    expect(api.callsTo('GET', '/tasks/:taskId/activities')).toHaveLength(0);

    await user.click(screen.getByRole('tab', { name: '활동 이력' }));

    expect(await screen.findByRole('tabpanel', { name: '활동 이력' })).toBeInTheDocument();
    expect(router.state.location.search).toBe('?tab=activity');
    await waitFor(() => expect(api.callsTo('GET', '/tasks/:taskId/activities')).toHaveLength(1));
  });

  it('lists who changed what, newest first, with the old and new value and the cause of automatic changes', async () => {
    await openTask(history(), `/tasks/${TASK_ID}?tab=activity`);
    await screen.findByRole('list', { name: '활동 이력(최신순)' });

    expect(entries()).toEqual([
      '홍길동2026. 11. 1. 오후 3:00담당자 변경: 김철수 → 미배정원인: 구성원 제거에 따른 자동 변경',
      '홍길동2026. 11. 1. 오후 2:00담당자 변경: 김철수 → 미배정원인: 역할이 열람자로 바뀌어 자동으로 해제',
      '김철수2026. 11. 1. 오후 1:00상태 변경: 진행 중 → 할 일원인: 상태 보관에 따른 자동 이동',
      '김철수2026. 11. 1. 오후 12:30업무를 복원했습니다.원인: 상위 업무를 복원해 함께 복원됨',
      '김철수2026. 11. 1. 오후 12:00업무를 보관했습니다.원인: 상위 업무를 보관해 함께 보관됨',
      '홍길동2026. 11. 1. 오전 11:00설명을 바꿨습니다.',
      '홍길동2026. 11. 1. 오전 10:00상태 변경: 할 일 → 진행 중',
      '시스템2026. 11. 1. 오전 9:00업무를 만들었습니다.',
    ]);
  });

  it('names statuses in English with nameEn', async () => {
    await changeLanguage('en');
    await openTask(history().slice(6, 7), `/tasks/${TASK_ID}?tab=activity`, { ...USER, locale: 'en' });

    await screen.findByRole('list', { name: 'Activity history (newest first)' });
    expect(entries()).toEqual(['홍길동Nov 1, 2026, 10:00 AMChanged status: To Do → In Progress']);
  });

  it('names the summary roll-up cause (SUBTASK_ROLLUP — D-129)', async () => {
    const rollup = activity({
      type: 'UPDATED',
      field: 'DUE_DATE',
      cause: 'SUBTASK_ROLLUP',
      oldValue: '2026-11-10',
      newValue: '2026-11-20',
      actor: KIM,
      createdAt: '2026-11-01T07:00:00Z',
    });
    await openTask([rollup], `/tasks/${TASK_ID}?tab=activity`);
    await screen.findByRole('list', { name: '활동 이력(최신순)' });
    expect(entries()).toHaveLength(1);
    expect(entries()[0]).toContain('마감일');
    expect(entries()[0]).toMatch(/원인: 하위 업무 일정에 맞춰 자동으로 바뀜$/);
  });

  it('names the summary roll-up cause in English', async () => {
    await changeLanguage('en');
    const rollup = activity({
      type: 'UPDATED',
      field: 'START_DATE',
      cause: 'SUBTASK_ROLLUP',
      oldValue: null,
      newValue: '2026-11-03',
      actor: KIM,
      createdAt: '2026-11-01T07:00:00Z',
    });
    await openTask([rollup], `/tasks/${TASK_ID}?tab=activity`, { ...USER, locale: 'en' });
    await screen.findByRole('list', { name: 'Activity history (newest first)' });
    expect(entries()).toHaveLength(1);
    expect(entries()[0]).toMatch(/Cause: Recalculated automatically from its subtasks’ dates$/);
  });

  it('shows a failed load with a retry, then says when there is no history', async () => {
    const { api, user } = await openTask([]);
    api.on('GET', '/tasks/:taskId/activities', problem(500, 'INTERNAL_ERROR', { traceId: 'trace-history' }));
    await user.click(await screen.findByRole('tab', { name: '활동 이력' }));

    const panel = await screen.findByRole('tabpanel', { name: '활동 이력' });
    expect(
      await within(panel).findByText('서버에서 예상하지 못한 오류가 발생했습니다. 잠시 후 다시 시도해 주세요.'),
    ).toBeInTheDocument();
    expect(panel).toHaveTextContent('오류 추적 ID: trace-history');
    api.on('GET', '/tasks/:taskId/activities', json({ items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 }));
    await user.click(within(panel).getByRole('button', { name: '다시 시도' }));

    expect(await within(panel).findByText('활동 이력이 없습니다.')).toBeInTheDocument();
  });

  it('pages through the history with the page in the URL (activityPage)', async () => {
    const many = Array.from({ length: 21 }, (_, index) =>
      activity({
        type: 'UPDATED',
        field: 'TITLE',
        oldValue: `제목 ${index}`,
        newValue: `제목 ${index + 1}`,
        createdAt: `2026-11-01T05:${String(59 - index).padStart(2, '0')}:00Z`,
      }),
    );
    const { router, user } = await openTask(many, `/tasks/${TASK_ID}?tab=activity`);

    await screen.findByText("제목 변경: '제목 0' → '제목 1'");
    expect(screen.queryByText("제목 변경: '제목 20' → '제목 21'")).not.toBeInTheDocument();
    await user.click(
      within(screen.getByRole('navigation', { name: '활동 이력 페이지' })).getByRole('button', { name: '2 페이지' }),
    );

    expect(await screen.findByText("제목 변경: '제목 20' → '제목 21'")).toBeInTheDocument();
    expect(router.state.location.search).toBe('?tab=activity&activityPage=2');
  });

  it('reloads the history after a change to the task (a task write adds an entry)', async () => {
    const { api, server, user } = await openTask(history().slice(7), `/tasks/${TASK_ID}?tab=activity`);
    await screen.findByText('업무를 만들었습니다.');
    api.on('PATCH', '/tasks/:taskId', (call) => {
      server.activities.unshift(
        activity({ type: 'UPDATED', field: 'TITLE', oldValue: task().title, newValue: '새 제목', actor: ME }),
      );
      return json({ ...task(), ...(call.body as object), version: 4 });
    });

    const info = screen.getByRole('region', { name: '기본 정보' });
    const title = await within(info).findByRole('textbox', { name: '제목' });
    await user.clear(title);
    await user.type(title, '새 제목');
    await user.click(within(info).getByRole('button', { name: '저장' }));

    expect(await screen.findByText(`제목 변경: '${task().title}' → '새 제목'`)).toBeInTheDocument();
  });
});
