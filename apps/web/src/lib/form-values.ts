import { z } from 'zod';

import { validationMessage } from '@/i18n/messages';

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
  const date = new Date(Date.UTC(year, month - 1, day));
  return date.getUTCFullYear() === year && date.getUTCMonth() === month - 1 && date.getUTCDate() === day;
}

/** An optional date input: empty, or a valid `YYYY-MM-DD`. */
export const optionalDateSchema = z
  .string()
  .refine((value) => value === '' || isIsoDate(value), validationMessage('dateInvalid'));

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
