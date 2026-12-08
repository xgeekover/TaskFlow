import { MAX_TREE_LEVEL } from './tree-model';

/**
 * Editing the list's task tree (D-132, WBS-10) — pure, so the rules are unit tested without a DOM: the client builds
 * every `moveTask` call (D-131) from the tree it shows. Indent = the last child of the previous sibling, outdent = right
 * after the old parent, up/down = the neighbour's `afterTaskId`, and a mouse drop lands before, after or inside the row
 * under the pointer. The optimistic step ({@link applyMove}) shows the result at once — order, parents, levels, WBS
 * codes and the dates of a leaf that becomes a summary (D-129).
 *
 * The tree is the `getTaskTree` response: WBS pre-order, every node's ancestors included (a filtered tree carries them
 * as context rows), at most 2,000 nodes. A filtered tree may leave out siblings, and a move among siblings the user
 * cannot see would land first or in the middle of them and renumber WBS codes nobody sees. So in a filtered tree a move
 * is offered only within fully shown sibling groups ({@link groupShown}): the group the task joins (indent, a drop
 * inside, before or after a row, an outdent into the grandparent's group) and, for up and down, its own. Anything else
 * is blocked (`hidden` — clear the filters to move it). A tree cut at 2,000 nodes (`truncated`) follows the same rule
 * for the groups under a parent and says the cap (`truncated`). Its top level is cut in pre-order, so the top-level
 * tasks it shows are the first ones, all of them, and the hidden ones come after the last one shown: their WBS codes
 * change only when the number of top-level tasks before them changes, or a task passes one of them. So a top-level
 * task is reordered among the ones shown as in a whole tree — right after the last one too — but the last one does not
 * move down, and no task comes up into the top level (`truncatedTop` — {@link entersCutTopLevel}, WBS-14 review R3).
 * A top-level task that leaves it takes the rule of the group it joins, and a top-level task that leaves the top level
 * renumbers the hidden ones (−1) — accepted, WBS-10 F2. An unfiltered tree that is not cut moves as it always did.
 */

/** What a move needs of a node (contract `TaskTreeNode`). */
export interface MoveNode {
  id: string;
  title: string;
  parentTaskId: string | null;
  /** 0 at the top (contract `depth`); null is read from the parent chain in the response. */
  depth: number | null;
  /** Derived on read (D-130) — the optimistic step shifts the codes the move changes. */
  wbsCode: string | null;
  /** Non-archived children in the project, whatever the filters (D-130). 0 = a leaf. */
  subtaskCount: number;
  startDate: string | null;
  dueDate: string | null;
}

/** `MoveTaskRequest` without `version`: under `parentTaskId` (null — the top level), right after `afterTaskId` (null — first). */
export interface MoveTarget {
  parentTaskId: string | null;
  afterTaskId: string | null;
}

/** The keyboard and row-menu moves (D-132): Alt+Shift+↑/↓ (up, down), Alt+Shift+→ (indent), Alt+Shift+← (outdent). */
export type MoveDirection = 'up' | 'down' | 'indent' | 'outdent';

export const MOVE_DIRECTIONS: readonly MoveDirection[] = ['indent', 'outdent', 'up', 'down'];

/**
 * Why a keyboard or menu move does nothing: an edge of the siblings, the top level, the depth limit (D-128), or
 * siblings missing from the group the move needs — hidden by the filters (`hidden`), or, in a tree without filters,
 * past the response's 2,000 nodes (`truncated` — WBS-10 review c2: clearing filters would not help there). At the top
 * level of such a tree, a move that would add a top-level task or pass the last one shown (`truncatedTop` — WBS-14
 * review R3: narrowing the tree to a top-level task would not help either, a narrowed tree is filtered).
 */
export type MoveBlock = 'first' | 'last' | 'noPrevious' | 'root' | 'depth' | 'hidden' | 'truncated' | 'truncatedTop';

/**
 * Where a drop lands relative to the row under the pointer: before or after it among its siblings, inside it as its
 * last child, or — the bottom edge of a parent whose children are shown right below it — above its first child.
 */
export type DropZone = 'before' | 'after' | 'inside' | 'first';

/** The response as a tree: nodes by ID and the children of each parent (null — the top level) in WBS order. */
export interface MoveIndex<T extends MoveNode> {
  nodes: readonly T[];
  byId: ReadonlyMap<string, T>;
  children: ReadonlyMap<string | null, readonly T[]>;
  /** The response was asked with filters: the top level may then leave out tasks ({@link groupShown}). */
  filtered: boolean;
  /**
   * The response was cut at its 2,000 nodes (`truncated`): the top level may then leave out its last tasks — never
   * one before a task it shows (pre-order).
   */
  truncated: boolean;
}

export function moveIndex<T extends MoveNode>(
  nodes: readonly T[],
  { filtered = false, truncated = false } = {},
): MoveIndex<T> {
  const byId = new Map<string, T>();
  const children = new Map<string | null, T[]>();
  for (const node of nodes) {
    byId.set(node.id, node);
    const group = children.get(node.parentTaskId);
    if (group) {
      group.push(node);
    } else {
      children.set(node.parentTaskId, [node]);
    }
  }
  return { nodes, byId, children, filtered, truncated };
}

function childrenOf<T extends MoveNode>(index: MoveIndex<T>, parentId: string | null): readonly T[] {
  return index.children.get(parentId) ?? [];
}

/**
 * Whether every task of a sibling group is in the response, so a move in it lands where the user sees it: under a
 * parent, when its `subtaskCount` (the server's count, whatever the filters) is no more than the children shown; at the
 * top level, only when the tree has no filters (nothing tells how many top-level tasks a filtered tree leaves out, or
 * where). A tree cut at its 2,000 nodes shows the first top-level tasks, all of them (pre-order): its top level counts
 * as shown for a reorder of its own tasks, and {@link entersCutTopLevel} keeps tasks from below out of it (WBS-14
 * review R3). A parent that is not in the response counts as hidden.
 */
export function groupShown<T extends MoveNode>(index: MoveIndex<T>, parentId: string | null): boolean {
  if (parentId === null) {
    return !index.filtered;
  }
  const parent = index.byId.get(parentId);
  return parent !== undefined && parent.subtaskCount <= childrenOf(index, parentId).length;
}

/**
 * Whether the move would bring a task from below into the top level of a tree cut at its 2,000 nodes (WBS-14 review
 * R3): one more top-level task before the ones past the cap renumbers them all, out of sight. A top-level task
 * reordered among the ones shown changes neither their number nor their order — wherever it lands, right after the
 * last one shown too. Never in a tree that was not cut.
 */
export function entersCutTopLevel<T extends MoveNode>(index: MoveIndex<T>, taskId: string, target: MoveTarget): boolean {
  return index.truncated && target.parentTaskId === null && index.byId.get(taskId)?.parentTaskId !== null;
}

/**
 * Why a group is not shown in full: the filters (`hidden`), or — in a tree without filters, where only the 2,000-node
 * cap of the response leaves tasks out — that cap (`truncated`; the top level's own case is `truncatedTop`).
 */
function notShown<T extends MoveNode>(index: MoveIndex<T>): MoveBlock {
  return index.filtered ? 'hidden' : 'truncated';
}

/** A node's level (`aria-level` — 1 at the top): its depth + 1, else counted up its chain in the response. */
export function levelOf<T extends MoveNode>(index: MoveIndex<T>, taskId: string): number {
  let level = 0;
  let current = index.byId.get(taskId);
  const seen = new Set<string>();
  while (current && !seen.has(current.id)) {
    if (current.depth !== null) {
      return current.depth + 1 + level;
    }
    seen.add(current.id);
    level += 1;
    current = current.parentTaskId === null ? undefined : index.byId.get(current.parentTaskId);
  }
  return Math.max(level, 1);
}

/** The task and its descendants in the response. */
export function subtreeIds<T extends MoveNode>(index: MoveIndex<T>, taskId: string): Set<string> {
  const ids = new Set<string>();
  const stack = [taskId];
  while (stack.length > 0) {
    const id = stack.pop() as string;
    if (ids.has(id)) {
      continue;
    }
    ids.add(id);
    for (const child of childrenOf(index, id)) {
      stack.push(child.id);
    }
  }
  return ids;
}

/**
 * How many levels the task's subtree spans: 1 for a leaf. A node whose children the filters left out of the response
 * (`subtaskCount` > 0, none here) counts as one level more at least; the server decides the rest (422).
 */
export function subtreeHeight<T extends MoveNode>(index: MoveIndex<T>, taskId: string): number {
  const seen = new Set<string>();
  const height = (id: string): number => {
    if (seen.has(id)) {
      return 0;
    }
    seen.add(id);
    const children = childrenOf(index, id);
    if (children.length === 0) {
      return (index.byId.get(id)?.subtaskCount ?? 0) > 0 ? 2 : 1;
    }
    let below = 0;
    for (const child of children) {
      below = Math.max(below, height(child.id));
    }
    return 1 + below;
  };
  return height(taskId);
}

/**
 * Whether the task, with its subtree, may go under `parentId` — the server's tree rules (D-131): not under itself or a
 * descendant, and no level past 5 (D-128). The top level always may.
 */
export function canPlaceUnder<T extends MoveNode>(index: MoveIndex<T>, taskId: string, parentId: string | null): boolean {
  if (parentId === null) {
    return true;
  }
  if (subtreeIds(index, taskId).has(parentId)) {
    return false;
  }
  return levelOf(index, parentId) + subtreeHeight(index, taskId) <= MAX_TREE_LEVEL;
}

/** Where the task sits now, as a move body (its parent and its previous sibling in the response); null if unknown. */
export function placeOf<T extends MoveNode>(index: MoveIndex<T>, taskId: string): MoveTarget | null {
  const node = index.byId.get(taskId);
  if (!node) {
    return null;
  }
  const siblings = childrenOf(index, node.parentTaskId);
  const position = siblings.findIndex((candidate) => candidate.id === taskId);
  return { parentTaskId: node.parentTaskId, afterTaskId: siblings[position - 1]?.id ?? null };
}

export function samePlace(a: MoveTarget, b: MoveTarget): boolean {
  return a.parentTaskId === b.parentTaskId && a.afterTaskId === b.afterTaskId;
}

/**
 * The `moveTask` target of a keyboard or menu move (D-132): up and down swap the task with its previous or next
 * sibling, indent makes it the last child of its previous sibling, outdent puts it right after its old parent, among
 * the parent's siblings. Blocked (with why) for the first sibling's up and indent, the last one's down, a top-level
 * task's outdent and an indent whose subtree would reach past level 5 — and, in a filtered tree, when the filters hide
 * siblings in the group the move needs (`hidden`): its own for up and down (and for an indent with no sibling shown
 * before it), the previous sibling's children for an indent, the grandparent's children for an outdent. A tree cut at
 * 2,000 nodes blocks the same way where the cut may have left siblings out (`truncated`), and at its top level
 * (`truncatedTop`) the last task shown's down (the next one is past the cap, not "last") and every outdent into the top
 * level ({@link entersCutTopLevel}). Null for an unknown task.
 */
export function keyboardMove<T extends MoveNode>(
  index: MoveIndex<T>,
  taskId: string,
  direction: MoveDirection,
): { target: MoveTarget } | { blocked: MoveBlock } | null {
  const node = index.byId.get(taskId);
  if (!node) {
    return null;
  }
  const siblings = childrenOf(index, node.parentTaskId);
  const position = siblings.findIndex((candidate) => candidate.id === taskId);
  const previous = siblings[position - 1];
  const ownGroupShown = groupShown(index, node.parentTaskId);
  switch (direction) {
    case 'up':
      if (!ownGroupShown) {
        return { blocked: notShown(index) };
      }
      return previous
        ? { target: { parentTaskId: node.parentTaskId, afterTaskId: siblings[position - 2]?.id ?? null } }
        : { blocked: 'first' };
    case 'down': {
      if (!ownGroupShown) {
        return { blocked: notShown(index) };
      }
      const next = siblings[position + 1];
      if (!next) {
        // The last top-level task a cut tree shows: the next one is past the cap.
        return { blocked: index.truncated && node.parentTaskId === null ? 'truncatedTop' : 'last' };
      }
      return { target: { parentTaskId: node.parentTaskId, afterTaskId: next.id } };
    }
    case 'indent':
      if (!previous) {
        // A sibling the filters hide may be the one before it.
        return { blocked: ownGroupShown ? 'noPrevious' : notShown(index) };
      }
      if (!canPlaceUnder(index, taskId, previous.id)) {
        return { blocked: 'depth' };
      }
      if (!groupShown(index, previous.id)) {
        // "Last child" would be the last one shown, before the hidden ones.
        return { blocked: notShown(index) };
      }
      return { target: { parentTaskId: previous.id, afterTaskId: childrenOf(index, previous.id).at(-1)?.id ?? null } };
    case 'outdent': {
      if (node.parentTaskId === null) {
        return { blocked: 'root' };
      }
      const parent = index.byId.get(node.parentTaskId);
      // The parent is always in the response (ancestors come as context rows); without it the grandparent is unknown.
      if (!parent) {
        return { blocked: 'root' };
      }
      // Right after the old parent, among the grandparent's children — all of them shown; never up into a cut tree's
      // top level.
      const target = { parentTaskId: parent.parentTaskId, afterTaskId: parent.id };
      if (!groupShown(index, parent.parentTaskId)) {
        return { blocked: notShown(index) };
      }
      return entersCutTopLevel(index, taskId, target) ? { blocked: 'truncatedTop' } : { target };
    }
  }
}

/**
 * The target of dropping the task on a row (`overId`): before or after that row among its siblings, inside it as its
 * last child, or as its first child (`first`). Null when the drop is refused — the task itself, one of its
 * descendants, a place past level 5, or a sibling group the filters do not show in full (the row's children for
 * inside and first, its siblings for before and after — {@link groupShown}) — and, in a tree cut at 2,000 nodes, a
 * task from below dropped into the top level ({@link entersCutTopLevel}; a top-level task may go anywhere in it).
 */
export function dropTarget<T extends MoveNode>(
  index: MoveIndex<T>,
  taskId: string,
  overId: string,
  zone: DropZone,
): MoveTarget | null {
  const over = index.byId.get(overId);
  if (!over || subtreeIds(index, taskId).has(overId)) {
    return null;
  }
  let target: MoveTarget;
  if (zone === 'first') {
    target = { parentTaskId: over.id, afterTaskId: null };
  } else if (zone === 'inside') {
    const children = childrenOf(index, over.id).filter((candidate) => candidate.id !== taskId);
    target = { parentTaskId: over.id, afterTaskId: children.at(-1)?.id ?? null };
  } else {
    const siblings = childrenOf(index, over.parentTaskId).filter((candidate) => candidate.id !== taskId);
    const position = siblings.findIndex((candidate) => candidate.id === over.id);
    target = {
      parentTaskId: over.parentTaskId,
      afterTaskId: zone === 'after' ? over.id : (siblings[position - 1]?.id ?? null),
    };
  }
  return groupShown(index, target.parentTaskId) &&
    !entersCutTopLevel(index, taskId, target) &&
    canPlaceUnder(index, taskId, target.parentTaskId)
    ? target
    : null;
}

/** The interval a set of children gives their summary (D-129): a one-date child is that one day; no dates — empty. */
export interface DateRange {
  startDate: string | null;
  dueDate: string | null;
}

function rangeOf(node: DateRange): DateRange {
  return { startDate: node.startDate ?? node.dueDate, dueDate: node.dueDate ?? node.startDate };
}

/**
 * A move into a leaf makes it a summary (D-129): its own dates give way to its children's range — here the moved task
 * is its only child, so the range is the task's (empty when it has no dates). For a leaf that had dates and whose dates
 * change, the change to announce (D-132 — it must not happen silently); null otherwise. `subtaskCount` is the server's
 * count of all non-archived children, so a parent whose children the filters hide is not taken for a leaf.
 */
export function leafBecomesSummary<T extends MoveNode>(
  index: MoveIndex<T>,
  taskId: string,
  target: MoveTarget,
): { parent: T; from: DateRange; to: DateRange } | null {
  const node = index.byId.get(taskId);
  const parent = target.parentTaskId === null ? undefined : index.byId.get(target.parentTaskId);
  if (!node || !parent || node.parentTaskId === parent.id || parent.subtaskCount > 0) {
    return null;
  }
  if (parent.startDate === null && parent.dueDate === null) {
    return null;
  }
  const from = { startDate: parent.startDate, dueDate: parent.dueDate };
  const to = rangeOf(node);
  return from.startDate === to.startDate && from.dueDate === to.dueDate ? null : { parent, from, to };
}

/** The last part of a WBS code — the position among the non-archived siblings (D-130). */
function rankOf(code: string | null): number | null {
  if (code === null) {
    return null;
  }
  const rank = Number(code.slice(code.lastIndexOf('.') + 1));
  return Number.isInteger(rank) && rank > 0 ? rank : null;
}

/**
 * The tree as it is after the move (the optimistic step): the task and its subtree under the new parent right after
 * `afterTaskId` (first for null), in pre-order. The subtree's levels follow; the WBS codes are shifted the way the
 * server derives them (D-130) — the old siblings after the task move up one, the new ones from its place down one — so
 * they stay right in a filtered tree too, where siblings are missing. The parents' `subtaskCount` follow, and a leaf
 * that becomes a summary takes its children's range (D-129). The rest comes with the reload. Nodes the move does not
 * change keep their object.
 */
export function applyMove<T extends MoveNode>(nodes: readonly T[], taskId: string, target: MoveTarget): T[] {
  const index = moveIndex(nodes);
  const node = index.byId.get(taskId);
  if (!node) {
    return [...nodes];
  }
  const block = subtreeIds(index, taskId);
  const moved = nodes.filter((candidate) => block.has(candidate.id));
  const rest = nodes.filter((candidate) => !block.has(candidate.id));
  const restIndex = moveIndex(rest);

  // Where the block goes in pre-order: right after `afterTaskId`'s whole subtree; first — right below the new parent
  // (or on top); an `afterTaskId` not in the tree — at the end of the new parent's subtree (or of the tree).
  const endOf = (ids: ReadonlySet<string>) => rest.findLastIndex((candidate) => ids.has(candidate.id)) + 1;
  let at: number;
  if (target.afterTaskId !== null && restIndex.byId.has(target.afterTaskId)) {
    at = endOf(subtreeIds(restIndex, target.afterTaskId));
  } else if (target.afterTaskId === null) {
    at = target.parentTaskId === null ? 0 : rest.findIndex((candidate) => candidate.id === target.parentTaskId) + 1;
  } else {
    at = target.parentTaskId === null ? rest.length : endOf(subtreeIds(restIndex, target.parentTaskId));
  }
  const ordered = [...rest.slice(0, at), ...moved, ...rest.slice(at)];

  // WBS ranks: out of the old group, then into the new one.
  const ranks = new Map<string, number | null>(nodes.map((candidate) => [candidate.id, rankOf(candidate.wbsCode)]));
  const ownRank = ranks.get(taskId) ?? null;
  for (const sibling of childrenOf(index, node.parentTaskId)) {
    const rank = ranks.get(sibling.id) ?? null;
    if (sibling.id !== taskId && rank !== null && ownRank !== null && rank > ownRank) {
      ranks.set(sibling.id, rank - 1);
    }
  }
  const afterRank = target.afterTaskId === null ? 0 : (ranks.get(target.afterTaskId) ?? null);
  const newRank = afterRank === null ? null : afterRank + 1;
  for (const sibling of childrenOf(restIndex, target.parentTaskId)) {
    const rank = ranks.get(sibling.id) ?? null;
    if (rank !== null && newRank !== null && rank >= newRank) {
      ranks.set(sibling.id, rank + 1);
    }
  }
  ranks.set(taskId, newRank);

  const depthShift =
    node.depth === null ? null : (target.parentTaskId === null ? 0 : levelOf(index, target.parentTaskId)) - node.depth;
  const parentChanged = node.parentTaskId !== target.parentTaskId;

  const codes = new Map<string, string | null>();
  return ordered.map((candidate) => {
    const parentId = candidate.id === taskId ? target.parentTaskId : candidate.parentTaskId;
    const rank = ranks.get(candidate.id) ?? null;
    const parentCode = parentId === null ? '' : codes.get(parentId);
    const code =
      rank === null || parentCode === undefined
        ? candidate.wbsCode
        : parentCode === null
          ? null
          : parentId === null
            ? String(rank)
            : `${parentCode}.${rank}`;
    codes.set(candidate.id, code);

    const changes: Partial<MoveNode> = {};
    if (code !== candidate.wbsCode) {
      changes.wbsCode = code;
    }
    if (candidate.id === taskId && parentChanged) {
      changes.parentTaskId = target.parentTaskId;
    }
    if (block.has(candidate.id) && depthShift !== null && depthShift !== 0 && candidate.depth !== null) {
      changes.depth = candidate.depth + depthShift;
    }
    if (parentChanged && candidate.id === node.parentTaskId) {
      changes.subtaskCount = Math.max(0, candidate.subtaskCount - 1);
    }
    if (parentChanged && candidate.id === target.parentTaskId) {
      changes.subtaskCount = candidate.subtaskCount + 1;
      if (candidate.subtaskCount === 0) {
        // A leaf becomes a summary: its only child is the moved task (D-129).
        Object.assign(changes, rangeOf(node));
      }
    }
    return Object.keys(changes).length > 0 ? { ...candidate, ...changes } : candidate;
  });
}
