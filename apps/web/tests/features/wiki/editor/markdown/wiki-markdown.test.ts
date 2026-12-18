import { Editor, type JSONContent } from '@tiptap/core';
import { MarkdownManager } from '@tiptap/markdown';
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest';

import { MAX_REQUEST_BYTES } from '@/features/wiki/editor/document-size';
import {
  checkMarkdownBounds,
  codeFence,
  docToMarkdown,
  escapeLineStart,
  flattenForMarkdown,
  hasMarkdownLosses,
  linkDestination,
  MAX_MARKDOWN_HTML_TAGS,
  MAX_MARKDOWN_NESTING,
  MarkdownConversionError,
  markdownLosses,
  markdownToDoc,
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
    const doc = docFrom(
      '<p><strong><u>굵은 밑줄</u></strong> <u>밑줄</u></p><ol type="i" start="0"><li><p>로마</p></li></ol>' +
        '<table><tbody><tr><th colspan="2"><p>머리 2칸</p></th></tr>' +
        '<tr><td rowspan="2"><p>2행</p></td><td><p>b</p></td></tr><tr><td><p>c</p></td></tr></tbody></table>',
    );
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
    const { doc, refused } = markdownToDoc(
      '[나쁜 링크](javascript:alert(1)) <JAVASCRIPT:alert(2)> [좋은 링크](https://example.com)\n\n' +
        '![밖 그림](https://example.com/a.png)\n\n' +
        `![내려받기 그림](/api/v1/wiki/files/${FILE_B}/download)\n\n<a href="javascript:alert(3)">html 링크</a>`,
    );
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
    const { doc, refused } = markdownToDoc(
      '```JSON\n{"a": 1}\n```\n\n```c_cpp\nint a;\n```\n\n```ts\nconst a = 1;\n```\n\n' +
        `[링크](https://example.com/x "제목") 사이 ![${'😀'.repeat(501)}](${PREVIEW_B} "그림 제목") 뒤\n\n` +
        `- ![목록 그림](${PREVIEW_B})`,
    );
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
    expect(() =>
      markdownToDoc('<table><tr><td><blockquote><table><tr><td>안</td></tr></table></blockquote></td></tr></table>'),
    ).toThrow(MarkdownConversionError);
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
/** 4x the input: linear work takes about 4x the time, quadratic about 16x. */
const SCALING_RATIO_LIMIT = 8;
/** Below this the small run is timer and GC noise, not work: it counts as this much. */
const SCALING_NOISE_FLOOR_MS = 5;
/** A hang, not load — far above any loaded run. */
const SCALING_CEILING_MS = 10_000;

/**
 * "Refused (or read) at once" as a complexity check, not a wall-clock budget (F-UX01-1, FU-02 — a 1000 ms budget failed
 * at 1247 ms and 1015 ms while other suites loaded the machine). The same input shape at two sizes about 4x apart, run
 * interleaved {@link SCALING_ROUNDS} times: the fastest large run may take less than {@link SCALING_RATIO_LIMIT} times
 * the fastest small one (at least {@link SCALING_NOISE_FLOOR_MS}) — a linear check passes, a quadratic one does not —
 * and less than {@link SCALING_CEILING_MS}. `check` holds the outcome assertion and runs on every round.
 */
function scalesLinearly(small: string, large: string, check: (markdown: string) => void): void {
  const grows = large.length / small.length;
  expect(grows, 'the large input is about 4x the small one').toBeGreaterThan(3.5);
  expect(grows, 'the large input is about 4x the small one').toBeLessThan(4.5);
  const timed = (markdown: string) => timedRun(markdown, check);
  let fastestSmall = Number.POSITIVE_INFINITY;
  let fastestLarge = Number.POSITIVE_INFINITY;
  for (let round = 0; round < SCALING_ROUNDS; round += 1) {
    fastestSmall = Math.min(fastestSmall, timed(small));
    fastestLarge = Math.min(fastestLarge, timed(large));
  }
  const measured = `${large.length} chars in ${fastestLarge.toFixed(1)} ms, ${small.length} chars in ${fastestSmall.toFixed(1)} ms`;
  expect(fastestLarge, `a hang — ${measured}`).toBeLessThan(SCALING_CEILING_MS);
  expect(fastestLarge / Math.max(fastestSmall, SCALING_NOISE_FLOOR_MS), `grows faster than linear — ${measured}`).toBeLessThan(SCALING_RATIO_LIMIT);
}

function timedRun(markdown: string, check: (markdown: string) => void): number {
  const started = performance.now();
  check(markdown);
  return performance.now() - started;
}

/** The HTML-tag shapes' budget for their fastest run (see {@link fastestRunWithin}). */
const TAGS_FASTEST_RUN_BUDGET_MS = 1000;

/**
 * The HTML-tag shapes (`x <b>` × n) are not linear, so {@link scalesLinearly} cannot hold for them yet — a known
 * superlinear path, tracked as a follow-up in D-139: marked calls every inline extension's `start` on the rest of the
 * text before each text token, and the underline extension's `start` lowercases and searches that rest — lexing grows
 * with the square of the tags (measured in jsdom: 4x the tags, about 15x the time; 4096 tags about 160 ms).
 * `tooManyTags` is counted from those tokens, so the refusal grows the same way. Until the follow-up fixes it they keep
 * the absolute budget, made load-tolerant: the fastest of {@link SCALING_ROUNDS} runs counts (load only ever adds time).
 * `check` holds the outcome assertion and runs every round.
 */
function fastestRunWithin(budgetMs: number, markdown: string, check: (markdown: string) => void): void {
  let fastest = Number.POSITIVE_INFINITY;
  for (let round = 0; round < SCALING_ROUNDS; round += 1) {
    fastest = Math.min(fastest, timedRun(markdown, check));
  }
  expect(fastest, `the fastest of ${SCALING_ROUNDS} runs, ${markdown.length} chars`).toBeLessThan(budgetMs);
}

describe('wiki Markdown converter — content that reads back as other content (W13 review R1, R2)', () => {
  it('R1: a code block holding ``` or ```` lines keeps them — its fence is longer than any backtick run in it', () => {
    const doc = editorDoc(
      { type: 'codeBlock', attrs: { language: 'md' }, content: [text('위\n```\n아래')] },
      { type: 'codeBlock', attrs: { language: null }, content: [text('````\n안\n``` 끝')] },
      { type: 'codeBlock', attrs: { language: null }, content: [text('인라인 `a` 와 ``b``')] },
    );
    const markdown = docToMarkdown(doc);
    expect(markdown.startsWith('````md\n위\n```\n아래\n````\n\n`````\n````\n안\n``` 끝\n`````\n\n```\n')).toBe(true);
    expect(markdownToDoc(markdown).doc).toEqual(doc);
    expect([codeFence('없음'), codeFence('a ``` b'), codeFence('a ```` b')]).toEqual(['```', '````', '`````']);
  });

  it('R2a: paragraphs that start like a block — heading, list, rule, quote, indented code — come back as paragraphs', () => {
    const lines = ['# 제목 아님', '###### 여섯', '- 목록 아님', '+ 더하기', '1. 하나', '2) 둘', '---', '- - -', '> 인용 아님', '* 별', '    네 칸', '\t탭'];
    const doc = editorDoc(
      ...lines.map((line) => para(text(line))),
      para(text('위'), HARD_BREAK, text('===')),
      para(text('위'), HARD_BREAK, text('# 줄 안의 제목')),
      para(text('a | b'), HARD_BREAK, text('--|--')),
      { type: 'bulletList', content: [{ type: 'listItem', content: [para(text('- 항목 안'))] }] },
      { type: 'blockquote', content: [para(text('1. 인용 안'))] },
    );
    const markdown = docToMarkdown(doc);
    for (const escaped of ['\\# 제목 아님', '\\- 목록 아님', '\\+ 더하기', '1\\. 하나', '2\\) 둘', '\\---', '\\- - -', '&#32;&#32;&#32;&#32;네 칸', '위  \n\\===', '- \\- 항목 안', '> 1\\. 인용 안']) {
      expect(markdown).toContain(escaped);
    }
    expect(markdownToDoc(markdown).doc).toEqual(doc);
    // Text that does not start a block is left as it is.
    expect(['보통 글', '#해시태그', '1.5배', '-1 도', '---글'].map(escapeLineStart)).toEqual(['보통 글', '#해시태그', '1.5배', '-1 도', '---글']);
  });

  it('R2b: a hard break inside a heading is a loss — counted, flattened to a space; other headings are kept', () => {
    const doc = editorDoc(heading(2, text('위'), HARD_BREAK, text('아래')));
    expect(markdownLosses(doc).headingBreak).toBe(1);
    const flat = flattenForMarkdown(doc);
    expect(flat.content?.[0]).toEqual(heading(2, text('위 아래')));
    expect(markdownToDoc(docToMarkdown(doc)).doc).toEqual(flat);
    // A trailing `#` run, the text `#` alone, leading blanks and an empty heading are not losses: they come back.
    const kept = editorDoc(heading(1, text('C #')), heading(3, text('#')), heading(2, text('  들여쓴 제목')), heading(4));
    expect(hasMarkdownLosses(markdownLosses(kept))).toBe(false);
    expect(markdownToDoc(docToMarkdown(kept)).doc).toEqual(kept);
  });

  it('R2c: an image alt with ], [, \\ or ` and a title with " keep the image', () => {
    const image = { type: 'image', attrs: { src: PREVIEW_B, alt: 'a]b [c] \\ `d` *e*', title: 'say "hi" \\ ok', width: null, height: null } };
    const doc = editorDoc(image);
    const markdown = docToMarkdown(doc);
    expect(markdown).toContain('![a\\]b \\[c\\] \\\\ \\`d\\` *e*](');
    expect(markdown).toContain(' "say \\"hi\\" \\\\ ok")');
    expect(markdownToDoc(markdown).doc).toEqual(doc);
    // Typed in Markdown, a backslash before punctuation is an escape (CommonMark).
    expect(findAll(markdownToDoc(`![a\\*b \\\\ c\\d](${PREVIEW_B})`).doc, 'image')[0]?.attrs?.['alt']).toBe('a*b \\ c\\d');
  });

  it('R2d: link addresses with parentheses round-trip; one with a blank reads back whole (and url-policy refuses it)', () => {
    const doc = editorDoc(
      para(text('위키', link('https://en.wikipedia.org/wiki/Foo_(bar)')), text(' 와 '), text('짝 없는 괄호', link('https://example.com/a)b(c'))),
    );
    const markdown = docToMarkdown(doc);
    expect(markdown).toContain('[위키](https://en.wikipedia.org/wiki/Foo_\\(bar\\))');
    expect(markdown).toContain('[짝 없는 괄호](https://example.com/a\\)b\\(c)');
    expect(markdownToDoc(markdown).doc).toEqual(doc);
    // A blank is never in a saved address (url-policy, the server's WikiLinkPolicy) — written in angle brackets, the
    // link reads back whole: one refused link whose text stays, nothing of the address left as text.
    const spaced = docToMarkdown({ type: 'doc', content: [para(text('공백', link('https://example.com/a b)')), text(' 뒤'))] });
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
    const list = (depth: number, indent: string) => Array.from({ length: depth }, (_, i) => `${indent.repeat(i)}- x`).join('\n');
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
    fastestRunWithin(TAGS_FASTEST_RUN_BUDGET_MS, 'x <b>'.repeat(4096), tooManyTags); // not linear — see fastestRunWithin
    expect(failure(() => markdownToDoc('x <b>'.repeat(MAX_MARKDOWN_HTML_TAGS + 1)))).toBe('tooManyTags');
    // The worst case at the bound (every tag unclosed, one paragraph — @tiptap/markdown scans the rest for each) stays
    // bounded; the budget leaves room for a loaded machine (about 0.7 s measured in jsdom — W13 review F3: 15 s → 5 s).
    within(5_000, () => expect(markdownToDoc('x <b>'.repeat(MAX_MARKDOWN_HTML_TAGS)).doc.content).toHaveLength(1));
    // HTML in a fenced code block is code, not tags: realistic Markdown keeps working.
    const fenced = `\`\`\`html\n${'<div><b>x</b></div>\n'.repeat(500)}\`\`\`\n\n~~~\n${'<i>y</i>\n'.repeat(300)}~~~\n\n끝`;
    expect(() => checkMarkdownBounds(fenced)).not.toThrow();
    expect(markdownToDoc(fenced).doc.content?.map((node) => node.type)).toEqual(['codeBlock', 'codeBlock', 'paragraph']);
  });

  it('F1: a fence line inside an HTML block does not hide the tags after it — they are counted from marked\'s tokens', { timeout: 60_000 }, () => {
    const tail = 'x <b>'.repeat(4096);
    const probes = [
      `<!--\n\`\`\`\n-->\n${tail}`, // an HTML comment holding a fence line (review probe)
      `<div>\n\`\`\`\n</div>\n\n${tail}`, // an HTML block holding one
      `> <div>\n> \`\`\`\n\n${tail}`, // inside a quote
    ];
    const tooManyTags = (markdown: string) => expect(failure(() => markdownToDoc(markdown))).toBe('tooManyTags');
    for (const markdown of probes) {
      fastestRunWithin(TAGS_FASTEST_RUN_BUDGET_MS, markdown, tooManyTags); // not linear — see fastestRunWithin
    }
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
    const { doc } = markdownToDoc(
      [
        '<script>alert(1)</script>',
        '<iframe src="https://evil.example/frame"></iframe>',
        `<img src="${PREVIEW_B}" alt="그림" onerror="alert(2)" style="width:9999px">`,
        '<p onclick="alert(3)" style="color:red" class="x">글 <a href="https://example.com" onclick="alert(4)" target="_self" rel="opener" class="evil">링크</a> <img src=x onerror=alert(5)></p>',
        '인라인 <script>alert(6)</script> <iframe src="https://evil.example"></iframe> <img src="https://evil.example/c.png" onerror="alert(7)"> 끝',
        '<object data="x"></object><embed src="x"><form action="https://evil.example"><input value="x"></form>',
      ].join('\n\n'),
    );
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
