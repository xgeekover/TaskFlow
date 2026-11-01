import type { components } from '@/api/generated/schema';

import { type ApiCall, type FakeApi, json, noContent, problem } from './fake-api';
import type { FakeTasks } from './fake-tasks';
import { PROJECT_ID, task as taskFixture, taskCounts } from './fixtures';

type Milestone = components['schemas']['Milestone'];
type TaskCounts = components['schemas']['TaskCounts'];
type TaskListItem = components['schemas']['TaskListItem'];
type FieldErrorCode = components['schemas']['FieldErrorCode'];

export const MILESTONE_IDS = {
  m1: '0192f5d0-0000-7000-8000-000000000501',
  m2: '0192f5d0-0000-7000-8000-000000000502',
  m3: '0192f5d0-0000-7000-8000-000000000503',
} as const;

const NO_TASKS: TaskCounts = taskCounts({
  total: 0,
  notStarted: 0,
  inProgress: 0,
  done: 0,
  cancelled: 0,
  overdue: 0,
  dueSoon: 0,
  progress: null,
});

/** A milestone of P1 in the contract's shape (open, no linked tasks unless overridden). */
export function milestone(overrides: Partial<Milestone> = {}): Milestone {
  return {
    id: MILESTONE_IDS.m1,
    projectId: PROJECT_ID,
    name: '베타 출시',
    description: null,
    dueDate: '2026-11-20',
    status: 'OPEN',
    taskCounts: NO_TASKS,
    archived: false,
    archivedAt: null,
    version: 0,
    createdAt: '2026-10-25T03:00:00Z',
    updatedAt: '2026-10-25T03:00:00Z',
    ...overrides,
  };
}

export interface FakeMilestones {
  /** Every milestone of the project, archived ones included. */
  milestones: Milestone[];
  byName(name: string): Milestone;
  /** Someone else saved the milestone first: its `version` moves on. */
  bump(name: string): void;
  /** Links a task elsewhere behind the screen's back (a concurrent user). */
  linkBehindTheScenes(taskTitle: string, milestoneName: string): void;
  linkedTitles(name: string): string[];
}

export interface FakeMilestonesOptions {
  tasks: FakeTasks;
  milestones?: Milestone[];
  /** Who I am in the project: MANAGER creates and edits, MEMBER links, VIEWER only reads (D-047). */
  role?: 'MANAGER' | 'MEMBER' | 'VIEWER';
  /** Active milestones allowed (500 in the contract — D-048 A-23); a small one lets a test reach the limit. */
  activeLimit?: number;
}

const NOW = '2026-11-01T03:00:00Z';

function invalid(field: string, code: FieldErrorCode): Response {
  return problem(400, 'VALIDATION_FAILED', { fieldErrors: [{ field, code, message: code }] });
}

/** `taskCounts` of the linked tasks that are not archived (D-015: done ÷ (all − cancelled), `null` when nothing counts). */
function countsOf(tasks: readonly TaskListItem[]): TaskCounts {
  const by = (category: string) => tasks.filter((task) => task.status.category === category).length;
  const done = by('DONE');
  const cancelled = by('CANCELLED');
  const total = tasks.length;
  return {
    total,
    notStarted: by('NOT_STARTED'),
    inProgress: by('IN_PROGRESS'),
    done,
    cancelled,
    overdue: tasks.filter((task) => task.overdue).length,
    dueSoon: tasks.filter((task) => task.dueSoon).length,
    progress: total - cancelled === 0 ? null : done / (total - cancelled),
  };
}

/**
 * The seven milestone operations of the contract (Phase 5) over the tasks of `installTasks`, with the documented
 * rules and order (D-065): roles (MANAGER writes milestones, MEMBER and above link), `version` checks (409 with
 * `currentVersion`), archived milestone 409, link checks 422 `TASK_NOT_IN_PROJECT` → 409 `TASK_ARCHIVED` → 409
 * `TASK_ALREADY_IN_MILESTONE` (all or nothing, idempotent for this milestone, no `fieldErrors`), the active limit (422),
 * and `TaskSummary.milestone` of the tasks kept in step — so `listTasks?milestoneId=` shows the links. `GET /tasks/:id`
 * answers from the same tasks (the screens read tasks again after a 409).
 */
export function installMilestones(api: FakeApi, options: FakeMilestonesOptions): FakeMilestones {
  const { tasks } = options;
  const role = options.role ?? 'MANAGER';
  const activeLimit = options.activeLimit ?? 500;
  let created = 0;
  const state: FakeMilestones = {
    milestones: (options.milestones ?? []).map((item) => ({ ...item })),
    byName(name) {
      const found = state.milestones.find((item) => item.name === name);
      if (!found) {
        throw new Error(`No milestone ${name}`);
      }
      return found;
    },
    bump(name) {
      state.byName(name).version += 1;
    },
    linkBehindTheScenes(taskTitle, milestoneName) {
      const target = state.byName(milestoneName);
      tasks.byTitle(taskTitle).milestone = { id: target.id, name: target.name };
    },
    linkedTitles(name) {
      const id = state.byName(name).id;
      return tasks.tasks.filter((task) => task.milestone?.id === id).map((task) => task.title);
    },
  };
  const find = (id: string) => state.milestones.find((item) => item.id === id);
  const withCounts = (item: Milestone): Milestone => ({
    ...item,
    taskCounts: countsOf(tasks.tasks.filter((task) => !task.archived && task.milestone?.id === item.id)),
  });
  const active = () => state.milestones.filter((item) => !item.archived);
  const forbidden = (needed: 'MANAGER' | 'MEMBER') =>
    needed === 'MANAGER' ? role !== 'MANAGER' : role === 'VIEWER';

  api.on('GET', '/projects/:projectId/milestones', (call: ApiCall) => {
    const archived = call.query.get('archived') === 'true';
    const items = state.milestones
      .filter((item) => item.archived === archived)
      .sort((a, b) => (a.dueDate === b.dueDate ? (a.id < b.id ? -1 : 1) : a.dueDate < b.dueDate ? -1 : 1))
      .map(withCounts);
    return json({ items });
  });

  api.on('POST', '/projects/:projectId/milestones', (call: ApiCall) => {
    const body = (call.body ?? {}) as Record<string, unknown>;
    if ('status' in body) {
      return invalid('status', 'UNKNOWN_FIELD');
    }
    if (typeof body['name'] !== 'string' || body['name'].trim() === '') {
      return invalid('name', 'REQUIRED');
    }
    if (typeof body['dueDate'] !== 'string') {
      return invalid('dueDate', 'REQUIRED');
    }
    if (forbidden('MANAGER')) {
      return problem(403, 'ACCESS_DENIED');
    }
    if (active().length >= activeLimit) {
      return problem(422, 'LIMIT_EXCEEDED');
    }
    created += 1;
    const item = milestone({
      id: `0192f5d0-0000-7000-8000-${String(600 + created).padStart(12, '0')}`,
      name: body['name'],
      dueDate: body['dueDate'],
      description: typeof body['description'] === 'string' ? body['description'] : null,
      createdAt: NOW,
      updatedAt: NOW,
    });
    state.milestones.push(item);
    return json(withCounts(item), 201);
  });

  api.on('PATCH', '/milestones/:milestoneId', (call: ApiCall, { milestoneId = '' }) => {
    const item = find(milestoneId);
    if (!item) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    if (forbidden('MANAGER')) {
      return problem(403, 'ACCESS_DENIED');
    }
    if (item.archived) {
      return problem(409, 'MILESTONE_ARCHIVED');
    }
    const body = call.body as Partial<Milestone> & { version: number };
    if (body.version !== item.version) {
      return problem(409, 'VERSION_CONFLICT', { currentVersion: item.version });
    }
    Object.assign(item, {
      ...(body.name === undefined ? {} : { name: body.name }),
      ...(body.dueDate === undefined ? {} : { dueDate: body.dueDate }),
      ...(body.description === undefined ? {} : { description: body.description }),
      ...(body.status === undefined ? {} : { status: body.status }),
      version: item.version + 1,
      updatedAt: NOW,
    });
    for (const task of tasks.tasks) {
      if (task.milestone?.id === item.id) {
        task.milestone = { id: item.id, name: item.name };
      }
    }
    return json(withCounts(item));
  });

  for (const action of ['archive', 'restore'] as const) {
    api.on('POST', `/milestones/:milestoneId/${action}`, (call: ApiCall, { milestoneId = '' }) => {
      const item = find(milestoneId);
      if (!item) {
        return problem(404, 'RESOURCE_NOT_FOUND');
      }
      if (forbidden('MANAGER')) {
        return problem(403, 'ACCESS_DENIED');
      }
      if ((call.body as { version: number }).version !== item.version) {
        return problem(409, 'VERSION_CONFLICT', { currentVersion: item.version });
      }
      const archive = action === 'archive';
      if (item.archived !== archive) {
        if (!archive && active().length >= activeLimit) {
          return problem(422, 'LIMIT_EXCEEDED');
        }
        Object.assign(item, {
          archived: archive,
          archivedAt: archive ? NOW : null,
          version: item.version + 1,
          updatedAt: NOW,
        });
      }
      return json(withCounts(item));
    });
  }

  api.on('POST', '/milestones/:milestoneId/tasks', (call: ApiCall, { milestoneId = '' }) => {
    const item = find(milestoneId);
    if (!item) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    if (forbidden('MEMBER')) {
      return problem(403, 'ACCESS_DENIED');
    }
    if (item.archived) {
      return problem(409, 'MILESTONE_ARCHIVED');
    }
    const ids = (call.body as { taskIds: string[] }).taskIds;
    if (new Set(ids).size !== ids.length) {
      return invalid('taskIds', 'DUPLICATE');
    }
    const chosen = ids.map((id) => tasks.tasks.find((task) => task.id === id));
    if (chosen.some((task) => task === undefined)) {
      return problem(422, 'TASK_NOT_IN_PROJECT');
    }
    const found = chosen.filter((task): task is TaskListItem => task !== undefined);
    if (found.some((task) => task.archived)) {
      return problem(409, 'TASK_ARCHIVED');
    }
    if (found.some((task) => task.milestone !== null && task.milestone.id !== item.id)) {
      return problem(409, 'TASK_ALREADY_IN_MILESTONE');
    }
    for (const task of found) {
      task.milestone = { id: item.id, name: item.name };
    }
    return json(withCounts(item));
  });

  api.on('DELETE', '/milestones/:milestoneId/tasks/:taskId', (_call: ApiCall, { milestoneId = '', taskId = '' }) => {
    const item = find(milestoneId);
    if (!item) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    if (forbidden('MEMBER')) {
      return problem(403, 'ACCESS_DENIED');
    }
    const task = tasks.tasks.find((candidate) => candidate.id === taskId);
    if (!task || task.milestone?.id !== item.id) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    if (task.archived) {
      return problem(409, 'TASK_ARCHIVED');
    }
    task.milestone = null;
    return noContent();
  });

  api.on('GET', '/tasks/:taskId', (_call: ApiCall, { taskId = '' }) => {
    const task = tasks.tasks.find((candidate) => candidate.id === taskId);
    return task ? json(taskFixture({ ...task })) : problem(404, 'RESOURCE_NOT_FOUND');
  });

  return state;
}
