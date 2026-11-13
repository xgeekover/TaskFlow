/**
 * The Phase 8 screen checks (testing-strategy §11 "Phase 8 점검", §13.9 — P8-T12): one call per screen state that runs
 * axe and the raw-key scan (`checkScreen`) and, in English, the chrome-language scan; the server error and the loading
 * state of a screen made on purpose with `page.route` (never a backend change); and the layout measurements of the
 * viewport smoke (NFR-102~104, NFR-065).
 *
 * The E2E sources compile without the DOM library (tsconfig.node.json), so everything that runs in the page is a
 * function over `unknown` values cast to the few members it reads, or a string.
 */
import { expect, type Locator, type Page, type Route } from '@playwright/test';

import { checkScreen, type KnownDefect, STUB_HEADER } from './fixtures';
import type { Language } from './i18n';

const HANGUL = /[가-힣]/;

/**
 * The language picker names each language in itself ("한국어" — on purpose, like every language menu), so that one
 * word is Korean in the English chrome.
 */
export const ENDONYMS: readonly string[] = ['한국어'];

/** The attributes that carry chrome text without being on screen: accessible names, tooltips, placeholders. */
const TEXT_ATTRIBUTES = ['aria-label', 'title', 'placeholder', 'alt'] as const;

/**
 * The texts of the screen chrome that contain Hangul (§10 I-8). `allowed` is user data stored in Korean (the default
 * project's name of an account that signed up in Korean, D-043) and the endonyms.
 *
 * The parts E2E-13 scanned first (P8-T13: the header, the navigation and the main area's headings, buttons and labels)
 * plus the rest of the chrome the T13 review (R1) named: Mantine's dialogs and menus (portals outside `main`), alerts
 * and toasts, live status texts and empty-state descriptions — that is, all of the body's text — and the text
 * attributes above, and the document title. A test that uses this keeps every other text on screen ASCII.
 */
export async function hangulInChrome(page: Page, allowed: readonly string[]): Promise<string[]> {
  const main = page.getByRole('main');
  const parts: Locator[] = [
    page.getByRole('banner'),
    page.getByRole('navigation'),
    main.getByRole('heading'),
    main.getByRole('button'),
    main.locator('label'),
    page.getByRole('dialog'),
    page.getByRole('alert'),
    page.getByRole('status'),
    page.locator('body'),
  ];
  const texts: string[] = [];
  for (const part of parts) {
    texts.push(...(await part.allInnerTexts()));
  }
  texts.push(
    ...(await page.locator(TEXT_ATTRIBUTES.map((name) => `[${name}]`).join(',')).evaluateAll(
      (elements: unknown[], names: readonly string[]) =>
        elements.flatMap((element) =>
          names.map((name) => (element as { getAttribute(n: string): string | null }).getAttribute(name) ?? ''),
        ),
      TEXT_ATTRIBUTES,
    )),
  );
  texts.push(await page.title());
  const found = new Set<string>();
  for (const text of texts) {
    const rest = allowed.reduce((remaining, word) => remaining.split(word).join(''), text);
    for (const line of rest.split('\n')) {
      if (HANGUL.test(line)) {
        found.add(line.replace(/\s+/g, ' ').trim());
      }
    }
  }
  return [...found];
}

/**
 * One screen state of the Phase 8 checklist: axe serious/critical 0 and no raw keys (`checkScreen`), and in English no
 * Hangul in the chrome (NFR-064). Soft like `checkScreen` — the walk goes on, so one finding does not hide the next.
 * The screen name carries the checklist row (`SCR-nn <state>`), the language is added here.
 */
export async function checkState(
  page: Page,
  lang: Language,
  screen: string,
  { allowed = [], defects = [] }: { allowed?: readonly string[]; defects?: readonly KnownDefect[] } = {},
): Promise<void> {
  const name = `${screen} (${lang})`;
  await checkScreen(page, name, defects);
  if (lang === 'en') {
    expect.soft(await hangulInChrome(page, [...ENDONYMS, ...allowed]), `Hangul in the chrome of "${name}"`).toEqual([]);
  }
}

function matches(route: Route, method: string, path: RegExp): boolean {
  const request = route.request();
  return request.method() === method && path.test(new URL(request.url()).pathname);
}

/**
 * Answers `method` requests on paths matching `path` with the contract's 500 problem (`INTERNAL_ERROR`, RFC 9457 +
 * TaskFlow extensions — every field present, D-028) instead of passing them on: the "server error" state of a screen.
 * The answers carry {@link STUB_HEADER}; the automatic checks accept a 500 only with it and only when the test declared
 * it (`watch.allowApiError(…, 500)`), so a real 500 of the API still fails the test. Resolves the function that ends
 * the stub.
 */
export async function failWithServerError(page: Page, method: string, path: RegExp): Promise<() => Promise<void>> {
  const handler = async (route: Route) => {
    if (!matches(route, method, path)) {
      return route.fallback();
    }
    const instance = new URL(route.request().url()).pathname;
    return route.fulfill({
      status: 500,
      contentType: 'application/problem+json',
      headers: { [STUB_HEADER]: 'server-error' },
      body: JSON.stringify({
        type: 'urn:taskflow:problem:internal-error',
        title: 'Internal Server Error',
        status: 500,
        detail: null,
        instance,
        code: 'INTERNAL_ERROR',
        fieldErrors: [],
        traceId: STUB_TRACE_ID,
        currentVersion: null,
      }),
    });
  };
  await page.route('**/api/v1/**', handler);
  return () => page.unroute('**/api/v1/**', handler);
}

/**
 * The Phase 8 defects found by this sweep that are still open (testing-strategy §11 "Phase 8 결함" — P8-FIX-F<n>).
 * Each is passed only to the screen state where it occurs; fixing it turns that check red until the entry is removed.
 */
export const DEFECTS = {
  /**
   * SCR-08 workflow tab, English only: the "Make default" button's accessible name "Make 'In Progress' default" does
   * not contain its visible text "Make default" (WCAG 2.5.3) — `src/i18n/en/workflow.json` `statuses.makeDefaultFor`.
   * Korean is fine ("'진행 중' 기본으로 지정" contains "기본으로 지정").
   */
  workflowMakeDefaultEn: {
    id: 'DEF-20261110-01',
    rule: 'label-content-name-mismatch',
    target: `button[aria-label="Make 'In Progress' default"]`,
  },
  /**
   * SCR-08 overview below about 1050 px (here 1024 × 768 and 360 × 740, both languages): the "by assignee" table
   * (`src/features/dashboard/ProjectTaskStats.tsx` — `Table.ScrollContainer minWidth={760}`) scrolls sideways but holds
   * nothing focusable, so a keyboard cannot scroll it (WCAG 2.1.1; axe `scrollable-region-focusable`, serious). At the
   * default 1280 px it fits and axe passes.
   */
  assigneeTableScrollNarrow: {
    id: 'DEF-20261113-03',
    rule: 'scrollable-region-focusable',
    target:
      '.m_6d731127.mantine-Stack-root:nth-child(6) > .m_a100c15.mantine-TableScrollContainer-scrollContainer.m_d57069b5 > ' +
      '.m_c0783ff9.mantine-ScrollArea-viewport[data-offset-scrollbars="x"]',
  },
} as const satisfies Record<string, KnownDefect>;

/** The trace id of the stubbed 500 — the screen shows it with the general error (requirements §7.1, FR-326). */
export const STUB_TRACE_ID = 'e2e-stub-trace-500';

/**
 * Holds `method` requests on paths matching `path` until the returned `release` is called, then passes them on: the
 * loading state of a screen, observed for as long as the test needs (no timing involved). `held` is how many such
 * requests are being held right now — the screen's query is on its way, not yet asked or already answered.
 */
export async function holdRequests(
  page: Page,
  method: string,
  path: RegExp,
): Promise<{ held: () => number; release: () => Promise<void> }> {
  let open: () => void = () => undefined;
  const gate = new Promise<void>((resolve) => {
    open = resolve;
  });
  let held = 0;
  const handler = async (route: Route) => {
    if (!matches(route, method, path)) {
      return route.fallback();
    }
    held += 1;
    await gate;
    held -= 1;
    return route.fallback();
  };
  await page.route('**/api/v1/**', handler);
  return {
    held: () => held,
    release: async () => {
      open();
      await page.unroute('**/api/v1/**', handler);
    },
  };
}

// ── Viewports (NFR-101~104, NFR-065) ─────────────────────────────────────────────────────────────────────────────────

/** The two Phase 8 smoke sizes (testing-strategy §3.4): a tablet in landscape and a small phone. */
export const TABLET = { width: 1024, height: 768 } as const;
export const PHONE = { width: 360, height: 740 } as const;

/** NFR-104: a primary touch target on the phone is at least 44 × 44 CSS px. */
export const MIN_TOUCH_TARGET = 44;

/**
 * 200 % zoom of a 1280 × 720 window (testing-strategy §11 "200% 확대", WCAG 1.4.4/1.4.10). Chromium's page zoom makes a
 * CSS pixel two device pixels: the page then lays out in a 640 × 360 CSS px window with `devicePixelRatio` 2, and its
 * media queries see 640 px. A 640 × 360 viewport with `deviceScaleFactor: 2` gives the page those same numbers (the
 * emulation, measured with the bundled Chromium 2026-11-13: `innerWidth` 640, `devicePixelRatio` 2, `(min-width: 48em)`
 * false). `deviceScaleFactor` alone would only sharpen the pixels, and CSS `zoom` would keep the 1280 px media queries —
 * neither is page zoom. Not covered: the zoom control itself (browser UI — headless has none) and per-site zoom memory.
 */
export const ZOOM_200 = { viewport: { width: 640, height: 360 }, deviceScaleFactor: 2 } as const;

/** The page's own width against the window's: more means the whole page scrolls sideways (NFR-103). */
export async function pageOverflow(page: Page): Promise<{ scrollWidth: number; clientWidth: number }> {
  return page.evaluate<{ scrollWidth: number; clientWidth: number }>(
    '({ scrollWidth: document.documentElement.scrollWidth, clientWidth: document.documentElement.clientWidth })',
  );
}

/**
 * The areas that scroll sideways on their own by design (NFR-103): the board's columns (`TaskBoard` `#board-columns`),
 * the gantt (`GanttChart` `.tf-gantt-scroller`) and wide tables (Mantine `Table.ScrollContainer` — a ScrollArea whose
 * viewport scrolls). `layoutProblems` exempts controls inside these, and only these, from "outside the window".
 */
const INNER_SCROLLERS = '#board-columns, .tf-gantt-scroller, .mantine-TableScrollContainer-scrollContainer .mantine-ScrollArea-viewport';

/**
 * No sideways scrolling of the whole page — the board and the gantt scroll inside their own area (NFR-103): neither the
 * document nor the main content area (a page-level wrapper that scrolled would hide its overflow from the document).
 */
export async function expectNoPageScroll(page: Page, screen: string): Promise<void> {
  const { scrollWidth, clientWidth } = await pageOverflow(page);
  expect.soft(scrollWidth, `page width of "${screen}" (window ${clientWidth} px)`).toBeLessThanOrEqual(clientWidth);
  const main = await page
    .getByRole('main')
    .evaluate((element: unknown) => {
      const { scrollWidth: wide, clientWidth: box } = element as { scrollWidth: number; clientWidth: number };
      return { wide, box };
    });
  expect.soft(main.wide, `width of the main content of "${screen}" (its box ${main.box} px)`).toBeLessThanOrEqual(main.box);
}

export interface TargetSize {
  name: string;
  width: number;
  height: number;
}

/** The rendered size of each target (its border box, CSS px). */
export async function targetSizes(targets: readonly { name: string; locator: Locator }[]): Promise<TargetSize[]> {
  const sizes: TargetSize[] = [];
  for (const { name, locator } of targets) {
    const box = await locator.boundingBox();
    sizes.push({ name, width: Math.round((box?.width ?? 0) * 10) / 10, height: Math.round((box?.height ?? 0) * 10) / 10 });
  }
  return sizes;
}

/** The targets smaller than 44 × 44 CSS px in either direction (NFR-104). */
export function tooSmall(sizes: readonly TargetSize[]): TargetSize[] {
  return sizes.filter((size) => size.width < MIN_TOUCH_TARGET || size.height < MIN_TOUCH_TARGET);
}

/**
 * Buttons, tabs, links and menu items whose text breaks the layout at this width (NFR-065 — long English at 360 px):
 * - **outside**: the control reaches past the window (and is not inside one of the areas that scroll on their own by
 *   design — board, gantt, wide tables: {@link INNER_SCROLLERS}; any other sideways scroller does not excuse it);
 * - **clipped**: its text is cut off without an ellipsis;
 * - **truncated without the full text**: cut off with an ellipsis, but the full text is neither in the control's
 *   accessible name nor in a tooltip (`title`). A name taken from the content is the whole text whatever CSS cuts off,
 *   so only an `aria-label` that leaves the text out counts here (NFR-065: "말줄임 시 전체 텍스트 툴팁/접근 가능한 이름");
 * - **overlapping**: two such controls of the same layer cover each other (neither inside the other). A layer is a
 *   portal (dialogs, menus, dropdowns — Mantine's `[data-portal]`), a fixed or sticky box (the header, the navigation
 *   drawer, a table's sticky column) or the page itself: a layer covering another is the design, not the text's doing.
 * Left out: what is not there for the user — hidden from assistive tech, `inert` (the collapsed phone navigation is
 * only moved off-screen), the skip link (off-screen until focused), 1 px visually-hidden elements, toasts (they float
 * over the page on purpose) and the TanStack Query devtools button (dev server only).
 * Each entry is the control's text with what is wrong.
 */
export async function layoutProblems(page: Page): Promise<string[]> {
  return page.evaluate<string[]>(`(() => {
    const width = document.documentElement.clientWidth;
    const inScroller = (el) => {
      for (let node = el.parentElement; node && node !== document.body; node = node.parentElement) {
        if (node.matches(${JSON.stringify(INNER_SCROLLERS)}) && /(auto|scroll)/.test(getComputedStyle(node).overflowX) &&
          node.scrollWidth > node.clientWidth) return true;
      }
      return false;
    };
    const label = (el) => (el.innerText || el.getAttribute('aria-label') || '').replace(/\\s+/g, ' ').trim();
    const controls = [...document.querySelectorAll('button, a[href], [role="tab"], [role="menuitem"]')].filter(
      (el) => el.getClientRects().length > 0 &&
        !el.closest('[aria-hidden="true"], [inert], .tsqd-parent-container, .skip-link, .mantine-Notifications-root') &&
        getComputedStyle(el).visibility !== 'hidden' &&
        el.getBoundingClientRect().width > 1 && el.getBoundingClientRect().height > 1,
    );
    const found = [];
    for (const el of controls) {
      const box = el.getBoundingClientRect();
      if ((box.right > width + 1 || box.left < -1) && !inScroller(el)) found.push(label(el) + ' [outside the window]');
      for (const node of [el, ...el.querySelectorAll('*')]) {
        const style = getComputedStyle(node);
        if (style.overflow === 'visible' && style.overflowX === 'visible') continue;
        if (node.scrollWidth <= node.clientWidth + 1) continue;
        if (style.textOverflow !== 'ellipsis') {
          found.push(label(el) + ' [clipped]');
          break;
        }
        const full = (node.innerText || '').replace(/\\s+/g, ' ').trim();
        const name = el.getAttribute('aria-label');
        const tooltip = node.getAttribute('title') || el.getAttribute('title') || '';
        if (full && name !== null && !name.includes(full) && !tooltip.includes(full)) {
          found.push(label(el) + ' [truncated; the full text is in neither its name nor a tooltip]');
          break;
        }
      }
    }
    const layerOf = (el) => {
      const portal = el.closest('[data-portal]');
      if (portal) return portal;
      for (let node = el; node && node !== document.body; node = node.parentElement) {
        if (/^(fixed|sticky)$/.test(getComputedStyle(node).position)) return node;
      }
      return document.body;
    };
    const boxes = controls.filter((el) => !inScroller(el)).map((el) => [el, el.getBoundingClientRect(), layerOf(el)]);
    for (let i = 0; i < boxes.length; i += 1) {
      for (let j = i + 1; j < boxes.length; j += 1) {
        const [a, ra, la] = boxes[i];
        const [b, rb, lb] = boxes[j];
        if (la !== lb || a.contains(b) || b.contains(a)) continue;
        const x = Math.min(ra.right, rb.right) - Math.max(ra.left, rb.left);
        const y = Math.min(ra.bottom, rb.bottom) - Math.max(ra.top, rb.top);
        if (x > 1 && y > 1) found.push(label(a) + ' / ' + label(b) + ' [overlapping]');
      }
    }
    return found;
  })()`);
}

/**
 * The layout checks of one screen state at the current viewport, after the checks of every state (`checkState` — it
 * also waits until the screen is still): no sideways scrolling of the whole page (NFR-103 — the board, the gantt and
 * wide tables scroll inside their own area) and no control broken by its text (NFR-065, `layoutProblems`). Measured
 * where the page is — scrolling would change what is open (Mantine hides a menu whose button leaves the window). Soft,
 * like `checkScreen`. The screen name gets the viewport, so each checklist cell of §11 has its own line in the report.
 */
export async function checkLayout(
  page: Page,
  lang: Language,
  screen: string,
  options: { allowed?: readonly string[]; defects?: readonly KnownDefect[] } = {},
): Promise<void> {
  const { width, height } = page.viewportSize() ?? { width: 0, height: 0 };
  const name = `${screen} ${width}×${height}`;
  await checkState(page, lang, name, options);
  await expectNoPageScroll(page, `${name} (${lang})`);
  expect.soft(await layoutProblems(page), `controls broken by their text on "${name} (${lang})" (NFR-065)`).toEqual([]);
}
