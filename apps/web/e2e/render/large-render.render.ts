/**
 * 실제 브라우저 대량 렌더 기록 (testing-strategy §13.8 "실제 브라우저 대량 렌더", D-072, D-081) — a record, not a gate:
 * the numbers are printed and attached, and only "the screen really holds what was seeded" is asserted.
 *
 * Seed (API, one new account — DI-9): a project with 2,000 active tasks (the board's and the timeline's response cap,
 * D-048 A-04), 500 in each of the four default statuses, every one scheduled — 100 chains of 20 tasks, each waiting for
 * the one before it (1,900 dependencies, none in conflict) — and, in another project, a task whose comment page is full:
 * 20 comments (a page) with 5 replies each and 5 PNG files each (100 — the task's attachment cap, D-048 A-23), every one
 * previewable. The E2E database is recreated empty afterwards by e2e/render/run-render.ts (the seed does not stay).
 *
 * Measured in the page (`performance.now()`, ms since the navigation started), Chromium only:
 * - load: the main API answer's end (resource timing) → the first animation frame in which the screen holds everything
 *   seeded → the next frame (by then that frame was laid out and painted: "painted"); long tasks until then; DOM nodes;
 *   JS heap.
 * - scroll: the page's (or the chart's) scroller moved by a fixed step every animation frame from top to bottom; the
 *   frame intervals (60 Hz = 16.7 ms) say how well the main thread keeps up.
 * - interaction: a real click (Playwright mouse) → the frame after its result is on screen, from the press's
 *   `timeStamp`; plus the Event Timing duration of the press (input delay + handlers + next paint, ≥ 16 ms recorded).
 *
 * A second record (WBS-13, AC-389 — ADR-014, D-130·D-132) seeds, in an account of its own, 2,000 active tasks as a
 * 5-level tree (6 top-level tasks, 4 children per task down to level 5, the last level-4 tasks short of children — the
 * tree's, the timeline's and the board's response cap) with every leaf scheduled, so every summary has derived dates
 * (D-129), and records the list's treegrid (2,000 rows, virtualised) and the gantt with its summary bars the same way:
 * load, scroll, a jump to the last row, and collapsing the first top-level task by its toggle (a real click).
 */
import { cpus, loadavg, platform, release, totalmem } from 'node:os';

import type { CDPSession, Page } from '@playwright/test';

import {
  addDependency,
  createComment,
  createProject,
  createTask,
  createTeamWorkspace,
  getBoard,
  getTaskTree,
  getTimeline,
  newAccount,
  register,
  taskAttachments,
  taskComments,
  uploadAttachment,
  workflowStatuses,
} from '../support/api';
import { pngBytes } from '../support/files';
import { expect, test } from '../support/fixtures';
import { translate } from '../support/i18n';
import { addDays } from '../support/ui';

/** The board's and the timeline's response cap (`TaskPolicies.MAX_VIEW_TASKS`, D-048 A-04). */
const TASKS = 2_000;
const LANES = 100;
const STEPS = TASKS / LANES;
const DEPENDENCIES = LANES * (STEPS - 1);
/** A full comment page (`COMMENTS_PAGE_SIZE`), the replies a thread shows at once, files per comment (≤ 10). */
const COMMENTS = 20;
const REPLIES_PER_COMMENT = 5;
const FILES_PER_COMMENT = 5;
/** Parallel API requests while seeding (the server serialises dependency writes per project — D-022). */
const SEED_WIDTH = 8;
/** The WBS record's tree (D-128 — at most 5 levels): top-level tasks, children per task, levels. */
const TREE_ROOTS = 6;
const TREE_FANOUT = 4;
const TREE_LEVELS = 5;

interface PlannedNode {
  /** Position in breadth-first order (the order of creation — parents first). */
  index: number;
  parent: number | null;
  level: number;
}

/**
 * The WBS record's tree, breadth first: {@link TREE_ROOTS} top-level tasks, {@link TREE_FANOUT} children for each task
 * of the level above, level by level, until {@link TASKS} — 6 × (1 + 4 + 16 + 64 + 256) = 2,046, so the last level-4
 * tasks get fewer (or no) children. Never more than 4 children (≤ 200) nor 340 descendants (< 2,000) per task (D-128).
 */
function treePlan(): PlannedNode[][] {
  const levels: PlannedNode[][] = [
    Array.from({ length: TREE_ROOTS }, (_, index) => ({ index, parent: null, level: 1 })),
  ];
  let count = TREE_ROOTS;
  for (let level = 2; level <= TREE_LEVELS && count < TASKS; level += 1) {
    const nodes: PlannedNode[] = [];
    for (const parent of levels[level - 2] ?? []) {
      for (let child = 0; child < TREE_FANOUT && count < TASKS; child += 1) {
        nodes.push({ index: count, parent: parent.index, level });
        count += 1;
      }
    }
    levels.push(nodes);
  }
  return levels;
}

/** Collected before any page script runs: long tasks, event timings, LCP and the last press, on `window.__render`. */
const INSTRUMENT = `(() => {
  const store = { longTasks: [], events: [], lcp: null, lastPress: null };
  Object.defineProperty(window, '__render', { value: store });
  const observe = (type, options, record) => {
    try {
      new PerformanceObserver((list) => list.getEntries().forEach(record)).observe({ type, buffered: true, ...options });
    } catch (error) {
      store[type + 'Unsupported'] = String(error);
    }
  };
  observe('longtask', {}, (entry) => store.longTasks.push([entry.startTime, entry.duration]));
  observe('event', { durationThreshold: 16 }, (entry) =>
    store.events.push([entry.name, entry.startTime, entry.duration, entry.processingStart - entry.startTime,
      entry.processingEnd - entry.processingStart]));
  observe('largest-contentful-paint', {}, (entry) => { store.lcp = entry.startTime; });
  addEventListener('pointerdown', (event) => { store.lastPress = event.timeStamp; }, { capture: true, passive: true });
})()`;

/**
 * In the page: waits (one animation frame at a time) until `condition` — a JavaScript expression — holds, then one frame
 * more. Resolves `{ seen, painted }` in ms since the navigation started, or null after `timeoutMs`.
 */
function untilRendered(condition: string, timeoutMs = 120_000): string {
  return `(async () => {
    const frame = () => new Promise((resolve) => requestAnimationFrame(resolve));
    const deadline = performance.now() + ${timeoutMs};
    while (!(${condition})) {
      if (performance.now() > deadline) { return null; }
      await frame();
    }
    const seen = performance.now();
    await frame();
    return { seen, painted: performance.now() };
  })()`;
}

interface Rendered {
  seen: number;
  painted: number;
}

interface LongTasks {
  count: number;
  totalMs: number;
  maxMs: number;
}

interface LoadRecord {
  /** The main API answer's `responseEnd` (ms since the navigation started) and its decoded size. */
  apiEndMs: number | null;
  apiBytes: number | null;
  /** The first frame holding everything seeded, and the frame after it (painted). */
  seenMs: number;
  paintedMs: number;
  /** `paintedMs − apiEndMs`: what the browser spent on that answer (parse, React render, layout, paint). */
  afterApiMs: number | null;
  lcpMs: number | null;
  longTasks: LongTasks;
  /** Chromium's own counters over the load (CDP `Performance.getMetrics`, before the navigation → painted). */
  mainThread: { scriptMs: number; layoutMs: number; styleMs: number; taskMs: number; layouts: number };
  domNodes: number;
  /** Used JS heap after a forced garbage collection (CDP), once the screen is complete. */
  heapMb: number;
}

interface ScrollRecord {
  frames: number;
  durationMs: number;
  distancePx: number;
  avgFrameMs: number;
  p95FrameMs: number;
  maxFrameMs: number;
  /** Frames longer than 50 ms (three or more 60 Hz frames missed). */
  over50: number;
  longTasks: LongTasks;
}

/** What `measureLoad` reads in the page once the screen is complete. */
interface PageFacts {
  apiEnd: number | null;
  apiBytes: number | null;
  longTasks: [number, number][];
  lcp: number | null;
  domNodes: number;
}

/** Chromium's page counters by name (CDP `Performance.getMetrics` — durations in seconds, counts as numbers). */
async function chromiumMetrics(cdp: CDPSession): Promise<Record<string, number>> {
  const { metrics } = await cdp.send('Performance.getMetrics');
  return Object.fromEntries(metrics.map(({ name, value }) => [name, value]));
}

/** `after − before` of a cumulative counter; a counter that started again with the new document is taken as it is. */
function spent(before: Record<string, number>, after: Record<string, number>, name: string): number {
  const end = after[name] ?? 0;
  const start = before[name] ?? 0;
  return end >= start ? end - start : end;
}

/** What one scripted scroll from top to bottom returns. */
interface ScrollRun {
  intervals: number[];
  start: number;
  end: number;
  distance: number;
  longTasks: [number, number][];
}

interface InteractionRecord {
  /** From the press's `timeStamp` to the frame after the result is on screen. */
  untilShownMs: number;
  /** The longest Event Timing entry of the press (pointerdown / pointerup / click), or null under 16 ms. */
  eventMs: number | null;
}

function summariseLongTasks(entries: readonly [number, number][], from = 0, to = Number.POSITIVE_INFINITY): LongTasks {
  const inside = entries.filter(([start]) => start >= from && start <= to).map(([, duration]) => duration);
  return {
    count: inside.length,
    totalMs: Math.round(inside.reduce((sum, value) => sum + value, 0)),
    maxMs: Math.round(Math.max(0, ...inside)),
  };
}

function percentile(values: readonly number[], p: number): number {
  const sorted = [...values].sort((a, b) => a - b);
  return sorted.length === 0 ? 0 : (sorted[Math.min(sorted.length - 1, Math.ceil((p / 100) * sorted.length) - 1)] ?? 0);
}

const round = (value: number) => Math.round(value * 10) / 10;

/** Opens `path` and measures until `condition` holds (see the file comment); `apiPaths` name the main API answers. */
async function measureLoad(
  page: Page,
  cdp: CDPSession,
  path: string,
  condition: string,
  apiPaths: readonly string[],
): Promise<LoadRecord> {
  const before = await chromiumMetrics(cdp);
  await page.goto(path, { waitUntil: 'commit' });
  const rendered = await page.evaluate<Rendered | null>(untilRendered(condition));
  expect(rendered, `${path}: the screen never held everything seeded`).not.toBeNull();
  const { seen, painted } = rendered ?? { seen: 0, painted: 0 };
  // Long-task entries arrive after the task: give the observers two more frames.
  await page.evaluate(untilRendered('true'));
  const facts = await page.evaluate<PageFacts>(`(() => {
    const api = performance.getEntriesByType('resource')
      .filter((entry) => ${JSON.stringify(apiPaths)}.some((path) => new URL(entry.name).pathname === path));
    return {
      apiEnd: api.length ? Math.max(...api.map((entry) => entry.responseEnd)) : null,
      apiBytes: api.length ? api.reduce((sum, entry) => sum + entry.decodedBodySize, 0) : null,
      longTasks: window.__render.longTasks,
      lcp: window.__render.lcp,
      domNodes: document.getElementsByTagName('*').length,
    };
  })()`);
  const after = await chromiumMetrics(cdp);
  // The heap of what stays alive: collect first (after the timings, which the collection would add to).
  await cdp.send('HeapProfiler.collectGarbage');
  const heap = (await chromiumMetrics(cdp))['JSHeapUsedSize'] ?? 0;
  const ms = (name: string) => round(spent(before, after, name) * 1000);
  return {
    apiEndMs: facts.apiEnd === null ? null : round(facts.apiEnd),
    apiBytes: facts.apiBytes,
    seenMs: round(seen),
    paintedMs: round(painted),
    afterApiMs: facts.apiEnd === null ? null : round(painted - facts.apiEnd),
    lcpMs: facts.lcp === null ? null : round(facts.lcp),
    longTasks: summariseLongTasks(facts.longTasks, 0, painted),
    mainThread: {
      scriptMs: ms('ScriptDuration'),
      layoutMs: ms('LayoutDuration'),
      styleMs: ms('RecalcStyleDuration'),
      taskMs: ms('TaskDuration'),
      layouts: spent(before, after, 'LayoutCount'),
    },
    domNodes: facts.domNodes,
    heapMb: round(heap / 2 ** 20),
  };
}

/** Moves `scroller` (a JavaScript expression) down by `stepPx` every animation frame until it reaches the bottom. */
async function measureScroll(page: Page, scroller: string, stepPx: number): Promise<ScrollRecord> {
  const result = await page.evaluate<ScrollRun>(`(async () => {
    const element = ${scroller};
    const frame = () => new Promise((resolve) => requestAnimationFrame(resolve));
    element.scrollTop = 0;
    await frame();
    await frame();
    const top = element.scrollTop;
    let last = await frame();
    const start = last;
    const intervals = [];
    while (element.scrollTop + element.clientHeight < element.scrollHeight - 1 && intervals.length < 5000) {
      element.scrollTop += ${stepPx};
      const now = await frame();
      intervals.push(now - last);
      last = now;
    }
    await frame();
    await frame();
    return { intervals, start, end: last, distance: element.scrollTop - top, longTasks: window.__render.longTasks };
  })()`);
  const { intervals } = result;
  expect(intervals.length, `${scroller} scrolls`).toBeGreaterThan(0);
  return {
    frames: intervals.length,
    durationMs: round(result.end - result.start),
    distancePx: Math.round(result.distance),
    avgFrameMs: round(intervals.reduce((sum, value) => sum + value, 0) / intervals.length),
    p95FrameMs: round(percentile(intervals, 95)),
    maxFrameMs: round(Math.max(...intervals)),
    over50: intervals.filter((value) => value > 50).length,
    longTasks: summariseLongTasks(result.longTasks, result.start, result.end),
  };
}

/** A real click, and the time until `shown` (a JavaScript expression) holds and one frame has passed. */
async function measureClick(page: Page, click: () => Promise<void>, shown: string): Promise<InteractionRecord> {
  const waiting = page.evaluate<Rendered | null>(untilRendered(shown, 30_000));
  await click();
  const rendered = await waiting;
  expect(rendered, `after the click: ${shown}`).not.toBeNull();
  await page.evaluate(untilRendered('true'));
  const { lastPress, events } = await page.evaluate<{
    lastPress: number | null;
    events: [string, number, number, number, number][];
  }>('({ lastPress: window.__render.lastPress, events: window.__render.events })');
  expect(lastPress, 'the click was a real press').not.toBeNull();
  const pressedAt = lastPress ?? 0;
  const press = events.filter(
    ([name, start]) => ['pointerdown', 'pointerup', 'mousedown', 'mouseup', 'click'].includes(name) && start >= pressedAt - 1,
  );
  return {
    untilShownMs: round((rendered?.painted ?? 0) - pressedAt),
    eventMs: press.length > 0 ? round(Math.max(...press.map(([, , duration]) => duration))) : null,
  };
}

/** Runs `work` over `items`, `width` at a time (the seed's requests). */
async function inParallel<T>(items: readonly T[], width: number, work: (item: T, index: number) => Promise<void>) {
  let next = 0;
  await Promise.all(
    Array.from({ length: width }, async () => {
      while (next < items.length) {
        const index = next;
        next += 1;
        await work(items[index] as T, index);
      }
    }),
  );
}

test('render record: a 2,000-card board, a 2,000-bar gantt with 1,900 arrows, a full comment page of previews', async ({
  page,
  browser,
}, testInfo) => {
  const t = (key: Parameters<typeof translate>[1], values?: Parameters<typeof translate>[2]) =>
    translate('ko', key, values);
  const record: Record<string, unknown> = {
    startedAt: new Date().toISOString(),
    stack: process.env['E2E_BASE_URL'],
    machine: {
      cpu: cpus()[0]?.model ?? '?',
      cores: cpus().length,
      memoryGb: Math.round(totalmem() / 2 ** 30),
      os: `${platform()} ${release()}`,
      browser: `Chromium ${browser.version()}`,
      viewport: page.viewportSize(),
      node: process.version,
    },
    loadAverage: { atStart: loadavg().map(round) },
  };
  await page.addInitScript(INSTRUMENT);

  const account = newAccount('render', testInfo, '렌더');
  const me = await register(page.request, account, { locale: 'ko', timeZone: 'Asia/Seoul' });
  const workspace = await createTeamWorkspace(page.request, `렌더 기록 ${account.suffix}`);
  // The day the schedule starts from: the server's today for me (D-081), read once from an empty project's timeline.
  const project = await createProject(page.request, { workspaceId: workspace.id, name: `렌더 2000 ${account.suffix}` });
  const { today } = await getTimeline(page.request, project.id);

  const seeding = await test.step('seed: 2,000 scheduled tasks, 1,900 dependencies, a full comment page with 100 images', async () => {
    const started = Date.now();
    const statuses = await workflowStatuses(page.request, project.id);
    expect(statuses).toHaveLength(4);
    const priorities = ['NONE', 'LOW', 'MEDIUM', 'HIGH', 'URGENT'] as const;
    const ids: string[] = new Array<string>(TASKS);
    await inParallel(Array.from({ length: TASKS }, (_, index) => index), SEED_WIDTH, async (index) => {
      const lane = index % LANES;
      const step = Math.floor(index / LANES);
      const start = 1 + step * 8 + (lane % 5);
      const task = await createTask(page.request, project.id, {
        title: `렌더 업무 ${String(index + 1).padStart(4, '0')}`,
        statusId: statuses[index % statuses.length]?.id ?? '',
        priority: priorities[index % priorities.length],
        assigneeId: index % 2 === 0 ? me.id : null,
        startDate: addDays(today, start),
        dueDate: addDays(today, start + 5),
      });
      ids[index] = task.id;
    });
    const tasksDone = Date.now();
    // Lane by lane, step by step: each task waits for the one before it in its lane (8 days later — never a conflict).
    const edges = Array.from({ length: DEPENDENCIES }, (_, index) => {
      const lane = index % LANES;
      const step = Math.floor(index / LANES);
      return { predecessor: ids[step * LANES + lane] ?? '', successor: ids[(step + 1) * LANES + lane] ?? '' };
    });
    await inParallel(edges, 4, async ({ predecessor, successor }) => {
      await addDependency(page.request, successor, predecessor);
    });
    const dependenciesDone = Date.now();

    const discussion = await createProject(page.request, { workspaceId: workspace.id, name: `렌더 댓글 ${account.suffix}` });
    const task = await createTask(page.request, discussion.id, { title: `미리보기 가득한 업무 ${account.suffix}` });
    const comments: string[] = [];
    for (let index = 0; index < COMMENTS; index += 1) {
      comments.push((await createComment(page.request, task.id, `댓글 ${index + 1}: 회의 사진을 올립니다.`)).id);
    }
    await inParallel(comments, SEED_WIDTH, async (commentId, index) => {
      for (let reply = 0; reply < REPLIES_PER_COMMENT; reply += 1) {
        await createComment(page.request, task.id, `답글 ${index + 1}-${reply + 1}`, commentId);
      }
      for (let file = 0; file < FILES_PER_COMMENT; file += 1) {
        await uploadAttachment(page.request, `/comments/${commentId}/attachments`, {
          name: `사진 ${index + 1}-${file + 1}.png`,
          mimeType: 'image/png',
          buffer: pngBytes(320, 240, [(index * 40) % 256, (file * 50) % 256, 160]),
        });
      }
    });
    return {
      taskId: task.id,
      seconds: {
        tasks: Math.round((tasksDone - started) / 100) / 10,
        dependencies: Math.round((dependenciesDone - tasksDone) / 100) / 10,
        comments: Math.round((Date.now() - dependenciesDone) / 100) / 10,
      },
    };
  });
  record['seedSeconds'] = seeding.seconds;

  await test.step('the API holds the seed (nothing cut off)', async () => {
    const board = await getBoard(page.request, project.id);
    expect(board.truncated).toBe(false);
    expect(board.columns.map((column) => column.tasks.length)).toEqual([500, 500, 500, 500]);
    const timeline = await getTimeline(page.request, project.id);
    expect(timeline.truncated).toBe(false);
    expect(timeline.tasks).toHaveLength(TASKS);
    expect(timeline.dependencies).toHaveLength(DEPENDENCIES);
    expect(timeline.warnings).toHaveLength(0);
    const threads = await taskComments(page.request, seeding.taskId);
    expect(threads.items).toHaveLength(COMMENTS);
    expect(await taskAttachments(page.request, seeding.taskId)).toHaveLength(COMMENTS * FILES_PER_COMMENT);
  });

  const scenarios: Record<string, unknown> = {};
  // Chromium's own counters (script, layout, style time) and a heap reading after garbage collection.
  const cdp = await page.context().newCDPSession(page);
  await cdp.send('Performance.enable');

  await test.step('board: 2,000 cards (each with its status menu)', async () => {
    const loadAtStart = loadavg().map(round);
    const load = await measureLoad(
      page,
      cdp,
      `/projects/${project.id}/board`,
      `document.querySelectorAll('li[data-task-id]').length >= ${TASKS}`,
      [`/api/v1/projects/${project.id}/board`],
    );
    const scroll = await measureScroll(page, 'document.scrollingElement', 400);
    await page.evaluate('window.scrollTo(0, 0)');
    const first = `렌더 업무 0001`;
    const menu = await measureClick(
      page,
      () => page.getByRole('button', { name: t('task:board.statusMenuFor', { title: first }), exact: true }).click(),
      `document.querySelector('[role="menu"]') !== null`,
    );
    await expect(page.getByRole('menu')).toBeVisible();
    await page.keyboard.press('Escape');
    await expect(page.getByRole('menu')).toHaveCount(0);
    scenarios['board'] = { load, scroll, openStatusMenu: menu, loadAverage: { atStart: loadAtStart, atEnd: loadavg().map(round) } };
  });

  await test.step('gantt: 2,000 bars (virtualised rows) and 1,900 dependency arrows', async () => {
    const loadAtStart = loadavg().map(round);
    const load = await measureLoad(
      page,
      cdp,
      `/projects/${project.id}/timeline`,
      `document.querySelectorAll('.tf-gantt-arrows > path').length >= ${DEPENDENCIES} && ` +
        `document.querySelector('[role="grid"] [role="row"][aria-rowindex="2"] [data-task-id]') !== null`,
      [`/api/v1/projects/${project.id}/timeline`],
    );
    await expect(page.getByRole('grid', { name: t('timeline:grid.label', { count: TASKS }) })).toBeVisible();
    const scroller = `document.querySelector('.tf-gantt-scroller')`;
    const scroll = await measureScroll(page, scroller, 360);
    // From the top straight to the last row: the virtualised rows must be rendered anew.
    const jump = await page.evaluate<{ seenMs: number; paintedMs: number } | null>(`(async () => {
      const element = ${scroller};
      const frame = () => new Promise((resolve) => requestAnimationFrame(resolve));
      element.scrollTop = 0;
      await frame();
      await frame();
      const start = performance.now();
      element.scrollTop = element.scrollHeight;
      while (!document.querySelector('[role="grid"] [aria-rowindex="${TASKS + 1}"] [data-task-id]')) {
        if (performance.now() - start > 30000) { return null; }
        await frame();
      }
      const seen = performance.now();
      await frame();
      return { seenMs: Math.round((seen - start) * 10) / 10, paintedMs: Math.round((performance.now() - start) * 10) / 10 };
    })()`);
    expect(jump, 'the last row is rendered after the jump').not.toBeNull();
    // The week scale redraws every arrow (they are drawn once per data and scale).
    const widthBefore = await page.evaluate(`document.querySelector('.tf-gantt-canvas').style.width`);
    const week = await measureClick(
      page,
      () =>
        page
          .getByRole('radiogroup', { name: t('timeline:toolbar.scale') })
          .getByText(t('timeline:toolbar.scaleWeek'), { exact: true })
          .click(),
      `document.querySelector('.tf-gantt-canvas').style.width !== ${JSON.stringify(widthBefore)}`,
    );
    scenarios['gantt'] = {
      load,
      scroll,
      jumpToLastRow: jump,
      switchToWeekScale: week,
      loadAverage: { atStart: loadAtStart, atEnd: loadavg().map(round) },
    };
  });

  await test.step('comments: a full page — 20 comments, 100 replies, 100 previewable images', async () => {
    const loadAtStart = loadavg().map(round);
    // Every "preview: <file>" button — the task's file table and the comments' file lists (100 each).
    const previewSelector = JSON.stringify(`button[aria-label^="${t('attachment:previewFor', { name: '' })}"]`);
    const previews = `document.querySelectorAll(${previewSelector})`;
    const load = await measureLoad(
      page,
      cdp,
      `/tasks/${seeding.taskId}`,
      `document.querySelectorAll('article').length >= ${COMMENTS * (1 + REPLIES_PER_COMMENT)} && ` +
        `${previews}.length >= ${2 * COMMENTS * FILES_PER_COMMENT}`,
      [`/api/v1/tasks/${seeding.taskId}/comments`, `/api/v1/tasks/${seeding.taskId}/attachments`],
    );
    const shown = await page.evaluate<{ articles: number; previews: number }>(
      `({ articles: document.querySelectorAll('article').length, previews: ${previews}.length })`,
    );
    const scroll = await measureScroll(page, 'document.scrollingElement', 400);
    await page.evaluate('window.scrollTo(0, 0)');
    const preview = await measureClick(
      page,
      () => page.getByRole('button', { name: t('attachment:previewFor', { name: '사진 1-1.png' }), exact: true }).first().click(),
      `(() => { const image = document.querySelector('[role="dialog"] img'); ` +
        `return !!image && image.complete && image.naturalWidth > 0; })()`,
    );
    await page.keyboard.press('Escape');
    scenarios['comments'] = { load, shown, scroll, openPreview: preview, loadAverage: { atStart: loadAtStart, atEnd: loadavg().map(round) } };
  });

  record['scenarios'] = scenarios;
  record['finishedAt'] = new Date().toISOString();
  (record['loadAverage'] as Record<string, unknown>)['atEnd'] = loadavg().map(round);
  const json = JSON.stringify(record, null, 2);
  await testInfo.attach('render-record.json', { body: json, contentType: 'application/json' });
  console.log(`[render] record\n${json}`);
});

test('render record: a 2,000-row WBS treegrid in 5 levels and a gantt with 2,000 bars and their summaries', async ({
  page,
  browser,
}, testInfo) => {
  const t = (key: Parameters<typeof translate>[1], values?: Parameters<typeof translate>[2]) =>
    translate('ko', key, values);
  const record: Record<string, unknown> = {
    startedAt: new Date().toISOString(),
    stack: process.env['E2E_BASE_URL'],
    machine: {
      cpu: cpus()[0]?.model ?? '?',
      cores: cpus().length,
      memoryGb: Math.round(totalmem() / 2 ** 30),
      os: `${platform()} ${release()}`,
      browser: `Chromium ${browser.version()}`,
      viewport: page.viewportSize(),
      node: process.version,
    },
    loadAverage: { atStart: loadavg().map(round) },
  };
  await page.addInitScript(INSTRUMENT);

  const account = newAccount('render-wbs', testInfo, '렌더');
  await register(page.request, account, { locale: 'ko', timeZone: 'Asia/Seoul' });
  const workspace = await createTeamWorkspace(page.request, `렌더 WBS ${account.suffix}`);
  const project = await createProject(page.request, { workspaceId: workspace.id, name: `렌더 WBS 2000 ${account.suffix}` });
  const { today } = await getTimeline(page.request, project.id);
  const plan = treePlan();
  const hasChildren = new Set(plan.flat().flatMap((node) => (node.parent === null ? [] : [node.parent])));
  const ids: string[] = new Array<string>(TASKS);
  const titleOf = (index: number) => `WBS 업무 ${String(index + 1).padStart(4, '0')}`;

  const seconds = await test.step('seed: 2,000 tasks in a 5-level tree, every leaf scheduled', async () => {
    const started = Date.now();
    // Level by level, so every parent exists before its children; only leaves get dates (summaries derive them). The
    // top-level tasks one after another, so the first made is WBS 1 (siblings are ordered by arrival — D-130).
    for (const [depth, level] of plan.entries()) {
      await inParallel(level, depth === 0 ? 1 : SEED_WIDTH, async ({ index, parent }) => {
        const leaf = !hasChildren.has(index);
        const start = 1 + (index % 60);
        const task = await createTask(page.request, project.id, {
          title: titleOf(index),
          ...(parent === null ? {} : { parentTaskId: ids[parent] ?? '' }),
          ...(leaf ? { startDate: addDays(today, start), dueDate: addDays(today, start + 3) } : {}),
        });
        ids[index] = task.id;
      });
    }
    return Math.round((Date.now() - started) / 100) / 10;
  });
  const shape = {
    levels: plan.map((level) => level.length),
    leaves: TASKS - hasChildren.size,
    summaries: hasChildren.size,
  };
  record['seed'] = { seconds, ...shape };

  const firstRoot = titleOf(0);
  const firstRootDescendants = await test.step('the API holds the seed (nothing cut off)', async () => {
    const tree = await getTaskTree(page.request, project.id);
    expect(tree.truncated).toBe(false);
    expect(tree.nodes).toHaveLength(TASKS);
    expect(Math.max(...tree.nodes.map((node) => node.depth ?? 0)), 'five levels (depth 0 … 4)').toBe(TREE_LEVELS - 1);
    expect(tree.nodes[0]?.title, 'the first top-level task made is WBS 1').toBe(firstRoot);
    const timeline = await getTimeline(page.request, project.id);
    expect(timeline.truncated).toBe(false);
    expect(timeline.tasks).toHaveLength(TASKS);
    expect(timeline.tasks.filter((task) => task.startDate === null || task.dueDate === null)).toHaveLength(0);
    expect(timeline.tasks.filter((task) => task.subtaskCount > 0)).toHaveLength(shape.summaries);
    return tree.nodes.filter((node) => node.wbsCode?.startsWith('1.')).length;
  });

  const scenarios: Record<string, unknown> = {};
  const cdp = await page.context().newCDPSession(page);
  await cdp.send('Performance.enable');
  const collapsedRowCount = TASKS + 1 - firstRootDescendants;

  await test.step('list: a 2,000-row treegrid in 5 levels (virtualised rows)', async () => {
    const loadAtStart = loadavg().map(round);
    const grid = `document.querySelector('[role="treegrid"]')`;
    const load = await measureLoad(
      page,
      cdp,
      `/projects/${project.id}/list`,
      `${grid}?.getAttribute('aria-rowcount') === '${TASKS + 1}' && ` +
        `document.querySelector('[role="treegrid"] tr[aria-rowindex="2"][data-task-id]') !== null`,
      [`/api/v1/projects/${project.id}/task-tree`],
    );
    const scroller = `document.querySelector('.tf-tree-scroller')`;
    // Ten rows a frame (TaskTreeGrid TREE_ROW_HEIGHT = 44 px).
    const scroll = await measureScroll(page, scroller, 440);
    const jump = await page.evaluate<{ seenMs: number; paintedMs: number } | null>(`(async () => {
      const element = ${scroller};
      const frame = () => new Promise((resolve) => requestAnimationFrame(resolve));
      element.scrollTop = 0;
      await frame();
      await frame();
      const start = performance.now();
      element.scrollTop = element.scrollHeight;
      while (!document.querySelector('[role="treegrid"] tr[aria-rowindex="${TASKS + 1}"][data-task-id]')) {
        if (performance.now() - start > 30000) { return null; }
        await frame();
      }
      const seen = performance.now();
      await frame();
      return { seenMs: Math.round((seen - start) * 10) / 10, paintedMs: Math.round((performance.now() - start) * 10) / 10 };
    })()`);
    expect(jump, 'the last row is rendered after the jump').not.toBeNull();
    await page.evaluate(`${scroller}.scrollTop = 0`);
    const toggle = page.getByRole('button', { name: t('task:tree.collapse', { title: firstRoot }), exact: true });
    await expect(toggle).toBeVisible();
    const collapse = await measureClick(
      page,
      () => toggle.click(),
      `${grid}.getAttribute('aria-rowcount') === '${collapsedRowCount}'`,
    );
    scenarios['wbsTree'] = {
      load,
      scroll,
      jumpToLastRow: jump,
      collapseFirstTopLevel: { ...collapse, rowsHidden: firstRootDescendants },
      loadAverage: { atStart: loadAtStart, atEnd: loadavg().map(round) },
    };
  });

  await test.step('gantt: 2,000 bars in 5 levels, summary bars derived from the leaves', async () => {
    const loadAtStart = loadavg().map(round);
    const grid = `document.querySelector('[role="grid"]')`;
    const load = await measureLoad(
      page,
      cdp,
      `/projects/${project.id}/timeline`,
      `${grid}?.getAttribute('aria-rowcount') === '${TASKS + 1}' && ` +
        `document.querySelector('[role="grid"] [role="row"][aria-rowindex="2"] [data-task-id][data-summary]') !== null`,
      [`/api/v1/projects/${project.id}/timeline`],
    );
    await expect(page.getByRole('grid', { name: t('timeline:grid.label', { count: TASKS }) })).toBeVisible();
    const summaryBars = await page.evaluate<number>(`document.querySelectorAll('[role="grid"] [data-summary]').length`);
    const scroller = `document.querySelector('.tf-gantt-scroller')`;
    const scroll = await measureScroll(page, scroller, 360);
    const jump = await page.evaluate<{ seenMs: number; paintedMs: number } | null>(`(async () => {
      const element = ${scroller};
      const frame = () => new Promise((resolve) => requestAnimationFrame(resolve));
      element.scrollTop = 0;
      await frame();
      await frame();
      const start = performance.now();
      element.scrollTop = element.scrollHeight;
      while (!document.querySelector('[role="grid"] [aria-rowindex="${TASKS + 1}"] [data-task-id]')) {
        if (performance.now() - start > 30000) { return null; }
        await frame();
      }
      const seen = performance.now();
      await frame();
      return { seenMs: Math.round((seen - start) * 10) / 10, paintedMs: Math.round((performance.now() - start) * 10) / 10 };
    })()`);
    expect(jump, 'the last row is rendered after the jump').not.toBeNull();
    await page.evaluate(`${scroller}.scrollTop = 0`);
    const toggle = page.getByRole('button', { name: t('timeline:tree.collapse', { title: firstRoot }), exact: true });
    await expect(toggle).toBeVisible();
    const collapse = await measureClick(
      page,
      () => toggle.click(),
      `${grid}.getAttribute('aria-rowcount') === '${collapsedRowCount}'`,
    );
    scenarios['wbsGantt'] = {
      load,
      summaryBarsInFirstScreen: summaryBars,
      scroll,
      jumpToLastRow: jump,
      collapseFirstTopLevel: { ...collapse, rowsHidden: firstRootDescendants },
      loadAverage: { atStart: loadAtStart, atEnd: loadavg().map(round) },
    };
  });

  record['scenarios'] = scenarios;
  record['finishedAt'] = new Date().toISOString();
  (record['loadAverage'] as Record<string, unknown>)['atEnd'] = loadavg().map(round);
  const json = JSON.stringify(record, null, 2);
  await testInfo.attach('render-record-wbs.json', { body: json, contentType: 'application/json' });
  console.log(`[render] WBS record\n${json}`);
});
