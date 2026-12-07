import { QueryClient } from '@tanstack/react-query';
import { describe, expect, it } from 'vitest';

import { refreshComments } from '@/features/comments/api';
import { projectKeys } from '@/features/projects/keys';
import { refreshTaskViews } from '@/features/tasks/api';
import { NO_VIEW_FILTERS, taskKeys, taskListParams } from '@/features/tasks/keys';

const PROJECT_ID = '0192f5d0-0000-7000-8000-0000000000d1';
const TASK_ID = '0192f5d0-0000-7000-8000-0000000000f1';
const OTHER_TASK_ID = '0192f5d0-0000-7000-8000-0000000000f2';
const THREAD_ID = '0192f5d0-0000-7000-8000-0000000000c1';

/** Every kind of task projection the app keys (D-064), one of each. */
const PROJECTIONS = {
  list: taskKeys.projectList(PROJECT_ID, taskListParams()),
  board: taskKeys.board(PROJECT_ID, { ...NO_VIEW_FILTERS, sort: [] }),
  timeline: taskKeys.timeline(PROJECT_ID, NO_VIEW_FILTERS),
  // WBS-09/WBS-10: the list's task tree — a tree move refreshes it like every other view.
  tree: taskKeys.tree(PROJECT_ID, { ...NO_VIEW_FILTERS, statusIds: [], dueAfter: null, dueBefore: null }),
  ownDetail: taskKeys.detail(TASK_ID),
  ownDependencies: taskKeys.dependencies(TASK_ID),
  otherDetail: taskKeys.detail(OTHER_TASK_ID),
  otherDependencies: taskKeys.dependencies(OTHER_TASK_ID),
  // P6-T04: the collaboration data of a task lives below its detail too.
  ownComments: taskKeys.commentPage(TASK_ID, 0),
  // P6-FIX-F2: every reply of an opened thread (D-080), below the task's comments.
  ownReplies: taskKeys.commentReplies(TASK_ID, THREAD_ID),
  ownAttachments: taskKeys.attachments(TASK_ID),
  ownActivities: taskKeys.activityPage(TASK_ID, 0),
};

function seeded(): QueryClient {
  const queryClient = new QueryClient();
  for (const key of Object.values(PROJECTIONS)) {
    queryClient.setQueryData(key, { seeded: true });
  }
  queryClient.setQueryData(projectKeys.detail(PROJECT_ID), { seeded: true });
  queryClient.setQueryData(projectKeys.milestones(PROJECT_ID), { seeded: true });
  queryClient.setQueryData(projectKeys.members(PROJECT_ID), { seeded: true });
  return queryClient;
}

function invalidated(queryClient: QueryClient, key: readonly unknown[]): boolean | undefined {
  return queryClient.getQueryState(key)?.isInvalidated;
}

describe('task query keys (D-064: one root for every task projection)', () => {
  it('keeps lists, boards, timelines, trees, details and dependency lists under taskKeys.all', () => {
    for (const [name, key] of Object.entries(PROJECTIONS)) {
      expect(key.slice(0, taskKeys.all.length), name).toEqual([...taskKeys.all]);
    }
  });

  it('keeps a task\'s comments, attachments and activities below that task\'s detail', () => {
    const detail = taskKeys.detail(TASK_ID);
    for (const key of [
      PROJECTIONS.ownComments,
      PROJECTIONS.ownReplies,
      PROJECTIONS.ownAttachments,
      PROJECTIONS.ownActivities,
    ]) {
      expect(key.slice(0, detail.length)).toEqual([...detail]);
    }
    expect(taskKeys.commentPage(TASK_ID, 1)).not.toEqual(taskKeys.commentPage(TASK_ID, 0));
  });

  it('reloads the opened threads with the comment pages after a comment write, and nothing else (D-080)', async () => {
    const queryClient = seeded();
    const comments = taskKeys.comments(TASK_ID);
    expect(PROJECTIONS.ownReplies.slice(0, comments.length)).toEqual([...comments]);
    expect(taskKeys.commentReplies(TASK_ID, 'a')).not.toEqual(taskKeys.commentReplies(TASK_ID, 'b'));

    await refreshComments(queryClient, TASK_ID);

    expect(invalidated(queryClient, PROJECTIONS.ownComments)).toBe(true);
    expect(invalidated(queryClient, PROJECTIONS.ownReplies)).toBe(true);
    expect(invalidated(queryClient, PROJECTIONS.ownAttachments)).toBe(false);
    expect(invalidated(queryClient, PROJECTIONS.ownDetail)).toBe(false);
    expect(invalidated(queryClient, PROJECTIONS.otherDetail)).toBe(false);
  });

  it('gives equal list states one key, whatever was left to the defaults', () => {
    expect(taskKeys.projectList(PROJECT_ID, taskListParams({ archived: false, page: 0 }))).toEqual(
      taskKeys.projectList(PROJECT_ID, taskListParams()),
    );
  });

  it('after a task write refreshes every projection and the project counts, but not the detail just saved', async () => {
    const queryClient = seeded();

    await refreshTaskViews(queryClient, { id: TASK_ID, projectId: PROJECT_ID });

    expect(invalidated(queryClient, PROJECTIONS.list)).toBe(true);
    expect(invalidated(queryClient, PROJECTIONS.board)).toBe(true);
    expect(invalidated(queryClient, PROJECTIONS.timeline)).toBe(true);
    expect(invalidated(queryClient, PROJECTIONS.tree)).toBe(true);
    expect(invalidated(queryClient, PROJECTIONS.otherDetail)).toBe(true);
    expect(invalidated(queryClient, PROJECTIONS.otherDependencies)).toBe(true);
    expect(invalidated(queryClient, PROJECTIONS.ownDependencies)).toBe(true);
    // A task write adds to its activity history (FR-281): the history reloads with the views.
    expect(invalidated(queryClient, PROJECTIONS.ownActivities)).toBe(true);
    // Everything below the task's detail goes along, an opened thread too (D-075 — the cost is accepted).
    expect(invalidated(queryClient, PROJECTIONS.ownReplies)).toBe(true);
    expect(invalidated(queryClient, projectKeys.detail(PROJECT_ID))).toBe(true);
    expect(invalidated(queryClient, projectKeys.milestones(PROJECT_ID))).toBe(true);
    // The response is already in the detail; members, statuses and the like do not depend on task writes.
    expect(invalidated(queryClient, PROJECTIONS.ownDetail)).toBe(false);
    expect(invalidated(queryClient, projectKeys.members(PROJECT_ID))).toBe(false);
  });

  it('refreshes the written task too when its detail was not filled from a response', async () => {
    const queryClient = seeded();

    await refreshTaskViews(queryClient, { id: TASK_ID, projectId: PROJECT_ID }, { keepDetail: false });

    expect(invalidated(queryClient, PROJECTIONS.ownDetail)).toBe(true);
  });
});
