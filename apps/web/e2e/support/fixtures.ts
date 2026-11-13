/**
 * `test`/`expect` for every E2E spec (testing-strategy §3.4 "fixtures.ts"):
 * - `t` — messages in the project's UI language (`ko`, or `en` for the `@en` project);
 * - `watch` (automatic) — fails the test on page errors, console errors, API 5xx, unexpected API 4xx, and API calls
 *   that leave the page's origin or `/api/v1` (§3.4 "E2E 자동 감시"). A test announces each 4xx it provokes with
 *   `watch.allowApiError(…)`;
 * - `openPage` — another signed-out browser (a second user) with the same project options and the same watch;
 * - `newApi` — an API client of its own (one cookie jar = one signed-in user, a browserless second user) for test data
 *   and forced requests; it talks to the same origin as the browser (support/api.ts);
 * - `checkScreen` — axe (serious/critical = 0, D-045 P-11) plus a scan for raw translation keys.
 */
import AxeBuilder from '@axe-core/playwright';
import { type APIRequestContext, test as base, expect, type BrowserContext, type Page } from '@playwright/test';

import { type Language, languageOf, type MessageKey, type MessageValues, translate } from './i18n';
import { API_PORTS, E2E_WEB_ORIGIN } from './start-api';

export { expect };

interface AllowedApiError {
  method: string;
  path: RegExp;
  status: number;
}

/** "Am I signed in?" — every signed-out screen asks, and 401 is the documented answer (contract `getCurrentUser`). */
const ALWAYS_ALLOWED: readonly AllowedApiError[] = [{ method: 'GET', path: /^\/api\/v1\/auth\/me$/, status: 401 }];

const FAILED_LOAD = /^Failed to load resource: the server responded with a status of \d{3}/;

/**
 * The header of an answer the test made itself with `page.route` (support/screens.ts `failWithServerError` — a
 * screen's "server error" state). The API never sends it, so a 5xx without it is always the API's own and always fails.
 */
export const STUB_HEADER = 'x-e2e-stub';

export class PageWatch {
  private readonly problems: string[] = [];
  private readonly allowed: AllowedApiError[] = [...ALWAYS_ALLOWED];
  private readonly origin: string;

  constructor(baseURL: string) {
    this.origin = new URL(baseURL).origin;
  }

  /**
   * Declares a 4xx answer the test provokes on purpose (its browser console line is then expected too) — or a 5xx the
   * test answers itself with {@link STUB_HEADER}.
   */
  allowApiError(method: string, path: RegExp, status: number): void {
    this.allowed.push({ method, path, status });
  }

  attach(page: Page): void {
    page.on('pageerror', (error) => this.problems.push(`page error: ${error.message}`));
    page.on('console', (message) => {
      if (message.type() !== 'error') {
        return;
      }
      // Chromium logs every non-2xx fetch as a console error. API answers are judged by the response check below,
      // which knows the method and the allowed list; any other failed resource is a problem.
      if (FAILED_LOAD.test(message.text()) && this.isApi(message.location().url)) {
        return;
      }
      this.problems.push(`console error: ${message.text()} (${message.location().url})`);
    });
    page.on('request', (request) => {
      const url = new URL(request.url());
      if (API_PORTS.includes(Number(url.port)) || (url.pathname.startsWith('/api/') && !this.isApi(request.url()))) {
        // D-012, NFR-017: the browser only calls the relative `/api/v1` of its own origin, never an API port.
        this.problems.push(`API request outside ${this.origin}/api/v1: ${request.method()} ${request.url()}`);
      }
    });
    page.on('response', (response) => {
      if (!this.isApi(response.url())) {
        return;
      }
      const status = response.status();
      const method = response.request().method();
      const path = new URL(response.url()).pathname;
      if (status >= 500) {
        // Only a 5xx the test stubbed itself and declared may pass (P8-T12 error states); the API's own never does.
        const stubbed = response.headers()[STUB_HEADER] !== undefined;
        if (!stubbed || !this.allowed.some((a) => a.method === method && a.path.test(path) && a.status === status)) {
          this.problems.push(`API ${status}: ${method} ${path}`);
        }
      } else if (
        status >= 400 &&
        !this.allowed.some((a) => a.method === method && a.path.test(path) && a.status === status)
      ) {
        this.problems.push(`unexpected API ${status}: ${method} ${path}`);
      }
    });
  }

  report(): string[] {
    return [...this.problems];
  }

  private isApi(rawUrl: string): boolean {
    try {
      const url = new URL(rawUrl);
      return url.origin === this.origin && url.pathname.startsWith('/api/v1/');
    } catch {
      return false;
    }
  }
}

/**
 * How many animation frames in a row the screen must be still before axe measures it. Mantine's `Transition` (dialogs,
 * menus, popovers) mounts its element, sets the start styles (opacity 0) one frame later and the end styles with the
 * CSS transition the frame after — so for a frame or two nothing is animating although the element is about to fade
 * in (D-101: axe measured a dialog mid-fade, #c2c2c2 on #e5e5e5). Three still frames cover that gap.
 */
const STILL_FRAMES = 3;

/**
 * True once the page has been still for {@link STILL_FRAMES} consecutive frames (polled once per frame): no finite
 * animation running — endless ones (loaders, skeletons) never finish and do not count — and every rendered Mantine
 * transition element (inline `transition-duration`) fully opaque, i.e. entered rather than about to enter. Toasts are
 * left out as in axe below. A string, because the E2E sources compile without the DOM library (tsconfig.node.json).
 */
const SCREEN_IS_STILL = `(() => {
  const animating = document
    .getAnimations()
    .some((a) => a.playState === 'running' && a.effect?.getTiming().iterations !== Infinity);
  const entering = Array.from(document.querySelectorAll('[style*="transition-duration"]')).some(
    (element) =>
      element.getClientRects().length > 0 &&
      !element.closest('.mantine-Notifications-root') &&
      getComputedStyle(element).opacity !== '1',
  );
  window.__e2eStillFrames = animating || entering ? 0 : (window.__e2eStillFrames ?? 0) + 1;
  return window.__e2eStillFrames >= ${STILL_FRAMES};
})()`;

/** A message key in raw form on screen means a missing translation (NFR-062; heuristic from §3.4). */
const RAW_KEY = /^(?:[a-z]+(?:\.[A-Za-z0-9_]+){2,}|[a-z][A-Za-z]*:[a-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+)$/;

type AxeViolation = Awaited<ReturnType<AxeBuilder['analyze']>>['violations'][number];

/** One line per offending element: its markup and, for contrast, the measured colours and ratio. */
function describeViolation(violation: AxeViolation): string {
  const nodes = violation.nodes.map((node) => {
    const data = (node.any[0]?.data ?? {}) as Record<string, unknown>;
    const ratio = data['contrastRatio'];
    const colours = `${String(data['fgColor'])} on ${String(data['bgColor'])}`;
    const contrast = typeof ratio === 'number' ? ` (${colours} = ${ratio}:1, ${String(data['fontSize'])})` : '';
    return `    ${node.html.replace(/\s+/g, ' ').slice(0, 110)}${contrast}`;
  });
  return [`${violation.id} [${violation.impact ?? '?'}] ${violation.help}`, ...nodes].join('\n');
}

/**
 * axe on the current screen with the rules axe runs by default (WCAG 2.x A/AA and best practices): no serious or
 * critical violation (D-045 P-11). The full result is attached to the report and a one-line summary is added as an
 * annotation. Left out: toasts (transient, announced with `role="alert"`, covered by component tests) and the TanStack
 * Query devtools button (dev server only, never in a production bundle). The screen is also scanned for raw keys.
 *
 * Both checks are soft: the test still fails, but the flow goes on, so one finding does not hide the next screen's.
 */
/**
 * A serious/critical axe finding already recorded as a defect (testing-strategy §11 Phase 8 DEF list, §14.1): the rule
 * and the exact element (axe `target`). Only the Phase 8 sweep passes these, one per screen state it knows of; the
 * finding is then reported as an annotation instead of failing — and its absence fails ("fixed — remove it"), so the
 * FIX card has to take it out of the list and the screen is held to 0 again.
 */
export interface KnownDefect {
  id: string;
  rule: string;
  target: string;
}

export async function checkScreen(page: Page, screen: string, knownDefects: readonly KnownDefect[] = []): Promise<void> {
  const testInfo = base.info();
  // Mantine fades dialogs and toasts in: contrast must not be judged halfway through a transition, nor in the frames
  // before the transition starts (SCREEN_IS_STILL).
  await page.evaluate('window.__e2eStillFrames = 0');
  await page.waitForFunction(SCREEN_IS_STILL, undefined, { timeout: 5_000, polling: 'raf' });
  const results = await new AxeBuilder({ page })
    .exclude('.mantine-Notifications-root')
    .exclude('.tsqd-parent-container')
    .analyze();
  await testInfo.attach(`axe – ${screen}`, {
    body: JSON.stringify(results.violations, null, 2),
    contentType: 'application/json',
  });
  const seen = new Set<KnownDefect>();
  const isKnown = (rule: string, target: unknown) => {
    const known = knownDefects.find((d) => d.rule === rule && JSON.stringify([d.target]) === JSON.stringify(target));
    if (known) {
      seen.add(known);
    }
    return known !== undefined;
  };
  const blocking = results.violations
    .filter((v) => v.impact === 'serious' || v.impact === 'critical')
    .map((v) => ({ ...v, nodes: v.nodes.filter((node) => !isKnown(v.id, node.target)) }))
    .filter((v) => v.nodes.length > 0);
  for (const known of knownDefects) {
    testInfo.annotations.push({ type: 'defect', description: `${known.id} ${known.rule} ${known.target} on "${screen}"` });
    expect.soft(seen.has(known), `${known.id} (${known.rule}) no longer on "${screen}" — fixed? remove it`).toBe(true);
  }
  // `blocking` holds copies (only their unexcused nodes), so it is compared by rule id: "other" = the minor/moderate
  // rules and the serious/critical ones whose every node is a known defect.
  const blockingRules = new Set(blocking.map((v) => v.id));
  const other = results.violations.filter((v) => !blockingRules.has(v.id));
  const otherIds = other.map((v) => `${v.id}:${v.impact ?? '?'}`).join(', ');
  testInfo.annotations.push({
    type: 'axe',
    description:
      `${screen}: serious/critical ${blocking.length}, other ${other.length}${otherIds ? ` (${otherIds})` : ''}, ` +
      `rules passed ${results.passes.length}`,
  });
  expect.soft(blocking.map(describeViolation), `axe serious/critical violations on "${screen}"`).toEqual([]);

  const words = (await page.locator('body').innerText()).split(/\s+/);
  expect
    .soft(
      words.filter((word) => RAW_KEY.test(word)),
      `raw translation keys on "${screen}"`,
    )
    .toEqual([]);
}

/** A message in the test's UI language (support/i18n.ts). */
export type Translate = (key: MessageKey, values?: MessageValues) => string;

interface Fixtures {
  lang: Language;
  t: Translate;
  watch: PageWatch;
  /** A new, signed-out browser context with this project's options, watched like `page`; closed after the test. */
  openPage: () => Promise<Page>;
  /** A new API client without a browser (its own cookie jar) on the page's origin; disposed after the test. */
  newApi: () => Promise<APIRequestContext>;
}

export const test = base.extend<Fixtures>({
  lang: async ({ locale }, use) => {
    await use(languageOf(locale));
  },
  t: async ({ lang }, use) => {
    await use((key, values) => translate(lang, key, values));
  },
  watch: [
    async ({ page, baseURL }, use) => {
      const watch = new PageWatch(baseURL ?? E2E_WEB_ORIGIN);
      watch.attach(page);
      page.context().on('page', (popup) => watch.attach(popup));
      await use(watch);
      expect(watch.report(), 'automatic E2E checks (testing-strategy §3.4)').toEqual([]);
    },
    { auto: true },
  ],
  openPage: async ({ browser, watch }, use) => {
    const contexts: BrowserContext[] = [];
    await use(async () => {
      // Inside Playwright Test `browser.newContext()` inherits the project's `use` options (locale, time zone, stored
      // language, base URL) — checked with 1.64.1 on 2026-10-25.
      const context = await browser.newContext();
      contexts.push(context);
      const page = await context.newPage();
      watch.attach(page);
      return page;
    });
    for (const context of contexts) {
      await context.close();
    }
  },
  newApi: async ({ playwright, baseURL }, use) => {
    const clients: APIRequestContext[] = [];
    await use(async () => {
      const client = await playwright.request.newContext({ baseURL });
      clients.push(client);
      return client;
    });
    for (const client of clients) {
      await client.dispose();
    }
  },
});
