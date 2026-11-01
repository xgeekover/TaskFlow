import { describe, expect, it } from 'vitest';

import { formatDate, formatDateTime, formatFileSize, formatPercent, formatTime } from '@/lib/format';

import { normalizeSpaces } from '../test-utils';

describe('locale and time zone formatting (FR-324, I-6)', () => {
  it('shows a timestamp in the user time zone and language (AC-326)', () => {
    expect(normalizeSpaces(formatDateTime('2026-10-25T15:30:00Z', 'ko', 'Asia/Seoul'))).toBe('2026. 10. 26. 오전 12:30');
    expect(normalizeSpaces(formatDateTime('2026-10-25T15:30:00Z', 'en', 'America/New_York'))).toBe(
      'Oct 25, 2026, 11:30 AM',
    );
  });

  it('formats a date-only value without shifting it by a time zone (AC-325, ADR-007 §3.6)', () => {
    expect(formatDate('2026-11-03', 'ko')).toBe('2026. 11. 3.');
    expect(formatDate('2026-11-03', 'en')).toBe('Nov 3, 2026');
  });

  it('falls back to the browser zone instead of throwing for an unknown zone', () => {
    expect(() => formatDateTime('2026-10-25T15:30:00Z', 'en', 'Mars/Base')).not.toThrow();
    expect(() => formatTime(new Date(0), 'ko', 'Not/AZone')).not.toThrow();
  });

  it('returns unparseable input as it is', () => {
    expect(formatDateTime('not a time', 'ko')).toBe('not a time');
    expect(formatDate('2026/11/03', 'en')).toBe('2026/11/03');
  });
});

describe('progress as a percentage (AC-325, A-08)', () => {
  it('rounds a 0–1 ratio to a whole percent in both languages — 0.375 is 38%', () => {
    expect(formatPercent(0.375, 'ko')).toBe('38%');
    expect(formatPercent(0.375, 'en')).toBe('38%');
    expect(formatPercent(0, 'ko')).toBe('0%');
    expect(formatPercent(1, 'en')).toBe('100%');
  });
});

describe('file sizes (FR-224)', () => {
  it('counts 1,024 bytes per KB like the server limit, whole bytes below 1 KB', () => {
    expect(formatFileSize(0, 'ko')).toBe('0 B');
    expect(formatFileSize(1023, 'en')).toBe('1,023 B');
    expect(formatFileSize(1024, 'ko')).toBe('1 KB');
    expect(formatFileSize(1536, 'en')).toBe('1.5 KB');
    expect(formatFileSize(20 * 1024 * 1024, 'ko')).toBe('20 MB');
    expect(formatFileSize(20 * 1024 * 1024 + 1, 'en')).toBe('20 MB');
    expect(formatFileSize(3 * 1024 * 1024 * 1024, 'en')).toBe('3 GB');
  });
});
