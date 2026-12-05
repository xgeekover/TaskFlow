import { type AnyExtension, type Extensions, flattenExtensions, getSchema, type JSONContent, Mark, Node } from '@tiptap/core';
import { MarkdownManager } from '@tiptap/markdown';
import { type Node as PmNode, type ParseRule, type Schema, Slice, type TagParseRule } from '@tiptap/pm/model';

import { isAllowedHref, isAllowedImageSrc } from '../../url-policy';
import { MAX_REQUEST_BYTES } from '../document-size';
import { cellSpan, MAX_COLSPAN, MAX_ROWSPAN } from '../normalise';
import { normalisedSlice } from '../paste/pasted-attributes';
import { hasNestedTable, wikiExtensions } from '../wiki-schema';

/**
 * The Markdown source view of the wiki editor (card W13, ADR-013 §3.10a, D-126): the page is stored as TipTap JSON only
 * (D-124). Markdown is a client-side view of it, written and read by `@tiptap/markdown` (its tokenizer is `marked`) with
 * the wiki's own extensions, so the Markdown rules of every node and mark are the ones of the shared schema.
 *
 * - **Rich text → Markdown** ({@link docToMarkdown}): GitHub-flavoured Markdown cannot hold everything the schema can
 *   ({@link markdownLosses}). The editor shows a flattening warning first; the text is then made from the flattened
 *   document ({@link flattenForMarkdown}): merged cells are split (the content stays in the first cell, the others are
 *   empty), underline is removed, and an ordered list keeps its numbers but loses a letter or Roman numbering style.
 *   Table cells holding something other than one paragraph or one image, and header cells outside the first row, are
 *   flattened by the serialiser itself (blocks joined with line breaks, every header cell outside the first row a plain
 *   cell, an empty header row for a table without one) — they are named in the warning as well.
 * - **Markdown → rich text** ({@link markdownToDoc}): what `marked` reads is brought into the §3.5 ranges like a paste
 *   (W11): images written inside a line become blocks (the schema's images are blocks), then every node and mark goes
 *   through `normalisedSlice` — the §3.5 re-normaliser of the paste — so a fence's info string is lower-cased or null
 *   (`JSON` → `json`, `c_cpp` → null), a link's `target`/`rel`/`class` are the fixed values, `alt`/`title` are cut at
 *   500 code points, and a link whose `href` or an image whose `src` `url-policy` refuses (`javascript:`, an outside
 *   image) is dropped — the link's text stays. HTML written in the Markdown is read by the schema's own parse rules in a
 *   detached document that `@tiptap/markdown` parses it into (never the page) and normalised the same way.
 * - **Escapes** (W13 review R1, R2): the serialiser of `@tiptap/markdown` writes some content that reads back as other
 *   content; the converter's own Markdown rules ({@link serialiserExtensions}) write it so that it comes back as it was:
 *   a code block's fence is longer than any backtick run in it; paragraph lines that start like a block (`# `, `- `,
 *   `+ `, `1. `, `---`, `===`, a table delimiter row, leading spaces) are escaped; a heading's trailing `#` run and its
 *   leading spaces too, and an empty heading keeps its `#`s; image `alt` escapes `\`, `[`, `]` and `` ` ``, its `title`
 *   `\` and `"`; a link or image address with a space, `<`, `>` or an unbalanced parenthesis is written so that it reads
 *   back whole. A hard line break inside a heading cannot be written at all: it is a loss ({@link markdownLosses}) and is
 *   flattened to a space.
 * - **Bounds** (R3, {@link checkMarkdownBounds}): before the document is built, a text larger than the 1 MiB save
 *   limit, a list or quote nesting deeper than {@link MAX_MARKDOWN_NESTING} (both before `marked` reads the text) and
 *   more than {@link MAX_MARKDOWN_HTML_TAGS} HTML tags (counted in `marked`'s own tokens — W14, W13 review F1) are
 *   refused with a {@link MarkdownConversionError} — `marked` recurses per nesting level and `@tiptap/markdown` scans
 *   the rest of a paragraph for every unclosed inline HTML tag (ADR-013 §3.10a known limitations). A converted document
 *   deeper than FR-355's 32 node levels (nesting written in HTML) is refused too (F5).
 */

/** What GitHub-flavoured Markdown cannot hold, counted per kind (each count is a number of nodes or marks). */
export interface MarkdownLosses {
  /** Table cells with `colspan` or `rowspan` over 1. */
  mergedCells: number;
  /** Text with the underline mark (Markdown has no underline). */
  underline: number;
  /** Ordered lists numbered with letters or Roman numerals, or starting at 0. */
  listStyle: number;
  /** Table cells that hold more than one block, or a block other than a paragraph or an image. */
  cellContent: number;
  /** Tables whose header cells are not exactly their first row. */
  headerLayout: number;
  /** Hard line breaks inside a heading (an ATX heading is one line — the break becomes a space). */
  headingBreak: number;
}

export type MarkdownLossKind = keyof MarkdownLosses;

export const MARKDOWN_LOSS_KINDS: readonly MarkdownLossKind[] = [
  'mergedCells',
  'underline',
  'listStyle',
  'cellContent',
  'headerLayout',
  'headingBreak',
];

/**
 * The deepest list or quote nesting a Markdown text may have (FR-355's node depth limit, 32): deeper nesting can never
 * be saved, and `marked` recurses — and copies the rest of the text — once per level.
 */
export const MAX_MARKDOWN_NESTING = 32;

/**
 * The most HTML tags a Markdown text may hold, as `marked` reads it: every inline HTML token (a tag, a comment) counts
 * one, an HTML block counts its tags (`<name`, `</name`); code — fenced, indented or a code span — holds none.
 * `@tiptap/markdown` 3.35.1 scans the rest of the paragraph for the closing tag of every inline opening tag and parses
 * every inline tag in a detached document of its own, so the cost grows with tags × paragraph length. 500 lets a page
 * with an HTML table of a few hundred cells convert and keeps the worst case — 500 unclosed tags in one long paragraph
 * — to about a second in jsdom (measured in the tests; the bound is a count, not a time).
 */
export const MAX_MARKDOWN_HTML_TAGS = 500;

/** FR-355's ProseMirror node depth limit (`doc` = 1 down to `text`): a deeper document can never be saved. */
export const MAX_DOCUMENT_DEPTH = 32;

export type MarkdownConversionFailure = 'nestedTable' | 'invalid' | 'tooLarge' | 'tooDeep' | 'tooManyTags';

/** Why a Markdown text could not become a document — the editor stays in the Markdown view and says so. */
export class MarkdownConversionError extends Error {
  readonly reason: MarkdownConversionFailure;

  constructor(reason: MarkdownConversionFailure) {
    super(`markdown conversion failed: ${reason}`);
    this.name = 'MarkdownConversionError';
    this.reason = reason;
  }
}

export interface MarkdownDocument {
  /** The document, every attribute in the §3.5 ranges. */
  doc: JSONContent;
  /**
   * Links and images left out because `url-policy` refuses their address (a refused link's text stays): one per link
   * (a run of text with the same refused link, whatever other marks split it) and per image, written in Markdown or
   * in HTML.
   */
  refused: number;
}

/** Links and images the schema's HTML parse rules refused during the current {@link markdownToDoc}. */
let htmlRefused = 0;

/**
 * The link's or image's HTML parse rules, counting what they refuse (`getAttrs` → false: an address `url-policy`
 * refuses). What they accept and refuse is unchanged — only the parse manager's copy counts (W13 review R4).
 */
function countingHtmlRefusals(extension: AnyExtension): AnyExtension {
  const wrap = <R extends ParseRule>(rules: readonly R[] | undefined): R[] =>
    (rules ?? []).map((rule): R => {
      if (!('tag' in rule) || typeof rule.tag !== 'string' || !rule.getAttrs) {
        return rule;
      }
      const getAttrs = rule.getAttrs;
      const counted: TagParseRule = {
        ...rule,
        getAttrs: (node: HTMLElement) => {
          const attrs = getAttrs(node);
          if (attrs === false) {
            htmlRefused++;
          }
          return attrs;
        },
      };
      return counted as R;
    });
  if (extension instanceof Mark) {
    return extension.extend({
      parseHTML() {
        return wrap(this.parent?.() ?? undefined);
      },
    });
  }
  if (extension instanceof Node) {
    return extension.extend({
      parseHTML() {
        return wrap(this.parent?.() ?? undefined);
      },
    });
  }
  return extension;
}

/**
 * The image's alt as written (`marked` gives the raw label, only `\[`/`\]` unescaped): a backslash before ASCII
 * punctuation is an escape (CommonMark), so `\\` is one backslash — what {@link escapeImageAlt} writes reads back.
 */
function unescapeMarkdown(text: string): string {
  return text.replace(/\\([!-/:-@[-`{-~])/g, '$1');
}

function parserExtensions(): Extensions {
  return wikiExtensions().map((extension) => {
    if (extension.name === 'link') {
      return countingHtmlRefusals(extension);
    }
    if (extension.name === 'image' && extension instanceof Node) {
      return countingHtmlRefusals(
        extension.extend({
          parseMarkdown(token, helpers) {
            return helpers.createNode('image', {
              src: token['href'] as unknown,
              title: token['title'] as unknown,
              alt: typeof token['text'] === 'string' ? unescapeMarkdown(token['text']) : null,
            });
          },
        }),
      );
    }
    return extension;
  });
}

const BLOCK_START: readonly [RegExp, string][] = [
  // ATX heading, bullet (`*` is escaped by the serialiser already), setext underline `=`
  [/^(?:#{1,6}|[-+])(?=[ \t]|$)|^=+[ \t]*$/, '\\'],
  // thematic break / setext underline `-` / table delimiter row: only `-`, `|`, `:` and blanks, with a `-`
  [/^(?=.*-)[-|:][-|: \t]*$/, '\\'],
];
const ORDERED_START = /^(\d{1,9})([.)])(?=[ \t]|$)/;

/** Leading blanks as character references (Markdown drops them, and four make an indented code block). */
function escapeLeadingBlanks(text: string): string {
  const blanks = /^[ \t]+/.exec(text)?.[0] ?? '';
  return blanks === '' ? text : blanks.replace(/ /g, '&#32;').replace(/\t/g, '&#9;') + text.slice(blanks.length);
}

/** A paragraph line that would start a block — a heading, a list, a rule, a code block — escaped (W13 review R2). */
export function escapeLineStart(line: string): string {
  const text = escapeLeadingBlanks(line);
  if (text !== line) {
    return text;
  }
  for (const [pattern, escape] of BLOCK_START) {
    if (pattern.test(line)) {
      return escape + line;
    }
  }
  return line.replace(ORDERED_START, '$1\\$2');
}

/** A fence longer than the longest backtick run of the code (at least three) — the code can never close it (R1). */
export function codeFence(code: string): string {
  let longest = 0;
  let run = 0;
  for (const character of code) {
    run = character === '`' ? run + 1 : 0;
    longest = Math.max(longest, run);
  }
  return '`'.repeat(Math.max(3, longest + 1));
}

function escapeImageAlt(alt: string): string {
  return alt.replace(/[\\[\]`]/g, '\\$&');
}

/**
 * A link destination that reads back as the same address: in angle brackets when it holds a blank (`<`, `>` and `\`
 * escaped), else with every parenthesis escaped (an unbalanced one would end it early) and a leading `<` escaped.
 */
export function linkDestination(address: string): string {
  if (/[\s]/.test(address)) {
    return `<${address.replace(/[\\<>]/g, '\\$&')}>`;
  }
  return address.replace(/[\\()]/g, '\\$&').replace(/^</, '\\<');
}

function serialiserExtensions(): Extensions {
  return flattenExtensions(wikiExtensions())
    .filter((extension) => extension.name !== 'starterKit')
    .map((extension): AnyExtension => {
      if (extension.name === 'codeBlock' && extension instanceof Node) {
        return extension.extend({
          renderMarkdown(node, helpers) {
            const language = typeof node.attrs?.['language'] === 'string' ? node.attrs['language'] : '';
            const code = node.content ? helpers.renderChildren(node.content) : '';
            const fence = codeFence(code);
            return `${fence}${language}\n${code}\n${fence}`;
          },
        });
      }
      if (extension.name === 'paragraph' && extension instanceof Node) {
        return extension.extend({
          renderMarkdown(node, helpers, context) {
            const markdown: string = this.parent?.(node, helpers, context) ?? '';
            return markdown.split('\n').map(escapeLineStart).join('\n');
          },
        });
      }
      if (extension.name === 'heading' && extension instanceof Node) {
        return extension.extend({
          renderMarkdown(node, helpers, context) {
            const level = Number(node.attrs?.['level']) || 1;
            const hashes = '#'.repeat(level);
            if (!node.content || node.content.length === 0) {
              return hashes;
            }
            const markdown: string = this.parent?.(node, helpers, context) ?? '';
            const text = escapeLeadingBlanks(markdown.slice(hashes.length + 1));
            // A trailing `#` run (also the whole text `#`) would be read as the closing sequence and dropped.
            return `${hashes} ${text}`.replace(/([ \t])(#+)([ \t]*)$/, '$1\\$2$3');
          },
        });
      }
      if (extension.name === 'image' && extension instanceof Node) {
        return extension.extend({
          renderMarkdown(node) {
            const text = (name: string): string => {
              const value: unknown = node.attrs?.[name];
              return typeof value === 'string' ? value : '';
            };
            const title = text('title');
            const titlePart = title === '' ? '' : ` "${title.replace(/[\\"]/g, '\\$&')}"`;
            return `![${escapeImageAlt(text('alt'))}](${linkDestination(text('src'))}${titlePart})`;
          },
        });
      }
      if (extension.name === 'link' && extension instanceof Mark) {
        return extension.extend({
          renderMarkdown(node, helpers) {
            const href = typeof node.attrs?.['href'] === 'string' ? node.attrs['href'] : '';
            return `[${helpers.renderChildren(node)}](${linkDestination(href)})`;
          },
        });
      }
      return extension;
    });
}

let parser: MarkdownManager | null = null;
let serialiser: MarkdownManager | null = null;
let schema: Schema | null = null;

/**
 * The converters of the page: the wiki's extensions are the same for every editor (`wiki-schema.ts`). Reading uses
 * them as they are (the HTML in a Markdown text is parsed with the schema's own rules), plus the image's alt unescape
 * and the refusal count; writing uses them with the converter's own Markdown rules (escapes — no schema involved).
 */
function markdownParser(): MarkdownManager {
  parser ??= new MarkdownManager({ extensions: parserExtensions(), indentation: { style: 'space', size: 2 } });
  return parser;
}

function markdownSerialiser(): MarkdownManager {
  serialiser ??= new MarkdownManager({ extensions: serialiserExtensions(), indentation: { style: 'space', size: 2 } });
  return serialiser;
}

function wikiSchema(): Schema {
  schema ??= getSchema(wikiExtensions());
  return schema;
}

function walk(node: JSONContent, visit: (node: JSONContent) => void): void {
  visit(node);
  node.content?.forEach((child) => walk(child, visit));
}

const isCell = (node: JSONContent) => node.type === 'tableCell' || node.type === 'tableHeader';

function isMerged(cell: JSONContent): boolean {
  return cellSpan(cell.attrs?.['colspan'], MAX_COLSPAN) > 1 || cellSpan(cell.attrs?.['rowspan'], MAX_ROWSPAN) > 1;
}

/** One paragraph, or one image: what a GFM cell can hold (a cell's image is written inline and lifted back). */
function isSimpleCell(cell: JSONContent): boolean {
  const content = cell.content ?? [];
  return content.length <= 1 && (content[0] === undefined || content[0].type === 'paragraph' || content[0].type === 'image');
}

/** GFM: the first row is the header row, and no other cell is a header. */
function hasGfmHeader(table: JSONContent): boolean {
  return (table.content ?? []).every((row, index) =>
    (row.content ?? []).every((cell) => (cell.type === 'tableHeader') === (index === 0)),
  );
}

function isStyledList(list: JSONContent): boolean {
  const type: unknown = list.attrs?.['type'];
  return (typeof type === 'string' && type !== '1') || list.attrs?.['start'] === 0;
}

/** What of `doc` GitHub-flavoured Markdown cannot hold — the editor warns before it flattens any of it. */
export function markdownLosses(doc: JSONContent): MarkdownLosses {
  const losses: MarkdownLosses = { mergedCells: 0, underline: 0, listStyle: 0, cellContent: 0, headerLayout: 0, headingBreak: 0 };
  walk(doc, (node) => {
    if (node.type === 'heading') {
      losses.headingBreak += (node.content ?? []).filter((inline) => inline.type === 'hardBreak').length;
    }
    if (isCell(node)) {
      losses.mergedCells += isMerged(node) ? 1 : 0;
      losses.cellContent += isSimpleCell(node) ? 0 : 1;
    } else if (node.type === 'table') {
      losses.headerLayout += hasGfmHeader(node) ? 0 : 1;
    } else if (node.type === 'orderedList') {
      losses.listStyle += isStyledList(node) ? 1 : 0;
    }
    losses.underline += node.marks?.some((mark) => mark.type === 'underline') ? 1 : 0;
  });
  return losses;
}

export function hasMarkdownLosses(losses: MarkdownLosses): boolean {
  return MARKDOWN_LOSS_KINDS.some((kind) => losses[kind] > 0);
}

function emptyCell(type: string | undefined): JSONContent {
  return { type, attrs: { colspan: 1, rowspan: 1, colwidth: null }, content: [{ type: 'paragraph' }] };
}

/** Every merged cell split into single cells: the content stays in the top-left cell, the cells it covered are empty. */
function splitMergedCells(table: JSONContent): JSONContent {
  const rows = table.content ?? [];
  const grid: JSONContent[][] = rows.map(() => []);
  rows.forEach((row, r) => {
    let column = 0;
    for (const cell of row.content ?? []) {
      while (grid[r]?.[column] !== undefined) {
        column++;
      }
      const colspan = cellSpan(cell.attrs?.['colspan'], MAX_COLSPAN);
      const rowspan = cellSpan(cell.attrs?.['rowspan'], MAX_ROWSPAN);
      for (let dr = 0; dr < rowspan && r + dr < rows.length; dr++) {
        for (let dc = 0; dc < colspan; dc++) {
          const origin = dr === 0 && dc === 0;
          grid[r + dr]![column + dc] = origin ? { ...cell, attrs: { ...cell.attrs, colspan: 1, rowspan: 1 } } : emptyCell(cell.type);
        }
      }
      column += colspan;
    }
  });
  const width = Math.max(0, ...grid.map((cells) => cells.length));
  return {
    ...table,
    content: rows.map((row, r) => ({
      ...row,
      content: Array.from({ length: width }, (_, c) => grid[r]?.[c] ?? emptyCell('tableCell')),
    })),
  };
}

function flattened(node: JSONContent): JSONContent {
  let out: JSONContent = node;
  if (node.marks?.some((mark) => mark.type === 'underline')) {
    const marks = node.marks.filter((mark) => mark.type !== 'underline');
    out = { ...out, marks: marks.length > 0 ? marks : undefined };
    if (out.marks === undefined) {
      delete out.marks;
    }
  }
  if (node.type === 'orderedList' && isStyledList(node)) {
    const start: unknown = node.attrs?.['start'];
    out = { ...out, attrs: { ...node.attrs, start: start === 0 ? 1 : start, type: null } };
  }
  if (node.type === 'heading' && node.content?.some((inline) => inline.type === 'hardBreak')) {
    const content = node.content.map((inline) =>
      inline.type === 'hardBreak' ? { type: 'text', text: ' ', ...(inline.marks ? { marks: inline.marks } : {}) } : inline,
    );
    out = { ...out, content };
  }
  if (out.content) {
    out = { ...out, content: out.content.map(flattened) };
  }
  if (out.type === 'table' && (out.content ?? []).some((row) => (row.content ?? []).some(isMerged))) {
    out = splitMergedCells(out);
  }
  return out;
}

/**
 * The document as Markdown can hold it: merged cells split, underline removed, list numbering styles dropped, a hard
 * line break in a heading made a space. What
 * the serialiser flattens itself (cell blocks, header layout) is left to it. A document without losses comes back
 * equal.
 */
export function flattenForMarkdown(doc: JSONContent): JSONContent {
  const flat = flattened(doc);
  // Text left side by side with the same marks (an underline removed between them) is joined, as the editor holds it.
  return flat === doc ? doc : (wikiSchema().nodeFromJSON(flat).toJSON() as JSONContent);
}

/**
 * The document as GitHub-flavoured Markdown (flattened first — {@link flattenForMarkdown}). Blank lines at the end go:
 * the editor keeps an empty paragraph after a last table, list or image (TipTap's trailing node), which would
 * otherwise end every such text with empty lines.
 */
export function docToMarkdown(doc: JSONContent): string {
  return markdownSerialiser().serialize(flattenForMarkdown(doc)).replace(/\n+$/, '');
}

function onlySpace(run: readonly JSONContent[]): boolean {
  return run.every((node) => node.type === 'hardBreak' || (node.type === 'text' && (node.text ?? '').trim() === ''));
}

/**
 * Images written inside a line (`text ![a](…) more`, a table cell, a list item) taken out of their paragraph or heading:
 * the schema's images are blocks. The text before and after stays in a block of the same type; a run of only spaces
 * between two images goes. A list item still starts with a paragraph.
 */
function liftImages(node: JSONContent): JSONContent {
  if (!node.content) {
    return node;
  }
  const content: JSONContent[] = [];
  for (const child of node.content.map(liftImages)) {
    if ((child.type !== 'paragraph' && child.type !== 'heading') || !child.content?.some((inline) => inline.type === 'image')) {
      content.push(child);
      continue;
    }
    let run: JSONContent[] = [];
    const flush = () => {
      if (run.length > 0 && !onlySpace(run)) {
        content.push({ ...child, content: run });
      }
      run = [];
    };
    for (const inline of child.content) {
      if (inline.type === 'image') {
        flush();
        content.push({ type: 'image', attrs: inline.attrs });
      } else {
        run.push(inline);
      }
    }
    flush();
  }
  if (node.type === 'listItem' && content[0]?.type !== 'paragraph') {
    content.unshift({ type: 'paragraph' });
  }
  return { ...node, content };
}

const NO_LINK = Symbol('no refused link');

/** The address of the refused link mark on an inline node, or {@link NO_LINK}. */
function refusedLink(node: JSONContent): string | null | typeof NO_LINK {
  for (const mark of node.marks ?? []) {
    const href = typeof mark.attrs?.['href'] === 'string' ? mark.attrs['href'] : null;
    if (mark.type === 'link' && !isAllowedHref(href)) {
      return href;
    }
  }
  return NO_LINK;
}

/**
 * Links and images written in Markdown that `url-policy` refuses — `normalisedSlice` drops them; the count is for the
 * notice. A link counts once for its run of inline nodes (`[**a** b](javascript:x)` is two text nodes, one link).
 */
function refusedAddresses(doc: JSONContent): number {
  let refused = 0;
  walk(doc, (node) => {
    if (node.type === 'image' && !isAllowedImageSrc(typeof node.attrs?.['src'] === 'string' ? node.attrs['src'] : null)) {
      refused++;
    }
    let previous: string | null | typeof NO_LINK = NO_LINK;
    for (const child of node.content ?? []) {
      const link = refusedLink(child);
      if (link !== NO_LINK && link !== previous) {
        refused++;
      }
      previous = link;
    }
  });
  return refused;
}

/** UTF-8 length of a text, without encoding it (a lone surrogate counts as U+FFFD, as `TextEncoder` writes it). */
export function utf8Length(text: string): number {
  let bytes = 0;
  for (let i = 0; i < text.length; i++) {
    const unit = text.charCodeAt(i);
    if (unit < 0x80) {
      bytes += 1;
    } else if (unit < 0x800) {
      bytes += 2;
    } else if (unit >= 0xd800 && unit <= 0xdbff && (text.charCodeAt(i + 1) & 0xfc00) === 0xdc00) {
      bytes += 4;
      i++;
    } else {
      bytes += 3;
    }
  }
  return bytes;
}

/** True when the Markdown text alone is already larger than a save may be — it is not converted at all (R3). */
export function markdownTooLarge(markdown: string): boolean {
  return utf8Length(markdown) > MAX_REQUEST_BYTES;
}

const THEMATIC_BREAK = /^[ \t]*([-*_])(?:[ \t]*\1){2,}[ \t]*$/;

/** Width of the list marker at `at` (`-`, `+`, `*`, `1.`, `1)` followed by a blank or the line end), else 0. */
function listMarkerWidth(line: string, at: number): number {
  let end = at;
  if ('-+*'.includes(line[at] ?? '\n')) {
    end = at + 1;
  } else {
    while (end < line.length && end - at < 9 && line[end]! >= '0' && line[end]! <= '9') {
      end++;
    }
    if (end === at || (line[end] !== '.' && line[end] !== ')')) {
      return 0;
    }
    end++;
  }
  return end === line.length || line[end] === ' ' || line[end] === '\t' ? end - at : 0;
}

/**
 * An upper bound of the list and quote nesting a line opens: its quote markers and list markers, plus one level per
 * two columns of blanks before the last of them (a nested list item is indented by at least two columns per level).
 * Only lines that open a container are measured — a line without one sits in containers earlier lines opened.
 */
function lineNesting(line: string): number {
  let at = 0;
  let columns = 0;
  let quotes = 0;
  let markers = 0;
  let measured = 0;
  for (;;) {
    while (line[at] === ' ' || line[at] === '\t') {
      columns += line[at] === '\t' ? 4 : 1;
      at++;
    }
    if (line[at] === '>') {
      quotes++;
      measured = columns;
      at++;
      continue;
    }
    if (markers === 0 && THEMATIC_BREAK.test(line.slice(at))) {
      break; // `- - -`, `* * *`: a rule, not lists
    }
    const width = listMarkerWidth(line, at);
    if (width === 0) {
      break;
    }
    markers++;
    measured = columns;
    at += width;
  }
  return quotes + markers === 0 ? 0 : quotes + markers + Math.floor(measured / 2);
}

// `[^\n]*`, not `.*`: a line separator (U+2028) is an ordinary character to `marked`, so an info string may hold one.
const FENCE = /^ {0,3}(`{3,}|~{3,})([^\n]*)$/;
const HTML_TAG = /<\/?[A-Za-z]/g;
/** A line that might open an HTML block, also inside quotes or list items: its first character after them is `<`. */
const HTML_BLOCK_START = /^(?:[ \t>]|[-+*][ \t]|\d{1,9}[.)][ \t])*</;

/** True when `line` closes a fence opened with `marker` — `marked` 17's rule: up to 3 spaces, the marker, then only `~`, `` ` `` and spaces. */
function closesFence(line: string, marker: string): boolean {
  const rest = line.replace(/^ {0,3}/, '');
  return rest.startsWith(marker) && /^[~`]* *$/.test(rest.slice(marker.length));
}

/** The text as `marked` splits it into lines: it reads a lone CR and a CRLF as a line break too. */
function markdownLines(markdown: string): string[] {
  return markdown.replace(/\r\n?/g, '\n').split('\n');
}

/**
 * The cheap, linear checks before `marked` reads a Markdown text (W13 review R3) — throws {@link MarkdownConversionError}:
 * - `tooLarge`: the text alone is larger than a save may be (1 MiB);
 * - `tooDeep`: a list or quote nesting deeper than {@link MAX_MARKDOWN_NESTING} (an upper bound, {@link lineNesting}).
 *   Lines inside a fenced code block are skipped only where this check follows the fences exactly as `marked` does
 *   (W14, W13 review F2): a fence opened at the very start of a line, outside every container, before any line that
 *   might open an HTML block (where a fence line is just text) and after no fence the check could not follow; it
 *   closes by `marked`'s own rule. Every other line is measured, code or not — the bound stays sound.
 */
function checkMarkdownLines(markdown: string): void {
  if (markdownTooLarge(markdown)) {
    throw new MarkdownConversionError('tooLarge');
  }
  /** The open fence's marker, and whether its lines are surely code for `marked`. */
  let fence: { marker: string; code: boolean } | null = null;
  /** Once a fence or an HTML block may be read differently by `marked`, no later fence is trusted. */
  let followed = true;
  for (const line of markdownLines(markdown)) {
    if (fence?.code) {
      if (closesFence(line, fence.marker)) {
        fence = null;
      }
      continue;
    }
    if (lineNesting(line) > MAX_MARKDOWN_NESTING) {
      throw new MarkdownConversionError('tooDeep');
    }
    if (fence !== null) {
      if (closesFence(line, fence.marker)) {
        fence = null;
      }
      continue;
    }
    if (HTML_BLOCK_START.test(line)) {
      followed = false;
    }
    const match = FENCE.exec(line);
    if (match && !(match[1]![0] === '`' && match[2]!.includes('`'))) {
      const code: boolean = followed && line.startsWith(match[1]!);
      followed = code;
      fence = { marker: match[1]!, code };
    }
  }
}

/** The HTML tags of a text as `marked` reads it ({@link MAX_MARKDOWN_HTML_TAGS}): one per inline HTML token, the tags of each HTML block. */
function htmlTagCount(tokens: readonly unknown[]): number {
  let tags = 0;
  const stack: unknown[] = [...tokens];
  while (stack.length > 0) {
    const item = stack.pop();
    if (Array.isArray(item)) {
      stack.push(...(item as unknown[]));
      continue;
    }
    if (typeof item !== 'object' || item === null) {
      continue;
    }
    const token = item as { type?: unknown; block?: unknown; raw?: unknown; tokens?: unknown; items?: unknown; header?: unknown; rows?: unknown };
    if (token.type === 'html') {
      tags += token.block === true && typeof token.raw === 'string' ? (token.raw.match(HTML_TAG)?.length ?? 0) : 1;
    }
    for (const children of [token.tokens, token.items, token.header, token.rows]) {
      if (Array.isArray(children)) {
        stack.push(children);
      }
    }
  }
  return tags;
}

/**
 * The bounds of a Markdown text before it becomes a document — throws {@link MarkdownConversionError}: the line checks
 * first (`tooLarge`, `tooDeep` — before `marked` reads anything), then `tooManyTags` when `marked`'s tokens of the text
 * hold more than {@link MAX_MARKDOWN_HTML_TAGS} HTML tags. Counting `marked`'s tokens — linear, and the tokenizer
 * `@tiptap/markdown` itself uses — leaves no way past the count: an earlier line-based count skipped what it took for a
 * fence, and a fence line inside an HTML block is not one (W13 review F1).
 */
export function checkMarkdownBounds(markdown: string): void {
  checkMarkdownLines(markdown);
  if (htmlTagCount(markdownParser().instance.lexer(markdown)) > MAX_MARKDOWN_HTML_TAGS) {
    throw new MarkdownConversionError('tooManyTags');
  }
}

/** The ProseMirror node depth of a document, `doc` = 1 down to `text` (FR-355). */
function documentDepth(doc: PmNode): number {
  let deepest = 0;
  const stack: [PmNode, number][] = [[doc, 1]];
  while (stack.length > 0) {
    const [node, depth] = stack.pop()!;
    deepest = Math.max(deepest, depth);
    node.forEach((child) => stack.push([child, depth + 1]));
  }
  return deepest;
}

/**
 * The Markdown as a wiki document, every attribute in the §3.5 ranges and every link and image address allowed by
 * `url-policy` (the rest dropped and counted). Throws {@link MarkdownConversionError} — and nothing else — when no
 * valid document comes out: the text is over a bound ({@link checkMarkdownBounds}), holds a table inside a table (only
 * possible through HTML), or anything else fails on the way (`invalid` — W13 review R6).
 */
export function markdownToDoc(markdown: string, target: Schema = wikiSchema()): MarkdownDocument {
  checkMarkdownBounds(markdown);
  try {
    htmlRefused = 0;
    const parsed = liftImages(markdownParser().parse(markdown));
    const refused = refusedAddresses(parsed) + htmlRefused;
    const raw = target.nodeFromJSON({ ...parsed, content: parsed.content ?? [] });
    const { content } = normalisedSlice(new Slice(raw.content, 0, 0));
    const doc = target.topNodeType.validContent(content) ? target.topNodeType.create(null, content) : target.topNodeType.createAndFill(null, content);
    if (doc === null) {
      throw new MarkdownConversionError('invalid');
    }
    doc.check();
    if (documentDepth(doc) > MAX_DOCUMENT_DEPTH) {
      throw new MarkdownConversionError('tooDeep'); // nesting written in HTML (W13 review F5)
    }
    if (hasNestedTable(doc)) {
      throw new MarkdownConversionError('nestedTable');
    }
    return { doc: doc.toJSON() as JSONContent, refused };
  } catch (error) {
    throw error instanceof MarkdownConversionError ? error : new MarkdownConversionError('invalid');
  } finally {
    htmlRefused = 0;
  }
}
