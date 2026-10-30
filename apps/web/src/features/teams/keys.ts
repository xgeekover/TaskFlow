/** Query keys of the team module (import-free, see `features/projects/keys.ts`). */
export const teamKeys = {
  all: ['teams'] as const,
  /** Team members are nested under the workspace's team list: a team list refresh also refreshes open member lists. */
  list: (workspaceId: string) => [...teamKeys.all, workspaceId] as const,
  members: (workspaceId: string, teamId: string) => [...teamKeys.list(workspaceId), 'members', teamId] as const,
};
