/**
 * The gantt's geometry as pure functions of the timeline response — rows, the date range, bar positions, drag results
 * and dependency arrows — so it is tested without a browser layout (jsdom has none). Every position is a whole number
 * of days times the day width: no `Date`, no time zone (day numbers, `./day`).
 */
import type { TaskSummary } from '@/features/tasks/api';

import type { Timeline, TimelineWarning } from './api';
import { clampDay, FIRST_DAY, fromDay, LAST_DAY, startOfNextMonth, startOfWeek, toDay } from './day';

export const ROW_HEIGHT = 36;
export const HEADER_HEIGHT = 56;
/** The sticky task column on the left. */
export const TITLE_WIDTH = 280;
/** Rows rendered above and below the visible ones, so fast scrolling does not show empty rows. */
export const OVERSCAN_ROWS = 8;
/** Before the scroller is measured (and in jsdom, which has no layout), assume a body this tall. */
export const DEFAULT_VIEWPORT_HEIGHT = 800;
export const DEFAULT_VIEWPORT_WIDTH = 1200;
/** A pointer must move this far before a press on a bar becomes a drag (a click or double click stays one). */
export const DRAG_THRESHOLD_PX = 4;

export const SCALES = ['day', 'week'] as const;
export type Scale = (typeof SCALES)[number];

/** Pixels per day: zooming in and out (FR-102). */
export const DAY_WIDTH: Record<Scale, number> = { day: 28, week: 8 };

/**
 * The widest range drawn. Dates may lie anywhere in 1000–9999 (D-063), but a browser cannot lay out an element
 * millions of pixels wide; a hundred years still covers every real plan. Bars outside are clipped at the edge.
 */
export const MAX_RANGE_DAYS = 36_525;

/** Days shown before the earliest and after the latest date, so the ends of the plan are not glued to the edges. */
const LEAD_DAYS = 7;
const TRAIL_DAYS = 21;

/** A task with both dates, or one of them only — drawn as a one-day bar on that date (FR-102, A-21). */
export type BarKind = 'range' | 'startOnly' | 'dueOnly';

export interface GanttRow {
  task: TaskSummary;
  /** First and last day of the bar, both included. */
  start: number;
  due: number;
  kind: BarKind;
}

export interface GanttLayout {
  /** Tasks with at least one date, in the response order (`startDate` → `createdAt` → `id`). */
  rows: GanttRow[];
  /** Tasks with neither date — the "no schedule" list beside the chart (FR-107). */
  unscheduled: TaskSummary[];
  /** Row of each scheduled task, by task id (focus follows a task, not a row index). */
  rowIndex: ReadonlyMap<string, number>;
  /** First day drawn (a Monday) and the number of days drawn. */
  rangeStart: number;
  rangeDays: number;
  today: number;
}

function toRow(task: TaskSummary): GanttRow | null {
  if (task.startDate && task.dueDate) {
    return { task, start: toDay(task.startDate), due: toDay(task.dueDate), kind: 'range' };
  }
  if (task.startDate) {
    const day = toDay(task.startDate);
    return { task, start: day, due: day, kind: 'startOnly' };
  }
  if (task.dueDate) {
    const day = toDay(task.dueDate);
    return { task, start: day, due: day, kind: 'dueOnly' };
  }
  return null;
}

/** Rows, the "no schedule" list and the drawn range. The range always holds today, every bar and every milestone. */
export function buildLayout(timeline: Pick<Timeline, 'tasks' | 'milestones' | 'today'>): GanttLayout {
  const today = toDay(timeline.today);
  const rows: GanttRow[] = [];
  const unscheduled: TaskSummary[] = [];
  let min = today;
  let max = today;
  for (const task of timeline.tasks) {
    const row = toRow(task);
    if (!row) {
      unscheduled.push(task);
      continue;
    }
    rows.push(row);
    min = Math.min(min, row.start);
    max = Math.max(max, row.due);
  }
  for (const milestone of timeline.milestones) {
    const day = toDay(milestone.dueDate);
    min = Math.min(min, day);
    max = Math.max(max, day);
  }
  let rangeStart = startOfWeek(Math.max(FIRST_DAY, min - LEAD_DAYS));
  let rangeEnd = Math.min(LAST_DAY, max + TRAIL_DAYS);
  if (rangeEnd - rangeStart + 1 > MAX_RANGE_DAYS) {
    // Keep today in view: start no earlier than half the window before it (the earliest date is never after today).
    rangeStart = startOfWeek(Math.max(rangeStart, today - Math.floor(MAX_RANGE_DAYS / 2)));
    rangeEnd = rangeStart + MAX_RANGE_DAYS - 1;
  }
  return {
    rows,
    unscheduled,
    rowIndex: new Map(rows.map((row, index) => [row.task.id, index])),
    rangeStart,
    rangeDays: rangeEnd - rangeStart + 1,
    today,
  };
}

/** Left edge of a day, in the chart's content coordinates (the task column comes first). */
export function dayX(day: number, rangeStart: number, dayWidth: number): number {
  return TITLE_WIDTH + (day - rangeStart) * dayWidth;
}

/** The smallest bar still easy to grab and see at the week scale. */
const MIN_BAR_WIDTH = 8;

export interface BarBox {
  left: number;
  width: number;
}

/**
 * Where a bar is drawn: from the left edge of its first day to the right edge of its last, clipped to the drawn range
 * (only a plan longer than {@link MAX_RANGE_DAYS} has bars outside it; those keep a sliver at the nearer edge).
 */
export function barBox(start: number, due: number, rangeStart: number, rangeDays: number, dayWidth: number): BarBox {
  const rangeEnd = rangeStart + rangeDays - 1;
  const first = Math.max(start, rangeStart);
  const last = Math.min(due, rangeEnd);
  if (first > last) {
    const edge = due < rangeStart ? rangeStart : rangeEnd;
    return { left: dayX(edge, rangeStart, dayWidth), width: MIN_BAR_WIDTH };
  }
  return { left: dayX(first, rangeStart, dayWidth), width: Math.max(MIN_BAR_WIDTH, (last - first + 1) * dayWidth) };
}

/** Which rows to render for a scroll position (vertical virtualisation). Both ends included; empty when `count = 0`. */
export function visibleRows(scrollTop: number, viewportHeight: number, count: number): { first: number; last: number } {
  const first = Math.max(0, Math.floor(scrollTop / ROW_HEIGHT) - OVERSCAN_ROWS);
  const last = Math.min(count - 1, Math.ceil((scrollTop + viewportHeight) / ROW_HEIGHT) + OVERSCAN_ROWS);
  return { first, last };
}

/** Dragging the bar body moves both dates; the ends change one date (FR-103). */
export type DragMode = 'move' | 'start' | 'end';

/**
 * The bar after dragging `deltaDays`. Moving keeps the length; an end never passes the other one (so `start ≤ due`
 * holds and no drag can produce 422 `INVALID_SCHEDULE`); everything stays inside the accepted range (D-063). A one-day
 * bar of a task with one date only can only be moved (FR-102).
 */
export function dragSchedule(row: GanttRow, mode: DragMode, deltaDays: number): { start: number; due: number } {
  if (mode === 'move' || row.kind !== 'range') {
    const delta = Math.min(LAST_DAY - row.due, Math.max(FIRST_DAY - row.start, deltaDays));
    return { start: row.start + delta, due: row.due + delta };
  }
  if (mode === 'start') {
    return { start: Math.min(row.due, clampDay(row.start + deltaDays)), due: row.due };
  }
  return { start: row.start, due: Math.max(row.start, clampDay(row.due + deltaDays)) };
}

/**
 * The `changeTaskSchedule` dates for a drawn bar. A task with one date keeps the other one empty — dragging moves the
 * date it has, it does not invent the missing one (FR-102).
 */
export function scheduleDates(row: GanttRow, start: number, due: number): { startDate: string | null; dueDate: string | null } {
  switch (row.kind) {
    case 'startOnly':
      return { startDate: fromDay(start), dueDate: null };
    case 'dueOnly':
      return { startDate: null, dueDate: fromDay(due) };
    case 'range':
      return { startDate: fromDay(start), dueDate: fromDay(due) };
  }
}

export interface ScheduleWarning {
  dependencyId: string;
  predecessor: TaskSummary;
}

/**
 * `DEPENDENCY_SCHEDULE_CONFLICT` warnings by the successor that starts too early (ADR-009 §3.3), each with its
 * predecessor — the bar of the successor shows the warning, and its detail names the predecessor and its due date.
 */
export function warningsBySuccessor(
  timeline: Pick<Timeline, 'tasks' | 'warnings'>,
): ReadonlyMap<string, readonly ScheduleWarning[]> {
  const tasks = new Map(timeline.tasks.map((task) => [task.id, task]));
  const bySuccessor = new Map<string, ScheduleWarning[]>();
  for (const warning of timeline.warnings) {
    const predecessor = tasks.get(warning.predecessorTaskId);
    if (!predecessor) {
      continue;
    }
    const list = bySuccessor.get(warning.successorTaskId) ?? [];
    list.push({ dependencyId: warning.dependencyId, predecessor });
    bySuccessor.set(warning.successorTaskId, list);
  }
  return bySuccessor;
}

export interface ArrowPath {
  id: string;
  d: string;
  /** The successor starts before the predecessor is due: drawn with its own line style, not only colour. */
  conflict: boolean;
}

/**
 * One SVG path per dependency whose two tasks both have a bar: from the end of the predecessor to the start of the
 * successor (Finish-to-Start). Computed per data and scale only — scrolling never redraws the arrows.
 */
export function arrowPaths(
  timeline: Pick<Timeline, 'dependencies'> & { warnings: readonly Pick<TimelineWarning, 'dependencyId'>[] },
  layout: Pick<GanttLayout, 'rows' | 'rowIndex' | 'rangeStart' | 'rangeDays'>,
  dayWidth: number,
): ArrowPath[] {
  const conflicts = new Set(timeline.warnings.map((warning) => warning.dependencyId));
  const paths: ArrowPath[] = [];
  for (const edge of timeline.dependencies) {
    const from = layout.rowIndex.get(edge.predecessorTaskId);
    const to = layout.rowIndex.get(edge.successorTaskId);
    const predecessor = from === undefined ? undefined : layout.rows[from];
    const successor = to === undefined ? undefined : layout.rows[to];
    if (from === undefined || to === undefined || !predecessor || !successor) {
      continue;
    }
    const startBox = barBox(predecessor.start, predecessor.due, layout.rangeStart, layout.rangeDays, dayWidth);
    const endBox = barBox(successor.start, successor.due, layout.rangeStart, layout.rangeDays, dayWidth);
    const x1 = startBox.left + startBox.width;
    const y1 = from * ROW_HEIGHT + ROW_HEIGHT / 2;
    const x2 = endBox.left;
    const y2 = to * ROW_HEIGHT + ROW_HEIGHT / 2;
    paths.push({ id: edge.id, d: `M${x1} ${y1}H${x1 + 6}V${y2}H${x2 - 1}`, conflict: conflicts.has(edge.id) });
  }
  return paths;
}

export interface AxisMark {
  day: number;
  /** The days the mark covers (a whole week at the week scale). */
  span: number;
}

/** The first day of each month from `from` to `to` (and `from` itself, so the left edge always has a month name). */
export function monthMarks(from: number, to: number): AxisMark[] {
  const marks: AxisMark[] = [];
  let day = from;
  while (day <= to) {
    const next = startOfNextMonth(day);
    marks.push({ day, span: Math.min(next, to + 1) - day });
    day = next;
  }
  return marks;
}

/** A tick per day, or per week (Mondays — the range starts on one) at the week scale, from `from` to `to`. */
export function tickMarks(rangeStart: number, scale: Scale, from: number, to: number): AxisMark[] {
  const step = scale === 'day' ? 1 : 7;
  const marks: AxisMark[] = [];
  const first = rangeStart + Math.max(0, Math.floor((from - rangeStart) / step)) * step;
  for (let day = first; day <= to; day += step) {
    marks.push({ day, span: step });
  }
  return marks;
}

/**
 * The days visible in a horizontal scroll window (plus a margin), so the header labels only the days on screen — a
 * long plan would otherwise put tens of thousands of labels in the page.
 */
export function visibleDays(
  scrollLeft: number,
  viewportWidth: number,
  rangeStart: number,
  rangeDays: number,
  dayWidth: number,
): { from: number; to: number } {
  const margin = Math.ceil(viewportWidth / dayWidth);
  const offset = Math.floor(Math.max(0, scrollLeft) / dayWidth);
  const from = rangeStart + Math.max(0, offset - margin);
  const to = Math.min(rangeStart + rangeDays - 1, rangeStart + offset + 2 * margin);
  return { from, to };
}
