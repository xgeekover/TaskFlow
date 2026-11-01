import type { components } from '@/api/generated/schema';

import { type FakeApi, json, problem } from './fake-api';
import { PROJECT_ID, task, taskSummary } from './fixtures';

type TaskSummary = components['schemas']['TaskSummary'];
type Timeline = components['schemas']['Timeline'];
type DependencyEdge = components['schemas']['DependencyEdge'];
type Milestone = components['schemas']['Milestone'];
type ChangeTaskScheduleRequest = components['schemas']['ChangeTaskScheduleRequest'];

const assignedIds = new Map<string, string>();

/** Test-only ids of timeline tasks (`timelineTask('A')` …): the same key always gives the same id. */
export function timelineTaskId(key: string): string {
  let id = assignedIds.get(key);
  if (!id) {
    id = `0192f5d0-0000-7000-8000-${(0x700 + assignedIds.size).toString(16).padStart(12, '0')}`;
    assignedIds.set(key, id);
  }
  return id;
}

/** A task of the timeline with dates (both `null` unless given) and a creation time that keeps `key` order. */
export function timelineTask(key: string, overrides: Partial<TaskSummary> = {}): TaskSummary {
  return taskSummary({
    id: timelineTaskId(key),
    title: `업무 ${key}`,
    createdAt: `2026-10-20T00:00:${String(key.charCodeAt(0) % 60).padStart(2, '0')}Z`,
    ...overrides,
  });
}

export function dependencyEdge(predecessor: TaskSummary, successor: TaskSummary): DependencyEdge {
  return {
    id: timelineTaskId(`dep-${predecessor.id}-${successor.id}`),
    type: 'FINISH_TO_START',
    predecessorTaskId: predecessor.id,
    successorTaskId: successor.id,
  };
}

export interface FakeTimeline {
  /** The project's tasks as the server has them (archived ones are never in the timeline). */
  tasks: TaskSummary[];
  dependencies: DependencyEdge[];
  milestones: Milestone[];
  today: string;
  truncated: boolean;
  byKey(key: string): TaskSummary;
  /** Someone else saves the task first: its `version` goes up, so the next change with the old one is a conflict. */
  bump(key: string): void;
  /** The timeline as `getTimeline` answers right now. */
  response(): Timeline;
}

export interface FakeTimelineOptions {
  projectId?: string;
  tasks?: TaskSummary[];
  dependencies?: DependencyEdge[];
  milestones?: Milestone[];
  today?: string;
  truncated?: boolean;
}

/** `startDate` (no date last) → `createdAt` → `id`, as the contract orders `Timeline.tasks`. */
function compareTasks(a: TaskSummary, b: TaskSummary): number {
  if (a.startDate !== b.startDate) {
    if (a.startDate === null) {
      return 1;
    }
    if (b.startDate === null) {
      return -1;
    }
    return a.startDate < b.startDate ? -1 : 1;
  }
  if (a.createdAt !== b.createdAt) {
    return a.createdAt < b.createdAt ? -1 : 1;
  }
  return a.id < b.id ? -1 : a.id > b.id ? 1 : 0;
}

/**
 * `getTimeline` and `changeTaskSchedule` (contract, Phase 5) as an in-memory server with the contract's rules: tasks
 * in their documented order, edges and warnings only between tasks in the response (the ADR-009 §3.3 rule: the
 * successor starts before the predecessor is due), active milestones by due date, `version` checks (409 with
 * `currentVersion`) and 422 `INVALID_SCHEDULE`.
 */
export function installTimeline(api: FakeApi, options: FakeTimelineOptions = {}): FakeTimeline {
  const projectId = options.projectId ?? PROJECT_ID;
  const state: FakeTimeline = {
    tasks: (options.tasks ?? []).map((item) => ({ ...item })),
    dependencies: [...(options.dependencies ?? [])],
    milestones: [...(options.milestones ?? [])],
    today: options.today ?? '2026-11-01',
    truncated: options.truncated ?? false,
    byKey(key) {
      const found = state.tasks.find((item) => item.id === timelineTaskId(key));
      if (!found) {
        throw new Error(`No timeline task ${key}`);
      }
      return found;
    },
    bump(key) {
      state.byKey(key).version += 1;
    },
    response() {
      const tasks = state.tasks.filter((item) => !item.archived).sort(compareTasks);
      const ids = new Set(tasks.map((item) => item.id));
      const byId = new Map(tasks.map((item) => [item.id, item]));
      const dependencies = state.dependencies
        .filter((edge) => ids.has(edge.predecessorTaskId) && ids.has(edge.successorTaskId))
        .sort((a, b) => (a.id < b.id ? -1 : 1));
      const warnings = dependencies.flatMap((edge) => {
        const predecessor = byId.get(edge.predecessorTaskId);
        const successor = byId.get(edge.successorTaskId);
        return predecessor?.dueDate && successor?.startDate && successor.startDate < predecessor.dueDate
          ? [
              {
                type: 'DEPENDENCY_SCHEDULE_CONFLICT' as const,
                dependencyId: edge.id,
                predecessorTaskId: edge.predecessorTaskId,
                successorTaskId: edge.successorTaskId,
              },
            ]
          : [];
      });
      const milestones = state.milestones
        .filter((milestone) => !milestone.archived)
        .sort((a, b) => (a.dueDate === b.dueDate ? (a.id < b.id ? -1 : 1) : a.dueDate < b.dueDate ? -1 : 1));
      return {
        projectId,
        today: state.today,
        tasks: tasks.map((item) => ({ ...item })),
        dependencies,
        milestones,
        warnings,
        truncated: state.truncated,
      };
    },
  };

  api.on('GET', '/projects/:projectId/timeline', () => json(state.response()));

  api.on('PATCH', '/tasks/:taskId/schedule', (call, { taskId = '' }) => {
    const found = state.tasks.find((item) => item.id === taskId);
    if (!found) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    const body = call.body as ChangeTaskScheduleRequest;
    if (body.version !== found.version) {
      return problem(409, 'VERSION_CONFLICT', { currentVersion: found.version });
    }
    if (body.startDate && body.dueDate && body.startDate > body.dueDate) {
      return problem(422, 'INVALID_SCHEDULE');
    }
    if (found.startDate !== body.startDate || found.dueDate !== body.dueDate) {
      found.startDate = body.startDate;
      found.dueDate = body.dueDate;
      found.version += 1;
    }
    return json(task({ ...found }));
  });

  return state;
}
