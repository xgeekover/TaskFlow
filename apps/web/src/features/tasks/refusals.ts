import type { QueryClient } from '@tanstack/react-query';

import { isApiError } from '@/api/errors';
import { projectKeys } from '@/features/projects/keys';

import { taskKeys } from './keys';

/**
 * After a refused write on a task (a comment, an attachment …): what the refusal says may have changed meanwhile is
 * read again, so the screen stops offering what the server refuses — the task was archived (409 `TASK_ARCHIVED` → the
 * archived banner and read-only state), my role changed or the project was archived (403 `ACCESS_DENIED` / 409
 * `PROJECT_ARCHIVED` → the project's `myRole`/`archived`). Fire and forget: the refusal itself is shown by the caller.
 */
export function refreshAfterRefusal(queryClient: QueryClient, task: { id: string; projectId: string }, error: unknown) {
  if (isApiError(error, 'TASK_ARCHIVED')) {
    void queryClient.invalidateQueries({ queryKey: taskKeys.detail(task.id), exact: true });
  }
  if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'PROJECT_ARCHIVED')) {
    void queryClient.invalidateQueries({ queryKey: projectKeys.detail(task.projectId) });
    void queryClient.invalidateQueries({ queryKey: projectKeys.lists() });
  }
}
