import type { Editor } from '@tiptap/core';
import type { Node as PmNode } from '@tiptap/pm/model';
import { CellSelection, cellAround, TableMap } from '@tiptap/pm/tables';

/**
 * The table limits of FR-355 (the server's `WikiDocumentRules` / `WikiTableGrid`): one table has at most 500 rows, a
 * grid at most 50 columns wide (merged cells counted by their span) and at most 10,000 cell nodes. The toolbar does
 * not offer "add row" / "add column" / "split cell" — nor does Tab in the last cell add a row — when the result would
 * cross one of them (W10 review R6, N3), so a save is not refused with a 400 for a table the editor itself grew.
 * A paste that would make a table cross one of them is refused (W11 — `paste/wiki-paste.ts`).
 */
export const MAX_TABLE_ROWS = 500;
export const MAX_TABLE_COLUMNS = 50;
export const MAX_TABLE_CELLS = 10_000;

export interface TableGrid {
  rows: number;
  columns: number;
  cells: number;
}

/** Rows, grid width and cell nodes of one table node. */
export function tableGrid(table: PmNode): TableGrid {
  const map = TableMap.get(table);
  let cells = 0;
  table.forEach((row) => {
    cells += row.childCount;
  });
  return { rows: table.childCount, columns: map.width, cells };
}

/** True when a table of this size is inside all three limits. */
export function fitsTableLimits(grid: TableGrid): boolean {
  return grid.rows <= MAX_TABLE_ROWS && grid.columns <= MAX_TABLE_COLUMNS && grid.cells <= MAX_TABLE_CELLS;
}

/** One more row adds at most one cell per grid column. */
export function canAddRow(grid: TableGrid): boolean {
  return grid.rows < MAX_TABLE_ROWS && grid.cells + grid.columns <= MAX_TABLE_CELLS;
}

/** One more column adds at most one cell per row. */
export function canAddColumn(grid: TableGrid): boolean {
  return grid.columns < MAX_TABLE_COLUMNS && grid.cells + grid.rows <= MAX_TABLE_CELLS;
}

/** A cell's span (`tableCell` / `tableHeader` attributes). */
export interface CellSpan {
  colspan: number;
  rowspan: number;
}

/**
 * Splitting a merged cell turns one cell node into colspan × rowspan of them; the grid keeps its rows and width (N3).
 */
export function canSplitCell(grid: TableGrid, cell: CellSpan): boolean {
  return grid.cells + cell.colspan * cell.rowspan - 1 <= MAX_TABLE_CELLS;
}

/**
 * The cell `splitCell` works on: the one selected cell of a cell selection, or the cell around the cursor; null
 * outside a table.
 */
export function cellAtSelection(editor: Editor): PmNode | null {
  const { selection } = editor.state;
  if (selection instanceof CellSelection) {
    return selection.$anchorCell.nodeAfter;
  }
  return cellAround(selection.$from)?.nodeAfter ?? null;
}

/** The innermost table around the selection, or null outside a table. */
export function tableAtSelection(editor: Editor): PmNode | null {
  const { $from } = editor.state.selection;
  for (let depth = $from.depth; depth > 0; depth--) {
    const node = $from.node(depth);
    if (node.type.name === 'table') {
      return node;
    }
  }
  return null;
}
