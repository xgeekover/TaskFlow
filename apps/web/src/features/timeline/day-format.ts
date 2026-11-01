import { useMemo } from 'react';
import { useTranslation } from 'react-i18next';

import { type AppLanguage, toAppLanguage } from '@/i18n/config';
import { toIntlLocale } from '@/lib/format';

import { dayToUtcDate } from './day';

/**
 * How a day is written: `2026. 11. 3.` / `Nov 3, 2026`, the month heading `2026년 11월` / `November 2026`, or the
 * short `11. 3.` / `11/3` of the week scale's ticks. (The day scale's ticks are just the day of the month.)
 */
export type DayStyle = 'medium' | 'month' | 'monthDay';

const STYLES: Record<DayStyle, Intl.DateTimeFormatOptions> = {
  medium: { dateStyle: 'medium' },
  month: { year: 'numeric', month: 'long' },
  monthDay: { month: 'numeric', day: 'numeric' },
};

/**
 * One `Intl.DateTimeFormat` per language and style. Creating a formatter is far more expensive than using one, and
 * the chart names every bar and labels every visible day (`lib/format`'s `formatDate` builds a new one per call).
 */
const formatters = new Map<string, Intl.DateTimeFormat>();

function formatter(language: AppLanguage, style: DayStyle): Intl.DateTimeFormat {
  const key = `${language}|${style}`;
  let found = formatters.get(key);
  if (!found) {
    // A calendar date is formatted as the UTC date it is, so no time zone can shift it (ADR-007 §3.6).
    found = new Intl.DateTimeFormat(toIntlLocale(language), { ...STYLES[style], timeZone: 'UTC' });
    formatters.set(key, found);
  }
  return found;
}

export function formatDay(day: number, language: AppLanguage, style: DayStyle = 'medium'): string {
  return formatter(language, style).format(dayToUtcDate(day));
}

/** `formatDay` in the current UI language. */
export function useDayFormat(): (day: number, style?: DayStyle) => string {
  const { i18n } = useTranslation();
  const language = toAppLanguage(i18n.resolvedLanguage);
  return useMemo(() => (day: number, style?: DayStyle) => formatDay(day, language, style), [language]);
}
