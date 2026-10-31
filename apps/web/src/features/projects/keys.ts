/**
 * Query keys of the project module. Kept free of imports so other features (tasks, workspaces, teams) can invalidate
 * project data without an import cycle between the feature API modules.
 */

/** Project list state that lives in the URL (CLAUDE.md §4). `page` is 0-based. */
export interface ProjectListParams {
  workspaceId: string;
  archived: boolean;
  page: number;
}

export const projectKeys = {
  all: ['projects'] as const,
  /** Every list, including the "default personal project" lookup — all of them show names and task counts. */
  lists: () => [...projectKeys.all, 'list'] as const,
  list: (params: ProjectListParams) => [...projectKeys.lists(), params] as const,
  defaultProject: (workspaceId: string) => [...projectKeys.lists(), 'default', workspaceId] as const,
  /** Members, statuses, transition rules and field definitions are nested, so invalidating a project refreshes them too. */
  detail: (projectId: string) => [...projectKeys.all, 'detail', projectId] as const,
  members: (projectId: string) => [...projectKeys.detail(projectId), 'members'] as const,
  statuses: (projectId: string) => [...projectKeys.detail(projectId), 'statuses'] as const,
  transitions: (projectId: string) => [...projectKeys.detail(projectId), 'transitions'] as const,
  /** Every list of the project's custom field definitions (active only, or archived ones included). */
  customFields: (projectId: string) => [...projectKeys.detail(projectId), 'customFields'] as const,
  customFieldList: (projectId: string, includeArchived: boolean) =>
    [...projectKeys.customFields(projectId), { includeArchived }] as const,
};
