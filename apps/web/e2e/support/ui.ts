/**
 * Small screen helpers shared by the flows: values formatted the way the app shows them (by the browser's own ICU, so
 * Node's ICU version never matters), waiting for the one API write a click sends — or proving that a step sent none —
 * and opening a combobox's options.
 */
import { expect, type Locator, type Page, type Request, type Response } from '@playwright/test';

import { intlLocale, type Language } from './i18n';

/** A pattern matching `text` anywhere — an accessible description joins an input's hint and its error message. */
export function containing(text: string): RegExp {
  return new RegExp(text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'));
}

/** The options of a combobox's dropdown, opened by a click (Mantine renders it in a portal, one open at a time). */
export async function openOptions(page: Page, combobox: Locator): Promise<Locator> {
  await combobox.click();
  await expect(combobox).toHaveAttribute('aria-expanded', 'true');
  const options = page.getByRole('listbox').getByRole('option');
  await expect(options.first()).toBeVisible();
  return options;
}

/**
 * Records the browser's requests of `method` on exactly `path` (`/api/v1/...`) while `action` runs and until `settled`
 * holds — for steps whose point is that the screen sends nothing (a check made before sending). Resolves the URLs seen.
 */
export async function requestsDuring(
  page: Page,
  method: string,
  path: string,
  action: () => Promise<void>,
  settled: () => Promise<void>,
): Promise<string[]> {
  const seen: string[] = [];
  const record = (request: Request) => {
    if (request.method() === method && new URL(request.url()).pathname === path) {
      seen.push(request.url());
    }
  };
  page.on('request', record);
  try {
    await action();
    await settled();
  } finally {
    page.off('request', record);
  }
  return seen;
}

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
