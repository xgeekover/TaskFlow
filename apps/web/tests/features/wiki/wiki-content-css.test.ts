/// <reference types="node" />
import { readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

import { Editor, type JSONContent } from '@tiptap/core';
import { afterEach, beforeAll, describe, expect, it } from 'vitest';

import { wikiExtensions } from '@/features/wiki/editor/wiki-schema';

import { installProseMirrorDomStubs } from '../../support/prosemirror-dom';

/**
 * D-146: the wiki document's spacing, read and edited (one stylesheet). Read from disk like
 * tests/features/tasks/TaskTreeGrid.test.tsx: Vitest leaves imported stylesheets out, and jsdom has no layout — the
 * real-browser check is E2E-15. Mantine resets only the body's margin, so the browser's 1em block margins decide the
 * gaps until the stylesheet resets them; the reset and the spacing rules all have the specificity (0,1,0), so their
 * source order is what makes paragraphs 0.25em, blocks 0.75em and headings max(1.25em, 1.25rem).
 */
const WIKI_CSS = readFileSync(
  resolve(dirname(fileURLToPath(import.meta.url)), '../../../src/features/wiki/editor/wiki-content.css'),
  'utf8',
).replace(/\/\*[\s\S]*?\*\//g, '');

interface Rule {
  index: number;
  selectors: string[];
  declarations: Record<string, string>;
}

/** Splits at the separators outside parentheses (`:where(p, h1), li` → two selectors). */
function splitTopLevel(text: string): string[] {
  const parts: string[] = [];
  let depth = 0;
  let start = 0;
  for (let at = 0; at < text.length; at += 1) {
    const char = text[at];
    if (char === '(') {
      depth += 1;
    } else if (char === ')') {
      depth -= 1;
    } else if (char === ',' && depth === 0) {
      parts.push(text.slice(start, at));
      start = at + 1;
    }
  }
  parts.push(text.slice(start));
  return parts;
}

/** One spelling per selector: single spaces, `, ` inside parentheses, none just inside them. */
function normalise(selector: string): string {
  return selector
    .replace(/\s+/g, ' ')
    .replace(/\(\s*/g, '(')
    .replace(/\s*\)/g, ')')
    .replace(/\s*,\s*/g, ', ')
    .trim();
}

const RULES: Rule[] = [...WIKI_CSS.matchAll(/([^{}]+)\{([^{}]*)\}/g)].map(([, selectors = '', body = ''], index) => {
  const declarations: Record<string, string> = {};
  for (const declaration of body.split(';')) {
    const colon = declaration.indexOf(':');
    if (colon > 0) {
      declarations[declaration.slice(0, colon).trim()] = declaration.slice(colon + 1).trim();
    }
  }
  return { index, selectors: splitTopLevel(selectors).map(normalise), declarations };
});

/** The single rule that lists exactly this selector. */
function rule(selector: string): Rule {
  const matches = RULES.filter((candidate) => candidate.selectors.includes(normalise(selector)));
  expect(matches, selector).toHaveLength(1);
  return matches[0] as Rule;
}

/** The selector without its `:where(…)` parts, which add nothing to the specificity. */
function withoutWhere(selector: string): string {
  let rest = selector;
  for (let at = rest.indexOf(':where('); at >= 0; at = rest.indexOf(':where(')) {
    let depth = 0;
    let end = at + ':where'.length;
    do {
      depth += rest[end] === '(' ? 1 : rest[end] === ')' ? -1 : 0;
      end += 1;
    } while (depth > 0 && end < rest.length);
    rest = `${rest.slice(0, at)} ${rest.slice(end)}`;
  }
  return rest;
}

/** [ids, classes and pseudo-classes, elements] — enough for the selectors here (no `:is`, `:not` or `:has`). */
function specificity(selector: string): [number, number, number] {
  const rest = withoutWhere(selector);
  expect(rest, selector).not.toMatch(/:(?:is|not|has)\(/);
  const ids = rest.match(/#[\w-]+/g)?.length ?? 0;
  const classes = rest.match(/\.[\w-]+|\[[^\]]*\]|(?<!:):(?!:)[\w-]+/g)?.length ?? 0;
  const elements =
    rest.replace(/[.#][\w-]+|\[[^\]]*\]|::?[\w-]+/g, ' ').match(/(?:^|[\s>+~])[a-z][\w-]*/gi)?.length ?? 0;
  return [ids, classes, elements];
}

const RESET = '.tf-wiki-content :where(p, h1, h2, h3, h4, h5, h6, ul, ol, blockquote, pre, hr, table)';
const PARAGRAPHS = '.tf-wiki-content > * + *';
/** The blocks as the page draws them: a table inside TipTap's `div.tableWrapper`, an image inside the wiki's node view. */
const BLOCKS = [
  '.tf-wiki-content > :where(ul, ol, blockquote, pre, .tableWrapper, hr, .tf-wiki-image) + *',
  '.tf-wiki-content > * + :where(ul, ol, blockquote, pre, .tableWrapper, hr, .tf-wiki-image)',
];
const HEADINGS_AFTER = '.tf-wiki-content > * + :where(h1, h2, h3, h4, h5, h6)';
const NESTED = '.tf-wiki-content :where(li, blockquote, td, th) > * + *';
const LIST_ITEMS = '.tf-wiki-content :where(li) + :where(li)';
const HEADINGS = ['h1', 'h2', 'h3', 'h4', 'h5', 'h6'].map((heading) => `.tf-wiki-content ${heading}`);

const PREVIEW = '/api/v1/wiki/files/0192a3b4-c5d6-7e8f-9a0b-1c2d3e4f5a6b/preview';

function paragraph(text: string): JSONContent {
  return { type: 'paragraph', content: [{ type: 'text', text }] };
}

/** One of every block the schema allows in a document, between two paragraphs. */
const EVERY_BLOCK: JSONContent = {
  type: 'doc',
  content: [
    paragraph('first'),
    { type: 'heading', attrs: { level: 2 }, content: [{ type: 'text', text: 'heading' }] },
    { type: 'bulletList', content: [{ type: 'listItem', content: [paragraph('bullet')] }] },
    { type: 'orderedList', content: [{ type: 'listItem', content: [paragraph('number')] }] },
    { type: 'blockquote', content: [paragraph('quote')] },
    { type: 'codeBlock', content: [{ type: 'text', text: 'code' }] },
    { type: 'horizontalRule' },
    { type: 'image', attrs: { src: PREVIEW, alt: 'chart' } },
    { type: 'table', content: [{ type: 'tableRow', content: [{ type: 'tableCell', content: [paragraph('cell')] }] }] },
    paragraph('last'),
  ],
};

/** The entries of the block rule's `:where(…)` as the stylesheet has them (`ul`, `.tableWrapper` …). */
function blockList(): string[] {
  const blocks = RULES.filter((candidate) => candidate.declarations['margin-top'] === '0.75em');
  expect(blocks).toHaveLength(1);
  return /:where\(([^)]*)\)/.exec(blocks[0]?.selectors[1] ?? '')?.[1]?.split(', ') ?? [];
}

/** True when a list entry (`ul`, `.tableWrapper`) names the element. */
function names(entry: string, element: Element): boolean {
  return entry.startsWith('.') ? element.classList.contains(entry.slice(1)) : element.localName === entry;
}

const editors: Editor[] = [];

beforeAll(() => {
  installProseMirrorDomStubs();
});

afterEach(() => {
  while (editors.length > 0) {
    editors.pop()?.destroy();
  }
});

describe('wiki content spacing (D-146)', () => {
  it('sets line-height 1.5 on the document, 1.3 on headings', () => {
    expect(rule('.tf-wiki-content').declarations['line-height']).toBe('1.5');
    for (const heading of HEADINGS) {
      expect(rule(heading).declarations, heading).toMatchObject({ 'margin-bottom': '0.25em', 'line-height': '1.3' });
    }
  });

  it("resets the browser's block margins that Mantine leaves", () => {
    expect(rule(RESET).declarations).toEqual({ 'margin-block': '0' });
  });

  it('puts 0.25em between paragraphs, 0.75em around blocks and max(1.25em, 1.25rem) before headings', () => {
    expect(rule(PARAGRAPHS).declarations).toEqual({ 'margin-top': '0.25em' });
    const blocks = rule(BLOCKS[0] as string);
    expect(blocks.selectors).toEqual(BLOCKS);
    expect(blocks.declarations).toEqual({ 'margin-top': '0.75em' });
    expect(rule(HEADINGS_AFTER).declarations).toEqual({ 'margin-top': 'max(1.25em, 1.25rem)' });
  });

  it('puts 0.25em between the blocks inside list items, quotes and cells, and between list items', () => {
    expect(rule(NESTED).declarations).toEqual({ 'margin-top': '0.25em' });
    expect(rule(LIST_ITEMS).declarations).toEqual({ 'margin-top': '0.25em' });
  });

  it('keeps every reset and spacing selector at (0,1,0), so source order decides', () => {
    for (const selector of [RESET, PARAGRAPHS, ...BLOCKS, HEADINGS_AFTER, NESTED, LIST_ITEMS]) {
      expect(specificity(selector), selector).toEqual([0, 1, 0]);
    }
    // The helper itself: an element outside `:where` counts, so `.tf-wiki-content p` would beat the sibling rules.
    expect(specificity('.tf-wiki-content p')).toEqual([0, 1, 1]);
    expect(specificity('.tf-wiki-content > :where(ul, .tableWrapper) + *')).toEqual([0, 1, 0]);
  });

  it('orders the rules reset, paragraphs, blocks, headings, then the nested ones', () => {
    const order = [RESET, PARAGRAPHS, BLOCKS[0] as string, HEADINGS_AFTER, NESTED, LIST_ITEMS].map(
      (selector) => rule(selector).index,
    );
    expect(order).toEqual([...order].sort((a, b) => a - b));
    expect(new Set(order).size).toBe(order.length);
  });

  it('sets margins nowhere else, so no other rule overrides the spacing', () => {
    const withMargins = RULES.flatMap((candidate) => {
      const margins = Object.keys(candidate.declarations).filter((property) => property.startsWith('margin'));
      return margins.length > 0 ? [`${candidate.selectors.join(', ')} { ${margins.join(', ')} }`] : [];
    });
    expect(withMargins).toEqual([
      `${RESET} { margin-block }`,
      `${PARAGRAPHS} { margin-top }`,
      `${BLOCKS.join(', ')} { margin-top }`,
      `${HEADINGS_AFTER} { margin-top }`,
      `${NESTED} { margin-top }`,
      `${LIST_ITEMS} { margin-top }`,
      `${HEADINGS.join(', ')} { margin-bottom }`,
      '.tf-wiki-content blockquote { margin-inline }',
    ]);
  });

  it('leaves tables and images as they were (full width, fixed layout)', () => {
    expect(rule('.tf-wiki-content table').declarations).toMatchObject({ width: '100%', 'table-layout': 'fixed' });
    expect(rule('.tf-wiki-content img').declarations).toMatchObject({ 'max-width': '100%' });
  });

  // R1 (D-146 review): node views draw some blocks inside a wrapper, so the list is checked against the DOM the schema
  // really draws — jsdom runs the node views (TipTap's TableView, the wiki's image view), and no layout is needed.
  it.each<[string, boolean]>([
    ['the read view', false],
    ['the editor', true],
  ])('names in its block list exactly the blocks %s draws as children of the document', (_view, editable) => {
    const element = document.createElement('div');
    const editor = new Editor({ element, extensions: wikiExtensions(), content: EVERY_BLOCK, editable });
    editors.push(editor);
    const children = [...editor.view.dom.children];
    expect(children).toHaveLength(editor.state.doc.childCount);
    const list = blockList();
    // Each child other than a paragraph or heading is named by an entry, and each entry names one of them (none is dead).
    const named = children
      .filter((child) => !/^(?:p|h[1-6])$/.test(child.localName))
      .map((child) => {
        const entry = list.find((candidate) => names(candidate, child));
        return entry ?? `unnamed <${child.localName} class="${child.className}">`;
      });
    expect([...named].sort()).toEqual([...list].sort());
  });
});
