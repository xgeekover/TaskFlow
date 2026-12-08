/**
 * Small screen helpers shared by the flows: values formatted the way the app shows them (by the browser's own ICU, so
 * Node's ICU version never matters), waiting for the one API write a click sends — or proving that a step sent none —
 * and opening a combobox's options.
 */
import { expect, type Locator, type Page, type Request, type Response } from '@playwright/test';

import { intlLocale, type Language } from './i18n';

/** `text` as a literal inside a regular expression. */
export function escapeRegExp(text: string): string {
  return text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

/** A pattern matching `text` anywhere — an accessible description joins an input's hint and its error message. */
export function containing(text: string): RegExp {
  return new RegExp(escapeRegExp(text));
}

/** A pattern matching names that start with `text` — a gantt bar's name is its title, then its dates and status. */
export function startingWith(text: string): RegExp {
  return new RegExp(`^${escapeRegExp(text)}`);
}

export interface Point {
  x: number;
  y: number;
}

/** The middle of an element in viewport coordinates (where Playwright's mouse works) — it must be on screen. */
export async function middleOf(locator: Locator): Promise<Point> {
  const box = await locator.boundingBox();
  if (!box) {
    throw new Error(`${String(locator)} is not on screen`);
  }
  return { x: box.x + box.width / 2, y: box.y + box.height / 2 };
}

/**
 * A mouse drag made the way a person makes one (testing-strategy §3.4 "드래그"): press, a small first move, travel in
 * steps, release — one `locator.dragTo()` may not start a pointer-event drag, and both the board and the gantt start a
 * drag only after the pointer has travelled a few pixels (D-067, D-068). `whileDragging` runs before the release, for
 * what the screen shows during the drag.
 */
export async function dragWithMouse(
  page: Page,
  from: Point,
  to: Point,
  { steps = 15, whileDragging }: { steps?: number; whileDragging?: () => Promise<void> } = {},
): Promise<void> {
  await page.mouse.move(from.x, from.y);
  await page.mouse.down();
  await page.mouse.move(from.x + 2, from.y, { steps: 2 });
  await page.mouse.move(to.x, to.y, { steps });
  await whileDragging?.();
  await page.mouse.up();
}

/**
 * Whether `target` is the focused element, now. A function, not a string: `locator.evaluate('(el) => …')` returns the
 * function itself (undefined once serialised) instead of calling it. The E2E sources compile without the DOM library
 * (tsconfig.node.json), so the page's `document` is reached through `globalThis`.
 */
export async function hasFocus(target: Locator): Promise<boolean> {
  return target.evaluate((element: unknown) => {
    const { document } = globalThis as unknown as { document: { activeElement: unknown } };
    return element === document.activeElement;
  });
}

/**
 * Presses Tab until `target` has the focus — at most `max` presses, then the focus assertion fails. A keyboard path,
 * not a fixed count: Chromium's date input takes a Tab for each of its stops (year, month, day, calendar button).
 */
export async function tabTo(page: Page, target: Locator, max = 12): Promise<number> {
  for (let presses = 0; presses < max; presses += 1) {
    if (await hasFocus(target)) {
      return presses;
    }
    await page.keyboard.press('Tab');
  }
  await expect(target, `reached with at most ${max} Tab presses`).toBeFocused({ timeout: 1_000 });
  return max;
}

/**
 * Lets the page run the zero-delay timers queued so far (two fresh 0 ms timers run after them). Mantine 9.7.3 finishes
 * some key presses in such timers: its focus trap re-checks a Tab (or Shift+Tab) out of a native date input there (and
 * moves the focus to the control after the date when it finds it elsewhere), its combobox moves the option index when
 * the list opens. Under load a key sent before them lands on another control (DEF-20261116-01: the Enter meant for
 * "Create" reached "Cancel", which closes the dialog). A person's next key comes after them, so the steps that depend
 * on one wait — every keyboard walk out of a date input inside a Mantine dialog uses `tabToSettled`, then `settled` and
 * a check that the target still has the focus right before its Enter or Space.
 */
export async function settled(page: Page): Promise<void> {
  await page.evaluate('new Promise((resolve) => setTimeout(() => setTimeout(resolve, 0), 0))');
}

/** Like `tabTo`, but the page settles (see `settled`) after each Tab before the focus is read. */
export async function tabToSettled(page: Page, target: Locator, max: number): Promise<void> {
  for (let presses = 0; presses < max; presses += 1) {
    await settled(page);
    if (await hasFocus(target)) {
      return;
    }
    await page.keyboard.press('Tab');
  }
  await settled(page);
  await expect(target, `reached with at most ${max} Tab presses`).toBeFocused({ timeout: 1_000 });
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

/**
 * Counts the page's `/api/` requests in flight from now on: the returned function says how many there are. A tree move
 * is done only when every view has reloaded (`use-tree-moves` refuses a key pressed before that as "busy"), so a test
 * polls it down to 0 before the next key (E2E-16, K-9 — WBS-13 review R6).
 */
export function apiRequestsInFlight(page: Page): () => number {
  const inFlight = new Set<Request>();
  const isApi = (request: Request) => new URL(request.url()).pathname.startsWith('/api/');
  const finished = (request: Request) => {
    inFlight.delete(request);
  };
  page.on('request', (request) => {
    if (isApi(request)) {
      inFlight.add(request);
    }
  });
  page.on('requestfinished', finished);
  page.on('requestfailed', finished);
  return () => inFlight.size;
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

/**
 * `YYYY-MM-DD` plus whole days on the UTC calendar — no local time involved, so the result depends only on the date
 * given (e.g. the server's `today`, D-081), never on the machine's clock or zone.
 */
export function addDays(isoDate: string, days: number): string {
  const [year = 0, month = 1, day = 1] = isoDate.split('-').map(Number);
  return new Date(Date.UTC(year, month - 1, day + days)).toISOString().slice(0, 10);
}

/** A 0–1 ratio as the app shows it (src/lib/format.ts `formatPercent` — rounded to a whole percent, A-08). */
export async function shownPercent(page: Page, ratio: number, lang: Language): Promise<string> {
  return page.evaluate(
    ({ value, locale }) => new Intl.NumberFormat(locale, { style: 'percent', maximumFractionDigits: 0 }).format(value),
    { value: ratio, locale: intlLocale(lang) },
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
 * A file size as the app shows it (src/lib/format.ts `formatFileSize`): 1 KB = 1,024 bytes, whole bytes below 1 KB,
 * otherwise at most one decimal in the UI language, with the fixed unit symbols.
 */
export async function shownFileSize(page: Page, bytes: number, lang: Language): Promise<string> {
  return page.evaluate(
    ({ size, locale }) => {
      const units = ['B', 'KB', 'MB', 'GB'];
      let value = Math.max(0, size);
      let unit = 0;
      while (value >= 1024 && unit < units.length - 1) {
        value /= 1024;
        unit += 1;
      }
      const number = new Intl.NumberFormat(locale, { maximumFractionDigits: unit === 0 ? 0 : 1 }).format(value);
      return `${number} ${units[unit] ?? 'B'}`;
    },
    { size: bytes, locale: intlLocale(lang) },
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

/**
 * Like {@link apiResponseTo} for an action that sends `count` such requests at once (several files chosen together —
 * each is its own upload). Resolves their responses in arrival order once all have come.
 */
export async function apiResponsesTo(
  page: Page,
  method: string,
  path: string,
  count: number,
  action: () => Promise<void>,
): Promise<Response[]> {
  const seen: Response[] = [];
  const record = (response: Response) => {
    if (response.request().method() === method && new URL(response.url()).pathname === path) {
      seen.push(response);
    }
  };
  page.on('response', record);
  try {
    await action();
    await expect.poll(() => seen.length, { message: `${count} answers to ${method} ${path}`, timeout: 30_000 }).toBe(count);
  } finally {
    page.off('response', record);
  }
  return seen;
}

/** The status name in the UI language (D-015: the server names statuses in both). */
export function statusNameIn(lang: Language, status: { nameKo: string; nameEn: string } | undefined): string {
  if (!status) {
    throw new Error('status not found');
  }
  return lang === 'ko' ? status.nameKo : status.nameEn;
}
