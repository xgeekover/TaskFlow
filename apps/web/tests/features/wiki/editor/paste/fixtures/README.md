# Wiki paste clipboard fixtures (card W11, AC-372)

Hand-written clipboard contents for the wiki paste tests. They are **not** captured from a real Excel or browser.
Each file was written from the published format descriptions and the behaviour listed below. The real Excel
(Windows, macOS), Google Sheets and LibreOffice clipboards are checked by a person in W14 (ADR-013 §1, §8).

The files are read byte for byte by `tests/support/wiki-paste.ts`. They are pasted through ProseMirror's real paste
handler in `wiki-paste.test.ts` and `schema-drift.test.ts`, and their `getJSON()` documents are in the shared fixture
`apps/api/src/test/resources/wiki/schema-drift-fixture.json` (`pasted-excel-html`, `pasted-excel-tsv`,
`pasted-web-page-link`).

| File | Clipboard flavour | What it is |
|---|---|---|
| `excel-range.html` | `text/html` | Excel's HTML for a 4 × 3 range with a two-column header, a two-row merge and a two-column merge |
| `excel-range.txt` | `text/plain` | Excel's tab-separated text for the same range (CRLF line ends, kept as bytes — no `.gitattributes` rule changes them) |
| `web-page-link.html` | `text/html` | A browser's copy of one paragraph of a web page with one link |
| `web-page-link.txt` | `text/plain` | The same paragraph as plain text |

## Where each quirk comes from

### `excel-range.html`

- **CF_HTML and the `<!--StartFragment-->` / `<!--EndFragment-->` comments.** These come from the Windows "HTML
  Format" clipboard format (Microsoft Learn, *HTML Clipboard Format*,
  <https://learn.microsoft.com/windows/win32/dataxchg/html-clipboard-format>). Its header (`Version:0.9`,
  `StartHTML:` …) is not in the file, because browsers drop it before `clipboardData.getData('text/html')` returns
  the HTML. The comments stay. Excel puts the fragment start inside the `<table>`, before the `<col>` elements.
- **`<html xmlns:v xmlns:o xmlns:x>`, `<meta name=ProgId content=Excel.Sheet>`, `<meta name=Generator>` and the
  `<link rel=File-List href="file:///…/msohtmlclip1/…">` elements.** These follow the Office HTML format described in
  Microsoft's *Office HTML and XML Reference* (Office 2000 and later): the `urn:schemas-microsoft-com:office:*`
  namespaces, and a temporary `msohtmlclip` folder for the clipboard's companion files.
- **`<style><!-- … --></style>` with `mso-*` properties and `.xl65`-style classes.** Excel's HTML puts every cell
  format in a style sheet wrapped in a comment, and refers to it with `class=xlNN` on the cells (*Office HTML and XML
  Reference*, the `mso-` CSS extensions). `br {mso-data-placement:same-cell;}` is how that format keeps a `<br>`
  inside one cell.
- **Unquoted and single-quoted attributes, and a `style` value broken over two lines.** Excel's HTML writer leaves
  simple values unquoted (`colspan=2`, `class=xl65`) and puts `style` in single quotes. It also wraps long lines,
  even inside an attribute value. The HTML parser accepts all of this, so the cleaner must too.
- **`<col width=96 span=2>` and `<td … width=96>` (follow-up R15).** Excel writes the column widths in pixels on
  `<col>`, and repeats them as `width` on cells (which cells carry it was not verified, so the fixture puts it on
  several). The schema keeps no width: `colwidth` comes out null.
- **`colspan` / `rowspan`.** A merged range is one cell with `colspan`/`rowspan`, and the cells it covers are left
  out. This is standard HTML table markup, and it is how Excel writes merges.
- **`<th>` in the first row — not Excel's behaviour.** Excel writes every cell as `<td>`, the header row included.
  The first row uses `<th>` anyway, because AC-372 asks the Excel fixture to cover header cells, and web-page tables
  and other spreadsheet apps do produce `<th>`.
- **`x:num="1200"`, `x:fmla="=SUM(B2:B3)"`.** Attributes in the Excel namespace: the cell's raw number and its
  formula (*Office HTML and XML Reference*). The cell text is the displayed value (`1,200`).
- **`<font class="font6">`.** A run of differently formatted text inside a cell (here, red bold "기"). This is how
  Excel's HTML export writes partly formatted cell text. The `<font>` wrapper goes and its text stays.
- **`&quot;` in a cell.** An ordinary HTML entity for a quote inside a cell.
- **CRLF line ends.** Windows clipboard text. They make no difference to the HTML.

Not modelled, and left for W14's check with a person: the
`<![if supportMisalignedColumns]>` sizing row that Excel's "Save as Web Page" output has. Whether the clipboard also
carries it was not verified. If it does, the cleaner removes the `<![if …]>` markers but keeps the hidden row.

### `excel-range.txt`

- **Tab between cells, CRLF after every row, the last row included.** This is Excel's text clipboard flavour
  (`CF_UNICODETEXT` on Windows). It is the IANA `text/tab-separated-values` layout, except for the quoting below.
- **Quoting.** A cell that holds a line break is written in double quotes, and the quotes inside it are doubled
  (`"따옴표 ""인용""` + LF + `다음 줄"`). These are RFC 4180's quoting rules (<https://www.rfc-editor.org/rfc/rfc4180>),
  with a tab instead of the comma. The line break inside the cell is a lone LF, because Excel stores Alt+Enter as
  LF (character 10), while the row ends are CRLF.
- **Merged cells.** In text, the value is in the merge's first cell and the cells it covers are empty, so the text
  has no merge information: `분기·월\t\t비고`, `\t3,400\t…`, `합계\t4,600\t`.
- **Ambiguity, as in Excel's own text import.** A cell whose whole value is in quotes and has no line break
  (`"x"`) reads as `x`.

### `web-page-link.html` / `web-page-link.txt`

- **`<html><body><!--StartFragment-->…<!--EndFragment--></body></html>`.** This is the shape Chromium gives
  `getData('text/html')` on Windows (the CF_HTML fragment, as above). On macOS the same copy starts with
  `<meta charset='utf-8'>` instead. Both shapes go through the same cleaner.
- **Inline `style` on every element** (`color: rgb(…); font-family: …`). Blink copies a selection with the
  computed styles written inline (Chromium's styled markup serializer), so that the paste looks the same elsewhere.
- **The link carries `rel="nofollow ugc"`, `target="_self"`, `class="external-link text-primary"`, `title` and
  `style`.** This is the AC-372 case: none of it is read. The stored link has the fixed `target="_blank"`,
  `rel="noopener noreferrer nofollow"`, `class: null`, and no `title` (ADR-013 §3.5).
