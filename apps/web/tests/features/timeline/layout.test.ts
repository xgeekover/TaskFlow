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
  MAX_RANGE_DAYS,
  monthMarks,
  ROW_HEIGHT,
  scheduleDates,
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
