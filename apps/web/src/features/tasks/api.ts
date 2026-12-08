import {
  keepPreviousData,
  type QueryClient,
  type QueryKey,
  queryOptions,
  useMutation,
  useQueryClient,
} from '@tanstack/react-query';

import { api, unwrap } from '@/api/client';
import type { components } from '@/api/generated/schema';
import { projectKeys } from '@/features/projects/keys';

import {
  type BoardParams,
  NO_VIEW_FILTERS,
  taskKeys,
  type TaskListParams,
  taskListParams,
  TASKS_PAGE_SIZE,
  type TaskTreeParams,
  type TaskViewFilters,
  type TimelineParams,
  UNFILTERED_TREE_PARAMS,
} from './keys';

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
export type MoveTaskRequest = components['schemas']['MoveTaskRequest'];
export type TaskTree = components['schemas']['TaskTree'];
export type TaskTreeNode = components['schemas']['TaskTreeNode'];
export type TaskProgress = components['schemas']['TaskProgress'];

/** Contract `Priority`, lowest to highest (D-016). */
export const PRIORITIES = ['NONE', 'LOW', 'MEDIUM', 'HIGH', 'URGENT'] as const satisfies readonly Priority[];

export {
  type BoardParams,
  NO_VIEW_FILTERS,
  taskKeys,
  type TaskListParams,
  taskListParams,
  TASKS_PAGE_SIZE,
  type TaskTreeParams,
  type TaskViewFilters,
  type TimelineParams,
};

/** A filter with no values is left out of the request (no `assigneeId=` at all), so the server applies no filter. */
function values<T>(items: readonly T[]): T[] | undefined {
  return items.length > 0 ? [...items] : undefined;
}

/**
 * The query parameters of the filters shared by `listTasks`, `getBoard`, `getTimeline` and `getTaskTree` — the same
 * names and the same meaning in all of them (D-064, D-131), so the views show the same tasks for the same filter.
 */
export function viewFilterQuery(filters: TaskViewFilters) {
  return {
    assigneeId: values(filters.assigneeIds),
    unassigned: filters.unassigned || undefined,
    priority: values(filters.priorities),
    milestoneId: filters.milestoneId ?? undefined,
    q: filters.q ?? undefined,
    rootTaskId: filters.rootTaskId ?? undefined,
    leafOnly: filters.leafOnly || undefined,
  };
}

/**
 * One page of a project's tasks (contract `listTasks`): subtasks in the same flat list, each with its parent's title.
 * Without `sort` the server's default order applies (newest first).
 */
export function projectTasksQuery(projectId: string, params: TaskListParams) {
  return queryOptions({
    queryKey: taskKeys.projectList(projectId, params),
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/projects/{projectId}/tasks', {
          params: {
            path: { projectId },
            query: {
              ...viewFilterQuery(params),
              archived: params.archived || undefined,
              statusId: values(params.statusIds),
              dueAfter: params.dueAfter ?? undefined,
              dueBefore: params.dueBefore ?? undefined,
              sort: values(params.sort),
              page: params.page,
              size: params.size,
            },
          },
          signal,
        }),
      ),
    placeholderData: keepPreviousData,
  });
}

/**
 * A project's active tasks as a tree (contract `getTaskTree`, D-131): WBS pre-order, at most 2,000 nodes (`truncated`
 * past that), and with filters the matching nodes plus their ancestors as context (`matched=false`).
 */
export function projectTaskTreeQuery(projectId: string, params: TaskTreeParams) {
  return queryOptions({
    queryKey: taskKeys.tree(projectId, params),
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/projects/{projectId}/task-tree', {
          params: {
            path: { projectId },
            query: {
              ...viewFilterQuery(params),
              statusId: values(params.statusIds),
              dueAfter: params.dueAfter ?? undefined,
              dueBefore: params.dueBefore ?? undefined,
            },
          },
          signal,
        }),
      ),
    placeholderData: keepPreviousData,
  });
}

/** What the filters' top-level node picker reads of the unfiltered tree (D-132, WBS-12). */
export interface TopLevelChoices {
  /** The top-level tasks, in WBS order: the choices. */
  roots: TaskTreeNode[];
  /** Every node of the response — a nested task an address names is shown by its code and title too (WBS-12 R5). */
  nodes: TaskTreeNode[];
  /** Past 2,000 nodes: the last top-level tasks may be missing from the choices (WBS-12 R6). */
  truncated: boolean;
}

function selectTopLevelChoices(tree: TaskTree): TopLevelChoices {
  return { roots: tree.nodes.filter((node) => node.parentTaskId === null), nodes: tree.nodes, truncated: tree.truncated };
}

/**
 * The project's top-level tasks — the choices of the filters' top-level node picker (D-132, WBS-12): the roots of the
 * unfiltered tree query, in WBS order. The same query (and cache entry) as the list's unfiltered tree; like it, only the
 * first 2,000 nodes in pre-order, so a project past that may miss its last top-level tasks (`truncated`).
 */
export function topLevelTasksQuery(projectId: string) {
  return queryOptions({
    ...projectTaskTreeQuery(projectId, UNFILTERED_TREE_PARAMS),
    select: selectTopLevelChoices,
  });
}

/**
 * `moveTask` (D-131): the task, with its subtree, under `parentTaskId` (null — the top level) right after `afterTaskId`
 * (null — first). MEMBER and above; a move to the same place answers 200 with nothing changed.
 */
export async function moveTask(taskId: string, body: MoveTaskRequest): Promise<Task> {
  return unwrap(await api.POST('/tasks/{taskId}/move', { params: { path: { taskId } }, body }));
}

/** 404 when it does not exist or its project is not accessible (D-010). Archived tasks are readable. */
export function taskQuery(taskId: string) {
  return queryOptions({
    queryKey: taskKeys.detail(taskId),
    queryFn: async ({ signal }) => unwrap(await api.GET('/tasks/{taskId}', { params: { path: { taskId } }, signal })),
  });
}

function sameKey(key: QueryKey, other: QueryKey): boolean {
  return key.length === other.length && key.every((part, index) => part === other[index]);
}

/**
 * After a task write: every task projection (D-064 — lists, boards, timelines, other tasks' details: a parent embeds
 * its subtasks, dependency lists embed their counterparts) and what counts the project's tasks (the project's
 * `taskCounts` on its screen and in project lists, the milestones' `taskCounts`). The written task's own detail is left
 * alone when the response has just been put there; pass `keepDetail: false` when it was not.
 *
 * Every write that changes what a task looks like in a view calls this — status, schedule, milestone link and
 * dependency changes included (P5-T04) — so the list, the board and the timeline never show different tasks. The list's
 * task trees (`taskKeys.tree` — WBS-09) are under the same root, so a tree move (WBS-10) refreshes them with the rest.
 */
export function refreshTaskViews(
  queryClient: QueryClient,
  task: Pick<TaskSummary, 'id' | 'projectId'>,
  { keepDetail = true }: { keepDetail?: boolean } = {},
) {
  const ownDetail = taskKeys.detail(task.id);
  return Promise.all([
    queryClient.invalidateQueries({
      queryKey: taskKeys.all,
      predicate: (query) => !keepDetail || !sameKey(query.queryKey, ownDetail),
    }),
    queryClient.invalidateQueries({ queryKey: projectKeys.detail(task.projectId), exact: true }),
    queryClient.invalidateQueries({ queryKey: projectKeys.milestones(task.projectId) }),
    queryClient.invalidateQueries({ queryKey: projectKeys.lists() }),
  ]);
}

export function useCreateTask(projectId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (body: CreateTaskRequest) =>
      unwrap(await api.POST('/projects/{projectId}/tasks', { params: { path: { projectId } }, body })),
    onSuccess: (task) => {
      queryClient.setQueryData(taskKeys.detail(task.id), task);
      return refreshTaskViews(queryClient, task);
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
      return refreshTaskViews(queryClient, task);
    },
  });
}

/**
 * Replaces the whole participant list (idempotent `PUT`, D-020). No view lists participants, so only the task and its
 * activity history (a `PARTICIPANTS` entry — FR-281) change.
 */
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
      // Not awaited: saving the participants is done whether or not the history has reloaded yet.
      void queryClient.invalidateQueries({ queryKey: taskKeys.activities(task.id) });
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
      queryClient.setQueryData(taskKeys.detail(task.id), task);
      // Everything else under `tasks` (lists, boards, subtask and parent details); this task's own data is the response.
      return refreshTaskViews(queryClient, task);
    },
  });
}
