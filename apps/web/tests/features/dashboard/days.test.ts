import { afterEach, describe, expect, it, vi } from 'vitest';

import { overdueDays } from '@/features/dashboard/days';

describe('days overdue = the server\'s today − the due date (FR-263, D-081)', () => {
  afterEach(() => {
    vi.useRealTimers();
  });

  it('counts whole calendar days from the server\'s today', () => {
    expect(overdueDays('2026-11-10', '2026-11-07')).toBe(3);
    expect(overdueDays('2026-11-10', '2026-11-09')).toBe(1);
    // Across a month, a year and a leap day.
    expect(overdueDays('2026-03-01', '2026-02-28')).toBe(1);
    expect(overdueDays('2028-03-01', '2028-02-28')).toBe(2);
    expect(overdueDays('2027-01-02', '2026-12-30')).toBe(3);
  });

  it('never reads the browser\'s clock: the same answer whatever day the machine thinks it is', () => {
    vi.useFakeTimers({ now: new Date('2031-07-15T23:30:00Z') });
    expect(overdueDays('2026-11-10', '2026-11-07')).toBe(3);
    vi.setSystemTime(new Date('2020-01-01T00:30:00Z'));
    expect(overdueDays('2026-11-10', '2026-11-07')).toBe(3);
  });

  it('has no answer without a due date or with something that is not a calendar date', () => {
    expect(overdueDays('2026-11-10', null)).toBeNull();
    expect(overdueDays('2026-11-10', '2026-02-30')).toBeNull();
    expect(overdueDays('not a date', '2026-11-07')).toBeNull();
  });
});
