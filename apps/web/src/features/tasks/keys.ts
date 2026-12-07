/**
 * Query keys of the task module. Free of run-time imports for the same reason as `features/projects/keys.ts` (only
 * generated types are imported), so any feature can invalidate task data without an import cycle.
 *
 * **One root for every task projection (D-064).** The list, the board, the timeline, the task details and the
 * dependency lists are views of one task model (D-014), so they all live under `taskKeys.all`. After any change to a
 * task — its status, schedule, milestone link or dependencies included — the writer invalidates `taskKeys.all`
 * (`refreshTaskViews` in `./api` does it, together with the project's task counts), and the views never disagree
 * afterwards. New task projections (the timeline, dependency lists, a milestone's linked tasks) take the keys below;
 * task data is never kept under another feature's root. The dashboards' task counts and lists (`features/dashboard/keys.ts`,
 * P7-T02) are built on this root too, so every task write refreshes them as well.
 */
import type { components } from '@/api/generated/schema';

type Priority = components['schemas']['Priority'];

/** Rows per page of the task list (the contract's default `size`). */
export const TASKS_PAGE_SIZE = 20;

/**
 * Filters the list, the board and the timeline share, with the same meaning in all three (contract `Task*Query`,
 * FR-066, D-064 view consistency). Different filters combine with AND, the values of one filter with OR.
 */
export interface TaskViewFilters {
  /** `assigneeId`: tasks of any of these assignees — OR'ed with `unassigned` too (one dimension, FR-082, A-20). */
  assigneeIds: readonly string[];
  /** `unassigned=true`: tasks without an assignee as well; on its own, only those. */
  unassigned: boolean;
  /** `priority`: any of these. */
  priorities: readonly Priority[];
  /** `milestoneId`: only the tasks linked to this milestone. */
  milestoneId: string | null;
  /** `q`: the title contains this, ignoring case. */
  q: string | null;
  /**
   * `rootTaskId` (D-131, WBS-12): only this task and its active subtree. An unknown, archived or other project's task —
   * and any task in the archived view — is an empty result (no existence oracle, like `milestoneId`).
   */
  rootTaskId: string | null;
  /** `leafOnly=true` (D-131, WBS-12): only tasks without active children; `false`, the default, is never sent. */
  leafOnly: boolean;
}

export const NO_VIEW_FILTERS: TaskViewFilters = {
  assigneeIds: [],
  unassigned: false,
  priorities: [],
  milestoneId: null,
  q: null,
  rootTaskId: null,
  leafOnly: false,
};

/** `listTasks` state — what the list view keeps in its URL (CLAUDE.md §4). */
export interface TaskListParams extends TaskViewFilters {
  /** `archived=true`: archived tasks only (D-018). */
  archived: boolean;
  /** `statusId`: any of these statuses. */
  statusIds: readonly string[];
  /** `dueAfter` / `dueBefore` (`YYYY-MM-DD`, both inclusive). Either one leaves out tasks without a due date. */
  dueAfter: string | null;
  dueBefore: string | null;
  /** `sort` keys `field,asc|desc`, the first deciding first (at most 3); none = the server default `createdAt,desc`. */
  sort: readonly string[];
  /** 0-based (the URL's `page` is 1-based — D-053). */
  page: number;
  size: number;
}

/**
 * List state with every value present — omitted ones are the contract defaults — so that equal requests share one
 * query key.
 */
export function taskListParams(params: Partial<TaskListParams> = {}): TaskListParams {
  return {
    ...NO_VIEW_FILTERS,
    archived: false,
    statusIds: [],
    dueAfter: null,
    dueBefore: null,
    sort: [],
    page: 0,
    size: TASKS_PAGE_SIZE,
    ...params,
  };
}

/** `getBoard` state: the shared filters and the order inside each column (`BoardSort`; none = FR-065's default). */
export interface BoardParams extends TaskViewFilters {
  sort: readonly string[];
}

/** `getTimeline` state: the shared filters. */
export type TimelineParams = TaskViewFilters;

/**
 * `getTaskTree` state (D-131, WBS-09): the list's filters without sort, page and `archived` — the tree is the active
 * tasks in WBS pre-order.
 */
export interface TaskTreeParams extends TaskViewFilters {
  statusIds: readonly string[];
  dueAfter: string | null;
  dueBefore: string | null;
}

/** The tree without any filter: every active task (up to 2,000 in pre-order) — the top-level picker's source (WBS-12). */
export const UNFILTERED_TREE_PARAMS: TaskTreeParams = {
  ...NO_VIEW_FILTERS,
  statusIds: [],
  dueAfter: null,
  dueBefore: null,
};

export const taskKeys = {
  all: ['tasks'] as const,
  /** Every task list (SCR-09, the project screen's list, a milestone's linked tasks). */
  lists: () => [...taskKeys.all, 'list'] as const,
  projectLists: (projectId: string) => [...taskKeys.lists(), projectId] as const,
  projectList: (projectId: string, params: TaskListParams) => [...taskKeys.projectLists(projectId), params] as const,
  /** Boards (SCR-10). */
  boards: () => [...taskKeys.all, 'board'] as const,
  projectBoards: (projectId: string) => [...taskKeys.boards(), projectId] as const,
  board: (projectId: string, params: BoardParams) => [...taskKeys.projectBoards(projectId), params] as const,
  /** Timelines (SCR-11 — P5-T04). */
  timelines: () => [...taskKeys.all, 'timeline'] as const,
  projectTimelines: (projectId: string) => [...taskKeys.timelines(), projectId] as const,
  timeline: (projectId: string, params: TimelineParams) =>
    [...taskKeys.projectTimelines(projectId), params] as const,
  /** Task trees (SCR-09 tree mode — `getTaskTree`, WBS-09). Under `all`, so every task write refreshes them too. */
  trees: () => [...taskKeys.all, 'tree'] as const,
  projectTrees: (projectId: string) => [...taskKeys.trees(), projectId] as const,
  tree: (projectId: string, params: TaskTreeParams) => [...taskKeys.projectTrees(projectId), params] as const,
  detail: (taskId: string) => [...taskKeys.all, 'detail', taskId] as const,
  /**
   * `listTaskDependencies` of one task (P5-T04). Nested under the task's detail, so refreshing a task refreshes its
   * dependency list too; a new or removed dependency changes both tasks' lists and the timeline (refresh all).
   */
  dependencies: (taskId: string) => [...taskKeys.detail(taskId), 'dependencies'] as const,
  /**
   * The collaboration data of one task (P6-T04): comment threads by page, attachments, the activity history by page.
   * Nested under the task's detail too, so every task write (`refreshTaskViews`) also reloads the history it adds to;
   * comment and attachment writes refresh these keys themselves.
   */
  comments: (taskId: string) => [...taskKeys.detail(taskId), 'comments'] as const,
  commentPage: (taskId: string, page: number) => [...taskKeys.comments(taskId), { page }] as const,
  /**
   * Every reply of one thread (`listCommentReplies` — a comment page carries only the first few, D-080), asked for
   * when someone opens the thread. Below the comments, so a comment or file write reloads an opened thread as well.
   */
  commentReplies: (taskId: string, commentId: string) =>
    [...taskKeys.comments(taskId), 'replies', commentId] as const,
  attachments: (taskId: string) => [...taskKeys.detail(taskId), 'attachments'] as const,
  activities: (taskId: string) => [...taskKeys.detail(taskId), 'activities'] as const,
  activityPage: (taskId: string, page: number) => [...taskKeys.activities(taskId), { page }] as const,
};
