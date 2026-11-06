import { QueryClient } from '@tanstack/react-query';
import { describe, expect, it } from 'vitest';

import { dashboardKeys, myTaskListParams } from '@/features/dashboard/api';
import { refreshComments } from '@/features/comments/api';
import { projectKeys } from '@/features/projects/keys';
import { refreshTaskViews } from '@/features/tasks/api';
import { taskKeys } from '@/features/tasks/keys';

const PROJECT_ID = '0192f5d0-0000-7000-8000-0000000000d1';
const OTHER_PROJECT_ID = '0192f5d0-0000-7000-8000-0000000000d2';
const TASK_ID = '0192f5d0-0000-7000-8000-0000000000f1';
const ME = '0192f5d0-0000-7000-8000-0000000000a1';

/** Every dashboard answer the screens keep (P7-T02). */
const DASHBOARDS = {
  overview: dashboardKeys.overview(),
  myTasks: dashboardKeys.myTasks(myTaskListParams({ statusCategories: ['NOT_STARTED', 'IN_PROGRESS'] })),
  dueSoon: dashboardKeys.myTasks(myTaskListParams({ dueSoon: true, size: 10 })),
  overdue: dashboardKeys.overdue({ assigneeIds: [], page: 0, size: 10 }),
  overdueMine: dashboardKeys.overdue({ assigneeIds: [ME], page: 0, size: 10 }),
  // Another project's dashboard: a task write elsewhere can still change what it shows (a moved assignee, the
  // overall counts) — every dashboard goes along, like every task projection (D-064).
  project: dashboardKeys.project(PROJECT_ID),
  otherProject: dashboardKeys.project(OTHER_PROJECT_ID),
  projectCards: dashboardKeys.projects(0),
};

function seeded(): QueryClient {
  const queryClient = new QueryClient();
  for (const key of Object.values(DASHBOARDS)) {
    queryClient.setQueryData(key, { seeded: true });
  }
  return queryClient;
}

function invalidated(queryClient: QueryClient, key: readonly unknown[]): boolean | undefined {
  return queryClient.getQueryState(key)?.isInvalidated;
}

describe('dashboard query keys (D-064: under the roots of the data they show)', () => {
  it('keeps every answer made of tasks under taskKeys.all, the project cards under the project lists', () => {
    const { projectCards, ...taskAnswers } = DASHBOARDS;
    for (const [name, key] of Object.entries(taskAnswers)) {
      expect(key.slice(0, taskKeys.all.length), name).toEqual([...taskKeys.all]);
    }
    expect(projectCards.slice(0, projectKeys.lists().length)).toEqual([...projectKeys.lists()]);
  });

  it('gives equal requests one key, whatever was left to the defaults, and different ones different keys', () => {
    expect(dashboardKeys.myTasks(myTaskListParams({ page: 0, sort: [] }))).toEqual(
      dashboardKeys.myTasks(myTaskListParams()),
    );
    expect(DASHBOARDS.dueSoon).not.toEqual(dashboardKeys.myTasks(myTaskListParams({ size: 10 })));
    expect(DASHBOARDS.overdueMine).not.toEqual(DASHBOARDS.overdue);
    expect(dashboardKeys.projects(1)).not.toEqual(DASHBOARDS.projectCards);
  });

  it('are all refreshed by a task write — create, edit, status, schedule, archive, links (ADR-006 "변경 후 무효화")', async () => {
    const queryClient = seeded();

    await refreshTaskViews(queryClient, { id: TASK_ID, projectId: PROJECT_ID });

    for (const [name, key] of Object.entries(DASHBOARDS)) {
      expect(invalidated(queryClient, key), name).toBe(true);
    }
  });

  it('are left alone by writes that change no task count (a comment)', async () => {
    const queryClient = seeded();

    await refreshComments(queryClient, TASK_ID);

    for (const [name, key] of Object.entries(DASHBOARDS)) {
      expect(invalidated(queryClient, key), name).toBe(false);
    }
  });
});
