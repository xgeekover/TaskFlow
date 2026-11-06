import { keepPreviousData, queryOptions } from '@tanstack/react-query';

import { api, unwrap } from '@/api/client';
import type { components } from '@/api/generated/schema';

import { dashboardKeys, type MyTaskListParams, type OverdueListParams } from './keys';

export type DashboardOverview = components['schemas']['DashboardOverview'];
export type ProjectDashboard = components['schemas']['ProjectDashboard'];
export type StatusTaskCount = components['schemas']['StatusTaskCount'];
export type AssigneeTaskCounts = components['schemas']['AssigneeTaskCounts'];
export type TaskSummaryPage = components['schemas']['TaskSummaryPage'];
export type StatusCategory = components['schemas']['StatusCategory'];

export { dashboardKeys, type MyTaskListParams, type OverdueListParams };

/** How often the dashboards are asked again while they are on screen — ADR-006 §3.3 ("대시보드·내 업무 120초"), D-081. */
export const DASHBOARD_POLL_INTERVAL_MS = 120_000;

/** Rows per page of "my tasks" (SCR-05 — the contract's default `size`). */
export const MY_TASKS_PAGE_SIZE = 20;
/** Rows per page of the two task lists of SCR-04 (overdue, due soon) — a dashboard shows the first few. */
export const DASHBOARD_LIST_PAGE_SIZE = 10;
/** Project cards per page of SCR-04. */
export const DASHBOARD_PROJECTS_PAGE_SIZE = 20;

/** The open categories: "my tasks" shows these unless done and cancelled tasks are asked for (contract `listMyTasks`). */
export const OPEN_CATEGORIES = ['NOT_STARTED', 'IN_PROGRESS'] as const satisfies readonly StatusCategory[];

/**
 * Polling as the notification badge does it (ADR-006 §3.3, D-081): every 120 s while the tab is visible — a hidden tab
 * sends nothing (`refetchIntervalInBackground: false`; TanStack Query reads `document.visibilityState`) — and once at
 * once when the tab is shown again (`refetchOnWindowFocus: 'always'`, however fresh the last answer). A failed poll
 * keeps the last answer on screen and is retried by the next one.
 */
const polling = {
  refetchInterval: DASHBOARD_POLL_INTERVAL_MS,
  refetchIntervalInBackground: false,
  refetchOnWindowFocus: 'always',
} as const;

/** A filter with no values is left out of the request, so the server applies none. */
function values<T>(items: readonly T[]): T[] | undefined {
  return items.length > 0 ? [...items] : undefined;
}

/**
 * `listMyTasks` state with every value present (omitted ones are the contract defaults), so that equal requests share
 * one query key.
 */
export function myTaskListParams(params: Partial<MyTaskListParams> = {}): MyTaskListParams {
  return { statusCategories: [], dueSoon: false, sort: [], page: 0, size: MY_TASKS_PAGE_SIZE, ...params };
}

/**
 * My summary (`getDashboardOverview`, every workspace): my tasks by category — done and cancelled counted apart
 * (D-015) — with my overdue and due-soon counts, and the server's `today` in my time zone, which is what "overdue" is
 * measured against (D-007, D-081). The numbers are shown as they come; the screen never counts again (TS-07).
 */
export function dashboardOverviewQuery() {
  return queryOptions({
    queryKey: dashboardKeys.overview(),
    queryFn: async ({ signal }) => unwrap(await api.GET('/dashboard/overview', { signal })),
    ...polling,
  });
}

/** One page of the tasks assigned to me in every accessible project (`listMyTasks` — D-014, FR-242, FR-264). */
export function myTasksQuery(params: MyTaskListParams) {
  return queryOptions({
    queryKey: dashboardKeys.myTasks(params),
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/dashboard/my-tasks', {
          params: {
            query: {
              statusCategory: values(params.statusCategories),
              dueSoon: params.dueSoon || undefined,
              sort: values(params.sort),
              page: params.page,
              size: params.size,
            },
          },
          signal,
        }),
      ),
    placeholderData: keepPreviousData,
    ...polling,
  });
}

/**
 * One page of the overdue tasks of every accessible project (`listOverdueTasks` — FR-263), the longest overdue first
 * (the server's default `dueDate,asc`, A-24). "Mine only" asks with my id as `assigneeId`.
 */
export function overdueTasksQuery(params: OverdueListParams) {
  return queryOptions({
    queryKey: dashboardKeys.overdue(params),
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/dashboard/overdue', {
          params: { query: { assigneeId: values(params.assigneeIds), page: params.page, size: params.size } },
          signal,
        }),
      ),
    placeholderData: keepPreviousData,
    ...polling,
  });
}

/**
 * The project dashboard (`getProjectDashboard` — FR-243): counts by category with the progress, by status (every
 * active status, zero included) and by assignee (unassigned last), all from one answer — so they always add up (D-081).
 * 404 when the project is not readable (D-010); archived projects are readable.
 */
export function projectDashboardQuery(projectId: string) {
  return queryOptions({
    queryKey: dashboardKeys.project(projectId),
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/dashboard/projects/{projectId}', { params: { path: { projectId } }, signal })),
    ...polling,
  });
}

/**
 * The project cards of SCR-04: every project I can access in any workspace, archived ones left out (`listProjects`
 * without `workspaceId`), each with its `taskCounts` — the progress comes from there (FR-241).
 */
export function dashboardProjectsQuery(page: number) {
  return queryOptions({
    queryKey: dashboardKeys.projects(page),
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/projects', { params: { query: { page, size: DASHBOARD_PROJECTS_PAGE_SIZE } }, signal }),
      ),
    placeholderData: keepPreviousData,
    ...polling,
  });
}
