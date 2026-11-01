import { queryOptions, useMutation, useQueryClient } from '@tanstack/react-query';

import { api, unwrap } from '@/api/client';
import { isApiError } from '@/api/errors';
import type { components } from '@/api/generated/schema';
import { refreshProject } from '@/features/projects/api';
import {
  refreshTaskViews,
  taskKeys,
  type TaskSummary,
  type TimelineParams,
  viewFilterQuery,
} from '@/features/tasks/api';

export type Timeline = components['schemas']['Timeline'];
export type TimelineWarning = components['schemas']['TimelineWarning'];
export type DependencyEdge = components['schemas']['DependencyEdge'];
export type TimelineMilestone = components['schemas']['Milestone'];

/**
 * The gantt data of a project (contract `getTimeline`): every task that is not archived — those without dates too, for
 * the "no schedule" list — the dependencies between them, the active milestones, the schedule warnings and the
 * server's "today" in my time zone. A task projection, so it lives under `taskKeys.all` (D-064).
 */
export function timelineQuery(projectId: string, params: TimelineParams) {
  return queryOptions({
    queryKey: taskKeys.timeline(projectId, params),
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/projects/{projectId}/timeline', {
          params: { path: { projectId }, query: viewFilterQuery(params) },
          signal,
        }),
      ),
  });
}

export interface ScheduleChange {
  /** The task as it was when the change started: its `version` is sent, so a newer one is a conflict (D-009). */
  task: Pick<TaskSummary, 'id' | 'projectId' | 'version'>;
  /** Both dates are always sent; `null` clears one (contract `ChangeTaskScheduleRequest`). */
  startDate: string | null;
  dueDate: string | null;
  /**
   * A drag moves the bar at once and puts it back when the server refuses (FR-103, FR-348). The dialog keeps its form
   * open until the answer instead, so it changes nothing before then.
   */
  optimistic: boolean;
}

/** Every schedule change of one project's gantt, so the chart can tell whether one is still on its way. */
export function scheduleMutationKey(projectId: string) {
  return ['timeline', 'changeSchedule', projectId] as const;
}

/** Puts one task's dates (and version) into a cached timeline. */
function withTask(timeline: Timeline, taskId: string, patch: Partial<TaskSummary>): Timeline {
  return { ...timeline, tasks: timeline.tasks.map((task) => (task.id === taskId ? { ...task, ...patch } : task)) };
}

/**
 * `changeTaskSchedule` with the task's `version` (ADR-009 §3.5). On a refusal the bar returns to where it was; when the
 * task or the project changed meanwhile (409) the timeline is loaded again, and a changed role reloads the project.
 * A saved schedule refreshes every task view (D-064): the warnings and the order of the timeline depend on the dates.
 */
export function useChangeSchedule(projectId: string, params: TimelineParams) {
  const queryClient = useQueryClient();
  const { queryKey } = timelineQuery(projectId, params);

  return useMutation({
    mutationKey: scheduleMutationKey(projectId),
    mutationFn: async ({ task, startDate, dueDate }: ScheduleChange) =>
      unwrap(
        await api.PATCH('/tasks/{taskId}/schedule', {
          params: { path: { taskId: task.id } },
          body: { version: task.version, startDate, dueDate },
        }),
      ),
    onMutate: async ({ task, startDate, dueDate, optimistic }) => {
      if (!optimistic) {
        return { before: null };
      }
      await queryClient.cancelQueries({ queryKey });
      const current = queryClient.getQueryData(queryKey);
      const before = current?.tasks.find((item) => item.id === task.id) ?? null;
      if (current && before) {
        queryClient.setQueryData(queryKey, withTask(current, task.id, { startDate, dueDate }));
      }
      return { before };
    },
    onError: (error, { task }, context) => {
      const before = context?.before;
      const current = queryClient.getQueryData(queryKey);
      if (before && current) {
        // Only this task goes back: other bars may have moved meanwhile.
        queryClient.setQueryData(
          queryKey,
          withTask(current, task.id, { startDate: before.startDate, dueDate: before.dueDate, version: before.version }),
        );
      }
      if (isApiError(error) && (error.status === 409 || error.status === 404)) {
        // VERSION_CONFLICT, TASK_ARCHIVED, PROJECT_ARCHIVED, or the task is gone: what is on screen is out of date.
        void queryClient.invalidateQueries({ queryKey: taskKeys.projectTimelines(projectId) });
        void queryClient.invalidateQueries({ queryKey: taskKeys.detail(task.id) });
      }
      if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'PROJECT_ARCHIVED')) {
        void refreshProject(queryClient, projectId);
      }
    },
    onSuccess: (saved) => {
      const current = queryClient.getQueryData(queryKey);
      if (current) {
        queryClient.setQueryData(
          queryKey,
          withTask(current, saved.id, { startDate: saved.startDate, dueDate: saved.dueDate, version: saved.version }),
        );
      }
      queryClient.setQueryData(taskKeys.detail(saved.id), saved);
      return refreshTaskViews(queryClient, saved);
    },
  });
}
