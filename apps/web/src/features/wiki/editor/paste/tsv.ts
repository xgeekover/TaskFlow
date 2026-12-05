/**
 * The text/plain side of an Excel paste (FR-360, ADR-013 §3.10). Excel writes a copied range as tab-separated text:
 * cells separated by a tab, every row (the last one too) ended by CRLF, and a cell that holds a line break written in
 * double quotes with its own quotes doubled — RFC 4180's quoting with a tab instead of the comma. This module reads
 * that text and decides whether a paste is a table.
 *
 * - A field is quoted only when it starts with `"` and its closing `"` is followed by a tab, a row end or the end of the
 *   text. Otherwise (`"a"b`, a quote that never closes) the quote is ordinary text and the field ends at the next tab or
 *   row end. A cell whose whole value is `"x"` therefore reads as `x` — the same as Excel's own text import.
 * - Rows end at CRLF, LF or a lone CR; inside a quoted field every line break becomes LF.
 * - The row end after the last row is not an extra empty row.
 */

export type TsvGrid = string[][];

const QUOTE = '"';

function isFieldEnd(char: string | undefined): boolean {
  return char === undefined || char === '\t' || char === '\n' || char === '\r';
}

/** A quoted field starting at `start`, or null when the quote there is ordinary text. */
function readQuoted(text: string, start: number): { value: string; end: number } | null {
  let value = '';
  let from = start + 1;
  for (let i = from; i < text.length; i++) {
    if (text.charAt(i) !== QUOTE) {
      continue;
    }
    if (text.charAt(i + 1) === QUOTE) {
      value += text.slice(from, i + 1); // a doubled quote is one quote
      from = i + 2;
      i++;
      continue;
    }
    if (!isFieldEnd(text[i + 1])) {
      return null;
    }
    value += text.slice(from, i);
    return { value: value.replace(/\r\n?/g, '\n'), end: i + 1 };
  }
  return null;
}

function unquotedEnd(text: string, start: number): number {
  for (let i = start; i < text.length; i++) {
    if (isFieldEnd(text[i])) {
      return i;
    }
  }
  return text.length;
}

/** The rows and fields of tab-separated text (Excel quoting, CRLF/LF/CR row ends, no row after the last row end). */
export function splitTsv(text: string): TsvGrid {
  const rows: TsvGrid = [];
  let row: string[] = [];
  let i = 0;
  for (;;) {
    const quoted = text.charAt(i) === QUOTE ? readQuoted(text, i) : null;
    if (quoted !== null) {
      row.push(quoted.value);
      i = quoted.end;
    } else {
      const end = unquotedEnd(text, i);
      row.push(text.slice(i, end));
      i = end;
    }
    if (i >= text.length) {
      rows.push(row);
      return rows;
    }
    if (text.charAt(i) === '\t') {
      i++;
      continue;
    }
    i += text.startsWith('\r\n', i) ? 2 : 1;
    rows.push(row);
    row = [];
    if (i >= text.length) {
      return rows; // the row end after the last row — Excel always writes one
    }
  }
}

/**
 * The cell grid a text/plain paste becomes, or null when it is not TSV: at least one non-empty row, and every
 * non-empty row holds a tab (one column of values, or prose, stays text). Short rows are padded with empty cells, and
 * empty rows and columns at the end are cut.
 */
export function tsvGrid(text: string): TsvGrid | null {
  const rows = splitTsv(text);
  const filled = rows.filter((row) => row.length > 1 || row[0] !== '');
  if (filled.length === 0 || filled.some((row) => row.length < 2)) {
    return null;
  }
  let height = rows.length;
  while (height > 0 && (rows[height - 1] ?? []).every((field) => field === '')) {
    height--;
  }
  const kept = rows.slice(0, height);
  let width = 0;
  for (const row of kept) {
    width = Math.max(width, row.length);
  }
  while (width > 1 && kept.every((row) => (row[width - 1] ?? '') === '')) {
    width--;
  }
  if (kept.length === 0 || width === 0) {
    return null;
  }
  return kept.map((row) => Array.from({ length: width }, (_, column) => row[column] ?? ''));
}
