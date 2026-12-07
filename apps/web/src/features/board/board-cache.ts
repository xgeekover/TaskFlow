/**
 * The board in the query cache, changed in place while a status change is on its way (FR-063, FR-348): the card moves
 * at once (optimistic), goes back exactly where it was when the server refuses, and settles in its saved column when
 * the server agrees. Pure functions over the contract's `Board` — every input method (the "change status" menu now, a
 * drag later) goes through the same ones.
 */
import type { components } from '@/api/generated/schema';
import type { Priority, StatusRef, Task, TaskSummary } from '@/features/tasks/api';

export type Board = components['schemas']['Board'];
export type BoardColumn = components['schemas']['BoardColumn'];

type BoardSortField = 'title' | 'priority' | 'startDate' | 'dueDate' | 'createdAt' | 'updatedAt';

interface BoardSortKey {
  field: BoardSortField;
  descending: boolean;
}

/** FR-065, contract `BoardSort` default: priority high → low, due date soonest first (none last), oldest first. */
export const DEFAULT_BOARD_SORT: readonly string[] = ['priority,desc', 'dueDate,asc', 'createdAt,asc'];

const BOARD_SORT_FIELDS: readonly BoardSortField[] = ['title', 'priority', 'startDate', 'dueDate', 'createdAt', 'updatedAt'];

const PRIORITY_RANK: Record<Priority, number> = { NONE: 0, LOW: 1, MEDIUM: 2, HIGH: 3, URGENT: 4 };

/** Titles are compared ignoring case and accents, like the database collation (`utf8mb4_uca1400_ai_ci`). */
const titles = new Intl.Collator(undefined, { sensitivity: 'base' });

function isBoardSortField(value: string): value is BoardSortField {
  return BOARD_SORT_FIELDS.some((field) => field === value);
}

function parseSort(sort: readonly string[]): BoardSortKey[] {
  return (sort.length > 0 ? sort : DEFAULT_BOARD_SORT).flatMap((item) => {
    const [field = '', direction] = item.split(',');
    return isBoardSortField(field) ? [{ field, descending: direction === 'desc' }] : [];
  });
}

function ascending(a: string, b: string): number {
  return a < b ? -1 : a > b ? 1 : 0;
}

/** `a` before `b` in ascending order of the field; `null` when the field is a date one of them lacks. */
function compareField(a: TaskSummary, b: TaskSummary, field: BoardSortField): number {
  switch (field) {
    case 'title':
      return titles.compare(a.title, b.title);
    case 'priority':
      return PRIORITY_RANK[a.priority] - PRIORITY_RANK[b.priority];
    case 'createdAt':
    case 'updatedAt':
      // ISO-8601 UTC timestamps of the same format compare as strings.
      return ascending(a[field], b[field]);
    case 'startDate':
    case 'dueDate':
      return ascending(a[field] ?? '', b[field] ?? '');
  }
}

function lacksDate(task: TaskSummary, field: BoardSortField): boolean {
  return (field === 'startDate' || field === 'dueDate') && task[field] === null;
}

/**
 * The order of cards inside a column for a `BoardSort` (none = the FR-065 default): the keys in turn, a missing date
 * last in either direction, then `id` in the direction of the last key (D-048 A-22) — the server's order, so a card
 * moved here before the server answers is already where the next load will show it.
 */
export function boardComparator(sort: readonly string[]): (a: TaskSummary, b: TaskSummary) => number {
  const keys = parseSort(sort);
  const lastDescending = keys.at(-1)?.descending ?? false;
  return (a, b) => {
    for (const { field, descending } of keys) {
      const aLacks = lacksDate(a, field);
      const bLacks = lacksDate(b, field);
      if (aLacks || bLacks) {
        if (aLacks !== bLacks) {
          return aLacks ? 1 : -1;
        }
        continue;
      }
      const order = compareField(a, b, field);
      if (order !== 0) {
        return descending ? -order : order;
      }
    }
    const byId = ascending(a.id, b.id);
    return lastDescending ? -byId : byId;
  };
}

/** Where a card is on the board: its column, its index there and the card as it was. */
export interface CardPlace {
  statusId: string;
  index: number;
  task: TaskSummary;
}

export function findCard(board: Board, taskId: string): CardPlace | null {
  for (const column of board.columns) {
    const index = column.tasks.findIndex((task) => task.id === taskId);
    const task = column.tasks[index];
    if (task) {
      return { statusId: column.status.id, index, task };
    }
  }
  return null;
}

function withColumn(board: Board, statusId: string, change: (column: BoardColumn) => BoardColumn): Board {
  return {
    ...board,
    columns: board.columns.map((column) => (column.status.id === statusId ? change(column) : column)),
  };
}

/** The board without the card; its column counts one task less. */
function withoutCard(board: Board, place: CardPlace): Board {
  return withColumn(board, place.statusId, (column) => ({
    ...column,
    taskCount: Math.max(0, column.taskCount - 1),
    tasks: column.tasks.filter((task) => task.id !== place.task.id),
  }));
}

/** The card added to a column at `index` (or its sorted place); the column counts one task more. */
function withCard(board: Board, statusId: string, task: TaskSummary, index: number): Board {
  return withColumn(board, statusId, (column) => {
    const tasks = [...column.tasks];
    tasks.splice(Math.min(Math.max(index, 0), tasks.length), 0, task);
    return { ...column, taskCount: column.taskCount + 1, tasks };
  });
}

function sortedIndex(board: Board, statusId: string, task: TaskSummary, compare: (a: TaskSummary, b: TaskSummary) => number) {
  const column = board.columns.find((candidate) => candidate.status.id === statusId);
  const tasks = column?.tasks ?? [];
  const index = tasks.findIndex((other) => compare(task, other) < 0);
  return index === -1 ? tasks.length : index;
}

/** The card as it will be in `status`; leaving for Done or Cancelled ends "overdue" and "due soon" (D-015). */
function inStatus(task: TaskSummary, status: StatusRef): TaskSummary {
  const closed = status.category === 'DONE' || status.category === 'CANCELLED';
  return { ...task, statusId: status.id, status, ...(closed ? { overdue: false, dueSoon: false } : {}) };
}

/**
 * The optimistic move: the card leaves its column for `to`, where it takes its sorted place, and both counts follow.
 * Nothing changes when the card is not on the board, is already there, or the column is gone.
 */
export function moveCard(
  board: Board,
  taskId: string,
  to: StatusRef,
  compare: (a: TaskSummary, b: TaskSummary) => number,
): Board {
  const place = findCard(board, taskId);
  if (!place || place.statusId === to.id || !board.columns.some((column) => column.status.id === to.id)) {
    return board;
  }
  const moved = inStatus(place.task, to);
  const without = withoutCard(board, place);
  return withCard(without, to.id, moved, sortedIndex(without, to.id, moved, compare));
}

/**
 * Undoes a move the server refused (FR-348): the card is put back exactly where it was, as it was, wherever it is now.
 * A card no longer on the board (a reload came in meanwhile) is left to that reload.
 */
export function restoreCard(board: Board, original: CardPlace): Board {
  const current = findCard(board, original.task.id);
  if (!current) {
    return board;
  }
  return withCard(withoutCard(board, current), original.statusId, original.task, original.index);
}

/**
 * The saved card in the column of its saved status, in its sorted place — a reload while the change was on its way may
 * have put the card back in its old column. A card no longer on the board is left to the next reload.
 */
export function placeCard(
  board: Board,
  saved: TaskSummary,
  compare: (a: TaskSummary, b: TaskSummary) => number,
): Board {
  const current = findCard(board, saved.id);
  if (!current || !board.columns.some((column) => column.status.id === saved.statusId)) {
    return board;
  }
  const without = withoutCard(board, current);
  return withCard(without, saved.statusId, saved, sortedIndex(without, saved.statusId, saved, compare));
}

/**
 * The summary part of a task response (`Task` is `TaskSummary` plus its detail fields), so the board cache keeps the
 * shape of `Board`. Written out field by field: a new `TaskSummary` field fails to compile here until it is copied.
 */
export function summaryOf(task: Task): TaskSummary {
  return {
    id: task.id,
    projectId: task.projectId,
    project: task.project,
    parentTaskId: task.parentTaskId,
    parentTask: task.parentTask,
    statusId: task.statusId,
    status: task.status,
    title: task.title,
    assigneeId: task.assigneeId,
    assignee: task.assignee,
    priority: task.priority,
    startDate: task.startDate,
    dueDate: task.dueDate,
    completedAt: task.completedAt,
    overdue: task.overdue,
    dueSoon: task.dueSoon,
    milestone: task.milestone,
    subtaskCount: task.subtaskCount,
    depth: task.depth,
    wbsCode: task.wbsCode,
    progress: task.progress,
    archived: task.archived,
    archivedAt: task.archivedAt,
    version: task.version,
    createdAt: task.createdAt,
    updatedAt: task.updatedAt,
  };
}
