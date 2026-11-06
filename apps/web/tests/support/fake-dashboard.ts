import type { components } from '@/api/generated/schema';

import { type ApiCall, type FakeApi, json, problem } from './fake-api';
import { projectPage, workflowStatuses } from './fixtures';

type DashboardOverview = components['schemas']['DashboardOverview'];
type ProjectDashboard = components['schemas']['ProjectDashboard'];
type Project = components['schemas']['Project'];
type TaskCounts = components['schemas']['TaskCounts'];
type TaskSummary = components['schemas']['TaskSummary'];
type TaskSummaryPage = components['schemas']['TaskSummaryPage'];
type Priority = components['schemas']['Priority'];
type FieldErrorCode = components['schemas']['FieldErrorCode'];

/** The server's "today" of the fake (the signed-in user's time zone) — deliberately not the machine's date. */
export const SERVER_TODAY = '2026-11-10';

/** Every count zero: a user with nothing assigned (progress has nothing to measure — A-08). */
export const NO_COUNTS: TaskCounts = {
  total: 0,
  notStarted: 0,
  inProgress: 0,
  done: 0,
  cancelled: 0,
  overdue: 0,
  dueSoon: 0,
  progress: null,
};

/** A contract `DashboardOverview` (every workspace — `workspaceId: null`), nothing assigned unless overridden. */
export function dashboardOverview(overrides: Partial<DashboardOverview> = {}): DashboardOverview {
  return {
    today: SERVER_TODAY,
    dueSoonDays: 3,
    workspaceId: null,
    projectCount: 0,
    myTasks: NO_COUNTS,
    allTasks: NO_COUNTS,
    ...overrides,
  };
}

/**
 * A contract `ProjectDashboard` that adds up (D-081): the project's `taskCounts` spread over the four default statuses
 * by category, and everything in one "unassigned" group — unless overridden.
 */
export function projectDashboard(shown: Project, overrides: Partial<ProjectDashboard> = {}): ProjectDashboard {
  const counts = shown.taskCounts;
  const byCategory = {
    NOT_STARTED: counts.notStarted,
    IN_PROGRESS: counts.inProgress,
    DONE: counts.done,
    CANCELLED: counts.cancelled,
  } as const;
  return {
    project: { id: shown.id, name: shown.name, workspaceId: shown.workspaceId },
    today: SERVER_TODAY,
    dueSoonDays: 3,
    taskCounts: counts,
    byStatus: workflowStatuses(shown.id).map((status) => ({
      status: { id: status.id, category: status.category, nameKo: status.nameKo, nameEn: status.nameEn, color: null },
      count: byCategory[status.category],
    })),
    byAssignee: counts.total > 0 ? [{ assignee: null, taskCounts: counts }] : [],
    ...overrides,
  };
}

/** The project screen's overview asks for its project dashboard (P7-T02): answered from the project's own counts. */
export function installProjectDashboard(
  api: FakeApi,
  answer: ProjectDashboard | ((projectId: string) => ProjectDashboard | Response),
): void {
  api.on('GET', '/dashboard/projects/:projectId', (_call, { projectId = '' }) => {
    const result = typeof answer === 'function' ? answer(projectId) : answer;
    return result instanceof Response ? result : json(result);
  });
}

function page(items: readonly TaskSummary[], query: URLSearchParams): TaskSummaryPage {
  const number = Number(query.get('page') ?? '0');
  const size = Number(query.get('size') ?? '20');
  return {
    items: items.slice(number * size, number * size + size),
    page: number,
    size,
    totalElements: items.length,
    totalPages: Math.ceil(items.length / size),
  };
}

function invalid(field: string, code: FieldErrorCode): Response {
  return problem(400, 'VALIDATION_FAILED', { fieldErrors: [{ field, code, message: code }] });
}

const PRIORITIES: readonly Priority[] = ['NONE', 'LOW', 'MEDIUM', 'HIGH', 'URGENT'];

/** `sort` keys → comparator: missing dates last in either direction, `id` last in the direction of the last key. */
function comparator(sort: readonly string[]): (a: TaskSummary, b: TaskSummary) => number {
  const keys = sort.map((item) => {
    const [field = '', direction] = item.split(',');
    return { field, descending: direction === 'desc' };
  });
  const compare = (x: string | number, y: string | number) => (x < y ? -1 : x > y ? 1 : 0);
  return (a, b) => {
    for (const { field, descending } of keys) {
      let order = 0;
      if (field === 'startDate' || field === 'dueDate') {
        const [x, y] = [a[field], b[field]];
        if (x === null || y === null) {
          if (x !== y) {
            return x === null ? 1 : -1;
          }
          continue;
        }
        order = compare(x, y);
      } else if (field === 'priority') {
        order = PRIORITIES.indexOf(a.priority) - PRIORITIES.indexOf(b.priority);
      } else if (field === 'title') {
        order = compare(a.title.toLowerCase(), b.title.toLowerCase());
      } else if (field === 'createdAt' || field === 'updatedAt') {
        order = compare(a[field], b[field]);
      }
      if (order !== 0) {
        return descending ? -order : order;
      }
    }
    const byId = compare(a.id, b.id);
    return keys.at(-1)?.descending ? -byId : byId;
  };
}

/** The checks of `sort` (contract `MyTaskSort` / `OverdueSort`: allowed fields, at most 3) and `size`. */
function checkPaging(query: URLSearchParams, sortPattern: RegExp): Response | null {
  const sort = query.getAll('sort');
  if (sort.length > 3) {
    return invalid('sort', 'TOO_LONG');
  }
  if (sort.some((item) => !sortPattern.test(item))) {
    return invalid('sort', 'INVALID_VALUE');
  }
  const size = query.get('size');
  if (size !== null && (Number(size) < 1 || Number(size) > 100)) {
    return invalid('size', 'OUT_OF_RANGE');
  }
  return null;
}

const MY_TASK_SORT = /^(title|priority|startDate|dueDate|createdAt|updatedAt)(,(asc|desc))?$/;
const OVERDUE_SORT = /^(dueDate|priority|updatedAt)(,(asc|desc))?$/;

/** The default-project lookup of the personal quick add (`sort=createdAt,asc&size=1`) shares `GET /projects`. */
export function isDefaultProjectLookup(call: ApiCall): boolean {
  return call.query.get('sort') === 'createdAt,asc' && call.query.get('size') === '1';
}

export interface FakeDashboardOptions {
  overview?: DashboardOverview;
  /** Every task assigned to me (any category) — `listMyTasks` filters, orders and pages them. */
  myTasks?: TaskSummary[];
  /** Every overdue task of the accessible projects — `listOverdueTasks` filters by `assigneeId` and pages them. */
  overdue?: TaskSummary[];
  /** The accessible, not archived projects (`listProjects` without `workspaceId`). */
  projects?: Project[];
  /** The personal default project of the quick add, or `null`. */
  defaultProject?: Project | null;
}

/** The fake server's dashboard data; tests change it to see what the screens ask for and show. */
export interface FakeDashboard {
  overview: DashboardOverview;
  myTasks: TaskSummary[];
  overdue: TaskSummary[];
  projects: Project[];
  defaultProject: Project | null;
  /** While set, `getDashboardOverview` answers with it (a failing poll, an expired session…). */
  overviewFailure: Response | null;
}

/**
 * The SCR-04/SCR-05 endpoints as the contract describes them (P7-T01's operations): `getDashboardOverview` as given;
 * `listMyTasks` with `statusCategory` (repeated = OR), `dueSoon=true` (the task's own `dueSoon` flag — the server's
 * judgement), the `MyTaskSort` allow list and its default `dueDate,asc` (no date last) → `priority,desc` → `id`, pages;
 * `listOverdueTasks` with `assigneeId` (repeated = OR, no match = empty), `OverdueSort` default `dueDate,asc` → `id`,
 * pages; `listProjects` across workspaces with the default-project lookup of the quick add.
 */
export function installDashboard(api: FakeApi, options: FakeDashboardOptions = {}): FakeDashboard {
  const state: FakeDashboard = {
    overview: options.overview ?? dashboardOverview(),
    myTasks: [...(options.myTasks ?? [])],
    overdue: [...(options.overdue ?? [])],
    projects: [...(options.projects ?? [])],
    defaultProject: options.defaultProject ?? null,
    overviewFailure: null,
  };

  api.on('GET', '/dashboard/overview', () => state.overviewFailure?.clone() ?? json(state.overview));

  api.on('GET', '/dashboard/my-tasks', (call) => {
    const refused = checkPaging(call.query, MY_TASK_SORT);
    if (refused) {
      return refused;
    }
    const categories = call.query.getAll('statusCategory');
    const dueSoon = call.query.get('dueSoon') === 'true';
    const sort = call.query.getAll('sort');
    const matching = state.myTasks
      .filter((task) => categories.length === 0 || categories.includes(task.status.category))
      .filter((task) => !dueSoon || task.dueSoon)
      .sort(comparator(sort.length > 0 ? sort : ['dueDate,asc', 'priority,desc']));
    return json(page(matching, call.query));
  });

  api.on('GET', '/dashboard/overdue', (call) => {
    const refused = checkPaging(call.query, OVERDUE_SORT);
    if (refused) {
      return refused;
    }
    const assignees = call.query.getAll('assigneeId');
    const sort = call.query.getAll('sort');
    const matching = state.overdue
      .filter((task) => assignees.length === 0 || (task.assigneeId !== null && assignees.includes(task.assigneeId)))
      .sort(comparator(sort.length > 0 ? sort : ['dueDate,asc']));
    return json(page(matching, call.query));
  });

  api.on('GET', '/projects', (call) => {
    if (isDefaultProjectLookup(call)) {
      return json(projectPage(state.defaultProject ? [state.defaultProject] : []));
    }
    const number = Number(call.query.get('page') ?? '0');
    const size = Number(call.query.get('size') ?? '20');
    return json(
      projectPage(state.projects.slice(number * size, number * size + size), {
        page: number,
        size,
        totalElements: state.projects.length,
        totalPages: Math.ceil(state.projects.length / size),
      }),
    );
  });

  return state;
}

/**
 * Screens that only pass by the dashboard (sign-in lands there, the home link leads there) answer its requests with
 * nothing to show — the requests are still made and answered, so no test reaches an unmocked endpoint. Install it
 * before a test's own `GET /projects` handler: the later registration answers.
 */
export function installEmptyDashboard(api: FakeApi): FakeDashboard {
  return installDashboard(api);
}
