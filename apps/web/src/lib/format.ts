import type { AppLanguage } from '@/i18n/config';

/** UI language → `Intl` locale (FR-324: `ko-KR` / `en-US`). */
const INTL_LOCALES: Record<AppLanguage, string> = {
  ko: 'ko-KR',
  en: 'en-US',
};

export function toIntlLocale(language: AppLanguage): string {
  return INTL_LOCALES[language];
}

/**
 * `Intl.DateTimeFormat` with a user-chosen time zone. An unknown zone (e.g. a browser that lacks a new IANA id)
 * falls back to the browser's zone instead of throwing from a render.
 */
function dateTimeFormat(language: AppLanguage, options: Intl.DateTimeFormatOptions): Intl.DateTimeFormat {
  try {
    return new Intl.DateTimeFormat(toIntlLocale(language), options);
  } catch {
    const withoutZone = { ...options };
    delete withoutZone.timeZone;
    return new Intl.DateTimeFormat(toIntlLocale(language), withoutZone);
  }
}

/**
 * An API timestamp (ISO-8601 UTC, D-007) shown in the user's time zone, e.g. `2026. 10. 26. 오전 12:30` /
 * `Oct 25, 2026, 11:30 AM` (AC-326). Without `timeZone` the browser's zone is used (signed-out screens).
 */
export function formatDateTime(isoTimestamp: string, language: AppLanguage, timeZone?: string): string {
  const instant = new Date(isoTimestamp);
  if (Number.isNaN(instant.getTime())) {
    return isoTimestamp;
  }
  return dateTimeFormat(language, { dateStyle: 'medium', timeStyle: 'short', timeZone }).format(instant);
}

/** A clock time with seconds, e.g. when a rate limit ends (`오후 3:15:30` / `3:15:30 PM`). */
export function formatTime(instant: Date, language: AppLanguage, timeZone?: string): string {
  return dateTimeFormat(language, { timeStyle: 'medium', timeZone }).format(instant);
}

/**
 * A number in the UI language (`1,234.5`). With `decimalPlaces` (a NUMBER field's display hint — D-021) exactly that
 * many decimals are shown; without, the value as stored (at most 9 decimals — D-021b).
 */
export function formatNumber(value: number, language: AppLanguage, decimalPlaces: number | null = null): string {
  const options: Intl.NumberFormatOptions =
    decimalPlaces === null
      ? { maximumFractionDigits: 9 }
      : { minimumFractionDigits: decimalPlaces, maximumFractionDigits: decimalPlaces };
  return new Intl.NumberFormat(toIntlLocale(language), options).format(value);
}

/** Unit symbols of {@link formatFileSize}: international symbols, the same in every UI language (like `%`). */
const SIZE_UNITS = ['B', 'KB', 'MB', 'GB'] as const;

/**
 * A file size for people — `512 B`, `1.5 KB`, `20 MB` — counting 1 KB as 1,024 bytes like the server's upload limit
 * (`DataSize`), so a file at the limit reads "20 MB". The number is in the UI language (`1,023 B`, decimal point);
 * whole bytes below 1 KB, otherwise at most one decimal. `Intl`'s own unit names differ between ICU versions
 * ("byte", "kB", "바이트"), so the symbols are fixed here.
 */
export function formatFileSize(bytes: number, language: AppLanguage): string {
  let value = Math.max(0, bytes);
  let unit = 0;
  while (value >= 1024 && unit < SIZE_UNITS.length - 1) {
    value /= 1024;
    unit += 1;
  }
  const number = new Intl.NumberFormat(toIntlLocale(language), { maximumFractionDigits: unit === 0 ? 0 : 1 }).format(
    value,
  );
  return `${number} ${SIZE_UNITS[unit] ?? 'B'}`;
}

/**
 * A 0–1 ratio as a whole percentage in the UI language — `0.375` → `38%` (AC-325, A-08: rounded to an integer).
 */
export function formatPercent(ratio: number, language: AppLanguage): string {
  return new Intl.NumberFormat(toIntlLocale(language), { style: 'percent', maximumFractionDigits: 0 }).format(ratio);
}

const ISO_DATE = /^(\d{4})-(\d{2})-(\d{2})$/;

/**
 * A date-only value (`YYYY-MM-DD`) — `2026. 11. 3.` / `Nov 3, 2026` (AC-325). It is a calendar date, not an
 * instant, so it is never shifted by a time zone: `new Date('YYYY-MM-DD')` would read it as UTC midnight and show
 * the previous day west of UTC (ADR-007 §3.6). The parts are formatted as a UTC date instead.
 */
export function formatDate(isoDate: string, language: AppLanguage): string {
  const match = ISO_DATE.exec(isoDate);
  if (!match) {
    return isoDate;
  }
  const [, year, month, day] = match;
  const utcMidnight = new Date(Date.UTC(Number(year), Number(month) - 1, Number(day)));
  return dateTimeFormat(language, { dateStyle: 'medium', timeZone: 'UTC' }).format(utcMidnight);
}
