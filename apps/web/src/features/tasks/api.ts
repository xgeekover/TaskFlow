import { keepPreviousData, type QueryClient, queryOptions, useMutation, useQueryClient } from '@tanstack/react-query';

import { api, unwrap } from '@/api/client';
import type { components } from '@/api/generated/schema';
import { projectKeys } from '@/features/projects/keys';

import { taskKeys, type TaskListParams } from './keys';

export type Task = components['schemas']['Task'];
export type TaskSummary = components['schemas']['TaskSummary'];
export type TaskListItem = components['schemas']['TaskListItem'];
export type TaskRef = components['schemas']['TaskRef'];
export type Priority = components['schemas']['Priority'];
export type StatusRef = components['schemas']['StatusRef'];
export type StatusCategory = components['schemas']['StatusCategory'];
export type UserSummary = components['schemas']['UserSummary'];
export type CreateTaskRequest = components['schemas']['CreateTaskRequest'];
export type UpdateTaskRequest = components['schemas']['UpdateTaskRequest'];

/** Contract `Priority`, lowest to highest (D-016). */
export const PRIORITIES = ['NONE', 'LOW', 'MEDIUM', 'HIGH', 'URGENT'] as const satisfies readonly Priority[];

export const TASKS_PAGE_SIZE = 20;

export { taskKeys, type TaskListParams };

/**
 * One page of a project's tasks, newest first (contract `listTasks` default sort). Phase 3 uses only `archived`,
 * `page` and `size`; filters and sorting come with the list view in Phase 5. Subtasks appear in the same flat list.
 */
export function projectTasksQuery(projectId: string, { archived, page }: TaskListParams) {
  return queryOptions({
    queryKey: taskKeys.projectList(projectId, { archived, page }),
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/projects/{projectId}/tasks', {
          params: { path: { projectId }, query: { archived: archived || undefined, page, size: TASKS_PAGE_SIZE } },
          signal,
        }),
      ),
    placeholderData: keepPreviousData,
  });
}

/** 404 when it does not exist or its project is not accessible (D-010). Archived tasks are readable. */
export function taskQuery(taskId: string) {
  return queryOptions({
    queryKey: taskKeys.detail(taskId),
    queryFn: async ({ signal }) => unwrap(await api.GET('/tasks/{taskId}', { params: { path: { taskId } }, signal })),
  });
}

/**
 * What a task write changes besides the task itself: its project's task lists, the project's task counts (detail and
 * lists) and, for a subtask, the parent's detail, which embeds the subtask summary.
 */
function refreshAround(queryClient: QueryClient, task: Pick<TaskSummary, 'projectId' | 'parentTaskId'>) {
  return Promise.all([
    queryClient.invalidateQueries({ queryKey: taskKeys.projectLists(task.projectId) }),
    queryClient.invalidateQueries({ queryKey: projectKeys.detail(task.projectId), exact: true }),
    queryClient.invalidateQueries({ queryKey: projectKeys.lists() }),
    task.parentTaskId ? queryClient.invalidateQueries({ queryKey: taskKeys.detail(task.parentTaskId) }) : undefined,
  ]);
}

export function useCreateTask(projectId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (body: CreateTaskRequest) =>
      unwrap(await api.POST('/projects/{projectId}/tasks', { params: { path: { projectId } }, body })),
    onSuccess: (task) => {
      queryClient.setQueryData(taskKeys.detail(task.id), task);
      return refreshAround(queryClient, task);
    },
  });
}

/** `PATCH /tasks/{taskId}` with `version` — only the fields in the body change (D-009). */
export function useUpdateTask(taskId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (body: UpdateTaskRequest) =>
      unwrap(await api.PATCH('/tasks/{taskId}', { params: { path: { taskId } }, body })),
    onSuccess: (task) => {
      queryClient.setQueryData(taskKeys.detail(task.id), task);
      return refreshAround(queryClient, task);
    },
  });
}

/** Replaces the whole participant list (idempotent `PUT`, D-020). */
export function useReplaceTaskParticipants(taskId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ participantIds, version }: { participantIds: string[]; version: number }) =>
      unwrap(
        await api.PUT('/tasks/{taskId}/participants', {
          params: { path: { taskId } },
          body: { participantIds, version },
        }),
      ),
    onSuccess: (task) => {
      queryClient.setQueryData(taskKeys.detail(task.id), task);
    },
  });
}

/**
 * Archive (`archive: true`) or restore a task with its `version`. Subtasks follow their parent (D-018), so every task
 * query is refreshed, not only this one.
 */
export function useSetTaskArchived(taskId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ archive, version }: { archive: boolean; version: number }) =>
      unwrap(
        archive
          ? await api.POST('/tasks/{taskId}/archive', { params: { path: { taskId } }, body: { version } })
          : await api.POST('/tasks/{taskId}/restore', { params: { path: { taskId } }, body: { version } }),
      ),
    onSuccess: (task) => {
      const ownKey = taskKeys.detail(task.id);
      queryClient.setQueryData(ownKey, task);
      return Promise.all([
        // Everything else under `tasks` (lists, subtask and parent details); this task's own data is the response.
        queryClient.invalidateQueries({
          queryKey: taskKeys.all,
          predicate: (query) => !ownKey.every((part, index) => query.queryKey[index] === part),
        }),
        queryClient.invalidateQueries({ queryKey: projectKeys.detail(task.projectId), exact: true }),
        queryClient.invalidateQueries({ queryKey: projectKeys.lists() }),
      ]);
    },
  });
}
