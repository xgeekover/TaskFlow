import type { components } from '@/api/generated/schema';

import { type ApiCall, type FakeApi, json, noContent, problem } from './fake-api';
import type { FakeTasks } from './fake-tasks';

type TaskDependency = components['schemas']['TaskDependency'];
type TaskDependencyList = components['schemas']['TaskDependencyList'];
type TaskListItem = components['schemas']['TaskListItem'];
type TaskRef = components['schemas']['TaskRef'];

export const NO_DEPENDENCIES: TaskDependencyList = { predecessors: [], successors: [] };

/**
 * The task screen loads the task's dependencies (SCR-14, P5-T04). Tests about other parts of the screen answer with
 * none — the request is still made and answered, so no test reaches an unmocked endpoint.
 */
export function installNoDependencies(api: FakeApi): void {
  api.on('GET', '/tasks/:taskId/dependencies', json(NO_DEPENDENCIES));
}

export interface Edge {
  id: string;
  predecessorTaskId: string;
  successorTaskId: string;
  createdAt: string;
}

export interface FakeDependencies {
  edges: Edge[];
  /** Predecessor → successor pairs by task title, in creation order. */
  pairs(): string[];
}

export interface FakeDependenciesOptions {
  tasks: FakeTasks;
  /** Initial dependencies as [predecessor title, successor title]. */
  between?: [string, string][];
  role?: 'MANAGER' | 'MEMBER' | 'VIEWER';
  /** Dependencies one task may have, predecessors and successors together (100 in the contract — D-049). */
  limit?: number;
}

const NOW = '2026-11-01T03:00:00Z';

function refOf(task: TaskListItem): TaskRef {
  return { id: task.id, title: task.title, statusCategory: task.status.category, archived: task.archived };
}

/**
 * `listTaskDependencies`, `addTaskDependency` and `removeTaskDependency` (contract, Phase 5) over the tasks of
 * `installTasks`, with the documented order of checks (D-066): 404 path task → 403 (viewer) → 409 archived path task →
 * 422 `TASK_NOT_IN_PROJECT` → 409 archived predecessor → 409 `DEPENDENCY_ALREADY_EXISTS` → 422 `DEPENDENCY_CYCLE` (self
 * loop included, archived tasks' edges counted) → 422 `LIMIT_EXCEEDED`; removal through either end, 404 for another
 * task's dependency; `scheduleConflict` = successor start before predecessor due.
 */
export function installDependencies(api: FakeApi, options: FakeDependenciesOptions): FakeDependencies {
  const { tasks } = options;
  const role = options.role ?? 'MANAGER';
  const limit = options.limit ?? 100;
  let created = 0;
  const byTitle = (title: string) => tasks.byTitle(title);
  const findTask = (id: string) => tasks.tasks.find((task) => task.id === id);
  const nextId = () => {
    created += 1;
    return `0192f5d0-0000-7000-8000-${String(900 + created).padStart(12, '0')}`;
  };
  const state: FakeDependencies = {
    edges: (options.between ?? []).map(([from, to]) => ({
      id: nextId(),
      predecessorTaskId: byTitle(from).id,
      successorTaskId: byTitle(to).id,
      createdAt: NOW,
    })),
    pairs() {
      return state.edges.map(
        (edge) => `${findTask(edge.predecessorTaskId)?.title ?? '?'} → ${findTask(edge.successorTaskId)?.title ?? '?'}`,
      );
    },
  };

  const toDependency = (edge: Edge): TaskDependency | null => {
    const predecessor = findTask(edge.predecessorTaskId);
    const successor = findTask(edge.successorTaskId);
    if (!predecessor || !successor) {
      return null;
    }
    return {
      id: edge.id,
      type: 'FINISH_TO_START',
      predecessorTaskId: predecessor.id,
      successorTaskId: successor.id,
      predecessor: refOf(predecessor),
      successor: refOf(successor),
      scheduleConflict:
        predecessor.dueDate !== null && successor.startDate !== null && successor.startDate < predecessor.dueDate,
      createdAt: edge.createdAt,
    };
  };
  const count = (taskId: string) =>
    state.edges.filter((edge) => edge.predecessorTaskId === taskId || edge.successorTaskId === taskId).length;
  /** Whether `to` can already reach `from` along the edges — then `from → to` would close a cycle. */
  const reaches = (start: string, goal: string): boolean => {
    const seen = new Set<string>();
    const stack = [start];
    while (stack.length > 0) {
      const current = stack.pop() as string;
      if (current === goal) {
        return true;
      }
      if (!seen.has(current)) {
        seen.add(current);
        for (const edge of state.edges) {
          if (edge.predecessorTaskId === current) {
            stack.push(edge.successorTaskId);
          }
        }
      }
    }
    return false;
  };

  api.on('GET', '/tasks/:taskId/dependencies', (_call: ApiCall, { taskId = '' }) => {
    if (!findTask(taskId)) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    const list = (side: 'predecessorTaskId' | 'successorTaskId') =>
      state.edges
        .filter((edge) => edge[side] === taskId)
        .map(toDependency)
        .filter((dependency): dependency is TaskDependency => dependency !== null);
    return json({ predecessors: list('successorTaskId'), successors: list('predecessorTaskId') });
  });

  api.on('POST', '/tasks/:taskId/dependencies', (call: ApiCall, { taskId = '' }) => {
    const successor = findTask(taskId);
    if (!successor) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    if (role === 'VIEWER') {
      return problem(403, 'ACCESS_DENIED');
    }
    if (successor.archived) {
      return problem(409, 'TASK_ARCHIVED');
    }
    const predecessorId = (call.body as { predecessorTaskId: string }).predecessorTaskId;
    const predecessor = findTask(predecessorId);
    if (!predecessor) {
      return problem(422, 'TASK_NOT_IN_PROJECT');
    }
    if (predecessor.archived) {
      return problem(409, 'TASK_ARCHIVED');
    }
    if (state.edges.some((edge) => edge.predecessorTaskId === predecessorId && edge.successorTaskId === taskId)) {
      return problem(409, 'DEPENDENCY_ALREADY_EXISTS');
    }
    if (predecessorId === taskId || reaches(taskId, predecessorId)) {
      return problem(422, 'DEPENDENCY_CYCLE');
    }
    if (count(taskId) >= limit || count(predecessorId) >= limit) {
      return problem(422, 'LIMIT_EXCEEDED');
    }
    const edge: Edge = { id: nextId(), predecessorTaskId: predecessorId, successorTaskId: taskId, createdAt: NOW };
    state.edges.push(edge);
    return json(toDependency(edge), 201);
  });

  api.on('DELETE', '/tasks/:taskId/dependencies/:dependencyId', (_call: ApiCall, { taskId = '', dependencyId = '' }) => {
    if (!findTask(taskId)) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    const edge = state.edges.find(
      (item) => item.id === dependencyId && (item.predecessorTaskId === taskId || item.successorTaskId === taskId),
    );
    if (!edge) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    if (role === 'VIEWER') {
      return problem(403, 'ACCESS_DENIED');
    }
    if (findTask(edge.predecessorTaskId)?.archived || findTask(edge.successorTaskId)?.archived) {
      return problem(409, 'TASK_ARCHIVED');
    }
    state.edges = state.edges.filter((item) => item !== edge);
    return noContent();
  });

  return state;
}
