import { queryOptions, useMutation, useQueryClient } from '@tanstack/react-query';

import { api, unwrap } from '@/api/client';
import type { components } from '@/api/generated/schema';
import { refreshTaskViews, taskKeys, type TaskSummary } from '@/features/tasks/api';

export type TaskDependency = components['schemas']['TaskDependency'];
export type TaskDependencyList = components['schemas']['TaskDependencyList'];

/**
 * A task's dependencies (contract `listTaskDependencies`): the predecessors it waits for and the successors waiting
 * for it, archived counterparts included, each with `scheduleConflict`. Kept under the task's detail key (D-064).
 */
export function dependenciesQuery(taskId: string) {
  return queryOptions({
    queryKey: taskKeys.dependencies(taskId),
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/tasks/{taskId}/dependencies', { params: { path: { taskId } }, signal })),
  });
}

/**
 * `addTaskDependency`: the path task is the successor, `predecessorTaskId` its predecessor (A-37, Finish-to-Start).
 * A new or removed dependency shows in both tasks' lists and in the timeline (arrows, warnings) but changes neither
 * task's `version` (D-064) — so every task view is reloaded afterwards, this task's own dependency list included (it is
 * nested below its details, which stay as they are).
 */
export function useAddDependency(task: Pick<TaskSummary, 'id' | 'projectId'>) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (predecessorTaskId: string) =>
      unwrap(
        await api.POST('/tasks/{taskId}/dependencies', {
          params: { path: { taskId: task.id } },
          body: { predecessorTaskId },
        }),
      ),
    onSettled: () => refreshTaskViews(queryClient, task),
  });
}

/** `removeTaskDependency` through this task (it may be either end of the dependency). */
export function useRemoveDependency(task: Pick<TaskSummary, 'id' | 'projectId'>) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (dependencyId: string) => {
      await api.DELETE('/tasks/{taskId}/dependencies/{dependencyId}', {
        params: { path: { taskId: task.id, dependencyId } },
      });
    },
    onSettled: () => refreshTaskViews(queryClient, task),
  });
}
