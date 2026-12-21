import { keepPreviousData, queryOptions, useMutation, useQueryClient } from '@tanstack/react-query';

import { api, unwrap } from '@/api/client';
import type { components } from '@/api/generated/schema';
import { refreshAttachmentLimits } from '@/features/attachments/limits';
import { projectKeys } from '@/features/projects/keys';
import { taskKeys } from '@/features/tasks/keys';
import { teamKeys } from '@/features/teams/keys';

export type Workspace = components['schemas']['Workspace'];
export type WorkspaceType = components['schemas']['WorkspaceType'];
export type WorkspaceRole = components['schemas']['WorkspaceRole'];
export type WorkspaceMember = components['schemas']['WorkspaceMember'];
export type WorkspaceMemberPage = components['schemas']['WorkspaceMemberPage'];
export type CreateWorkspaceRequest = components['schemas']['CreateWorkspaceRequest'];
export type UpdateWorkspaceRequest = components['schemas']['UpdateWorkspaceRequest'];
export type AddWorkspaceMemberRequest = components['schemas']['AddWorkspaceMemberRequest'];

export const MEMBERS_PAGE_SIZE = 20;

/** Member list state that lives in the URL (CLAUDE.md §4: filters and pages are URL state). `page` is 0-based. */
export interface MemberListParams {
  q: string;
  page: number;
}

export const workspaceKeys = {
  all: ['workspaces'] as const,
  list: () => [...workspaceKeys.all, 'list'] as const,
  detail: (workspaceId: string) => [...workspaceKeys.all, 'detail', workspaceId] as const,
  /** Nested under the detail key, so invalidating a workspace also refreshes its member pages. */
  members: (workspaceId: string) => [...workspaceKeys.detail(workspaceId), 'members'] as const,
  memberPage: (workspaceId: string, params: MemberListParams) =>
    [...workspaceKeys.members(workspaceId), params] as const,
};

/** Every workspace I belong to (≤ 100, PERSONAL first, then by name — contract `listWorkspaces`). */
export function workspaceListQuery() {
  return queryOptions({
    queryKey: workspaceKeys.list(),
    queryFn: async ({ signal }) => unwrap(await api.GET('/workspaces', { signal })).items,
  });
}

/** 404 when it does not exist or I am not a member — the two are indistinguishable on purpose (D-010). */
export function workspaceQuery(workspaceId: string) {
  return queryOptions({
    queryKey: workspaceKeys.detail(workspaceId),
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/workspaces/{workspaceId}', { params: { path: { workspaceId } }, signal })),
  });
}

export function workspaceMembersQuery(workspaceId: string, { q, page }: MemberListParams) {
  return queryOptions({
    queryKey: workspaceKeys.memberPage(workspaceId, { q, page }),
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/workspaces/{workspaceId}/members', {
          params: { path: { workspaceId }, query: { q: q || undefined, page, size: MEMBERS_PAGE_SIZE } },
          signal,
        }),
      ),
    // Keep the current page on screen while the next one loads.
    placeholderData: keepPreviousData,
  });
}

export function useCreateWorkspace() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (body: CreateWorkspaceRequest) => unwrap(await api.POST('/workspaces', { body })),
    onSuccess: (workspace) => {
      queryClient.setQueryData(workspaceKeys.detail(workspace.id), workspace);
      // The mutation settles only after the list shows the new workspace (AC-003: it appears immediately).
      return queryClient.invalidateQueries({ queryKey: workspaceKeys.list() });
    },
  });
}

/**
 * `updateWorkspace`: name, description and the attachment limits. A request that changed a limit also refreshes every
 * effective limit on screen (the workspace's, and each project's that follows it — D-149).
 */
export function useUpdateWorkspace(workspaceId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (body: UpdateWorkspaceRequest) =>
      unwrap(await api.PATCH('/workspaces/{workspaceId}', { params: { path: { workspaceId } }, body })),
    onSuccess: (workspace, body) => {
      queryClient.setQueryData(workspaceKeys.detail(workspaceId), workspace);
      const limitsChanged = 'attachmentMaxFileSizeBytes' in body || 'attachmentQuotaBytes' in body;
      return Promise.all([
        queryClient.invalidateQueries({ queryKey: workspaceKeys.list() }),
        limitsChanged ? refreshAttachmentLimits(queryClient) : undefined,
      ]);
    },
  });
}

/** Refreshes a workspace and everything shown from it (member pages, my role and the member count in the list). */
export function refreshWorkspace(queryClient: ReturnType<typeof useQueryClient>, workspaceId: string) {
  return Promise.all([
    queryClient.invalidateQueries({ queryKey: workspaceKeys.detail(workspaceId) }),
    queryClient.invalidateQueries({ queryKey: workspaceKeys.list() }),
  ]);
}

export function useAddWorkspaceMember(workspaceId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (body: AddWorkspaceMemberRequest) =>
      unwrap(await api.POST('/workspaces/{workspaceId}/members', { params: { path: { workspaceId } }, body })),
    onSuccess: () => refreshWorkspace(queryClient, workspaceId),
  });
}

export interface RoleChange {
  userId: string;
  role: WorkspaceRole;
  /** The member row's `version` (D-041 C-01), not the workspace's. */
  version: number;
}

/**
 * Removes a member, or — with my own id — leaves the workspace (contract `removeWorkspaceMember`). The server first
 * clears the person's assignments, participations and team memberships in every project of the workspace (D-019a),
 * so projects, tasks and teams are refreshed as well.
 */
export function useRemoveWorkspaceMember(workspaceId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (userId: string) => {
      await api.DELETE('/workspaces/{workspaceId}/members/{userId}', { params: { path: { workspaceId, userId } } });
    },
    onSuccess: () =>
      Promise.all([
        refreshWorkspace(queryClient, workspaceId),
        queryClient.invalidateQueries({ queryKey: teamKeys.list(workspaceId) }),
        queryClient.invalidateQueries({ queryKey: projectKeys.all }),
        queryClient.invalidateQueries({ queryKey: taskKeys.all }),
      ]),
  });
}

export function useUpdateWorkspaceMemberRole(workspaceId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ userId, role, version }: RoleChange) =>
      unwrap(
        await api.PATCH('/workspaces/{workspaceId}/members/{userId}', {
          params: { path: { workspaceId, userId } },
          body: { role, version },
        }),
      ),
    onSuccess: () => refreshWorkspace(queryClient, workspaceId),
  });
}
