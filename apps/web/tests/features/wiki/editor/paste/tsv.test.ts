import { describe, expect, it } from 'vitest';

import { splitTsv, tsvGrid } from '@/features/wiki/editor/paste/tsv';

import { excelClipboard } from '../../../../support/wiki-paste';

/**
 * The TSV reader of the wiki paste (FR-360, AC-372): Excel's text/plain clipboard — tabs between cells, CRLF after
 * every row, a cell with a line break in double quotes with doubled inner quotes (RFC 4180 quoting, tab-separated).
 */
describe('TSV paste reader (FR-360, AC-372)', () => {
  it("reads the Excel fixture's text/plain: quoted multi-line cells, doubled quotes, CRLF rows", () => {
    expect(tsvGrid(excelClipboard().text ?? '')).toEqual([
      ['분기·월', '', '비고'],
      ['상반기', '1,200', '첫 줄\n둘째 줄'],
      ['', '3,400', '따옴표 "인용"\n다음 줄'],
      ['합계', '4,600', ''],
    ]);
  });

  it('reads CRLF, LF and a lone CR as the same row end, and a CRLF inside quotes as LF', () => {
    const expected = [
      ['a', 'b'],
      ['c', 'd'],
    ];
    expect(tsvGrid('a\tb\r\nc\td\r\n')).toEqual(expected);
    expect(tsvGrid('a\tb\nc\td\n')).toEqual(expected);
    expect(tsvGrid('a\tb\rc\td\r')).toEqual(expected);
    expect(tsvGrid('"l1\r\nl2\rl3"\tx\r\n')).toEqual([['l1\nl2\nl3', 'x']]);
  });

  it('does not make a row of the newline after the last row, and works without it', () => {
    expect(splitTsv('a\tb\r\n')).toEqual([['a', 'b']]);
    expect(splitTsv('a\tb')).toEqual([['a', 'b']]);
    expect(splitTsv('a\tb\r\n\r\n')).toEqual([['a', 'b'], ['']]);
  });

  it('pads short rows and cuts empty rows and columns at the end, keeping empty rows in between', () => {
    expect(tsvGrid('a\tb\tc\nd\te\n')).toEqual([
      ['a', 'b', 'c'],
      ['d', 'e', ''],
    ]);
    expect(tsvGrid('a\tb\t\t\n\t\t\t\n\n\n')).toEqual([['a', 'b']]);
    expect(tsvGrid('a\tb\n\nc\td')).toEqual([
      ['a', 'b'],
      ['', ''],
      ['c', 'd'],
    ]);
    // A column empty only at the end of some rows stays.
    expect(tsvGrid('a\t\nb\tc\n')).toEqual([
      ['a', ''],
      ['b', 'c'],
    ]);
  });

  it('keeps tabs and quotes inside a quoted field', () => {
    expect(tsvGrid('"x\ty"\tz')).toEqual([['x\ty', 'z']]);
    expect(tsvGrid('"""quoted"" start"\tz')).toEqual([['"quoted" start', 'z']]);
    expect(tsvGrid('""\tz')).toEqual([['', 'z']]);
  });

  it('reads a quote that does not open a quoted field as text', () => {
    // Not at the start of the field.
    expect(tsvGrid('say "hi"\tb')).toEqual([['say "hi"', 'b']]);
    // Closed, but followed by more text.
    expect(tsvGrid('"a"b\tc')).toEqual([['"a"b', 'c']]);
    // Never closed: the field ends at the next tab or row end as usual.
    expect(tsvGrid('"abc\tdef\nx\ty')).toEqual([
      ['"abc', 'def'],
      ['x', 'y'],
    ]);
    // A whole value in quotes reads as the value — the ambiguity Excel's own text import has too.
    expect(tsvGrid('"x"\ty')).toEqual([['x', 'y']]);
  });

  it('is not TSV when a non-empty row has no tab, or nothing is filled', () => {
    for (const text of ['', '\r\n', 'prose without tabs', 'one\ncolumn\n', 'a\tb\nno tab', '\t\t\r\n\t\r\n', '"a\tb"\r\n']) {
      expect(tsvGrid(text), JSON.stringify(text)).toBeNull();
    }
  });
});
