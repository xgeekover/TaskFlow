import type { WikiPageSummary } from '../api';
import { ancestorIds, buildWikiTree, bySiblingOrder, type WikiTreeNode } from './build-tree';

/**
 * The deepest level a page may sit at, a root page being 1 (FR-355). A move whose result — the page's whole subtree
 * included — goes deeper is 422 `LIMIT_EXCEEDED` (contract `moveWikiPage`); the screen refuses it before asking.
 */
export const WIKI_DEPTH_MAX = 10;

/** Where a page goes (`MoveWikiPageRequest`): under `parentId` (null — the root), right after `afterPageId` (null — first). */
export interface MoveTarget {
  parentId: string | null;
  afterPageId: string | null;
}

/** The keyboard moves (FR-366): Alt+Shift+Up/Down, Alt+Shift+Right (indent) and Alt+Shift+Left (outdent). */
export type MoveDirection = 'up' | 'down' | 'indent' | 'outdent';

/** Why a keyboard move does nothing: an edge of the siblings, the root level, or the depth limit. */
export type MoveBlock = 'first' | 'last' | 'noPrevious' | 'root' | 'depth';

/** Why a page cannot go under a parent: itself or one of its descendants (a cycle), or deeper than the limit. */
export type PlacementProblem = 'invalid' | 'depth';

/**
 * Where a drop lands relative to the row under the pointer: before or after it among its siblings, inside it as its
 * last child, or — the bottom edge of a parent whose children are shown right below it — above its first child.
 */
export type DropZone = 'before' | 'after' | 'inside' | 'first';

/** The live children of `parentId` (null — the root pages), in sibling order. */
export function siblingsOf(pages: readonly WikiPageSummary[], parentId: string | null): WikiPageSummary[] {
  return pages.filter((page) => page.parentId === parentId).sort(bySiblingOrder);
}

/** A page's level: 1 at the root. */
export function levelOf(pages: readonly WikiPageSummary[], pageId: string): number {
  return ancestorIds(pages, pageId).length + 1;
}

/** How many levels a page's subtree spans: 1 for a page without children. */
export function subtreeHeight(pages: readonly WikiPageSummary[], pageId: string): number {
  const children = new Map<string, string[]>();
  for (const page of pages) {
    if (page.parentId !== null) {
      const group = children.get(page.parentId);
      if (group) {
        group.push(page.id);
      } else {
        children.set(page.parentId, [page.id]);
      }
    }
  }
  const seen = new Set<string>();
  const height = (id: string): number => {
    // A cycle cannot come from the server (D-127); the check only keeps a broken list from hanging the screen.
    if (seen.has(id)) {
      return 0;
    }
    seen.add(id);
    let below = 0;
    for (const child of children.get(id) ?? []) {
      below = Math.max(below, height(child));
    }
    return 1 + below;
  };
  return height(pageId);
}

/** Where the page sits now, as a move body (its parent and its previous sibling); null for an unknown page. */
export function placeOf(pages: readonly WikiPageSummary[], pageId: string): MoveTarget | null {
  const page = pages.find((candidate) => candidate.id === pageId);
  if (!page) {
    return null;
  }
  const siblings = siblingsOf(pages, page.parentId);
  const index = siblings.findIndex((candidate) => candidate.id === pageId);
  return { parentId: page.parentId, afterPageId: siblings[index - 1]?.id ?? null };
}

export function samePlace(a: MoveTarget, b: MoveTarget): boolean {
  return a.parentId === b.parentId && a.afterPageId === b.afterPageId;
}

/**
 * Whether the page, with its subtree, may go under `parentId` — the server's 422 rules in its order: not under itself
 * or a descendant (`WIKI_MOVE_INVALID`), then not deeper than {@link WIKI_DEPTH_MAX} (`LIMIT_EXCEEDED`). Null when it
 * may; the root always may (a subtree comes from a tree that already kept the limit).
 */
export function placementProblem(
  pages: readonly WikiPageSummary[],
  pageId: string,
  parentId: string | null,
): PlacementProblem | null {
  if (parentId === null) {
    return null;
  }
  const parentAncestors = ancestorIds(pages, parentId);
  if (parentId === pageId || parentAncestors.includes(pageId)) {
    return 'invalid';
  }
  return parentAncestors.length + 1 + subtreeHeight(pages, pageId) > WIKI_DEPTH_MAX ? 'depth' : null;
}

/**
 * The target of a keyboard move (FR-366), from the live siblings — also those a title filter hides: Up and Down swap
 * the page with its previous or next sibling, Right makes it the last child of its previous sibling, Left puts it right
 * after its parent, under the grandparent. At an edge, at the root or past the depth limit it is blocked (with why).
 * Null for an unknown page.
 */
export function keyboardMove(
  pages: readonly WikiPageSummary[],
  pageId: string,
  direction: MoveDirection,
): { target: MoveTarget } | { blocked: MoveBlock } | null {
  const page = pages.find((candidate) => candidate.id === pageId);
  if (!page) {
    return null;
  }
  const siblings = siblingsOf(pages, page.parentId);
  const index = siblings.findIndex((candidate) => candidate.id === pageId);
  const previous = siblings[index - 1];
  switch (direction) {
    case 'up':
      return previous
        ? { target: { parentId: page.parentId, afterPageId: siblings[index - 2]?.id ?? null } }
        : { blocked: 'first' };
    case 'down': {
      const next = siblings[index + 1];
      return next ? { target: { parentId: page.parentId, afterPageId: next.id } } : { blocked: 'last' };
    }
    case 'indent':
      if (!previous) {
        return { blocked: 'noPrevious' };
      }
      if (placementProblem(pages, pageId, previous.id) !== null) {
        return { blocked: 'depth' };
      }
      return { target: { parentId: previous.id, afterPageId: siblingsOf(pages, previous.id).at(-1)?.id ?? null } };
    case 'outdent': {
      if (page.parentId === null) {
        return { blocked: 'root' };
      }
      const parent = pages.find((candidate) => candidate.id === page.parentId);
      return { target: { parentId: parent?.parentId ?? null, afterPageId: page.parentId } };
    }
  }
}

/**
 * The target of dropping a page on a row (`overId`): before or after that row among its siblings, inside it as its
 * last child, or as its first child (`first`). Null when the drop is refused — the page itself, one of its descendants,
 * or a place past the depth limit.
 */
export function dropTarget(
  pages: readonly WikiPageSummary[],
  pageId: string,
  overId: string,
  zone: DropZone,
): MoveTarget | null {
  const over = pages.find((candidate) => candidate.id === overId);
  if (!over || overId === pageId) {
    return null;
  }
  let target: MoveTarget;
  if (zone === 'first') {
    target = { parentId: over.id, afterPageId: null };
  } else if (zone === 'inside') {
    const children = siblingsOf(pages, over.id).filter((candidate) => candidate.id !== pageId);
    target = { parentId: over.id, afterPageId: children.at(-1)?.id ?? null };
  } else {
    const siblings = siblingsOf(pages, over.parentId).filter((candidate) => candidate.id !== pageId);
    const index = siblings.findIndex((candidate) => candidate.id === over.id);
    target = { parentId: over.parentId, afterPageId: zone === 'after' ? over.id : (siblings[index - 1]?.id ?? null) };
  }
  return placementProblem(pages, pageId, target.parentId) === null ? target : null;
}

/** A parent the move dialog offers. */
export interface ParentChoice {
  page: WikiPageSummary;
  /** The titles from the root down to the page, its own last — its label, so pages with the same title stay apart. */
  path: string[];
  /** Under it the moved page would go, with its subtree, deeper than {@link WIKI_DEPTH_MAX} (422 `LIMIT_EXCEEDED`). */
  tooDeep: boolean;
}

/**
 * The parents a page may be asked to go under, in tree order: every page but the page itself and its descendants (the
 * server's 422 `WIKI_MOVE_INVALID`), each with whether it is past the depth limit — the rules of
 * {@link placementProblem}, in one walk of the tree for a list of up to 2,000 pages: the moved subtree's height is
 * computed once, and each candidate's level is its depth in the walk.
 */
export function parentChoices(pages: readonly WikiPageSummary[], pageId: string): ParentChoice[] {
  const height = subtreeHeight(pages, pageId);
  const choices: ParentChoice[] = [];
  const path: string[] = [];
  const walk = (nodes: readonly WikiTreeNode[]) => {
    for (const node of nodes) {
      // The page goes along with its subtree: neither is a place for it.
      if (node.page.id === pageId) {
        continue;
      }
      path.push(node.page.title);
      choices.push({ page: node.page, path: [...path], tooDeep: path.length + height > WIKI_DEPTH_MAX });
      walk(node.children);
      path.pop();
    }
  };
  walk(buildWikiTree(pages));
  return choices;
}

/**
 * The list as it is after the move (the optimistic step): the page under its new parent right after `afterPageId`
 * (first for null, last for a sibling not there), and both groups of siblings numbered densely again — as the server
 * does (FR-353). Pages whose place does not change keep their object.
 */
export function applyMove(
  pages: readonly WikiPageSummary[],
  pageId: string,
  target: MoveTarget,
): WikiPageSummary[] {
  const page = pages.find((candidate) => candidate.id === pageId);
  if (!page) {
    return [...pages];
  }
  const others = siblingsOf(pages, target.parentId).filter((candidate) => candidate.id !== pageId);
  const afterIndex = target.afterPageId === null ? -1 : others.findIndex((candidate) => candidate.id === target.afterPageId);
  const at = target.afterPageId === null ? 0 : afterIndex < 0 ? others.length : afterIndex + 1;
  const places = new Map<string, { parentId: string | null; position: number }>();
  if (page.parentId !== target.parentId) {
    siblingsOf(pages, page.parentId)
      .filter((candidate) => candidate.id !== pageId)
      .forEach((candidate, position) => places.set(candidate.id, { parentId: page.parentId, position }));
  }
  [...others.slice(0, at), page, ...others.slice(at)].forEach((candidate, position) =>
    places.set(candidate.id, { parentId: target.parentId, position }),
  );
  return pages.map((candidate) => {
    const place = places.get(candidate.id);
    return place && (place.parentId !== candidate.parentId || place.position !== candidate.position)
      ? { ...candidate, ...place }
      : candidate;
  });
}

/** A page's place for an announcement: its parent (null — the root), its 1-based position and how many siblings. */
export function positionOf(
  pages: readonly WikiPageSummary[],
  pageId: string,
): { parent: WikiPageSummary | null; position: number; count: number } | null {
  const page = pages.find((candidate) => candidate.id === pageId);
  if (!page) {
    return null;
  }
  const siblings = siblingsOf(pages, page.parentId);
  return {
    parent: pages.find((candidate) => candidate.id === page.parentId) ?? null,
    position: siblings.findIndex((candidate) => candidate.id === pageId) + 1,
    count: siblings.length,
  };
}
