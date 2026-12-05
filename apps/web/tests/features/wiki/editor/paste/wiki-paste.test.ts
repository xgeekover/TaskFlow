import { Editor, type JSONContent } from '@tiptap/core';
import { undoDepth } from '@tiptap/pm/history';
import type { Node as PmNode, Slice } from '@tiptap/pm/model';
import { CellSelection } from '@tiptap/pm/tables';
import { TextSelection } from '@tiptap/pm/state';
import { fireEvent } from '@testing-library/react';
import { afterEach, beforeAll, describe, expect, it } from 'vitest';

import type { PasteRefusal } from '@/features/wiki/editor/paste/wiki-paste';
import { wikiExtensions } from '@/features/wiki/editor/wiki-schema';
import { isAllowedHref } from '@/features/wiki/url-policy';

import { cursorAtEnd, installProseMirrorDomStubs, typeInto } from '../../../../support/prosemirror-dom';
import {
  type ClipboardFlavours,
  drop,
  excelClipboard,
  paste,
  pasteWithShift,
  tsv,
  webPageClipboard,
} from '../../../../support/wiki-paste';

/**
 * Pasting into the wiki editor (FR-360, ADR-013 §3.10, card W11 — AC-372): the Excel clipboard fixture (text/html with
 * a StartFragment comment, `<style>`, `class=xl..`, colspan/rowspan, `<th>`, `<col width>`/`td width`, plus its
 * text/plain TSV with a quoted multi-line cell) and the web page fixture (one link with `rel`, `target`, `class`) are
 * pasted through ProseMirror's real paste handler (a `paste` event with clipboard data — `tests/support/wiki-paste.ts`).
 * The fixtures and where their quirks come from: `fixtures/README.md`.
 */
const LINK_ATTRS = { target: '_blank', rel: 'noopener noreferrer nofollow', class: null };
const TWO_BY_TWO =
  '<table><tbody><tr><td><p>a</p></td><td><p>b</p></td></tr><tr><td><p>c</p></td><td><p>d</p></td></tr></tbody></table>';

const editors: Editor[] = [];
const refusals: PasteRefusal[] = [];

function editorWith(content?: string | JSONContent): Editor {
  const editor = new Editor({
    element: document.createElement('div'),
    extensions: wikiExtensions({ onPasteRefused: (refusal) => refusals.push(refusal) }),
    content,
  });
  editors.push(editor);
  return editor;
}

function pasted(clipboard: ClipboardFlavours, content?: string | JSONContent): Editor {
  const editor = editorWith(content);
  expect(paste(editor, clipboard)).toBe(true);
  return editor;
}

/** The position at the start of the first text node with exactly this text. */
function positionOf(editor: Editor, text: string): number {
  let position = -1;
  editor.state.doc.descendants((node, pos) => {
    if (position < 0 && node.isText && node.text === text) {
      position = pos;
    }
  });
  expect(position, text).toBeGreaterThan(-1);
  return position;
}

/** The cursor at the start of the first text node with exactly this text. */
function cursorAt(editor: Editor, text: string): void {
  editor.view.dispatch(editor.state.tr.setSelection(TextSelection.create(editor.state.doc, positionOf(editor, text))));
}

function walk(node: JSONContent, visit: (node: JSONContent) => void): void {
  visit(node);
  node.marks?.forEach((mark) => visit(mark));
  node.content?.forEach((child) => walk(child, visit));
}

function findAll(doc: JSONContent, type: string): JSONContent[] {
  const found: JSONContent[] = [];
  walk(doc, (node) => {
    if (node.type === type) {
      found.push(node);
    }
  });
  return found;
}

/** A cell's text: hard breaks as `\n`, paragraphs joined by `\n\n`. */
function cellText(cell: JSONContent): string {
  return (cell.content ?? [])
    .map((block) => (block.content ?? []).map((inline) => (inline.type === 'hardBreak' ? '\n' : (inline.text ?? ''))).join(''))
    .join('\n\n');
}

/** Each table as rows of `th|td[ colspan=n][ rowspan=n]: text`. */
function tables(doc: JSONContent): string[][][] {
  return findAll(doc, 'table').map((table) =>
    (table.content ?? []).map((row) =>
      (row.content ?? []).map((cell) => {
        const colspan = cell.attrs?.['colspan'] as number;
        const rowspan = cell.attrs?.['rowspan'] as number;
        const tag = cell.type === 'tableHeader' ? 'th' : 'td';
        return `${tag}${colspan > 1 ? ` colspan=${colspan}` : ''}${rowspan > 1 ? ` rowspan=${rowspan}` : ''}: ${cellText(cell)}`;
      }),
    ),
  );
}

/** Every attribute of a pasted document against ADR-013 §3.5 (the server's allowlist ranges). */
function expectInAllowlistRanges(doc: JSONContent): void {
  walk(doc, (node) => {
    const attrs = node.attrs ?? {};
    switch (node.type) {
      case 'tableCell':
      case 'tableHeader':
        expect(Object.keys(attrs)).toEqual(['colspan', 'rowspan', 'colwidth']);
        expect(Number.isInteger(attrs['colspan']) && attrs['colspan'] >= 1 && attrs['colspan'] <= 50).toBe(true);
        expect(Number.isInteger(attrs['rowspan']) && attrs['rowspan'] >= 1 && attrs['rowspan'] <= 500).toBe(true);
        expect(attrs['colwidth']).toBeNull();
        break;
      case 'link':
        expect(attrs).toEqual({ href: expect.any(String) as string, ...LINK_ATTRS });
        break;
      default:
        expect(Object.keys(attrs), node.type).toEqual([]);
    }
  });
  // Nothing of the clipboard's presentation survives — not as an attribute, not as text.
  const text = JSON.stringify(doc);
  for (const leftover of ['style', 'mso-', 'xl6', 'font6', 'StartFragment', 'urn:schemas', 'x:num', 'external-link', '표 문서']) {
    expect(text, leftover).not.toContain(leftover);
  }
}

function expectRefused(editor: Editor, clipboard: ClipboardFlavours, refusal: PasteRefusal): void {
  const before = editor.state.doc;
  const json = editor.getJSON();
  refusals.length = 0;
  expect(paste(editor, clipboard), 'the event is consumed — the browser does not paste either').toBe(true);
  expect(refusals).toEqual([refusal]);
  expect(editor.state.doc).toBe(before);
  expect(editor.getJSON()).toEqual(json);
}

beforeAll(() => {
  installProseMirrorDomStubs();
});

afterEach(() => {
  refusals.length = 0;
  while (editors.length > 0) {
    editors.pop()?.destroy();
  }
});

describe('wiki paste — Excel, TSV and web pages (FR-360, AC-372)', () => {
  it('pastes the Excel clipboard as the expected cell grid: merges and header cells kept, no style', () => {
    const doc = pasted(excelClipboard()).getJSON();
    expect(tables(doc)).toEqual([
      [
        ['th colspan=2: 분기·월', 'th: 비고'],
        ['td rowspan=2: 상반기', 'td: 1,200', 'td: 첫 줄\n둘째 줄'],
        ['td: 3,400', 'td: 따옴표 "인용"\n다음 줄'],
        ['td: 합계', 'td colspan=2: 4,600'],
      ],
    ]);
    expectInAllowlistRanges(doc);
  });

  it("R15: Excel's real <col width> and td width come out as colwidth null", () => {
    const { html = '' } = excelClipboard();
    expect(html).toMatch(/<col width=96 span=2/);
    expect(html).toMatch(/<td[^>]* width=96/);
    const doc = pasted(excelClipboard()).getJSON();
    const cells = [...findAll(doc, 'tableHeader'), ...findAll(doc, 'tableCell')];
    expect(cells).toHaveLength(9);
    expect(cells.map((cell) => cell.attrs?.['colwidth'] as unknown)).toEqual(Array(9).fill(null));
  });

  it('makes a table from TSV alone: Excel quoting with a multi-line cell and doubled quotes, CRLF rows', () => {
    const { text = '' } = excelClipboard();
    expect(text).toContain('\r\n');
    expect(text).toContain('"첫 줄\n둘째 줄"');
    const doc = pasted({ text }).getJSON();
    expect(tables(doc)).toEqual([
      [
        ['td: 분기·월', 'td: ', 'td: 비고'],
        ['td: 상반기', 'td: 1,200', 'td: 첫 줄\n둘째 줄'],
        ['td: ', 'td: 3,400', 'td: 따옴표 "인용"\n다음 줄'],
        ['td: 합계', 'td: 4,600', 'td: '],
      ],
    ]);
    expectInAllowlistRanges(doc);
  });

  it('reads LF rows too, pads short rows and cuts the trailing newline and empty rows and columns', () => {
    const doc = pasted({ text: 'a\tb\tc\t\nd\te\t\n\t\t\t\n\n' }).getJSON();
    expect(tables(doc)).toEqual([
      [
        ['td: a', 'td: b', 'td: c'],
        ['td: d', 'td: e', 'td: '],
      ],
    ]);
    expect(findAll(doc, 'paragraph').filter((paragraph) => paragraph.content !== undefined)).toHaveLength(5);
  });

  it('keeps text as text when a non-empty line has no tab (the TSV decision)', () => {
    for (const text of ['a\tb\r\nno tab here\r\n', 'just prose', 'one\r\ncolumn\r\n']) {
      const doc = pasted({ text }).getJSON();
      expect(findAll(doc, 'table'), text).toEqual([]);
      expect(JSON.stringify(doc), text).toContain(text.split(/\r?\n/)[0]!.split('\t')[0]!);
    }
    // One row with a tab is enough — and an empty line in between does not count.
    expect(tables(pasted({ text: 'x\ty' }).getJSON())).toEqual([[['td: x', 'td: y']]]);
    expect(tables(pasted({ text: 'x\ty\r\n\r\nz\tw\r\n' }).getJSON())).toEqual([
      [['td: x', 'td: y'], ['td: ', 'td: '], ['td: z', 'td: w']],
    ]);
  });

  it('uses the TSV when the HTML has no table, and the HTML table when it has one', () => {
    const noTable = pasted({ html: '<meta charset="utf-8"><span style="white-space: pre">a\tb</span>', text: 'a\tb\r\nc\td\r\n' });
    expect(tables(noTable.getJSON())).toEqual([[['td: a', 'td: b'], ['td: c', 'td: d']]]);
    const withTable = pasted({ html: '<table><tr><th>h</th></tr></table>', text: 'x\ty\r\n' });
    expect(tables(withTable.getJSON())).toEqual([[['th: h']]]);
  });

  it('pastes the web page link with the fixed rel/target/class and no title or style', () => {
    expect(webPageClipboard().html).toMatch(/rel="nofollow ugc" target="_self" class="external-link text-primary"/);
    const doc = pasted(webPageClipboard()).getJSON();
    expect(doc).toEqual({
      type: 'doc',
      content: [
        {
          type: 'paragraph',
          content: [
            { type: 'text', text: '자세한 내용은 ' },
            {
              type: 'text',
              marks: [{ type: 'link', attrs: { href: 'https://example.com/docs/tables?from=wiki#paste', ...LINK_ATTRS } }],
              text: '표 붙여넣기 문서',
            },
            { type: 'text', text: '를 보세요.' },
          ],
        },
      ],
    });
    expectInAllowlistRanges(doc);
  });
});

describe('wiki paste — inside an existing table (prosemirror-tables, AC-372)', () => {
  it('overwrites from the anchor cell and grows the table', () => {
    const editor = editorWith(TWO_BY_TWO);
    cursorAt(editor, 'd');
    expect(paste(editor, { text: '1\t2\r\n3\t4\r\n' })).toBe(true);
    expect(tables(editor.getJSON())).toEqual([
      [
        ['td: a', 'td: b', 'td: '],
        ['td: c', 'td: 1', 'td: 2'],
        ['td: ', 'td: 3', 'td: 4'],
      ],
    ]);
    // The pasted area is selected afterwards (prosemirror-tables' CellSelection over it).
    expect(editor.state.selection).toBeInstanceOf(CellSelection);
  });

  it('overwrites with the cells of a pasted HTML table, header cells and merges included', () => {
    const editor = editorWith(TWO_BY_TWO);
    cursorAt(editor, 'a');
    expect(paste(editor, { html: '<table><tr><th colspan="2">H</th></tr><tr><td>x</td><td>y</td></tr></table>' })).toBe(true);
    expect(tables(editor.getJSON())).toEqual([[['th colspan=2: H'], ['td: x', 'td: y']]]);
  });

  it('splits a merged cell that the pasted area cuts through', () => {
    const editor = editorWith(
      '<table><tbody><tr><td><p>a</p></td><td><p>b</p></td><td><p>c</p></td></tr>' +
        '<tr><td colspan="2"><p>X</p></td><td><p>f</p></td></tr></tbody></table>',
    );
    cursorAt(editor, 'b');
    expect(paste(editor, { text: '1\tz\r\n2\tz\r\n' })).toBe(true);
    expect(tables(editor.getJSON())).toEqual([
      [
        ['td: a', 'td: 1', 'td: z'],
        ['td: X', 'td: 2', 'td: z'],
      ],
    ]);
  });
});

describe('wiki paste — table limits (FR-355, AC-372)', () => {
  it('refuses a paste over 10,000 cells and leaves the document unchanged', () => {
    const editor = editorWith('<p>before</p>');
    expectRefused(editor, { text: tsv(201, 50) }, { rows: 201, columns: 50, cells: 10_050 });
  });

  it('refuses a paste over 500 rows or 50 grid columns, from TSV or HTML', () => {
    const editor = editorWith('<p>before</p>');
    expectRefused(editor, { text: tsv(501, 2) }, { rows: 501, columns: 2, cells: 1_002 });
    expectRefused(editor, { text: tsv(1, 51) }, { rows: 1, columns: 51, cells: 51 });
    const wide = `<table><tr>${'<td>x</td>'.repeat(51)}</tr></table>`;
    expectRefused(editor, { html: wide, text: tsv(1, 51) }, { rows: 1, columns: 51, cells: 51 });
    const merged = '<table><tr><td colspan="50">a</td><td>b</td></tr></table>';
    expectRefused(editor, { html: merged }, { rows: 1, columns: 51, cells: 2 });
  });

  it('counts the cells a ragged HTML table is filled up with', () => {
    // 250 cell nodes as pasted, but prosemirror-tables fills the short rows: 201 × 50 = 10,050 once inserted.
    const ragged = `<table><tr>${'<td>x</td>'.repeat(50)}</tr>${'<tr><td>y</td></tr>'.repeat(200)}</table>`;
    expectRefused(editorWith('<p>before</p>'), { html: ragged }, { rows: 201, columns: 50, cells: 10_050 });
  });

  it('refuses a paste that would grow an existing table over the limits', () => {
    const wide = editorWith(`<table><tbody><tr>${'<td><p>w</p></td>'.repeat(49)}<td><p>last</p></td></tr></tbody></table>`);
    cursorAt(wide, 'last');
    expectRefused(wide, { text: 'p\tq\r\n' }, { rows: 1, columns: 51, cells: 51 });
    const tall = editorWith(`<table><tbody>${'<tr><td><p>t</p></td></tr>'.repeat(499)}<tr><td><p>bottom</p></td></tr></tbody></table>`);
    cursorAt(tall, 'bottom');
    expectRefused(tall, { text: 'p\r\nq\r\n'.replace(/\r\n/g, '\t\r\n') }, { rows: 501, columns: 1, cells: 501 });
  });

  it('accepts a paste exactly at the limits', () => {
    const cells = pasted({ text: tsv(200, 50) }).getJSON();
    expect(findAll(cells, 'tableRow')).toHaveLength(200);
    expect(findAll(cells, 'tableCell')).toHaveLength(10_000);
    const rows = pasted({ text: tsv(500, 2) }).getJSON();
    expect(findAll(rows, 'tableRow')).toHaveLength(500);
    expect(refusals).toEqual([]);
  });
});

describe('wiki paste — plain text (AC-372)', () => {
  it('Mod+Shift+V pastes the text/plain flavour as plain text, not a table', () => {
    const editor = editorWith();
    expect(pasteWithShift(editor, excelClipboard())).toBe(true);
    const doc = editor.getJSON();
    expect(findAll(doc, 'table')).toEqual([]);
    expect(findAll(doc, 'paragraph').map((paragraph) => (paragraph.content ?? []).map((inline) => inline.text).join(''))).toEqual([
      '분기·월\t\t비고',
      '상반기\t1,200\t"첫 줄',
      '둘째 줄"',
      '\t3,400\t"따옴표 ""인용""',
      '다음 줄"',
      '합계\t4,600\t',
      '',
    ]);
    // Keys up again: the next paste is a table.
    expect(paste(editor, { text: 'x\ty' })).toBe(true);
    expect(tables(editor.getJSON())).toEqual([[['td: x', 'td: y']]]);
  });

  it('Shift+Insert is an ordinary paste — as in ProseMirror', () => {
    const editor = editorWith();
    const dom = editor.view.dom;
    fireEvent.keyDown(dom, { key: 'Shift', keyCode: 16, shiftKey: true });
    fireEvent.keyDown(dom, { key: 'Insert', keyCode: 45, shiftKey: true });
    expect(paste(editor, excelClipboard())).toBe(true);
    fireEvent.keyUp(dom, { key: 'Shift', keyCode: 16 });
    expect(findAll(editor.getJSON(), 'table')).toHaveLength(1);
  });

  it('a paste inside a code block stays text', () => {
    const editor = editorWith('<pre><code>x</code></pre>');
    cursorAt(editor, 'x');
    expect(paste(editor, excelClipboard())).toBe(true);
    const doc = editor.getJSON();
    expect(findAll(doc, 'table')).toEqual([]);
    expect(findAll(doc, 'codeBlock')).toHaveLength(1);
    expect(findAll(doc, 'codeBlock')[0]?.content).toEqual([{ type: 'text', text: `${excelClipboard().text!.replace(/\r\n/g, '\n')}x` }]);
  });
});

describe('wiki paste — TSV replaces HTML only from a spreadsheet or plain text (W11 review R4)', () => {
  // VS Code's copy (editor.copyWithSyntaxHighlighting): lines as <div>s in a white-space: pre <div>, text/plain with the
  // tabs, and `vscode-editor-data` with the editor's language mode.
  const VSCODE_HTML =
    "<meta charset='utf-8'><div style=\"color: #cccccc;background-color: #1f1f1f;font-family: Menlo, Monaco, 'Courier New', monospace;" +
    'font-weight: normal;font-size: 12px;line-height: 18px;white-space: pre;"><div><span style="color: #cccccc;">\t</span>' +
    '<span style="color: #dcdcaa;">foo</span><span style="color: #cccccc;">();</span></div><div><span style="color: #cccccc;">\t</span>' +
    '<span style="color: #dcdcaa;">bar</span><span style="color: #cccccc;">();</span></div></div>';
  const CODE = '\tfoo();\n\tbar();';
  const vscode = (mode: string): ClipboardFlavours => ({
    html: VSCODE_HTML,
    text: CODE,
    other: { 'vscode-editor-data': JSON.stringify({ version: 1, isFromEmptySelection: false, multicursorText: null, mode }) },
  });

  it('keeps tab-indented code from VS Code a code block, its language normalised (§3.5)', () => {
    const editor = pasted(vscode('javascript'));
    expect(findAll(editor.getJSON(), 'table')).toEqual([]);
    expect(findAll(editor.getJSON(), 'codeBlock')).toEqual([
      { type: 'codeBlock', attrs: { language: 'javascript' }, content: [{ type: 'text', text: CODE }] },
    ]);
    expect(editor.state.selection.$from.parent.type.name).toBe('codeBlock');
    for (const [mode, language] of [
      ['TypeScript', 'typescript'],
      ['EVIL lang', null],
      ['vue_html', null],
    ] as const) {
      expect(findAll(pasted(vscode(mode)).getJSON(), 'codeBlock')[0]?.attrs, mode).toEqual({ language });
    }
  });

  it('keeps tab-indented code from a web page <pre> a code block', () => {
    const doc = pasted({ html: `<pre><code class="language-py">${CODE}</code></pre>`, text: `${CODE}\n` }).getJSON();
    expect(findAll(doc, 'table')).toEqual([]);
    expect(findAll(doc, 'codeBlock')).toEqual([{ type: 'codeBlock', attrs: { language: 'py' }, content: [{ type: 'text', text: CODE }] }]);
  });

  it('keeps a heading, list or quote that the HTML carries', () => {
    for (const [html, type] of [
      ['<h2>a\tb</h2>', 'heading'],
      ['<ul><li><p>a\tb</p></li></ul>', 'bulletList'],
      ['<blockquote><p>a\tb</p></blockquote>', 'blockquote'],
    ] as const) {
      const doc = pasted({ html, text: 'a\tb' }).getJSON();
      expect(findAll(doc, 'table'), html).toEqual([]);
      expect(findAll(doc, type), html).toHaveLength(1);
    }
  });

  it('still makes a table of the TSV with no HTML, with spreadsheet HTML, or with HTML of plain paragraphs', () => {
    expect(tables(pasted({ text: CODE }).getJSON())).toEqual([
      [
        ['td: ', 'td: foo();'],
        ['td: ', 'td: bar();'],
      ],
    ]);
    expect(tables(pasted(excelClipboard()).getJSON())).toHaveLength(1);
    expect(tables(pasted({ html: '<p>a\tb</p><p>c\td</p>', text: 'a\tb\nc\td' }).getJSON())).toEqual([
      [
        ['td: a', 'td: b'],
        ['td: c', 'td: d'],
      ],
    ]);
    // Spreadsheet HTML without a table (a constructed shape): the TSV wins over the structure it parsed to.
    for (const marker of [
      '<meta name=ProgId content=Excel.Sheet>',
      '<html xmlns:x="urn:schemas-microsoft-com:office:excel">',
      '<google-sheets-html-origin>',
      '<span data-sheets-root="1"></span>',
    ]) {
      expect(tables(pasted({ html: `${marker}<h2>a</h2>`, text: 'a\tb\r\n' }).getJSON()), marker).toEqual([[['td: a', 'td: b']]]);
    }
    const unmarked = pasted({ html: '<h2>a</h2>', text: 'a\tb\r\n' }).getJSON();
    expect(findAll(unmarked, 'table')).toEqual([]);
    expect(findAll(unmarked, 'heading')).toHaveLength(1);
  });

  it('Mod+Shift+V on a VS Code clipboard pastes plain text — no code block, no table', () => {
    const editor = editorWith();
    expect(pasteWithShift(editor, vscode('javascript'))).toBe(true);
    const doc = editor.getJSON();
    expect(findAll(doc, 'codeBlock')).toEqual([]);
    expect(findAll(doc, 'table')).toEqual([]);
    expect(JSON.stringify(doc)).toContain('foo();');
  });
});

describe('wiki paste — inside a code block with an HTML-only clipboard (W11 review R2)', () => {
  function inCodeBlock(): Editor {
    const editor = editorWith('<pre><code>x</code></pre>');
    cursorAt(editor, 'x');
    return editor;
  }

  it('refuses a table over the limits before anything else', () => {
    expectRefused(inCodeBlock(), { html: `<table>${'<tr><td>x</td></tr>'.repeat(600)}</table>` }, { rows: 600, columns: 1, cells: 600 });
  });

  it('pastes the text of what the HTML parsed to — one line per block, no table and no marks', () => {
    const table = inCodeBlock();
    expect(paste(table, { html: '<table><tr><th>a</th><td>b</td></tr><tr><td>c</td><td>d<br>e</td></tr></table>' })).toBe(true);
    expect(findAll(table.getJSON(), 'table')).toEqual([]);
    expect(findAll(table.getJSON(), 'codeBlock')).toEqual([
      { type: 'codeBlock', attrs: { language: null }, content: [{ type: 'text', text: 'a\nb\nc\nd\nex' }] },
    ]);
    const marked = inCodeBlock();
    expect(paste(marked, { html: '<p><b>bold</b> and <a href="https://example.com/">a link</a></p>' })).toBe(true);
    expect(findAll(marked.getJSON(), 'codeBlock')[0]?.content).toEqual([{ type: 'text', text: 'bold and a linkx' }]);
  });
});

describe('wiki paste — drop (W11 review R2)', () => {
  it('refuses a dropped table over the limits and leaves the document unchanged', () => {
    const editor = editorWith('<p>before</p>');
    const before = editor.state.doc;
    expect(drop(editor, { html: `<table>${'<tr><td>x</td></tr>'.repeat(600)}</table>` }, 1), 'the drop is consumed').toBe(true);
    expect(refusals).toEqual([{ rows: 600, columns: 1, cells: 600 }]);
    expect(editor.state.doc).toBe(before);
  });

  it('inserts a dropped table inside the limits, cleaned and normalised like a paste', () => {
    const editor = editorWith('<p>before</p>');
    expect(drop(editor, { html: '<table><tr><td colspan="99" style="color:red" class="xl65">x</td></tr></table>' }, 1)).toBe(true);
    expect(refusals).toEqual([]);
    expect(tables(editor.getJSON())).toEqual([[['td colspan=50: x']]]);
    expectInAllowlistRanges(editor.getJSON());
    // A drop is not a paste: dropped TSV goes in as text (handlePaste, which builds the TSV table, does not run).
    const text = editorWith('<p>before</p>');
    expect(drop(text, { text: 'a\tb\r\nc\td\r\n' }, 1)).toBe(true);
    expect(findAll(text.getJSON(), 'table')).toEqual([]);
    expect(findAll(text.getJSON(), 'paragraph').map((block) => block.content?.[0]?.text)).toEqual(['a\tb', 'c\td', 'before']);
  });
});

/**
 * W11 review N1: ProseMirror's own replace merges an open slice — a `data-pm-slice` marker, as the wiki's own copy or
 * drag writes it — into an existing table, so the slice's table alone (one row, inside the limits) does not show what
 * the table becomes. The review's reproductions: a 50-cell row dropped into a cell of a 2 × 2 table made it 52 columns
 * wide; with open depth 1 it added a row; pasted over a selection from inside a cell to the paragraph after the table,
 * where `prosemirror-tables` does not take the paste, it made the row 51 wide.
 */
describe("wiki paste — the tables ProseMirror's own paste and drop change (W11 review N1)", () => {
  /** One table row of `cells` cells as an open slice with this `data-pm-slice` marker. */
  const openRow = (cells: number, marker: string) =>
    `<table data-pm-slice="${marker}"><tbody><tr>${Array.from({ length: cells }, (_, cell) => `<td><p>w${cell}</p></td>`).join('')}</tr></tbody></table>`;
  const TALL = `<table><tbody>${'<tr><td><p>t</p></td></tr>'.repeat(499)}<tr><td><p>bottom</p></td></tr></tbody></table>`;

  function expectDropRefused(editor: Editor, clipboard: ClipboardFlavours, at: number, refusal: PasteRefusal): void {
    const before = editor.state.doc;
    const json = editor.getJSON();
    refusals.length = 0;
    expect(drop(editor, clipboard, at), 'the drop is consumed').toBe(true);
    expect(refusals).toEqual([refusal]);
    expect(editor.state.doc).toBe(before);
    expect(editor.getJSON()).toEqual(json);
  }

  it('refuses a 50-cell open row dropped into a cell of a 2 × 2 table and leaves the document unchanged', () => {
    const editor = editorWith(TWO_BY_TWO);
    expectDropRefused(editor, { html: openRow(50, '4 4 []') }, positionOf(editor, 'a') + 1, { rows: 2, columns: 52, cells: 104 });
  });

  it('refuses an open row that a drop adds to a 500-row table', () => {
    const editor = editorWith(TALL);
    expectDropRefused(editor, { html: openRow(1, '1 1 []') }, positionOf(editor, 'bottom') + 1, { rows: 501, columns: 1, cells: 501 });
  });

  it('refuses the open row pasted over a selection from inside a cell to the paragraph after the table', () => {
    const editor = editorWith(`${TWO_BY_TWO}<p>p</p>`);
    const selection = TextSelection.create(editor.state.doc, positionOf(editor, 'a') + 1, positionOf(editor, 'p') + 1);
    editor.view.dispatch(editor.state.tr.setSelection(selection));
    expectRefused(editor, { html: openRow(50, '4 4 []') }, { rows: 1, columns: 51, cells: 51 });
  });

  it('lets a paste or drop through that changes no table, or none over the limits', () => {
    const beside = editorWith(`${TWO_BY_TWO}<p>p</p>`);
    expect(drop(beside, { text: 'dropped' }, positionOf(beside, 'p') + 1)).toBe(true);
    expect(findAll(beside.getJSON(), 'paragraph').at(-1)?.content).toEqual([{ type: 'text', text: 'pdropped' }]);
    // A drop with neither text nor HTML — a file — is left to the next handler and the browser (W12).
    expect(drop(beside, {}, positionOf(beside, 'pdropped') + 1)).toBe(false);
    // Text into a cell of a table at the row limit changes the table, but keeps it inside the limits.
    const tall = editorWith(TALL);
    expect(drop(tall, { text: 'more' }, positionOf(tall, 'bottom') + 6)).toBe(true);
    expect(findAll(tall.getJSON(), 'tableRow')).toHaveLength(500);
    expect(JSON.stringify(tall.getJSON())).toContain('"bottommore"');
    const pasted = editorWith(TALL);
    cursorAt(pasted, 'bottom');
    expect(paste(pasted, { html: '<p>pasted</p>', text: 'pasted' })).toBe(true);
    expect(JSON.stringify(pasted.getJSON())).toContain('"pastedbottom"');
    // An open row that keeps the table inside the limits is merged as ProseMirror merges it.
    const narrow = editorWith(TWO_BY_TWO);
    expect(drop(narrow, { html: openRow(3, '4 4 []') }, positionOf(narrow, 'a') + 1)).toBe(true);
    expect(tables(narrow.getJSON())[0]?.map((row) => row.length)).toEqual([5, 5]);
    expect(refusals).toEqual([]);
  });
});

describe('wiki paste — two tables joined by a paste over a selection (W11 review c3 I2)', () => {
  /** A one-column table of `rows` rows whose cells read `name1` … `nameN`. */
  const column = (name: string, rows: number) =>
    `<table><tbody>${Array.from({ length: rows }, (_, row) => `<tr><td><p>${name}${row + 1}</p></td></tr>`).join('')}</tbody></table>`;

  /** Selects from inside the last cell of table A to inside the first cell of table B (across the paragraph between). */
  function selectAcross(editor: Editor, rows: number): void {
    const from = positionOf(editor, `a${rows}`) + 1;
    const to = positionOf(editor, 'b1') + 1;
    editor.view.dispatch(editor.state.tr.setSelection(TextSelection.create(editor.state.doc, from, to)));
  }

  it('300 + 300 rows: the paste would merge them into 599 rows — refused, the document unchanged', () => {
    const editor = editorWith(`${column('a', 300)}<p>between</p>${column('b', 300)}`);
    selectAcross(editor, 300);
    expectRefused(editor, { text: 'x' }, { rows: 599, columns: 1, cells: 599 });
    expect(findAll(editor.getJSON(), 'table')).toHaveLength(2);
  });

  it('200 + 200 rows: the merged table of 399 rows is inside the limits — the paste goes in', () => {
    const editor = editorWith(`${column('a', 200)}<p>between</p>${column('b', 200)}`);
    selectAcross(editor, 200);
    expect(paste(editor, { text: 'x' })).toBe(true);
    expect(refusals).toEqual([]);
    const merged = findAll(editor.getJSON(), 'table');
    expect(merged).toHaveLength(1);
    expect(findAll(editor.getJSON(), 'tableRow')).toHaveLength(399);
    // The cell where the selection started keeps its "a", gets the "x" and the rest of b1 ("1").
    expect(JSON.stringify(editor.getJSON())).toContain('"ax1"');
  });

  it('a move-drag of text across a full table (500 rows) passes: the table is untouched and stays inside the limits', () => {
    const tall = `<table><tbody>${'<tr><td><p>t</p></td></tr>'.repeat(500)}</tbody></table>`;
    const editor = editorWith(`<p>drag me</p>${tall}<p>target</p>`);
    const from = positionOf(editor, 'drag me');
    editor.view.dispatch(editor.state.tr.setSelection(TextSelection.create(editor.state.doc, from, from + 4)));
    // ProseMirror's own drag of the selection, as a move (not a copy): the source goes, the slice lands at the target.
    (editor.view as unknown as { dragging: { slice: unknown; move: boolean } }).dragging = {
      slice: editor.state.selection.content(),
      move: true,
    };
    expect(drop(editor, { text: 'drag', html: '<p>drag</p>' }, positionOf(editor, 'target') + 6)).toBe(true);
    expect(refusals).toEqual([]);
    const paragraphs = findAll(editor.getJSON(), 'paragraph');
    expect(paragraphs[0]?.content).toEqual([{ type: 'text', text: ' me' }]);
    expect(paragraphs.at(-1)?.content).toEqual([{ type: 'text', text: 'targetdrag' }]);
    expect(findAll(editor.getJSON(), 'tableRow')).toHaveLength(500);
  });
});

describe("TipTap Link's linkOnPaste and autolink never make a refused link (W11 review c2 I4)", () => {
  /** Every link mark of the document with its text. */
  function links(editor: Editor): { href: unknown; text: string | undefined }[] {
    const found: { href: unknown; text: string | undefined }[] = [];
    walk(editor.getJSON(), (node) => {
      for (const mark of node.marks ?? []) {
        if (mark.type === 'link') {
          found.push({ href: mark.attrs?.['href'], text: node.text });
        }
      }
    });
    return found;
  }

  function typed(text: string): Editor {
    const editor = editorWith('<p></p>');
    cursorAtEnd(editor);
    typeInto(editor, text);
    return editor;
  }

  it('a javascript: URL pasted over a selection makes no link; an https one does', () => {
    for (const address of ['javascript:alert(1)', 'JavaScript:alert(document.cookie)', 'javascript://example.com/%0Aalert(1)', 'data:text/html,<b>x</b>']) {
      const editor = editorWith('<p>클릭</p>');
      editor.commands.selectAll();
      expect(paste(editor, { text: address })).toBe(true);
      expect(links(editor).filter((link) => !isAllowedHref(link.href as string)), address).toEqual([]);
      expect(JSON.stringify(editor.getJSON()), address).not.toMatch(/"href":"(?:javascript|data):/i);
    }
    const allowed = editorWith('<p>클릭</p>');
    allowed.commands.selectAll();
    expect(paste(allowed, { text: 'https://example.com/a' })).toBe(true);
    expect(links(allowed)).toEqual([{ href: 'https://example.com/a', text: '클릭' }]);
  });

  it('a typed javascript: "autolink" makes no link, whatever linkify finds in it', () => {
    for (const text of ['javascript:alert(1) ', 'javascript://example.com/%0Aalert(1) ', 'vbscript:msgbox(1) ']) {
      const editor = typed(text);
      expect(links(editor).filter((link) => !isAllowedHref(link.href as string)), text).toEqual([]);
      expect(JSON.stringify(editor.getJSON()), text).not.toMatch(/"href":"(?:java|vb)script:/i);
    }
  });

  it('a typed or pasted www. address becomes an https link — allowed', () => {
    const editor = typed('www.example.com ');
    expect(links(editor)).toEqual([{ href: 'https://www.example.com', text: 'www.example.com' }]);
    expect(isAllowedHref('https://www.example.com')).toBe(true);
    const pastedOver = editorWith('<p>사이트</p>');
    pastedOver.commands.selectAll();
    expect(paste(pastedOver, { text: 'www.example.org' })).toBe(true);
    expect(links(pastedOver)).toEqual([{ href: 'https://www.example.org', text: '사이트' }]);
    // HTML whose href is a bare www. address (no scheme) is still dropped by the paste's url-policy check: its text stays.
    const html = editorWith('<p></p>');
    expect(paste(html, { html: '<p><a href="www.example.net">사이트</a></p>', text: '사이트' })).toBe(true);
    expect(links(html)).toEqual([]);
    expect(html.getText()).toBe('사이트');
  });
});

describe('wiki paste — undo (W11 review R5)', () => {
  it('undoes a TSV table paste in one step', () => {
    const editor = editorWith('<p>hello</p>');
    const before = editor.getJSON();
    const depth = undoDepth(editor.state) as number; // prosemirror-history types it as any
    expect(paste(editor, { text: 'a\tb\r\nc\td\r\n' })).toBe(true);
    expect(findAll(editor.getJSON(), 'table')).toHaveLength(1);
    expect(undoDepth(editor.state)).toBe(depth + 1);
    expect(editor.commands.undo()).toBe(true);
    expect(editor.getJSON()).toEqual(before);
  });

  it('undoes a paste inside a table — overwritten cells, grown rows and columns — in one step', () => {
    const editor = editorWith(TWO_BY_TWO);
    cursorAt(editor, 'd');
    const before = editor.getJSON();
    const depth = undoDepth(editor.state) as number; // prosemirror-history types it as any
    expect(paste(editor, { text: '1\t2\r\n3\t4\r\n' })).toBe(true);
    expect(tables(editor.getJSON())[0]).toHaveLength(3);
    expect(undoDepth(editor.state)).toBe(depth + 1);
    expect(editor.commands.undo()).toBe(true);
    expect(editor.getJSON()).toEqual(before);
  });
});

describe('wiki paste — attributes from a data-pm-slice marker (W11 review R3)', () => {
  /** A `data-pm-slice` value: open start and end 0, then the context nodes as ProseMirror writes them. */
  const sliceMarker = (context: unknown[]) => `0 0 ${JSON.stringify(context).replace(/"/g, '&quot;')}`;

  it("brings a context code block's language into range — the review's probe", () => {
    const probe = pasted(
      { html: '<span data-pm-slice="0 0 [&quot;codeBlock&quot;,{&quot;language&quot;:&quot;EVIL lang&quot;}]">zz</span>', text: 'zz' },
      '<p>hello</p>',
    );
    expect(findAll(probe.getJSON(), 'codeBlock')).toEqual([
      { type: 'codeBlock', attrs: { language: null }, content: [{ type: 'text', text: 'zzhello' }] },
    ]);
    const upper = pasted({ html: `<span data-pm-slice="${sliceMarker(['codeBlock', { language: 'JSON' }])}">zz</span>`, text: 'zz' }, '<p>hello</p>');
    expect(findAll(upper.getJSON(), 'codeBlock')[0]?.attrs).toEqual({ language: 'json' });
  });

  it('brings a context heading level and ordered list start and type into range', () => {
    const heading = pasted({ html: `<span data-pm-slice="${sliceMarker(['heading', { level: 9 }])}">zz</span>`, text: 'zz' }, '<p>hello</p>');
    expect(findAll(heading.getJSON(), 'heading').map((node) => node.attrs)).toEqual([{ level: 6 }]);
    const list = pasted(
      { html: `<p data-pm-slice="${sliceMarker(['orderedList', { start: -5, type: 'x' }, 'listItem', null])}">zz</p>`, text: 'zz' },
      '<p>hello</p>',
    );
    expect(findAll(list.getJSON(), 'orderedList').map((node) => node.attrs)).toEqual([{ start: 0, type: null }]);
  });

  it('brings context table cell attributes into range in the slice the paste handlers get', () => {
    // ProseMirror's fitting unwraps an open context cell, so the slice itself is checked: a handler of the view's own
    // props runs before the plugins and sees the slice after `transformPasted`.
    const slices: Slice[] = [];
    const editor = new Editor({
      element: document.createElement('div'),
      extensions: wikiExtensions({ onPasteRefused: (refusal) => refusals.push(refusal) }),
      content: '<p>hello</p>',
      editorProps: {
        handlePaste: (_view, _event, slice) => {
          slices.push(slice);
          return false;
        },
      },
    });
    editors.push(editor);
    const cell = { colspan: 60, rowspan: 0, colwidth: [5] };
    expect(paste(editor, { html: `<p data-pm-slice="${sliceMarker(['table', null, 'tableRow', null, 'tableCell', cell])}">zz</p>`, text: 'zz' })).toBe(
      true,
    );
    const cells: PmNode[] = [];
    slices[0]?.content.descendants((node) => {
      if (node.type.name === 'tableCell') {
        cells.push(node);
      }
    });
    expect(cells.map((node) => node.attrs)).toEqual([{ colspan: 50, rowspan: 1, colwidth: null }]);
    // In range, the one-cell table is within FR-355 — a 60-column cell would have been refused as 60 columns wide.
    expect(refusals).toEqual([]);
    expectInAllowlistRanges(editor.getJSON());
  });
});
