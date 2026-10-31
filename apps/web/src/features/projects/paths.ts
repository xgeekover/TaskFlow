/** Tabs of the project screen (SCR-08), kept in `?tab=` so a tab can be linked and survives a reload. */
export const PROJECT_TABS = ['overview', 'members', 'workflow', 'settings'] as const;

export type ProjectTab = (typeof PROJECT_TABS)[number];

export const PROJECT_TAB_PARAM = 'tab';

/** The project screen, optionally on a tab other than the overview. */
export function projectPath(projectId: string, tab: ProjectTab = 'overview'): string {
  return tab === 'overview' ? `/projects/${projectId}` : `/projects/${projectId}?${PROJECT_TAB_PARAM}=${tab}`;
}

/** SCR-13 custom field settings of a project. */
export function projectFieldSettingsPath(projectId: string): string {
  return `/projects/${projectId}/settings/fields`;
}
