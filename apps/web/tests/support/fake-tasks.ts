import type { components } from '@/api/generated/schema';

import { type ApiCall, type FakeApi, json, problem } from './fake-api';
import { PROJECT_ID, task as taskFixture, workflowStatuses } from './fixtures';

type TaskListItem = components['schemas']['TaskListItem'];
type TaskListItemPage = components['schemas']['TaskListItemPage'];
type TaskTree = components['schemas']['TaskTree'];
type TaskTreeNode = components['schemas']['TaskTreeNode'];
type Task = components['schemas']['Task'];
type Board = components['schemas']['Board'];
type StatusRef = components['schemas']['StatusRef'];
type WorkflowStatus = components['schemas']['WorkflowStatus'];
type WorkflowTransition = components['schemas']['WorkflowTransition'];
type Priority = components['schemas']['Priority'];
type FieldErrorCode = components['schemas']['FieldErrorCode'];
type ChangeTaskStatusRequest = components['schemas']['ChangeTaskStatusRequest'];
type MoveTaskRequest = components['schemas']['MoveTaskRequest'];

const NOW = '2026-11-01T03:00:00Z';
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const DATE = /^\d{4}-\d{2}-\d{2}$/;
const PRIORITIES: readonly Priority[] = ['NONE', 'LOW', 'MEDIUM', 'HIGH', 'URGENT'];
const LIST_SORT = new Set(['title', 'priority', 'status', 'startDate', 'dueDate', 'createdAt', 'updatedAt']);
const BOARD_SORT = new Set(['title', 'priority', 'startDate', 'dueDate', 'createdAt', 'updatedAt']);

export interface FakeTasksOptions {
  projectId?: string;
  /** Every task of the project, archived ones included. */
  tasks?: TaskListItem[];
  /** The project's active statuses (board columns), in board order. */
  statuses?: WorkflowStatus[];
  enforceTransitions?: boolean;
  transitions?: WorkflowTransition[];
  /** The board's response limit (2,000 in the contract — D-011); a small one lets a test see `truncated`. */
  boardLimit?: number;
  /** The tree's response limit (2,000 in the contract — D-130), context rows counted; small to see `truncated`. */
  treeLimit?: number;
  /** Status changes are refused with 403 `ACCESS_DENIED` (a viewer, or a role that changed meanwhile). */
  denyWrites?: boolean;
}

/** The fake server's tasks of one project; tests read and change it to check what the screens asked for. */
export interface FakeTasks {
  tasks: TaskListItem[];
  statuses: WorkflowStatus[];
  config: { enforceTransitions: boolean; transitions: WorkflowTransition[] };
  denyWrites: boolean;
  byTitle(title: string): TaskListItem;
  /** Someone else saved the task meanwhile: its `version` moves on, so a change with the old one is 409. */
  touch(title: string, changes?: Partial<TaskListItem>): void;
  /** Holds every status change and move until the returned function is called (to see the screen before the answer). */
  hold(): () => void;
}

function invalid(field: string, code: FieldErrorCode): Response {
  return problem(400, 'VALIDATION_FAILED', { fieldErrors: [{ field, code, message: code }] });
}

/** The query checks of `listTasks`/`getBoard` (P5-T01's controllers): the 400s the screens must cope with. */
function checkQuery(query: URLSearchParams, sortFields: ReadonlySet<string>): Response | null {
  for (const name of ['statusId', 'assigneeId']) {
    const values = query.getAll(name);
    if (values.length > 50) {
      return invalid(name, 'TOO_LONG');
    }
    if (values.some((value) => !UUID.test(value))) {
      return invalid(name, 'INVALID_FORMAT');
    }
    if (new Set(values).size !== values.length) {
      return invalid(name, 'DUPLICATE');
    }
  }
  const priorities = query.getAll('priority');
  if (priorities.some((value) => !PRIORITIES.some((priority) => priority === value))) {
    return invalid('priority', 'INVALID_VALUE');
  }
  if (new Set(priorities).size !== priorities.length) {
    return invalid('priority', 'DUPLICATE');
  }
  for (const name of ['dueBefore', 'dueAfter']) {
    const value = query.get(name);
    if (value !== null && !DATE.test(value)) {
      return invalid(name, 'INVALID_FORMAT');
    }
  }
  const q = query.get('q');
  if (q !== null && (Array.from(q).length < 1 || Array.from(q).length > 100)) {
    return invalid('q', q === '' ? 'TOO_SHORT' : 'TOO_LONG');
  }
  const rootTaskId = query.get('rootTaskId');
  if (rootTaskId !== null && !UUID.test(rootTaskId)) {
    return invalid('rootTaskId', 'INVALID_FORMAT');
  }
  const leafOnly = query.get('leafOnly');
  if (leafOnly !== null && leafOnly !== 'true' && leafOnly !== 'false') {
    return invalid('leafOnly', 'INVALID_FORMAT');
  }
  const sort = query.getAll('sort');
  if (sort.length > 3) {
    return invalid('sort', 'TOO_LONG');
  }
  if (sort.some((item) => !/^[A-Za-z]+(,(asc|desc))?$/.test(item) || !sortFields.has(item.split(',')[0] ?? ''))) {
    return invalid('sort', 'INVALID_VALUE');
  }
  const size = query.get('size');
  if (size !== null && (Number(size) < 1 || Number(size) > 100)) {
    return invalid('size', 'OUT_OF_RANGE');
  }
  return null;
}

/**
 * The hierarchy filters (D-131): `rootTaskId` — that active task and its active subtree (an unknown or archived one,
 * and any archived task, matches nothing); `leafOnly=true` — no active child.
 */
function matchesHierarchy(task: TaskListItem, query: URLSearchParams, tasks: readonly TaskListItem[]): boolean {
  const rootTaskId = query.get('rootTaskId');
  if (rootTaskId !== null) {
    let current: TaskListItem | undefined = task.archived ? undefined : task;
    const seen = new Set<string>();
    while (current && current.id !== rootTaskId && !seen.has(current.id)) {
      seen.add(current.id);
      const parentId = current.parentTaskId;
      current = parentId === null ? undefined : tasks.find((other) => other.id === parentId && !other.archived);
    }
    if (!current) {
      return false;
    }
  }
  return query.get('leafOnly') !== 'true' || !tasks.some((other) => other.parentTaskId === task.id && !other.archived);
}

/**
 * The shared filters (assignee with "unassigned", priority, title, milestone, top-level node, leaf-only) — the same in
 * the list, the board and the tree.
 */
function matchesViewFilters(task: TaskListItem, query: URLSearchParams, tasks: readonly TaskListItem[]): boolean {
  if (!matchesHierarchy(task, query, tasks)) {
    return false;
  }
  const assignees = query.getAll('assigneeId');
  const unassigned = query.get('unassigned') === 'true';
  if (assignees.length > 0 || unassigned) {
    const byAssignee = task.assigneeId !== null && assignees.includes(task.assigneeId);
    if (!byAssignee && !(unassigned && task.assigneeId === null)) {
      return false;
    }
  }
  const priorities = query.getAll('priority');
  if (priorities.length > 0 && !priorities.includes(task.priority)) {
    return false;
  }
  const q = query.get('q');
  if (q !== null && !task.title.toLowerCase().includes(q.toLowerCase())) {
    return false;
  }
  const milestoneId = query.get('milestoneId');
  return milestoneId === null || task.milestone?.id === milestoneId;
}

function matchesList(task: TaskListItem, query: URLSearchParams, tasks: readonly TaskListItem[]): boolean {
  if (task.archived !== (query.get('archived') === 'true')) {
    return false;
  }
  const statuses = query.getAll('statusId');
  if (statuses.length > 0 && !statuses.includes(task.statusId)) {
    return false;
  }
  const dueAfter = query.get('dueAfter');
  const dueBefore = query.get('dueBefore');
  if (dueAfter !== null && (task.dueDate === null || task.dueDate < dueAfter)) {
    return false;
  }
  if (dueBefore !== null && (task.dueDate === null || task.dueDate > dueBefore)) {
    return false;
  }
  return matchesViewFilters(task, query, tasks);
}

/**
 * `getTaskTree` (D-131): the active tasks in WBS pre-order — siblings in the order of `tasks` — with `depth`, `wbsCode`
 * and `subtaskCount` worked out from the parent links; with filters, the matching tasks plus their ancestors
 * (`matched=false`); cut after `limit` nodes in pre-order (`truncated`).
 */
function taskTree(tasks: readonly TaskListItem[], query: URLSearchParams, projectId: string, limit: number): TaskTree {
  const active = tasks.filter((task) => !task.archived);
  const children = new Map<string | null, TaskListItem[]>();
  const ids = new Set(active.map((task) => task.id));
  for (const task of active) {
    const parent = task.parentTaskId !== null && ids.has(task.parentTaskId) ? task.parentTaskId : null;
    children.set(parent, [...(children.get(parent) ?? []), task]);
  }
  const ordered: { task: TaskListItem; depth: number; wbsCode: string; parents: string[] }[] = [];
  const walk = (parent: string | null, depth: number, prefix: string, parents: string[]) => {
    (children.get(parent) ?? []).forEach((task, index) => {
      const wbsCode = prefix === '' ? String(index + 1) : `${prefix}.${index + 1}`;
      ordered.push({ task, depth, wbsCode, parents });
      walk(task.id, depth + 1, wbsCode, [...parents, task.id]);
    });
  };
  walk(null, 0, '', []);
  const filters = ['statusId', 'assigneeId', 'unassigned', 'priority', 'dueAfter', 'dueBefore', 'q', 'milestoneId'];
  const filtered =
    filters.some((name) => query.has(name)) || query.has('rootTaskId') || query.get('leafOnly') === 'true';
  const matching = new Set(ordered.filter(({ task }) => matchesList(task, query, tasks)).map(({ task }) => task.id));
  const shown = new Set(matching);
  for (const { task, parents } of ordered) {
    if (matching.has(task.id)) {
      parents.forEach((id) => shown.add(id));
    }
  }
  const nodes: TaskTreeNode[] = ordered
    .filter(({ task }) => !filtered || shown.has(task.id))
    .map(({ task, depth, wbsCode }) => ({
      ...task,
      depth,
      wbsCode,
      subtaskCount: children.get(task.id)?.length ?? 0,
      matched: !filtered || matching.has(task.id),
    }));
  return { projectId, today: '2026-11-01', nodes: nodes.slice(0, limit), truncated: nodes.length > limit };
}

/** `sort` keys → comparator: missing dates last in either direction, `id` last in the direction of the last key. */
function comparator(
  sort: readonly string[],
  statusPosition: (statusId: string) => number,
): (a: TaskListItem, b: TaskListItem) => number {
  const keys = sort.map((item) => {
    const [field = '', direction] = item.split(',');
    return { field, descending: direction === 'desc' };
  });
  const rank = (priority: Priority) => PRIORITIES.indexOf(priority);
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
        order = rank(a.priority) - rank(b.priority);
      } else if (field === 'status') {
        order = statusPosition(a.statusId) - statusPosition(b.statusId);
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

function statusRefOf(status: WorkflowStatus): StatusRef {
  return { id: status.id, category: status.category, nameKo: status.nameKo, nameEn: status.nameEn, color: status.color };
}

/**
 * `listTasks`, `getBoard` and `changeTaskStatus` of one project as an in-memory server with the contract's rules
 * (P5-T01): the query checks (400 with the parameter as `field`), filters (AND across, OR within, `unassigned` OR'ed
 * with the assignees), the allowed sorts with `id` last, pages; board columns in status order with the FR-065 card
 * order, the response limit (`truncated`, actual `taskCount`) and the transition rules; status changes with the checks
 * in the documented order (403 → 409 archived → 409 version → 422 status → same status 200 → 422 transition).
 */
export function installTasks(api: FakeApi, options: FakeTasksOptions = {}): FakeTasks {
  const projectId = options.projectId ?? PROJECT_ID;
  let gate: Promise<void> | null = null;
  const state: FakeTasks = {
    tasks: (options.tasks ?? []).map((task) => ({ ...task })),
    statuses: (options.statuses ?? workflowStatuses(projectId)).map((status) => ({ ...status })),
    config: { enforceTransitions: options.enforceTransitions ?? false, transitions: options.transitions ?? [] },
    denyWrites: options.denyWrites ?? false,
    byTitle(title) {
      const found = state.tasks.find((task) => task.title === title);
      if (!found) {
        throw new Error(`No task ${title}`);
      }
      return found;
    },
    touch(title, changes = {}) {
      const found = state.byTitle(title);
      Object.assign(found, changes, { version: found.version + 1, updatedAt: NOW });
    },
    hold() {
      let release: () => void = () => undefined;
      gate = new Promise((resolve) => {
        release = () => {
          gate = null;
          resolve();
        };
      });
      return release;
    },
  };
  const position = (statusId: string) => state.statuses.findIndex((status) => status.id === statusId);

  api.on('GET', '/projects/:projectId/tasks', (call: ApiCall) => {
    const refused = checkQuery(call.query, LIST_SORT);
    if (refused) {
      return refused;
    }
    const sort = call.query.getAll('sort');
    const page = Number(call.query.get('page') ?? '0');
    const size = Number(call.query.get('size') ?? '20');
    const matching = state.tasks
      .filter((task) => matchesList(task, call.query, state.tasks))
      .sort(comparator(sort.length > 0 ? sort : ['createdAt,desc'], position));
    const body: TaskListItemPage = {
      items: matching.slice(page * size, page * size + size),
      page,
      size,
      totalElements: matching.length,
      totalPages: Math.ceil(matching.length / size),
    };
    return json(body);
  });

  api.on('GET', '/projects/:projectId/task-tree', (call: ApiCall) => {
    const refused = checkQuery(call.query, LIST_SORT);
    if (refused) {
      return refused;
    }
    return json(taskTree(state.tasks, call.query, projectId, options.treeLimit ?? 2000));
  });

  api.on('GET', '/projects/:projectId/board', (call: ApiCall) => {
    const refused = checkQuery(call.query, BOARD_SORT);
    if (refused) {
      return refused;
    }
    const sort = call.query.getAll('sort');
    const order = comparator(sort.length > 0 ? sort : ['priority,desc', 'dueDate,asc', 'createdAt,asc'], position);
    const limit = options.boardLimit ?? 2000;
    let room = limit;
    let total = 0;
    const columns = state.statuses.map((status) => {
      const tasks = state.tasks
        .filter(
          (task) =>
            !task.archived && task.statusId === status.id && matchesViewFilters(task, call.query, state.tasks),
        )
        .sort(order);
      total += tasks.length;
      const shown = tasks.slice(0, Math.max(room, 0));
      room -= shown.length;
      return {
        status: statusRefOf(status),
        isDefault: status.isDefault,
        taskCount: tasks.length,
        tasks: shown,
      };
    });
    const body: Board = {
      projectId,
      enforceTransitions: state.config.enforceTransitions,
      transitions: state.config.transitions,
      columns,
      truncated: total > limit,
    };
    return json(body);
  });

  api.on('PATCH', '/tasks/:taskId/status', async (call: ApiCall, { taskId = '' }) => {
    if (gate) {
      await gate;
    }
    const body = call.body as Partial<ChangeTaskStatusRequest> | null;
    if (typeof body?.version !== 'number') {
      return invalid('version', 'REQUIRED');
    }
    if (typeof body.statusId !== 'string' || !UUID.test(body.statusId)) {
      return invalid('statusId', 'INVALID_FORMAT');
    }
    const found = state.tasks.find((task) => task.id === taskId);
    if (!found) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    if (state.denyWrites) {
      return problem(403, 'ACCESS_DENIED');
    }
    if (found.archived) {
      return problem(409, 'TASK_ARCHIVED');
    }
    if (body.version !== found.version) {
      return problem(409, 'VERSION_CONFLICT', { currentVersion: found.version });
    }
    const target = state.statuses.find((status) => status.id === body.statusId && !status.archived);
    if (!target) {
      return problem(422, 'INVALID_STATUS');
    }
    if (target.id !== found.statusId) {
      const allowed = state.config.transitions.some(
        (transition) => transition.fromStatusId === found.statusId && transition.toStatusId === target.id,
      );
      if (state.config.enforceTransitions && !allowed) {
        return problem(422, 'TRANSITION_NOT_ALLOWED');
      }
      const closed = target.category === 'DONE' || target.category === 'CANCELLED';
      Object.assign(found, {
        statusId: target.id,
        status: statusRefOf(target),
        completedAt: target.category === 'DONE' ? NOW : null,
        version: found.version + 1,
        updatedAt: NOW,
        ...(closed ? { overdue: false, dueSoon: false } : {}),
      });
    }
    const { customFieldValues, ...summary } = found;
    const response: Task = taskFixture({ ...summary, customFieldValues });
    return json(response);
  });

  /**
   * `moveTask` (D-131) with the contract's checks in their order — 400 → 404 → 403 → ownership (422) → 409 archived →
   * 409 version → tree rules (422 `INVALID_PARENT_TASK`: under itself or a descendant, past level 5, an `afterTaskId`
   * that is not a live child of the new parent) → 409 `PARENT_ARCHIVED` → same place (200, nothing changes). The task
   * goes right after `afterTaskId` among its new siblings (first for null) and the summaries' dates are rolled up
   * again (D-129).
   */
  api.on('POST', '/tasks/:taskId/move', async (call: ApiCall, { taskId = '' }) => {
    if (gate) {
      await gate;
    }
    const body = call.body as Partial<MoveTaskRequest> | null;
    if (typeof body?.version !== 'number') {
      return invalid('version', 'REQUIRED');
    }
    if (body.parentTaskId === undefined) {
      return invalid('parentTaskId', 'REQUIRED');
    }
    if (body.afterTaskId === undefined) {
      return invalid('afterTaskId', 'REQUIRED');
    }
    const { parentTaskId, afterTaskId } = body;
    const found = state.tasks.find((task) => task.id === taskId);
    if (!found) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    if (state.denyWrites) {
      return problem(403, 'ACCESS_DENIED');
    }
    const byId = (id: string | null) => (id === null ? undefined : state.tasks.find((task) => task.id === id));
    if ((parentTaskId !== null && !byId(parentTaskId)) || (afterTaskId !== null && !byId(afterTaskId))) {
      return problem(422, 'INVALID_PARENT_TASK');
    }
    if (found.archived) {
      return problem(409, 'TASK_ARCHIVED');
    }
    if (body.version !== found.version) {
      return problem(409, 'VERSION_CONFLICT', { currentVersion: found.version });
    }
    const levelOf = (id: string | null): number => {
      let level = 0;
      for (let current = byId(id); current; current = byId(current.parentTaskId)) {
        level += 1;
      }
      return level;
    };
    const heightOf = (id: string): number =>
      1 + Math.max(0, ...state.tasks.filter((task) => task.parentTaskId === id).map((task) => heightOf(task.id)));
    const ancestorsOf = (id: string | null): string[] => {
      const ids: string[] = [];
      for (let current = byId(id); current; current = byId(current.parentTaskId)) {
        ids.push(current.id);
      }
      return ids;
    };
    if (parentTaskId === taskId || ancestorsOf(parentTaskId).includes(taskId)) {
      return problem(422, 'INVALID_PARENT_TASK');
    }
    if (levelOf(parentTaskId) + heightOf(taskId) > 5) {
      return problem(422, 'INVALID_PARENT_TASK');
    }
    const siblings = state.tasks.filter((task) => task.parentTaskId === parentTaskId && !task.archived);
    if (afterTaskId !== null && (afterTaskId === taskId || !siblings.some((task) => task.id === afterTaskId))) {
      return problem(422, 'INVALID_PARENT_TASK', {
        fieldErrors: [{ field: 'afterTaskId', code: 'INVALID_VALUE', message: 'INVALID_VALUE' }],
      });
    }
    const parent = byId(parentTaskId);
    if (parent && parentTaskId !== found.parentTaskId && parent.archived) {
      return problem(409, 'PARENT_ARCHIVED');
    }
    const others = siblings.filter((task) => task.id !== taskId);
    const samePlace =
      found.parentTaskId === parentTaskId && (siblings[siblings.indexOf(found) - 1]?.id ?? null) === afterTaskId;
    if (!samePlace) {
      state.tasks.splice(state.tasks.indexOf(found), 1);
      const anchor = afterTaskId === null ? others[0] : byId(afterTaskId);
      const at = anchor ? state.tasks.indexOf(anchor) + (afterTaskId === null ? 0 : 1) : state.tasks.length;
      state.tasks.splice(at, 0, found);
      Object.assign(found, {
        parentTaskId,
        parentTask: parent
          ? { id: parent.id, title: parent.title, statusCategory: parent.status.category, archived: parent.archived }
          : null,
        version: found.version + 1,
        updatedAt: NOW,
      });
      rollUp(state.tasks);
    }
    const { customFieldValues, ...summary } = found;
    return json(taskFixture({ ...summary, customFieldValues }));
  });

  return state;
}

/**
 * Every summary's dates from its live children (D-129): earliest start and latest due, a one-date child that day. A
 * summary whose dates change is saved like any change — its version goes up (and `updatedAt`), as on the server.
 */
function rollUp(tasks: TaskListItem[]) {
  const children = (id: string) => tasks.filter((task) => task.parentTaskId === id && !task.archived);
  const visit = (task: TaskListItem) => {
    const kids = children(task.id);
    kids.forEach(visit);
    if (kids.length === 0) {
      return;
    }
    const starts = kids.map((kid) => kid.startDate ?? kid.dueDate).filter((date): date is string => date !== null);
    const dues = kids.map((kid) => kid.dueDate ?? kid.startDate).filter((date): date is string => date !== null);
    const startDate = starts.length > 0 ? ([...starts].sort()[0] ?? null) : null;
    const dueDate = dues.length > 0 ? ([...dues].sort().at(-1) ?? null) : null;
    if (startDate !== task.startDate || dueDate !== task.dueDate) {
      Object.assign(task, { startDate, dueDate, version: task.version + 1, updatedAt: NOW });
    }
  };
  tasks.filter((task) => task.parentTaskId === null && !task.archived).forEach(visit);
}
