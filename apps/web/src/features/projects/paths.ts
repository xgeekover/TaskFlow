/** Tabs of the project screen (SCR-08), kept in `?tab=` so a tab can be linked and survives a reload. */
export const PROJECT_TABS = ['overview', 'members', 'workflow', 'settings'] as const;

export type ProjectTab = (typeof PROJECT_TABS)[number];

export const PROJECT_TAB_PARAM = 'tab';

/** The project screen, optionally on a tab other than the overview. */
export function projectPath(projectId: string, tab: ProjectTab = 'overview'): string {
  return tab === 'overview' ? `/projects/${projectId}` : `/projects/${projectId}?${PROJECT_TAB_PARAM}=${tab}`;
}

/**
 * The views of a project, reached from its screen (SCR-08 is their hub): the task list (SCR-09), the board (SCR-10),
 * the timeline (SCR-11), the milestones (SCR-12) and the custom field settings (SCR-13) — in this order on screen.
 */
export const PROJECT_VIEWS = ['list', 'board', 'timeline', 'milestones', 'fields'] as const;

export type ProjectView = (typeof PROJECT_VIEWS)[number];

const VIEW_SEGMENTS: Record<ProjectView, string> = {
  list: 'list',
  board: 'board',
  timeline: 'timeline',
  milestones: 'milestones',
  fields: 'settings/fields',
};

/** The route of one view of a project (`app/router/routes.tsx`), optionally with its URL state (`?…`). */
export function projectViewPath(projectId: string, view: ProjectView, search?: URLSearchParams): string {
  const query = search?.toString() ?? '';
  return `/projects/${projectId}/${VIEW_SEGMENTS[view]}${query ? `?${query}` : ''}`;
}

/** SCR-13 custom field settings of a project. */
export function projectFieldSettingsPath(projectId: string): string {
  return projectViewPath(projectId, 'fields');
}
