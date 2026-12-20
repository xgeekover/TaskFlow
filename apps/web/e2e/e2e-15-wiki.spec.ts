/**
 * E2E-15 위키 (AC-375, implementation-plan §5H W14 — ADR-013, D-123~D-127). Korean (dark) and English (light), like
 * every flow.
 *
 * Tree: the owner of a team workspace builds a three-level tree in the tree itself (New page, then "Add child page"
 * twice), moves a page with Alt+Shift+arrows (before its sibling, back, then under the previous sibling) and another
 * with a mouse drag (onto the middle of a row = inside it), moves a page with a child to the trash, restores it from
 * the trash screen, and a non-member who opens a page's address gets the "not found or no access" screen (404 —
 * D-010). Every move is read back through the API.
 *
 * Editor: a member edits a page the owner made (FR-364 — every member edits): Markdown input rules (`## `, `- `,
 * `**…**`), a typed `www.` address autolinks and is stored as a full `https://` URL the server accepts (W14 security
 * re-check), Mod+Shift+S strikes and does not save while Mod+S saves (W10 cycle 2 N1 — the strike shortcut used to
 * save), an Excel-format paste (a synthetic paste event whose DataTransfer carries Excel's `text/html` and the TSV
 * `text/plain`) becomes one table with its merged cells, the toolbar's "Upload files" button inserts a download link
 * that answers 200 with `Content-Disposition: attachment`, and a PNG dropped on the page becomes an inline image.
 * The saved document is read back through the API.
 *
 * Tree by mouse and layout (2026-12-13, Confluence-like pass — D-138, AC-394 … AC-408): a real mouse click on a
 * parent's chevron folds and unfolds it without opening the page or moving anything, the row's "+" types a child page
 * into its group, "Expand all" / "Collapse all" (also under a title filter), the keys only as the tree's visually hidden description, the title
 * filter, the tree panel (a rail, remembered across a reload; one bar below md) and the Files area (with its count,
 * remembered for other pages and the editor) fold, dotted guides on nested rows, 14 px rows, "+" and "…" shown on hover
 * and on the open page, a sticky panel whose tree scrolls on its own, drop indicators above the guides, and the 24 px
 * minimum target size.
 *
 * axe (serious/critical 0) on the tree, the page view, the editor and the trash, and on each new state (a hovered row,
 * the "+" draft, the filter folded, the panel folded, Files folded). The real Excel / Google Sheets / LibreOffice
 * clipboards stay a person's check (implementation-plan §5H W14).
 */
import type { Locator, Page } from '@playwright/test';

import {
  addWorkspaceMember,
  createTeamWorkspace,
  createWikiPage,
  getWikiPage,
  newAccount,
  register,
  type WikiDocument,
  wikiPageFiles,
  wikiPages,
  type WikiPageSummary,
  uploadWikiFile,
  wikiTrash,
} from './support/api';
import { excelClipboardAsExcelWritesIt, type ClipboardFlavours, pdfFile, pngFile, type SampleFile } from './support/files';
import { checkScreen, expect, test, type Translate } from './support/fixtures';
import { dragWithMouse, middleOf, settled } from './support/ui';

/** The tree of the wiki's side panel (`role="tree"` — WAI-ARIA APG tree view, FR-366). */
function treeOf(page: Page, t: Translate): Locator {
  return page.getByRole('tree', { name: t('wiki:tree.label'), exact: true });
}

function itemOf(page: Page, t: Translate, title: string): Locator {
  return treeOf(page, t).getByRole('treeitem', { name: title, exact: true });
}

/** A page's row — the part of its treeitem a mouse drag starts on and drops onto (`data-drop-page-id`). */
function rowOf(page: Page, pageId: string): Locator {
  return page.locator(`[data-drop-page-id="${pageId}"]`);
}

/** Types a title into the tree's inline "new page" input and saves it with Enter. */
async function typeNewTitle(page: Page, t: Translate, title: string): Promise<void> {
  const input = page.getByRole('textbox', { name: t('wiki:form.newTitle'), exact: true });
  await input.fill(title);
  await input.press('Enter');
  await expect(page.getByText(t('wiki:form.created', { title }), { exact: true })).toBeVisible();
  await expect(itemOf(page, t, title)).toBeVisible();
}

/** Opens a row's actions menu with its "…" button and picks an item. */
async function pickAction(page: Page, t: Translate, title: string, action: string): Promise<void> {
  await page.getByRole('button', { name: t('wiki:actions.menuFor', { title }), exact: true }).click();
  await page.getByRole('menuitem', { name: action, exact: true }).click();
}

/**
 * Runs one move (a key or a drag) and waits until it has settled: the move request, then the tree's reload that ends
 * it (`useMoveWikiPage` — a second move before that is refused with "the previous move is still being saved").
 */
async function settledMove(page: Page, workspaceId: string, move: () => Promise<void>): Promise<void> {
  const treePath = `/api/v1/workspaces/${workspaceId}/wiki/pages`;
  const moved = page.waitForResponse((r) => r.request().method() === 'POST' && /\/api\/v1\/wiki\/pages\/[^/]+\/move$/.test(r.url()));
  const reloaded = page.waitForResponse((r) => r.request().method() === 'GET' && new URL(r.url()).pathname === treePath);
  await move();
  expect((await moved).status()).toBe(200);
  expect((await reloaded).status()).toBe(200);
  await settled(page);
}

/** The titles of one parent's children in tree order (`listWikiPages` is parents first, then `position`). */
function childTitles(pages: readonly WikiPageSummary[], parentId: string | null): string[] {
  return pages.filter((p) => p.parentId === parentId).map((p) => p.title);
}

function idOf(pages: readonly WikiPageSummary[], title: string): string {
  const found = pages.find((p) => p.title === title);
  if (!found) {
    throw new Error(`no live wiki page '${title}'`);
  }
  return found.id;
}

/**
 * A computed style of an element (or of its `::before` / `::after`). The E2E sources compile without the DOM library
 * (tsconfig.node.json), so `getComputedStyle` is reached through `globalThis`.
 */
async function computedStyle(locator: Locator, property: string, pseudo?: '::before' | '::after'): Promise<string> {
  return locator.evaluate(
    (element, [name, pseudoElement]) => {
      const browser = globalThis as unknown as {
        getComputedStyle(target: unknown, pseudo: string | null): { getPropertyValue(name: string): string };
      };
      return browser.getComputedStyle(element, pseudoElement ?? null).getPropertyValue(name);
    },
    [property, pseudo ?? null] as const,
  );
}

/** A pointer target of at least 24 × 24 CSS px (WCAG 2.5.8). */
async function expectTargetSize(target: Locator): Promise<void> {
  const box = await target.boundingBox();
  expect(box, `${String(target)} is on screen`).not.toBeNull();
  expect(box?.width ?? 0, `${String(target)} width`).toBeGreaterThanOrEqual(24);
  expect(box?.height ?? 0, `${String(target)} height`).toBeGreaterThanOrEqual(24);
}

/**
 * What a pointer (or `document.elementFromPoint`) meets at an element's middle — or 4 px from its inline start: 'itself'
 * when that is the element or one of its children, else the tag and classes of what is drawn over it. `toBeVisible()`
 * does not see an element covered by another one (UX-01 review R1, R2).
 */
async function topAt(target: Locator, where: 'middle' | 'start' = 'middle'): Promise<string> {
  return target.evaluate((element, at) => {
    interface Shape {
      getBoundingClientRect(): { left: number; top: number; width: number; height: number };
      contains(other: unknown): boolean;
    }
    interface Found {
      tagName: string;
      getAttribute(name: string): string | null;
    }
    const doc = (globalThis as unknown as { document: { elementFromPoint(x: number, y: number): Found | null } }).document;
    const self = element as unknown as Shape;
    const box = self.getBoundingClientRect();
    const x = at === 'start' ? box.left + 4 : box.left + box.width / 2;
    const found = doc.elementFromPoint(x, box.top + box.height / 2);
    if (found !== null && self.contains(found)) {
      return 'itself';
    }
    return found === null ? 'nothing' : `${found.tagName.toLowerCase()}.${found.getAttribute('class') ?? ''}`;
  }, where);
}

/**
 * The middle of the area where two elements' boxes overlap (viewport coordinates, like `elementFromPoint`), or null when
 * they do not overlap.
 */
async function overlapMiddle(first: Locator, second: Locator): Promise<{ x: number; y: number } | null> {
  const [a, b] = [await first.boundingBox(), await second.boundingBox()];
  if (a === null || b === null) {
    return null;
  }
  const left = Math.max(a.x, b.x);
  const right = Math.min(a.x + a.width, b.x + b.width);
  const top = Math.max(a.y, b.y);
  const bottom = Math.min(a.y + a.height, b.y + b.height);
  return right - left >= 1 && bottom - top >= 1 ? { x: (left + right) / 2, y: (top + bottom) / 2 } : null;
}

/**
 * Waits until `target` has come to rest: none of its own transitions or animations running (`getAnimations()` also
 * lists one about to start) and the same box at two polls in a row. The AppShell navbar slides in when the menu button
 * opens it (a `transform` transition, Mantine's `transitionDuration` 200 ms) and `toBeVisible()` already holds in its
 * first frame: measured right after it, the drawer was still on its way and did not yet lie over the wiki panel (FU-02
 * gate, cycle 2).
 */
async function untilAtRest(target: Locator, what: string): Promise<void> {
  let before: string | undefined;
  await expect
    .poll(
      async () => {
        const moving = await target.evaluate((element) =>
          (element as unknown as { getAnimations(): { playState: string }[] })
            .getAnimations()
            .some((animation) => animation.playState === 'running'),
        );
        const box = JSON.stringify(await target.boundingBox());
        const still = !moving && box === before;
        before = box;
        return still;
      },
      { message: `${what} has come to rest: no transition running and the same box at two polls in a row` },
    )
    .toBe(true);
}

/** What `document.elementFromPoint` meets at a point: 'inside' when that is `container` or in it, else its tag and classes. */
async function topAtPoint(container: Locator, point: { x: number; y: number }): Promise<string> {
  return container.evaluate((element, at) => {
    interface Found {
      tagName: string;
      getAttribute(name: string): string | null;
    }
    const doc = (globalThis as unknown as { document: { elementFromPoint(x: number, y: number): Found | null } }).document;
    const found = doc.elementFromPoint(at.x, at.y);
    if (found !== null && (element as unknown as { contains(other: unknown): boolean }).contains(found)) {
      return 'inside';
    }
    return found === null ? 'nothing' : `${found.tagName.toLowerCase()}.${found.getAttribute('class') ?? ''}`;
  }, point);
}

/**
 * Focuses the wiki panel's "skip to page content" link (its first stop) and checks it is shown on top of everything at
 * its place — the app header is fixed above the page (W8 review N6: visible while focused, WCAG 2.4.7 and 2.4.11).
 */
async function expectSkipLinkOnTop(page: Page, t: Translate, state: string): Promise<void> {
  const nav = page.getByRole('navigation', { name: t('wiki:tree.navLabel'), exact: true });
  const link = nav.getByRole('link', { name: t('wiki:tree.skipToPage'), exact: true });
  await link.focus();
  await expect(link).toBeFocused();
  await expect(link).toBeInViewport({ ratio: 1 });
  expect(await topAt(link), `${state}: what is drawn at the focused skip link's middle`).toBe('itself');
}

/**
 * The panel's toggle, drawn over the start of the tree's header row, leaves "New page" free: the boxes do not meet, the
 * toggle is on the same row, and a press on "New page" near its start (its "+") reaches it (UX-01 review R2).
 */
async function expectToggleBesideNewPage(page: Page, t: Translate, state: string): Promise<void> {
  const toggle = page.getByRole('button', { name: t('wiki:tree.panelToggle'), exact: true });
  const newPage = page.getByRole('button', { name: t('wiki:tree.newPage'), exact: true });
  const toggleBox = await toggle.boundingBox();
  const newPageBox = await newPage.boundingBox();
  if (!toggleBox || !newPageBox) {
    throw new Error(`${state}: the tree header is not on screen`);
  }
  const boxes = `toggle ${JSON.stringify(toggleBox)}, New page ${JSON.stringify(newPageBox)}`;
  const meet =
    toggleBox.x < newPageBox.x + newPageBox.width &&
    newPageBox.x < toggleBox.x + toggleBox.width &&
    toggleBox.y < newPageBox.y + newPageBox.height &&
    newPageBox.y < toggleBox.y + toggleBox.height;
  expect(meet, `${state}: the boxes meet — ${boxes}`).toBe(false);
  const middle = (box: { y: number; height: number }) => box.y + box.height / 2;
  expect(Math.abs(middle(toggleBox) - middle(newPageBox)), `${state}: one row — ${boxes}`).toBeLessThanOrEqual(2);
  expect(await topAt(newPage, 'start'), `${state}: what a press at the start of "New page" meets`).toBe('itself');
  expect(await topAt(toggle), `${state}: what a press on the toggle meets`).toBe('itself');
}

/**
 * The dotted guides of a nested row end and tick at its middle (`--tf-wiki-tree-row-height` — 44 px rows on a phone or
 * touch screen, UX-01 review R5): the `li::after` tick and, on the last child, the `li::before` line.
 */
async function expectGuidesAtRowMiddle(lastChildNode: Locator, lastChildRow: Locator, state: string): Promise<void> {
  const rowBox = await lastChildRow.boundingBox();
  if (!rowBox) {
    throw new Error(`${state}: the row is not on screen`);
  }
  const tick = Number.parseFloat(await computedStyle(lastChildNode, 'top', '::after'));
  const line = Number.parseFloat(await computedStyle(lastChildNode, 'height', '::before'));
  expect(Math.abs(tick - rowBox.height / 2), `${state}: tick at ${tick} px in a ${rowBox.height} px row`).toBeLessThanOrEqual(1);
  expect(Math.abs(line - rowBox.height / 2), `${state}: line end at ${line} px in a ${rowBox.height} px row`).toBeLessThanOrEqual(1);
}

/**
 * The page's globals the in-page steps use. The E2E sources compile without the DOM library (tsconfig.node.json), so
 * they are reached through `globalThis` with just the shapes used here.
 */
interface InPage {
  DataTransfer: new () => { setData(type: string, value: string): void; items: { add(file: unknown): void } };
  ClipboardEvent: new (type: string, init: Record<string, unknown>) => unknown;
  DragEvent: new (type: string, init: Record<string, unknown>) => unknown;
  File: new (bits: unknown[], name: string, options: { type: string }) => unknown;
  getSelection(): { selectAllChildren(node: unknown): void; collapseToEnd(): void } | null;
}

type InPageElement = { dispatchEvent(event: unknown): boolean; focus(): void };

/** Puts the caret at the end of the editor's content (ProseMirror follows the DOM selection). */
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
 * A paste the way the browser delivers one: a `paste` event whose `clipboardData` holds the copy's flavours. The
 * system clipboard is not used (headless, and it would leak between parallel tests).
 */
async function pasteInto(editor: Locator, { html, text }: ClipboardFlavours): Promise<void> {
  await editor.evaluate(
    (element, flavours) => {
      const browser = globalThis as unknown as InPage;
      const data = new browser.DataTransfer();
      data.setData('text/html', flavours.html);
      data.setData('text/plain', flavours.text);
      const event = new browser.ClipboardEvent('paste', { clipboardData: data, bubbles: true, cancelable: true });
      (element as unknown as InPageElement).dispatchEvent(event);
    },
    { html, text },
  );
}

/** Drops a file at the end of `target` (an element inside the editor) — a `drop` event with a DataTransfer file. */
async function dropFileOn(editor: Locator, target: Locator, file: SampleFile): Promise<void> {
  const box = await target.boundingBox();
  if (!box) {
    throw new Error('the drop target is not on screen');
  }
  await editor.evaluate(
    (element, drop) => {
      const browser = globalThis as unknown as InPage;
      const bytes = Uint8Array.from(atob(drop.base64), (c) => c.charCodeAt(0));
      const data = new browser.DataTransfer();
      data.items.add(new browser.File([bytes], drop.name, { type: drop.mimeType }));
      const event = new browser.DragEvent('drop', {
        dataTransfer: data,
        clientX: drop.x,
        clientY: drop.y,
        bubbles: true,
        cancelable: true,
      });
      (element as unknown as InPageElement).dispatchEvent(event);
    },
    {
      name: file.name,
      mimeType: file.mimeType,
      base64: file.buffer.toString('base64'),
      x: box.x + box.width - 2,
      y: box.y + box.height / 2,
    },
  );
}

/**
 * The editor's Mod key on this browser, read the way the editor reads it (src/features/wiki/editor/shortcuts.ts
 * `isApplePlatform`): ⌘ on Apple platforms, Ctrl elsewhere. Playwright's `Desktop Chrome` reports a Windows user agent
 * on every host, so this is not the host's own modifier (`ControlOrMeta`).
 */
async function shortcutModifier(page: Page): Promise<'Meta' | 'Control'> {
  const platform = await page.evaluate(() => {
    const nav = (globalThis as unknown as { navigator: { userAgentData?: { platform?: string }; platform?: string; userAgent?: string } })
      .navigator;
    return nav.userAgentData?.platform || nav.platform || nav.userAgent || '';
  });
  test.info().annotations.push({ type: 'platform', description: platform });
  return /mac|iphone|ipad|ipod/i.test(platform) ? 'Meta' : 'Control';
}

interface DocNode {
  type: string;
  attrs?: Record<string, unknown>;
  content?: DocNode[];
  marks?: { type: string; attrs?: Record<string, unknown> }[];
  text?: string;
}

/** Every node of a stored document, depth first. */
function nodesOf(doc: WikiDocument): DocNode[] {
  const all: DocNode[] = [];
  const walk = (node: DocNode) => {
    all.push(node);
    node.content?.forEach(walk);
  };
  walk(doc);
  return all;
}

function markedText(nodes: readonly DocNode[], mark: string): string[] {
  return nodes.filter((n) => n.type === 'text' && n.marks?.some((m) => m.type === mark)).map((n) => n.text ?? '');
}

test.describe('E2E-15 wiki', () => {
  test(
    'E2E-15 builds a three-level tree, moves pages by keyboard and by mouse, trashes and restores a branch; a non-member gets 404',
    { tag: ['@E2E-15', '@AC-375', '@AC-356', '@AC-360', '@AC-368', '@AC-369'] },
    async ({ page, openPage, t, lang, watch }, testInfo) => {
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const options = { locale: lang, timeZone } as const;
      const owner = newAccount('15', testInfo, lang === 'ko' ? '소유자' : 'Owner');
      const outsider = newAccount('15', testInfo, lang === 'ko' ? '외부인' : 'Outsider');
      await register(page.request, owner, options);
      const workspace = await createTeamWorkspace(page.request, `Wiki ${owner.suffix}`);
      const request = page.request;

      await page.goto(`/workspaces/${workspace.id}/wiki`);
      await expect(page.getByRole('heading', { level: 1, name: t('wiki:title'), exact: true })).toBeVisible();
      await expect(page.getByText(t('wiki:home.emptyTitle'), { exact: true })).toBeVisible();

      // ── A three-level tree, typed in the tree itself ──
      await page.getByRole('button', { name: t('wiki:tree.newPage'), exact: true }).click();
      await typeNewTitle(page, t, 'Alpha');
      await pickAction(page, t, 'Alpha', t('wiki:actions.addChild'));
      await typeNewTitle(page, t, 'Beta');
      await pickAction(page, t, 'Beta', t('wiki:actions.addChild'));
      await typeNewTitle(page, t, 'Gamma');
      await page.getByRole('button', { name: t('wiki:tree.newPage'), exact: true }).click();
      await typeNewTitle(page, t, 'Delta');
      await expect(itemOf(page, t, 'Alpha')).toHaveAttribute('aria-level', '1');
      await expect(itemOf(page, t, 'Beta')).toHaveAttribute('aria-level', '2');
      await expect(itemOf(page, t, 'Gamma')).toHaveAttribute('aria-level', '3');
      let pages = await wikiPages(request, workspace.id);
      expect(childTitles(pages, null)).toEqual(['Alpha', 'Delta']);
      expect(childTitles(pages, idOf(pages, 'Alpha'))).toEqual(['Beta']);
      expect(childTitles(pages, idOf(pages, 'Beta'))).toEqual(['Gamma']);
      await checkScreen(page, 'wiki tree');

      // ── Keyboard moves (Alt+Shift+arrows on the focused treeitem) ──
      const delta = itemOf(page, t, 'Delta');
      await delta.focus();
      await settledMove(page, workspace.id, () => page.keyboard.press('Alt+Shift+ArrowUp'));
      await expect
        .poll(async () => childTitles(await wikiPages(request, workspace.id), null))
        .toEqual(['Delta', 'Alpha']);
      await expect(delta).toBeFocused();
      await expect(delta).toHaveAttribute('aria-posinset', '1');
      await settledMove(page, workspace.id, () => page.keyboard.press('Alt+Shift+ArrowDown'));
      await expect
        .poll(async () => childTitles(await wikiPages(request, workspace.id), null))
        .toEqual(['Alpha', 'Delta']);
      await expect(delta).toBeFocused();
      await settledMove(page, workspace.id, () => page.keyboard.press('Alt+Shift+ArrowRight'));
      await expect
        .poll(async () => {
          const now = await wikiPages(request, workspace.id);
          return childTitles(now, idOf(now, 'Alpha'));
        })
        .toEqual(['Beta', 'Delta']);
      await expect(delta).toHaveAttribute('aria-level', '2');
      await expect(delta).toBeFocused();

      // ── A mouse drag: Gamma onto the middle of Delta's row = inside Delta ──
      pages = await wikiPages(request, workspace.id);
      const gammaRow = rowOf(page, idOf(pages, 'Gamma'));
      const deltaRow = rowOf(page, idOf(pages, 'Delta'));
      const from = await middleOf(gammaRow);
      const to = await middleOf(deltaRow);
      await settledMove(page, workspace.id, () => dragWithMouse(page, from, to));
      await expect
        .poll(async () => {
          const now = await wikiPages(request, workspace.id);
          return childTitles(now, idOf(now, 'Delta'));
        })
        .toEqual(['Gamma']);
      await expect(itemOf(page, t, 'Gamma')).toHaveAttribute('aria-level', '3');
      pages = await wikiPages(request, workspace.id);
      expect(childTitles(pages, idOf(pages, 'Beta'))).toEqual([]);

      // ── A non-member opens a page's address: the same 404 screen as anything not readable (D-010) ──
      const alphaId = idOf(pages, 'Alpha');
      watch.allowApiError('GET', new RegExp(`^/api/v1/workspaces/${workspace.id}(/wiki/pages)?$`), 404);
      watch.allowApiError('GET', new RegExp(`^/api/v1/wiki/pages/${alphaId}$`), 404);
      const outsiderPage = await openPage();
      await register(outsiderPage.request, outsider, options);
      await outsiderPage.goto(`/workspaces/${workspace.id}/wiki/pages/${alphaId}`);
      await expect(
        outsiderPage.getByRole('heading', { level: 1, name: t('common:inaccessible.title'), exact: true }),
      ).toBeVisible();
      await expect(outsiderPage.getByText('Alpha', { exact: true })).toHaveCount(0);

      // ── Trash a page with a child, then restore it from the trash screen ──
      await pickAction(page, t, 'Delta', t('wiki:actions.trash'));
      const confirm = page.getByRole('dialog', { name: t('wiki:trashConfirm.title'), exact: true });
      await expect(confirm).toContainText(t('wiki:trashConfirm.bodyWithChildren', { title: 'Delta', count: 1 }));
      await confirm.getByRole('button', { name: t('wiki:trashConfirm.confirm'), exact: true }).click();
      await expect(page.getByText(t('wiki:trashConfirm.done', { title: 'Delta' }), { exact: true })).toBeVisible();
      await expect(itemOf(page, t, 'Delta')).toHaveCount(0);
      await expect(itemOf(page, t, 'Gamma')).toHaveCount(0);
      expect((await wikiTrash(request, workspace.id)).map((entry) => entry.title)).toEqual(['Delta']);

      await page.getByRole('link', { name: t('wiki:tree.trash'), exact: true }).click();
      await expect(page.getByRole('heading', { level: 1, name: t('wiki:trash.title'), exact: true })).toBeVisible();
      const trashTable = page.getByRole('table', { name: t('wiki:trash.listLabel'), exact: true });
      await expect(trashTable.getByRole('row').filter({ hasText: 'Delta' })).toBeVisible();
      await checkScreen(page, 'wiki trash');
      await page.getByRole('button', { name: t('wiki:trash.restoreFor', { title: 'Delta' }), exact: true }).click();
      await expect(page.getByText(t('wiki:trash.restored', { title: 'Delta' }), { exact: true })).toBeVisible();
      await expect(page.getByText(t('wiki:trash.empty'), { exact: true })).toBeVisible();
      await expect(itemOf(page, t, 'Delta')).toBeVisible();
      expect(await wikiTrash(request, workspace.id)).toEqual([]);
      pages = await wikiPages(request, workspace.id);
      expect(childTitles(pages, idOf(pages, 'Alpha'))).toEqual(['Beta', 'Delta']);
      expect(childTitles(pages, idOf(pages, 'Delta'))).toEqual(['Gamma']);
    },
  );

  test(
    'E2E-15 a member edits with Markdown input rules, strikes with Mod+Shift+S and saves with Mod+S, pastes an Excel range, uploads with the button and drops an image',
    { tag: ['@E2E-15', '@AC-375', '@AC-370', '@AC-372', '@AC-373'] },
    async ({ page, newApi, t, lang }, testInfo) => {
      test.slow(); // typing, a paste, two uploads and a save on the dev server
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const options = { locale: lang, timeZone } as const;
      const owner = newAccount('15', testInfo, lang === 'ko' ? '소유자' : 'Owner');
      const member = newAccount('15', testInfo, lang === 'ko' ? '구성원' : 'Member');
      const ownerApi = await newApi();
      await register(ownerApi, owner, options);
      await register(page.request, member, options);
      const workspace = await createTeamWorkspace(ownerApi, `Wiki ${owner.suffix}`);
      await addWorkspaceMember(ownerApi, workspace.id, member.email, 'MEMBER');
      const wikiPage = await createWikiPage(ownerApi, workspace.id, { title: 'Release notes' });

      // Playwright's `Desktop Chrome` sends a Windows user agent but keeps the host's `navigator.platform` ("MacIntel" on
      // a Mac): TipTap's Mod (prosemirror-keymap reads `navigator.platform`) would be ⌘ there while the editor's own
      // shortcuts and labels (user agent data first) say Ctrl. Real browsers agree with themselves, so the emulated
      // device is made whole — Windows — and the keys pressed are the ones the editor shows.
      await page.addInitScript(() => {
        const nav = (globalThis as unknown as { navigator: object }).navigator;
        Object.defineProperty(Object.getPrototypeOf(nav), 'platform', { get: () => 'Win32', configurable: true });
      });
      await page.goto(`/workspaces/${workspace.id}/wiki/pages/${wikiPage.id}`);
      await expect(page.getByRole('heading', { level: 1, name: 'Release notes', exact: true })).toBeVisible();
      await expect(itemOf(page, t, 'Release notes')).toHaveAttribute('aria-current', 'page');
      const mod = await shortcutModifier(page);
      expect(mod).toBe('Control');
      await checkScreen(page, 'wiki page view');

      await page.getByRole('button', { name: t('wiki:page.edit'), exact: true }).click();
      const editor = page.getByRole('textbox', { name: t('wiki:editor.label'), exact: true });
      await expect(editor).toBeVisible();
      await caretToEnd(editor);

      // ── Markdown input rules ──
      // An opening paragraph first, so the heading has a block before it and its D-146 gap applies (checked below).
      await page.keyboard.type('Release summary');
      await page.keyboard.press('Enter');
      await page.keyboard.type('## Highlights');
      await page.keyboard.press('Enter');
      await page.keyboard.type('- first item');
      await page.keyboard.press('Enter');
      await page.keyboard.press('Enter');
      await page.keyboard.type('Now **bold** text');
      await expect(editor.getByRole('heading', { level: 2, name: 'Highlights', exact: true })).toBeVisible();
      await expect(editor.locator('ul > li', { hasText: 'first item' })).toBeVisible();
      await expect(editor.locator('strong', { hasText: 'bold' })).toHaveText('bold');
      // A typed www. address autolinks with the default protocol: the href stored is a full https URL, which the
      // server's link rule accepts on save below (W14 security re-check of the scheme-less rule — W11 review I4).
      await page.keyboard.press('Enter');
      await page.keyboard.type('Site www.example.com/docs ');
      await expect(editor.getByRole('link', { name: 'www.example.com/docs', exact: true })).toHaveAttribute(
        'href',
        'https://www.example.com/docs',
      );

      // ── Mod+Shift+S strikes (and does not save); Mod+S saves ──
      const saves: string[] = [];
      page.on('request', (sent) => {
        if (sent.method() === 'PUT' && sent.url().endsWith(`/api/v1/wiki/pages/${wikiPage.id}/content`)) {
          saves.push(sent.url());
        }
      });
      await page.keyboard.press('Enter');
      await page.keyboard.type('old words');
      for (let i = 0; i < 'old words'.length; i += 1) {
        await page.keyboard.press('Shift+ArrowLeft');
      }
      await page.keyboard.press(`${mod}+Shift+S`);
      await expect(editor.locator('s', { hasText: 'old words' })).toHaveText('old words');
      await expect(page.getByText(t('wiki:editor.saved'), { exact: true })).toHaveCount(0);
      expect(saves).toEqual([]);

      // ── The toolbar's upload button: a PDF becomes a download link at the caret ──
      await page.keyboard.press('ArrowRight');
      await page.keyboard.press('Enter');
      const pdf = pdfFile(`notes-${owner.suffix}.pdf`);
      const chooser = page.waitForEvent('filechooser');
      await page
        .getByRole('toolbar', { name: t('wiki:editor.toolbar.label'), exact: true })
        .getByRole('button', { name: t('wiki:editor.toolbar.upload'), exact: true })
        .click();
      await (await chooser).setFiles(pdf);
      const pdfLink = editor.getByRole('link', { name: pdf.name, exact: true });
      await expect(pdfLink).toBeVisible();
      const href = await pdfLink.getAttribute('href');
      expect(href).toMatch(/^\/api\/v1\/wiki\/files\/[0-9a-f-]{36}\/download$/);
      const download = await page.request.get(href ?? '');
      expect(download.status()).toBe(200);
      expect(download.headers()['content-disposition']).toMatch(/^attachment;/);
      expect(Buffer.compare(await download.body(), pdf.buffer)).toBe(0);

      // ── A PNG dropped at the end of the "bold" paragraph becomes an inline image there ──
      const png = pngFile(`chart-${owner.suffix}.png`);
      await dropFileOn(editor, editor.locator('p', { hasText: 'Now bold text' }), png);
      // The image node is a block (ADR-013 §3.5): it goes right after the paragraph it was dropped at the end of.
      const image = editor.getByRole('img', { name: png.name, exact: true });
      await expect(image).toHaveAttribute('src', /^\/api\/v1\/wiki\/files\/[0-9a-f-]{36}\/preview$/);
      expect(
        await image.evaluate((img) => {
          const before = (img as unknown as { closest(s: string): { previousElementSibling: { textContent: string } | null } | null })
            .closest('.ProseMirror > *')?.previousElementSibling;
          return before?.textContent ?? null;
        }),
      ).toBe('Now bold text');
      await expect.poll(() => image.evaluate((img) => (img as unknown as { naturalWidth: number }).naturalWidth)).toBe(48);

      // ── An Excel-format paste (every cell a <td>, as Excel writes it) becomes one table with its merged cells and its
      // first row as the header row (D-136) ──
      await caretToEnd(editor);
      await page.keyboard.press('Enter');
      const excel = excelClipboardAsExcelWritesIt();
      expect(excel.html).not.toMatch(/<th\b/i);
      await pasteInto(editor, excel);
      const table = editor.locator('table');
      await expect(table).toHaveCount(1);
      await expect(table.locator('tr').first().locator('th')).toHaveCount(2);
      await expect(table.locator('tr').first().locator('td')).toHaveCount(0);
      await expect(table.locator('th[colspan="2"]')).toHaveText('분기·월');
      await expect(table.locator('td[rowspan="2"]')).toHaveText('상반기');
      await expect(table.locator('td[colspan="2"]')).toHaveText('4,600');
      await checkScreen(page, 'wiki editor');

      await page.keyboard.press(`${mod}+S`);
      await expect(page.getByText(t('wiki:editor.saved'), { exact: true })).toBeVisible();
      expect(saves).toHaveLength(1);

      // ── The stored (canonical) document has all of it ──
      const stored = await getWikiPage(page.request, wikiPage.id);
      expect(stored.version).toBe(wikiPage.version + 1);
      expect(stored.updatedBy.displayName).toBe(member.displayName);
      const nodes = nodesOf(stored.doc);
      expect(nodes.filter((n) => n.type === 'heading').map((n) => [n.attrs?.['level'], n.content?.[0]?.text])).toEqual([
        [2, 'Highlights'],
      ]);
      expect(nodes.some((n) => n.type === 'bulletList')).toBe(true);
      expect(markedText(nodes, 'bold')).toEqual(['bold']);
      expect(markedText(nodes, 'strike')).toEqual(['old words']);
      const links = nodes.flatMap((n) => n.marks?.filter((m) => m.type === 'link') ?? []);
      expect(links.map((m) => m.attrs?.['href'])).toEqual(['https://www.example.com/docs', href]);
      const files = await wikiPageFiles(page.request, wikiPage.id);
      const storedPng = files.find((file) => file.fileName === png.name);
      expect(files.map((file) => file.fileName).sort()).toEqual([png.name, pdf.name].sort());
      expect(nodes.filter((n) => n.type === 'image').map((n) => n.attrs?.['src'])).toEqual([
        `/api/v1/wiki/files/${storedPng?.id ?? '?'}/preview`,
      ]);
      const cells = nodes.filter((n) => n.type === 'tableCell' || n.type === 'tableHeader');
      expect(cells.filter((n) => n.attrs?.['colspan'] === 2)).toHaveLength(2);
      expect(cells.filter((n) => n.attrs?.['rowspan'] === 2)).toHaveLength(1);
      // The stored table's first row is header cells, every other row plain cells (D-136).
      const storedRows = nodes.find((n) => n.type === 'table')?.content ?? [];
      expect(storedRows.map((row) => row.content?.map((cell) => cell.type))).toEqual([
        ['tableHeader', 'tableHeader'],
        ['tableCell', 'tableCell', 'tableCell'],
        ['tableCell', 'tableCell'],
        ['tableCell', 'tableCell'],
      ]);

      // ── Read back on the page view ──
      await page.getByRole('button', { name: t('wiki:editor.close'), exact: true }).click();
      const shown = page.getByRole('document', { name: t('wiki:page.contentLabel', { title: 'Release notes' }), exact: true });
      await expect(shown.locator('td[rowspan="2"]')).toHaveText('상반기');
      await expect(shown.getByRole('link', { name: pdf.name, exact: true })).toHaveAttribute('href', href ?? '');

      // ── D-146: the browser's 1em paragraph margins are reset, 0.25em between paragraphs, line-height 1.5 ──
      const firstParagraph = shown.locator(':scope > p', { hasText: 'Site www.example.com/docs' });
      const secondParagraph = firstParagraph.locator('xpath=following-sibling::*[1]');
      await expect(secondParagraph).toHaveText('old words');
      expect(await secondParagraph.evaluate((element) => (element as unknown as { tagName: string }).tagName)).toBe('P');
      expect(await computedStyle(firstParagraph, 'margin-bottom')).toBe('0px');
      const fontSize = Number.parseFloat(await computedStyle(secondParagraph, 'font-size'));
      expect(Number.parseFloat(await computedStyle(secondParagraph, 'margin-top'))).toBeCloseTo(0.25 * fontSize, 0);
      expect(Number.parseFloat(await computedStyle(secondParagraph, 'line-height'))).toBeCloseTo(1.5 * fontSize, 0);

      // ── D-146: 0.75em before the table and the image (drawn as div.tableWrapper and div.tf-wiki-image by their node
      // views), at least 20 px before a heading — each a child of the document with a block before it ──
      const tableBlock = shown.locator(':scope > div.tableWrapper');
      const imageBlock = shown.locator(':scope > div.tf-wiki-image');
      const highlights = shown.locator(':scope > h2', { hasText: 'Highlights' });
      for (const block of [tableBlock, imageBlock, highlights]) {
        await expect(block).toHaveCount(1);
        const hasBlockBefore = await block.evaluate(
          (element) => (element as unknown as { previousElementSibling: unknown }).previousElementSibling !== null,
        );
        expect(hasBlockBefore).toBe(true);
      }
      await expect(imageBlock.getByRole('img', { name: png.name, exact: true })).toBeVisible();
      for (const block of [tableBlock, imageBlock]) {
        const blockFontSize = Number.parseFloat(await computedStyle(block, 'font-size'));
        expect(Number.parseFloat(await computedStyle(block, 'margin-top'))).toBeCloseTo(0.75 * blockFontSize, 0);
      }
      expect(Number.parseFloat(await computedStyle(highlights, 'margin-top'))).toBeGreaterThanOrEqual(20);

      // ── D-146: on a wide window the wiki fills main's content box (no 1200 px cap; 1280 × 720 never reached it) ──
      const viewport = page.viewportSize();
      await page.setViewportSize({ width: 1920, height: 1080 });
      const layout = page.locator('.tf-wiki-layout');
      const main = page.getByRole('main');
      await expect.poll(async () => (await layout.boundingBox())?.width ?? 0).toBeGreaterThan(1200);
      const mainContentWidth =
        (await main.evaluate((element) => (element as unknown as { clientWidth: number }).clientWidth)) -
        Number.parseFloat(await computedStyle(main, 'padding-left')) -
        Number.parseFloat(await computedStyle(main, 'padding-right'));
      expect(Math.abs(((await layout.boundingBox())?.width ?? 0) - mainContentWidth)).toBeLessThanOrEqual(1);
      if (viewport) {
        await page.setViewportSize(viewport);
      }
    },
  );

  test(
    'E2E-15 the tree by mouse and its layout: the chevron folds without opening, "+" adds a child, expand and collapse all, the filter, panel and Files fold (remembered), dotted guides, 14 px rows, hover actions, a sticky panel and drop indicators',
    {
      tag: [
        '@E2E-15',
        '@AC-368',
        '@AC-369',
        '@AC-375',
        '@AC-394',
        '@AC-396',
        '@AC-398',
        '@AC-399',
        '@AC-400',
        '@AC-401',
        '@AC-402',
        '@AC-403',
        '@AC-404',
        '@AC-405',
        '@AC-406',
        '@AC-407',
        '@AC-408',
      ],
    },
    async ({ page, t, lang }, testInfo) => {
      // The ACs of 2026-12-13 (D-138): AC-394, AC-396, AC-398 … AC-408 (acceptance-criteria.md, FR-366/FR-362 amendments).
      test.slow(); // 45 pages and a file through the API, then many geometry checks and five axe runs
      await page.setViewportSize({ width: 1280, height: 800 });
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const owner = newAccount('15', testInfo, lang === 'ko' ? '소유자' : 'Owner');
      await register(page.request, owner, { locale: lang, timeZone });
      const workspace = await createTeamWorkspace(page.request, `Wiki UI ${owner.suffix}`);
      const request = page.request;
      // Parent › Child › Grandchild and Parent › Sibling, a Leaf with a file, and 40 more top-level pages.
      const parent = await createWikiPage(request, workspace.id, { title: 'Parent' });
      const child = await createWikiPage(request, workspace.id, { title: 'Child', parentId: parent.id });
      await createWikiPage(request, workspace.id, { title: 'Grandchild', parentId: child.id });
      const sibling = await createWikiPage(request, workspace.id, { title: 'Sibling', parentId: parent.id });
      const leaf = await createWikiPage(request, workspace.id, { title: 'Leaf' });
      for (let index = 1; index <= 40; index += 1) {
        await createWikiPage(request, workspace.id, { title: `Filler ${String(index).padStart(2, '0')}` });
      }
      const notes = pdfFile('notes.pdf');
      await uploadWikiFile(request, leaf.id, notes);
      const moves: string[] = [];
      page.on('request', (r) => {
        if (r.method() === 'POST' && /\/api\/v1\/wiki\/pages\/[^/]+\/move$/.test(r.url())) {
          moves.push(r.url());
        }
      });

      await page.goto(`/workspaces/${workspace.id}/wiki`);
      await expect(page.getByRole('heading', { level: 1, name: t('wiki:title'), exact: true })).toBeVisible();
      const tree = treeOf(page, t);
      const nav = page.getByRole('navigation', { name: t('wiki:tree.navLabel'), exact: true });
      const parentItem = itemOf(page, t, 'Parent');
      await expect(parentItem).toHaveAttribute('aria-expanded', 'false');

      // ── The chevron folds and unfolds with a real mouse; the page stays, nothing moves (AC-394) ──
      const home = page.url();
      const chevron = rowOf(page, parent.id).locator('.tf-wiki-tree-toggle');
      await chevron.click();
      await expect(parentItem).toHaveAttribute('aria-expanded', 'true');
      await expect(itemOf(page, t, 'Child')).toBeVisible();
      expect(page.url()).toBe(home);
      await chevron.click();
      await expect(parentItem).toHaveAttribute('aria-expanded', 'false');
      await expect(itemOf(page, t, 'Child')).toHaveCount(0);
      expect(page.url()).toBe(home);
      const chevronMiddle = await middleOf(chevron);
      await page.mouse.click(chevronMiddle.x, chevronMiddle.y);
      await expect(parentItem).toHaveAttribute('aria-expanded', 'true');
      await expect(itemOf(page, t, 'Sibling')).toBeVisible();
      expect(page.url()).toBe(home);

      // ── Dotted guides on nested rows only, decorative (AC-403) ──
      const childNode = itemOf(page, t, 'Child').locator('xpath=..');
      const parentNode = parentItem.locator('xpath=..');
      expect(await computedStyle(childNode, 'border-inline-start-style', '::before')).toBe('dotted');
      expect(await computedStyle(childNode, 'pointer-events', '::before')).toBe('none');
      expect(await computedStyle(childNode, 'border-block-start-style', '::after')).toBe('dotted');
      expect(await computedStyle(parentNode, 'content', '::before')).toBe('none');
      expect(await computedStyle(parentNode, 'content', '::after')).toBe('none');

      // ── 14 px rows at least 28 px high; every new pointer target at least 24 × 24 (AC-405) ──
      const parentRow = rowOf(page, parent.id);
      expect(await computedStyle(parentRow, 'font-size')).toBe('14px');
      expect(Number.parseFloat(await computedStyle(parentRow, 'min-height'))).toBeGreaterThanOrEqual(28);
      const parentPlus = page.getByRole('button', { name: t('wiki:actions.addChildFor', { title: 'Parent' }), exact: true });
      const parentMenu = page.getByRole('button', { name: t('wiki:actions.menuFor', { title: 'Parent' }), exact: true });
      const filterToggle = page.getByRole('button', { name: t('wiki:tree.filterToggle'), exact: true });
      const expandAll = page.getByRole('button', { name: t('wiki:tree.expandAll'), exact: true });
      const collapseAll = page.getByRole('button', { name: t('wiki:tree.collapseAll'), exact: true });
      const panelToggle = page.getByRole('button', { name: t('wiki:tree.panelToggle'), exact: true });
      for (const target of [chevron, parentPlus, parentMenu, filterToggle, expandAll, collapseAll, panelToggle]) {
        await expectTargetSize(target);
      }
      // The panel's toggle takes no row of its own: it starts the tree's header row, right before "New page" (D-138).
      const newPageBox = await page.getByRole('button', { name: t('wiki:tree.newPage'), exact: true }).boundingBox();
      const toggleBox = await panelToggle.boundingBox();
      if (!newPageBox || !toggleBox) {
        throw new Error('the tree header is not on screen');
      }
      expect(Math.abs(toggleBox.y + toggleBox.height / 2 - (newPageBox.y + newPageBox.height / 2))).toBeLessThanOrEqual(2);
      expect(toggleBox.x + toggleBox.width).toBeLessThanOrEqual(newPageBox.x);

      // ── Drop indicators stay visible over the guides (AC-404): inside, then before a nested row; Esc drops nothing ──
      const childRow = rowOf(page, child.id);
      await dragWithMouse(page, await middleOf(rowOf(page, sibling.id)), await middleOf(childRow), {
        whileDragging: async () => {
          await expect(childRow).toHaveAttribute('data-drop', 'inside');
          expect(await computedStyle(childRow, 'outline-style')).not.toBe('none');
          const box = await childRow.boundingBox();
          if (!box) {
            throw new Error('the Child row is not on screen');
          }
          await page.mouse.move(box.x + box.width / 2, box.y + 2, { steps: 3 });
          await expect(childRow).toHaveAttribute('data-drop', 'before');
          expect(await computedStyle(childRow, 'box-shadow')).not.toBe('none');
          await page.keyboard.press('Escape');
          await expect(childRow).not.toHaveAttribute('data-drop');
        },
      });
      await settled(page);
      expect(moves).toEqual([]);
      expect(childTitles(await wikiPages(request, workspace.id), parent.id)).toEqual(['Child', 'Sibling']);

      // ── A click on the title opens the page (AC-394) ──
      await parentRow.getByText('Parent', { exact: true }).click();
      await expect(page).toHaveURL(new RegExp(`/wiki/pages/${parent.id}$`));
      await expect(page.getByRole('heading', { level: 1, name: 'Parent', exact: true })).toBeVisible();
      const parentUrl = page.url();

      // ── "+" and "…" show on hover and on the open page only (AC-406) ──
      const leafPlus = page.getByRole('button', { name: t('wiki:actions.addChildFor', { title: 'Leaf' }), exact: true });
      const leafMenu = page.getByRole('button', { name: t('wiki:actions.menuFor', { title: 'Leaf' }), exact: true });
      await page.mouse.move(1270, 790);
      await expect.poll(() => computedStyle(leafPlus, 'opacity')).toBe('0');
      await expect.poll(() => computedStyle(leafMenu, 'opacity')).toBe('0');
      await expect.poll(() => computedStyle(parentPlus, 'opacity')).toBe('1');
      await expect.poll(() => computedStyle(parentMenu, 'opacity')).toBe('1');
      await rowOf(page, leaf.id).hover();
      await expect.poll(() => computedStyle(leafPlus, 'opacity')).toBe('1');
      await expect.poll(() => computedStyle(leafMenu, 'opacity')).toBe('1');
      await checkScreen(page, 'wiki tree — dotted guides and a hovered row');

      // ── "+" types a child page into the row's group; the open page stays (AC-396) ──
      await leafPlus.click();
      const newTitle = page.getByRole('textbox', { name: t('wiki:form.newTitle'), exact: true });
      await expect(newTitle).toBeFocused();
      await expect(tree.getByRole('treeitem', { name: t('wiki:form.newTitle'), exact: true })).toHaveAttribute('aria-level', '2');
      await expect(itemOf(page, t, 'Leaf')).toHaveAttribute('aria-expanded', 'true');
      expect(page.url()).toBe(parentUrl);
      await checkScreen(page, 'wiki tree — the "+" draft open');
      await typeNewTitle(page, t, 'Leaf child');
      await expect(itemOf(page, t, 'Leaf child')).toHaveAttribute('aria-level', '2');
      expect(childTitles(await wikiPages(request, workspace.id), leaf.id)).toEqual(['Leaf child']);
      expect(page.url()).toBe(parentUrl);

      // ── Expand all, collapse all; the pressed button keeps the focus (AC-398) ──
      await expandAll.click();
      await expect(expandAll).toBeFocused();
      for (const title of ['Parent', 'Child', 'Leaf']) {
        await expect(itemOf(page, t, title)).toHaveAttribute('aria-expanded', 'true');
      }
      await expect(itemOf(page, t, 'Grandchild')).toBeVisible();
      await collapseAll.click();
      await expect(collapseAll).toBeFocused();
      await expect(tree.locator('[role="treeitem"]:not([aria-level="1"])')).toHaveCount(0);
      await expect(tree.locator('[role="treeitem"][aria-level="1"]')).toHaveCount(42);

      // ── The keys are the tree's description only, visually hidden (AC-399) ──
      await expect(tree).toHaveAccessibleDescription(t('wiki:tree.hint'));
      const hint = page.locator(`[id="${(await tree.getAttribute('aria-describedby')) ?? ''}"]`);
      await expect(hint).toHaveText(t('wiki:tree.hint'));
      const hintBox = await hint.boundingBox();
      expect(hintBox === null || (hintBox.width <= 1 && hintBox.height <= 1)).toBe(true);

      // ── Under a title filter, then the filter folded away (AC-398, AC-400) ──
      const search = page.getByRole('searchbox', { name: t('wiki:tree.filterLabel'), exact: true });
      await expect(filterToggle).toHaveAttribute('aria-expanded', 'true');
      await search.fill('Grand');
      await expect(itemOf(page, t, 'Grandchild')).toBeVisible();
      await collapseAll.click();
      await expect(tree.getByRole('treeitem')).toHaveCount(1);
      await expandAll.click();
      await expect(itemOf(page, t, 'Child')).toHaveAttribute('aria-expanded', 'true');
      await expect(itemOf(page, t, 'Grandchild')).toBeVisible();
      await filterToggle.click();
      await expect(filterToggle).toHaveAttribute('aria-expanded', 'false');
      await expect(filterToggle).toBeFocused();
      await expect(search).toHaveCount(0);
      await expect(itemOf(page, t, 'Leaf')).toBeVisible();
      await checkScreen(page, 'wiki tree — the filter folded');
      await filterToggle.click();
      await expect(search).toBeFocused();
      await expect(search).toHaveValue('');

      // ── A sticky panel whose tree scrolls on its own (AC-407) ──
      await collapseAll.click();
      expect(await computedStyle(nav, 'position')).toBe('sticky');
      const navBox = await nav.boundingBox();
      expect(navBox?.height ?? Infinity).toBeLessThanOrEqual(800 - 56);
      const scroller = nav.locator('.tf-wiki-tree-scroll');
      expect(await computedStyle(scroller, 'overflow-y')).toBe('auto');
      const sizes = await scroller.evaluate((element) => {
        const box = element as unknown as { scrollHeight: number; clientHeight: number };
        return { scrollHeight: box.scrollHeight, clientHeight: box.clientHeight };
      });
      expect(sizes.scrollHeight).toBeGreaterThan(sizes.clientHeight);
      const windowScroll = () => page.evaluate(() => (globalThis as unknown as { scrollY: number }).scrollY);
      const scrollBefore = await windowScroll();
      const scrollerMiddle = await middleOf(scroller);
      await page.mouse.move(scrollerMiddle.x, scrollerMiddle.y);
      await page.mouse.wheel(0, 300);
      await expect
        .poll(() => scroller.evaluate((element) => (element as unknown as { scrollTop: number }).scrollTop))
        .toBeGreaterThan(0);
      expect(await windowScroll()).toBe(scrollBefore);

      // ── The panel folds into a rail, remembered across a reload (AC-401) ──
      await chevron.click();
      await expect(parentItem).toHaveAttribute('aria-expanded', 'true');
      await search.fill('Sib');
      await expect(itemOf(page, t, 'Sibling')).toBeVisible();
      const screenColumn = page.locator('.tf-wiki-screen');
      const columnBefore = (await screenColumn.boundingBox())?.width ?? 0;
      await expect(panelToggle).toHaveAttribute('aria-expanded', 'true');
      await panelToggle.click();
      await expect(panelToggle).toHaveAttribute('aria-expanded', 'false');
      await expect(panelToggle).toBeFocused();
      await expect(tree).toBeHidden();
      await expect(nav.getByRole('link', { name: t('wiki:tree.trash'), exact: true })).toBeHidden();
      expect((await nav.boundingBox())?.width ?? Infinity).toBeLessThanOrEqual(48);
      expect((await screenColumn.boundingBox())?.width ?? 0).toBeGreaterThan(columnBefore);
      await checkScreen(page, 'wiki — the tree panel folded');
      await panelToggle.click();
      await expect(tree).toBeVisible();
      await expect(search).toHaveValue('Sib');
      await expect(parentItem).toHaveAttribute('aria-expanded', 'true');
      await search.fill('');
      await expect(parentItem).toHaveAttribute('aria-expanded', 'true');
      await panelToggle.click();
      await expect(panelToggle).toHaveAttribute('aria-expanded', 'false');
      await page.reload();
      await expect(page.getByRole('heading', { level: 1, name: 'Parent', exact: true })).toBeVisible();
      await expect(panelToggle).toHaveAttribute('aria-expanded', 'false');
      await expect(tree).toBeHidden();
      // Below md the folded panel is one bar with its toggle.
      await page.setViewportSize({ width: 800, height: 800 });
      await expect(panelToggle).toBeVisible();
      const bar = await nav.boundingBox();
      expect(bar?.width ?? 0).toBeGreaterThan(48);
      expect(bar?.height ?? Infinity).toBeLessThanOrEqual(60);
      await page.setViewportSize({ width: 1280, height: 800 });
      await panelToggle.click();
      await expect(tree).toBeVisible();

      // ── The Files area folds, with its count; remembered for other pages and the editor (AC-402) ──
      await rowOf(page, leaf.id).getByText('Leaf', { exact: true }).click();
      await expect(page.getByRole('heading', { level: 1, name: 'Leaf', exact: true })).toBeVisible();
      const files = page.getByRole('region', { name: t('wiki:files.title'), exact: true });
      const fileCount = files.getByText(t('wiki:files.count', { count: 1 }), { exact: true });
      const filesToggle = files.getByRole('button', { name: t('wiki:files.toggle'), exact: true });
      const fileList = files.getByRole('list', { name: t('wiki:files.listLabel'), exact: true });
      await expect(fileList.getByRole('link', { name: notes.name, exact: true })).toBeVisible();
      await expect(fileCount).toBeVisible();
      await expect(filesToggle).toHaveAttribute('aria-expanded', 'true');
      await expectTargetSize(filesToggle);
      await filesToggle.click();
      await expect(filesToggle).toHaveAttribute('aria-expanded', 'false');
      await expect(fileList).toHaveCount(0);
      await expect(fileCount).toBeVisible();
      await checkScreen(page, 'wiki page — Files folded');
      await rowOf(page, parent.id).getByText('Parent', { exact: true }).click();
      await expect(page.getByRole('heading', { level: 1, name: 'Parent', exact: true })).toBeVisible();
      await expect(filesToggle).toHaveAttribute('aria-expanded', 'false');
      await page.getByRole('button', { name: t('wiki:page.edit'), exact: true }).click();
      await expect(page.getByRole('textbox', { name: t('wiki:editor.label'), exact: true })).toBeVisible();
      await expect(filesToggle).toHaveAttribute('aria-expanded', 'false');
      await expect(files.getByRole('list')).toHaveCount(0);
      expect(moves).toEqual([]);
    },
  );

  test(
    'E2E-15 the focused "skip to page content" link is drawn on top in every panel state: open and folded, wide and narrow',
    // Also in the opt-in Firefox / WebKit smoke (`@cross-browser-smoke` — playwright.config.ts): the panel is raised
    // through `:has()` (NFR-141, F-UX01-4).
    { tag: ['@E2E-15', '@AC-401', '@cross-browser-smoke'] },
    async ({ page, t, lang }, testInfo) => {
      // UX-01 review R1: the sticky panel and the toggle overlaid on the tree header must not hide the focused link
      // under the app header (W8 review N6 — WCAG 2.4.7, 2.4.11).
      await page.setViewportSize({ width: 1280, height: 800 });
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const owner = newAccount('15', testInfo, lang === 'ko' ? '소유자' : 'Owner');
      await register(page.request, owner, { locale: lang, timeZone });
      const workspace = await createTeamWorkspace(page.request, `Wiki skip ${owner.suffix}`);
      const parent = await createWikiPage(page.request, workspace.id, { title: 'Parent' });
      await createWikiPage(page.request, workspace.id, { title: 'Child', parentId: parent.id });

      await page.goto(`/workspaces/${workspace.id}/wiki`);
      const title = page.getByRole('heading', { level: 1, name: t('wiki:title'), exact: true });
      await expect(title).toBeVisible();
      const tree = treeOf(page, t);
      const panelToggle = page.getByRole('button', { name: t('wiki:tree.panelToggle'), exact: true });
      await expect(tree).toBeVisible();

      await expectSkipLinkOnTop(page, t, '1280 × 800, panel open');
      // Still the link it was: Enter takes the focus to the screen's title.
      await page.keyboard.press('Enter');
      await expect(title).toBeFocused();

      await panelToggle.click();
      await expect(panelToggle).toHaveAttribute('aria-expanded', 'false');
      await expectSkipLinkOnTop(page, t, '1280 × 800, folded rail');

      await page.setViewportSize({ width: 800, height: 800 });
      await expectSkipLinkOnTop(page, t, '800 × 800, folded bar');

      await panelToggle.click();
      await expect(tree).toBeVisible();
      await expectSkipLinkOnTop(page, t, '800 × 800, panel open');
    },
  );

  test(
    'E2E-15 below 80em the open navigation drawer stays above the wiki panel while its skip link has the focus',
    { tag: ['@E2E-15', '@AC-401'] },
    async ({ page, t, lang }, testInfo) => {
      // F-UX01-2 (FU-02, D-138): the focused skip link raises the wiki panel to the app z-index (100 — above the header,
      // which has the same z-index, by DOM order) and no higher: the opened navigation drawer (the AppShell navbar, app
      // z-index + 1) stays above it. At + 1 the panel tied with the drawer and, later in the DOM, was drawn over it while
      // the link had the focus — the content is not inert while the drawer is open, so Tab from the drawer reaches it.
      await page.setViewportSize({ width: 800, height: 800 });
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const owner = newAccount('15', testInfo, lang === 'ko' ? '소유자' : 'Owner');
      await register(page.request, owner, { locale: lang, timeZone });
      const workspace = await createTeamWorkspace(page.request, `Wiki drawer ${owner.suffix}`);
      const parent = await createWikiPage(page.request, workspace.id, { title: 'Parent' });
      await createWikiPage(page.request, workspace.id, { title: 'Child', parentId: parent.id });

      await page.goto(`/workspaces/${workspace.id}/wiki`);
      await expect(page.getByRole('heading', { level: 1, name: t('wiki:title'), exact: true })).toBeVisible();
      await expect(treeOf(page, t)).toBeVisible();

      const banner = page.getByRole('banner');
      await banner.getByRole('button', { name: t('nav:open'), exact: true }).click();
      await expect(banner.getByRole('button', { name: t('nav:close'), exact: true })).toHaveAttribute('aria-expanded', 'true');
      const drawer = page.getByRole('navigation', { name: t('nav:label'), exact: true });
      await expect(drawer).toBeVisible();

      const panel = page.getByRole('navigation', { name: t('wiki:tree.navLabel'), exact: true });
      const link = panel.getByRole('link', { name: t('wiki:tree.skipToPage'), exact: true });
      await link.focus();
      await expect(link).toBeFocused();
      await expect(drawer, 'the focus in the content does not fold the drawer').toBeVisible();
      // Measured once the drawer has finished sliding in, not in its first frames (see untilAtRest).
      await untilAtRest(drawer, 'the opened drawer');

      const covered = await overlapMiddle(drawer, panel);
      expect(covered, 'at 800 × 800 the open drawer lies over the wiki panel').not.toBeNull();
      expect(await topAtPoint(drawer, covered!), 'what is drawn where the drawer lies over the wiki panel').toBe('inside');
      // The link itself is fixed at the top of the window, over the header and clear of the drawer: still on top.
      expect(await topAt(link), "what is drawn at the focused skip link's middle").toBe('itself');
    },
  );

  test.describe('on a phone and a touch screen', () => {
    test.use({ viewport: { width: 360, height: 740 }, hasTouch: true });

    test(
      'E2E-15 on a phone and a touch screen the panel toggle leaves "New page" free, the guides meet the middle of 44 px rows and the focused skip link is on top',
      { tag: ['@E2E-15', '@AC-401', '@AC-403', '@AC-405'] },
      async ({ page, t, lang }, testInfo) => {
        // UX-01 review R2, R5 and R1: 44 px touch targets below 768 px and wherever the pointer is coarse (global.css).
        const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
        const owner = newAccount('15', testInfo, lang === 'ko' ? '소유자' : 'Owner');
        await register(page.request, owner, { locale: lang, timeZone });
        const workspace = await createTeamWorkspace(page.request, `Wiki touch ${owner.suffix}`);
        const parent = await createWikiPage(page.request, workspace.id, { title: 'Parent' });
        await createWikiPage(page.request, workspace.id, { title: 'Child', parentId: parent.id });
        const last = await createWikiPage(page.request, workspace.id, { title: 'Sibling', parentId: parent.id });

        await page.goto(`/workspaces/${workspace.id}/wiki`);
        await expect(page.getByRole('heading', { level: 1, name: t('wiki:title'), exact: true })).toBeVisible();
        const panelToggle = page.getByRole('button', { name: t('wiki:tree.panelToggle'), exact: true });
        await expect(treeOf(page, t)).toBeVisible();
        await expectTargetSize(panelToggle);
        expect((await panelToggle.boundingBox())?.width ?? 0).toBeGreaterThanOrEqual(44);
        await expectToggleBesideNewPage(page, t, '360 × 740 touch');

        await rowOf(page, parent.id).locator('.tf-wiki-tree-toggle').click();
        await expect(itemOf(page, t, 'Parent')).toHaveAttribute('aria-expanded', 'true');
        const lastNode = itemOf(page, t, 'Sibling').locator('xpath=..');
        await expectGuidesAtRowMiddle(lastNode, rowOf(page, last.id), '360 × 740 touch');
        expect((await rowOf(page, last.id).boundingBox())?.height ?? 0).toBeGreaterThanOrEqual(44);

        await expectSkipLinkOnTop(page, t, '360 × 740 touch, panel open');

        // A touch screen in the wide layout (Mantine md up): the coarse pointer keeps the 44 px targets.
        await page.setViewportSize({ width: 1280, height: 800 });
        await expect(panelToggle).toBeVisible();
        expect((await panelToggle.boundingBox())?.width ?? 0).toBeGreaterThanOrEqual(44);
        await expectToggleBesideNewPage(page, t, '1280 × 800 touch');
        await expectGuidesAtRowMiddle(lastNode, rowOf(page, last.id), '1280 × 800 touch');
      },
    );
  });
});
