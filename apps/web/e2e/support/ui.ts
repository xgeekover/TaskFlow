/**
 * Small screen helpers shared by the flows: values formatted the way the app shows them (by the browser's own ICU, so
 * Node's ICU version never matters), and waiting for the one API write a click sends.
 */
import type { Page, Response } from '@playwright/test';

import { intlLocale, type Language } from './i18n';

/** A date-only value as the app shows it (src/lib/format.ts `formatDate` — a calendar date, never shifted). */
export async function shownDate(page: Page, isoDate: string, lang: Language): Promise<string> {
  return page.evaluate(
    ({ value, locale }) => {
      const [year, month, day] = value.split('-').map(Number);
      return new Intl.DateTimeFormat(locale, { dateStyle: 'medium', timeZone: 'UTC' }).format(
        new Date(Date.UTC(year ?? 0, (month ?? 1) - 1, day ?? 1)),
      );
    },
    { value: isoDate, locale: intlLocale(lang) },
  );
}

/** An API instant as the app shows it in the account's time zone (`formatDateTime`, D-007). */
export async function shownDateTime(page: Page, instant: string, timeZone: string, lang: Language): Promise<string> {
  return page.evaluate(
    ({ value, zone, locale }) =>
      new Intl.DateTimeFormat(locale, { dateStyle: 'medium', timeStyle: 'short', timeZone: zone }).format(
        new Date(value),
      ),
    { value: instant, zone: timeZone, locale: intlLocale(lang) },
  );
}

/**
 * Runs `action` (a click) and resolves the response of the API request it sends — `method` on exactly `path`
 * (`/api/v1/...`). Waiting for it, not for a toast, keeps one save from being mistaken for the previous one.
 */
export async function apiResponseTo(
  page: Page,
  method: string,
  path: string,
  action: () => Promise<void>,
): Promise<Response> {
  const response = page.waitForResponse(
    (candidate) => candidate.request().method() === method && new URL(candidate.url()).pathname === path,
  );
  await action();
  return response;
}

/** The status name in the UI language (D-015: the server names statuses in both). */
export function statusNameIn(lang: Language, status: { nameKo: string; nameEn: string } | undefined): string {
  if (!status) {
    throw new Error('status not found');
  }
  return lang === 'ko' ? status.nameKo : status.nameEn;
}
