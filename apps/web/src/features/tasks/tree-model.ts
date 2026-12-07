/**
 * The list's treegrid model (D-132, WBS-09) — pure, so the rules are unit tested without a DOM: the server's nodes in
 * WBS pre-order plus the set of collapsed rows give the visible rows with their ARIA position (`aria-level`,
 * `aria-setsize`, `aria-posinset`, `aria-expanded`), and the key map says what a key does on a row.
 *
 * Parents and children are those in the response: a filtered tree carries the matching nodes and their ancestors
 * (`matched=false`), so a summary whose children all fall out of the filter has nothing to expand here, and a
 * truncated tree (the first 2,000 nodes in pre-order) may end in the middle of a sibling group.
 */

/** The deepest level a task can be at (D-128 — depth 0…4): a row there offers no "add subtask". */
export const MAX_TREE_LEVEL = 5;

/** What the model needs of a node (contract `TaskTreeNode`). */
export interface TreeNodeInput {
  id: string;
  parentTaskId: string | null;
  /** 0 at the top (contract `depth`); null is read from the parent chain in the response. */
  depth: number | null;
}

export interface TreeRow<T extends TreeNodeInput> {
  node: T;
  /** `aria-level` = depth + 1. */
  level: number;
  /** The parent's id when the parent is in the response, else null (a top-level row). */
  parentId: string | null;
  /** `aria-setsize` / `aria-posinset` among the siblings in the response. */
  setSize: number;
  posInSet: number;
  /** Has children in the response — only those rows expand and collapse. */
  hasChildren: boolean;
  /** `aria-expanded` — undefined on rows without children. */
  expanded: boolean | undefined;
}

export interface TreeModel<T extends TreeNodeInput> {
  /** The rows to show, top to bottom (collapsed rows' descendants left out). */
  rows: TreeRow<T>[];
  /** Index of a task's row in `rows` (only the visible ones). */
  indexOf: ReadonlyMap<string, number>;
  /** Every node's parent in the response (for nodes whose parent is not shown, too). */
  parentOf: ReadonlyMap<string, string | null>;
}

/**
 * The visible rows of `nodes` (WBS pre-order, as the server sends them) with `collapsed` rows' descendants hidden. A
 * collapsed id that is not a parent in the response changes nothing.
 */
export function buildTreeRows<T extends TreeNodeInput>(nodes: readonly T[], collapsed: ReadonlySet<string>): TreeModel<T> {
  const present = new Set(nodes.map((node) => node.id));
  const parentOf = new Map<string, string | null>();
  /** How many children each parent (null = the top level) has in the response. */
  const childCount = new Map<string | null, number>();
  /** Each node's 1-based position among its siblings, counted in one pass (no search per row). */
  const positionOf = new Map<string, number>();
  for (const node of nodes) {
    const parent = node.parentTaskId !== null && present.has(node.parentTaskId) ? node.parentTaskId : null;
    parentOf.set(node.id, parent);
    const position = (childCount.get(parent) ?? 0) + 1;
    childCount.set(parent, position);
    positionOf.set(node.id, position);
  }
  const levels = new Map<string, number>();
  const hidden = new Set<string>();
  const rows: TreeRow<T>[] = [];
  const indexOf = new Map<string, number>();
  for (const node of nodes) {
    const parent = parentOf.get(node.id) ?? null;
    const level = node.depth !== null ? node.depth + 1 : parent === null ? 1 : (levels.get(parent) ?? 0) + 1;
    levels.set(node.id, level);
    if (parent !== null && (hidden.has(parent) || collapsed.has(parent))) {
      hidden.add(node.id);
      continue;
    }
    const hasChildren = (childCount.get(node.id) ?? 0) > 0;
    indexOf.set(node.id, rows.length);
    rows.push({
      node,
      level,
      parentId: parent,
      setSize: childCount.get(parent) ?? 1,
      posInSet: positionOf.get(node.id) ?? 1,
      hasChildren,
      expanded: hasChildren ? !collapsed.has(node.id) : undefined,
    });
  }
  return { rows, indexOf, parentOf };
}

/** Without the collapsed ancestors of a task — e.g. to show a new child, or a row the focus has to reach. */
export function expandedTo(
  collapsed: ReadonlySet<string>,
  parentOf: ReadonlyMap<string, string | null>,
  taskId: string,
): Set<string> {
  const next = new Set(collapsed);
  let parent = parentOf.get(taskId) ?? null;
  while (parent !== null) {
    next.delete(parent);
    parent = parentOf.get(parent) ?? null;
  }
  return next;
}

/**
 * The visible row a hidden or vanished task's focus goes to: its nearest visible ancestor, else the first row. Null
 * when there are no rows.
 */
export function visibleFallback<T extends TreeNodeInput>(model: TreeModel<T>, taskId: string | null): string | null {
  let current = taskId;
  while (current !== null) {
    if (model.indexOf.has(current)) {
      return current;
    }
    current = model.parentOf.get(current) ?? null;
  }
  return model.rows[0]?.node.id ?? null;
}

/** What a key does on a row (D-132 key map). */
export type TreeKeyAction =
  | { type: 'focus'; index: number }
  | { type: 'expand'; id: string }
  | { type: 'collapse'; id: string }
  | { type: 'open'; id: string }
  /** A key of the map that has nothing to do here (a leaf's →, the first row's ↑): handled, nothing changes. */
  | { type: 'none' };

export const TREE_KEYS = ['ArrowUp', 'ArrowDown', 'ArrowRight', 'ArrowLeft', 'Home', 'End', 'Enter'] as const;

/**
 * The D-132 key map on the visible row `index`: ↑/↓ the previous/next row, Home/End the first/last, → expands a
 * collapsed summary or goes to the first child of an expanded one (a leaf stays), ← collapses an expanded summary or
 * goes to the parent row, Enter opens the task. Null for any other key (or one with a modifier), which the grid leaves
 * to the browser.
 */
export function treeKeyAction<T extends TreeNodeInput>(
  model: TreeModel<T>,
  index: number,
  key: string,
  modifiers: { altKey?: boolean; ctrlKey?: boolean; metaKey?: boolean; shiftKey?: boolean } = {},
): TreeKeyAction | null {
  const row = model.rows[index];
  if (!row || modifiers.altKey || modifiers.ctrlKey || modifiers.metaKey || modifiers.shiftKey) {
    return null;
  }
  const last = model.rows.length - 1;
  switch (key) {
    case 'ArrowDown':
      return index < last ? { type: 'focus', index: index + 1 } : { type: 'none' };
    case 'ArrowUp':
      return index > 0 ? { type: 'focus', index: index - 1 } : { type: 'none' };
    case 'Home':
      return { type: 'focus', index: 0 };
    case 'End':
      return { type: 'focus', index: last };
    case 'ArrowRight':
      if (!row.hasChildren) {
        return { type: 'none' };
      }
      // Pre-order: an expanded row's first child is the next row.
      return row.expanded ? { type: 'focus', index: index + 1 } : { type: 'expand', id: row.node.id };
    case 'ArrowLeft': {
      if (row.hasChildren && row.expanded) {
        return { type: 'collapse', id: row.node.id };
      }
      const parent = row.parentId === null ? undefined : model.indexOf.get(row.parentId);
      return parent === undefined ? { type: 'none' } : { type: 'focus', index: parent };
    }
    case 'Enter':
      return { type: 'open', id: row.node.id };
    default:
      return null;
  }
}

/** Whether a row may get "add subtask": a child would be at most at level 5 (D-128). */
export function canAddChild(level: number): boolean {
  return level < MAX_TREE_LEVEL;
}
