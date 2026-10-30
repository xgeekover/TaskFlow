import { queryOptions, useMutation, useQueryClient } from '@tanstack/react-query';

import { api, unwrap } from '@/api/client';
import type { components } from '@/api/generated/schema';

import { teamKeys } from './keys';

export type Team = components['schemas']['Team'];
export type TeamMember = components['schemas']['TeamMember'];
export type CreateTeamRequest = components['schemas']['CreateTeamRequest'];
export type UpdateTeamRequest = components['schemas']['UpdateTeamRequest'];

export { teamKeys };

/** Every team of a workspace (≤ 200, by name — contract `listTeams`). Any member may read them. */
export function teamListQuery(workspaceId: string) {
  return queryOptions({
    queryKey: teamKeys.list(workspaceId),
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/workspaces/{workspaceId}/teams', { params: { path: { workspaceId } }, signal })).items,
  });
}

/** A team's members (≤ 1,000, by display name — contract `listTeamMembers`). */
export function teamMembersQuery(workspaceId: string, teamId: string) {
  return queryOptions({
    queryKey: teamKeys.members(workspaceId, teamId),
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/teams/{teamId}/members', { params: { path: { teamId } }, signal })).items,
  });
}

/** Refreshes the workspace's teams; open team member lists are nested under it and refresh too. */
export function refreshTeams(queryClient: ReturnType<typeof useQueryClient>, workspaceId: string) {
  return queryClient.invalidateQueries({ queryKey: teamKeys.list(workspaceId) });
}

export function useCreateTeam(workspaceId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (body: CreateTeamRequest) =>
      unwrap(await api.POST('/workspaces/{workspaceId}/teams', { params: { path: { workspaceId } }, body })),
    onSuccess: () => refreshTeams(queryClient, workspaceId),
  });
}

/** `PATCH /teams/{teamId}` with the team `version` (D-041 C-01). */
export function useUpdateTeam(workspaceId: string, teamId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (body: UpdateTeamRequest) =>
      unwrap(await api.PATCH('/teams/{teamId}', { params: { path: { teamId } }, body })),
    onSuccess: () => refreshTeams(queryClient, workspaceId),
  });
}

export function useAddTeamMember(workspaceId: string, teamId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (userId: string) =>
      unwrap(await api.POST('/teams/{teamId}/members', { params: { path: { teamId } }, body: { userId } })),
    onSuccess: () => refreshTeams(queryClient, workspaceId),
  });
}

/** Removes the team membership only; project memberships are not affected (contract `removeTeamMember`). */
export function useRemoveTeamMember(workspaceId: string, teamId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (userId: string) => {
      await api.DELETE('/teams/{teamId}/members/{userId}', { params: { path: { teamId, userId } } });
    },
    onSuccess: () => refreshTeams(queryClient, workspaceId),
  });
}
