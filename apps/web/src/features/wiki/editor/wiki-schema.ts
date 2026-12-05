import { Extension, type Extensions, type JSONContent, mergeAttributes } from '@tiptap/core';
import { CodeBlock } from '@tiptap/extension-code-block';
import { Image } from '@tiptap/extension-image';
import { Link } from '@tiptap/extension-link';
import { OrderedList } from '@tiptap/extension-list';
import { Table, TableCell, TableHeader, TableKit } from '@tiptap/extension-table';
import type { Node as PmNode } from '@tiptap/pm/model';
import { Plugin, PluginKey } from '@tiptap/pm/state';
import { StarterKit } from '@tiptap/starter-kit';

import { i18n } from '@/i18n/i18n';

import { isAllowedHref, isAllowedImageSrc } from '../url-policy';

import {
  cellSpan,
  codeLanguage,
  imageText,
  LINK_REL,
  LINK_TARGET,
  listStart,
  listType,
  MAX_COLSPAN,
  MAX_ROWSPAN,
} from './normalise';
import { type PasteRefusal, WikiPaste } from './paste/wiki-paste';
import { canAddRow, tableAtSelection, tableGrid } from './table-limits';

/**
 * The one TipTap schema of the wiki (ADR-013 §3.5, §3.10): the read view, the editor and the tests all build their
 * editor from {@link wikiExtensions}, so what is rendered, what is typed and what the allowlist drift check serialises
 * are the same schema. Its nodes, marks and attribute keys equal the §3.5 table — the drift test
 * (`tests/features/wiki/editor/schema-drift.test.ts`) and the server round trip of its fixture
 * (`WikiSchemaFixtureRoundTripTest`) prove it.
 *
 * Where TipTap 3.35.1 differs from the table, the schema is narrowed on the client (no server change):
 * - Link has a fifth attribute `title`, table cells an `align` — both are left out of the schema.
 * - TipTap's default attribute parse reads the HTML attribute of the same name and turns numeric strings into numbers.
 *   Every attribute here has its own parse instead: link `target`/`rel`/`class` are fixed by the extension — never
 *   read from HTML and always rendered with the fixed values; `language` is lower-cased or null; `alt`/`title` are
 *   strings cut at 500 code points; `colwidth`/`width`/`height` are always null (no resizing); spans, `start` and
 *   `type` are clamped into range.
 * - A table never goes inside a table cell, at any depth (a cell's content leaves `table` out, and a filter refuses a
 *   change that would nest one deeper, inside a quote or a list in a cell).
 * - Images are blocks (TipTap's default `inline: false`); the server also accepts inline images, so the allowlist is
 *   not narrowed (W6 review R1). An image renders its `src` only when the §3.7 rule allows it.
 * - Rendering never changes `getJSON()`: the render guards above only decide the DOM, the stored attributes stay.
 * - Paste (W11, `paste/wiki-paste.ts`): pasted HTML is cleaned before this schema reads it, every pasted or dropped
 *   node and mark goes through the §3.5 attribute rules again (`normalise.ts` `nodeAttributes`/`markAttributes` — the
 *   value rules of the parse rules below), a TSV paste becomes a table, a paste into a table goes through
 *   `prosemirror-tables`, and a paste or drop over FR-355's table limits is refused. The paste extension adds no node,
 *   mark or attribute.
 */

/** A cell holds blocks other than a table (§3.5 "`table` 을 뺀 블록"). */
const CELL_CONTENT = '(paragraph | heading | blockquote | bulletList | orderedList | codeBlock | horizontalRule | image)+';

const NULL_ONLY = { default: null, parseHTML: () => null, renderHTML: () => ({}) };

function cellAttributes() {
  return {
    colspan: { default: 1, parseHTML: (element: HTMLElement) => cellSpan(element.getAttribute('colspan'), MAX_COLSPAN) },
    rowspan: { default: 1, parseHTML: (element: HTMLElement) => cellSpan(element.getAttribute('rowspan'), MAX_ROWSPAN) },
    colwidth: NULL_ONLY,
  };
}

/**
 * TipTap's Tab in the last cell adds a row; here only while the table stays inside FR-355's limits (W10 review R6 —
 * the same rule as the toolbar). At the limit Tab is left to the browser, as when no row can be added at all.
 */
const WikiTable = Table.extend({
  addKeyboardShortcuts() {
    return {
      ...this.parent?.(),
      Tab: () => {
        if (this.editor.commands.goToNextCell()) {
          return true;
        }
        const table = tableAtSelection(this.editor);
        if (table === null || !canAddRow(tableGrid(table)) || !this.editor.can().addRowAfter()) {
          return false;
        }
        return this.editor.chain().addRowAfter().goToNextCell().run();
      },
    };
  },
});

const WikiTableCell = TableCell.extend({ content: CELL_CONTENT, addAttributes: cellAttributes });
const WikiTableHeader = TableHeader.extend({ content: CELL_CONTENT, addAttributes: cellAttributes });

/**
 * `target`/`rel`/`class` are fixed both ways: never read from HTML, and always rendered as `_blank`, the `rel` and no
 * class — whatever the stored mark says. The server accepts an explicit null `target`/`rel` (§3.5), and TipTap's
 * `mergeAttributes` would let a stored null override the extension's `HTMLAttributes`, so a document written straight
 * to the API could otherwise render a link without `rel` (AC-371, W10 review R3).
 */
/**
 * An address without a scheme that starts with a host (`www.example.com/a`, `example.com`). linkify gives autolink and
 * linkOnPaste the address as typed and they link it with the default protocol (`https://www.example.com`), so Link's
 * `isAllowedUri` judges such an address as that link (W14 — W11 review I4: a typed or pasted `www.` address was never
 * linked). An `<a href="www.…">` that Link's own parse rule now accepts is still dropped by the paste and Markdown
 * re-normaliser (`normalisedSlice` applies `url-policy` to the href as written).
 */
const SCHEMELESS_HOST = /^(?![./\\])[^\s:/?#\\]+\.[^\s:/?#\\]+(?:[/?#]|$)/;

const WikiLink = Link.extend({
  addAttributes() {
    return {
      href: { default: null, parseHTML: (element: HTMLElement) => element.getAttribute('href') },
      target: { default: LINK_TARGET, parseHTML: () => LINK_TARGET, renderHTML: () => ({ target: LINK_TARGET }) },
      rel: { default: LINK_REL, parseHTML: () => LINK_REL, renderHTML: () => ({ rel: LINK_REL }) },
      class: { default: null, parseHTML: () => null, renderHTML: () => ({}) },
    };
  },
});

const WikiImage = Image.extend({
  addAttributes() {
    return {
      src: { default: null, parseHTML: (element: HTMLElement) => element.getAttribute('src') },
      alt: { default: null, parseHTML: (element: HTMLElement) => imageText(element.getAttribute('alt')) },
      title: { default: null, parseHTML: (element: HTMLElement) => imageText(element.getAttribute('title')) },
      width: NULL_ONLY,
      height: NULL_ONLY,
    };
  },
  parseHTML() {
    // Only wiki file previews (§3.7) — any other image is dropped by the parser, not stored.
    return [{ tag: 'img[src]', getAttrs: (element: HTMLElement) => (isAllowedImageSrc(element.getAttribute('src')) ? null : false) }];
  },
  renderHTML({ HTMLAttributes }) {
    return ['img', imageAttributes(mergeAttributes(this.options.HTMLAttributes, HTMLAttributes))];
  },
  // The page draws images through this view (the read view and the editor); `renderHTML` above still serialises them
  // (copy, drag). A preview that does not load — the file was deleted (404, ADR-013 §3.7 "죽은 링크"), or is not an
  // image the server previews — gives way to the image's alt text instead of a broken image (card W12).
  addNodeView() {
    return ({ HTMLAttributes }) => {
      const dom = document.createElement('div');
      dom.className = 'tf-wiki-image';
      const attributes = imageAttributes(mergeAttributes(this.options.HTMLAttributes, HTMLAttributes));
      const image = document.createElement('img');
      for (const [name, value] of Object.entries(attributes)) {
        if (typeof value === 'string' || typeof value === 'number') {
          image.setAttribute(name, String(value));
        }
      }
      image.addEventListener('error', () => image.replaceWith(missingImage(attributes['alt'])), { once: true });
      dom.append(image);
      // The swap is the view's own business: ProseMirror must not read it back as an edit.
      return { dom, ignoreMutation: () => true };
    };
  },
});

/**
 * The attributes an `<img>` of the page gets. Defence in depth (W10 review R4): a stored `src` the rule refuses (an
 * outside tracker, another file's `/download`) is never loaded — the image stays an inert placeholder without `src`,
 * its alt text kept.
 */
function imageAttributes(attributes: Record<string, unknown>): Record<string, unknown> {
  if (isAllowedImageSrc(typeof attributes['src'] === 'string' ? attributes['src'] : null)) {
    return attributes;
  }
  const inert = Object.fromEntries(Object.entries(attributes).filter(([name]) => name !== 'src'));
  return { ...inert, 'data-wiki-image-refused': '' };
}

/**
 * What stands in for an image whose preview did not load: its alt text, or a generic notice when it has none. To
 * assistive technology it is still an image, named as one that is not available (W12 review R7) — not plain text
 * that hides that something is missing.
 */
function missingImage(alt: unknown): HTMLElement {
  const text = document.createElement('span');
  text.className = 'tf-wiki-image-missing';
  text.setAttribute('data-wiki-image-missing', '');
  const named = typeof alt === 'string' && alt.trim() !== '';
  text.textContent = named ? alt : i18n.t('wiki:files.imageMissing');
  text.setAttribute('role', 'img');
  text.setAttribute(
    'aria-label',
    named ? i18n.t('wiki:files.imageMissingNamed', { name: alt }) : i18n.t('wiki:files.imageMissing'),
  );
  return text;
}

/**
 * TipTap's code block also brings a paste handler for VS Code's clipboard that stores the editor's `mode` as the
 * `language` without the §3.5 rule (`"EVIL lang"`, `vue_html`): it is left out, and the wiki paste plugin makes that
 * code block itself with the language normalised (W11 review R3/R4 — `paste/wiki-paste.ts`).
 */
const WikiCodeBlock = CodeBlock.extend({
  addProseMirrorPlugins() {
    return [];
  },
  addAttributes() {
    return {
      language: {
        default: null,
        parseHTML: (element: HTMLElement) => {
          const classes = [...(element.firstElementChild?.classList ?? []), ...element.classList];
          const language = classes.find((name) => name.startsWith('language-'));
          return codeLanguage(language?.slice('language-'.length));
        },
        rendered: false,
      },
    };
  },
});

const WikiOrderedList = OrderedList.extend({
  addAttributes() {
    const parent = this.parent?.() as
      | { type?: { parseHTML?: (element: HTMLElement) => unknown } }
      | undefined;
    return {
      start: {
        default: 1,
        parseHTML: (element: HTMLElement) =>
          element.hasAttribute('start') ? listStart(Number.parseInt(element.getAttribute('start') ?? '', 10)) : 1,
      },
      type: {
        default: null,
        // TipTap's own reading (the `type` attribute, else the list-style of the list or its first item), then the range.
        parseHTML: (element: HTMLElement) => listType(parent?.type?.parseHTML?.(element) ?? element.getAttribute('type')),
      },
    };
  },
});

/** True when a table sits anywhere inside another table. */
export function hasNestedTable(node: PmNode, insideTable = false): boolean {
  let found = false;
  node.forEach((child) => {
    if (found || child.isTextblock || child.isLeaf) {
      return;
    }
    const isTable = child.type.name === 'table';
    if (isTable && insideTable) {
      found = true;
      return;
    }
    found = hasNestedTable(child, insideTable || isTable);
  });
  return found;
}

const NoNestedTables = Extension.create({
  name: 'wikiNoNestedTables',
  addProseMirrorPlugins() {
    return [
      new Plugin({
        key: new PluginKey('wikiNoNestedTables'),
        filterTransaction: (transaction) => !transaction.docChanged || !hasNestedTable(transaction.doc),
      }),
    ];
  },
});

/** The canonical empty document (W2 R1 — what the server writes on create and TipTap's empty `getJSON()`). */
export const EMPTY_WIKI_DOC: JSONContent = { type: 'doc', content: [{ type: 'paragraph' }] };

export interface WikiExtensionOptions {
  /** Called when a paste is refused for FR-355's table limits (the document is unchanged) — the editor announces it. */
  onPasteRefused?: (refusal: PasteRefusal) => void;
}

/** The wiki's extensions — shared by the read view, the editor and the tests. */
export function wikiExtensions(options: WikiExtensionOptions = {}): Extensions {
  return [
    StarterKit.configure({
      heading: { levels: [1, 2, 3, 4, 5, 6] },
      link: false,
      codeBlock: false,
      orderedList: false,
    }),
    WikiOrderedList,
    WikiCodeBlock,
    WikiLink.configure({
      openOnClick: false,
      enableClickSelection: true,
      autolink: true,
      linkOnPaste: true,
      defaultProtocol: 'https',
      // http, https and mailto are linkify built-ins, so no custom protocol is registered: the rule is `isAllowedUri`.
      protocols: [],
      HTMLAttributes: { target: LINK_TARGET, rel: LINK_REL, class: null },
      isAllowedUri: (url, context) =>
        isAllowedHref(url) || (SCHEMELESS_HOST.test(url) && isAllowedHref(`${context.defaultProtocol}://${url}`)),
    }),
    WikiImage.configure({ inline: false, allowBase64: false }),
    WikiTable.configure({ resizable: false, allowTableNodeSelection: false }),
    TableKit.configure({ table: false, tableCell: false, tableHeader: false }),
    WikiTableCell,
    WikiTableHeader,
    NoNestedTables,
    WikiPaste.configure({ onRefused: options.onPasteRefused ?? null }),
  ];
}
