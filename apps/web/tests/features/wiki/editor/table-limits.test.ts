import { Editor, type JSONContent } from '@tiptap/core';
import { CellSelection } from '@tiptap/pm/tables';
import { afterEach, beforeAll, describe, expect, it } from 'vitest';

import {
  canAddColumn,
  canAddRow,
  canSplitCell,
  cellAtSelection,
  MAX_TABLE_CELLS,
  MAX_TABLE_COLUMNS,
  MAX_TABLE_ROWS,
  tableAtSelection,
  tableGrid,
} from '@/features/wiki/editor/table-limits';
import { wikiExtensions } from '@/features/wiki/editor/wiki-schema';

import { installProseMirrorDomStubs } from '../../../support/prosemirror-dom';

/**
 * FR-355's table limits as the toolbar applies them (W10 review R6): 500 rows, a grid 50 columns wide (merged cells by
 * their span) and 10,000 cell nodes — the server's `WikiDocumentRules` values.
 */
const editors: Editor[] = [];

function editorWith(content?: JSONContent): Editor {
  const editor = new Editor({ element: document.createElement('div'), extensions: wikiExtensions(), content });
  editors.push(editor);
  return editor;
}

function cell(colspan = 1): JSONContent {
  return { type: 'tableCell', attrs: { colspan, rowspan: 1, colwidth: null }, content: [{ type: 'paragraph' }] };
}

function table(rows: number, columns: number): JSONContent {
  return {
    type: 'table',
    content: Array.from({ length: rows }, () => ({ type: 'tableRow', content: Array.from({ length: columns }, () => cell()) })),
  };
}

/** The table node without rendering a view for it. */
function tableNode(json: JSONContent) {
  const schema = (editors[0] ?? editorWith()).schema;
  return schema.nodeFromJSON(json);
}

beforeAll(() => {
  installProseMirrorDomStubs();
});

afterEach(() => {
  while (editors.length > 0) {
    editors.pop()?.destroy();
  }
});

describe('table limits (FR-355, R6)', () => {
  it('equal the server limits', () => {
    expect([MAX_TABLE_ROWS, MAX_TABLE_COLUMNS, MAX_TABLE_CELLS]).toEqual([500, 50, 10_000]);
  });

  it('counts rows, the grid width with merged cells, and cell nodes', () => {
    expect(tableGrid(tableNode(table(3, 4)))).toEqual({ rows: 3, columns: 4, cells: 12 });
    const merged = { type: 'table', content: [{ type: 'tableRow', content: [cell(49), cell()] }] };
    expect(tableGrid(tableNode(merged))).toEqual({ rows: 1, columns: 50, cells: 2 });
  });

  it('a column only below 50 columns, a merged 50-wide grid included', () => {
    expect(canAddColumn(tableGrid(tableNode(table(2, 49))))).toBe(true);
    expect(canAddColumn(tableGrid(tableNode(table(2, 50))))).toBe(false);
    const merged = { type: 'table', content: [{ type: 'tableRow', content: [cell(49), cell()] }] };
    expect(canAddColumn(tableGrid(tableNode(merged)))).toBe(false);
  });

  it('a row only below 500 rows', () => {
    expect(canAddRow({ rows: 499, columns: 1, cells: 499 })).toBe(true);
    expect(canAddRow({ rows: 500, columns: 1, cells: 500 })).toBe(false);
    expect(canAddRow(tableGrid(tableNode(table(500, 1))))).toBe(false);
  });

  it('neither when the new cells would pass 10,000', () => {
    // 199 × 50 = 9,950 — one more row is exactly 10,000; at 200 × 50 nothing more fits.
    expect(canAddRow({ rows: 199, columns: 50, cells: 9_950 })).toBe(true);
    expect(canAddRow({ rows: 200, columns: 50, cells: 10_000 })).toBe(false);
    expect(canAddColumn({ rows: 200, columns: 50, cells: 10_000 })).toBe(false);
    // 250 × 39 = 9,750 — one more column is exactly 10,000; at 250 × 40 it would be 10,250.
    expect(canAddColumn({ rows: 250, columns: 39, cells: 9_750 })).toBe(true);
    expect(canAddColumn({ rows: 250, columns: 40, cells: 10_000 })).toBe(false);
    expect(canAddRow({ rows: 250, columns: 40, cells: 10_000 })).toBe(false);
  });

  it('Tab in the last cell adds a row only while the table has room for it', () => {
    const lastCellTab = (rows: number): number => {
      const editor = editorWith({ type: 'doc', content: [table(rows, 1)] });
      let last = 0;
      editor.state.doc.descendants((node, pos) => {
        if (node.type.name === 'paragraph') {
          last = pos + 1;
        }
      });
      editor.commands.setTextSelection(last);
      editor.view.dom.dispatchEvent(new KeyboardEvent('keydown', { key: 'Tab', bubbles: true, cancelable: true }));
      return editor.state.doc.firstChild?.childCount ?? 0;
    };
    expect(lastCellTab(2)).toBe(3);
    expect(lastCellTab(MAX_TABLE_ROWS)).toBe(MAX_TABLE_ROWS);
  });

  it('a split only while colspan × rowspan cells still fit in 10,000 (N3)', () => {
    // A 2-wide merged cell becomes 2 cells (+1); a 2 × 3 one becomes 6 (+5). The grid keeps its rows and width.
    expect(canSplitCell({ rows: 200, columns: 50, cells: 9_999 }, { colspan: 2, rowspan: 1 })).toBe(true);
    expect(canSplitCell({ rows: 200, columns: 50, cells: 10_000 }, { colspan: 2, rowspan: 1 })).toBe(false);
    expect(canSplitCell({ rows: 200, columns: 50, cells: 9_995 }, { colspan: 2, rowspan: 3 })).toBe(true);
    expect(canSplitCell({ rows: 200, columns: 50, cells: 9_996 }, { colspan: 2, rowspan: 3 })).toBe(false);
    expect(canSplitCell({ rows: 1, columns: 50, cells: 1 }, { colspan: 50, rowspan: 1 })).toBe(true);
  });

  it('finds the cell a split works on: around the cursor or the one selected cell, none outside a table (N3)', () => {
    const merged = { type: 'table', content: [{ type: 'tableRow', content: [cell(2), cell()] }] };
    const editor = editorWith({ type: 'doc', content: [{ type: 'paragraph' }, merged] });
    editor.commands.setTextSelection(1);
    expect(cellAtSelection(editor)).toBeNull();

    let mergedCellPos = -1;
    editor.state.doc.descendants((node, pos) => {
      if (mergedCellPos < 0 && node.type.name === 'tableCell') {
        mergedCellPos = pos;
      }
    });
    editor.commands.setTextSelection(mergedCellPos + 2);
    expect(cellAtSelection(editor)?.attrs).toMatchObject({ colspan: 2, rowspan: 1 });
    expect(editor.can().splitCell()).toBe(true);

    editor.view.dispatch(editor.state.tr.setSelection(CellSelection.create(editor.state.doc, mergedCellPos)));
    expect(editor.state.selection).toBeInstanceOf(CellSelection);
    expect(cellAtSelection(editor)?.attrs).toMatchObject({ colspan: 2, rowspan: 1 });
    expect(editor.can().splitCell()).toBe(true);
  });

  it('finds the table around the selection, and none outside it', () => {
    const editor = editorWith({ type: 'doc', content: [{ type: 'paragraph' }, table(2, 2)] });
    editor.commands.setTextSelection(1);
    expect(tableAtSelection(editor)).toBeNull();
    let inCell = 0;
    editor.state.doc.descendants((node, pos) => {
      if (inCell === 0 && node.type.name === 'tableCell') {
        inCell = pos + 2;
      }
    });
    editor.commands.setTextSelection(inCell);
    expect(tableAtSelection(editor)?.type.name).toBe('table');
    expect(tableGrid(tableAtSelection(editor) ?? tableNode(table(1, 1)))).toEqual({ rows: 2, columns: 2, cells: 4 });
  });
});
