import { keepPreviousData, queryOptions, useMutation, useQueryClient } from '@tanstack/react-query';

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
    // Another filter keeps the last chart on screen until its own answer arrives (the board does the same).
    placeholderData: keepPreviousData,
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
  /**
   * Runs as soon as the server has answered and the cached timeline shows the outcome — the saved dates, or the bar
   * back where it was — before the views are reloaded. A drag drops its preview here, so a refused bar goes back at
   * once instead of after the reload.
   */
  onAnswered?: () => void;
}

/** Schedule changes of one project in flight: the chart waits for them, and the last to finish refreshes the views. */
export function scheduleMutationKey(projectId: string) {
  return [...taskKeys.all, 'scheduleChange', projectId] as const;
}

/** Puts one task's dates (and version) into a cached timeline. */
function withTask(timeline: Timeline, taskId: string, patch: Partial<TaskSummary>): Timeline {
  return { ...timeline, tasks: timeline.tasks.map((task) => (task.id === taskId ? { ...task, ...patch } : task)) };
}

/**
 * `changeTaskSchedule` with the task's `version` (ADR-009 §3.5). Changes of different bars may overlap: each undoes
 * only its own bar when refused, and the views are reloaded once the last one has finished (as the board's moves —
 * a reload while another bar is still on its way would put that bar back until its answer arrives). After a refusal
 * that reload is how the latest timeline comes back (409: someone changed the task); after a save it brings the new
 * warnings and order, and every other task view follows (D-064). A changed role or project reloads the project.
 */
export function useChangeSchedule(projectId: string, params: TimelineParams) {
  const queryClient = useQueryClient();
  const { queryKey } = timelineQuery(projectId, params);
  const mutationKey = scheduleMutationKey(projectId);

  return useMutation({
    mutationKey,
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
      // A reload in flight must not put the bar back before the server has answered.
      await queryClient.cancelQueries({ queryKey });
      const current = queryClient.getQueryData(queryKey);
      const before = current?.tasks.find((item) => item.id === task.id) ?? null;
      if (current && before) {
        queryClient.setQueryData(queryKey, withTask(current, task.id, { startDate, dueDate }));
      }
      return { before };
    },
    onError: (error, { task, onAnswered }, context) => {
      const before = context?.before;
      const current = queryClient.getQueryData(queryKey);
      if (before && current) {
        // Only this task goes back: other bars may have moved meanwhile.
        queryClient.setQueryData(
          queryKey,
          withTask(current, task.id, { startDate: before.startDate, dueDate: before.dueDate, version: before.version }),
        );
      }
      onAnswered?.();
      if (
        isApiError(error, 'ACCESS_DENIED') ||
        isApiError(error, 'PROJECT_ARCHIVED') ||
        (isApiError(error) && error.status === 404)
      ) {
        // My role or the project changed since the chart loaded: show what is true now (read-only, or gone).
        void refreshProject(queryClient, projectId);
      }
    },
    onSuccess: (saved, { onAnswered }) => {
      queryClient.setQueryData(queryKey, (current) =>
        current
          ? withTask(current, saved.id, { startDate: saved.startDate, dueDate: saved.dueDate, version: saved.version })
          : current,
      );
      queryClient.setQueryData(taskKeys.detail(saved.id), saved);
      onAnswered?.();
    },
    onSettled: async (saved, _error, { task }) => {
      // A change that finished at the same moment first leaves the "in flight" count (it completes in this task), so
      // exactly one of them — the last — reloads.
      await new Promise((resolve) => setTimeout(resolve, 0));
      if (queryClient.isMutating({ mutationKey }) <= 1) {
        await refreshTaskViews(queryClient, saved ?? task, { keepDetail: saved !== undefined });
      }
    },
  });
}
