import { afterEach, describe, expect, it } from 'vitest';

import { fromDay, toDay } from '@/features/timeline/day';
import { formatDay } from '@/features/timeline/day-format';
import { barBox, buildLayout, DAY_WIDTH, dragSchedule, scheduleDates } from '@/features/timeline/layout';

import { milestone } from '../../support/fake-milestones';
import { timelineTask } from '../../support/fake-timeline';

/**
 * ADR-007 §3.6 / D-067: the chart must show the same days wherever the browser is. Node applies a changed `TZ` at run
 * time, so the same computations run in zones on both sides of UTC — including the US DST change of 2026-11-01 (a
 * 25-hour day in Los Angeles) — and must give identical answers.
 */
const ZONES = ['Asia/Seoul', 'America/Los_Angeles', 'Pacific/Kiritimati', 'Pacific/Pago_Pago', 'UTC'];

const originalZone = process.env['TZ'];

afterEach(() => {
  if (originalZone === undefined) {
    delete process.env['TZ'];
  } else {
    process.env['TZ'] = originalZone;
  }
});

function inZone(zone: string) {
  process.env['TZ'] = zone;
  const tasks = [
    timelineTask('A', { startDate: '2026-10-30', dueDate: '2026-11-03' }), // crosses the DST change
    timelineTask('B', { startDate: '2026-11-01', dueDate: null }),
    timelineTask('C', { startDate: null, dueDate: '2026-03-08' }), // the US spring change
    timelineTask('D'),
  ];
  const layout = buildLayout({ today: '2026-11-01', tasks, milestones: [milestone({ dueDate: '2026-11-20' })] });
  const boxes = layout.rows.map((row) => barBox(row.start, row.due, layout.rangeStart, layout.rangeDays, DAY_WIDTH.day));
  const [first] = layout.rows;
  const moved = first ? dragSchedule(first, 'move', 2) : null;
  const dragged = first && moved ? scheduleDates(first, moved.start, moved.due) : null;
  return {
    // Proves the zone switch took effect: the local offset of the same instant differs between zones.
    offset: new Date(Date.UTC(2026, 10, 1, 12)).getTimezoneOffset(),
    view: inView(layout, boxes, dragged),
  };
}

function inView(
  layout: ReturnType<typeof buildLayout>,
  boxes: ReturnType<typeof barBox>[],
  dragged: ReturnType<typeof scheduleDates> | null,
) {
  return {
    rangeStart: fromDay(layout.rangeStart),
    rangeDays: layout.rangeDays,
    today: fromDay(layout.today),
    rows: layout.rows.map((row) => [row.kind, fromDay(row.start), fromDay(row.due)]),
    boxes,
    dragged,
    unscheduled: layout.unscheduled.length,
    labels: ['ko', 'en'].map((language) => formatDay(toDay('2026-11-01'), language as 'ko' | 'en')),
  };
}

describe('the gantt in different time zones', () => {
  it('draws the same bars on the same days', () => {
    const results = ZONES.map(inZone);
    const offsets = new Set(results.map((result) => result.offset));
    expect(offsets.size).toBeGreaterThan(2);

    const [reference, ...others] = results.map((result) => result.view);
    for (const other of others) {
      expect(other).toEqual(reference);
    }
    expect(reference?.today).toBe('2026-11-01');
    expect(reference?.rows).toEqual([
      ['range', '2026-10-30', '2026-11-03'],
      ['startOnly', '2026-11-01', '2026-11-01'],
      ['dueOnly', '2026-03-08', '2026-03-08'],
    ]);
    // Five days are five day-widths wide, the DST day included.
    expect(reference?.boxes[0]?.width).toBe(5 * DAY_WIDTH.day);
    expect(reference?.dragged).toEqual({ startDate: '2026-11-01', dueDate: '2026-11-05' });
  });
});
