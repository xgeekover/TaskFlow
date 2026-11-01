import { type QueryClient, queryOptions, useMutation, useQueryClient } from '@tanstack/react-query';

import { api, unwrap } from '@/api/client';
import type { components } from '@/api/generated/schema';
import { projectKeys } from '@/features/projects/keys';
import { taskKeys } from '@/features/tasks/keys';

export type Milestone = components['schemas']['Milestone'];
export type MilestoneStatus = components['schemas']['MilestoneStatus'];
export type MilestoneRef = components['schemas']['MilestoneRef'];
export type CreateMilestoneRequest = components['schemas']['CreateMilestoneRequest'];
export type UpdateMilestoneRequest = components['schemas']['UpdateMilestoneRequest'];

/** Contract `MilestoneStatus` (D-023). */
export const MILESTONE_STATUSES = ['OPEN', 'COMPLETED'] as const satisfies readonly MilestoneStatus[];

/**
 * A project's milestones (contract `listMilestones`): the active ones by default, or only the archived ones; by due
 * date, then id; each with the counts of its linked tasks that are not archived (`taskCounts`, progress included).
 */
export function milestonesQuery(projectId: string, { archived = false }: { archived?: boolean } = {}) {
  return queryOptions({
    queryKey: [...projectKeys.milestones(projectId), { archived }] as const,
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/projects/{projectId}/milestones', {
          params: { path: { projectId }, query: archived ? { archived } : {} },
          signal,
        }),
      ).items,
  });
}

/**
 * After a milestone changed: every list of the project's milestones, and every task projection — tasks show their
 * milestone's name (`TaskSummary.milestone`), the timeline its active milestones, and a link moves tasks between
 * milestones (D-064: links change no task `version`, so the views learn of it only by being reloaded).
 */
export function refreshMilestones(queryClient: QueryClient, projectId: string) {
  return Promise.all([
    queryClient.invalidateQueries({ queryKey: projectKeys.milestones(projectId) }),
    queryClient.invalidateQueries({ queryKey: taskKeys.all }),
  ]);
}

export function useCreateMilestone(projectId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (body: CreateMilestoneRequest) =>
      unwrap(await api.POST('/projects/{projectId}/milestones', { params: { path: { projectId } }, body })),
    onSettled: () => refreshMilestones(queryClient, projectId),
  });
}

export interface MilestoneUpdate {
  milestoneId: string;
  /** `version` + what changes: name, description, due date, or `status` (completing and reopening — FR-122). */
  body: UpdateMilestoneRequest;
}

export function useUpdateMilestone(projectId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ milestoneId, body }: MilestoneUpdate) =>
      unwrap(await api.PATCH('/milestones/{milestoneId}', { params: { path: { milestoneId } }, body })),
    onSettled: () => refreshMilestones(queryClient, projectId),
  });
}

/** Archive (`archive: true`) or restore with the milestone's `version`; links are kept either way (FR-123). */
export function useSetMilestoneArchived(projectId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ milestoneId, archive, version }: { milestoneId: string; archive: boolean; version: number }) =>
      unwrap(
        archive
          ? await api.POST('/milestones/{milestoneId}/archive', { params: { path: { milestoneId } }, body: { version } })
          : await api.POST('/milestones/{milestoneId}/restore', { params: { path: { milestoneId } }, body: { version } }),
      ),
    onSettled: () => refreshMilestones(queryClient, projectId),
  });
}

/** `linkMilestoneTasks`: all or nothing; no `version` — a link is an increment (README §5). */
export async function linkMilestoneTasks(milestoneId: string, taskIds: readonly string[]): Promise<Milestone> {
  return unwrap(
    await api.POST('/milestones/{milestoneId}/tasks', {
      params: { path: { milestoneId } },
      body: { taskIds: [...taskIds] },
    }),
  );
}

/** `unlinkMilestoneTask`: 404 when the task is not linked to that milestone (any more). */
export async function unlinkMilestoneTask(milestoneId: string, taskId: string): Promise<void> {
  await api.DELETE('/milestones/{milestoneId}/tasks/{taskId}', { params: { path: { milestoneId, taskId } } });
}

export function useUnlinkMilestoneTask(projectId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({ milestoneId, taskId }: { milestoneId: string; taskId: string }) =>
      unlinkMilestoneTask(milestoneId, taskId),
    onSettled: () => refreshMilestones(queryClient, projectId),
  });
}
