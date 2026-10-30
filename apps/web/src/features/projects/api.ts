import { keepPreviousData, type QueryClient, queryOptions, useMutation, useQueryClient } from '@tanstack/react-query';

import { api, unwrap } from '@/api/client';
import type { components } from '@/api/generated/schema';
import { taskKeys } from '@/features/tasks/keys';

import { projectKeys, type ProjectListParams } from './keys';

export type Project = components['schemas']['Project'];
export type ProjectStatus = components['schemas']['ProjectStatus'];
export type ProjectRole = components['schemas']['ProjectRole'];
export type ProjectMember = components['schemas']['ProjectMember'];
export type TaskCounts = components['schemas']['TaskCounts'];
export type WorkflowStatus = components['schemas']['WorkflowStatus'];
export type CreateProjectRequest = components['schemas']['CreateProjectRequest'];
export type UpdateProjectRequest = components['schemas']['UpdateProjectRequest'];
export type AddProjectMemberRequest = components['schemas']['AddProjectMemberRequest'];
export type AddProjectMembersFromTeamRequest = components['schemas']['AddProjectMembersFromTeamRequest'];
export type AddProjectMembersFromTeamResult = components['schemas']['AddProjectMembersFromTeamResult'];

/** Contract `ProjectStatus`, in its documented order (D-040). */
export const PROJECT_STATUSES = [
  'PLANNED',
  'ACTIVE',
  'ON_HOLD',
  'COMPLETED',
  'CANCELLED',
] as const satisfies readonly ProjectStatus[];

/** Contract `ProjectRole` (D-013). */
export const PROJECT_ROLES = ['MANAGER', 'MEMBER', 'VIEWER'] as const satisfies readonly ProjectRole[];

export const PROJECTS_PAGE_SIZE = 20;

export { projectKeys, type ProjectListParams };

/** Projects I can access in one workspace (contract `listProjects` — the access filter is applied by the server). */
export function projectListQuery({ workspaceId, archived, page }: ProjectListParams) {
  return queryOptions({
    queryKey: projectKeys.list({ workspaceId, archived, page }),
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/projects', {
          params: {
            query: { workspaceId, archived: archived || undefined, page, size: PROJECTS_PAGE_SIZE },
          },
          signal,
        }),
      ),
    placeholderData: keepPreviousData,
  });
}

/**
 * The personal workspace's default project ("내 할 일"/"My Tasks", created at sign-up — D-012, FR-001) — the contract has
 * no marker for it, so it is the oldest active project of the workspace. `null` when there is none (an account from
 * before the sign-up chain created it, or it was archived).
 */
export function defaultProjectQuery(workspaceId: string) {
  return queryOptions({
    queryKey: projectKeys.defaultProject(workspaceId),
    queryFn: async ({ signal }) => {
      const page = unwrap(
        await api.GET('/projects', {
          params: { query: { workspaceId, size: 1, sort: ['createdAt,asc'] } },
          signal,
        }),
      );
      return page.items[0] ?? null;
    },
  });
}

/** 404 when it does not exist or I cannot access it — indistinguishable on purpose (D-010). */
export function projectQuery(projectId: string) {
  return queryOptions({
    queryKey: projectKeys.detail(projectId),
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/projects/{projectId}', { params: { path: { projectId } }, signal })),
  });
}

/** Explicit members only, at most 1,000, by display name (contract `listProjectMembers`). */
export function projectMembersQuery(projectId: string) {
  return queryOptions({
    queryKey: projectKeys.members(projectId),
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/projects/{projectId}/members', { params: { path: { projectId } }, signal })).items,
  });
}

/** Active statuses in board order (contract `listWorkflowStatuses`; editing statuses is Phase 4). */
export function workflowStatusesQuery(projectId: string) {
  return queryOptions({
    queryKey: projectKeys.statuses(projectId),
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/projects/{projectId}/workflow-statuses', { params: { path: { projectId } }, signal }))
        .items,
  });
}

/** Refreshes a project and everything shown from it: its detail (members and statuses are nested) and every list. */
export function refreshProject(queryClient: QueryClient, projectId: string) {
  return Promise.all([
    queryClient.invalidateQueries({ queryKey: projectKeys.detail(projectId) }),
    queryClient.invalidateQueries({ queryKey: projectKeys.lists() }),
  ]);
}

/** A saved project: the detail shows the response at once; lists and task pages (which embed its name) reload. */
function showSavedProject(queryClient: QueryClient, project: Project) {
  queryClient.setQueryData(projectKeys.detail(project.id), project);
  return Promise.all([
    queryClient.invalidateQueries({ queryKey: projectKeys.lists() }),
    queryClient.invalidateQueries({ queryKey: taskKeys.all }),
  ]);
}

export function useCreateProject() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (body: CreateProjectRequest) => unwrap(await api.POST('/projects', { body })),
    onSuccess: (project) => {
      queryClient.setQueryData(projectKeys.detail(project.id), project);
      return queryClient.invalidateQueries({ queryKey: projectKeys.lists() });
    },
  });
}

export function useUpdateProject(projectId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (body: UpdateProjectRequest) =>
      unwrap(await api.PATCH('/projects/{projectId}', { params: { path: { projectId } }, body })),
    onSuccess: (project) => showSavedProject(queryClient, project),
  });
}

/** Archive (`archive: true`) or restore a project with its `version` (D-009, D-018). */
export function useSetProjectArchived(projectId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ archive, version }: { archive: boolean; version: number }) =>
      unwrap(
        archive
          ? await api.POST('/projects/{projectId}/archive', { params: { path: { projectId } }, body: { version } })
          : await api.POST('/projects/{projectId}/restore', { params: { path: { projectId } }, body: { version } }),
      ),
    onSuccess: (project) => showSavedProject(queryClient, project),
  });
}

/**
 * After a membership change: the project (member count, my role) and its members, plus every task — removing a member
 * or making them a viewer clears their assignments (D-019a, D-044).
 */
function refreshMembership(queryClient: QueryClient, projectId: string) {
  return Promise.all([
    refreshProject(queryClient, projectId),
    queryClient.invalidateQueries({ queryKey: taskKeys.all }),
  ]);
}

export function useAddProjectMember(projectId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (body: AddProjectMemberRequest) =>
      unwrap(await api.POST('/projects/{projectId}/members', { params: { path: { projectId } }, body })),
    onSuccess: () => refreshProject(queryClient, projectId),
  });
}

export function useAddProjectMembersFromTeam(projectId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (body: AddProjectMembersFromTeamRequest) =>
      unwrap(await api.POST('/projects/{projectId}/members/from-team', { params: { path: { projectId } }, body })),
    onSuccess: () => refreshProject(queryClient, projectId),
  });
}

export interface ProjectRoleChange {
  userId: string;
  role: ProjectRole;
  /** The member row's `version` (D-041 C-01), not the project's. */
  version: number;
}

export function useUpdateProjectMemberRole(projectId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ userId, role, version }: ProjectRoleChange) =>
      unwrap(
        await api.PATCH('/projects/{projectId}/members/{userId}', {
          params: { path: { projectId, userId } },
          body: { role, version },
        }),
      ),
    onSuccess: () => refreshMembership(queryClient, projectId),
  });
}

/** Removes a member, or — with my own id — leaves the project (contract `removeProjectMember`). */
export function useRemoveProjectMember(projectId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (userId: string) => {
      await api.DELETE('/projects/{projectId}/members/{userId}', { params: { path: { projectId, userId } } });
    },
    onSuccess: () => refreshMembership(queryClient, projectId),
  });
}
