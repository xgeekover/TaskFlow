/**
 * Query keys of the dashboards (SCR-04 integrated dashboard, SCR-05 my tasks, the project dashboard of SCR-08). Free of
 * run-time imports other than the other import-free key modules, like `features/tasks/keys.ts`.
 *
 * **Under the roots of the data they show (D-064).** Every dashboard answer is made of tasks — counts by category,
 * overdue and due-soon flags, task summaries — so it lives under `taskKeys.all`, and the project cards (`listProjects`
 * across workspaces) are project data, under `projectKeys.lists()`. Every task write already refreshes both roots
 * (`refreshTaskViews` — create, edit, status, schedule, archive, milestone link, dependencies; membership, workflow and
 * custom field changes refresh `taskKeys.all` too), so the dashboards follow every change without a list of their own
 * (ADR-006 §3.3 "변경 후 무효화").
 */
import type { components } from '@/api/generated/schema';
import { projectKeys } from '@/features/projects/keys';
import { taskKeys } from '@/features/tasks/keys';

type StatusCategory = components['schemas']['StatusCategory'];

/** `listMyTasks` state (contract `/dashboard/my-tasks`). `page` is 0-based. */
export interface MyTaskListParams {
  /** `statusCategory`: tasks in any of these categories; none = every category (done and cancelled included). */
  statusCategories: readonly StatusCategory[];
  /** `dueSoon=true`: only the tasks due soon (`today ≤ dueDate ≤ today + dueSoonDays`, open ones — FR-264). */
  dueSoon: boolean;
  /** `sort` keys `field,asc|desc`; none = the server default `dueDate,asc` → `priority,desc` (A-23). */
  sort: readonly string[];
  page: number;
  size: number;
}

/** `listOverdueTasks` state (contract `/dashboard/overdue`). `page` is 0-based. */
export interface OverdueListParams {
  /** `assigneeId`: only these people's tasks — "mine only" is my own id (A-24); none = every accessible task. */
  assigneeIds: readonly string[];
  page: number;
  size: number;
}

export const dashboardKeys = {
  /** Every dashboard answer made of tasks. */
  all: [...taskKeys.all, 'dashboard'] as const,
  /** `getDashboardOverview` (no `workspaceId`: the integrated dashboard covers every workspace). */
  overview: () => [...dashboardKeys.all, 'overview'] as const,
  myTaskLists: () => [...dashboardKeys.all, 'myTasks'] as const,
  myTasks: (params: MyTaskListParams) => [...dashboardKeys.myTaskLists(), params] as const,
  overdueLists: () => [...dashboardKeys.all, 'overdue'] as const,
  overdue: (params: OverdueListParams) => [...dashboardKeys.overdueLists(), params] as const,
  /** `getProjectDashboard` of one project. */
  project: (projectId: string) => [...dashboardKeys.all, 'project', projectId] as const,
  /** The project cards of SCR-04: every accessible project, by page — project data, so under the project lists. */
  projects: (page: number) => [...projectKeys.lists(), 'all', { page }] as const,
};
