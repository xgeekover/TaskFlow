import {
  Editor,
  type Extensions,
  getExtensionField,
  type JSONContent,
  type MarkdownLexerConfiguration,
  type MarkdownToken,
  type MarkdownTokenizer,
  Node as TiptapNode,
} from '@tiptap/core';
import { preprocessTablePipes } from '@tiptap/extension-table';
import { MarkdownManager } from '@tiptap/markdown';
import { Lexer, Marked, marked, type Tokenizer, type Tokens, type TokensList } from 'marked';
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest';

import { MAX_REQUEST_BYTES } from '@/features/wiki/editor/document-size';
import {
  checkMarkdownBounds,
  codeFence,
  docToMarkdown,
  escapeLineStart,
  flattenForMarkdown,
  hasMarkdownLosses,
  linearParagraph,
  linearParagraphRule,
  linkDestination,
  MAX_MARKDOWN_HTML_TAGS,
  MAX_MARKDOWN_MASKING_COST,
  MAX_MARKDOWN_NESTING,
  MarkdownConversionError,
  markdownLosses,
  markdownToDoc,
  markdownTokens,
  READER_PARAGRAPH_RULE,
  utf8Length,
} from '@/features/wiki/editor/markdown/wiki-markdown';
import { wikiExtensions } from '@/features/wiki/editor/wiki-schema';

import { installProseMirrorDomStubs } from '../../../../support/prosemirror-dom';

/**
 * The Markdown view's converter (card W13, AC-374, ADR-013 §3.10a): rich text → Markdown → rich text keeps what GFM
 * can hold; what it cannot hold is counted (the editor's flattening warning) and flattened; Markdown-born links and
 * images pass `url-policy` and every attribute the §3.5 client normalisation.
 */
const FILE_A = '0192a3b4-c5d6-7e8f-9a0b-1c2d3e4f5a6b';
const FILE_B = '0192a3b4-c5d6-7e8f-9a0b-1c2d3e4f5a6c';
const PREVIEW_B = `/api/v1/wiki/files/${FILE_B}/preview`;
const LINK_ATTRS = { target: '_blank', rel: 'noopener noreferrer nofollow', class: null };

const editors: Editor[] = [];

function docFrom(html: string | JSONContent): JSONContent {
  const editor = new Editor({ element: document.createElement('div'), extensions: wikiExtensions(), content: html });
  editors.push(editor);
  return editor.getJSON();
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

/** Everything AC-374 says a round trip keeps. */
const ROUND_TRIP_HTML =
  '<h1>제목 1</h1><h2>제목 2</h2><h3>제목 3</h3><h4>제목 4</h4><h5>제목 5</h5><h6>제목 6</h6>' +
  '<p>보통 <strong>굵게</strong> <em>기울임</em> <s>취소선</s> <code>인라인 코드</code> <strong><em>둘 다</em></strong> ' +
  '<a href="https://example.com/a?b=1#c">외부 링크</a> <a href="/workspaces/x/wiki">상대 링크</a> ' +
  `<a href="mailto:someone@example.com">메일</a> <a href="/api/v1/wiki/files/${FILE_A}/download">파일 링크</a></p>` +
  '<ul><li><p>글머리 1</p><ul><li><p>중첩 글머리</p><ol><li><p>중첩 번호 1</p></li><li><p>중첩 번호 2</p></li></ol></li></ul></li>' +
  '<li><p>글머리 2</p></li></ul>' +
  '<ol start="3"><li><p>셋째부터</p></li><li><p>넷째</p></li></ol>' +
  '<pre><code class="language-ts">const a = 1;\n  next();</code></pre><pre><code>언어 없음</code></pre>' +
  '<blockquote><p>인용</p><blockquote><p>중첩 인용</p></blockquote></blockquote>' +
  `<img src="${PREVIEW_B}" alt="위키 그림" title="그림 제목"><img src="${PREVIEW_B}" alt="둘째 그림">` +
  '<table><tbody><tr><th><p>이름</p></th><th><p>값</p></th></tr>' +
  '<tr><td><p><strong>굵은</strong> 칸</p></td><td><p><a href="https://example.com/t">칸 링크</a></p></td></tr>' +
  '<tr><td><p>c</p></td><td><p></p></td></tr></tbody></table>' +
  '<p>끝</p>';

/** A document with every flattening at once (merged cells, underline, a Roman-numbered list starting at 0). */
const FLATTEN_HTML =
  '<p><strong><u>굵은 밑줄</u></strong> <u>밑줄</u></p><ol type="i" start="0"><li><p>로마</p></li></ol>' +
  '<table><tbody><tr><th colspan="2"><p>머리 2칸</p></th></tr>' +
  '<tr><td rowspan="2"><p>2행</p></td><td><p>b</p></td></tr><tr><td><p>c</p></td></tr></tbody></table>';

/** Links and images url-policy refuses, written in Markdown and in HTML. */
const REFUSED_ADDRESSES_MARKDOWN =
  '[나쁜 링크](javascript:alert(1)) <JAVASCRIPT:alert(2)> [좋은 링크](https://example.com)\n\n' +
  '![밖 그림](https://example.com/a.png)\n\n' +
  `![내려받기 그림](/api/v1/wiki/files/${FILE_B}/download)\n\n<a href="javascript:alert(3)">html 링크</a>`;

/** Fences, a link and images whose attributes are brought into the §3.5 ranges. */
const NORMALISED_MARKDOWN =
  '```JSON\n{"a": 1}\n```\n\n```c_cpp\nint a;\n```\n\n```ts\nconst a = 1;\n```\n\n' +
  `[링크](https://example.com/x "제목") 사이 ![${'😀'.repeat(501)}](${PREVIEW_B} "그림 제목") 뒤\n\n` +
  `- ![목록 그림](${PREVIEW_B})`;

const NESTED_TABLE_MARKDOWN = '<table><tr><td><blockquote><table><tr><td>안</td></tr></table></blockquote></td></tr></table>';

beforeAll(() => {
  installProseMirrorDomStubs();
});

afterEach(() => {
  while (editors.length > 0) {
    editors.pop()?.destroy();
  }
});

describe('wiki Markdown converter (W13, AC-374)', () => {
  it('rich text → Markdown → rich text keeps headings 1–6, nested lists, marks, code, quotes, links, wiki images and a GFM table', () => {
    const doc = docFrom(ROUND_TRIP_HTML);
    expect(hasMarkdownLosses(markdownLosses(doc))).toBe(false);
    const markdown = docToMarkdown(doc);
    expect(markdown).toContain('###### 제목 6');
    expect(markdown).toContain('~~취소선~~');
    expect(markdown).toContain('```ts');
    expect(markdown).toContain(`![위키 그림](${PREVIEW_B} "그림 제목")`);
    expect(markdown).toMatch(/\| 이름\s+\| 값\s+\|/);
    const back = markdownToDoc(markdown);
    expect(back.refused).toBe(0);
    expect(back.doc).toEqual(doc);
    // And once more: the Markdown of the converted document is the same text.
    expect(docToMarkdown(back.doc)).toBe(markdown);
  });

  it('counts what GFM cannot hold: merged cells, underline, list styles, cell blocks and header layout', () => {
    const doc = docFrom(
      '<p><u>밑줄</u> <strong><u>굵은 밑줄</u></strong></p>' +
        '<ol type="a"><li><p>가</p></li></ol><ol start="0"><li><p>영</p></li></ol><ol type="1"><li><p>숫자</p></li></ol>' +
        '<table><tbody><tr><th colspan="2"><p>머리 2칸</p></th></tr>' +
        '<tr><td rowspan="2"><p>2행</p></td><td><p>b</p></td></tr><tr><td><p>c</p><ul><li><p>칸 안 목록</p></li></ul></td></tr></tbody></table>' +
        '<table><tbody><tr><td><p>머리 없음</p></td></tr></tbody></table>',
    );
    expect(markdownLosses(doc)).toEqual({ mergedCells: 2, underline: 2, listStyle: 2, cellContent: 1, headerLayout: 1, headingBreak: 0 });
    expect(hasMarkdownLosses(markdownLosses(doc))).toBe(true);
    // A plain document has none.
    expect(markdownLosses(docFrom('<p>그냥 글</p><ol type="1"><li><p>a</p></li></ol>'))).toEqual({
      mergedCells: 0,
      underline: 0,
      listStyle: 0,
      cellContent: 0,
      headerLayout: 0,
      headingBreak: 0,
    });
  });

  it('flattens: merged cells split (content in the first cell), underline removed, numbering style dropped', () => {
    const doc = docFrom(FLATTEN_HTML);
    const flat = flattenForMarkdown(doc);
    expect(markdownLosses(flat)).toMatchObject({ mergedCells: 0, underline: 0, listStyle: 0 });
    expect(findAll(flat, 'underline')).toEqual([]);
    expect(findAll(flat, 'bold')).toHaveLength(1);
    expect(findAll(flat, 'orderedList')[0]?.attrs).toEqual({ start: 1, type: null });
    const rows = findAll(flat, 'tableRow').map((row) =>
      (row.content ?? []).map((cell) => [cell.type, cell.content?.[0]?.content?.[0]?.text ?? '']),
    );
    expect(rows).toEqual([
      [['tableHeader', '머리 2칸'], ['tableHeader', '']],
      [['tableCell', '2행'], ['tableCell', 'b']],
      [['tableCell', ''], ['tableCell', 'c']],
    ]);
    // The flattened document is what Markdown gives back.
    expect(markdownToDoc(docToMarkdown(doc)).doc).toEqual(flat);
    // A document without losses is left as it is.
    const plain = docFrom(ROUND_TRIP_HTML);
    expect(flattenForMarkdown(plain)).toEqual(plain);
  });

  it('drops a javascript: link typed in Markdown (its text stays) and an image that is not a wiki preview', () => {
    const { doc, refused } = markdownToDoc(REFUSED_ADDRESSES_MARKDOWN);
    // Five: the HTML link is counted too since W13 review R4 (the schema's parse rule drops it before the walk).
    expect(refused).toBe(5);
    expect(findAll(doc, 'link').map((mark) => mark.attrs)).toEqual([{ href: 'https://example.com', ...LINK_ATTRS }]);
    expect(findAll(doc, 'image')).toEqual([]);
    // No address keeps the scheme; the texts stay (the autolink's text is its address, now plain text).
    expect(JSON.stringify(doc)).not.toMatch(/"(?:href|src)":"[^"]*javascript/i);
    expect(JSON.stringify(doc)).toContain('나쁜 링크');
    expect(JSON.stringify(doc)).toContain('"text":"나쁜 링크 JAVASCRIPT:alert(2) "');
    expect(JSON.stringify(doc)).toContain('html 링크');
  });

  it('normalises fences, links and images born in Markdown into the §3.5 ranges (json, null, ts; fixed link attrs; 500 alt)', () => {
    const { doc, refused } = markdownToDoc(NORMALISED_MARKDOWN);
    expect(refused).toBe(0);
    expect(findAll(doc, 'codeBlock').map((node) => node.attrs?.['language'] as unknown)).toEqual(['json', null, 'ts']);
    expect(findAll(doc, 'link').map((mark) => mark.attrs)).toEqual([{ href: 'https://example.com/x', ...LINK_ATTRS }]);
    const images = findAll(doc, 'image');
    expect(images).toHaveLength(2);
    expect(images[0]?.attrs).toEqual({ src: PREVIEW_B, alt: '😀'.repeat(500), title: '그림 제목', width: null, height: null });
    // An image written inside a line becomes a block between the text before and after it.
    expect(doc.content?.slice(3, 6).map((node) => node.type)).toEqual(['paragraph', 'image', 'paragraph']);
    // In a list item the image follows an (empty) first paragraph — the item still starts with one.
    expect(findAll(doc, 'listItem')[0]?.content?.map((node) => node.type)).toEqual(['paragraph', 'image']);
  });

  it('an empty Markdown text is the canonical empty document; a table inside a table (HTML) is refused', () => {
    expect(markdownToDoc('').doc).toEqual({ type: 'doc', content: [{ type: 'paragraph' }] });
    expect(() => markdownToDoc(NESTED_TABLE_MARKDOWN)).toThrow(MarkdownConversionError);
  });
});

const text = (value: string, marks?: JSONContent['marks']): JSONContent =>
  marks ? { type: 'text', text: value, marks } : { type: 'text', text: value };
const para = (...content: JSONContent[]): JSONContent => ({ type: 'paragraph', content });
const heading = (level: number, ...content: JSONContent[]): JSONContent =>
  content.length > 0 ? { type: 'heading', attrs: { level }, content } : { type: 'heading', attrs: { level } };
const HARD_BREAK: JSONContent = { type: 'hardBreak' };
const link = (href: string): JSONContent['marks'] => [{ type: 'link', attrs: { href, ...LINK_ATTRS } }];
/** An editor's document (ending with a paragraph, so TipTap adds no trailing node). */
const editorDoc = (...content: JSONContent[]): JSONContent => docFrom({ type: 'doc', content: [...content, para(text('끝'))] });

/** The reason a conversion failed, `converted`, or what escaped that is not a MarkdownConversionError. */
function failure(convert: () => unknown): string {
  try {
    convert();
  } catch (error) {
    return error instanceof MarkdownConversionError ? error.reason : `escaped ${String(error)}`;
  }
  return 'converted';
}

function within(budgetMs: number, run: () => void): void {
  const started = performance.now();
  run();
  expect(performance.now() - started).toBeLessThan(budgetMs);
}

/** Rounds per size; the fastest run of each counts — load only ever adds time, so the minimum is the least disturbed. */
const SCALING_ROUNDS = 5;
/**
 * While the ratio is not yet below the limit, more rounds — up to this many (F-FU02-1, D-141). In full parallel
 * `npm run test` runs a large run came out 3-4x slower than on a quiet machine even as the fastest of 10 (24,576 chars in
 * 53.0 ms against 6,144 in 3.5 ms; 11,998 in 52.0 ms against 2,998 in 5.9 ms), while its small run did not. Review R3:
 * raise rounds, never budgets — more rounds only lower the fastest runs, so a quadratic shape still fails after them.
 */
const SCALING_MAX_ROUNDS = 40;
/** 4x the input: linear work takes about 4x the time, quadratic about 16x. */
const SCALING_RATIO_LIMIT = 8;
/** Below this the small run is timer and GC noise, not work: it counts as this much. */
const SCALING_NOISE_FLOOR_MS = 5;
/** A hang, not load — far above any loaded run. */
const SCALING_CEILING_MS = 10_000;

/**
 * "Refused (or read) at once" as a complexity check, not a wall-clock budget (F-UX01-1, FU-02 — a 1000 ms budget failed
 * at 1247 ms and 1015 ms while other suites loaded the machine). The same input shape at two sizes about 4x apart, run
 * interleaved {@link SCALING_ROUNDS} times (more, up to {@link SCALING_MAX_ROUNDS}, while the ratio is not yet met): the
 * fastest large run may take less than {@link SCALING_RATIO_LIMIT} times the fastest small one (at least {@link SCALING_NOISE_FLOOR_MS}) — a linear check passes, a quadratic one does not —
 * and less than {@link SCALING_CEILING_MS}. `check` holds the outcome assertion and runs on every round. Every shape of
 * this file is checked this way, the HTML-tag shapes too since F-FU02-1 (D-141): counting the tags is one walk over
 * `marked`'s tokens; reading the text into them is bounded (the masking cost), not linear.
 */
function scalesLinearly(small: string, large: string, check: (markdown: string) => void): void {
  runsScaleLinearly(small.length, large.length, () => check(small), () => check(large));
}

/** {@link scalesLinearly} for an input that is not the Markdown text itself (a document): sizes in characters. */
function runsScaleLinearly(smallSize: number, largeSize: number, small: () => void, large: () => void): void {
  const grows = largeSize / smallSize;
  expect(grows, 'the large input is about 4x the small one').toBeGreaterThan(3.5);
  expect(grows, 'the large input is about 4x the small one').toBeLessThan(4.5);
  let fastestSmall = Number.POSITIVE_INFINITY;
  let fastestLarge = Number.POSITIVE_INFINITY;
  const ratio = () => fastestLarge / Math.max(fastestSmall, SCALING_NOISE_FLOOR_MS);
  const moreRounds = (round: number) =>
    round < SCALING_ROUNDS || (round < SCALING_MAX_ROUNDS && fastestLarge < SCALING_CEILING_MS && ratio() >= SCALING_RATIO_LIMIT);
  for (let round = 0; moreRounds(round); round += 1) {
    fastestSmall = Math.min(fastestSmall, timedRun(small));
    fastestLarge = Math.min(fastestLarge, timedRun(large));
  }
  const measured = `${largeSize} chars in ${fastestLarge.toFixed(1)} ms, ${smallSize} chars in ${fastestSmall.toFixed(1)} ms`;
  expect(fastestLarge, `a hang — ${measured}`).toBeLessThan(SCALING_CEILING_MS);
  expect(ratio(), `grows faster than linear — ${measured}`).toBeLessThan(SCALING_RATIO_LIMIT);
}

/**
 * The characters `marked`'s GFM table rule matched while `read` ran — the table guard's reads and `marked`'s own table
 * tokenizer's (review 3 R1): a guard that never scans rows it does not read keeps this within the text's length.
 */
function tableRuleMatched(read: () => void): number {
  const rule = Lexer.rules.block.gfm.table;
  const same = new RegExp(rule.source, rule.flags); // no g or y flag: no state, the same matches
  let matched = 0;
  const spy = vi.spyOn(rule, 'exec').mockImplementation((src: string) => {
    const match = same.exec(src);
    matched += match?.[0].length ?? 0;
    return match;
  });
  try {
    read();
  } finally {
    spy.mockRestore();
  }
  return matched;
}

function timedRun(run: () => void): number {
  const started = performance.now();
  run();
  return performance.now() - started;
}

/** The F1 review probes: tags hidden behind a fence line that `marked` reads as text — `tail` follows them. */
const f1Probes = (tail: string): string[] => [
  `<!--\n\`\`\`\n-->\n${tail}`, // an HTML comment holding a fence line (review probe)
  `<div>\n\`\`\`\n</div>\n\n${tail}`, // an HTML block holding one
  `> <div>\n> \`\`\`\n\n${tail}`, // inside a quote
];

/** HTML in fenced code blocks: code, not tags. */
const FENCED_HTML_MARKDOWN = `\`\`\`html\n${'<div><b>x</b></div>\n'.repeat(500)}\`\`\`\n\n~~~\n${'<i>y</i>\n'.repeat(300)}~~~\n\n끝`;

/** A list `depth` levels deep, each level indented by `indent` more than the one above it. */
const nestedList = (depth: number, indent: string): string => Array.from({ length: depth }, (_, i) => `${indent.repeat(i)}- x`).join('\n');

/** R1: code blocks holding fence-like lines and backtick runs. */
const codeBlocksDoc = (): JSONContent =>
  editorDoc(
    { type: 'codeBlock', attrs: { language: 'md' }, content: [text('위\n```\n아래')] },
    { type: 'codeBlock', attrs: { language: null }, content: [text('````\n안\n``` 끝')] },
    { type: 'codeBlock', attrs: { language: null }, content: [text('인라인 `a` 와 ``b``')] },
  );

/** R2a: paragraphs whose lines start like a block. */
const BLOCK_START_LINES = ['# 제목 아님', '###### 여섯', '- 목록 아님', '+ 더하기', '1. 하나', '2) 둘', '---', '- - -', '> 인용 아님', '* 별', '    네 칸', '\t탭'];
const blockStartsDoc = (): JSONContent =>
  editorDoc(
    ...BLOCK_START_LINES.map((line) => para(text(line))),
    para(text('위'), HARD_BREAK, text('===')),
    para(text('위'), HARD_BREAK, text('# 줄 안의 제목')),
    para(text('a | b'), HARD_BREAK, text('--|--')),
    { type: 'bulletList', content: [{ type: 'listItem', content: [para(text('- 항목 안'))] }] },
    { type: 'blockquote', content: [para(text('1. 인용 안'))] },
  );

/** R2b: a hard break inside a heading (a loss), and headings that are kept. */
const headingBreakDoc = (): JSONContent => editorDoc(heading(2, text('위'), HARD_BREAK, text('아래')));
const keptHeadingsDoc = (): JSONContent => editorDoc(heading(1, text('C #')), heading(3, text('#')), heading(2, text('  들여쓴 제목')), heading(4));

/** R2c: an image alt and title that need escapes, and an alt typed with escapes. */
const imageAltDoc = (): JSONContent =>
  editorDoc({ type: 'image', attrs: { src: PREVIEW_B, alt: 'a]b [c] \\ `d` *e*', title: 'say "hi" \\ ok', width: null, height: null } });
const ESCAPED_ALT_MARKDOWN = `![a\\*b \\\\ c\\d](${PREVIEW_B})`;

/** R2d: link addresses with parentheses, and one with a blank. */
const linkAddressesDoc = (): JSONContent =>
  editorDoc(
    para(text('위키', link('https://en.wikipedia.org/wiki/Foo_(bar)')), text(' 와 '), text('짝 없는 괄호', link('https://example.com/a)b(c'))),
  );
const SPACED_LINK_DOC: JSONContent = { type: 'doc', content: [para(text('공백', link('https://example.com/a b)')), text(' 뒤'))] };

/** R7: script, iframe, handlers and styles written in Markdown. */
const HOSTILE_MARKDOWN = [
  '<script>alert(1)</script>',
  '<iframe src="https://evil.example/frame"></iframe>',
  `<img src="${PREVIEW_B}" alt="그림" onerror="alert(2)" style="width:9999px">`,
  '<p onclick="alert(3)" style="color:red" class="x">글 <a href="https://example.com" onclick="alert(4)" target="_self" rel="opener" class="evil">링크</a> <img src=x onerror=alert(5)></p>',
  '인라인 <script>alert(6)</script> <iframe src="https://evil.example"></iframe> <img src="https://evil.example/c.png" onerror="alert(7)"> 끝',
  '<object data="x"></object><embed src="x"><form action="https://evil.example"><input value="x"></form>',
].join('\n\n');

describe('wiki Markdown converter — content that reads back as other content (W13 review R1, R2)', () => {
  it('R1: a code block holding ``` or ```` lines keeps them — its fence is longer than any backtick run in it', () => {
    const doc = codeBlocksDoc();
    const markdown = docToMarkdown(doc);
    expect(markdown.startsWith('````md\n위\n```\n아래\n````\n\n`````\n````\n안\n``` 끝\n`````\n\n```\n')).toBe(true);
    expect(markdownToDoc(markdown).doc).toEqual(doc);
    expect([codeFence('없음'), codeFence('a ``` b'), codeFence('a ```` b')]).toEqual(['```', '````', '`````']);
  });

  it('R2a: paragraphs that start like a block — heading, list, rule, quote, indented code — come back as paragraphs', () => {
    const doc = blockStartsDoc();
    const markdown = docToMarkdown(doc);
    for (const escaped of ['\\# 제목 아님', '\\- 목록 아님', '\\+ 더하기', '1\\. 하나', '2\\) 둘', '\\---', '\\- - -', '&#32;&#32;&#32;&#32;네 칸', '위  \n\\===', '- \\- 항목 안', '> 1\\. 인용 안']) {
      expect(markdown).toContain(escaped);
    }
    expect(markdownToDoc(markdown).doc).toEqual(doc);
    // Text that does not start a block is left as it is.
    expect(['보통 글', '#해시태그', '1.5배', '-1 도', '---글'].map(escapeLineStart)).toEqual(['보통 글', '#해시태그', '1.5배', '-1 도', '---글']);
  });

  it('R2b: a hard break inside a heading is a loss — counted, flattened to a space; other headings are kept', () => {
    const doc = headingBreakDoc();
    expect(markdownLosses(doc).headingBreak).toBe(1);
    const flat = flattenForMarkdown(doc);
    expect(flat.content?.[0]).toEqual(heading(2, text('위 아래')));
    expect(markdownToDoc(docToMarkdown(doc)).doc).toEqual(flat);
    // A trailing `#` run, the text `#` alone, leading blanks and an empty heading are not losses: they come back.
    const kept = keptHeadingsDoc();
    expect(hasMarkdownLosses(markdownLosses(kept))).toBe(false);
    expect(markdownToDoc(docToMarkdown(kept)).doc).toEqual(kept);
  });

  it('R2c: an image alt with ], [, \\ or ` and a title with " keep the image', () => {
    const doc = imageAltDoc();
    const markdown = docToMarkdown(doc);
    expect(markdown).toContain('![a\\]b \\[c\\] \\\\ \\`d\\` *e*](');
    expect(markdown).toContain(' "say \\"hi\\" \\\\ ok")');
    expect(markdownToDoc(markdown).doc).toEqual(doc);
    // Typed in Markdown, a backslash before punctuation is an escape (CommonMark).
    expect(findAll(markdownToDoc(ESCAPED_ALT_MARKDOWN).doc, 'image')[0]?.attrs?.['alt']).toBe('a*b \\ c\\d');
  });

  it('R2d: link addresses with parentheses round-trip; one with a blank reads back whole (and url-policy refuses it)', () => {
    const doc = linkAddressesDoc();
    const markdown = docToMarkdown(doc);
    expect(markdown).toContain('[위키](https://en.wikipedia.org/wiki/Foo_\\(bar\\))');
    expect(markdown).toContain('[짝 없는 괄호](https://example.com/a\\)b\\(c)');
    expect(markdownToDoc(markdown).doc).toEqual(doc);
    // A blank is never in a saved address (url-policy, the server's WikiLinkPolicy) — written in angle brackets, the
    // link reads back whole: one refused link whose text stays, nothing of the address left as text.
    const spaced = docToMarkdown(SPACED_LINK_DOC);
    expect(spaced).toBe('[공백](<https://example.com/a b)>) 뒤');
    const back = markdownToDoc(spaced);
    expect(back.refused).toBe(1);
    expect(back.doc.content).toEqual([para(text('공백 뒤'))]);
    expect([linkDestination('/x(y)'), linkDestination('a <b>'), linkDestination('<x')]).toEqual(['/x\\(y\\)', '<a \\<b\\>>', '\\<x']);
  });
});

describe('wiki Markdown converter — bounds before parsing (W13 review R3, R6)', () => {
  it('a text larger than a save may be (UTF-8) is refused before it is parsed', () => {
    const parse = vi.spyOn(MarkdownManager.prototype, 'parse');
    expect(failure(() => markdownToDoc('a'.repeat(MAX_REQUEST_BYTES + 1)))).toBe('tooLarge');
    expect(failure(() => markdownToDoc('가'.repeat(Math.floor(MAX_REQUEST_BYTES / 3) + 1)))).toBe('tooLarge');
    expect(parse).not.toHaveBeenCalled();
    parse.mockRestore();
    expect(failure(() => markdownToDoc('a'.repeat(1000)))).toBe('converted');
    for (const sample of ['abc', '가나', '😀', 'é', '\ud800x', 'x\udc00', '']) {
      expect(utf8Length(sample)).toBe(new TextEncoder().encode(sample).length);
    }
  });

  it('list or quote nesting deeper than 32 is refused at once — never a RangeError — and 32 levels convert', { timeout: 60_000 }, () => {
    const list = nestedList;
    // 32 levels pass the check before parsing; the document they make is deeper than FR-355's 32 node levels (each list
    // level is a list and an item), so it is refused once converted (W13 review F5). 14 levels make 31 node levels.
    expect(() => checkMarkdownBounds(list(MAX_MARKDOWN_NESTING, '  '))).not.toThrow();
    expect(failure(() => markdownToDoc(list(MAX_MARKDOWN_NESTING, '  ')))).toBe('tooDeep');
    expect(failure(() => markdownToDoc(list(14, '  ')))).toBe('converted');
    expect(failure(() => markdownToDoc(list(14, '    ')))).toBe('converted');
    expect(failure(() => markdownToDoc(list(15, '  ')))).toBe('tooDeep');
    const deep = [
      list(MAX_MARKDOWN_NESTING + 1, '  '),
      list(600, '  '), // a RangeError in marked before the bound (review probe)
      `${'- '.repeat(5000)}x`,
      `${'>'.repeat(300_000)} x`,
      Array.from({ length: 200 }, (_, i) => `> ${'  '.repeat(i)}- x`).join('\n'),
    ];
    for (const markdown of deep) {
      expect(failure(() => markdownToDoc(markdown))).toBe('tooDeep');
    }
    // At once: each deep shape at about a quarter of the size above and at that size scales linearly (F-UX01-1).
    const tooDeep = (markdown: string) => expect(failure(() => markdownToDoc(markdown))).toBe('tooDeep');
    const quoteList = (lines: number) => Array.from({ length: lines }, (_, i) => `> ${'  '.repeat(i)}- x`).join('\n');
    scalesLinearly(list(300, '  '), list(600, '  '), tooDeep); // the text grows with the square of the depth
    scalesLinearly(`${'- '.repeat(1250)}x`, `${'- '.repeat(5000)}x`, tooDeep);
    scalesLinearly(`${'>'.repeat(75_000)} x`, `${'>'.repeat(300_000)} x`, tooDeep);
    scalesLinearly(quoteList(100), quoteList(200), tooDeep);
    // A rule written with spaces is not nesting.
    expect(markdownToDoc('- '.repeat(100)).doc.content?.[0]?.type).toBe('horizontalRule');
  });

  it('more than 500 HTML tags outside code fences are refused at once; 500 unclosed tags in one paragraph convert', { timeout: 60_000 }, () => {
    const tooManyTags = (markdown: string) => expect(failure(() => markdownToDoc(markdown))).toBe('tooManyTags');
    // At once: 4x the tags take well under 8x the time — the count is one walk over marked's tokens (F-FU02-1; it was
    // quadratic before), and reading the paragraph is bounded by the masking cap (its < characters × its length ≤ 2³¹ —
    // D-141), not linear (review R3).
    scalesLinearly('x <b>'.repeat(1024), 'x <b>'.repeat(4096), tooManyTags);
    expect(failure(() => markdownToDoc('x <b>'.repeat(MAX_MARKDOWN_HTML_TAGS + 1)))).toBe('tooManyTags');
    // The worst case at the bound (every tag unclosed, one paragraph — @tiptap/markdown scans the rest for each) stays
    // bounded; the budget leaves room for a loaded machine (about 0.7 s measured in jsdom — W13 review F3: 15 s → 5 s).
    within(5_000, () => expect(markdownToDoc('x <b>'.repeat(MAX_MARKDOWN_HTML_TAGS)).doc.content).toHaveLength(1));
    // HTML in a fenced code block is code, not tags: realistic Markdown keeps working.
    const fenced = FENCED_HTML_MARKDOWN;
    expect(() => checkMarkdownBounds(fenced)).not.toThrow();
    expect(markdownToDoc(fenced).doc.content?.map((node) => node.type)).toEqual(['codeBlock', 'codeBlock', 'paragraph']);
  });

  it('F1: a fence line inside an HTML block does not hide the tags after it — they are counted from marked\'s tokens', { timeout: 60_000 }, () => {
    const tooManyTags = (markdown: string) => expect(failure(() => markdownToDoc(markdown))).toBe('tooManyTags');
    // At once: each probe with a quarter of the tags and with all of them scales linearly (F-FU02-1 — D-141).
    const small = f1Probes('x <b>'.repeat(1024));
    f1Probes('x <b>'.repeat(4096)).forEach((large, i) => scalesLinearly(small[i]!, large, tooManyTags));
    // Code holds no tags however it is written: a code span, an indented block, a fence in a list item.
    const code = [`\`${'<b>'.repeat(600)}\``, `    ${'<i>'.repeat(600)}`, `- item\n\n  \`\`\`\n  ${'<u>'.repeat(600)}\n  \`\`\``];
    for (const markdown of code) {
      expect(() => checkMarkdownBounds(markdown)).not.toThrow();
    }
    // Comments and tags in an HTML block count; 500 still convert.
    expect(failure(() => markdownToDoc(`<div>\n${'<span>a</span>'.repeat(251)}\n</div>`))).toBe('tooManyTags');
    expect(failure(() => markdownToDoc(`a ${'<!-- c -->'.repeat(MAX_MARKDOWN_HTML_TAGS + 1)}`))).toBe('tooManyTags');
    expect(failure(() => markdownToDoc(`<div>\n${'<span>a</span>'.repeat(249)}\n</div>`))).toBe('converted');
  });

  it('F2: lines inside a fence the check follows exactly are not measured; any other fence still is — the bound stays sound', { timeout: 60_000 }, () => {
    const yaml = Array.from({ length: 40 }, (_, i) => `${'  '.repeat(i)}- k${i}:`).join('\n');
    const quoted = '> '.repeat(40) + 'quoted';
    // Realistic code — YAML 40 levels deep, a `>` run — in a fence at the line start converts.
    expect(failure(() => markdownToDoc(`\`\`\`yaml\n${yaml}\n\`\`\`\n\n끝`))).toBe('converted');
    expect(failure(() => markdownToDoc(`~~~\n${quoted}\n~~~`))).toBe('converted');
    // A fence line at the line start ends a list item and opens a fence of its own — to marked too: 300,000 `>` there are
    // code, read at once.
    const codeAfterItem = (length: number) => `- \`\`\`\n\`\`\`\n${'>'.repeat(length)} x\n\`\`\``;
    expect(failure(() => markdownToDoc(codeAfterItem(300_000)))).toBe('converted');
    scalesLinearly(codeAfterItem(75_000), codeAfterItem(300_000), (markdown) => expect(failure(() => markdownToDoc(markdown))).toBe('converted'));
    // marked's own closing rule: "```~" closes, so what follows is measured again.
    expect(failure(() => markdownToDoc(`\`\`\`\na\n\`\`\`~\n${quoted}`))).toBe('tooDeep');
    // Fences the check cannot follow exactly keep the line check (a fence line may be text to marked there):
    const unfollowedAround = (inner: string) => [
      `   \`\`\`\n${inner}\n\`\`\``, // indented: it may sit in a list item that ends before the closing line
      `<!--\n\`\`\`\n-->\n\`\`\`\n${inner}\n\`\`\``, // after a line that may open an HTML block
      `\`\`\`\u2028\n\`\`\`\n${inner}\n\`\`\``, // U+2028 in an info string is a fence to marked
    ];
    const unfollowed = unfollowedAround(quoted);
    expect(unfollowed.map((markdown) => failure(() => markdownToDoc(markdown)))).toEqual(unfollowed.map(() => 'tooDeep'));
    // marked reads a lone CR as a line break: a deep quote after one is measured too.
    expect(failure(() => markdownToDoc(`x\r${'>'.repeat(300_000)} x`))).toBe('tooDeep');
    expect(failure(() => markdownToDoc(`x\r\n${'> '.repeat(MAX_MARKDOWN_NESTING + 1)}x`))).toBe('tooDeep');
    // At once (F-UX01-1): the same shapes with a deep quote at about a quarter of the size and at that size.
    const tooDeep = (markdown: string) => expect(failure(() => markdownToDoc(markdown))).toBe('tooDeep');
    unfollowedAround(`${'> '.repeat(10_000)}quoted`).forEach((small, i) =>
      scalesLinearly(small, unfollowedAround(`${'> '.repeat(40_000)}quoted`)[i]!, tooDeep));
    scalesLinearly(`x\r${'>'.repeat(75_000)} x`, `x\r${'>'.repeat(300_000)} x`, tooDeep);
    scalesLinearly(`x\r\n${'> '.repeat(10_000)}x`, `x\r\n${'> '.repeat(40_000)}x`, tooDeep);
  });

  it('F5: nesting written in HTML deeper than FR-355\'s 32 node levels is refused as tooDeep; 32 levels convert', () => {
    const quotes = (n: number) => `${'<blockquote>'.repeat(n)}x${'</blockquote>'.repeat(n)}`;
    expect(failure(() => markdownToDoc(quotes(40)))).toBe('tooDeep');
    // doc, 29 quotes, a paragraph and its text: 32 levels — one more quote is 33.
    expect(failure(() => markdownToDoc(quotes(29)))).toBe('converted');
    expect(failure(() => markdownToDoc(quotes(30)))).toBe('tooDeep');
    // The Markdown way to the same depth was already refused before parsing.
    expect(failure(() => markdownToDoc(`${'> '.repeat(40)}x`))).toBe('tooDeep');
  });

  it('R6: every failure on the way becomes MarkdownConversionError("invalid") — a parser RangeError too', () => {
    const parse = vi.spyOn(MarkdownManager.prototype, 'parse');
    parse.mockImplementationOnce(() => {
      throw new RangeError('Maximum call stack size exceeded');
    });
    expect(failure(() => markdownToDoc('# 제목'))).toBe('invalid');
    parse.mockImplementationOnce(() => {
      throw new Error('Failed to parse HTML in markdown');
    });
    expect(failure(() => markdownToDoc('<b>x</b>'))).toBe('invalid');
    parse.mockRestore();
    // The bounds read the text with marked as well (F-FU02-1): a failure there is `invalid` too.
    const blockPass = vi.spyOn(Lexer.prototype, 'blockTokens').mockImplementationOnce(() => {
      throw new RangeError('Maximum call stack size exceeded');
    });
    expect(failure(() => markdownToDoc('보통 글'))).toBe('invalid');
    blockPass.mockRestore();
    // The next conversions are unaffected (the count of refused HTML starts again at 0).
    expect(markdownToDoc('<a href="javascript:alert(1)">h</a>').refused).toBe(1);
    expect(markdownToDoc('보통 글').refused).toBe(0);
  });
});

describe('wiki Markdown converter — refused addresses and hostile HTML (W13 review R4, R7)', () => {
  it('R4: one refused link per link (whatever marks split its text), and links and images written in HTML count', () => {
    expect(markdownToDoc('[**굵은** 보통 _기울임_](javascript:alert(1))').refused).toBe(1);
    expect(markdownToDoc('[a](javascript:x) [b](javascript:x)').refused).toBe(2);
    expect(markdownToDoc('<a href="javascript:alert(1)">html 링크</a> 와 <img src="https://evil.example/a.png">').refused).toBe(2);
    expect(markdownToDoc('<img src="https://evil.example/b.png">').refused).toBe(1);
    expect(markdownToDoc(`<p><a href="https://example.com">좋은 링크</a></p>\n\n<img src="${PREVIEW_B}">`).refused).toBe(0);
  });

  it('R7: script, iframe, event handlers and styles in Markdown leave only allowlisted nodes, marks and attributes', () => {
    const NODE_ATTRS: Record<string, string[]> = {
      doc: [], paragraph: [], text: [], heading: ['level'], blockquote: [], bulletList: [], orderedList: ['start', 'type'],
      listItem: [], codeBlock: ['language'], horizontalRule: [], hardBreak: [], image: ['src', 'alt', 'title', 'width', 'height'],
      table: [], tableRow: [], tableCell: ['colspan', 'rowspan', 'colwidth'], tableHeader: ['colspan', 'rowspan', 'colwidth'],
    };
    const MARK_ATTRS: Record<string, string[]> = { bold: [], italic: [], strike: [], code: [], underline: [], link: ['href', 'target', 'rel', 'class'] };
    const { doc } = markdownToDoc(HOSTILE_MARKDOWN);
    const walkAll = (node: JSONContent) => {
      expect(Object.keys(NODE_ATTRS)).toContain(node.type);
      expect(NODE_ATTRS[node.type ?? '']).toEqual(expect.arrayContaining(Object.keys(node.attrs ?? {})));
      for (const mark of node.marks ?? []) {
        expect(Object.keys(MARK_ATTRS)).toContain(mark.type);
        expect(MARK_ATTRS[mark.type]).toEqual(expect.arrayContaining(Object.keys(mark.attrs ?? {})));
      }
      node.content?.forEach(walkAll);
    };
    walkAll(doc);
    expect(findAll(doc, 'image').map((node) => node.attrs)).toEqual([{ src: PREVIEW_B, alt: '그림', title: null, width: null, height: null }]);
    expect(findAll(doc, 'link').map((mark) => mark.attrs)).toEqual([{ href: 'https://example.com', ...LINK_ATTRS }]);
    // No attribute value carries a handler, a style or an outside address.
    const values: unknown[] = [];
    walk(doc, (node) => values.push(...Object.values<unknown>(node.attrs ?? {})));
    expect(JSON.stringify(values)).not.toMatch(/alert|evil|color|width:|_self|\bopener\b/);
  });
});

/** marked's tokens as text, the link reference definitions included: two readings are the same when these are. */
const reading = (tokens: TokensList): string => JSON.stringify([tokens, tokens.links]);

/** Every token of a reading, nested ones too: list items, table cells, inline tokens. */
function allTokens(tokens: readonly unknown[]): Record<string, unknown>[] {
  const found: Record<string, unknown>[] = [];
  const stack: unknown[] = [...tokens];
  while (stack.length > 0) {
    const item = stack.pop();
    if (Array.isArray(item)) {
      stack.push(...(item as unknown[]));
    } else if (typeof item === 'object' && item !== null) {
      const token = item as Record<string, unknown>;
      found.push(token);
      stack.push(...[token['tokens'], token['items'], token['header'], token['rows']].filter(Array.isArray));
    }
  }
  return found;
}

/**
 * What the unpatched table tokenize did to a reading besides its tokens (review R1, D-141). Where a line had a code span
 * with a `|`, it read every line up to the next blank line with `marked` again — on the reader's own lexer — wherever its
 * first test passed, and when that gave no table at the start it gave nothing. That second reading left its traces:
 * - `swallowed` — a table it did read took the line after it into its source (header, delimiter row, rows, one line more);
 *   its count of the table's lines did that for any table it read whose next line starts another block — with or
 *   without a second reading — until D-144, after which no table of the reader holds such a line (a D-144 test);
 * - `truncated` — a paragraph, heading or list text whose inline tokens are not its whole text: the second reading queued
 *   its own inline texts, and `marked` merging two lines of text then updated the wrong queued text;
 * - `definitions` — link definitions it registered first, which `marked` then keeps out of the tokens.
 */
function secondReadingTraces(tokens: TokensList): { swallowed: number; truncated: number; definitions: number } {
  const all = allTokens(tokens);
  const raws = (children: unknown): string => (children as { raw?: unknown }[]).map((child) => (typeof child.raw === 'string' ? child.raw : '')).join('');
  return {
    swallowed: all.filter((token) => token['type'] === 'table' && String(token['raw']).replace(/\n+$/, '').split('\n').length > 2 + (token['rows'] as unknown[]).length).length,
    truncated: all.filter(
      (token) => ['paragraph', 'heading', 'text'].includes(String(token['type'])) && Array.isArray(token['tokens']) && token['tokens'].length > 0 && raws(token['tokens']) !== token['text'],
    ).length,
    definitions: all.filter((token) => token['type'] === 'def').length,
  };
}

/**
 * The one change to the reading F-FU02-1 makes besides Q2 (review R1, D-141): the table tokenizer reads a table and the
 * line after it only, and only where `marked`'s table rule matches a table — no second reading of the rest — so a trace
 * of that second reading is gone: a swallowed line, a truncated text or a missing definition is kept. (What a kept line
 * reads as is new content, so only the drop is checked.) D-144 drops the swallowed line of a table the extension reads
 * itself too; the differential tests tell those apart first, by D-144's reference ({@link withCountedTableLines}).
 */
function dropsSecondReadingTrace(tokens: TokensList, unpatched: TokensList): boolean {
  const now = secondReadingTraces(tokens);
  const before = secondReadingTraces(unpatched);
  return now.swallowed < before.swallowed || now.truncated < before.truncated || now.definitions > before.definitions;
}

/** The top-level blocks of a reading: type and source. */
const blocks = (tokens: TokensList): [string, string][] => tokens.map((token): [string, string] => [token.type, token.raw]);

/**
 * The top-level block types of a reading, space tokens left out: the wiki's ordered-list tokenizer keeps a blank line
 * after its list in the list, where plain `marked` gives a space token (as #788 of {@link R1_SEEDED_READINGS}).
 */
const blockTypes = (tokens: TokensList): string[] => tokens.map((token) => token.type).filter((type) => type !== 'space');

const INDENTATION = { style: 'space', size: 2 } as const;

/** A converter on a marked instance of its own, as the wiki's are (the option is typed as marked's callable global). */
function ownManager(extensions: Extensions): MarkdownManager {
  return new MarkdownManager({ marked: new Marked() as unknown as typeof marked, extensions, indentation: INDENTATION });
}

/** The wiki's extensions exactly as `wiki-schema.ts` makes them, with only the table's Markdown `start` replaced. */
function withTableStart(start: (upstream: (src: string) => number, src: string) => number): Extensions {
  return wikiExtensions().map((extension) => {
    if (extension.name !== 'table' || !(extension instanceof TiptapNode)) {
      return extension;
    }
    const tokenizer = getExtensionField<MarkdownTokenizer>(extension, 'markdownTokenizer');
    const upstream = tokenizer.start;
    if (typeof upstream !== 'function') {
      throw new Error('the table tokenizer has no start function');
    }
    return extension.extend({ markdownTokenizer: { ...tokenizer, start: (src: string) => start(upstream, src) } });
  });
}

/** `extensions` with only the table's Markdown tokenizer changed (D-144's references). */
function withTableTokenizer(extensions: Extensions, change: (tokenizer: MarkdownTokenizer) => MarkdownTokenizer): Extensions {
  return extensions.map((extension) => {
    if (extension.name !== 'table' || !(extension instanceof TiptapNode)) {
      return extension;
    }
    return extension.extend({ markdownTokenizer: change(getExtensionField<MarkdownTokenizer>(extension, 'markdownTokenizer')) });
  });
}

/**
 * D-144's reference — written here, not taken from the module: `extensions` (the wiki's as `wiki-schema.ts` makes them,
 * or {@link withTableStart}'s Q2 variant) with only the table's `tokenize` handed a helper whose `blockTokens` gives a
 * table token that ends with a line break without that line break. `@tiptap/extension-table` 3.35.1 counts the table's
 * source lines as `raw.split('\n').length` and takes that many lines of the text — the empty piece after a trailing line
 * break counted one line more, the line that ended the table. The rest of the unpatched tokenize, its second reading of
 * every line up to the next blank line included, is kept.
 */
function withCountedTableLines(extensions: Extensions): Extensions {
  return withTableTokenizer(extensions, (tokenizer) => ({
    ...tokenizer,
    tokenize: (src: string, tokens: MarkdownToken[], helper: MarkdownLexerConfiguration) =>
      tokenizer.tokenize(src, tokens, {
        ...helper,
        blockTokens: (text: string) => {
          const block = helper.blockTokens(text);
          const table = block[0];
          return table?.type === 'table' && table.raw?.endsWith('\n') ? [{ ...table, raw: table.raw.slice(0, -1) }, ...block.slice(1)] : block;
        },
      }),
  }));
}

/** The wiki's extensions with the table extension reading no Markdown at all: `marked` reads every table itself. */
const markedTablesOnly = (): Extensions => withTableTokenizer(wikiExtensions(), (tokenizer) => ({ ...tokenizer, start: () => -1, tokenize: () => undefined }));

/** A seeded generator (mulberry32): the same texts on every run, so a difference found reproduces. */
function seededRandom(seed: number): (below: number) => number {
  let state = seed >>> 0;
  return (below) => {
    state = (state + 0x6d2b79f5) >>> 0;
    let mixed = Math.imul(state ^ (state >>> 15), state | 1);
    mixed ^= mixed + Math.imul(mixed ^ (mixed >>> 7), mixed | 61);
    return ((mixed ^ (mixed >>> 14)) >>> 0) % below;
  };
}

/** Markdown-significant atoms — underline tags, code, emphasis, links, escapes, tables, line breaks, addresses — and plain ones. */
const ATOMS = [
  '<u>', '</u>', '<U>', '</U>', '`', '``', '*', '**', '_', '__', '[', ']', '(', ')', '\\', '|', '-', '--', ':', '~~', '!',
  '\n', '\n', '\n\n', '  \n', ' ', ' ', 'a', 'b', 'x y', '가나', 'https://example.com/a_(b)', 'www.example.com',
  'someone@example.com', '<someone@example.com>', '<https://example.com>', '# ', '> ', '- ', '1. ', '2) ', '```', '<b>',
  '</b>', '<!-- c -->', '&lt;', '\t', '[r]: https://example.com/r',
];

/** `count` texts of 1 to 40 atoms each. */
function generatedTexts(count: number, seed: number): string[] {
  const random = seededRandom(seed);
  return Array.from({ length: count }, () => Array.from({ length: 1 + random(40) }, () => ATOMS[random(ATOMS.length)]).join(''));
}

/**
 * `count` texts shaped like tables: a header row (a quarter of them one cell without a `|`), a delimiter row (a fifth
 * of them with another number of columns), up to three rows — a third of their cells a code span holding a `|` —
 * sometimes a line before and text after, every other cell made of up to three atoms of one line.
 */
function generatedTables(count: number, seed: number): string[] {
  const random = seededRandom(seed);
  const inline = ATOMS.filter((atom) => !atom.includes('\n'));
  const atoms = () => Array.from({ length: random(4) }, () => inline[random(inline.length)]).join('');
  const cell = () => (random(3) === 0 ? `\`${atoms()}|${atoms()}\`` : atoms());
  const edge = () => (random(2) === 0 ? '|' : '');
  const row = (columns: number) => `${edge()}${Array.from({ length: columns }, cell).join('|')}${edge()}`;
  const delimiter = (columns: number) => `${edge()}${Array.from({ length: columns }, () => [':-', '-', '--:', ':-:', ' - '][random(5)]).join('|')}${edge()}`;
  return Array.from({ length: count }, () => {
    const columns = 1 + random(4);
    const delimiterColumns = random(5) === 0 ? Math.max(1, columns + random(3) - 1) : columns;
    const lines = [
      ...(random(3) === 0 ? [`${atoms()}x`] : []),
      random(4) === 0 ? `${atoms().replaceAll('|', '')}h` : row(columns),
      delimiter(delimiterColumns),
      ...Array.from({ length: random(4) }, () => row(1 + random(4))),
    ];
    return lines.join('\n') + (random(3) === 0 ? `\n${atoms()}\n\n${atoms()}` : '');
  });
}

/**
 * Tables the table extension reads itself (a line with a `|` and a code span — it escapes the code's `|` first): with a
 * header line without a `|` too, which only the extension's own first test (the delimiter row) lets through. [4] and [7]
 * end with a line that starts another block (a heading; a fence with a line after it): the extension took it into the
 * table's source until D-144 ({@link d144Fixtures}).
 */
const EXTENSION_TABLES = [
  'a\n-|\n`b|c`',
  'Name\n-|\n`a|b`\n\n끝',
  'h\n|-\n| `x|y` |',
  '| a | `b|c` |\n|-|-|\n| `d|e` | f |',
  '| 왼 | 가운데 | 오른 |\n|:-|:-:|-:|\n| `1|2` | 2 | 3 |\n# 뒤',
  // Review 2 R3: the table ended by a fence-like line — the extension reads one character past that line's break
  // (`tableReach`), so a blank line after it ends the extension's text there as in the whole text: ``` before a line
  // break is a fence to marked, at the end of a text a row.
  '| `a|b` |\n|-|\n```\n\nx',
  '| `a|b` |\n|-|\n```',
  '| `a|b` |\n|-|\n```\nx',
  '| `a|b` |\n|-|\n~~~\n\nx',
];

/** A line holding `|` before a delimiter row it does not match: plain marked reads both as one paragraph. */
const longTableLine = (length: number): string => `${'a'.repeat(length)}|b\n-|-|-`;

/**
 * Q2 (decided 2026-12-19, D-141): the inputs whose tokens change — the table extension's `start` cut the paragraph
 * after one character before a line like these (and cost the square of the line); now they read as written.
 */
const Q2_TABLE_LINES = ['ab|c\n-|-|-', 'ab|c\n-|-|-\nmore', longTableLine(40), '문단 | 하나\n|-|-|-|'];

/**
 * Review R1: line pairs shaped like a table that is none, written again and again without a blank line — the unpatched
 * tokenize scanned to the next blank line at each (a heading line), and read the rest again where a line held a code
 * span with a `|` (the square, the cube of the text) — and tables the extension reads itself, each ended by a heading.
 */
const R1_HEADING_PAIRS = '# h\n-|-\n';
const R1_CODE_HEADING_PAIRS = '# `a|b`\n-|-\n';
const R1_CODE_TABLES = '| `a|b` |\n|-|\n# h\n';

/**
 * Review R1 (D-141): the inputs whose tokens change now that the table tokenizer reads only a table and the line after
 * it — a table whose own lines hold no code span with a `|`, ended by a heading or a quote, with such a code span on a
 * later line before the next blank line. The unpatched tokenize read that table itself and its source swallowed the
 * line that ended it (the heading was lost); now marked reads the table and the line stays, as plain marked reads it.
 */
const R1_TABLE_READINGS = ['a|b\n-|-\n# h\n`x|y`', 'a|b\n-|-\n> q\n`x|y` z', '| a | b |\n|-|-|\n| 1 | 2 |\n## 뒤\n끝 `|`'];

/**
 * Review 3 R3: a link definition whose label holds a `|`, its destination on the next line (a delimiter row), and a code
 * span with a `|` after them — the unpatched tokenize registered the definition in its second reading first, and `marked`
 * then kept it out of the tokens; now the definition is kept, as plain `marked` reads it.
 */
const R1_DEFINITION_READING = '[a|b]:\n|-|-|\n`x|y`';

/**
 * Review 2 R1: table-shaped line pairs whose header has another number of cells than the delimiter row has columns,
 * written again and again without a blank line. `marked`'s table rule matches their rows to the end of the text at each
 * pair (its cell count rejects the table only after that), and where those rows hold a `` ` `` the cycle-2 table
 * tokenizer let the extension read all of them again from every pair — the cube of the text. Plain `marked`'s own block
 * pass costs the square of this shape (D-141 known limitations), so it is timed where that part is still noise.
 */
/**
 * Review 2 R2: the seeded tables ({@link generatedTables}`(1200, 1219)`, by index) that read without a trace of the
 * unpatched second reading, and their top-level blocks: null where they are the blocks plain `marked` reads. #788's list
 * is the wiki's ordered-list tokenizer's, which keeps the blank after `:` in the list (plain `marked` puts it in a space
 * token). Cycle 2 read 8 of them so; #163, #387, #724 and #1122 joined in cycle 3 (review 2 R1): their pairs form no table,
 * so the extension no longer reads them a second time — the text its second reading truncated is whole, every top-level
 * block as before.
 */
const R1_SEEDED_READINGS: Record<number, [string, string][] | null> = {
  163: null,
  204: null,
  372: null,
  387: null,
  418: null,
  483: null,
  724: null,
  788: [
    ['paragraph', '&lt;x\n'],
    ['table', '|[r]: https://example.com/r||\n|:-:|:-:\n'],
    ['list', '1. [r]: https://example.com/r|\n| b<b>|(</b>|&lt;|\n|`(x y|[b`|<!-- c -->\n: \n\n'],
    ['heading', '# 2) &lt;'],
  ],
  809: null,
  891: null,
  1122: null,
  1140: null,
};

/**
 * D-144: the fixtures ({@link markdownFixtures}) that read differently now, by identity — a table the extension reads
 * itself, ended without a blank line by a line that starts another block (a heading; a fence with more lines after it):
 * the unpatched tokenize took that line into the table's source, D-144 reads it as a block of its own, as its reference
 * ({@link withCountedTableLines}) does.
 */
const d144Fixtures = (): string[] => [EXTENSION_TABLES[4]!, EXTENSION_TABLES[7]!, R1_CODE_TABLES.repeat(100)];
/** D-144: how many of the 2,400 generated texts ({@link generatedTexts}`(2400, 20_261_219)`) read differently now — none. */
const D144_GENERATED_TEXTS = 0;
/**
 * D-144: the seeded tables ({@link generatedTables}`(1200, 1219)`, by index) that read differently now — each as D-144's
 * reference reads it, the line that ended the table (which the expected reading's table swallowed) a block of its own.
 * Disjoint from {@link R1_SEEDED_READINGS}, which D-144 leaves as they were.
 */
const D144_SEEDED_READINGS: number[] = [
  55, 107, 182, 240, 243, 277, 382, 454, 501, 504, 576, 599, 600, 608, 733, 787, 839, 849, 865, 913, 924, 946, 967, 1008, 1104, 1106, 1136, 1165, 1197,
];

const R2_CODE_MISMATCH_PAIRS ='`a|b`\n-|-|-\n';
const R2_MISMATCH_PAIRS = 'a|b\n-|-|-\n';
const R2_CODE_LINE = '`|`\n';

/**
 * Review 3 R1: a header line the wiki's ordered-list tokenizer takes for a list item — a letter or Roman marker, ten or
 * more digits, indentation; plain `marked` reads none of them as a list — before a delimiter row and a `$$` line, which
 * ends that list item (the tokenizer's interrupter) but is a table row to `marked`, written again and again. The cycle-3
 * table guard read the two lines with plain `marked`, took them for a table, and `marked`'s table rule then matched the
 * rows to the end of the text at every pair (the square of the text) — and where a line held a code span with a `|`, the
 * extension read them all again (the cube). The ordered-list tokenizer reads its item first; no table forms.
 */
const R3_LIST_MATH = 'a. b|c\n|-|-|\n$$\n';
const R3_LIST_CODE_MATH = 'a. b|`c|d`\n|-|-|\n$$\n';
/** The same with the other markers only the wiki's ordered-list tokenizer reads: Roman, ten digits, indentation. */
const R3_LIST_MATH_VARIANTS = ['iv. b|c\n|-|-|\n$$\n', '1234567890. b|c\n|-|-|\n$$\n', '  a. b|c\n|-|-|\n$$\n', 'B) b|c\n|-|-|\n$$\n'];

const STORED_SHAPES: Record<string, (units: number) => JSONContent> = {
  paragraphs: (units) => ({ type: 'doc', content: Array.from({ length: units }, () => para(text('x'))) }),
  escapes: (units) => ({ type: 'doc', content: [para(text('x*'.repeat(units)))] }),
  codeMarks: (units) => ({
    type: 'doc',
    content: [para(...Array.from({ length: units }, (_, i) => (i % 2 === 0 ? text('b', [{ type: 'code' }]) : text(' x'))))],
  }),
};

/** FR-355's largest table: 500 rows of 20 cells (a header row first), each cell holding a code mark and a link. */
function largestTableDoc(): JSONContent {
  const cell = (type: string, row: number, column: number): JSONContent => ({
    type,
    attrs: { colspan: 1, rowspan: 1, colwidth: null },
    content: [para(text(`k${row}_${column}`, [{ type: 'code' }]), text(' '), text(`링크 ${row}`, link(`https://example.com/${row}/${column}`)))],
  });
  const rows = Array.from({ length: 500 }, (_, row) => ({
    type: 'tableRow',
    content: Array.from({ length: 20 }, (_, column) => cell(row === 0 ? 'tableHeader' : 'tableCell', row, column)),
  }));
  return { type: 'doc', content: [{ type: 'table', content: rows }, para(text('끝'))] };
}

/** A paragraph of `unit` repeated to about `bytes` (ASCII units). */
const filled = (unit: string, bytes: number): string => unit.repeat(Math.floor(bytes / unit.length));

/**
 * Every Markdown text the tests of this file convert or check, in their order (a scaling shape at its small size), and
 * the Markdown of every fixture document — the differential corpus of F-FU02-1. Keep it in step with new fixtures.
 * {@link R1_TABLE_READINGS} read differently by design and have a test of their own.
 */
function markdownFixtures(): string[] {
  const quoted = '> '.repeat(40) + 'quoted';
  const yaml = Array.from({ length: 40 }, (_, i) => `${'  '.repeat(i)}- k${i}:`).join('\n');
  const unfollowedAround = (inner: string) => [`   \`\`\`\n${inner}\n\`\`\``, `<!--\n\`\`\`\n-->\n\`\`\`\n${inner}\n\`\`\``, `\`\`\`\u2028\n\`\`\`\n${inner}\n\`\`\``]; // U+2028 in an info string is a fence to marked
  const quotes = (n: number) => `${'<blockquote>'.repeat(n)}x${'</blockquote>'.repeat(n)}`;
  return [
    // W13, AC-374 — and R1, R2: the Markdown of the fixture documents
    ...[docFrom(ROUND_TRIP_HTML), docFrom(FLATTEN_HTML), codeBlocksDoc(), blockStartsDoc(), headingBreakDoc(), keptHeadingsDoc()].map(docToMarkdown),
    ...[imageAltDoc(), linkAddressesDoc(), SPACED_LINK_DOC].map(docToMarkdown),
    REFUSED_ADDRESSES_MARKDOWN,
    NORMALISED_MARKDOWN,
    '',
    NESTED_TABLE_MARKDOWN,
    ESCAPED_ALT_MARKDOWN,
    // R3: sizes and nesting
    'a'.repeat(MAX_REQUEST_BYTES + 1),
    '가'.repeat(Math.floor(MAX_REQUEST_BYTES / 3) + 1),
    'a'.repeat(1000),
    ...[MAX_MARKDOWN_NESTING, 14, 15, MAX_MARKDOWN_NESTING + 1, 300].map((depth) => nestedList(depth, '  ')),
    nestedList(14, '    '),
    `${'- '.repeat(1250)}x`,
    `${'>'.repeat(75_000)} x`,
    Array.from({ length: 100 }, (_, i) => `> ${'  '.repeat(i)}- x`).join('\n'),
    '- '.repeat(100),
    // W14, F1, F2, F5: tags, fences, HTML nesting
    'x <b>'.repeat(1024),
    'x <b>'.repeat(MAX_MARKDOWN_HTML_TAGS + 1),
    'x <b>'.repeat(MAX_MARKDOWN_HTML_TAGS),
    FENCED_HTML_MARKDOWN,
    ...f1Probes('x <b>'.repeat(1024)),
    `\`${'<b>'.repeat(600)}\``,
    `    ${'<i>'.repeat(600)}`,
    `- item\n\n  \`\`\`\n  ${'<u>'.repeat(600)}\n  \`\`\``,
    `<div>\n${'<span>a</span>'.repeat(251)}\n</div>`,
    `a ${'<!-- c -->'.repeat(MAX_MARKDOWN_HTML_TAGS + 1)}`,
    `<div>\n${'<span>a</span>'.repeat(249)}\n</div>`,
    `\`\`\`yaml\n${yaml}\n\`\`\`\n\n끝`,
    `~~~\n${quoted}\n~~~`,
    `- \`\`\`\n\`\`\`\n${'>'.repeat(75_000)} x\n\`\`\``,
    `\`\`\`\na\n\`\`\`~\n${quoted}`,
    ...unfollowedAround(quoted),
    `x\r${'>'.repeat(75_000)} x`,
    `x\r\n${'> '.repeat(MAX_MARKDOWN_NESTING + 1)}x`,
    quotes(40),
    quotes(29),
    quotes(30),
    `${'> '.repeat(40)}x`,
    // R6, R4, R7
    '# 제목',
    '<b>x</b>',
    '<a href="javascript:alert(1)">h</a>',
    '보통 글',
    '[**굵은** 보통 _기울임_](javascript:alert(1))',
    '[a](javascript:x) [b](javascript:x)',
    '<a href="javascript:alert(1)">html 링크</a> 와 <img src="https://evil.example/a.png">',
    '<img src="https://evil.example/b.png">',
    `<p><a href="https://example.com">좋은 링크</a></p>\n\n<img src="${PREVIEW_B}">`,
    HOSTILE_MARKDOWN,
    // F-FU02-1 (below)
    ...Q2_TABLE_LINES,
    ...EXTENSION_TABLES,
    'a <u>b</u>\n\n1. x\n\n| a | `b|c` |\n|-|-|',
    'x\n\n'.repeat(1000),
    '# h\n'.repeat(1000),
    'x *b* '.repeat(1024),
    ...['x `b` ', 'x \\* '].map((unit) => unit.repeat(512)),
    R1_HEADING_PAIRS.repeat(500),
    R1_CODE_HEADING_PAIRS.repeat(100),
    R1_CODE_TABLES.repeat(100),
    R2_CODE_MISMATCH_PAIRS.repeat(50),
    R2_MISMATCH_PAIRS.repeat(50) + R2_CODE_LINE,
    R3_LIST_MATH.repeat(1200),
    R3_LIST_CODE_MATH.repeat(50),
    R3_LIST_MATH.repeat(100) + R2_CODE_LINE,
    ...R3_LIST_MATH_VARIANTS.flatMap((unit) => [unit.repeat(50), unit.repeat(3) + R2_CODE_LINE]),
    ...Object.values(STORED_SHAPES).map((build) => docToMarkdown(build(1000))),
    `1. x\n${`${'x \\* '.repeat(100)}\n`.repeat(5)}`,
    docToMarkdown(largestTableDoc()),
    `${filled('x \\* ', 4096)}\n\n`.repeat(16),
  ];
}

/** What {@link checkMarkdownBounds} may give a text: nothing (`converted`) or a bound — never a plain error (review R4). */
const BOUNDS_OUTCOMES = ['converted', 'tooLarge', 'tooDeep', 'tooDenseParagraph'];

/** Read inline by the converter — not refused before marked reads it (`tooLarge`, `tooDeep`) or before its inline pass. */
const lexedInline = (markdown: string): boolean => !['tooLarge', 'tooDeep', 'tooDenseParagraph'].includes(failure(() => checkMarkdownBounds(markdown)));

describe('wiki Markdown converter — linear or bounded on every path (F-FU02-1, D-141)', () => {
  it('F-FU02-1: every fixture of this file and 2,400 seeded texts give the tokens an unpatched reference reads — Q2 table lines read as written', { timeout: 120_000 }, () => {
    const reference = ownManager(wikiExtensions());
    const fixtures = markdownFixtures().filter(lexedInline);
    const generated = generatedTexts(2400, 20_261_219);
    expect(new Set(generated).size).toBeGreaterThan(2000);
    // Review R4: the bounds read every generated text with the converter's own reader — refused for a bound or not at all,
    // never a plain error (which markdownToDoc would turn into a silent 'invalid').
    for (const markdown of generated) {
      expect(BOUNDS_OUTCOMES, JSON.stringify(markdown)).toContain(failure(() => checkMarkdownBounds(markdown)));
    }
    const r2Pairs = [R2_CODE_MISMATCH_PAIRS.repeat(50), R2_MISMATCH_PAIRS.repeat(50) + R2_CODE_LINE];
    const differences = [...fixtures, ...generated].filter(
      (markdown) =>
        !Q2_TABLE_LINES.includes(markdown) && !r2Pairs.includes(markdown) && reading(markdownTokens(markdown)) !== reading(reference.instance.lexer(markdown)),
    );
    // D-144: a table the extension reads itself keeps the line that ends it. These texts read as D-144's reference reads
    // them — the unpatched extensions, the table counted by its own lines — and they are the only other differences:
    // the fixtures among them by identity, the generated ones by number (the same texts on every run).
    const d144Reference = ownManager(withCountedTableLines(wikiExtensions()));
    const d144 = differences.filter((markdown) => reading(markdownTokens(markdown)) === reading(d144Reference.instance.lexer(markdown)));
    expect(differences.filter((markdown) => !d144.includes(markdown))).toEqual([]);
    expect(d144.filter((markdown) => fixtures.includes(markdown))).toEqual(d144Fixtures());
    expect(d144.filter((markdown) => !fixtures.includes(markdown)).length).toBe(D144_GENERATED_TEXTS);
    // Each is the line D-144 restores: the unpatched reading's table swallowed it, and the top-level blocks are the ones
    // plain marked reads on the escaped text (the table extension's own reading).
    const plainMarked = new Marked();
    for (const markdown of d144) {
      expect(secondReadingTraces(reference.instance.lexer(markdown)).swallowed, JSON.stringify(markdown)).toBeGreaterThan(secondReadingTraces(markdownTokens(markdown)).swallowed);
      expect(blockTypes(markdownTokens(markdown)), JSON.stringify(markdown)).toEqual(blockTypes(plainMarked.lexer(preprocessTablePipes(markdown))));
    }
    // Review 2 R1: the unpatched start cut these pairs too — Q2: they read as the unpatched reader without that cut
    // reads them, which is how plain marked reads them.
    const q2Reference = ownManager(withTableStart(() => -1));
    for (const markdown of r2Pairs) {
      expect(fixtures).toContain(markdown);
      expect(reading(markdownTokens(markdown)), 'the unpatched start cuts these pairs').not.toBe(reading(reference.instance.lexer(markdown)));
      expect(reading(markdownTokens(markdown))).toBe(reading(q2Reference.instance.lexer(markdown)));
      expect(blocks(markdownTokens(markdown))).toEqual(blocks(new Marked().lexer(markdown)));
    }
    expect(EXTENSION_TABLES.map((markdown) => markdownTokens(markdown)[0]?.type)).toEqual(EXTENSION_TABLES.map(() => 'table'));
    const plain = new Marked();
    for (const markdown of Q2_TABLE_LINES) {
      expect(fixtures).toContain(markdown);
      expect(reading(markdownTokens(markdown)), 'the unpatched start cuts this paragraph').not.toBe(reading(reference.instance.lexer(markdown)));
      expect(blocks(markdownTokens(markdown))).toEqual([['paragraph', markdown]]);
      expect(blocks(plain.lexer(markdown))).toEqual([['paragraph', markdown]]);
    }
  });

  it('F-FU02-1: 1,200 seeded tables give the tokens the unpatched reference reads — or what Q2 reads, or the reading without a trace of its second reading (review R1)', { timeout: 120_000 }, () => {
    const cuts = { count: 0 };
    const reference = ownManager(
      withTableStart((upstream, src) => {
        const at = upstream(src);
        cuts.count += at === 0 ? 1 : 0;
        return at;
      }),
    );
    const q2Reference = ownManager(withTableStart(() => -1));
    // D-144's references, the unpatched one and its Q2 variant, each with the table counted by its own lines.
    const d144Reference = ownManager(withCountedTableLines(wikiExtensions()));
    const q2D144Reference = ownManager(withCountedTableLines(withTableStart(() => -1)));
    let cutTexts = 0;
    let codeTables = 0;
    const r1Readings: number[] = [];
    const d144Readings: number[] = [];
    const tables = generatedTables(1200, 1219);
    for (const [index, markdown] of tables.entries()) {
      const before = cuts.count;
      const unpatchedTokens = reference.instance.lexer(markdown);
      const cut = cuts.count > before;
      const expected = cut ? q2Reference.instance.lexer(markdown) : unpatchedTokens;
      const tokens = markdownTokens(markdown);
      const changed = reading(tokens) !== reading(expected);
      // D-144 first: a table the extension reads itself keeps the line that ends it — as D-144's reference reads it.
      const d144 = changed && reading(tokens) === reading((cut ? q2D144Reference : d144Reference).instance.lexer(markdown));
      const r1 = changed && !d144 && dropsSecondReadingTrace(tokens, expected);
      expect(reading(tokens), JSON.stringify(markdown)).toBe(d144 || r1 ? reading(tokens) : reading(expected));
      if (r1) {
        r1Readings.push(index);
      }
      if (d144) {
        d144Readings.push(index);
        // A line D-144 restores: the expected reading's table swallowed it, this one's does not. (Plain marked is no
        // oracle here: the wiki's ordered-list tokenizer reads a tab-indented `1.` line as a list wherever it stands,
        // where plain marked reads indented code.)
        expect(secondReadingTraces(tokens).swallowed, JSON.stringify(markdown)).toBe(0);
        expect(secondReadingTraces(expected).swallowed, JSON.stringify(markdown)).toBeGreaterThan(0);
      }
      expect(BOUNDS_OUTCOMES, JSON.stringify(markdown)).toContain(failure(() => checkMarkdownBounds(markdown))); // review R4
      cutTexts += cut ? 1 : 0;
      codeTables += tokens.some((token) => token.type === 'table' && token.raw.includes('`')) ? 1 : 0;
    }
    // Both kinds are many: Q2 lines, and tables with code spans (the ones the table extension reads itself).
    expect(cutTexts).toBeGreaterThan(100);
    expect(codeTables).toBeGreaterThan(100);
    // Review R1 (D-141), pinned by identity (review 2 R2): these read without a trace of the unpatched second reading —
    // the seeded tables are the same on every run, so another list means the reading changed — and each reads the
    // top-level blocks plain marked reads, or the ones recorded for it.
    expect(r1Readings).toEqual(Object.keys(R1_SEEDED_READINGS).map(Number));
    // D-144, pinned by index: the tables whose reading is D-144's reference's and not the expected one.
    expect(d144Readings).toEqual(D144_SEEDED_READINGS);
    expect(d144Readings.length).toBe(D144_SEEDED_READINGS.length);
    const plain = new Marked();
    for (const [index, recorded] of Object.entries(R1_SEEDED_READINGS)) {
      const markdown = tables[Number(index)]!;
      expect(blocks(markdownTokens(markdown)), JSON.stringify(markdown)).toEqual(recorded ?? blocks(plain.lexer(markdown)));
    }
  });

  it("F-FU02-1: neither converter registers a tokenizer on marked's global instance", () => {
    const doc = docFrom(ROUND_TRIP_HTML);
    expect(markdownToDoc(docToMarkdown(doc)).doc).toEqual(doc);
    expect(failure(() => markdownToDoc('a <u>b</u>\n\n1. x\n\n| a | `b|c` |\n|-|-|'))).toBe('converted');
    const extensions = marked.defaults.extensions;
    expect(extensions?.startInline?.length ?? 0).toBe(0);
    expect(extensions?.startBlock?.length ?? 0).toBe(0);
    expect(extensions?.inline?.length ?? 0).toBe(0);
    expect(extensions?.block?.length ?? 0).toBe(0);
  });

  it('F-FU02-1: block shapes convert in linear time — paragraphs, headings without blank lines, a long line before a delimiter row it does not match (Q2)', { timeout: 120_000 }, () => {
    const converted = (markdown: string) => expect(failure(() => markdownToDoc(markdown))).toBe('converted');
    scalesLinearly('x\n\n'.repeat(1000), 'x\n\n'.repeat(4000), converted);
    scalesLinearly('# h\n'.repeat(1000), '# h\n'.repeat(4000), converted);
    scalesLinearly(longTableLine(4000), longTableLine(16_000), converted);
    // Q2: the two lines are one paragraph, as written.
    const { doc } = markdownToDoc(longTableLine(3));
    expect(doc.content?.map((node) => node.type)).toEqual(['paragraph']);
    expect(findAll(doc, 'text').map((node) => node.text).join('')).toMatch(/^aaa\|b\s*-\|-\|-$/);
  });

  it('F-FU02-1 review R1: a heading line before a delimiter row, written again and again without a blank line, converts in linear time', { timeout: 120_000 }, () => {
    const converted = (markdown: string) => expect(failure(() => markdownToDoc(markdown))).toBe('converted');
    // Unpatched tokenize: 4,000 / 16,000 / 64,000 chars took 21 / 320 / 4,833 ms to lex in Node (review R1).
    scalesLinearly(R1_HEADING_PAIRS.repeat(500), R1_HEADING_PAIRS.repeat(2000), converted);
    expect(markdownToDoc(R1_HEADING_PAIRS.repeat(2)).doc.content?.map((node) => node.type)).toEqual(['heading', 'paragraph', 'heading', 'paragraph']);
  });

  it('F-FU02-1 review R1: the same with a code span holding a | in the heading converts in linear time', { timeout: 120_000 }, () => {
    const converted = (markdown: string) => expect(failure(() => markdownToDoc(markdown))).toBe('converted');
    // Unpatched tokenize: 1,200 / 2,400 / 4,800 chars took 66 / 463 / 3,601 ms to lex in Node — it read the rest of the
    // text again at each line (review R1).
    scalesLinearly(R1_CODE_HEADING_PAIRS.repeat(100), R1_CODE_HEADING_PAIRS.repeat(400), converted);
    const { doc } = markdownToDoc(R1_CODE_HEADING_PAIRS.repeat(2));
    expect(doc.content?.map((node) => node.type)).toEqual(['heading', 'paragraph', 'heading', 'paragraph']);
    expect(findAll(doc, 'text')[0]?.text).toBe('a|b');
  });

  it('F-FU02-1 review R1: tables the extension reads itself (a code span with a |), each ended by a heading, convert in linear time', { timeout: 120_000 }, () => {
    const converted = (markdown: string) => expect(failure(() => markdownToDoc(markdown))).toBe('converted');
    scalesLinearly(R1_CODE_TABLES.repeat(100), R1_CODE_TABLES.repeat(400), converted);
    // Each table ends at its own last line and the heading after it is a block of its own (D-144 — the unpatched
    // tokenize counted one line more and took the heading into the table).
    expect(markdownTokens(R1_CODE_TABLES.repeat(3)).map((token) => token.type).filter((type) => type !== 'space')).toEqual([
      'table',
      'heading',
      'table',
      'heading',
      'table',
      'heading',
    ]);
  });

  it('F-FU02-1 review 2 R1: a header with a code span holding a | before a delimiter row of more columns, written again and again, costs no more than plain marked', { timeout: 120_000 }, () => {
    const converted = (markdown: string) => expect(failure(() => markdownToDoc(markdown))).toBe('converted');
    // Cycle-2 table tokenizer (the shipped module in jsdom, review 2): 600 / 1,200 / 2,400 / 4,800 chars took 13 / 79 /
    // 567 / 4,166 ms to lex — plain marked 0.2 / 0.6 / 2.0 / 7.2 ms (D-141).
    scalesLinearly(R2_CODE_MISMATCH_PAIRS.repeat(50), R2_CODE_MISMATCH_PAIRS.repeat(200), converted);
    // No table — the extension escapes the code span's | and still counts one cell against three columns: paragraphs,
    // as plain marked reads them, the code span whole.
    const markdown = R2_CODE_MISMATCH_PAIRS.repeat(3);
    expect(blocks(markdownTokens(markdown))).toEqual(blocks(new Marked().lexer(markdown)));
    const { doc } = markdownToDoc(markdown);
    expect(new Set(doc.content?.map((node) => node.type))).toEqual(new Set(['paragraph']));
    expect(findAll(doc, 'text').filter((node) => node.marks?.some((mark) => mark.type === 'code')).map((node) => node.text)).toEqual(['a|b', 'a|b', 'a|b']);
  });

  it('F-FU02-1 review 2 R1: a header line before a delimiter row of more columns, written again and again, then one code span holding a |, costs no more than plain marked', { timeout: 120_000 }, () => {
    const converted = (markdown: string) => expect(failure(() => markdownToDoc(markdown))).toBe('converted');
    // Cycle-2 table tokenizer (the shipped module in jsdom, review 2): 504 / 1,004 / 2,004 / 4,004 chars took 8 / 53 /
    // 376 / 2,817 ms to lex — plain marked 0.2 / 0.5 / 1.9 / 7.0 ms (D-141).
    scalesLinearly(R2_MISMATCH_PAIRS.repeat(50) + R2_CODE_LINE, R2_MISMATCH_PAIRS.repeat(200) + R2_CODE_LINE, converted);
    const markdown = R2_MISMATCH_PAIRS.repeat(3) + R2_CODE_LINE;
    expect(blocks(markdownTokens(markdown))).toEqual(blocks(new Marked().lexer(markdown)));
    expect(markdownTokens(markdown).some((token) => token.type === 'table')).toBe(false);
    expect(findAll(markdownToDoc(markdown).doc, 'text').map((node) => node.text).join('')).toContain('|');
  });

  it('F-FU02-1 review 3 R1: a header line the wiki\'s ordered-list tokenizer claims, before a delimiter row and a $$ line, written again and again, never lets the table guard scan the rows', () => {
    const reference = ownManager(wikiExtensions());
    // Cycle-3 table guard (the shipped module in jsdom, review 3 and evidence c4-timings-before.txt): 12,800 / 51,200 /
    // 204,800 chars took 18 / 227 / 3,557 ms to lex — plain marked 2.2 / 8.3 / 39.5 ms: marked's table rule matched the
    // rows to the end of the text at every pair. Now it matches none of them. The guard is checked here by what the table
    // rule matched; the reading as a whole stayed the square of this text — marked's own paragraph rule scanned those
    // rows from every $$ line (D-141 known limitations ⑦) — until the reader got a paragraph rule of its own (D-143):
    // its scaling runs are the D-143 tests below.
    for (const unit of [R3_LIST_MATH, ...R3_LIST_MATH_VARIANTS]) {
      const markdown = unit.repeat(1200);
      expect(tableRuleMatched(() => markdownTokens(markdown)), JSON.stringify(unit)).toBeLessThan(markdown.length);
      expect(failure(() => markdownToDoc(unit.repeat(100)))).toBe('converted');
    }
    // The reading is the unpatched reader's: the ordered-list tokenizer's lists and the $$ paragraphs — no table.
    for (const unit of [R3_LIST_MATH, ...R3_LIST_MATH_VARIANTS]) {
      const markdown = unit.repeat(3);
      expect(blocks(markdownTokens(markdown)), JSON.stringify(unit)).toEqual(blocks(reference.instance.lexer(markdown)));
      expect(markdownTokens(markdown).map((token) => token.type)).toEqual(['list', 'paragraph', 'list', 'paragraph', 'list', 'paragraph']);
    }
  });

  it('F-FU02-1 review 3 R1: the same with a code span holding a | in the list item costs no more than plain marked', { timeout: 120_000 }, () => {
    const reference = ownManager(wikiExtensions());
    const converted = (markdown: string) => expect(failure(() => markdownToDoc(markdown))).toBe('converted');
    // Cycle-3 table guard: 1,000 / 4,000 / 8,000 chars took 18 / 717 / 5,108 ms to lex — plain marked 0.3 / 2.8 / 10.1
    // ms, its own block pass the square of this shape (D-141 known limitations), so it is timed where that is noise.
    scalesLinearly(R3_LIST_CODE_MATH.repeat(50), R3_LIST_CODE_MATH.repeat(200), converted);
    const markdown = R3_LIST_CODE_MATH.repeat(3);
    expect(blocks(markdownTokens(markdown))).toEqual(blocks(reference.instance.lexer(markdown)));
    expect(markdownTokens(markdown).some((token) => token.type === 'table')).toBe(false);
    const { doc } = markdownToDoc(markdown);
    expect(findAll(doc, 'text').filter((node) => node.marks?.some((mark) => mark.type === 'code')).map((node) => node.text)).toEqual(['c|d', 'c|d', 'c|d']);
  });

  it('F-FU02-1 review 3 R1: the $$ shape written again and again, then one code span holding a |, costs no more than plain marked', { timeout: 120_000 }, () => {
    const reference = ownManager(wikiExtensions());
    const converted = (markdown: string) => expect(failure(() => markdownToDoc(markdown))).toBe('converted');
    // Cycle-3 table guard: 1,604 / 6,404 chars took 72 / 3,261 ms to lex — plain marked 0.3 / 1.0 ms.
    scalesLinearly(R3_LIST_MATH.repeat(100) + R2_CODE_LINE, R3_LIST_MATH.repeat(400) + R2_CODE_LINE, converted);
    const markdown = R3_LIST_MATH.repeat(3) + R2_CODE_LINE;
    expect(blocks(markdownTokens(markdown))).toEqual(blocks(reference.instance.lexer(markdown)));
    expect(markdownTokens(markdown).some((token) => token.type === 'table')).toBe(false);
  });

  it('F-FU02-1 review R1: a table without a code span keeps the line that ends it when a later line holds one — as plain marked reads it', () => {
    const reference = ownManager(wikiExtensions());
    const plain = new Marked();
    for (const markdown of R1_TABLE_READINGS) {
      expect(reading(markdownTokens(markdown)), 'the unpatched tokenize swallowed the line').not.toBe(reading(reference.instance.lexer(markdown)));
      expect(blocks(markdownTokens(markdown))).toEqual(blocks(plain.lexer(markdown)));
    }
    const { doc } = markdownToDoc(R1_TABLE_READINGS[0]!);
    expect(doc.content?.map((node) => node.type)).toEqual(['table', 'heading', 'paragraph']);
    // Review 3 R3: a definition the unpatched second reading kept out of the tokens is kept, as plain marked reads it.
    expect(reading(markdownTokens(R1_DEFINITION_READING)), 'the unpatched tokenize kept the definition out').not.toBe(
      reading(reference.instance.lexer(R1_DEFINITION_READING)),
    );
    expect(blocks(markdownTokens(R1_DEFINITION_READING))).toEqual(blocks(plain.lexer(R1_DEFINITION_READING)));
    expect(markdownTokens(R1_DEFINITION_READING)[0]?.type).toBe('def');
  });

  it('F-FU02-1: inline shapes in one paragraph convert without a cost of the converter\'s own — emphasis, code spans, escapes', { timeout: 120_000 }, () => {
    const converted = (markdown: string) => expect(failure(() => markdownToDoc(markdown))).toBe('converted');
    scalesLinearly('x *b* '.repeat(1024), 'x *b* '.repeat(4096), converted);
    // Code spans and escapes are not linear in plain marked either: it copies the paragraph once per such character
    // (bounded by MAX_MARKDOWN_MASKING_COST — D-141). Measured in jsdom on the development machine (review R2), fastest of
    // 7: 1,024 → 4,096 units ×7.0 ('x `b` ', 2.4 → 17.0 ms) and ×8.2 ('x \\* ', 1.6 → 12.8 ms) — under the limit only
    // through the noise floor; 512 → 2,048 units ×5.0 and ×5.5, which stays under it on slower or loaded hardware too,
    // where the small run is over the floor. The masking's share grows with the paragraph, so do not raise these sizes.
    for (const unit of ['x `b` ', 'x \\* ']) {
      scalesLinearly(unit.repeat(512), unit.repeat(2048), converted);
    }
  });

  it('F-FU02-1: Markdown made from stored documents converts in linear time — 4,000 paragraphs, an escape-dense paragraph, code marks', { timeout: 120_000 }, () => {
    for (const build of Object.values(STORED_SHAPES)) {
      const small = build(1000);
      const large = build(4000);
      // A stored page reads back as it was.
      expect(markdownToDoc(docToMarkdown(large)).doc).toEqual(large);
      const converts = (doc: JSONContent) => () => expect(failure(() => markdownToDoc(docToMarkdown(doc)))).toBe('converted');
      runsScaleLinearly(docToMarkdown(small).length, docToMarkdown(large).length, converts(small), converts(large));
    }
  });

  it('F-FU02-1 tooDenseParagraph: a paragraph too long for the \\ ` < [ characters it holds is refused at once, near 1 MiB too; realistic pages still convert', { timeout: 120_000 }, () => {
    expect(MAX_MARKDOWN_MASKING_COST).toBe(2 ** 31);
    const refused = (markdown: string) => expect(failure(() => markdownToDoc(markdown))).toBe('tooDenseParagraph');
    const nearMiB = filled('x \\* ', MAX_REQUEST_BYTES);
    expect(utf8Length(nearMiB)).toBeGreaterThan(MAX_REQUEST_BYTES - 5);
    const parse = vi.spyOn(MarkdownManager.prototype, 'parse');
    scalesLinearly(filled('x \\* ', MAX_REQUEST_BYTES / 4), nearMiB, refused);
    // Every marker of marked's masking pass counts — code spans, tags, links — wherever the paragraph sits; an ordered
    // list item's text, which the list extension lexes during the block pass, counts whole however many lines it has.
    const half = filled('x \\* ', MAX_REQUEST_BYTES / 2);
    for (const markdown of [
      filled('x `b` ', MAX_REQUEST_BYTES),
      filled('x <b>', MAX_REQUEST_BYTES),
      filled('x [a](b) ', MAX_REQUEST_BYTES),
      `1. ${half}`,
      `1. x\n${`${'x \\* '.repeat(100)}\n`.repeat(500)}`,
      `- ${half}`,
      `> ${half}`,
      `# ${half}`,
      `| a |\n| - |\n| ${half} |`,
    ]) {
      refused(markdown);
    }
    // A stored page reaches it too: the serialiser escapes `*` — "x*" × 200,000 is written "x\*" × 200,000 (c2-R4).
    refused(docToMarkdown({ type: 'doc', content: [para(text('x*'.repeat(200_000)))] }));
    // The bound itself: 32,768 escapes in 65,536 characters are 2³¹ and convert; one character more is refused.
    refused(`${'\\*'.repeat(32_768)}x`);
    expect(parse).not.toHaveBeenCalled();
    parse.mockRestore();
    expect(markdownToDoc('\\*'.repeat(32_768)).doc.content).toEqual([para(text('*'.repeat(32_768)))]);
    // Realistic pages convert: the round trip, 500 unclosed tags in one paragraph, fenced HTML, FR-355's largest table
    // with code and a link in every cell, and the near-1 MiB text's characters in paragraphs of 4 KiB.
    const converted = (markdown: string) => expect(failure(() => markdownToDoc(markdown))).toBe('converted');
    converted(docToMarkdown(docFrom(ROUND_TRIP_HTML)));
    converted('x <b>'.repeat(MAX_MARKDOWN_HTML_TAGS));
    converted(FENCED_HTML_MARKDOWN);
    const table = largestTableDoc();
    expect(markdownToDoc(docToMarkdown(table)).doc).toEqual(table);
    converted(`${filled('x \\* ', 4096)}\n\n`.repeat(16));
  });
});

/**
 * D-143: atoms that start a block or interrupt a paragraph — table cells and delimiter rows, the list markers `marked`
 * and the wiki's ordered-list tokenizer read, `$$`, headings, quotes, fences, rules, HTML blocks, code spans, link
 * definitions, indentation — and line breaks, often (a paragraph rule decides at every line break).
 */
const PARAGRAPH_ATOMS = [
  '|', '-', ':', ' ', '  ', '    ', '\t', '\n', '\n', '\n', '\n', '\n', '\n\n', ' \n', 'a. ', 'iv. ', 'B) ', '1. ', '2) ',
  '1234567890. ', '- ', '* ', '+ ', '$$', '# ', '## ', '> ', '```', '~~~', '<div>', '</div>', '<!--', '<pre>', '|-|-|',
  '-|-', '-|-|-', ':-:', '---', '***', '===', '`', 'b|c', '`c|d`', 'x', '가', '[a]: b',
];

/** `count` texts of 1 to 40 {@link PARAGRAPH_ATOMS} each — seeded, the same on every run. */
function paragraphInterrupts(count: number, seed: number): string[] {
  const random = seededRandom(seed);
  return Array.from({ length: count }, () => Array.from({ length: 1 + random(40) }, () => PARAGRAPH_ATOMS[random(PARAGRAPH_ATOMS.length)]).join(''));
}

/**
 * D-143's corpus: every fixture of this file that `marked` reads (`lexedInline` — the paragraph rule is used in its
 * block pass), the F-FU02-1 seeded texts and tables, every Q2_/R1_/R2_/R3_ shape (alone and written 20 times), the ⑦
 * family at 200 units (larger sizes run marked's own quadratic rule in the reference) and 3,000 seeded paragraph
 * interrupts.
 */
function paragraphCorpus(fixtures: readonly string[]): string[] {
  const shapes = [
    ...Q2_TABLE_LINES,
    R1_HEADING_PAIRS,
    R1_CODE_HEADING_PAIRS,
    R1_CODE_TABLES,
    ...R1_TABLE_READINGS,
    R1_DEFINITION_READING,
    R2_CODE_MISMATCH_PAIRS,
    R2_MISMATCH_PAIRS,
    R2_CODE_LINE,
    R3_LIST_MATH,
    R3_LIST_CODE_MATH,
    ...R3_LIST_MATH_VARIANTS,
  ];
  return [
    ...fixtures.filter(lexedInline),
    ...generatedTexts(2400, 20_261_219),
    ...generatedTables(1200, 1219),
    ...shapes.flatMap((shape) => [shape, shape.repeat(20)]),
    ...[R3_LIST_MATH, R3_LIST_CODE_MATH, ...R3_LIST_MATH_VARIANTS].map((unit) => unit.repeat(200)),
    ...paragraphInterrupts(3000, 143),
  ];
}

/**
 * {@link reading} of the converter's own reader, or the error it threw. Some seeded paragraph interrupts throw, with
 * `marked`'s own paragraph rule as well (the same 11 texts, the same error — evidence d143-reader-throws.txt): `marked`
 * 17.0.6's quote tokenizer reads a quote's last list again with its own list rule, which a wiki ordered list (`a.`, ten
 * digits) does not match. `markdownToDoc` gives `invalid` for them (R6); D-143 leaves this as it was.
 */
function readingOrError(markdown: string): string {
  try {
    return reading(markdownTokens(markdown));
  } catch (error) {
    return `threw ${String(error)}`;
  }
}

/** What a conversion gave: `converted` and the document, or the reason it was refused. */
function conversion(markdown: string): string {
  let doc = '';
  const outcome = failure(() => {
    doc = JSON.stringify(markdownToDoc(markdown));
  });
  return `${outcome} ${doc}`;
}

describe("wiki Markdown converter — the reader's own paragraph rule (D-143)", () => {
  it('D-143: the ⑦ family — a header line the ordered-list tokenizer claims, a delimiter row and a $$ line, written again and again — is read in linear time (51,200 vs 204,800 chars)', { timeout: 120_000 }, () => {
    // d3d0ec3 (marked's own GFM paragraph rule, evidence d143-timings-before.txt — jsdom): R3_LIST_MATH × 3,200 / × 12,800
    // took 116.0 / 1,573.6 ms in markdownTokens — plain marked 7.7 / 37.4 ms. Its table interrupter matched the rows after
    // every $$ line to the end of the text.
    for (const unit of [R3_LIST_MATH, ...R3_LIST_MATH_VARIANTS]) {
      scalesLinearly(unit.repeat(3200), unit.repeat(12800), (markdown) => expect(markdownTokens(markdown)[0]?.type, JSON.stringify(unit)).toBe('list'));
    }
  });

  it('D-143: the ⑦ family converts in linear time — markdownToDoc', { timeout: 120_000 }, () => {
    // d3d0ec3: R3_LIST_MATH × 800 / × 3,200 took 35.1 / 354.5 ms in markdownToDoc (×10.1) — it reads the text three times
    // (the bounds' block pass, the tag count, the parse), each with the paragraph rule (evidence d143-timings-before.txt).
    const converted = (markdown: string) => expect(failure(() => markdownToDoc(markdown))).toBe('converted');
    for (const unit of [R3_LIST_MATH, ...R3_LIST_MATH_VARIANTS]) {
      scalesLinearly(unit.repeat(800), unit.repeat(3200), converted);
    }
  });

  it("D-143: the reader's paragraph rule is marked's GFM paragraph rule with the embedded table rule's rows group — and only it — replaced by (?:\\n|$)", () => {
    const paragraph = Lexer.rules.block.gfm.paragraph;
    // As marked's edit() embeds one rule in another: every ^ that does not follow a [ removed.
    const table = Lexer.rules.block.gfm.table.source.replace(/(^|[^[])\^/g, '$1');
    expect(paragraph.source.split(table).length - 1, 'the table rule embedded in the paragraph rule').toBe(1);
    const rows = table.indexOf('(?:\\n((?:(?! *\\n|');
    expect(rows, 'the rows group of the table rule').toBeGreaterThan(0);
    const tail = table.slice(rows);
    expect(tail.endsWith('\\n*|$)')).toBe(true);
    // The rows and the blank lines after them may match nothing: inside a lookahead the group holds exactly where a line
    // break or the end of the text follows the delimiter row — which is what replaces it.
    for (const after of ['', '\n', '\nx', '\n\n', '\n| a |', '\n# h', 'x', ' ', '|', '-', ' \n']) {
      expect(new RegExp(`^${tail}`).test(after), JSON.stringify(after)).toBe(/^(?:\n|$)/.test(after));
    }
    expect(READER_PARAGRAPH_RULE).not.toBeNull();
    expect(READER_PARAGRAPH_RULE).not.toBe(paragraph);
    expect(READER_PARAGRAPH_RULE?.flags).toBe(paragraph.flags);
    const at = paragraph.source.indexOf(table);
    expect(READER_PARAGRAPH_RULE?.source).toBe(`${paragraph.source.slice(0, at)}${table.slice(0, rows)}(?:\\n|$)${paragraph.source.slice(at + table.length)}`);
  });

  it("D-143: every text of the corpus reads the same tokens — and every fixture the same document — as with marked's own paragraph rule (the reading of d3d0ec3)", { timeout: 120_000 }, () => {
    const rule = READER_PARAGRAPH_RULE;
    if (rule === null) {
      throw new Error('the reader has no paragraph rule of its own');
    }
    const fixtures = markdownFixtures();
    const corpus = paragraphCorpus(fixtures);
    expect(corpus.length).toBeGreaterThan(6600);
    const read = () => ({ tokens: corpus.map(readingOrError), docs: fixtures.map(conversion) });
    const now = read();
    // d3d0ec3's reader: the same converter, its paragraph decisions made by marked's own GFM rule.
    const gfmParagraph = Lexer.rules.block.gfm.paragraph;
    let delegated = 0;
    const spy = vi.spyOn(rule, 'exec').mockImplementation((src: string) => {
      delegated += 1;
      return gfmParagraph.exec(src);
    });
    let before: ReturnType<typeof read>;
    try {
      before = read();
    } finally {
      spy.mockRestore();
    }
    expect(delegated, "the reader's paragraph rule is on the reading path").toBeGreaterThan(0);
    expect(corpus.filter((_, i) => now.tokens[i] !== before.tokens[i])).toEqual([]);
    expect(fixtures.filter((_, i) => now.docs[i] !== before.docs[i])).toEqual([]);
  });

  it("D-143: shadow — every decision of the reader's paragraph rule over the corpus is the one marked's own GFM paragraph rule makes on the same source", { timeout: 120_000 }, () => {
    const rule = READER_PARAGRAPH_RULE;
    if (rule === null) {
      throw new Error('the reader has no paragraph rule of its own');
    }
    const own = new RegExp(rule.source, rule.flags); // no g or y flag: no state, the same matches
    const gfmParagraph = Lexer.rules.block.gfm.paragraph;
    const decision = (match: RegExpExecArray | null) => JSON.stringify(match === null ? null : [match[0], match[1]]);
    const differences: string[] = [];
    let decisions = 0;
    const spy = vi.spyOn(rule, 'exec').mockImplementation((src: string) => {
      const mine = own.exec(src);
      decisions += 1;
      if (decision(mine) !== decision(gfmParagraph.exec(src))) {
        differences.push(src.slice(0, 200));
      }
      return mine;
    });
    try {
      paragraphCorpus(markdownFixtures()).forEach(readingOrError); // a throw ends that text's decisions, both rules alike
    } finally {
      spy.mockRestore();
    }
    expect(differences).toEqual([]);
    expect(decisions).toBeGreaterThanOrEqual(10_000);
  });

  it("D-143: the paragraph rule is the reader's alone — marked's global instance and its GFM rules keep marked's own", () => {
    const gfmParagraph = Lexer.rules.block.gfm.paragraph;
    const source = gfmParagraph.source;
    const doc = docFrom(ROUND_TRIP_HTML);
    expect(markdownToDoc(docToMarkdown(doc)).doc).toEqual(doc);
    expect(failure(() => markdownToDoc(R3_LIST_MATH.repeat(3)))).toBe('converted');
    const tokenizer = marked.defaults.tokenizer ?? null;
    expect(tokenizer === null || !Object.hasOwn(tokenizer, 'paragraph'), "marked's global instance has no paragraph override").toBe(true);
    expect(Lexer.rules.block.gfm.paragraph).toBe(gfmParagraph);
    expect(Lexer.rules.block.gfm.paragraph.source).toBe(source);
    expect(READER_PARAGRAPH_RULE).not.toBe(gfmParagraph);
    // marked's global instance reads the ⑦ shape as plain marked does: one table, no $$ paragraphs.
    const markdown = R3_LIST_MATH.repeat(3);
    expect(blocks(marked.lexer(markdown))).toEqual(blocks(new Marked().lexer(markdown)));
    expect(marked.lexer(markdown)[0]?.type).toBe('table');
  });
});

/** D-144: a table the table extension reads itself — its header holds a code span with a `|`, which it escapes first. */
const D144_TABLE = '| `a|b` |\n|-|\n';
/** The same with a row, which holds such a code span too. */
const D144_TABLE_WITH_ROW = '| `a|b` |\n|-|\n| `c|d` |\n';

/**
 * D-144: lines that end such a table without a blank line — each starts a block `marked`'s table rule keeps out of the
 * rows (ATX heading, quote, list item `-` `*` `+` `1.` `1)`, fence, thematic break, indented code, HTML block) — with the
 * document node each becomes and its text (null: an HTML block whose document holds nothing of the line itself).
 * `@tiptap/extension-table` 3.35.1 took each into the table's source, and the line was lost (D-141 known limitations ⑤).
 */
const D144_ENDING_LINES: readonly { line: string; node: string | null; text: string }[] = [
  { line: '# h', node: 'heading', text: 'h' },
  { line: '> q', node: 'blockquote', text: 'q' },
  { line: '- l', node: 'bulletList', text: 'l' },
  { line: '* l', node: 'bulletList', text: 'l' },
  { line: '+ l', node: 'bulletList', text: 'l' },
  { line: '1. l', node: 'orderedList', text: 'l' },
  { line: '1) l', node: 'orderedList', text: 'l' },
  { line: '```\nx', node: 'codeBlock', text: 'x' },
  { line: '~~~\nx', node: 'codeBlock', text: 'x' },
  { line: '---', node: 'horizontalRule', text: '' },
  { line: '***', node: 'horizontalRule', text: '' },
  { line: '___', node: 'horizontalRule', text: '' },
  { line: '    code', node: 'codeBlock', text: 'code' },
  { line: '\tcode', node: 'codeBlock', text: 'code' },
  { line: '<div>d</div>', node: 'paragraph', text: 'd' },
  { line: '<div>', node: null, text: '' },
  { line: '<!-- c -->', node: null, text: '' },
];

/** The lines of a token's source, the line breaks at its end left out. */
const sourceLines = (raw: string): number => raw.replace(/\n+$/, '').split('\n').length;

/** The text of a document node, its descendants' texts joined. */
const nodeText = (node: JSONContent | undefined): string => (node === undefined ? '' : findAll(node, 'text').map((child) => child.text).join(''));

describe('wiki Markdown converter — a table the table extension reads itself keeps the line after it (D-144)', () => {
  it('D-144: the line that ends a table the extension reads itself is a block of its own — every kind, at the end of the text or before more — as plain marked reads it after a table', () => {
    const plain = new Marked();
    const cases = D144_ENDING_LINES.flatMap((ending) =>
      [D144_TABLE, D144_TABLE_WITH_ROW].flatMap((table) => [`${table}${ending.line}`, `${table}${ending.line}\nafter`].map((markdown) => ({ ...ending, table, markdown }))),
    );
    for (const { line, node, text: content, table, markdown } of cases) {
      const tokens = markdownTokens(markdown);
      const label = JSON.stringify(markdown);
      // marked reads the escaped text — every code span's | escaped, the table extension's own reading — this way.
      expect(tokens.map((token) => token.type), label).toEqual(plain.lexer(preprocessTablePipes(markdown)).map((token) => token.type));
      const first = tokens[0] as Partial<Tokens.Table> | undefined;
      expect(first?.type, label).toBe('table');
      expect(sourceLines(first?.raw ?? ''), `${label}: the table's source is its own lines`).toBe(2 + (first?.rows?.length ?? 0));
      expect(tokens[1]?.raw.startsWith(line.split('\n')[0]!), `${label}: the line is the next block's`).toBe(true);
      // The document is the one of a blank line between the table and the line — what the serialiser writes.
      const { doc } = markdownToDoc(markdown);
      expect(doc, label).toEqual(markdownToDoc(markdown.replace(table, `${table}\n`)).doc);
      expect(doc.content?.[0]?.type, label).toBe('table');
      if (node !== null) {
        expect(doc.content?.[1]?.type, label).toBe(node);
        expect(nodeText(doc.content?.[1]), label).toContain(content);
      }
    }
    // The example of the card: a heading right after the table.
    const { doc } = markdownToDoc(`${D144_TABLE}# h`);
    expect(doc.content?.map((child) => child.type).slice(0, 2)).toEqual(['table', 'heading']);
    expect(nodeText(doc.content?.[1])).toBe('h');
    expect(findAll(doc, 'text').find((child) => child.marks?.some((mark) => mark.type === 'code'))?.text).toBe('a|b');
    // A table marked reads itself, ended by a line holding such a code span (the extension then reads the table too).
    const endedByCode = '| a |\n|-|\n# `x|y`';
    expect(markdownTokens(endedByCode).map((token) => token.type)).toEqual(['table', 'heading']);
    expect(nodeText(markdownToDoc(endedByCode).doc.content?.[1])).toBe('x|y');
  });

  it('D-144: everything else reads token for token as before — a blank line or the end of the text after the table, fence-like last lines, rows, tables marked reads itself', () => {
    const reference = ownManager(wikiExtensions());
    const unchanged = [
      D144_TABLE,
      D144_TABLE.slice(0, -1),
      `${D144_TABLE}\n# h`,
      `${D144_TABLE}\n\n# h\n`,
      `${D144_TABLE_WITH_ROW}\n> q`,
      D144_TABLE_WITH_ROW,
      EXTENSION_TABLES[5]!, // ``` before a blank line: a row, as in the whole text
      EXTENSION_TABLES[6]!, // ``` at the end of the text: a row
      EXTENSION_TABLES[8]!, // ~~~ before a blank line: a row
      `${D144_TABLE}2. l\nx`, // not a list marked's table rule keeps out: rows
      `${D144_TABLE}<b>x</b>\nx`, // inline HTML: rows
      `${D144_TABLE}para\nx`,
      `${D144_TABLE}#nohash\nx`,
      // Tables marked reads itself: no code span with a | anywhere.
      '| a |\n|-|\n# h',
      'a|b\n-|-\n> q\nx',
      '| a | b |\n|-|-|\n| 1 | 2 |\n- l',
    ];
    for (const markdown of unchanged) {
      expect(reading(markdownTokens(markdown)), JSON.stringify(markdown)).toBe(reading(reference.instance.lexer(markdown)));
    }
    // R1_TABLE_READINGS: marked reads these tables itself (a later line holds the code span) — D-141 review R1 made them
    // read as plain marked reads them, which the unpatched reference does not; they read as a reader whose table
    // extension reads nothing.
    const markedOnly = ownManager(markedTablesOnly());
    const plain = new Marked();
    for (const markdown of R1_TABLE_READINGS) {
      expect(reading(markdownTokens(markdown)), JSON.stringify(markdown)).toBe(reading(markedOnly.instance.lexer(markdown)));
      expect(blocks(markdownTokens(markdown))).toEqual(blocks(plain.lexer(markdown)));
    }
  });

  it('D-144: a spaces-only line that ends such a table is a blank line — the document of an empty line there, and no table holds it', () => {
    const spaced = `${D144_TABLE}   \nx`;
    expect(JSON.stringify(markdownToDoc(spaced).doc)).toBe(JSON.stringify(markdownToDoc(`${D144_TABLE}\nx`).doc));
    const tables = allTokens(markdownTokens(spaced)).filter((token) => token['type'] === 'table');
    expect(tables).toHaveLength(1);
    expect(tables.filter((token) => String(token['raw']).includes('   '))).toEqual([]);
    expect(blocks(markdownTokens(spaced))).toEqual([
      ['table', '| `a|b` |\n|-|'],
      ['space', '\n   \n'],
      ['paragraph', 'x'],
    ]);
  });

  it('D-144: no table swallows a line — every fixture, 2,400 seeded texts and 1,200 seeded tables', { timeout: 120_000 }, () => {
    const texts = [...markdownFixtures().filter(lexedInline), ...generatedTexts(2400, 20_261_219), ...generatedTables(1200, 1219)];
    const swallowing = texts.filter((markdown) => secondReadingTraces(markdownTokens(markdown)).swallowed > 0);
    expect(swallowing).toEqual([]);
  });

  it('D-144: a stored page — a table whose cell holds a code mark with a |, a heading right after it — is written with a blank line between them and reads back as it was', () => {
    const cell = (type: string, ...content: JSONContent[]): JSONContent => ({ type, attrs: { colspan: 1, rowspan: 1, colwidth: null }, content: [para(...content)] });
    const doc = editorDoc(
      {
        type: 'table',
        content: [
          { type: 'tableRow', content: [cell('tableHeader', text('a|b', [{ type: 'code' }])), cell('tableHeader', text('h2'))] },
          { type: 'tableRow', content: [cell('tableCell', text('c|d', [{ type: 'code' }])), cell('tableCell', text('e'))] },
        ],
      },
      heading(1, text('h')),
    );
    const markdown = docToMarkdown(doc);
    expect(markdown).toMatch(/\|\n\n+# h\n/);
    expect(markdownToDoc(markdown).doc).toEqual(doc);
  });

  it('D-144: tables the extension reads itself, each ended by a thematic break, indented code, an HTML comment or a closed fence, convert in linear time — each ending line a block of its own', { timeout: 120_000 }, () => {
    const converted = (markdown: string) => expect(failure(() => markdownToDoc(markdown))).toBe('converted');
    // Measured (D-144, fastest runs): markdownToDoc × 100 → × 400 units (jsdom, fastest of 7) — rule 3.8 → 13.2 ms, indented
    // code 2.8 → 11.7, comment 37.8 → 121.1, closed fence 2.7 → 10.5 (×3.2–×4.2); plain marked on the escaped text (Node,
    // fastest of 15) × 100 / 400 / 1,600 units 0.11–0.16 / 0.44–0.54 / 1.89–2.05 ms.
    for (const [ending, block] of [
      ['---', 'hr'],
      ['    code', 'code'],
      ['<!-- c -->', 'html'],
      ['```\nx\n```', 'code'],
    ] as const) {
      const unit = `${D144_TABLE}${ending}\n`;
      scalesLinearly(unit.repeat(100), unit.repeat(400), converted);
      expect(blockTypes(markdownTokens(unit.repeat(3))), JSON.stringify(unit)).toEqual(['table', block, 'table', block, 'table', block]);
    }
  });

  it('D-144: the same ended by a quote or a list item — whose lazy lines take the tables after them, as plain marked reads the escaped text — converts in linear time', { timeout: 120_000 }, () => {
    const converted = (markdown: string) => expect(failure(() => markdownToDoc(markdown))).toBe('converted');
    // Plain marked on the escaped text is linear here too (Node, fastest of 15): × 100 / 400 / 1,600 units — quote 0.20 /
    // 0.89 / 4.76 ms, `- ` list 0.34 / 1.43 / 5.62 ms, `1. ` list 0.34 / 1.36 / 5.69 ms — so these take scalesLinearly,
    // not the "no more than plain marked" sizes. markdownToDoc × 100 → × 400 (jsdom, fastest of 7): quote 2.6 → 11.0 ms,
    // `- ` 3.5 → 12.9, `1. ` 1.3 → 5.5 (×3.7–×4.2).
    const plain = new Marked();
    for (const [ending, block] of [
      ['> q', 'blockquote'],
      ['- l', 'list'],
      ['1. l', 'list'],
    ] as const) {
      const unit = `${D144_TABLE}${ending}\n`;
      scalesLinearly(unit.repeat(100), unit.repeat(400), converted);
      const markdown = unit.repeat(3);
      expect(blockTypes(markdownTokens(markdown)), JSON.stringify(unit)).toEqual(['table', block]);
      expect(blockTypes(markdownTokens(markdown)), JSON.stringify(unit)).toEqual(blockTypes(plain.lexer(preprocessTablePipes(markdown))));
    }
  });

  it("D-144 F-R1: the paragraph rule's derivation gives null, never a throw, for rules shaped otherwise — and marked's rules give READER_PARAGRAPH_RULE", () => {
    // marked's rules: the same source and flags as the reader's rule.
    const derived = linearParagraphRule(Lexer.rules.block.gfm.table, Lexer.rules.block.gfm.paragraph);
    expect(derived).toBeInstanceOf(RegExp);
    expect(derived?.source).toBe(READER_PARAGRAPH_RULE?.source);
    expect(derived?.flags).toBe(READER_PARAGRAPH_RULE?.flags);
    // A table rule shaped like marked's — its rows group at the top level, ending the rule — in a paragraph rule that
    // refers to the rows' capture by number (`u`: a reference to a group that is gone is a SyntaxError).
    const rows = '(?:\\n((?:(?! *\\n|b).*(?:\\n|$))*)\\n*|$)';
    const rowsCapture = '\\1';
    const table = new RegExp(`^a\\n-${rows}`);
    const paragraph = new RegExp(`^x(?:a\\n-${rows})${rowsCapture}`, 'u');
    expect(() => new RegExp(`^x(?:a\\n-(?:\\n|$))${rowsCapture}`, 'u'), 'the spliced source is no regular expression').toThrow(SyntaxError);
    expect(linearParagraphRule(table, paragraph)).toBeNull();
    // The rows group inside a group of the table rule — the source still ends with the rows group's end.
    const grouped = new RegExp(`^(a(?:\\n((?:(?! *\\n|b).*(?:\\n|$))*))x\\n*|$)`);
    expect(grouped.source.endsWith('\\n*|$)')).toBe(true);
    expect(grouped.source.indexOf('(?:\\n((?:(?! *\\n|')).toBeGreaterThan(0);
    expect(linearParagraphRule(grouped, new RegExp(`^p(?!${grouped.source.slice(1)})`))).toBeNull();
    // A pair shaped right derives: the rows group replaced, the flags kept.
    expect(linearParagraphRule(table, new RegExp(`^x(?!a\\n-${rows})`, 'i'))?.source).toBe('^x(?!a\\n-(?:\\n|$))');
    expect(linearParagraphRule(table, new RegExp(`^x(?!a\\n-${rows})`, 'i'))?.flags).toBe('i');
  });

  it("D-144 F-R2: plain marked with the reader's paragraph tokenizer reads as plain marked — seeded paragraph interrupts and texts, four option sets", { timeout: 120_000 }, () => {
    // The token is marked's Tokenizer.paragraph's, copied (D-143): pinned here against marked itself. Its trim of a
    // trailing line break never applies under the GFM rule — the rule's [1] ends with [^\n]+ — so keeping that line break
    // reads the same (an equivalent mutant, D-144); trimming the last character always, or reading pedantic and non-GFM
    // text with the GFM rule, does not (evidence mutation-r2.txt).
    const texts = [...paragraphInterrupts(3000, 143), ...generatedTexts(2400, 20_261_219)];
    const readingOf = (instance: Marked, markdown: string): string => {
      try {
        return reading(instance.lexer(markdown));
      } catch (error) {
        return `threw ${String(error)}`;
      }
    };
    let calls = 0;
    const counted = function (this: Tokenizer, src: string): ReturnType<typeof linearParagraph> {
      calls += 1;
      return linearParagraph.call(this, src);
    };
    const differences: string[] = [];
    for (const options of [{}, { gfm: false }, { pedantic: true }, { breaks: true }]) {
      const before = calls;
      const plain = new Marked({ ...options });
      const reader = new Marked({ ...options, tokenizer: { paragraph: counted } });
      for (const markdown of texts) {
        if (readingOf(reader, markdown) !== readingOf(plain, markdown)) {
          differences.push(`${JSON.stringify(options)} ${JSON.stringify(markdown)}`);
        }
      }
      if (Object.keys(options).length === 0) {
        expect(calls - before, 'the paragraph tokenizer ran').toBeGreaterThan(0);
      }
    }
    expect(differences).toEqual([]);
  });
});
