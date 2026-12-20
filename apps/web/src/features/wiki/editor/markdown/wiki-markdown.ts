import {
  type AnyExtension,
  type Extensions,
  flattenExtensions,
  getExtensionField,
  getSchema,
  type JSONContent,
  Mark,
  type MarkdownLexerConfiguration,
  type MarkdownTokenizer,
  Node,
} from '@tiptap/core';
import { preprocessTablePipes } from '@tiptap/extension-table';
import { MarkdownManager } from '@tiptap/markdown';
import { type Node as PmNode, type ParseRule, type Schema, Slice, type TagParseRule } from '@tiptap/pm/model';
import { Lexer, type marked, Marked, type Token, type Tokenizer, type Tokens, type TokensList } from 'marked';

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
 *   detached document that `@tiptap/markdown` parses it into (never the page) and normalised the same way. A table the
 *   table extension reads itself (a code span holding a `|`) ends at its own last line: the line after it is a block of
 *   its own, as plain `marked` reads it after a table (D-144, {@link countedTableLines}).
 * - **Escapes** (W13 review R1, R2): the serialiser of `@tiptap/markdown` writes some content that reads back as other
 *   content; the converter's own Markdown rules ({@link serialiserExtensions}) write it so that it comes back as it was:
 *   a code block's fence is longer than any backtick run in it; paragraph lines that start like a block (`# `, `- `,
 *   `+ `, `1. `, `---`, `===`, a table delimiter row, leading spaces) are escaped; a heading's trailing `#` run and its
 *   leading spaces too, and an empty heading keeps its `#`s; image `alt` escapes `\`, `[`, `]` and `` ` ``, its `title`
 *   `\` and `"`; a link or image address with a space, `<`, `>` or an unbalanced parenthesis is written so that it reads
 *   back whole. A hard line break inside a heading cannot be written at all: it is a loss ({@link markdownLosses}) and is
 *   flattened to a space.
 * - **Bounds** (R3, {@link checkMarkdownBounds}): before the document is built, a text larger than the 1 MiB save
 *   limit, a list or quote nesting deeper than {@link MAX_MARKDOWN_NESTING} (both before `marked` reads the text), a
 *   paragraph whose `\` `` ` `` `<` `[` characters × length exceed {@link MAX_MARKDOWN_MASKING_COST} (after `marked`'s
 *   block pass, before it reads any text inline — F-FU02-1) and more than {@link MAX_MARKDOWN_HTML_TAGS} HTML tags
 *   (counted in `marked`'s own tokens — W14, W13 review F1) are refused with a {@link MarkdownConversionError} —
 *   `marked` recurses per nesting level and copies a paragraph once per such character before reading it, and
 *   `@tiptap/markdown` scans the rest of a paragraph for every unclosed inline HTML tag (ADR-013 §3.10a known
 *   limitations). A converted document deeper than FR-355's 32 node levels (nesting written in HTML) is refused too
 *   (F5). The converter adds no more than linear work of its own to `marked`'s reading (F-FU02-1, D-141), apart from the
 *   table extension's escaping of a line's code spans: both converters have a `marked` instance of their own, the
 *   underline and table tokenizers no longer scan the rest of the text at every step, and the table tokenizer decides on
 *   a header line and a delimiter row alone, read once more by the reader's other block tokenizers
 *   ({@link parserExtensions}). The reader's paragraph rule is `marked`'s own with the rows of its table interrupter left
 *   out ({@link READER_PARAGRAPH_RULE}, D-143): the same paragraphs, without scanning the rows after a header line and a
 *   delimiter row at every line — a header line the wiki's ordered-list tokenizer claims, a delimiter row and a `$$` line,
 *   written again and again, cost the square of the text before (D-141 known limitations ⑦) and are read in linear time
 *   now. The reading as a whole is bounded, not linear: `marked`'s own block pass is not linear on every text — a line
 *   with a `|` before a delimiter row of another number of columns, written again and again without a blank line, costs
 *   plain `marked` (its table rule) and the reader the square of the text (D-141 ①) — and its inline pass is bounded by
 *   {@link MAX_MARKDOWN_MASKING_COST} (D-141 known limitations).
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
 * Counting them is one walk over `marked`'s tokens (F-FU02-1); reading the text into those tokens is bounded by
 * {@link MAX_MARKDOWN_MASKING_COST} (a paragraph's markers × its length, 2³¹ at most), not linear (review R3). Converting
 * them costs more: `@tiptap/markdown` 3.35.1 scans the rest of the paragraph for the closing tag of every inline opening
 * tag and parses every inline tag in a detached document of its own, so that cost grows with tags × paragraph length.
 * 500 lets a page with an HTML table of a few hundred cells convert; 500 unclosed tags take about 0.9 s in jsdom in a short paragraph and about 1.8 s in one of almost 1 MiB
 * (measured — D-141; the bound is a count, not a time).
 */
export const MAX_MARKDOWN_HTML_TAGS = 500;

/**
 * The most masking work one paragraph may cost, its markers × its length (F-FU02-1, D-141 — the user's decision of
 * 2026-12-19). Before `marked` 17.0.6 reads a paragraph inline (`Lexer.inlineTokens`) it masks it: every escape
 * (`anyPunctuation`), code span, HTML tag or link (`blockSkip`) and reference link (`reflinkSearch`) is rewritten in a
 * new copy of the whole paragraph, and every such match starts at a `\`, `` ` ``, `<` or `[` — so one 1 MiB paragraph
 * of `x \*` took about 21 s in plain `marked` in Node (measured — D-141). A text `marked` reads inline (as its block
 * pass splits the Markdown) with more of these characters × its length than this is refused before it is read: at the
 * bound the masking takes about 0.05 to 0.3 s in Node (measured — D-141), and a paragraph of up to 46,340 characters
 * (√2³¹) is never refused.
 */
export const MAX_MARKDOWN_MASKING_COST = 2 ** 31;

/** FR-355's ProseMirror node depth limit (`doc` = 1 down to `text`): a deeper document can never be saved. */
export const MAX_DOCUMENT_DEPTH = 32;

export type MarkdownConversionFailure = 'nestedTable' | 'invalid' | 'tooLarge' | 'tooDeep' | 'tooManyTags' | 'tooDenseParagraph';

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

/**
 * The underline extension's Markdown tokenizer without its cost (F-FU02-1): its `start` lowercased and searched the
 * rest of the paragraph before every text run `marked` reads — the square of the paragraph's length. `marked` 17.0.6's
 * inline text rule never reads past a `<` anyway, so `<u>` is still tried at its own position and the tokens are the
 * same (checked against an unpatched reader over every test fixture and thousands of generated texts).
 */
function linearUnderline(extension: Mark): Mark {
  const tokenizer = getExtensionField<MarkdownTokenizer>(extension, 'markdownTokenizer');
  return extension.extend({ markdownTokenizer: { ...tokenizer, start: () => -1 } });
}

/** A GFM delimiter row as the table extension tests it (`@tiptap/extension-table` 3.35.1). */
const TABLE_DELIMITER_ROW = /^[ \t|:]*-[ \t|:-]*$/;

/**
 * `marked` 17.0.6's GFM table as its own table tokenizer matches it: a header line, a delimiter row, and the rows up to a
 * blank line or a line that starts another block — the table extension reads a table only through it.
 */
const GFM_TABLE = Lexer.rules.block.gfm.table;

/** While {@link formsTable} reads: the table tokenizer then reads nothing — it is the one tokenizer left out. */
let readingWithoutTable = false;

/**
 * Whether a header line and a delimiter row form a table on their own, as the table extension's `tokenize` decides it
 * (F-FU02-1 review 2 R1, review 3 R1, D-141): it escapes the `|` in the code spans of its lines (`preprocessTablePipes`)
 * and takes a table only when the reader's own lexer — every block tokenizer of the reader, the extension's own reading
 * nothing new on escaped lines — reads one first. The two lines are read the same way: by a lexer on the reading
 * converter's own `marked` options, so with each of its block tokenizers in the order the reader tries them (the
 * wiki's ordered-list tokenizer, which claims header lines plain `marked` does not read as a list — `a.`, `iv.`, ten
 * digits, indentation — review 3 R1), with the table tokenizer left out (it would read itself again) and nothing read
 * inline (only the first token's type counts, and no text is read inline before {@link checkMarkdownBounds} has
 * measured it). Every tokenizer that can take these lines decides on them alone: `marked` 17.0.6 takes a table when its
 * rule matches a header line and a delimiter row and the header has as many cells as the row has columns — the rows
 * after them never decide it; a block rule tried before it (indented code, fence, heading, rule, quote, list, HTML, link
 * definition) is decided on these two lines as well, and the ordered-list tokenizer on the first. A block start where
 * they form no table costs these two lines (and the extension's escaping of the first), not the rows a table rule would
 * scan after them. Upgrade-sensitive — it relies on `marked` 17.0.6 internals (F-FU02-1 review c4-R5): the Lexer
 * constructor writes onto `options.tokenizer` and `tokenizer.lexer` (hence `tokenizer: null`), the instance's
 * `inlineTokens` is overridden, and {@link GFM_TABLE} is `Lexer.rules.block.gfm.table`; re-run the differential tests in
 * `wiki-markdown.test.ts` (F-FU02-1, D-143, D-144) on any `marked` or `@tiptap/markdown` upgrade.
 */
function formsTable(header: string, delimiter: string): boolean {
  const { Lexer: ReaderLexer, defaults } = markdownParser().instance;
  // A tokenizer of its own: `marked`'s Lexer keeps itself on its options' tokenizer, and the reader's lexer that called
  // this would then queue its own inline texts on this one.
  const lexer = new ReaderLexer({ ...defaults, tokenizer: null });
  lexer.inlineTokens = (_src: string, tokens: Token[] = []): Token[] => tokens;
  const reading = readingWithoutTable;
  readingWithoutTable = true;
  try {
    return lexer.blockTokens(preprocessTablePipes(`${header}\n${delimiter}`))[0]?.type === 'table';
  } finally {
    readingWithoutTable = reading;
  }
}

/** The second line of a text, or null when it has one line only. */
function secondLine(text: string): string | null {
  const first = text.indexOf('\n');
  if (first < 0) {
    return null;
  }
  const end = text.indexOf('\n', first + 1);
  return text.slice(first + 1, end < 0 ? text.length : end);
}

/**
 * How far the table extension has to read for a table at the start of `src` ({@link GFM_TABLE} matched `table`): its
 * lines, the line that ends them (a blank line, or one that starts another block) with its line break, and one character
 * more — a blank line there ends the extension's text before that line break, as in the whole text, so a fence-like
 * last line reads the same (`marked` takes `` ``` `` before a line break for a fence, at the end of a text for a row).
 * The whole text when the table reaches its end.
 */
function tableReach(src: string, table: string): number {
  let end = table.length;
  while (end > 0 && src.charCodeAt(end - 1) === 0x0a) {
    end--;
  }
  const lineEnd = end >= src.length ? -1 : src.indexOf('\n', end + 1);
  return lineEnd < 0 ? src.length : Math.min(src.length, lineEnd + 2);
}

/**
 * The helper the table extension reads with, a table it reads counted by its own lines (D-144). `@tiptap/extension-table`
 * 3.35.1 reads its escaped text with `blockTokens` once and takes the first token when it is a table
 * (`src/table/table.ts:406-409`, `dist/index.js:663-664`); it then counts that token's source lines as
 * `raw.split('\n').length` and takes as many lines of the text for the table's source (`table.ts:414-415`,
 * `dist/index.js:665-666`), by which `marked` moves on. `marked` 17.0.6's table rule ends a table with the line break of
 * its last line (`.*(?:\n|$)`, then `\n*`): where a line that starts another block — a heading, quote, list item, fence,
 * thematic break, indented code, HTML block — or a spaces-only line ends the table without a blank line, the empty piece
 * after that line break counted one line more, and the line that ended the table went into the table's source: it was
 * lost (D-141 known limitations ⑤). The table here ends without that one line break — every other field and every other
 * token as they are — so the extension counts the table's own lines; `marked` then reads the line break (a lone `\n`
 * joins the table's source, as in its own reading) and the line as a block of its own, as plain `marked` reads it after a
 * table. The extension's text never holds two line breaks in a row (it ends its text before the first `\n\n`; a
 * spaces-only line can stay in it), so one line break at most ends the table; where it also ends the text, `marked` joins
 * it to the table's source again — the same tokens. A table
 * that ends without a line break is passed as it is: if a later extension counts its lines right, nothing changes; if it
 * reads otherwise, the D-144 tests turn red (upgrade-sensitive — re-run them on any `@tiptap/*` or `marked` upgrade).
 */
function countedTableLines(helper: MarkdownLexerConfiguration): MarkdownLexerConfiguration {
  return {
    ...helper,
    blockTokens: (src: string) => {
      const block = helper.blockTokens(src);
      const table = block[0];
      return table?.type === 'table' && table.raw?.endsWith('\n') ? [{ ...table, raw: table.raw.slice(0, -1) }, ...block.slice(1)] : block;
    },
  };
}

/**
 * The table extension's Markdown tokenizer without its costs (F-FU02-1, D-141). Its `start` split the whole rest of the
 * text into lines before every paragraph, and when the rest's first two lines looked like a table it cut the paragraph
 * after one character, again and again — a long line before a delimiter row it does not match cost the square of the
 * line and read as broken-up text. It now never cuts (Q2, decided 2026-12-19: such a line reads as written, as plain
 * `marked` reads it); `marked` tries the block tokenizers at every block start anyway. Its `tokenize` reads a table
 * itself only when a line holds a code span with a `|` (it escapes that `|`, then lets `marked` read the lines); to find
 * one it took every line up to the next blank line and — when one had such a code span — read all of them with `marked`
 * again, on the reader's own lexer, wherever its first test passed: the square of the text, or its cube, for a heading
 * line before a delimiter row written again and again (review R1). It now reads only where the header line and the
 * delimiter row form a table on their own ({@link formsTable} — review 2 R1: `marked`'s table rule alone also matches a
 * header of another number of cells, and its rows ran to the end of the text at every such pair; review 3 R1: plain
 * `marked` alone also takes a header line the wiki's ordered-list tokenizer reads first), on that table and the
 * line after it ({@link tableReach}), and only when they hold a `` ` ``: the same table, from as many lines as `marked`
 * reads for it. A block start where no table forms costs its two lines; a table, its own lines and the one after them —
 * linear in the text, apart from the extension's escaping of each line's code spans (D-141 known limitations). No reader
 * without that second reading can give every token the unpatched one gave, as it left traces in the reading (D-141,
 * review R1): a table it read
 * took the line that ended it (a heading, quote, list, fence, rule or HTML line) into its source when only a later line
 * held such a code span — the line was lost; its queued inline texts made `marked` cut a text it merged from two lines —
 * the rest was lost; and link definitions it registered first were kept out of the tokens. These are now read as plain
 * `marked` reads them. A table the extension does read keeps the line after it too: the extension counts its source by
 * the table's own lines ({@link countedTableLines}, D-144).
 */
function linearTable(extension: Node): Node {
  const tokenizer = getExtensionField<MarkdownTokenizer>(extension, 'markdownTokenizer');
  return extension.extend({
    markdownTokenizer: {
      ...tokenizer,
      start: () => -1,
      tokenize: (src, tokens, lexer) => {
        if (readingWithoutTable) {
          return undefined; // {@link formsTable} reads with the reader's other tokenizers only
        }
        const delimiter = secondLine(src);
        if (delimiter === null || !delimiter.includes('|') || !TABLE_DELIMITER_ROW.test(delimiter)) {
          return undefined; // the extension's own first test
        }
        if (!formsTable(src.slice(0, src.indexOf('\n')), delimiter)) {
          return undefined; // the extension would read no table here — and `marked` reads these lines as it would anyway
        }
        const table = GFM_TABLE.exec(src);
        const lines = table === null ? '' : src.slice(0, tableReach(src, table[0]));
        return lines.includes('`') ? tokenizer.tokenize(lines, tokens, countedTableLines(lexer)) : undefined;
      },
    },
  });
}

/**
 * The reading converter's extensions: the wiki's (flattened — the underline is StarterKit's), with the image's alt
 * unescaped, the refused links and images counted, and the underline and table tokenizers rid of their costs
 * (F-FU02-1). The kits are left out like StarterKit — their extensions are in the list already, and `MarkdownManager`
 * would flatten a kit again (TableKit's TableRow was registered twice — review R6).
 */
function parserExtensions(): Extensions {
  return flattenExtensions(wikiExtensions())
    .filter((extension) => extension.name !== 'starterKit' && extension.name !== 'tableKit')
    .map((extension): AnyExtension => {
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
      if (extension.name === 'underline' && extension instanceof Mark) {
        return linearUnderline(extension);
      }
      if (extension.name === 'table' && extension instanceof Node) {
        return linearTable(extension);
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
    .filter((extension) => extension.name !== 'starterKit' && extension.name !== 'tableKit')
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
 * A `marked` instance of a converter's own (F-FU02-1): `@tiptap/markdown` registers every Markdown tokenizer on the
 * instance it is given — `marked`'s global one by default, where the reading and the writing converter both registered
 * theirs, so every tokenizer ran twice. The option is typed as the global (callable) `marked`; `MarkdownManager` uses
 * only what a `Marked` has (`Lexer`, `defaults`, `use`, `lexer`, `setOptions`).
 */
function ownMarked(): typeof marked {
  return new Marked() as unknown as typeof marked;
}

/** `marked` 17.0.6's GFM paragraph rule: a line, then every line that no other block interrupts. */
const GFM_PARAGRAPH = Lexer.rules.block.gfm.paragraph;

/** Where the rows group of {@link GFM_TABLE} starts — after the header line and the delimiter row; it ends the rule. */
const TABLE_ROWS_START = '(?:\\n((?:(?! *\\n|';
const TABLE_ROWS_END = '\\n*|$)';

/**
 * How many groups of a regular expression's source are open at `end` — escapes and character classes skipped.
 */
function groupDepth(source: string, end: number): number {
  let depth = 0;
  let inClass = false;
  for (let i = 0; i < end; i++) {
    const character = source[i];
    if (character === '\\') {
      i++; // the escaped character, whatever it is
    } else if (inClass) {
      inClass = character !== ']';
    } else if (character === '[') {
      inClass = true;
    } else if (character === '(') {
      depth++;
    } else if (character === ')') {
      depth--;
    }
  }
  return depth;
}

/**
 * `paragraph` with the rows group of the table rule `table` it embeds replaced by `(?:\n|$)` — or null when the rules
 * are not shaped so (another `marked` version): the reader then keeps `marked`'s own rule (D-143's tests fail). Null too,
 * never a throw at import (D-143 decision 3, review R1 of D-143 — D-144 F-R1), where the rows group does not start at the
 * table rule's top level (bracket depth 0) or the derived source is no valid regular expression. The table rule sits in
 * the paragraph rule's negative lookahead (a header line and a delimiter row interrupt a paragraph, `marked`'s `edit()`
 * embeds it with its `^` removed), rows included: at every line of a paragraph that a table-shaped pair follows, the rows
 * matched up to a blank line or another block — to the end of the text for a header line the wiki's ordered-list
 * tokenizer claims, a delimiter row and a `$$` line written again and again (the square — D-141 ⑦). The rows and the
 * blank lines after them may match nothing, and a negative lookahead keeps no capture, so the group holds exactly where a
 * line break or the end of the text follows the delimiter row: the derived rule matches the same text at the same place,
 * the same [0] and [1] — only the scan is gone. Exported for the tests only (D-144 F-R1), with
 * `marked`'s rules ({@link READER_PARAGRAPH_RULE}) and with rules shaped otherwise.
 */
export function linearParagraphRule(table: RegExp, paragraph: RegExp): RegExp | null {
  // As `marked`'s `edit()` embeds one rule in another: every `^` that does not follow a `[` removed.
  const embedded = table.source.replace(/(^|[^[])\^/g, '$1');
  const rows = embedded.indexOf(TABLE_ROWS_START);
  const at = paragraph.source.indexOf(embedded);
  if (rows <= 0 || !embedded.endsWith(TABLE_ROWS_END) || at < 0 || paragraph.source.includes(embedded, at + 1) || groupDepth(embedded, rows) !== 0) {
    return null;
  }
  const source = paragraph.source.slice(0, at) + embedded.slice(0, rows) + '(?:\\n|$)' + paragraph.source.slice(at + embedded.length);
  try {
    return new RegExp(source, paragraph.flags);
  } catch {
    return null;
  }
}

/**
 * The reading converter's paragraph rule (D-143): `marked`'s GFM paragraph rule without the rows scan of its table
 * interrupter ({@link linearParagraphRule} on {@link GFM_TABLE} and {@link GFM_PARAGRAPH}), or null when it could not be
 * derived. Exported for the tests only (like {@link markdownTokens}): they compare every decision with `marked`'s own
 * rule. Upgrade-sensitive — `marked`'s rule sources, `Tokenizer.paragraph`'s token and the tokenizer override of `use()`:
 * re-run the D-143 and F-FU02-1 tests on any `marked` or `@tiptap/markdown` upgrade.
 */
export const READER_PARAGRAPH_RULE: RegExp | null = linearParagraphRule(GFM_TABLE, GFM_PARAGRAPH);

/**
 * `marked` 17.0.6's `Tokenizer.paragraph` on {@link READER_PARAGRAPH_RULE} — the same token (D-143). `false` hands the
 * text to `marked`'s own tokenizer (pedantic or non-GFM options, whose rules are others); no match is `undefined`, not
 * `false`, which would run `marked`'s own rule — and its scan — again. A function, not an arrow: `this` is the tokenizer.
 * Exported for the tests only (D-144 F-R2): a plain `marked` with it as its paragraph tokenizer reads as plain `marked`.
 */
export function linearParagraph(this: Tokenizer, src: string): Tokens.Paragraph | undefined | false {
  if (READER_PARAGRAPH_RULE === null || this.options.pedantic || !this.options.gfm) {
    return false;
  }
  const cap = READER_PARAGRAPH_RULE.exec(src);
  if (cap === null) {
    return undefined;
  }
  const paragraph = cap[1] ?? '';
  const text = paragraph.endsWith('\n') ? paragraph.slice(0, -1) : paragraph;
  return { type: 'paragraph', raw: cap[0], text, tokens: this.lexer.inline(text) };
}

/**
 * The reading converter's `marked` instance: one of its own ({@link ownMarked}) whose paragraph tokenizer reads with
 * {@link READER_PARAGRAPH_RULE} (D-143) — through `marked`'s tokenizer override, which `@tiptap/markdown`'s later `use()`
 * calls keep. `marked`'s global instance, its rules and the writing converter keep `marked`'s own paragraph rule.
 */
function readerMarked(): typeof marked {
  if (READER_PARAGRAPH_RULE === null) {
    return ownMarked();
  }
  return new Marked({ tokenizer: { paragraph: linearParagraph } }) as unknown as typeof marked;
}

/**
 * The converters of the page: the wiki's extensions are the same for every editor (`wiki-schema.ts`). Reading uses
 * them as they are (the HTML in a Markdown text is parsed with the schema's own rules), plus the image's alt unescape,
 * the refusal count and the patched tokenizers; writing uses them with the converter's own Markdown rules (escapes — no
 * schema involved). Each has a `marked` instance of its own; the reader's has its own paragraph rule (D-143).
 */
function markdownParser(): MarkdownManager {
  parser ??= new MarkdownManager({ marked: readerMarked(), extensions: parserExtensions(), indentation: { style: 'space', size: 2 } });
  return parser;
}

function markdownSerialiser(): MarkdownManager {
  serialiser ??= new MarkdownManager({ marked: ownMarked(), extensions: serialiserExtensions(), indentation: { style: 'space', size: 2 } });
  return serialiser;
}

/** `marked`'s tokens of a Markdown text as the converter reads it (the tag count; F-FU02-1's differential test). */
export function markdownTokens(markdown: string): TokensList {
  return markdownParser().instance.lexer(markdown);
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
 * The texts `marked` reads inline, as its block pass splits a Markdown text: what it queues — paragraphs, headings,
 * table cells — and the text of every ordered-list item, which `@tiptap/extension-list` reads inline during the block
 * pass itself (taken here as it is, not read). Nothing is read inline; this walk is linear in the tokens (F-FU02-1) —
 * the block pass that made them is bounded, not linear (D-141 known limitations).
 */
function inlineSources(markdown: string): string[] {
  const { Lexer, defaults } = markdownParser().instance;
  const lexer = new Lexer(defaults);
  const sources: string[] = [];
  lexer.inlineTokens = (src: string, tokens: Token[] = []): Token[] => {
    sources.push(src);
    return tokens;
  };
  // As `Lexer.lex` reads it: a CRLF or a lone CR is a line break.
  lexer.blockTokens(markdown.replace(/\r\n|\r/g, '\n'), lexer.tokens);
  return [...sources, ...lexer.inlineQueue.map((item) => item.src)];
}

/** The characters at which `marked`'s inline masking rewrites a paragraph ({@link MAX_MARKDOWN_MASKING_COST}): `\` `` ` `` `<` `[`. */
function maskingMarkers(text: string): number {
  let markers = 0;
  for (let i = 0; i < text.length; i++) {
    const unit = text.charCodeAt(i);
    if (unit === 0x5c || unit === 0x60 || unit === 0x3c || unit === 0x5b) {
      markers++;
    }
  }
  return markers;
}

/**
 * The bounds of a Markdown text before it becomes a document — throws {@link MarkdownConversionError}, each check bounded
 * (F-FU02-1, D-141): the line checks first, linear in the text (`tooLarge`, `tooDeep` — before `marked` reads anything);
 * then `tooDenseParagraph` when a text `marked` would read inline holds more masking work than
 * {@link MAX_MARKDOWN_MASKING_COST} — after the block pass, before anything is read inline; then `tooManyTags` when
 * `marked`'s tokens of the text hold more than {@link MAX_MARKDOWN_HTML_TAGS} HTML tags. The tags are counted in the
 * tokens of the reader `@tiptap/markdown` itself uses, which leaves no way past the count: an earlier line-based count
 * skipped what it took for a fence, and a fence line inside an HTML block is not one (W13 review F1).
 */
export function checkMarkdownBounds(markdown: string): void {
  checkMarkdownLines(markdown);
  if (inlineSources(markdown).some((source) => maskingMarkers(source) * source.length > MAX_MARKDOWN_MASKING_COST)) {
    throw new MarkdownConversionError('tooDenseParagraph');
  }
  if (htmlTagCount(markdownTokens(markdown)) > MAX_MARKDOWN_HTML_TAGS) {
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
  try {
    // Inside the try: the bounds read the text with `marked` too (F-FU02-1), and whatever fails there is `invalid`.
    checkMarkdownBounds(markdown);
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
