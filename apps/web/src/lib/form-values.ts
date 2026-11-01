import { z } from 'zod';

import { validationMessage } from '@/i18n/messages';

import { LIMITS } from './limits';

const ISO_DATE = /^(\d{4})-(\d{2})-(\d{2})$/;

/**
 * A real calendar date in the API's date-only format `YYYY-MM-DD` (D-007). Native date inputs produce this format or
 * an empty string; the round trip also rejects impossible dates such as `2026-02-30`.
 */
export function isIsoDate(value: string): boolean {
  const match = ISO_DATE.exec(value);
  if (!match) {
    return false;
  }
  const [, year, month, day] = match.map(Number);
  if (year === undefined || month === undefined || day === undefined) {
    return false;
  }
  // Not `Date.UTC(year, …)`: it reads the years 0–99 as 1900–1999, so `0001-01-01` would not round-trip.
  const date = new Date(0);
  date.setUTCFullYear(year, month - 1, day);
  return date.getUTCFullYear() === year && date.getUTCMonth() === month - 1 && date.getUTCDate() === day;
}

/**
 * Whether a `YYYY-MM-DD` date lies in the range the server stores (D-063: 1000-01-01 ~ 9999-12-31 — the DB `DATE`
 * range). `isIsoDate` alone lets years 0000–0999 through, which the server refuses (400 `OUT_OF_RANGE`).
 */
export function isDateInRange(value: string): boolean {
  return value >= LIMITS.dateMin && value <= LIMITS.dateMax;
}

/** The earliest and latest instants the server stores (`DATETIME(6)`, D-063). */
const INSTANT_MIN = Date.UTC(1000, 0, 1);
const INSTANT_MAX = Date.UTC(9999, 11, 31, 23, 59, 59, 999);

/** Whether a UTC instant (`…Z`) lies in the stored range (D-063); the year is that of the instant, not the wall clock. */
export function isInstantInRange(isoInstant: string): boolean {
  const instant = Date.parse(isoInstant);
  return !Number.isNaN(instant) && instant >= INSTANT_MIN && instant <= INSTANT_MAX;
}

/** An optional date input: empty, or a valid `YYYY-MM-DD` the server can store (D-063). */
export const optionalDateSchema = z
  .string()
  .refine((value) => value === '' || isIsoDate(value), validationMessage('dateInvalid'))
  .refine((value) => value === '' || !isIsoDate(value) || isDateInRange(value), validationMessage('dateOutOfRange'));

/**
 * `startDate ≤ dueDate` when both are set (D-022, FR-046 — the same day is allowed). The message goes to the due
 * date, next to which the server's 422 `INVALID_SCHEDULE` is shown too. ISO dates compare correctly as strings.
 */
export function checkSchedule(startDate: string, dueDate: string, context: z.RefinementCtx): void {
  if (isIsoDate(startDate) && isIsoDate(dueDate) && startDate > dueDate) {
    context.addIssue({ code: 'custom', path: ['dueDate'], message: validationMessage('scheduleOrder') });
  }
}

/** Form text → request value: an empty (or blank) input means "none" (`null`), anything else is sent unchanged. */
export function blankToNull(value: string): string | null {
  return value.trim() === '' ? null : value;
}
