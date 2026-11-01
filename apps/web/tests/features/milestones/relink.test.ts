import { describe, expect, it, vi } from 'vitest';

import { ApiError, type ErrorCode } from '@/api/errors';
import type { Milestone } from '@/features/milestones/api';
import { relinkTasks, type TaskToMove } from '@/features/milestones/relink';

import { milestone } from '../../support/fake-milestones';

const moveA: TaskToMove = { taskId: 'a', title: 'A', fromMilestoneId: 'm2', fromName: 'M2' };
const moveB: TaskToMove = { taskId: 'b', title: 'B', fromMilestoneId: 'm3', fromName: 'M3' };

function refusal(status: number, code: ErrorCode): ApiError {
  return new ApiError({ status, code });
}

/** Link and unlink operations that record their calls and refuse the ones listed. */
function operations({ unlinkRefusals = {}, linkRefusal }: { unlinkRefusals?: Record<string, ApiError>; linkRefusal?: ApiError } = {}) {
  const calls: string[] = [];
  return {
    calls,
    unlink: vi.fn((milestoneId: string, taskId: string): Promise<void> => {
      calls.push(`unlink ${milestoneId}/${taskId}`);
      const refused = unlinkRefusals[taskId];
      return refused ? Promise.reject(refused) : Promise.resolve();
    }),
    link: vi.fn((milestoneId: string, taskIds: readonly string[]): Promise<Milestone> => {
      calls.push(`link ${milestoneId} ${taskIds.join(',')}`);
      return linkRefusal ? Promise.reject(linkRefusal) : Promise.resolve(milestone());
    }),
  };
}

describe('relinking tasks (D-047: unlink first, then link — never a silent move)', () => {
  it('unlinks each task from its milestone, then links them all in one request', async () => {
    const ops = operations();

    const outcome = await relinkTasks('m1', ['a', 'b', 'c'], [moveA, moveB], ops);

    expect(ops.calls).toEqual(['unlink m2/a', 'unlink m3/b', 'link m1 a,b,c']);
    expect(outcome).toMatchObject({ kind: 'linked', unlinked: [moveA, moveB] });
  });

  it('goes on when a task is no longer linked where it was (404 — nothing to undo)', async () => {
    const ops = operations({ unlinkRefusals: { a: refusal(404, 'RESOURCE_NOT_FOUND') } });

    const outcome = await relinkTasks('m1', ['a', 'b'], [moveA, moveB], ops);

    expect(outcome).toMatchObject({ kind: 'linked', unlinked: [moveB] });
    expect(ops.link).toHaveBeenCalledWith('m1', ['a', 'b']);
  });

  it('stops before linking when an unlink is refused, and says which tasks were already unlinked', async () => {
    const refused = refusal(409, 'TASK_ARCHIVED');
    const ops = operations({ unlinkRefusals: { b: refused } });

    const outcome = await relinkTasks('m1', ['a', 'b'], [moveA, moveB], ops);

    expect(outcome).toEqual({ kind: 'unlinkFailed', error: refused, task: moveB, unlinked: [moveA] });
    expect(ops.link).not.toHaveBeenCalled();
  });

  it('reports a refused link with the tasks unlinked on the way (all or nothing on the server)', async () => {
    const refused = refusal(409, 'TASK_ALREADY_IN_MILESTONE');
    const ops = operations({ linkRefusal: refused });

    const outcome = await relinkTasks('m1', ['a'], [moveA], ops);

    expect(outcome).toEqual({ kind: 'linkFailed', error: refused, unlinked: [moveA] });
  });
});
