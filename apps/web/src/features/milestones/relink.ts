import { isApiError } from '@/api/errors';

import { linkMilestoneTasks, type Milestone, unlinkMilestoneTask } from './api';

/** A task the user agreed to move: it is linked to another milestone now and must be unlinked there first. */
export interface TaskToMove {
  taskId: string;
  title: string;
  fromMilestoneId: string;
  fromName: string;
}

export type RelinkOutcome =
  /** Everything is linked; `unlinked` were taken out of their previous milestone on the way. */
  | { kind: 'linked'; milestone: Milestone; unlinked: readonly TaskToMove[] }
  /** One task could not be unlinked: nothing was linked (the ones before it stay unlinked — said so on screen). */
  | { kind: 'unlinkFailed'; error: unknown; task: TaskToMove; unlinked: readonly TaskToMove[] }
  /** The link was refused (all or nothing): nothing was linked, but `unlinked` were taken out of their milestones. */
  | { kind: 'linkFailed'; error: unknown; unlinked: readonly TaskToMove[] };

export interface RelinkOperations {
  link: (milestoneId: string, taskIds: readonly string[]) => Promise<Milestone>;
  unlink: (milestoneId: string, taskId: string) => Promise<void>;
}

const API_OPERATIONS: RelinkOperations = { link: linkMilestoneTasks, unlink: unlinkMilestoneTask };

/**
 * D-047 / D-065: a task is linked to one milestone at most and is never moved silently — the server refuses with 409
 * `TASK_ALREADY_IN_MILESTONE`. Once the user agreed to move the tasks in `moves`, each is unlinked from its current
 * milestone first (404: not linked there any more — nothing to undo), then every task is linked in one request. The
 * two steps are separate requests, so the outcome says exactly what happened when one of them is refused.
 */
export async function relinkTasks(
  milestoneId: string,
  taskIds: readonly string[],
  moves: readonly TaskToMove[],
  operations: RelinkOperations = API_OPERATIONS,
): Promise<RelinkOutcome> {
  const unlinked: TaskToMove[] = [];
  for (const move of moves) {
    try {
      await operations.unlink(move.fromMilestoneId, move.taskId);
      unlinked.push(move);
    } catch (error) {
      if (isApiError(error) && error.status === 404) {
        continue;
      }
      return { kind: 'unlinkFailed', error, task: move, unlinked };
    }
  }
  try {
    const milestone = await operations.link(milestoneId, taskIds);
    return { kind: 'linked', milestone, unlinked };
  } catch (error) {
    return { kind: 'linkFailed', error, unlinked };
  }
}
