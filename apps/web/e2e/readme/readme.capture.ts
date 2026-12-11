/**
 * The README GIFs (README-01) — one test per GIF, named after its file in docs/images/readme/, so
 * `npm run readme:gifs -- -g 03-personal-todo` records one again. Each test signs in as the demo viewer (Alex Kim —
 * e2e/readme/seed.ts seeds the demo team on the first test of an E2E API launch), adds the capture-only cursor
 * (e2e/readme/cursor.ts) and records one scene (e2e/readme/recorder.ts). The assertions only make sure each scene shows
 * what the README says it shows; the GIFs are the product.
 */
import type { Locator, Page } from '@playwright/test';

import { getTaskTree, unreadNotificationCount, wikiPages, workflowStatuses } from '../support/api';
import { pdfFile } from '../support/files';
import { expect, test } from '../support/fixtures';
import { translate } from '../support/i18n';
import { beat, clickOn, glide, installCursor, placeMouse, showKeys, typeInto } from './cursor';
import { recordGif } from './recorder';
import { type Demo, DEMO_PASSWORD, demoData, flatPng, PEOPLE, TEAM_NAME, WEBSITE } from './seed';

const h1 = (page: Page, name: string) => page.getByRole('heading', { level: 1, name });

/** Signs the page's browser context in as Alex (the session cookie is the context's) and opens `path`. */
async function signedIn(page: Page, path: string): Promise<void> {
  const csrf = (await (await page.request.get('/api/v1/auth/csrf')).json()) as { headerName: string; token: string };
  const response = await page.request.post('/api/v1/auth/login', {
    headers: { [csrf.headerName]: csrf.token },
    data: { email: PEOPLE.alex.email, password: DEMO_PASSWORD },
  });
  expect(response.status(), 'Alex signs in').toBe(200);
  await page.goto(path);
}

/** Scrolls the page by `dy` in wheel steps of `size` px (smooth enough to follow in a GIF; bigger steps, fewer frames). */
async function scrollBy(page: Page, dy: number, size = 80): Promise<void> {
  for (let left = Math.abs(dy); left > 0; left -= size) {
    await page.mouse.wheel(0, Math.sign(dy) * Math.min(size, left));
    await page.waitForTimeout(60);
  }
}

/** Before a recording: scrolls at once so `target`'s top is `top` px below the window's top. */
async function startAt(page: Page, target: Locator, top: number): Promise<void> {
  const box = await target.boundingBox();
  if (!box) {
    throw new Error(`${String(target)} is not laid out`);
  }
  await page.mouse.wheel(0, Math.round(box.y - top));
  await page.waitForTimeout(500);
}

/**
 * Makes the team workspace the one this browser chose last (src/features/workspaces/current-workspace.ts
 * `LAST_WORKSPACE_STORAGE_KEY`), the way a returning team member's browser has it: the navigation's "current workspace"
 * then names the team on a project's screens from the first frame (each capture test starts with a fresh browser).
 */
async function rememberTeam(page: Page): Promise<void> {
  await page.addInitScript(
    `try { localStorage.setItem('taskflow.lastWorkspaceId', ${JSON.stringify(demo.team.id)}); } catch { /* no storage */ }`,
  );
}

/** Wheels the page until `target`'s top is about `top` px below the window's top (steps of 120 px). */
async function scrollToShow(page: Page, target: Locator, top = 96): Promise<void> {
  const box = await target.boundingBox();
  if (!box) {
    throw new Error(`${String(target)} is not laid out`);
  }
  const dy = Math.round(box.y - top);
  if (Math.abs(dy) > 40) {
    await scrollBy(page, dy, 120);
  }
}

/** The project's task IDs by title (contract `getTaskTree` — the page's request context is Alex's session). */
async function taskIdsOf(page: Page, projectId: string): Promise<Map<string, string>> {
  const tree = await getTaskTree(page.request, projectId);
  return new Map(tree.nodes.map((node) => [node.title, node.id]));
}

function idOf(ids: Map<string, string>, title: string): string {
  const id = ids.get(title);
  if (!id) {
    throw new Error(`no demo task "${title}"`);
  }
  return id;
}

/** A press-move-release drag the viewer can follow: the cursor glides there with the button held (the ring shows). */
async function dragTo(page: Page, from: { x: number; y: number }, to: { x: number; y: number }): Promise<void> {
  await glide(page, from);
  await beat(page, 250);
  await page.mouse.down();
  await glide(page, { x: from.x + 6, y: from.y + (to.y === from.y ? 0 : Math.sign(to.y - from.y) * 6) });
  await glide(page, to);
  await beat(page, 350);
  await page.mouse.up();
}

/** The window's vertical scroll position (the E2E sources compile without the DOM library). */
async function scrollTop(page: Page): Promise<number> {
  return Number(await page.evaluate('window.scrollY'));
}

/** The ID of a live page of the team wiki by its title (contract `listWikiPages`). */
async function wikiPageId(page: Page, title: string): Promise<string> {
  const found = (await wikiPages(page.request, demo.team.id)).find((p) => p.title === title);
  if (!found) {
    throw new Error(`no demo wiki page "${title}"`);
  }
  return found.id;
}

/** The page's globals the in-page wiki steps use (no DOM library in the E2E sources — the shapes used here only). */
interface InPage {
  DataTransfer: new () => { setData(type: string, value: string): void };
  ClipboardEvent: new (type: string, init: Record<string, unknown>) => unknown;
  getSelection(): { selectAllChildren(node: unknown): void; collapseToEnd(): void } | null;
}

type InPageElement = { dispatchEvent(event: unknown): boolean; focus(): void };

/** Puts the caret at the end of the editor's content (ProseMirror follows the DOM selection) — e2e-15's `caretToEnd`. */
async function caretToEnd(editor: Locator): Promise<void> {
  await editor.evaluate((element) => {
    const browser = globalThis as unknown as InPage;
    (element as unknown as InPageElement).focus();
    const selection = browser.getSelection();
    selection?.selectAllChildren(element);
    selection?.collapseToEnd();
  });
}

/**
 * A paste of a range copied from a spreadsheet as plain tab-separated text (text/plain only, no HTML — the way a plain
 * text copy of cells arrives), delivered like the browser does: a `paste` event with its `clipboardData` (e2e-15's
 * `pasteInto`). The system clipboard is not used.
 */
async function pasteTsv(editor: Locator, text: string): Promise<void> {
  await editor.evaluate((element, tsv) => {
    const browser = globalThis as unknown as InPage;
    const data = new browser.DataTransfer();
    data.setData('text/plain', tsv);
    const event = new browser.ClipboardEvent('paste', { clipboardData: data, bubbles: true, cancelable: true });
    (element as unknown as InPageElement).dispatchEvent(event);
  }, text);
}

/** A whiteboard photo stand-in for the wiki upload: sticky notes in three columns (flat colours, drawn — no fixture). */
function whiteboardPng(): Buffer {
  const notes: [number, number, number][] = [
    [24, 44, 0xffe066],
    [24, 104, 0xffe066],
    [24, 164, 0xffe066],
    [148, 44, 0x8ce99a],
    [148, 104, 0x8ce99a],
    [272, 44, 0xffa8a8],
  ];
  return flatPng(380, 220, [
    [0, 0, 380, 220, 0xf1f3f5],
    [0, 0, 380, 26, 0x495057],
    [12, 9, 96, 17, 0xffffff],
    [132, 26, 134, 220, 0xadb5bd],
    [256, 26, 258, 220, 0xadb5bd],
    ...notes.flatMap(([x, y, colour]): [number, number, number, number, number][] => [
      [x, y, x + 92, y + 46, colour],
      [x + 10, y + 12, x + 70, y + 17, 0x495057],
      [x + 10, y + 26, x + 54, y + 31, 0x868e96],
    ]),
  ]);
}

/** The demo data of this API launch (set before each test). */
let demo: Demo;

test.describe('README GIFs', () => {
  test.beforeEach(async ({ page, newApi }) => {
    demo = await demoData(newApi);
    await installCursor(page);
  });

  test('01-sign-in: the sign-in screen, language and theme switch, signing in', async ({ page, t }, testInfo) => {
    await page.goto('/login');
    await expect(h1(page, t('pages:login.title'))).toBeVisible();
    await placeMouse(page, { x: 820, y: 620 });
    const banner = page.getByRole('banner');
    const language = banner.getByRole('combobox');
    const theme = (name: string) => banner.getByRole('button', { name, exact: true });

    await recordGif(page, testInfo, '01-sign-in', async () => {
      await beat(page, 1600);
      await glide(page, language);
      await beat(page, 300);
      await language.selectOption('ko');
      await expect(h1(page, translate('ko', 'pages:login.title'))).toBeVisible();
      await beat(page, 1600);
      await language.selectOption('en');
      await expect(h1(page, t('pages:login.title'))).toBeVisible();
      await beat(page, 700);

      await clickOn(page, theme(t('common:colorScheme.label')));
      await clickOn(page, page.getByRole('menuitemradio', { name: t('common:colorScheme.light'), exact: true }));
      await expect(page.locator('html')).toHaveAttribute('data-mantine-color-scheme', 'light');
      await beat(page, 1500);
      await clickOn(page, theme(t('common:colorScheme.label')));
      await clickOn(page, page.getByRole('menuitemradio', { name: t('common:colorScheme.dark'), exact: true }));
      await expect(page.locator('html')).toHaveAttribute('data-mantine-color-scheme', 'dark');
      await beat(page, 700);

      await typeInto(page, page.getByRole('textbox', { name: t('auth:fields.email'), exact: true }), PEOPLE.alex.email);
      await typeInto(page, page.getByRole('textbox', { name: t('auth:fields.password'), exact: true }), DEMO_PASSWORD, 25);
      await clickOn(page, page.getByRole('button', { name: t('auth:login.submit'), exact: true }));
      await expect(h1(page, t('pages:dashboard.title'))).toBeVisible();
      await expect(page.getByRole('main')).toContainText(WEBSITE);
      await beat(page, 1500);
    });
  });

  test('02-dashboard: the integrated dashboard and My tasks', async ({ page, t }, testInfo) => {
    await signedIn(page, '/');
    await expect(h1(page, t('pages:dashboard.title'))).toBeVisible();
    await expect(page.getByRole('main')).toContainText(WEBSITE);
    await placeMouse(page, { x: 700, y: 420 });

    await recordGif(page, testInfo, '02-dashboard', async () => {
      await beat(page, 1800);
      await glide(page, page.getByRole('heading', { name: t('dashboard:summary.title') }));
      await beat(page, 1200);
      await scrollBy(page, 480);
      await beat(page, 1500);
      await scrollBy(page, 560);
      await beat(page, 1800);
      await scrollBy(page, -1200);
      await beat(page, 500);
      await clickOn(
        page,
        page.getByRole('navigation', { name: t('nav:label') }).getByRole('link', { name: t('nav:items.myTasks') }),
      );
      await expect(h1(page, t('pages:myTasks.title'))).toBeVisible();
      await expect(page.getByRole('main')).toContainText('Home page mock-up');
      await beat(page, 1800);
      await clickOn(page, page.getByRole('switch', { name: t('dashboard:myTasks.includeClosed') }));
      await expect(page.getByRole('main')).toContainText('Requirements sign-off');
      await beat(page, 1800);
    });
  });

  test('03-personal-todo: quick add and complete a to-do', async ({ page, t }, testInfo) => {
    await signedIn(page, '/');
    await expect(h1(page, t('pages:dashboard.title'))).toBeVisible();
    await placeMouse(page, { x: 640, y: 380 });
    const personalTodo = page.getByRole('region', { name: t('project:personalTodo.title') });
    const title = 'Book a room for the retro';

    await recordGif(page, testInfo, '03-personal-todo', async () => {
      await beat(page, 800);
      await clickOn(
        page,
        page.getByRole('navigation', { name: t('nav:label') }).getByRole('link', { name: t('nav:items.projects') }),
      );
      await expect(h1(page, t('pages:projects.title'))).toBeVisible();
      await beat(page, 900);
      const quickAdd = personalTodo.getByRole('textbox', { name: t('task:quickAdd.label') });
      await typeInto(page, quickAdd, title);
      await beat(page, 300);
      await quickAdd.press('Enter');
      await expect(page.getByRole('alert').filter({ hasText: t('task:quickAdd.success', { title }) })).toBeVisible();
      await beat(page, 1400);
      await clickOn(page, personalTodo.getByRole('link', { name: t('project:personalTodo.open') }));
      const table = page.getByRole('table', { name: t('task:list.tableCaption') });
      await expect(table.getByRole('link', { name: title, exact: true })).toBeVisible();
      await beat(page, 1500);
      await clickOn(page, table.getByRole('link', { name: 'Prepare the sprint demo', exact: true }));
      await expect(h1(page, 'Prepare the sprint demo')).toBeVisible();
      await beat(page, 900);
      await clickOn(page, page.getByRole('combobox', { name: t('task:form.status'), exact: true }));
      await clickOn(page, page.getByRole('option', { name: 'Done', exact: true }));
      await clickOn(page, page.getByRole('button', { name: t('common:actions.save'), exact: true }));
      await expect(page.getByRole('alert').filter({ hasText: t('task:detail.saved') })).toBeVisible();
      await beat(page, 1600);
      await page.goBack();
      await expect(table.getByRole('link', { name: title, exact: true })).toBeVisible();
      await beat(page, 1800);
    });
  });

  test('04-team-workspace: members, adding a member and changing a role', async ({ page, t }, testInfo) => {
    await signedIn(page, '/workspaces');
    await expect(h1(page, t('pages:workspaces.title'))).toBeVisible();
    await placeMouse(page, { x: 640, y: 420 });

    await recordGif(page, testInfo, '04-team-workspace', async () => {
      await beat(page, 1200);
      await clickOn(page, page.getByRole('main').getByRole('link', { name: TEAM_NAME }));
      await expect(h1(page, TEAM_NAME)).toBeVisible();
      // The member list loads after the heading; on a busy machine that takes a few seconds.
      await expect(page.getByRole('row').filter({ hasText: PEOPLE.sam.email })).toBeVisible({ timeout: 15_000 });
      await beat(page, 1800);
      await clickOn(page, page.getByRole('button', { name: t('workspace:members.add'), exact: true }));
      const dialog = page.getByRole('dialog', { name: t('workspace:addMember.title') });
      await typeInto(page, dialog.getByRole('textbox', { name: t('workspace:addMember.email') }), PEOPLE.riley.email);
      await beat(page, 500);
      await clickOn(page, dialog.getByRole('button', { name: t('workspace:addMember.submit'), exact: true }));
      const riley = page.getByRole('row').filter({ hasText: PEOPLE.riley.email });
      await expect(riley).toBeVisible();
      await beat(page, 1500);
      const role = page.getByRole('combobox', { name: t('workspace:members.roleFor', { name: PEOPLE.riley.displayName }) });
      await clickOn(page, role);
      await beat(page, 500);
      await clickOn(page, page.getByRole('option', { name: t('workspace:role.ADMIN'), exact: true }));
      await expect(role).toHaveValue(t('workspace:role.ADMIN'));
      await beat(page, 2000);
    });
  });

  test('05-projects: the team projects, a project dashboard by status and by assignee', async ({ page, t }, testInfo) => {
    await signedIn(page, `/workspaces/${demo.people.alex.personalWorkspaceId}/projects`);
    await expect(h1(page, t('pages:projects.title'))).toBeVisible();
    await placeMouse(page, { x: 700, y: 360 });
    const switcher = page.getByRole('combobox', { name: t('workspace:switcher.label') });
    const main = page.getByRole('main');

    await recordGif(page, testInfo, '05-projects', async () => {
      await beat(page, 900);
      await clickOn(page, switcher);
      await beat(page, 400);
      await clickOn(page, page.getByRole('option', { name: TEAM_NAME }));
      await expect(page).toHaveURL(`/workspaces/${demo.team.id}/projects`);
      await expect(main.getByRole('link', { name: WEBSITE, exact: true })).toBeVisible();
      await beat(page, 2000);
      await clickOn(page, main.getByRole('link', { name: WEBSITE, exact: true }));
      await expect(h1(page, WEBSITE)).toBeVisible();
      const byStatus = page.getByRole('heading', { name: t('dashboard:project.byStatusTitle') });
      await expect(byStatus).toBeVisible();
      await beat(page, 1800);
      await glide(page, { x: 760, y: 520 });
      await scrollToShow(page, byStatus, 110);
      await beat(page, 2000);
      const byAssignee = page.getByRole('heading', { name: t('dashboard:project.byAssigneeTitle') });
      await scrollToShow(page, byAssignee, 150);
      await expect(page.getByRole('table', { name: t('dashboard:project.byAssigneeCaption') })).toContainText(
        PEOPLE.sam.displayName,
      );
      await glide(page, page.getByRole('rowheader', { name: PEOPLE.alex.displayName, exact: true }));
      await beat(page, 2200);
    });
  });

  test('06-list-wbs: the WBS tree grid — collapse, indent and outdent, drag to reorder', async ({ page, t }, testInfo) => {
    await rememberTeam(page);
    await signedIn(page, `/projects/${demo.website.id}/list`);
    const grid = page.getByRole('treegrid', { name: t('task:tree.caption') });
    const ids = await taskIdsOf(page, demo.website.id);
    const row = (title: string) => grid.locator(`tr[data-task-id="${idOf(ids, title)}"]`);
    const code = (title: string) => row(title).getByRole('gridcell').first();
    await expect(code('Design review')).toHaveText('2.3');
    await startAt(page, grid, 322);
    await placeMouse(page, { x: 760, y: 300 });

    await recordGif(page, testInfo, '06-list-wbs', async () => {
      await beat(page, 1500);
      // Collapse a finished phase: its rows leave the tree.
      await clickOn(page, row('Discovery').getByRole('button', { name: t('task:tree.collapse', { title: 'Discovery' }) }));
      await expect(row('Stakeholder interviews')).toHaveCount(0);
      await beat(page, 1100);

      // Alt+Shift+→ indents "Design review" under "Visual design" (2.3 → 2.2.4).
      await clickOn(page, code('Design review'));
      await expect(row('Design review')).toBeFocused();
      await beat(page, 300);
      await showKeys(page, 'Alt + Shift + →');
      await page.keyboard.press('Alt+Shift+ArrowRight');
      await expect(code('Design review')).toHaveText('2.2.4');
      await expect(row('Design review')).toHaveAttribute('aria-level', '3');
      await beat(page, 1700);

      // The row menu outdents it again (2.2.4 → 2.3).
      await clickOn(page, row('Design review').getByRole('button', { name: t('task:tree.rowMenu', { title: 'Design review' }) }));
      const menu = page.getByRole('menu');
      await expect(menu).toBeVisible();
      await beat(page, 900);
      await clickOn(page, menu.getByRole('menuitem', { name: t('task:tree.move.outdent') }));
      await expect(code('Design review')).toHaveText('2.3');
      await expect(row('Design review')).toHaveAttribute('aria-level', '2');
      await beat(page, 1500);

      // Drag "Style guide" (2.2.3) above "Home page mock-up" (2.2.1): it was done first.
      const source = await code('Style guide').boundingBox();
      const target = await row('Home page mock-up').boundingBox();
      if (!source || !target) {
        throw new Error('the rows are not laid out');
      }
      await dragTo(
        page,
        { x: Math.round(source.x + source.width / 2), y: Math.round(source.y + source.height / 2) },
        { x: Math.round(source.x + source.width / 2 + 140), y: Math.round(target.y + 5) },
      );
      await expect(code('Style guide')).toHaveText('2.2.1');
      await expect(code('Home page mock-up')).toHaveText('2.2.2');
      await beat(page, 1600);

      await clickOn(page, row('Discovery').getByRole('button', { name: t('task:tree.expand', { title: 'Discovery' }) }));
      await expect(row('Stakeholder interviews')).toBeVisible();
      await beat(page, 1500);
    });
  });

  test('07-board: the kanban board — WBS codes, summary badges, dragging a card', async ({ page, t }, testInfo) => {
    await rememberTeam(page);
    await signedIn(page, `/projects/${demo.website.id}/board`);
    const statuses = await workflowStatuses(page.request, demo.website.id);
    const named = (category: string) => statuses.find((status) => status.category === category)?.nameEn ?? category;
    const board = page.getByRole('region', { name: t('task:board.columns') });
    const column = (category: string) => board.getByRole('region', { name: named(category), exact: true });
    const card = (title: string) =>
      board.getByRole('listitem').filter({ has: page.getByRole('link', { name: title, exact: true }) });
    await expect(card('Pricing page mock-up')).toBeVisible();
    await placeMouse(page, { x: 760, y: 330 });
    const rootPicker = page.getByRole('combobox', { name: t('task:filters.root'), exact: true });

    await recordGif(page, testInfo, '07-board', async () => {
      await beat(page, 1200);
      // Narrow the board to one top-level task of the WBS.
      await clickOn(page, rootPicker);
      await beat(page, 500);
      await clickOn(page, page.getByRole('listbox').getByRole('option', { name: '2 Design' }));
      await expect(card('Stakeholder interviews')).toHaveCount(0);
      await expect(card('Front-end components')).toHaveCount(0);
      await expect(card('Visual design')).toContainText(t('task:summary.badge'));
      await expect(card('Home page mock-up')).toContainText(new RegExp(`${t('task:board.wbsCode')}: 2\\.2\\.\\d`));
      await beat(page, 600);
      await glide(page, { x: 760, y: 560 });
      await scrollToShow(page, board, 66);
      await beat(page, 600);
      await glide(page, card('Visual design').getByText(t('task:summary.badge'), { exact: true }));
      await beat(page, 1600);

      // Drag "Pricing page mock-up" to "In progress" by its priority text (a card's link and button keep their clicks).
      const grip = card('Pricing page mock-up').getByText(t('task:priority.MEDIUM'), { exact: true });
      const from = await grip.boundingBox();
      const to = await column('IN_PROGRESS').boundingBox();
      if (!from || !to) {
        throw new Error('the board is not laid out');
      }
      await dragTo(
        page,
        { x: Math.round(from.x + from.width / 2), y: Math.round(from.y + from.height / 2) },
        // Inside the column's box: a column is only as tall as its cards.
        { x: Math.round(to.x + to.width / 2), y: Math.round(Math.min(from.y + from.height / 2, to.y + to.height - 24)) },
      );
      await expect(column('IN_PROGRESS').getByRole('link', { name: 'Pricing page mock-up', exact: true })).toBeVisible();
      await beat(page, 2200);
    });
  });

  test('08-gantt: the timeline — dependencies, milestones, summary bars, moving and resizing a bar', async ({ page, t }, testInfo) => {
    await rememberTeam(page);
    await signedIn(page, `/projects/${demo.website.id}/timeline`);
    const chart = page.getByRole('grid');
    const bar = (title: string) => chart.getByRole('button', { name: new RegExp(`^${title}, `) });
    const scale = page.getByRole('radiogroup', { name: t('timeline:toolbar.scale') });
    await expect(bar('Pricing page mock-up')).toBeVisible();
    await startAt(page, page.getByRole('button', { name: t('timeline:toolbar.goToday'), exact: true }), 66);
    await placeMouse(page, { x: 760, y: 300 });
    const DAY_WIDTH = 28;
    const saved = (title: string) => page.getByRole('alert').filter({ hasText: title });

    await recordGif(page, testInfo, '08-gantt', async () => {
      await beat(page, 1200);
      // The whole plan in weeks: summary bars, dependency arrows, both milestones.
      await clickOn(page, scale.getByText(t('timeline:toolbar.scaleWeek'), { exact: true }));
      await beat(page, 1700);
      await clickOn(page, scale.getByText(t('timeline:toolbar.scaleDay'), { exact: true }));
      await clickOn(page, page.getByRole('button', { name: t('timeline:toolbar.goToday'), exact: true }));
      await beat(page, 500);
      // Collapse the finished phase: the rest moves up.
      await clickOn(page, chart.getByRole('button', { name: t('timeline:tree.collapse', { title: 'Discovery' }) }));
      await expect(bar('Stakeholder interviews')).toHaveCount(0);
      await beat(page, 1000);

      // Move "Pricing page mock-up" two days later: the "Visual design" summary grows with it.
      const pricing = await bar('Pricing page mock-up').boundingBox();
      if (!pricing) {
        throw new Error('the bar is not laid out');
      }
      const pricingFrom = { x: Math.round(pricing.x + pricing.width / 2), y: Math.round(pricing.y + pricing.height / 2) };
      await dragTo(page, pricingFrom, { x: pricingFrom.x + 2 * DAY_WIDTH, y: pricingFrom.y });
      await expect(saved('Pricing page mock-up')).toBeVisible();
      await beat(page, 1300);

      // Drag the end of "Home page mock-up": two days longer.
      const home = await bar('Home page mock-up').boundingBox();
      if (!home) {
        throw new Error('the bar is not laid out');
      }
      const homeEnd = { x: Math.round(home.x + home.width - 3), y: Math.round(home.y + home.height / 2) };
      await dragTo(page, homeEnd, { x: homeEnd.x + 2 * DAY_WIDTH, y: homeEnd.y });
      await expect(saved('Home page mock-up')).toBeVisible();
      await beat(page, 1300);

      // A summary bar is read-only: a double click says why.
      const visual = bar('Visual design');
      await glide(page, visual);
      await beat(page, 200);
      await visual.dblclick();
      const summary = page.getByRole('dialog', { name: t('timeline:summaryDialog.title', { title: 'Visual design' }) });
      await expect(summary.getByText(t('timeline:summaryDialog.derived'))).toBeVisible();
      await beat(page, 1700);
      // The footer's "Close" (the header's ✕ has the same name).
      await clickOn(page, summary.getByRole('button', { name: t('common:actions.close'), exact: true }).last());
      await expect(summary).toBeHidden();

      await clickOn(page, chart.getByRole('button', { name: t('timeline:tree.expand', { title: 'Discovery' }) }));
      await expect(bar('Stakeholder interviews')).toBeVisible();
      await beat(page, 1000);
    });
  });

  test('09-task-detail: custom fields, an attachment, comments and the activity history', async ({ page, t }, testInfo) => {
    await rememberTeam(page);
    await signedIn(page, '/');
    const taskId = idOf(await taskIdsOf(page, demo.website.id), 'Home page mock-up');
    await page.goto(`/tasks/${taskId}`);
    await expect(h1(page, 'Home page mock-up')).toBeVisible();
    const points = page.getByRole('textbox', { name: 'Story points' });
    await expect(points).toHaveValue('5');
    await placeMouse(page, { x: 760, y: 420 });
    const attachments = page.getByRole('region', { name: t('attachment:title'), exact: true });
    const discussion = page.getByRole('region', { name: t('comment:sectionTitle'), exact: true });

    await recordGif(page, testInfo, '09-task-detail', async () => {
      await beat(page, 1300);
      // Custom fields: Story points 5 → 8.
      await scrollToShow(page, page.getByRole('heading', { name: t('task:detail.customFieldsTitle') }), 90);
      await beat(page, 500);
      await clickOn(page, points);
      await points.press('ControlOrMeta+a');
      await points.pressSequentially('8', { delay: 80 });
      await clickOn(page, page.getByRole('button', { name: t('customField:values.save'), exact: true }));
      await expect(page.getByRole('alert').filter({ hasText: t('customField:values.saved') })).toBeVisible();
      await beat(page, 1100);

      // The attachment, previewed.
      await scrollToShow(page, attachments, 90);
      await beat(page, 400);
      await clickOn(page, attachments.getByRole('button', { name: t('attachment:previewFor', { name: 'home-hero-light.png' }) }));
      const preview = page.getByRole('dialog', { name: 'home-hero-light.png' });
      await expect(preview.getByRole('img', { name: 'home-hero-light.png' })).toBeVisible();
      await beat(page, 1400);
      await clickOn(page, preview.getByRole('button', { name: t('common:actions.close'), exact: true }));
      await expect(preview).toBeHidden();

      // The comments: a thread with a reply, and a new comment.
      const box = discussion.getByRole('textbox', { name: t('comment:form.newLabel'), exact: true });
      await scrollToShow(page, box, 600);
      await beat(page, 900);
      await typeInto(page, box, 'Lighter hero approved. On to the pricing page.', 25);
      await clickOn(page, discussion.getByRole('button', { name: t('comment:form.submit'), exact: true }));
      await expect(page.getByRole('alert').filter({ hasText: t('comment:created') })).toBeVisible();
      await beat(page, 1200);

      // The activity history, newest first.
      await scrollToShow(page, discussion, 70);
      await clickOn(page, discussion.getByRole('tab', { name: t('comment:tabs.activity') }));
      await expect(discussion.getByRole('list', { name: t('activity:listLabel') })).toContainText('Story points');
      await beat(page, 2200);
    });
  });

  test('10-settings: the workflow statuses and the custom fields of a project', async ({ page, t }, testInfo) => {
    await rememberTeam(page);
    await signedIn(page, `/projects/${demo.website.id}`);
    await expect(h1(page, WEBSITE)).toBeVisible();
    await placeMouse(page, { x: 760, y: 360 });
    const statuses = page.getByRole('table', { name: t('workflow:statuses.tableCaption') });
    const added = (text: string) => page.getByRole('alert').filter({ hasText: text });

    await recordGif(page, testInfo, '10-settings', async () => {
      await beat(page, 700);
      // The workflow: the statuses in board column order, a new "In review" status moved before the done ones.
      await clickOn(page, page.getByRole('tab', { name: t('project:detail.tabs.workflow'), exact: true }));
      await expect(statuses).toBeVisible();
      await glide(page, { x: 760, y: 520 });
      await scrollToShow(page, page.getByRole('tablist', { name: t('project:detail.tabsLabel') }), 70);
      await beat(page, 800);
      await clickOn(page, page.getByRole('button', { name: t('workflow:statuses.add'), exact: true }));
      const dialog = page.getByRole('dialog', { name: t('workflow:form.createTitle') });
      const nameEn = dialog.getByRole('textbox', { name: t('workflow:form.nameEn') });
      const nameKo = dialog.getByRole('textbox', { name: t('workflow:form.nameKo') });
      await typeInto(page, nameEn, 'In review', 40);
      await expect(nameKo).toHaveValue('In review'); // filled in from the English name
      await clickOn(page, nameKo);
      await nameKo.press('ControlOrMeta+a');
      await nameKo.pressSequentially('검토 중', { delay: 60 });
      await clickOn(page, dialog.getByRole('combobox', { name: t('workflow:form.category') }));
      await clickOn(page, page.getByRole('option', { name: t('task:category.IN_PROGRESS'), exact: true }));
      await clickOn(page, dialog.getByRole('button', { name: t('workflow:form.createSubmit'), exact: true }));
      await expect(added(t('workflow:form.created', { name: 'In review' }))).toBeVisible();
      // The row names the status in both languages: "In review (검토 중)".
      await expect(statuses.getByRole('rowheader', { name: /^In review/ })).toHaveText(/검토 중/);
      await beat(page, 400);
      const up = page.getByRole('button', { name: t('workflow:statuses.moveUpFor', { name: 'In review' }), exact: true });
      const rows = await statuses.getByRole('rowheader').count();
      await clickOn(page, up);
      await expect(added(t('workflow:statuses.moved', { name: 'In review', position: rows - 1 }))).toBeVisible();
      await beat(page, 200);
      await clickOn(page, up);
      await expect(added(t('workflow:statuses.moved', { name: 'In review', position: rows - 2 }))).toBeVisible();
      await beat(page, 900);

      // The custom fields of the project: a new date field.
      await scrollBy(page, -(await scrollTop(page)), 160);
      await clickOn(
        page,
        page
          .getByRole('navigation', { name: t('project:detail.views') })
          .getByRole('link', { name: t('project:detail.viewFields'), exact: true }),
      );
      await expect(h1(page, t('pages:projectFieldSettings.title'))).toBeVisible();
      const fields = page.getByRole('region', { name: t('customField:settings.title'), exact: true });
      await expect(fields.getByRole('rowheader', { name: 'Story points', exact: true })).toBeVisible();
      await beat(page, 700);
      await clickOn(page, fields.getByRole('button', { name: t('customField:settings.add'), exact: true }));
      const fieldDialog = page.getByRole('dialog', { name: t('customField:form.createTitle') });
      await typeInto(page, fieldDialog.getByRole('textbox', { name: t('customField:form.name'), exact: true }), 'Review date', 35);
      await typeInto(page, fieldDialog.getByRole('textbox', { name: t('customField:form.fieldKey'), exact: true }), 'review_date', 35);
      const type = fieldDialog.getByRole('combobox', { name: t('customField:form.fieldType'), exact: true });
      await clickOn(page, type);
      await clickOn(page, page.getByRole('option', { name: t('customField:type.DATE'), exact: true }));
      await expect(type).toHaveValue(t('customField:type.DATE'));
      await clickOn(page, fieldDialog.getByRole('button', { name: t('customField:form.createSubmit'), exact: true }));
      await expect(added(t('customField:form.created', { name: 'Review date' }))).toBeVisible();
      await expect(fields.getByRole('rowheader', { name: 'Review date', exact: true })).toBeVisible();
      await beat(page, 1500);
    });
  });

  test('11-notifications: the bell badge, the notification list, marking one read and opening one', async ({ page, t }, testInfo) => {
    await rememberTeam(page);
    await signedIn(page, '/');
    await expect(h1(page, t('pages:dashboard.title'))).toBeVisible();
    const unread = await unreadNotificationCount(page.request);
    expect(unread, 'the seed leaves Alex unread notifications').toBeGreaterThanOrEqual(3);
    const bell = (count: number) =>
      page.getByRole('banner').getByRole('link', { name: t('common:header.notificationsUnread', { unread: count }), exact: true });
    await expect(bell(unread)).toBeVisible();
    await placeMouse(page, { x: 700, y: 420 });
    const list = page.getByRole('list', { name: t('notification:listLabel'), exact: true });
    const item = (index: number) => list.getByRole('listitem').nth(index);

    await recordGif(page, testInfo, '11-notifications', async () => {
      await beat(page, 1200);
      await glide(page, bell(unread));
      await beat(page, 900);
      await clickOn(page, bell(unread), 100);
      await expect(page).toHaveURL('/notifications');
      await expect(h1(page, t('pages:notifications.title'))).toBeVisible();
      await expect(item(0)).toContainText(t('notification:unread'));
      await beat(page, 1200);
      await glide(page, item(0));
      await beat(page, 500);
      await glide(page, item(2));
      await beat(page, 700);

      // Mark one read without opening it: the badge drops.
      await clickOn(page, item(0).getByRole('button', { name: new RegExp(`^${t('notification:markRead')}`) }));
      await expect(page.getByRole('alert').filter({ hasText: t('notification:markedRead') })).toBeVisible();
      await expect(item(0)).toContainText(t('notification:read'));
      await expect(bell(unread - 1)).toBeVisible();
      await beat(page, 1500);

      // Open the next one: its task, and it is read too.
      await clickOn(page, item(1).getByRole('link').first());
      await expect(page).toHaveURL(/\/tasks\/[0-9a-f-]{36}$/);
      await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
      await expect(bell(unread - 2)).toBeVisible();
      await beat(page, 1000);
      await glide(page, bell(unread - 2));
      await beat(page, 1800);
    });
  });

  test('12-wiki-editor: the page tree, a new page, formatting, a spreadsheet paste, the Markdown source', async ({ page, t }, testInfo) => {
    await rememberTeam(page);
    await signedIn(page, '/');
    const handbookId = await wikiPageId(page, 'Team handbook');
    await page.goto(`/workspaces/${demo.team.id}/wiki/pages/${handbookId}`);
    const tree = page.getByRole('tree', { name: t('wiki:tree.label'), exact: true });
    const treeItem = (title: string) => tree.getByRole('treeitem', { name: title, exact: true });
    await expect(treeItem('Team handbook')).toHaveAttribute('aria-current', 'page');
    await placeMouse(page, { x: 760, y: 380 });
    const title = 'Sprint retro';
    const editor = page.getByRole('textbox', { name: t('wiki:editor.label'), exact: true });
    const toolbar = page.getByRole('toolbar', { name: t('wiki:editor.toolbar.label'), exact: true });
    const markdown = page.getByRole('button', { name: t('wiki:editor.markdown.toggle'), exact: true });

    await recordGif(page, testInfo, '12-wiki-editor', async () => {
      await beat(page, 1000);
      // A new page, typed into the tree itself.
      await clickOn(page, page.getByRole('button', { name: t('wiki:tree.newPage'), exact: true }));
      await typeInto(page, page.getByRole('textbox', { name: t('wiki:form.newTitle'), exact: true }), title, 30);
      await page.keyboard.press('Enter');
      await expect(page.getByText(t('wiki:form.created', { title }), { exact: true })).toBeVisible();
      await beat(page, 300);
      await clickOn(page, treeItem(title));
      await expect(h1(page, title)).toBeVisible();
      await beat(page, 300);
      await clickOn(page, page.getByRole('button', { name: t('wiki:page.edit'), exact: true }));
      await expect(editor).toBeVisible();

      // Markdown-style typing: a heading, a list, bold.
      await clickOn(page, editor);
      await caretToEnd(editor);
      await page.keyboard.type('## Went well', { delay: 20 });
      await page.keyboard.press('Enter');
      await page.keyboard.type('- Faster reviews', { delay: 20 });
      await page.keyboard.press('Enter');
      await page.keyboard.type('**Zero** open bugs', { delay: 20 });
      await page.keyboard.press('Enter');
      await page.keyboard.press('Enter');
      await expect(editor.getByRole('heading', { level: 2, name: 'Went well', exact: true })).toBeVisible();
      await expect(editor.locator('strong', { hasText: 'Zero' })).toHaveText('Zero');
      await beat(page, 300);

      // Cells copied from a spreadsheet (tab-separated text) become a table.
      const caret = await editor.locator('p').last().boundingBox();
      if (!caret) {
        throw new Error('the editor is not laid out');
      }
      await glide(page, { x: Math.round(caret.x + 8), y: Math.round(caret.y + caret.height / 2) });
      await showKeys(page, 'Ctrl / ⌘ + V');
      await beat(page, 300);
      await pasteTsv(editor, 'Area\tPlanned\tDone\r\nDesign\t8\t8\r\nFront-end\t13\t11\r\nContent\t5\t5\r\n');
      const table = editor.locator('table');
      await expect(table.locator('tr')).toHaveCount(4);
      await beat(page, 900);
      // Its first row becomes the header row (the toolbar's table tools).
      await clickOn(page, table.locator('td', { hasText: 'Planned' }));
      await clickOn(page, toolbar.getByRole('button', { name: new RegExp(`${t('wiki:editor.toolbar.toggleHeaderRow')}$`) }));
      await expect(table.locator('th')).toHaveCount(3);
      await beat(page, 700);

      // The same page as Markdown source, and back.
      await clickOn(page, markdown);
      const source = page.getByRole('textbox', { name: t('wiki:editor.markdown.sourceLabel') });
      await expect(source).toHaveValue(/Went well[\s\S]*Zero[\s\S]*\|\s*Area/);
      await beat(page, 2000);
      await clickOn(page, markdown);
      await expect(table).toBeVisible();
      await beat(page, 300);

      await clickOn(page, page.getByRole('button', { name: t('wiki:editor.save'), exact: true }));
      await expect(page.getByText(t('wiki:editor.saved'), { exact: true })).toBeVisible();
      await beat(page, 400);
      await clickOn(page, page.getByRole('button', { name: t('wiki:editor.close'), exact: true }));
      const shown = page.getByRole('document', { name: t('wiki:page.contentLabel', { title }), exact: true });
      await expect(shown.locator('th', { hasText: 'Planned' })).toBeVisible();
      await beat(page, 1500);
    });
  });

  test('13-wiki-files-trash: uploading files into a page, moving a page to the trash and restoring it', async ({ page, t }, testInfo) => {
    await rememberTeam(page);
    await signedIn(page, '/');
    const notesId = await wikiPageId(page, 'Meeting notes');
    await page.goto(`/workspaces/${demo.team.id}/wiki/pages/${notesId}`);
    const tree = page.getByRole('tree', { name: t('wiki:tree.label'), exact: true });
    const treeItem = (title: string) => tree.getByRole('treeitem', { name: title, exact: true });
    await expect(treeItem('Meeting notes')).toHaveAttribute('aria-current', 'page');
    await expect(treeItem('Release process')).toBeVisible();
    await placeMouse(page, { x: 760, y: 380 });
    const editor = page.getByRole('textbox', { name: t('wiki:editor.label'), exact: true });
    const picture = { name: 'planning-whiteboard.png', mimeType: 'image/png', buffer: whiteboardPng() };
    const notes = pdfFile('planning-notes.pdf', 'Planning notes');

    await recordGif(page, testInfo, '13-wiki-files-trash', async () => {
      await beat(page, 700);
      await clickOn(page, page.getByRole('button', { name: t('wiki:page.edit'), exact: true }));
      await clickOn(page, editor);
      await caretToEnd(editor);
      await page.keyboard.type('Whiteboard from the planning session:', { delay: 22 });
      await page.keyboard.press('Enter');
      await beat(page, 300);

      // "Upload files": a picture goes in as an image, any other file as a download link.
      const chooser = page.waitForEvent('filechooser');
      await clickOn(
        page,
        page
          .getByRole('toolbar', { name: t('wiki:editor.toolbar.label'), exact: true })
          .getByRole('button', { name: t('wiki:editor.toolbar.upload'), exact: true }),
      );
      await (await chooser).setFiles([picture, notes]);
      await expect(editor.getByRole('img', { name: picture.name, exact: true })).toBeVisible();
      await expect(editor.getByRole('link', { name: notes.name, exact: true })).toBeVisible();
      await beat(page, 1000);
      await clickOn(page, page.getByRole('button', { name: t('wiki:editor.save'), exact: true }));
      await expect(page.getByText(t('wiki:editor.saved'), { exact: true })).toBeVisible();
      await clickOn(page, page.getByRole('button', { name: t('wiki:editor.close'), exact: true }));
      const files = page.getByRole('list', { name: t('wiki:files.listLabel'), exact: true });
      await expect(files).toContainText(notes.name);
      await glide(page, files);
      await beat(page, 1200);

      // A page with a subpage goes to the trash together with it…
      await clickOn(page, page.getByRole('button', { name: t('wiki:actions.menuFor', { title: 'Release process' }), exact: true }));
      await clickOn(page, page.getByRole('menuitem', { name: t('wiki:actions.trash'), exact: true }));
      const confirm = page.getByRole('dialog', { name: t('wiki:trashConfirm.title'), exact: true });
      await expect(confirm).toContainText(t('wiki:trashConfirm.bodyWithChildren', { title: 'Release process', count: 1 }));
      await beat(page, 1000);
      await clickOn(page, confirm.getByRole('button', { name: t('wiki:trashConfirm.confirm'), exact: true }));
      await expect(page.getByText(t('wiki:trashConfirm.done', { title: 'Release process' }), { exact: true })).toBeVisible();
      await expect(treeItem('Release process')).toHaveCount(0);
      await beat(page, 700);

      // …and comes back from the trash.
      await clickOn(page, page.getByRole('link', { name: t('wiki:tree.trash'), exact: true }));
      await expect(h1(page, t('wiki:trash.title'))).toBeVisible();
      await expect(
        page.getByRole('table', { name: t('wiki:trash.listLabel'), exact: true }).getByRole('row').filter({ hasText: 'Release process' }),
      ).toBeVisible();
      await beat(page, 1000);
      await clickOn(page, page.getByRole('button', { name: t('wiki:trash.restoreFor', { title: 'Release process' }), exact: true }));
      await expect(page.getByText(t('wiki:trash.restored', { title: 'Release process' }), { exact: true })).toBeVisible();
      await expect(treeItem('Release process')).toBeVisible();
      await glide(page, treeItem('Release process'));
      await beat(page, 1400);
    });
  });

  test('14-theme-language: dark and light, English and Korean on a signed-in screen', async ({ page }, testInfo) => {
    await rememberTeam(page);
    await signedIn(page, `/projects/${demo.website.id}`);
    await expect(h1(page, WEBSITE)).toBeVisible();
    await expect(page.locator('html')).toHaveAttribute('data-mantine-color-scheme', 'dark');
    await placeMouse(page, { x: 760, y: 420 });
    const banner = page.getByRole('banner');
    // Its name follows the language ("Language" / "언어"): the banner's only combobox.
    const language = banner.getByRole('combobox');
    const theme = (lang: 'en' | 'ko') => banner.getByRole('button', { name: translate(lang, 'common:colorScheme.label'), exact: true });
    const scheme = (lang: 'en' | 'ko', key: 'light' | 'dark') =>
      page.getByRole('menuitemradio', { name: translate(lang, `common:colorScheme.${key}`), exact: true });
    const views = (lang: 'en' | 'ko') => page.getByRole('navigation', { name: translate(lang, 'project:detail.views') });

    await recordGif(page, testInfo, '14-theme-language', async () => {
      await beat(page, 1400);
      await clickOn(page, theme('en'));
      await clickOn(page, scheme('en', 'light'));
      await expect(page.locator('html')).toHaveAttribute('data-mantine-color-scheme', 'light');
      await beat(page, 1800);
      await glide(page, language);
      await beat(page, 300);
      await language.selectOption('ko');
      await expect(views('ko')).toBeVisible();
      await beat(page, 2000);
      await clickOn(page, theme('ko'));
      await clickOn(page, scheme('ko', 'dark'));
      await expect(page.locator('html')).toHaveAttribute('data-mantine-color-scheme', 'dark');
      await beat(page, 1800);
      await glide(page, language);
      await beat(page, 300);
      await language.selectOption('en');
      await expect(views('en')).toBeVisible();
      await beat(page, 1800);
    });
  });
});
