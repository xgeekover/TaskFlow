/**
 * Date-only values (`YYYY-MM-DD`, ADR-007 §3.6) as whole day numbers: days since 1970-01-01 on the UTC calendar.
 *
 * Nothing here builds a local `Date` from a date-only value or reads the browser's time zone, so a bar never moves
 * with the zone or across a DST change (a 25-hour day is still one day — D-067). The browser clock is never read
 * either: "today" is the server's `Timeline.today`, in the user's time zone (D-007).
 */
import { LIMITS } from '@/lib/limits';

const DAY_MS = 86_400_000;
const ISO_DATE = /^(\d{4})-(\d{2})-(\d{2})$/;

/** The day number of a `YYYY-MM-DD` date, or `null` when the text is not a real calendar date (`2026-02-30`). */
export function parseDay(iso: string): number | null {
  const match = ISO_DATE.exec(iso);
  if (!match) {
    return null;
  }
  const year = Number(match[1]);
  const month = Number(match[2]);
  const date = Number(match[3]);
  const time = Date.UTC(year, month - 1, date);
  const check = new Date(time);
  if (check.getUTCFullYear() !== year || check.getUTCMonth() !== month - 1 || check.getUTCDate() !== date) {
    return null;
  }
  return time / DAY_MS;
}

/** The day number of an API date. The contract only sends real dates, so anything else is a bug. */
export function toDay(iso: string): number {
  const day = parseDay(iso);
  if (day === null) {
    throw new Error(`Not a calendar date: ${iso}`);
  }
  return day;
}

/** The first and last day a request body may carry — the DB `DATE` range (D-063). */
export const FIRST_DAY = toDay(LIMITS.dateMin);
export const LAST_DAY = toDay(LIMITS.dateMax);

/** Keeps a day inside the range the API accepts. */
export function clampDay(day: number): number {
  return Math.min(LAST_DAY, Math.max(FIRST_DAY, day));
}

/** `YYYY-MM-DD` of a day number (four-digit years only — callers stay inside {@link FIRST_DAY}…{@link LAST_DAY}). */
export function fromDay(day: number): string {
  return new Date(day * DAY_MS).toISOString().slice(0, 10);
}

/** 0 = Sunday … 6 = Saturday, from the UTC calendar (the same answer in every zone; 1970-01-01 was a Thursday). */
export function weekday(day: number): number {
  return (((day + 4) % 7) + 7) % 7;
}

/** The Monday on or before a day. */
export function startOfWeek(day: number): number {
  return day - ((weekday(day) + 6) % 7);
}

/** 1–31. */
export function dayOfMonth(day: number): number {
  return new Date(day * DAY_MS).getUTCDate();
}

/** The first day of the month after the one `day` is in. */
export function startOfNextMonth(day: number): number {
  const date = new Date(day * DAY_MS);
  return Date.UTC(date.getUTCFullYear(), date.getUTCMonth() + 1, 1) / DAY_MS;
}

/** A UTC midnight `Date` for `Intl` formatting with `timeZone: 'UTC'` — never for arithmetic. */
export function dayToUtcDate(day: number): Date {
  return new Date(day * DAY_MS);
}
