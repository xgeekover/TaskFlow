import { describe, expect, it } from 'vitest';

import {
  clampDay,
  dayOfMonth,
  FIRST_DAY,
  fromDay,
  LAST_DAY,
  parseDay,
  startOfNextMonth,
  startOfWeek,
  toDay,
  weekday,
} from '@/features/timeline/day';
import { formatDay } from '@/features/timeline/day-format';

import { normalizeSpaces } from '../../test-utils';

describe('day numbers (ADR-007 §3.6 — date-only values never become local dates)', () => {
  it('count days from 1970-01-01 and round-trip every kind of date', () => {
    expect(toDay('1970-01-01')).toBe(0);
    expect(toDay('1970-01-02')).toBe(1);
    expect(toDay('1969-12-31')).toBe(-1);
    for (const iso of ['1000-01-01', '1999-12-31', '2024-02-29', '2026-11-01', '2026-03-08', '9999-12-31']) {
      expect(fromDay(toDay(iso))).toBe(iso);
    }
    // The 25-hour day of the US DST change (2026-11-01) and the one after it are one day apart, like any other.
    expect(toDay('2026-11-02') - toDay('2026-11-01')).toBe(1);
  });

  it('reject what is not a calendar date', () => {
    expect(parseDay('2026-02-30')).toBeNull();
    expect(parseDay('2025-02-29')).toBeNull();
    expect(parseDay('2026-13-01')).toBeNull();
    expect(parseDay('26-11-01')).toBeNull();
    expect(parseDay('2026-11-01T00:00:00Z')).toBeNull();
    expect(() => toDay('not a date')).toThrow();
  });

  it('cover exactly the range the API accepts (D-063)', () => {
    expect(fromDay(FIRST_DAY)).toBe('1000-01-01');
    expect(fromDay(LAST_DAY)).toBe('9999-12-31');
    expect(clampDay(FIRST_DAY - 10)).toBe(FIRST_DAY);
    expect(clampDay(LAST_DAY + 10)).toBe(LAST_DAY);
    expect(clampDay(toDay('2026-11-01'))).toBe(toDay('2026-11-01'));
  });

  it('know weekdays, weeks and months from the UTC calendar', () => {
    expect(weekday(toDay('1970-01-01'))).toBe(4); // a Thursday
    expect(weekday(toDay('2026-11-01'))).toBe(0); // a Sunday
    expect(weekday(toDay('1000-01-01'))).toBe(3); // proleptic Gregorian: a Wednesday
    expect(fromDay(startOfWeek(toDay('2026-11-01')))).toBe('2026-10-26');
    expect(fromDay(startOfWeek(toDay('2026-11-02')))).toBe('2026-11-02');
    expect(dayOfMonth(toDay('2026-11-30'))).toBe(30);
    expect(fromDay(startOfNextMonth(toDay('2026-12-15')))).toBe('2027-01-01');
    expect(fromDay(startOfNextMonth(toDay('2024-01-31')))).toBe('2024-02-01');
  });

  it('format a day as that calendar date in both languages', () => {
    const day = toDay('2026-11-03');
    expect(normalizeSpaces(formatDay(day, 'ko'))).toBe('2026. 11. 3.');
    expect(normalizeSpaces(formatDay(day, 'en'))).toBe('Nov 3, 2026');
    expect(normalizeSpaces(formatDay(day, 'ko', 'monthDay'))).toBe('11. 3.');
    expect(formatDay(day, 'en', 'monthDay')).toBe('11/3');
    expect(normalizeSpaces(formatDay(day, 'en', 'month'))).toBe('November 2026');
  });
});
