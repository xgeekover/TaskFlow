import { type QueryClient, queryOptions, useMutation, useQueryClient } from '@tanstack/react-query';

import { api, unwrap } from '@/api/client';
import type { components } from '@/api/generated/schema';
import { projectKeys } from '@/features/projects/keys';
import { taskKeys } from '@/features/tasks/keys';

export type WorkflowStatus = components['schemas']['WorkflowStatus'];
export type StatusCategory = components['schemas']['StatusCategory'];
export type WorkflowTransition = components['schemas']['WorkflowTransition'];
export type WorkflowTransitionConfig = components['schemas']['WorkflowTransitionConfig'];
export type CreateWorkflowStatusRequest = components['schemas']['CreateWorkflowStatusRequest'];
export type UpdateWorkflowStatusRequest = components['schemas']['UpdateWorkflowStatusRequest'];
export type ReplaceWorkflowTransitionsRequest = components['schemas']['ReplaceWorkflowTransitionsRequest'];

/** Contract `StatusCategory`, in its documented order (D-015). */
export const STATUS_CATEGORIES = [
  'NOT_STARTED',
  'IN_PROGRESS',
  'DONE',
  'CANCELLED',
] as const satisfies readonly StatusCategory[];

/** Only these categories can hold the project's default status (D-015, FR-146). */
export function canBeDefault(category: StatusCategory): boolean {
  return category === 'NOT_STARTED' || category === 'IN_PROGRESS';
}

/**
 * The project's transition rules (contract `getWorkflowTransitions`). Its `version` is the project settings' version
 * (D-041 C-01), sent back with the replacement.
 */
export function workflowTransitionsQuery(projectId: string) {
  return queryOptions({
    queryKey: projectKeys.transitions(projectId),
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/projects/{projectId}/workflow-transitions', { params: { path: { projectId } }, signal })),
  });
}

/**
 * After a status change: the statuses, the transition rules (archiving a status deletes its rules), every task (tasks
 * embed their status, and archiving moves the tasks of the status — D-015) and the project's counts.
 */
export function refreshWorkflow(queryClient: QueryClient, projectId: string) {
  return Promise.all([
    queryClient.invalidateQueries({ queryKey: projectKeys.statuses(projectId) }),
    queryClient.invalidateQueries({ queryKey: projectKeys.transitions(projectId) }),
    queryClient.invalidateQueries({ queryKey: taskKeys.all }),
    queryClient.invalidateQueries({ queryKey: projectKeys.detail(projectId), exact: true }),
    queryClient.invalidateQueries({ queryKey: projectKeys.lists() }),
  ]);
}

export function useCreateWorkflowStatus(projectId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (body: CreateWorkflowStatusRequest) =>
      unwrap(await api.POST('/projects/{projectId}/workflow-statuses', { params: { path: { projectId } }, body })),
    onSuccess: () => refreshWorkflow(queryClient, projectId),
  });
}

export interface StatusUpdate {
  statusId: string;
  /** `version` + what changes: names, colour, `position` (0-based among active statuses) or `isDefault: true`. */
  body: UpdateWorkflowStatusRequest;
}

/** `PATCH /workflow-statuses/{statusId}` with the status `version` (D-009). Moving one renumbers the others. */
export function useUpdateWorkflowStatus(projectId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ statusId, body }: StatusUpdate) =>
      unwrap(await api.PATCH('/workflow-statuses/{statusId}', { params: { path: { statusId } }, body })),
    onSuccess: () => refreshWorkflow(queryClient, projectId),
  });
}

export interface StatusArchive {
  statusId: string;
  version: number;
  /** Where the status's tasks (not archived ones) move; required while it has any (D-015, FR-147). */
  replacementStatusId: string | null;
}

export function useArchiveWorkflowStatus(projectId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ statusId, version, replacementStatusId }: StatusArchive) =>
      unwrap(
        await api.POST('/workflow-statuses/{statusId}/archive', {
          params: { path: { statusId } },
          body: replacementStatusId ? { version, replacementStatusId } : { version },
        }),
      ),
    onSuccess: () => refreshWorkflow(queryClient, projectId),
  });
}

/** Replaces the whole rule set at once (idempotent `PUT`) with the project settings' `version`. */
export function useReplaceWorkflowTransitions(projectId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (body: ReplaceWorkflowTransitionsRequest) =>
      unwrap(await api.PUT('/projects/{projectId}/workflow-transitions', { params: { path: { projectId } }, body })),
    onSuccess: (config) => {
      queryClient.setQueryData(projectKeys.transitions(projectId), config);
    },
  });
}
