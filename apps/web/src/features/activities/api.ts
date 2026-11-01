import { keepPreviousData, queryOptions } from '@tanstack/react-query';

import { api, unwrap } from '@/api/client';
import type { components } from '@/api/generated/schema';
import { taskKeys } from '@/features/tasks/keys';

export type TaskActivity = components['schemas']['TaskActivity'];
export type TaskActivityCause = components['schemas']['TaskActivityCause'];
export type TaskActivityField = components['schemas']['TaskActivityField'];
export type TaskActivityType = components['schemas']['TaskActivityType'];

/** Entries per page (the contract's default `size`). */
export const ACTIVITIES_PAGE_SIZE = 20;

/**
 * One page of a task's activity history, newest first (the contract default for `listTaskActivities`; archived tasks
 * included). `page` is 0-based. Kept under the task's detail key, so every task write reloads it (D-064).
 */
export function activitiesQuery(taskId: string, page: number) {
  return queryOptions({
    queryKey: taskKeys.activityPage(taskId, page),
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/tasks/{taskId}/activities', {
          params: { path: { taskId }, query: { page, size: ACTIVITIES_PAGE_SIZE } },
          signal,
        }),
      ),
    placeholderData: keepPreviousData,
  });
}
