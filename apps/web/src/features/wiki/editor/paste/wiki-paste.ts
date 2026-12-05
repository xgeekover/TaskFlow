import { Extension } from '@tiptap/core';
import { Fragment, type Node as PmNode, type Schema, Slice } from '@tiptap/pm/model';
import { Plugin, PluginKey, TextSelection, type Transaction } from '@tiptap/pm/state';
import { handlePaste as tablesHandlePaste, isInTable, TableMap, tableNodeTypes } from '@tiptap/pm/tables';
import type { EditorView } from '@tiptap/pm/view';

import { codeLanguage, wellFormed } from '../normalise';
import { fitsTableLimits, type TableGrid, tableGrid } from '../table-limits';

import { cleanPastedHtml } from './clean-html';
import { normalisedSlice } from './pasted-attributes';
import { type TsvGrid, tsvGrid } from './tsv';

/**
 * Pasting tables into the wiki editor (FR-360, ADR-013 §3.10, card W11):
 * - Pasted HTML is cleaned first (`cleanPastedHtml` — comments, `<style>`, Office namespaces, `class`, `style`). An
 *   HTML `<table>` is then read by the schema: colspan/rowspan and `<th>` are kept, and the §3.5 client normalisation
 *   brings every attribute into range (`colwidth` null whatever Excel's `<col width>`/`td width` say — R15).
 * - Every node and mark of a pasted or dropped slice is brought into the §3.5 attribute ranges once more
 *   (`transformPasted` — `pasted-attributes.ts`), whatever built it: a `data-pm-slice` marker's context nodes are made
 *   from the clipboard's JSON without the parse rules (W11 review R3).
 * - When the parsed paste holds no table and the text/plain flavour is TSV (every non-empty row holds a tab —
 *   `tsvGrid`), the paste becomes a table of that grid instead — but only when the clipboard has no HTML, its HTML
 *   comes from a spreadsheet, or the HTML reads as plain paragraphs (W11 review R4): tab-indented code from a web
 *   page's `<pre>` stays a code block, and a code editor's clipboard (VS Code's `vscode-editor-data`) becomes a code
 *   block of its text/plain with the editor's language normalised (TipTap's own handler for it, which stores the
 *   language as given, is left out of the schema).
 * - Inside an existing table, `prosemirror-tables` inserts the pasted cells: it overwrites from the anchor cell, grows
 *   the table and splits a merged cell that the pasted area cuts through.
 * - Mod+Shift+V pastes plain text, and inside a code block a paste stays text: both are ProseMirror's own paste, except
 *   that a clipboard with only HTML is pasted into a code block as the text of what it parsed to (ProseMirror would
 *   parse it as HTML there).
 *   ProseMirror decides "plain" from a Shift held at the paste (not after Shift+Insert); the plugin mirrors that state
 *   from the same key and mouse events instead of reading the view's internals.
 * - FR-355's table limits (500 rows, 50 grid columns, 10,000 cells): a paste or drop that would make a table cross one
 *   is refused — nothing changes, the event is consumed and `onRefused` announces it. Three checks, each counting the
 *   empty cells `fixTables` adds to fill short rows:
 *   1. The pasted or dropped tables themselves, before anything is inserted (a TSV grid before its nodes are even
 *      built) — in `handlePaste`, first inside a code block too, and in `handleDrop` (ProseMirror's drop runs
 *      `transformPastedHTML` and `transformPasted` but not `handlePaste` — W11 review R2).
 *   2. An insertion into an existing table by `prosemirror-tables`: the tables its exact transaction changed, before it
 *      is dispatched.
 *   3. Every paste or drop transaction that is dispatched (meta `uiEvent` `paste` or `drop`) — above all ProseMirror's
 *      own replace, which can merge an open slice (a `data-pm-slice` marker) into an existing table or replace a
 *      selection that leaves a table: the plugin's `filterTransaction` measures the tables the transaction changed and
 *      drops it when one is over (W11 review N1). A transaction that changes no table passes — a file drop is left to
 *      its own handler (W12).
 */

/** The size of the table a refused paste would have made. */
export type PasteRefusal = TableGrid;

export interface WikiPasteOptions {
  /** Called when a paste is refused for FR-355's table limits — the editor announces it. */
  onRefused: ((refusal: PasteRefusal) => void) | null;
}

/** A table's rows, grid width and cells, counting the empty cells `fixTables` adds to fill short rows. */
export function pastedTableGrid(table: PmNode): TableGrid {
  const grid = tableGrid(table);
  const missing = (TableMap.get(table).problems ?? []).reduce(
    (sum, problem) => (problem.type === 'missing' ? sum + problem.n : sum),
    0,
  );
  return { ...grid, cells: grid.cells + missing };
}

function holdsTable(fragment: Fragment): boolean {
  let found = false;
  fragment.descendants((node) => {
    found ||= node.type.spec['tableRole'] !== undefined;
    return !found;
  });
  return found;
}

function tablesIn(node: PmNode | Fragment, from?: number, to?: number): PmNode[] {
  const tables: PmNode[] = [];
  const visit = (child: PmNode) => {
    if (child.type.spec['tableRole'] === 'table') {
      tables.push(child);
      return false;
    }
    return true;
  };
  if (from === undefined || to === undefined) {
    node.descendants(visit);
  } else {
    node.nodesBetween(from, to, visit);
  }
  return tables;
}

function firstOversized(tables: PmNode[]): TableGrid | null {
  for (const table of tables) {
    const grid = pastedTableGrid(table);
    if (!fitsTableLimits(grid)) {
      return grid;
    }
  }
  return null;
}

/** An oversized table among those the transaction from `before` to `after` changed, or null. */
function oversizedChangedTable(before: PmNode, after: PmNode): TableGrid | null {
  const start = before.content.findDiffStart(after.content);
  if (start === null) {
    return null;
  }
  const end = before.content.findDiffEnd(after.content)?.b ?? after.content.size;
  const to = Math.min(Math.max(end, start + 1), after.content.size);
  return firstOversized(tablesIn(after, start, to));
}

function cellContent(schema: Schema, text: string): PmNode[] {
  const hardBreak = schema.nodes['hardBreak'];
  const nodes: PmNode[] = [];
  wellFormed(text)
    .split('\n')
    .forEach((line, index) => {
      if (index > 0 && hardBreak) {
        nodes.push(hardBreak.create());
      }
      if (line !== '') {
        nodes.push(schema.text(line));
      }
    });
  return nodes;
}

/** A closed slice of one table with the grid's text — a line break inside a cell becomes a hard break. */
export function tsvTableSlice(schema: Schema, grid: TsvGrid): Slice {
  const types = tableNodeTypes(schema);
  const paragraph = schema.nodes['paragraph'];
  if (!paragraph) {
    throw new Error('The wiki schema has no paragraph node.');
  }
  const rows = grid.map((fields) =>
    types.row.create(
      null,
      fields.map((text) => types.cell.create(null, paragraph.create(null, cellContent(schema, text)))),
    ),
  );
  return new Slice(Fragment.from(types.table.create(null, rows)), 0, 0);
}

function gridSize(grid: TsvGrid): TableGrid {
  const columns = grid[0]?.length ?? 0;
  return { rows: grid.length, columns, cells: grid.length * columns };
}

function asPaste(transaction: Transaction): Transaction {
  return transaction.scrollIntoView().setMeta('paste', true).setMeta('uiEvent', 'paste');
}

/** An oversized table in the slice, or null — what a paste or drop of it would put into the document at least. */
export function oversizedPastedTable(slice: Slice): TableGrid | null {
  return firstOversized(tablesIn(slice.content));
}

/** Spreadsheet HTML: Excel's ProgId, namespace or `xl` cell classes, or Google Sheets' origin marker and attributes. */
const SPREADSHEET_HTML =
  /<meta\b[^<>]*\bcontent\s*=\s*["']?Excel\.Sheet\b|urn:schemas-microsoft-com:office:excel|\bclass\s*=\s*["']?xl\d|<google-sheets-html-origin\b|\bdata-sheets-(?:root|value)\b/i;

const PLAIN_NODES = new Set(['paragraph', 'text', 'hardBreak']);

function isPlainText(fragment: Fragment): boolean {
  let plain = true;
  fragment.descendants((node) => {
    plain &&= PLAIN_NODES.has(node.type.name);
    return plain;
  });
  return plain;
}

/**
 * Whether the TSV of text/plain may replace what the HTML parsed to (W11 review R4, ADR-013 §3.10): only when there
 * is no HTML, the HTML comes from a spreadsheet, or it parsed to plain paragraphs and text — never over a code block,
 * list, heading, quote or other structure the HTML carries.
 */
function tsvMayReplace(html: string, slice: Slice): boolean {
  return html === '' || SPREADSHEET_HTML.test(html) || isPlainText(slice.content);
}

/** The language a code editor wrote with its copy (VS Code's `vscode-editor-data` `mode`), or undefined. */
function codeEditorMode(data: DataTransfer | null): string | undefined {
  const raw = data?.getData('vscode-editor-data') ?? '';
  if (raw === '') {
    return undefined;
  }
  try {
    const parsed: unknown = JSON.parse(raw);
    const mode = typeof parsed === 'object' && parsed !== null ? (parsed as Record<string, unknown>)['mode'] : undefined;
    return typeof mode === 'string' ? mode : undefined;
  } catch {
    return undefined;
  }
}

/** A code editor's copy as one code block of its text/plain, the language normalised (§3.5). */
function pasteCodeEditorText(view: EditorView, text: string, mode: string): boolean {
  const codeBlock = view.state.schema.nodes['codeBlock'];
  if (!codeBlock) {
    return false;
  }
  const transaction = view.state.tr.replaceSelectionWith(
    codeBlock.create({ language: codeLanguage(mode) }, view.state.schema.text(wellFormed(text.replace(/\r\n?/g, '\n')))),
    false,
  );
  if (transaction.selection.$from.parent.type !== codeBlock) {
    // The cursor goes into the new code block, at its end — as TipTap's own VS Code paste puts it.
    transaction.setSelection(TextSelection.near(transaction.doc.resolve(Math.max(0, transaction.selection.from - 2))));
  }
  view.dispatch(asPaste(transaction));
  return true;
}

/** A hard break is a line break, any other leaf (an image) no text. */
function leafText(node: PmNode): string {
  return node.type.name === 'hardBreak' ? '\n' : '';
}

/**
 * The plugin's `handlePaste` inside a code block (W11 review R2). A pasted table over the limits is refused first. A
 * slice of plain text — what ProseMirror makes there from text/plain — is left to ProseMirror; anything else (a
 * clipboard with only HTML, which ProseMirror then parses) is pasted as its text, one line per block.
 */
export function handleCodeBlockPaste(view: EditorView, slice: Slice, refuse: (refusal: PasteRefusal) => void): boolean {
  const oversized = oversizedPastedTable(slice);
  if (oversized !== null) {
    refuse(oversized);
    return true;
  }
  let text = true;
  slice.content.forEach((node) => {
    text &&= node.isText && node.marks.length === 0;
  });
  if (text) {
    return false;
  }
  const value = wellFormed(slice.content.textBetween(0, slice.content.size, '\n', leafText));
  if (value !== '') {
    view.dispatch(asPaste(view.state.tr.replaceSelectionWith(view.state.schema.text(value), false)));
  }
  return true;
}

/**
 * The plugin's `handlePaste`, outside a code block. True when it took the paste (inserted it, or refused it for the
 * limits), false to leave it to the next handler and ProseMirror's default paste.
 */
export function handleWikiPaste(
  view: EditorView,
  event: ClipboardEvent,
  slice: Slice,
  plain: boolean,
  refuse: (refusal: PasteRefusal) => void,
): boolean {
  const { state } = view;
  const clipboard = event.clipboardData;
  const text = clipboard?.getData('text/plain') ?? '';
  const mode = plain ? undefined : codeEditorMode(clipboard);
  if (mode !== undefined && text !== '') {
    return pasteCodeEditorText(view, text, mode);
  }
  let pasting = slice;
  let built = false;
  if (!plain && !holdsTable(slice.content) && tsvMayReplace(clipboard?.getData('text/html') ?? '', slice)) {
    const grid = tsvGrid(text);
    if (grid !== null) {
      const size = gridSize(grid);
      if (!fitsTableLimits(size)) {
        refuse(size);
        return true;
      }
      pasting = tsvTableSlice(state.schema, grid);
      built = true;
    }
  }
  // Whatever the target, the result holds at least the pasted table: one over the limits is refused right away — even
  // into a cell selection, where prosemirror-tables would clip it to the selected cells.
  const oversized = oversizedPastedTable(pasting);
  if (oversized !== null) {
    refuse(oversized);
    return true;
  }
  if (isInTable(state)) {
    const captured: { transaction?: Transaction } = {};
    const capturingView = {
      state,
      dispatch: (transaction: Transaction) => {
        captured.transaction = transaction;
      },
    };
    if (tablesHandlePaste(capturingView as unknown as EditorView, event, pasting) && captured.transaction) {
      const grown = oversizedChangedTable(state.doc, captured.transaction.doc);
      if (grown !== null) {
        refuse(grown);
        return true;
      }
      view.dispatch(asPaste(captured.transaction));
      return true;
    }
  }
  const table = pasting.content.firstChild;
  if (!built || table === null) {
    return false;
  }
  view.dispatch(asPaste(state.tr.replaceSelectionWith(table, false)));
  return true;
}

/**
 * The paste extension of the shared wiki schema. Its priority puts it before the table extension's own paste handler
 * (which it calls itself, to check the limits first) and after the link extension's "paste a URL over a selection".
 */
export const WikiPaste = Extension.create<WikiPasteOptions>({
  name: 'wikiPaste',
  priority: 500,

  addOptions() {
    return { onRefused: null };
  },

  addProseMirrorPlugins() {
    const { options } = this;
    let shift = false;
    let lastKey = '';
    return [
      new Plugin({
        key: new PluginKey('wikiPaste'),
        props: {
          transformPastedHTML: (html) => cleanPastedHtml(html),
          transformPasted: (slice) => normalisedSlice(slice),
          handleDOMEvents: {
            keydown: (_view, event) => {
              shift = event.key === 'Shift' || event.shiftKey;
              lastKey = event.key;
              return false;
            },
            keyup: (_view, event) => {
              if (event.key === 'Shift') {
                shift = false;
              }
              return false;
            },
            mousedown: (_view, event) => {
              shift = event.shiftKey;
              return false;
            },
          },
          handlePaste: (view, event, slice) => {
            const refuse = (refusal: PasteRefusal) => options.onRefused?.(refusal);
            if (view.state.selection.$from.parent.type.spec.code) {
              return handleCodeBlockPaste(view, slice, refuse);
            }
            const plain = shift && lastKey !== 'Insert';
            return handleWikiPaste(view, event, slice, plain, refuse);
          },
          // A drop is inserted by ProseMirror itself (no handlePaste): a dropped table over the limits is refused here
          // before anything is inserted (W11 review R2); what the insertion makes of an existing table is measured by
          // the plugin's `filterTransaction` below.
          handleDrop: (_view, _event, slice) => {
            const oversized = oversizedPastedTable(slice);
            if (oversized === null) {
              return false;
            }
            options.onRefused?.(oversized);
            return true;
          },
        },
        // The result of every paste and drop that reaches the document (W11 review N1): ProseMirror's own replace can
        // merge an open slice (a `data-pm-slice` marker — the editor's own copy or drag) into an existing table, or
        // replace a selection that leaves a table, which the slice alone does not show. A table that the transaction
        // changed over the limits drops the transaction and is announced; a transaction that changes no table — or none
        // over the limits — passes (a file drop, W12). A paste or drop the handlers above refused never dispatches, so
        // one event is announced at most once.
        filterTransaction: (transaction, state) => {
          const event: unknown = transaction.getMeta('uiEvent');
          if ((event !== 'paste' && event !== 'drop') || !transaction.docChanged) {
            return true;
          }
          const oversized = oversizedChangedTable(state.doc, transaction.doc);
          if (oversized === null) {
            return true;
          }
          options.onRefused?.(oversized);
          return false;
        },
      }),
    ];
  },
});
