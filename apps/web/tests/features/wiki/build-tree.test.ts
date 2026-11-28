import { describe, expect, it } from 'vitest';

import { stripWikiTitle, wikiTitleSchema } from '@/features/wiki/schemas';
import {
  ancestorIds,
  buildWikiTree,
  filterWikiTree,
  rowsAround,
  subtreeIds,
  visibleTreeItems,
  type WikiTreeNode,
} from '@/features/wiki/tree/build-tree';

import { wikiPage, wikiPageId } from '../../support/fake-wiki';

const ROOT_B = wikiPage({ id: wikiPageId(2), title: 'B', position: 1 });
const ROOT_A = wikiPage({ id: wikiPageId(1), title: 'A', position: 0 });
const CHILD_A2 = wikiPage({ id: wikiPageId(12), title: 'A2', parentId: ROOT_A.id, position: 1 });
const CHILD_A1 = wikiPage({ id: wikiPageId(11), title: 'A1 Notes', parentId: ROOT_A.id, position: 0 });
const GRANDCHILD = wikiPage({ id: wikiPageId(121), title: 'Deep notes', parentId: CHILD_A2.id, position: 0 });
const PAGES = [ROOT_B, CHILD_A2, GRANDCHILD, ROOT_A, CHILD_A1];

function titles(nodes: readonly WikiTreeNode[]): unknown[] {
  return nodes.map((node) => (node.children.length > 0 ? [node.page.title, titles(node.children)] : node.page.title));
}

describe('subtreeIds and rowsAround (what a trash takes along, and where the focus goes)', () => {
  it('lists a page with all its descendants, the page first; a leaf alone; an unknown id alone', () => {
    expect(subtreeIds(PAGES, ROOT_A.id).sort()).toEqual([ROOT_A.id, CHILD_A1.id, CHILD_A2.id, GRANDCHILD.id].sort());
    expect(subtreeIds(PAGES, ROOT_A.id)[0]).toBe(ROOT_A.id);
    expect(subtreeIds(PAGES, ROOT_B.id)).toEqual([ROOT_B.id]);
    expect(subtreeIds(PAGES, wikiPageId(999))).toEqual([wikiPageId(999)]);
  });

  it('does not hang on a parent cycle (impossible from the server — D-127)', () => {
    const loopA = wikiPage({ id: wikiPageId(71), title: 'x', parentId: wikiPageId(72) });
    const loopB = wikiPage({ id: wikiPageId(72), title: 'y', parentId: wikiPageId(71) });
    expect(subtreeIds([loopA, loopB], loopA.id)).toEqual([loopA.id, loopB.id]);
  });

  it('offers the rows below the shown subtree first, top down, then the rows above, bottom up', () => {
    const rows = visibleTreeItems(buildWikiTree(PAGES), () => true);
    // A, A1 Notes, A2, Deep notes, B
    expect(rowsAround(rows, CHILD_A2.id)).toEqual([ROOT_B.id, CHILD_A1.id, ROOT_A.id]);
    expect(rowsAround(rows, ROOT_A.id)).toEqual([ROOT_B.id]);
    expect(rowsAround(rows, ROOT_B.id)).toEqual([GRANDCHILD.id, CHILD_A2.id, CHILD_A1.id, ROOT_A.id]);
    expect(rowsAround(rows, wikiPageId(999))).toEqual([]);
  });
});

describe('buildWikiTree', () => {
  it('nests by parentId and orders siblings by position, whatever the list order', () => {
    expect(titles(buildWikiTree(PAGES))).toEqual([['A', ['A1 Notes', ['A2', ['Deep notes']]]], 'B']);
  });

  it('shows a page whose parent is missing at the root instead of losing it', () => {
    expect(titles(buildWikiTree([GRANDCHILD, ROOT_B]))).toEqual(['Deep notes', 'B']);
  });
});

describe('visibleTreeItems', () => {
  it('lists only the children of expanded pages, with level, set size and position in the set', () => {
    const items = visibleTreeItems(buildWikiTree(PAGES), (id) => id === ROOT_A.id);
    expect(items.map(({ node, level, setSize, posInSet, parentId }) => [node.page.title, level, setSize, posInSet, parentId])).toEqual([
      ['A', 1, 2, 1, null],
      ['A1 Notes', 2, 2, 1, ROOT_A.id],
      ['A2', 2, 2, 2, ROOT_A.id],
      ['B', 1, 2, 2, null],
    ]);
  });
});

describe('filterWikiTree', () => {
  it('keeps the matching pages (case-insensitive) with their ancestors only', () => {
    expect(titles(filterWikiTree(buildWikiTree(PAGES), '  NOTES '))).toEqual([['A', ['A1 Notes', ['A2', ['Deep notes']]]]]);
    expect(titles(filterWikiTree(buildWikiTree(PAGES), 'deep'))).toEqual([['A', [['A2', ['Deep notes']]]]]);
    expect(filterWikiTree(buildWikiTree(PAGES), 'nothing like it')).toEqual([]);
  });
});

describe('ancestorIds', () => {
  it('walks up to the root, nearest last', () => {
    expect(ancestorIds(PAGES, GRANDCHILD.id)).toEqual([ROOT_A.id, CHILD_A2.id]);
    expect(ancestorIds(PAGES, ROOT_A.id)).toEqual([]);
    expect(ancestorIds(PAGES, null)).toEqual([]);
  });
});

describe('the title rules match the server (FR-350, WikiTitles)', () => {
  it('strips what Texts.strip strips: Unicode spaces, no-break spaces, the BOM and U+001C–U+001F', () => {
    expect(stripWikiTitle(' 　 Title ﻿\u001c')).toBe('Title');
    expect(stripWikiTitle('\t\n Title \r')).toBe('Title');
    // Zero-width space (Cf) is not blank for the server either.
    expect(stripWikiTitle('​Title')).toBe('​Title');
  });

  it('accepts 200 code points after stripping and refuses 201 — an emoji counts once', () => {
    expect(wikiTitleSchema.safeParse(` ${'😀'.repeat(200)} `)).toMatchObject({ success: true, data: '😀'.repeat(200) });
    const tooLong = wikiTitleSchema.safeParse('a'.repeat(201));
    expect(tooLong.success).toBe(false);
    expect(tooLong.error?.issues[0]?.message).toBe('wiki:form.titleTooLong');
  });

  it('refuses a blank title and a control character inside it', () => {
    expect(wikiTitleSchema.safeParse('   ').error?.issues[0]?.message).toBe('wiki:form.titleRequired');
    expect(wikiTitleSchema.safeParse('').error?.issues[0]?.message).toBe('wiki:form.titleRequired');
    expect(wikiTitleSchema.safeParse('a\tb').error?.issues[0]?.message).toBe('wiki:form.titleControl');
    expect(wikiTitleSchema.safeParse('a\u0085b').error?.issues[0]?.message).toBe('wiki:form.titleControl');
  });
});
