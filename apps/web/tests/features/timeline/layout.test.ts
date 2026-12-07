import { describe, expect, it } from 'vitest';

import { fromDay, LAST_DAY, toDay, weekday } from '@/features/timeline/day';
import {
  arrowPaths,
  barBox,
  buildLayout,
  DAY_WIDTH,
  dayX,
  dragSchedule,
  type GanttRow,
  isSummaryTask,
  MAX_RANGE_DAYS,
  monthMarks,
  ROW_HEIGHT,
  scheduleDates,
  summaryFillWidth,
  tickMarks,
  TITLE_WIDTH,
  visibleDays,
  visibleRows,
  warningsBySuccessor,
} from '@/features/timeline/layout';

import { milestone } from '../../support/fake-milestones';
import { dependencyEdge, timelineTask } from '../../support/fake-timeline';

const A = timelineTask('A', { startDate: '2026-11-03', dueDate: '2026-11-07' });
const B = timelineTask('B', { startDate: '2026-11-05', dueDate: '2026-11-06' });
const START_ONLY = timelineTask('S', { startDate: '2026-11-10', dueDate: null });
const DUE_ONLY = timelineTask('D', { startDate: null, dueDate: '2026-11-12' });
const NONE = timelineTask('N');

function timeline(overrides: Partial<Parameters<typeof buildLayout>[0]> = {}) {
  return { today: '2026-11-01', tasks: [A, B, START_ONLY, DUE_ONLY, NONE], milestones: [], ...overrides };
}

function rowOf(layout: ReturnType<typeof buildLayout>, id: string): GanttRow {
  const index = layout.rowIndex.get(id);
  const row = index === undefined ? undefined : layout.rows[index];
  if (!row) {
    throw new Error(`no row for ${id}`);
  }
  return row;
}

describe('gantt layout', () => {
  it('draws one-date tasks as one-day bars and lists tasks without dates apart (FR-102, FR-107)', () => {
    const layout = buildLayout(timeline());

    expect(layout.rows.map((row) => row.task.id)).toEqual([A.id, B.id, START_ONLY.id, DUE_ONLY.id]);
    expect(layout.unscheduled.map((task) => task.id)).toEqual([NONE.id]);
    expect(rowOf(layout, A.id)).toMatchObject({ kind: 'range', start: toDay('2026-11-03'), due: toDay('2026-11-07') });
    expect(rowOf(layout, START_ONLY.id)).toMatchObject({
      kind: 'startOnly',
      start: toDay('2026-11-10'),
      due: toDay('2026-11-10'),
    });
    expect(rowOf(layout, DUE_ONLY.id)).toMatchObject({ kind: 'dueOnly', start: toDay('2026-11-12'), due: toDay('2026-11-12') });
  });

  it('starts a week before the earliest date (on a Monday) and holds today, every bar and every milestone', () => {
    const layout = buildLayout(timeline({ milestones: [milestone({ dueDate: '2026-12-24' })] }));

    // Today (2026-11-01) is the earliest date: a week before is 2026-10-25, whose Monday is 2026-10-19.
    expect(fromDay(layout.rangeStart)).toBe('2026-10-19');
    expect(weekday(layout.rangeStart)).toBe(1);
    expect(fromDay(layout.rangeStart + layout.rangeDays - 1)).toBe('2027-01-14');
    expect(layout.today).toBe(toDay('2026-11-01'));
  });

  it('keeps an extreme plan to a drawable range around today and clips bars outside it', () => {
    const far = timelineTask('F', { startDate: '9999-12-01', dueDate: '9999-12-31' });
    const layout = buildLayout(timeline({ tasks: [A, far] }));

    expect(layout.rangeDays).toBe(MAX_RANGE_DAYS);
    expect(layout.today).toBeGreaterThanOrEqual(layout.rangeStart);
    expect(layout.today).toBeLessThan(layout.rangeStart + layout.rangeDays);
    const box = barBox(toDay('9999-12-01'), LAST_DAY, layout.rangeStart, layout.rangeDays, DAY_WIDTH.day);
    expect(box.left).toBe(dayX(layout.rangeStart + layout.rangeDays - 1, layout.rangeStart, DAY_WIDTH.day));
  });

  it('places bars on whole days: a five-day bar is five days wide at either scale', () => {
    const start = toDay('2026-10-19');
    expect(barBox(toDay('2026-11-03'), toDay('2026-11-07'), start, 100, DAY_WIDTH.day)).toEqual({
      left: TITLE_WIDTH + 15 * 28,
      width: 5 * 28,
    });
    expect(barBox(toDay('2026-11-03'), toDay('2026-11-07'), start, 100, DAY_WIDTH.week)).toEqual({
      left: TITLE_WIDTH + 15 * 8,
      width: 5 * 8,
    });
    // A one-day bar at the week scale keeps a width that can be seen and grabbed.
    expect(barBox(start, start, start, 100, DAY_WIDTH.week).width).toBe(8);
  });

  it('moves both dates, or one end, by whole days and never lets an end pass the other (FR-103)', () => {
    const layout = buildLayout(timeline());
    const a = rowOf(layout, A.id);

    expect(dragSchedule(a, 'move', 2)).toEqual({ start: a.start + 2, due: a.due + 2 });
    expect(dragSchedule(a, 'move', -3)).toEqual({ start: a.start - 3, due: a.due - 3 });
    expect(dragSchedule(a, 'end', 1)).toEqual({ start: a.start, due: a.due + 1 });
    expect(dragSchedule(a, 'end', -10)).toEqual({ start: a.start, due: a.start });
    expect(dragSchedule(a, 'start', 10)).toEqual({ start: a.due, due: a.due });
    expect(dragSchedule(a, 'start', -1)).toEqual({ start: a.start - 1, due: a.due });
    // A one-date task only moves (its one-day bar has no ends to stretch).
    const startOnly = rowOf(layout, START_ONLY.id);
    expect(dragSchedule(startOnly, 'end', 3)).toEqual({ start: startOnly.start + 3, due: startOnly.due + 3 });
  });

  it('stays inside the accepted range at its ends (D-063)', () => {
    const last = timelineTask('L', { startDate: '9999-12-30', dueDate: '9999-12-31' });
    const layout = buildLayout(timeline({ tasks: [last] }));
    const row = rowOf(layout, last.id);
    expect(dragSchedule(row, 'move', 5)).toEqual({ start: row.start, due: row.due });
    expect(dragSchedule(row, 'end', 5)).toEqual({ start: row.start, due: LAST_DAY });
  });

  it('sends both dates of a range but keeps the missing date of a one-date task empty (FR-102)', () => {
    const layout = buildLayout(timeline());
    const a = rowOf(layout, A.id);
    const startOnly = rowOf(layout, START_ONLY.id);
    const dueOnly = rowOf(layout, DUE_ONLY.id);

    expect(scheduleDates(a, a.start + 1, a.due + 1)).toEqual({ startDate: '2026-11-04', dueDate: '2026-11-08' });
    expect(scheduleDates(startOnly, startOnly.start + 2, startOnly.due + 2)).toEqual({
      startDate: '2026-11-12',
      dueDate: null,
    });
    expect(scheduleDates(dueOnly, dueOnly.start - 1, dueOnly.due - 1)).toEqual({ startDate: null, dueDate: '2026-11-11' });
  });

  it('groups warnings by the successor that starts too early, with its predecessor (ADR-009 §3.3)', () => {
    const edge = dependencyEdge(A, B);
    const warnings = warningsBySuccessor({
      tasks: [A, B],
      warnings: [
        {
          type: 'DEPENDENCY_SCHEDULE_CONFLICT',
          dependencyId: edge.id,
          predecessorTaskId: A.id,
          successorTaskId: B.id,
        },
      ],
    });
    expect(warnings.get(B.id)?.map((warning) => warning.predecessor.title)).toEqual(['업무 A']);
    expect(warnings.get(A.id)).toBeUndefined();
  });

  it('draws an arrow from the end of the predecessor to the start of the successor, conflicts apart', () => {
    const late = timelineTask('C', { startDate: '2026-11-08', dueDate: '2026-11-09' });
    const layout = buildLayout(timeline({ tasks: [A, B, late] }));
    const early = dependencyEdge(A, B);
    const fine = dependencyEdge(A, late);
    const paths = arrowPaths(
      { dependencies: [early, fine], warnings: [{ dependencyId: early.id }] },
      layout,
      DAY_WIDTH.day,
    );

    const aBox = barBox(toDay('2026-11-03'), toDay('2026-11-07'), layout.rangeStart, layout.rangeDays, 28);
    const lateBox = barBox(toDay('2026-11-08'), toDay('2026-11-09'), layout.rangeStart, layout.rangeDays, 28);
    const endOfA = aBox.left + aBox.width;
    expect(paths.map((path) => [path.id, path.conflict])).toEqual([
      [early.id, true],
      [fine.id, false],
    ]);
    expect(paths[0]?.d.startsWith(`M${endOfA} ${ROW_HEIGHT / 2}`)).toBe(true);
    expect(paths[1]?.d).toBe(
      `M${endOfA} ${ROW_HEIGHT / 2}H${endOfA + 6}V${2 * ROW_HEIGHT + ROW_HEIGHT / 2}H${lateBox.left - 1}`,
    );
  });

  it('skips arrows to tasks without a bar', () => {
    const layout = buildLayout(timeline());
    expect(arrowPaths({ dependencies: [dependencyEdge(A, NONE)], warnings: [] }, layout, 28)).toEqual([]);
  });

  it('renders only the rows near the scroll position (vertical virtualisation)', () => {
    expect(visibleRows(0, 800, 2000)).toEqual({ first: 0, last: Math.ceil(800 / ROW_HEIGHT) + 8 });
    expect(visibleRows(ROW_HEIGHT * 100, 800, 2000).first).toBe(92);
    expect(visibleRows(0, 800, 3)).toEqual({ first: 0, last: 2 });
    expect(visibleRows(0, 800, 0).last).toBe(-1);
  });

  it('labels months and days only around the visible part of the axis', () => {
    const start = toDay('2026-10-19');
    expect(monthMarks(start, toDay('2026-12-02')).map((mark) => fromDay(mark.day))).toEqual([
      '2026-10-19',
      '2026-11-01',
      '2026-12-01',
    ]);
    expect(monthMarks(start, toDay('2026-12-02')).map((mark) => mark.span)).toEqual([13, 30, 2]);
    expect(tickMarks(start, 'week', start + 3, start + 20).map((mark) => fromDay(mark.day))).toEqual([
      '2026-10-19',
      '2026-10-26',
      '2026-11-02',
    ]);
    expect(tickMarks(start, 'day', start + 3, start + 5)).toHaveLength(3);
    const window = visibleDays(28 * 100, 1200, start, 10_000, 28);
    expect(window.from).toBeLessThanOrEqual(start + 100);
    expect(window.to - window.from).toBeLessThan(200);
  });
});

/**
 * A WBS tree in pre-order (D-131): P (summary) ⊃ P1 (summary) ⊃ P1a, P1b; P ⊃ P2; then Q (a leaf). P2 has no dates
 * (it is in the "no schedule" list); the summaries' dates are their children's range (D-129).
 */
function hierarchy() {
  const p = timelineTask('HP', {
    startDate: '2026-11-03',
    dueDate: '2026-11-20',
    subtaskCount: 2,
    depth: 0,
    wbsCode: '1',
    progress: { done: 1, total: 3 },
  });
  const p1 = timelineTask('HP1', {
    parentTaskId: p.id,
    startDate: '2026-11-03',
    dueDate: '2026-11-20',
    subtaskCount: 2,
    depth: 1,
    wbsCode: '1.1',
    progress: { done: 1, total: 2 },
  });
  const p1a = timelineTask('HP1a', {
    parentTaskId: p1.id,
    startDate: '2026-11-03',
    dueDate: '2026-11-05',
    depth: 2,
    wbsCode: '1.1.1',
  });
  const p1b = timelineTask('HP1b', {
    parentTaskId: p1.id,
    startDate: '2026-11-18',
    dueDate: '2026-11-20',
    depth: 2,
    wbsCode: '1.1.2',
  });
  const p2 = timelineTask('HP2', { parentTaskId: p.id, depth: 1, wbsCode: '1.2' });
  const q = timelineTask('HQ', { startDate: '2026-11-25', dueDate: '2026-11-27', depth: 0, wbsCode: '2' });
  return { p, p1, p1a, p1b, p2, q, tasks: [p, p1, p1a, p1b, p2, q] };
}

describe('gantt hierarchy (D-132, WBS-11)', () => {
  it("keeps the server's pre-order with each row's level, and marks summaries by their children (D-129)", () => {
    const { p, p1, p1a, p1b, p2, q, tasks } = hierarchy();
    const layout = buildLayout(timeline({ tasks }));

    expect(layout.rows.map((row) => row.task.id)).toEqual([p.id, p1.id, p1a.id, p1b.id, q.id]);
    expect(layout.rows.map((row) => row.level)).toEqual([1, 2, 3, 3, 1]);
    expect(layout.rows.map((row) => row.summary)).toEqual([true, true, false, false, false]);
    expect(layout.rows.map((row) => row.expanded)).toEqual([true, true, undefined, undefined, undefined]);
    expect(layout.unscheduled).toEqual([p2]);
    expect(layout.scheduledCount).toBe(5);
    // A summary whose children a filter left out is still a summary (its dates are derived), with nothing to expand.
    const alone = buildLayout(timeline({ tasks: [p, q] }));
    expect(rowOf(alone, p.id)).toMatchObject({ summary: true, hasChildren: false, expanded: undefined });
    expect(isSummaryTask(p)).toBe(true);
    expect(isSummaryTask(q)).toBe(false);
  });

  it('draws a summary bar over its derived range and fills it by its progress (summary geometry)', () => {
    const { p, p1, tasks } = hierarchy();
    const layout = buildLayout(timeline({ tasks }));
    const dayWidth = DAY_WIDTH.day;
    const summary = rowOf(layout, p.id);
    const box = barBox(summary.start, summary.due, layout.rangeStart, layout.rangeDays, dayWidth);

    // 2026-11-03 … 2026-11-20: eighteen whole days, from the left edge of its first day.
    expect(summary).toMatchObject({ kind: 'range', start: toDay('2026-11-03'), due: toDay('2026-11-20') });
    expect(box).toEqual({ left: dayX(toDay('2026-11-03'), layout.rangeStart, dayWidth), width: 18 * dayWidth });
    expect(summaryFillWidth(p.progress, box.width)).toBe(Math.round((18 * dayWidth) / 3));
    expect(summaryFillWidth(p1.progress, 100)).toBe(50);
    expect(summaryFillWidth({ done: 4, total: 4 }, 100)).toBe(100);
    // Every leaf cancelled ({0, 0}) or no progress at all (null): nothing filled, never a division by zero. The bar's
    // text says "진척 —" for both (D-129 "—" — GanttRow.test), the summary dialog "all cancelled" for {0, 0} only.
    expect(summaryFillWidth({ done: 0, total: 0 }, 100)).toBe(0);
    expect(summaryFillWidth(null, 100)).toBe(0);
    // A count above the total (never sent) stays inside the bar.
    expect(summaryFillWidth({ done: 5, total: 4 }, 100)).toBe(100);
  });

  it('leaves the descendants of a collapsed row out of the rows, and keeps the axis and the counts', () => {
    const { p, p1, p1a, p1b, q, tasks } = hierarchy();
    const open = buildLayout(timeline({ tasks }));
    const inner = buildLayout(timeline({ tasks }), new Set([p1.id]));
    const outer = buildLayout(timeline({ tasks }), new Set([p.id]));

    expect(inner.rows.map((row) => row.task.id)).toEqual([p.id, p1.id, q.id]);
    expect(rowOf(inner, p1.id).expanded).toBe(false);
    expect(inner.rowIndex.has(p1a.id)).toBe(false);
    expect(inner.rowIndex.get(q.id)).toBe(2);
    expect(outer.rows.map((row) => row.task.id)).toEqual([p.id, q.id]);
    expect(outer.rowIndex.has(p1.id)).toBe(false);
    expect(outer.rowIndex.has(p1b.id)).toBe(false);
    // Collapsing changes neither the drawn range nor what the toolbar counts; the tree still knows every parent.
    for (const layout of [inner, outer]) {
      expect(layout.rangeStart).toBe(open.rangeStart);
      expect(layout.rangeDays).toBe(open.rangeDays);
      expect(layout.scheduledCount).toBe(5);
      expect(layout.tree.parentOf.get(p1a.id)).toBe(p1.id);
    }
    // The virtualised window counts the drawn rows only.
    expect(visibleRows(0, 10 * ROW_HEIGHT, outer.rows.length)).toEqual({ first: 0, last: 1 });
    // A collapsed id that is not a parent changes nothing.
    expect(buildLayout(timeline({ tasks }), new Set([q.id])).rows).toHaveLength(5);
  });

  it('does not draw an arrow whose end is hidden under a collapsed row, and keeps the warnings', () => {
    const { p, p1, p1a, p1b, q, tasks } = hierarchy();
    const toQ = dependencyEdge(p1b, q);
    const inside = dependencyEdge(p1a, p1b);
    const summaryToLeaf = dependencyEdge(p, q);
    const data = {
      ...timeline({ tasks }),
      dependencies: [toQ, inside, summaryToLeaf],
      warnings: [{ dependencyId: inside.id }],
    };

    const all = arrowPaths(data, buildLayout(data), DAY_WIDTH.day);
    expect(all.map((path) => path.id)).toEqual([toQ.id, inside.id, summaryToLeaf.id]);
    const collapsedInner = arrowPaths(data, buildLayout(data, new Set([p1.id])), DAY_WIDTH.day);
    // P1b is hidden: both its arrows go; the summary's own arrow stays.
    expect(collapsedInner.map((path) => path.id)).toEqual([summaryToLeaf.id]);
    // The arrow is drawn on the rows that are shown: Q is the third row once P1's children are hidden.
    expect(collapsedInner[0]?.d).toContain(`V${2 * ROW_HEIGHT + ROW_HEIGHT / 2}H`);
    // The warnings come from the timeline, not from the layout: collapsing leaves them (and the toolbar count) alone.
    const conflict = {
      type: 'DEPENDENCY_SCHEDULE_CONFLICT' as const,
      dependencyId: inside.id,
      predecessorTaskId: p1a.id,
      successorTaskId: p1b.id,
    };
    expect(warningsBySuccessor({ tasks, warnings: [conflict] }).get(p1b.id)).toHaveLength(1);
  });
});
