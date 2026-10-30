/** Query keys of the task module (import-free for the same reason as `features/projects/keys.ts`). */

/** Task list state that lives in the URL. `page` is 0-based. */
export interface TaskListParams {
  archived: boolean;
  page: number;
}

export const taskKeys = {
  all: ['tasks'] as const,
  lists: () => [...taskKeys.all, 'list'] as const,
  projectLists: (projectId: string) => [...taskKeys.lists(), projectId] as const,
  projectList: (projectId: string, params: TaskListParams) => [...taskKeys.projectLists(projectId), params] as const,
  detail: (taskId: string) => [...taskKeys.all, 'detail', taskId] as const,
};
