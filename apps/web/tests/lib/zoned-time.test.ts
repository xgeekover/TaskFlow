import { describe, expect, it } from 'vitest';

import { fromZonedInputValue, isZonedInputValue, toZonedInputValue } from '@/lib/zoned-time';

describe('DATETIME custom field values in the account time zone (D-007, FR-170)', () => {
  it('shows a UTC instant as the wall-clock time of the zone', () => {
    // AC-169: 2026-10-25T15:30:00Z is half past midnight the next day in Seoul.
    expect(toZonedInputValue('2026-10-25T15:30:00Z', 'Asia/Seoul')).toBe('2026-10-26T00:30');
    expect(toZonedInputValue('2026-10-25T15:30:00Z', 'America/New_York')).toBe('2026-10-25T11:30');
    // Midnight is 00, not 24 (hourCycle h23).
    expect(toZonedInputValue('2026-10-25T15:00:00Z', 'Asia/Seoul')).toBe('2026-10-26T00:00');
    // Seconds and microseconds are not shown (a value that is not changed is not sent back).
    expect(toZonedInputValue('2026-10-25T15:30:45.123456Z', 'Asia/Seoul')).toBe('2026-10-26T00:30');
  });

  it('sends the typed wall-clock time as UTC with Z and no fractional seconds', () => {
    expect(fromZonedInputValue('2026-10-26T00:30', 'Asia/Seoul')).toBe('2026-10-25T15:30:00Z');
    expect(fromZonedInputValue('2026-10-26T00:30:15', 'Asia/Seoul')).toBe('2026-10-25T15:30:15Z');
    expect(fromZonedInputValue('2026-01-01T00:00', 'UTC')).toBe('2026-01-01T00:00:00Z');
  });

  it('follows daylight saving time of the zone', () => {
    // New York: UTC−4 in summer, UTC−5 in winter.
    expect(fromZonedInputValue('2026-07-01T09:00', 'America/New_York')).toBe('2026-07-01T13:00:00Z');
    expect(fromZonedInputValue('2026-12-01T09:00', 'America/New_York')).toBe('2026-12-01T14:00:00Z');
    // A wall time the change skips (02:30 on 2026-03-08) still becomes one real instant next to it.
    const skipped = fromZonedInputValue('2026-03-08T02:30', 'America/New_York');
    expect(['2026-03-08T06:30:00Z', '2026-03-08T07:30:00Z']).toContain(skipped);
  });

  it('round-trips', () => {
    for (const zone of ['Asia/Seoul', 'America/New_York', 'Europe/London']) {
      expect(fromZonedInputValue(toZonedInputValue('2026-05-17T08:45:00Z', zone), zone)).toBe('2026-05-17T08:45:00Z');
    }
  });

  it('falls back to the browser zone for an unknown zone instead of failing', () => {
    expect(toZonedInputValue('2026-10-25T15:30:00Z', 'Mars/Olympus_Mons')).toMatch(/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/);
  });

  it('rejects what is not a real calendar time', () => {
    for (const value of ['', '2026-02-30T10:00', '2026-10-26T24:00', '2026-10-26 00:30', '2026-10-26T00:60', 'tomorrow']) {
      expect(isZonedInputValue(value), value).toBe(false);
      expect(fromZonedInputValue(value, 'Asia/Seoul'), value).toBeNull();
    }
    expect(toZonedInputValue('not a time', 'Asia/Seoul')).toBe('');
  });
});
