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
 * axe (serious/critical 0) on the tree, the page view, the editor and the trash. The real Excel / Google Sheets /
 * LibreOffice clipboards stay a person's check (implementation-plan §5H W14).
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
    },
  );
});
