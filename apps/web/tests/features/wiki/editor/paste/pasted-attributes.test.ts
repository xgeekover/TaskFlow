import { getSchema } from '@tiptap/core';
import { Fragment, type Node as PmNode, type Schema, Slice } from '@tiptap/pm/model';
import { describe, expect, it } from 'vitest';

import { normalisedSlice } from '@/features/wiki/editor/paste/pasted-attributes';
import { wikiExtensions } from '@/features/wiki/editor/wiki-schema';

/**
 * The `transformPasted` step of the wiki paste (ADR-013 §3.10, W11 review R3): every node and mark of a pasted or
 * dropped slice is brought into the §3.5 ranges again with the schema's own value rules (`normalise.ts`), whatever
 * built it. Here the slices are built by hand with out-of-range attributes, the way ProseMirror builds a
 * `data-pm-slice` marker's context nodes (`type.create(attrs)`, no parse rule).
 */
const schema: Schema = getSchema(wikiExtensions());
const PREVIEW = '/api/v1/wiki/files/0192a3b4-c5d6-7e8f-9a0b-1c2d3e4f5a6b/preview';

function node(type: string, attrs: Record<string, unknown> | null, content?: PmNode | PmNode[]): PmNode {
  const nodeType = schema.nodes[type];
  if (!nodeType) {
    throw new Error(type);
  }
  return nodeType.create(attrs, content);
}

function paragraph(text?: string): PmNode {
  return node('paragraph', null, text === undefined ? [] : schema.text(text));
}

function closed(...nodes: PmNode[]): Slice {
  return new Slice(Fragment.fromArray(nodes), 0, 0);
}

describe('pasted slice attributes (W11 review R3, §3.5)', () => {
  it('returns an in-range slice as it is, node for node', () => {
    const slice = closed(
      node('heading', { level: 2 }, schema.text('h')),
      node('codeBlock', { language: 'json' }, schema.text('{}')),
      node('table', null, node('tableRow', null, node('tableCell', { colspan: 2, rowspan: 3, colwidth: null }, paragraph('c')))),
      paragraph('p'),
    );
    expect(normalisedSlice(slice)).toBe(slice);
  });

  it('brings node attributes into range with the parse rules', () => {
    const slice = normalisedSlice(
      closed(
        node('heading', { level: 0 }, schema.text('h')),
        node('codeBlock', { language: 'EVIL lang' }, schema.text('x')),
        node('codeBlock', { language: 'C++' }, schema.text('x')),
        node('orderedList', { start: -3, type: 'z' }, node('listItem', null, paragraph('i'))),
        node('orderedList', { start: 2.7, type: 'A' }, node('listItem', null, paragraph('j'))),
        node(
          'table',
          null,
          node('tableRow', null, [
            node('tableHeader', { colspan: 99, rowspan: 0, colwidth: [120] }, paragraph('h')),
            node('tableCell', { colspan: '3', rowspan: 9999, colwidth: [1, 2] }, paragraph('c')),
          ]),
        ),
        node('image', { src: PREVIEW, alt: 'a'.repeat(600), title: 42, width: 100, height: '50' }),
      ),
    );
    expect(slice.content.toJSON()).toEqual([
      { type: 'heading', attrs: { level: 1 }, content: [{ type: 'text', text: 'h' }] },
      { type: 'codeBlock', attrs: { language: null }, content: [{ type: 'text', text: 'x' }] },
      { type: 'codeBlock', attrs: { language: 'c++' }, content: [{ type: 'text', text: 'x' }] },
      expect.objectContaining({ type: 'orderedList', attrs: { start: 0, type: null } }),
      expect.objectContaining({ type: 'orderedList', attrs: { start: 2, type: 'A' } }),
      {
        type: 'table',
        content: [
          {
            type: 'tableRow',
            content: [
              expect.objectContaining({ type: 'tableHeader', attrs: { colspan: 50, rowspan: 1, colwidth: null } }),
              expect.objectContaining({ type: 'tableCell', attrs: { colspan: 3, rowspan: 500, colwidth: null } }),
            ],
          },
        ],
      },
      { type: 'image', attrs: { src: PREVIEW, alt: 'a'.repeat(500), title: null, width: null, height: null } },
    ]);
    // ProseMirror's create keeps any value; the step brings it into 1..6.
    const high = node('heading', { level: 7 }, schema.text('h'));
    expect(high.attrs).toEqual({ level: 7 });
    expect(normalisedSlice(closed(high)).content.firstChild?.attrs).toEqual({ level: 6 });
  });

  it('fixes link target, rel and class, and drops a link whose href §3.7 refuses (its text stays, joined)', () => {
    const link = schema.marks['link'];
    if (!link) {
      throw new Error('link');
    }
    const slice = normalisedSlice(
      closed(
        node('paragraph', null, [
          schema.text('a '),
          schema.text('fixed', [link.create({ href: 'https://example.com/', target: '_self', rel: 'nofollow ugc', class: 'x' })]),
          schema.text(' b '),
          schema.text('refused', [link.create({ href: 'javascript:alert(1)' })]),
          schema.text(' c'),
        ]),
      ),
    );
    expect(slice.content.toJSON()).toEqual([
      {
        type: 'paragraph',
        content: [
          { type: 'text', text: 'a ' },
          {
            type: 'text',
            marks: [{ type: 'link', attrs: { href: 'https://example.com/', target: '_blank', rel: 'noopener noreferrer nofollow', class: null } }],
            text: 'fixed',
          },
          { type: 'text', text: ' b refused c' },
        ],
      },
    ]);
  });

  it('drops an image whose src §3.7 refuses, and fills a container it leaves empty', () => {
    const slice = normalisedSlice(
      closed(
        node('table', null, node('tableRow', null, node('tableCell', null, node('image', { src: 'https://tracker.example/x.png' })))),
        node('image', { src: `${PREVIEW.replace('/preview', '/download')}` }),
        paragraph('kept'),
      ),
    );
    expect(slice.content.toJSON()).toEqual([
      {
        type: 'table',
        content: [{ type: 'tableRow', content: [{ type: 'tableCell', attrs: { colspan: 1, rowspan: 1, colwidth: null }, content: [{ type: 'paragraph' }] }] }],
      },
      { type: 'paragraph', content: [{ type: 'text', text: 'kept' }] },
    ]);
  });

  it("keeps the slice's open start and end", () => {
    const open = new Slice(
      Fragment.from(node('table', null, node('tableRow', null, node('tableCell', { colspan: 70, rowspan: 1, colwidth: [3] }, paragraph('z'))))),
      3,
      3,
    );
    const normalised = normalisedSlice(open);
    expect(normalised).not.toBe(open);
    expect([normalised.openStart, normalised.openEnd]).toEqual([3, 3]);
    expect(normalised.content.firstChild?.firstChild?.firstChild?.attrs).toEqual({ colspan: 50, rowspan: 1, colwidth: null });
  });
});
