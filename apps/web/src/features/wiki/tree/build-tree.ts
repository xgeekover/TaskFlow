import type { WikiPageSummary } from '../api';

/** A page with its children, in sibling order. */
export interface WikiTreeNode {
  page: WikiPageSummary;
  children: WikiTreeNode[];
}

/** A row of the tree as it is shown: what the APG tree view needs for its ARIA attributes and keys. */
export interface VisibleTreeItem {
  node: WikiTreeNode;
  /** 1 for a root page (`aria-level`). */
  level: number;
  /** Siblings shown at this place, this one included (`aria-setsize`), and its 1-based place (`aria-posinset`). */
  setSize: number;
  posInSet: number;
  parentId: string | null;
}

/** Sibling order: `position`, then `id` (FR-350). */
export function bySiblingOrder(a: WikiPageSummary, b: WikiPageSummary): number {
  return a.position - b.position || (a.id < b.id ? -1 : a.id > b.id ? 1 : 0);
}

/**
 * Builds the tree from the flat `listWikiPages` list (`parentId`, then `position`, then `id` — FR-350). A page whose
 * parent is not in the list cannot come from the server (a trashed page takes its descendants along — FR-354); it is
 * shown at the root rather than lost.
 */
export function buildWikiTree(pages: readonly WikiPageSummary[]): WikiTreeNode[] {
  const nodes = new Map(pages.map((page) => [page.id, { page, children: [] as WikiTreeNode[] }]));
  const roots: WikiTreeNode[] = [];
  for (const page of [...pages].sort(bySiblingOrder)) {
    const node = nodes.get(page.id);
    if (!node) {
      continue;
    }
    const parent = page.parentId === null ? undefined : nodes.get(page.parentId);
    (parent ? parent.children : roots).push(node);
  }
  return roots;
}

/** Case-insensitive "contains", ignoring the spaces around the query. */
export function titleMatches(title: string, query: string): boolean {
  const needle = query.trim().toLocaleLowerCase();
  return needle === '' || title.toLocaleLowerCase().includes(needle);
}

/**
 * The client-side title filter (FR-366): the pages whose title matches, with their ancestors so each stays in its
 * place. A match's other descendants are left out.
 */
export function filterWikiTree(roots: readonly WikiTreeNode[], query: string): WikiTreeNode[] {
  return roots.flatMap((node) => {
    const children = filterWikiTree(node.children, query);
    return children.length > 0 || titleMatches(node.page.title, query) ? [{ page: node.page, children }] : [];
  });
}

/** Pages in a (filtered) tree. */
export function countNodes(roots: readonly WikiTreeNode[]): number {
  return roots.reduce((sum, node) => sum + 1 + countNodes(node.children), 0);
}

/** The rows shown, top to bottom: the children of expanded pages only (the order Up/Down/Home/End walk). */
export function visibleTreeItems(
  roots: readonly WikiTreeNode[],
  isExpanded: (pageId: string) => boolean,
): VisibleTreeItem[] {
  const items: VisibleTreeItem[] = [];
  const walk = (nodes: readonly WikiTreeNode[], level: number, parentId: string | null) => {
    nodes.forEach((node, index) => {
      items.push({ node, level, setSize: nodes.length, posInSet: index + 1, parentId });
      if (node.children.length > 0 && isExpanded(node.page.id)) {
        walk(node.children, level + 1, node.page.id);
      }
    });
  };
  walk(roots, 1, null);
  return items;
}

/** The ids of a page's ancestors, nearest last (empty for a root page or an unknown id). */
export function ancestorIds(pages: readonly WikiPageSummary[], pageId: string | null): string[] {
  const byId = new Map(pages.map((page) => [page.id, page]));
  const ancestors: string[] = [];
  let parentId = pageId === null ? null : (byId.get(pageId)?.parentId ?? null);
  // A cycle cannot come from the server (D-127); the bound only keeps a broken list from hanging the screen.
  while (parentId !== null && ancestors.length < pages.length) {
    ancestors.unshift(parentId);
    parentId = byId.get(parentId)?.parentId ?? null;
  }
  return ancestors;
}

/** A page and all its descendants in the flat list (the group a trash takes along — FR-354), the page first. */
export function subtreeIds(pages: readonly WikiPageSummary[], pageId: string): string[] {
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
  const ids: string[] = [];
  const seen = new Set<string>();
  const walk = (id: string) => {
    // A cycle cannot come from the server (D-127); the check only keeps a broken list from hanging the screen.
    if (!seen.has(id)) {
      seen.add(id);
      ids.push(id);
      (children.get(id) ?? []).forEach(walk);
    }
  };
  walk(pageId);
  return ids;
}

/**
 * The rows that can take the focus when a row goes away together with its shown subtree, nearest first: the rows below
 * the subtree, top down, then the rows above it, bottom up. Empty when the row is not shown.
 */
export function rowsAround(visible: readonly VisibleTreeItem[], pageId: string): string[] {
  const index = visible.findIndex((item) => item.node.page.id === pageId);
  const item = visible[index];
  if (!item) {
    return [];
  }
  const below = visible.slice(index + 1);
  const subtreeEnd = below.findIndex((candidate) => candidate.level <= item.level);
  const after = subtreeEnd < 0 ? [] : below.slice(subtreeEnd);
  const before = visible.slice(0, index).reverse();
  return [...after, ...before].map((candidate) => candidate.node.page.id);
}
