import { keepPreviousData, queryOptions } from '@tanstack/react-query';

import { api, unwrap } from '@/api/client';
import type { components } from '@/api/generated/schema';
import { type BoardParams, taskKeys, viewFilterQuery } from '@/features/tasks/api';

export type ChangeTaskStatusRequest = components['schemas']['ChangeTaskStatusRequest'];

/**
 * The project's board (contract `getBoard`): a column per active status in board order, the cards of each in the FR-065
 * order (or `sort`), at most 2,000 cards with `truncated` beyond, the actual count per column, and the transition rules.
 * Keyed under `taskKeys.all` with the list and the timeline (D-064).
 */
export function boardQuery(projectId: string, params: BoardParams) {
  return queryOptions({
    queryKey: taskKeys.board(projectId, params),
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/projects/{projectId}/board', {
          params: {
            path: { projectId },
            query: { ...viewFilterQuery(params), sort: params.sort.length > 0 ? [...params.sort] : undefined },
          },
          signal,
        }),
      ),
    // A changed filter keeps the previous board on screen until the new one arrives.
    placeholderData: keepPreviousData,
  });
}

/** `PATCH /tasks/{taskId}/status` with the card's `version` (contract `changeTaskStatus` — the same rules as `updateTask`). */
export async function changeTaskStatus(taskId: string, body: ChangeTaskStatusRequest) {
  return unwrap(await api.PATCH('/tasks/{taskId}/status', { params: { path: { taskId } }, body }));
}
