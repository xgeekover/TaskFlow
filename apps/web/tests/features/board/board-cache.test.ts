import { describe, expect, it } from 'vitest';

import {
  type Board,
  boardComparator,
  findCard,
  moveCard,
  placeCard,
  restoreCard,
  summaryOf,
} from '@/features/board/board-cache';

import type { Priority } from '@/features/tasks/api';

import { PROJECT_ID, STATUS_IDS, statusRef, task, taskSummary } from '../../support/fixtures';

const T1 = '0192f5d0-0000-7000-8000-000000000501';
const T2 = '0192f5d0-0000-7000-8000-000000000502';
const T3 = '0192f5d0-0000-7000-8000-000000000503';
const T4 = '0192f5d0-0000-7000-8000-000000000504';

/** AC-062's column: (URGENT, 10-27), (URGENT, 10-27, created later), (URGENT, no due date), (LOW, 10-26). */
function card(id: string, title: string, priority: Priority, dueDate: string | null, createdAt: string) {
  return taskSummary({ id, title, priority, dueDate, createdAt });
}

const urgentLate = card(T1, '긴급·10-27', 'URGENT', '2026-10-27', '2026-10-20T00:00:00Z');
const urgentLater = card(T2, '긴급·10-27·나중', 'URGENT', '2026-10-27', '2026-10-21T00:00:00Z');
const urgentNoDue = card(T3, '긴급·마감 없음', 'URGENT', null, '2026-10-19T00:00:00Z');
const lowEarly = card(T4, '낮음·10-26', 'LOW', '2026-10-26', '2026-10-18T00:00:00Z');

function board(todo: ReturnType<typeof taskSummary>[], doing: ReturnType<typeof taskSummary>[] = []): Board {
  return {
    projectId: PROJECT_ID,
    enforceTransitions: false,
    transitions: [],
    truncated: false,
    columns: [
      { status: statusRef('todo'), isDefault: true, taskCount: todo.length, tasks: todo },
      { status: statusRef('doing'), isDefault: false, taskCount: doing.length, tasks: doing },
      { status: statusRef('done'), isDefault: false, taskCount: 0, tasks: [] },
    ],
  };
}

function titles(state: Board, column: number): string[] {
  return state.columns[column]?.tasks.map((card) => card.title) ?? [];
}

describe('the order of cards in a column (FR-065, AC-062)', () => {
  it('is priority high first, then due date soonest first with none last, then oldest first, then id', () => {
    const cards = [lowEarly, urgentNoDue, urgentLater, urgentLate].sort(boardComparator([]));

    expect(cards.map((card) => card.title)).toEqual(['긴급·10-27', '긴급·10-27·나중', '긴급·마감 없음', '낮음·10-26']);
  });

  it('puts a missing date last in either direction and breaks ties by id in the last key\'s direction', () => {
    const descending = [urgentNoDue, lowEarly, urgentLate].sort(boardComparator(['dueDate,desc']));
    expect(descending.map((card) => card.id)).toEqual([T1, T4, T3]);

    const sameDue = [urgentLater, urgentLate].sort(boardComparator(['dueDate,desc']));
    expect(sameDue.map((card) => card.id)).toEqual([T2, T1]);
  });
});

describe('moving a card in the cache (FR-063, FR-348)', () => {
  it('moves it at once to its sorted place in the target column; both counts follow', () => {
    const before = board([urgentLate, lowEarly], [urgentLater, urgentNoDue]);

    const after = moveCard(before, T4, statusRef('doing'), boardComparator([]));

    expect(titles(after, 0)).toEqual(['긴급·10-27']);
    expect(titles(after, 1)).toEqual(['긴급·10-27·나중', '긴급·마감 없음', '낮음·10-26']);
    expect(after.columns.map((column) => column.taskCount)).toEqual([1, 3, 0]);
    expect(findCard(after, T4)?.task.status).toEqual(statusRef('doing'));
  });

  it('ends "overdue" and "due soon" when the card goes to Done (D-015)', () => {
    const late = taskSummary({ id: T1, overdue: true, dueDate: '2026-10-01' });

    const after = moveCard(board([late]), T1, statusRef('done'), boardComparator([]));

    expect(findCard(after, T1)?.task).toMatchObject({ statusId: STATUS_IDS.done, overdue: false, dueSoon: false });
  });

  it('changes nothing for its own column, an unknown card or a column that is not on the board', () => {
    const before = board([urgentLate]);

    expect(moveCard(before, T1, statusRef('todo'), boardComparator([]))).toBe(before);
    expect(moveCard(before, T2, statusRef('doing'), boardComparator([]))).toBe(before);
    expect(moveCard(before, T1, statusRef('cancelled'), boardComparator([]))).toBe(before);
  });

  it('puts a refused card back exactly where it was, as it was', () => {
    const before = board([urgentLate, urgentNoDue, lowEarly]);
    const original = findCard(before, T3);
    const moved = moveCard(before, T3, statusRef('done'), boardComparator([]));
    if (!original) {
      throw new Error('card not found');
    }

    const restored = restoreCard(moved, original);

    expect(restored).toEqual(before);
  });

  it('settles a saved card in the column of its saved status, even after a reload put it back meanwhile', () => {
    const reloaded = board([urgentLate, lowEarly]);
    const saved = { ...lowEarly, statusId: STATUS_IDS.doing, status: statusRef('doing'), version: lowEarly.version + 1 };

    const after = placeCard(reloaded, saved, boardComparator([]));

    expect(titles(after, 0)).toEqual(['긴급·10-27']);
    expect(titles(after, 1)).toEqual(['낮음·10-26']);
    expect(after.columns.map((column) => column.taskCount)).toEqual([1, 1, 0]);
    expect(findCard(after, T4)?.task.version).toBe(lowEarly.version + 1);
  });

  it('keeps the summary fields of a task response — the board holds summaries', () => {
    const response = task({ id: T1, title: '응답' });

    expect(Object.keys(summaryOf(response)).sort()).toEqual(Object.keys(taskSummary()).sort());
  });
});
