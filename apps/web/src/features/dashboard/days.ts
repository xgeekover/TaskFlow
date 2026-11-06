import { parseDay } from '@/features/timeline/day';

/**
 * How many days a task is overdue: the server's `today` (the overview's — my time zone, D-007) minus its due date, in
 * whole calendar days (FR-263, D-081). Both are date-only values counted on the UTC calendar, so neither the browser's
 * clock nor its time zone takes part. `null` when either date is missing or not a calendar date.
 */
export function overdueDays(today: string, dueDate: string | null): number | null {
  if (dueDate === null) {
    return null;
  }
  const todayDay = parseDay(today);
  const dueDay = parseDay(dueDate);
  return todayDay === null || dueDay === null ? null : todayDay - dueDay;
}
