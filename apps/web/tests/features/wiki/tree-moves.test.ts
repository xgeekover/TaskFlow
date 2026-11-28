import { describe, expect, it } from 'vitest';

import type { WikiPageSummary } from '@/features/wiki/api';
import { buildWikiTree, subtreeIds, visibleTreeItems } from '@/features/wiki/tree/build-tree';
import {
  applyMove,
  dropTarget,
  keyboardMove,
  parentChoices,
  placeOf,
  placementProblem,
  positionOf,
  subtreeHeight,
  WIKI_DEPTH_MAX,
} from '@/features/wiki/tree/tree-moves';

import { wikiPage, wikiPageId } from '../../support/fake-wiki';

const A = wikiPage({ id: wikiPageId(1), title: 'A', position: 0 });
const A1 = wikiPage({ id: wikiPageId(11), title: 'A1', parentId: A.id, position: 0 });
const A2 = wikiPage({ id: wikiPageId(12), title: 'A2', parentId: A.id, position: 1 });
const A21 = wikiPage({ id: wikiPageId(121), title: 'A21', parentId: A2.id, position: 0 });
const B = wikiPage({ id: wikiPageId(2), title: 'B', position: 1 });
const C = wikiPage({ id: wikiPageId(3), title: 'C', position: 2 });
const PAGES = [A, B, C, A1, A2, A21];

/** Titles per parent in sibling order, from a flat list. */
function shape(pages: ReturnType<typeof applyMove>) {
  const title = (id: string | null) => (id === null ? 'root' : (pages.find((page) => page.id === id)?.title ?? '?'));
  const groups = new Map<string, string[]>();
  [...pages]
    .sort((a, b) => a.position - b.position)
    .forEach((page) => groups.set(title(page.parentId), [...(groups.get(title(page.parentId)) ?? []), page.title]));
  return Object.fromEntries(groups);
}

describe('tree moves — the pure rules behind the shortcuts, the drag and the dialog (FR-366)', () => {
  it('computes the keyboard targets and the edges', () => {
    expect(keyboardMove(PAGES, B.id, 'up')).toEqual({ target: { parentId: null, afterPageId: null } });
    expect(keyboardMove(PAGES, C.id, 'up')).toEqual({ target: { parentId: null, afterPageId: A.id } });
    expect(keyboardMove(PAGES, A.id, 'up')).toEqual({ blocked: 'first' });
    expect(keyboardMove(PAGES, A.id, 'down')).toEqual({ target: { parentId: null, afterPageId: B.id } });
    expect(keyboardMove(PAGES, C.id, 'down')).toEqual({ blocked: 'last' });
    expect(keyboardMove(PAGES, B.id, 'indent')).toEqual({ target: { parentId: A.id, afterPageId: A2.id } });
    expect(keyboardMove(PAGES, C.id, 'indent')).toEqual({ target: { parentId: B.id, afterPageId: null } });
    expect(keyboardMove(PAGES, A1.id, 'indent')).toEqual({ blocked: 'noPrevious' });
    expect(keyboardMove(PAGES, A21.id, 'outdent')).toEqual({ target: { parentId: A.id, afterPageId: A2.id } });
    expect(keyboardMove(PAGES, A1.id, 'outdent')).toEqual({ target: { parentId: null, afterPageId: A.id } });
    expect(keyboardMove(PAGES, B.id, 'outdent')).toEqual({ blocked: 'root' });
    expect(keyboardMove(PAGES, wikiPageId(999), 'up')).toBeNull();
  });

  it('refuses a parent inside the page\'s own subtree and a result deeper than the limit', () => {
    expect(placementProblem(PAGES, A.id, A.id)).toBe('invalid');
    expect(placementProblem(PAGES, A.id, A21.id)).toBe('invalid');
    expect(placementProblem(PAGES, A.id, null)).toBeNull();
    expect(placementProblem(PAGES, A.id, B.id)).toBeNull();
    expect(subtreeHeight(PAGES, A.id)).toBe(3);
    expect(subtreeHeight(PAGES, B.id)).toBe(1);

    // A chain of 8 under which A (3 levels) would reach 11; under the 7th it reaches exactly 10.
    const chain = Array.from({ length: 8 }, (_, index) =>
      wikiPage({ id: wikiPageId(201 + index), title: `P${index + 1}`, parentId: index === 0 ? null : wikiPageId(200 + index) }),
    );
    const pages = [...PAGES, ...chain];
    expect(WIKI_DEPTH_MAX).toBe(10);
    expect(placementProblem(pages, A.id, wikiPageId(208))).toBe('depth');
    expect(placementProblem(pages, A.id, wikiPageId(207))).toBeNull();
  });

  it('turns a drop before, after or inside a row into a move body, and refuses the page and its descendants', () => {
    expect(dropTarget(PAGES, C.id, B.id, 'before')).toEqual({ parentId: null, afterPageId: A.id });
    expect(dropTarget(PAGES, C.id, A.id, 'before')).toEqual({ parentId: null, afterPageId: null });
    expect(dropTarget(PAGES, A.id, C.id, 'after')).toEqual({ parentId: null, afterPageId: C.id });
    expect(dropTarget(PAGES, C.id, A.id, 'inside')).toEqual({ parentId: A.id, afterPageId: A2.id });
    expect(dropTarget(PAGES, A1.id, A.id, 'inside')).toEqual({ parentId: A.id, afterPageId: A2.id });
    expect(dropTarget(PAGES, C.id, A2.id, 'before')).toEqual({ parentId: A.id, afterPageId: A1.id });
    // Before the next sibling: its own place (the screen sends nothing for that).
    expect(dropTarget(PAGES, A.id, B.id, 'before')).toEqual(placeOf(PAGES, A.id));
    expect(dropTarget(PAGES, A.id, A.id, 'after')).toBeNull();
    expect(dropTarget(PAGES, A.id, A2.id, 'after')).toBeNull();
    expect(dropTarget(PAGES, A.id, A21.id, 'inside')).toBeNull();
    // The bottom of an expanded parent: above its first child.
    expect(dropTarget(PAGES, C.id, A.id, 'first')).toEqual({ parentId: A.id, afterPageId: null });
    expect(dropTarget(PAGES, A1.id, A.id, 'first')).toEqual(placeOf(PAGES, A1.id));
    expect(dropTarget(PAGES, A.id, A.id, 'first')).toBeNull();
    expect(dropTarget(PAGES, A.id, A2.id, 'first')).toBeNull();
  });

  it('applies a move to the flat list as the server does: dense positions in both groups, other pages untouched', () => {
    const moved = applyMove(PAGES, A2.id, { parentId: null, afterPageId: B.id });
    expect(shape(moved)).toEqual({ root: ['A', 'B', 'A2', 'C'], A: ['A1'], A2: ['A21'] });
    expect(moved.find((page) => page.id === A1.id)).toBe(A1);
    expect(positionOf(moved, A2.id)).toEqual({ parent: null, position: 3, count: 4 });

    expect(shape(applyMove(PAGES, C.id, { parentId: null, afterPageId: null }))).toEqual({
      root: ['C', 'A', 'B'],
      A: ['A1', 'A2'],
      A2: ['A21'],
    });
    expect(shape(applyMove(PAGES, B.id, { parentId: A.id, afterPageId: A1.id }))).toEqual({
      root: ['A', 'C'],
      A: ['A1', 'B', 'A2'],
      A2: ['A21'],
    });
    expect(positionOf(applyMove(PAGES, B.id, { parentId: A.id, afterPageId: A1.id }), B.id)).toEqual({
      parent: A,
      position: 2,
      count: 3,
    });
  });

  it('offers the move dialog\'s parents by the rules of placementProblem, in tree order, labelled by their paths', () => {
    // Two branches, one of them a chain down to level 10, and pages of one to four levels to move around.
    const chain = Array.from({ length: 9 }, (_, index) =>
      wikiPage({ id: wikiPageId(401 + index), title: `P${index + 1}`, parentId: index === 0 ? C.id : wikiPageId(400 + index) }),
    );
    const d = wikiPage({ id: wikiPageId(4), title: 'D', position: 3 });
    const d1 = wikiPage({ id: wikiPageId(41), title: 'D1', parentId: d.id });
    const pages = [...PAGES, ...chain, d, d1];
    const treeOrder = visibleTreeItems(buildWikiTree(pages), () => true).map((item) => item.node.page.id);
    const title = (id: string) => pages.find((page) => page.id === id)?.title;
    let tooDeepSeen = 0;

    for (const moved of pages) {
      const choices = parentChoices(pages, moved.id);
      expect(choices.map((choice) => choice.page.id)).toEqual(
        treeOrder.filter((id) => placementProblem(pages, moved.id, id) !== 'invalid'),
      );
      for (const choice of choices) {
        expect([moved.id, choice.page.id, choice.tooDeep]).toEqual([
          moved.id,
          choice.page.id,
          placementProblem(pages, moved.id, choice.page.id) === 'depth',
        ]);
        expect(choice.path).toEqual([...ancestorTitles(pages, choice.page.id), title(choice.page.id)]);
        tooDeepSeen += choice.tooDeep ? 1 : 0;
      }
      // The page itself and its descendants are never offered.
      expect(choices.some((choice) => subtreeIds(pages, moved.id).includes(choice.page.id))).toBe(false);
    }
    expect(tooDeepSeen).toBeGreaterThan(0);
    // A spans three levels: under P6 (level 7) it reaches 10 exactly, under P7 (level 8) 11.
    const forA = parentChoices(pages, A.id);
    expect(forA.find((choice) => choice.page.title === 'P6')?.tooDeep).toBe(false);
    expect(forA.find((choice) => choice.page.title === 'P7')?.tooDeep).toBe(true);
    expect(forA.find((choice) => choice.page.title === 'P7')?.path).toEqual(['C', 'P1', 'P2', 'P3', 'P4', 'P5', 'P6', 'P7']);
  });

  it('handles the 2,000-page limit, also with one parent of 1,999 children', () => {
    const parent = wikiPage({ id: wikiPageId(1), title: 'Root', position: 0 });
    const children = Array.from({ length: 1999 }, (_, index) =>
      wikiPage({ id: wikiPageId(10_000 + index), title: `C${index}`, parentId: parent.id, position: index }),
    );
    const flat = [parent, ...children];
    expect(subtreeHeight(flat, parent.id)).toBe(2);
    expect(subtreeIds(flat, parent.id)).toHaveLength(2000);
    const forChild = parentChoices(flat, wikiPageId(10_500));
    expect(forChild).toHaveLength(1999);
    expect(forChild.every((choice) => !choice.tooDeep)).toBe(true);
    expect(parentChoices(flat, parent.id)).toEqual([]);

    // 20 roots, each with 9 children of 10 children (2,000 pages): a root spans three levels and fits under any other
    // page; its own 100 are left out.
    const wide: WikiPageSummary[] = [];
    for (let root = 0; root < 20; root += 1) {
      const rootId = wikiPageId(20_000 + root);
      wide.push(wikiPage({ id: rootId, title: `R${root}`, position: root }));
      for (let child = 0; child < 9; child += 1) {
        const childId = wikiPageId(30_000 + root * 9 + child);
        wide.push(wikiPage({ id: childId, title: `R${root}.${child}`, parentId: rootId, position: child }));
        for (let leaf = 0; leaf < 10; leaf += 1) {
          wide.push(
            wikiPage({
              id: wikiPageId(40_000 + (root * 9 + child) * 10 + leaf),
              title: `R${root}.${child}.${leaf}`,
              parentId: childId,
              position: leaf,
            }),
          );
        }
      }
    }
    expect(wide).toHaveLength(2000);
    const forRoot = parentChoices(wide, wikiPageId(20_000));
    expect(forRoot).toHaveLength(1900);
    expect(forRoot.every((choice) => !choice.tooDeep)).toBe(true);
    expect(forRoot[0]?.path).toEqual(['R1']);
    expect(forRoot[2]?.path).toEqual(['R1', 'R1.0', 'R1.0.0']);
  });
});

/** The titles of a page's ancestors, root first. */
function ancestorTitles(pages: readonly WikiPageSummary[], pageId: string): string[] {
  const titles: string[] = [];
  let parentId = pages.find((page) => page.id === pageId)?.parentId ?? null;
  while (parentId !== null) {
    const parent = pages.find((page) => page.id === parentId);
    titles.unshift(parent?.title ?? '?');
    parentId = parent?.parentId ?? null;
  }
  return titles;
}
