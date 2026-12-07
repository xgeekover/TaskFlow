import { describe, expect, it } from 'vitest';

import {
  buildTreeRows,
  canAddChild,
  expandedTo,
  MAX_TREE_LEVEL,
  type TreeNodeInput,
  treeKeyAction,
  visibleFallback,
} from '@/features/tasks/tree-model';

/**
 * 1 A          (summary)
 *   1.1 B      (summary)
 *     1.1.1 C
 *   1.2 D
 * 2 E
 */
const NODES: TreeNodeInput[] = [
  { id: 'A', parentTaskId: null, depth: 0 },
  { id: 'B', parentTaskId: 'A', depth: 1 },
  { id: 'C', parentTaskId: 'B', depth: 2 },
  { id: 'D', parentTaskId: 'A', depth: 1 },
  { id: 'E', parentTaskId: null, depth: 0 },
];

const ids = (model: ReturnType<typeof buildTreeRows>) => model.rows.map((row) => row.node.id);

describe('tree model — visible rows and ARIA position (D-132, AC-390(a))', () => {
  it('keeps the server pre-order with level = depth + 1, set size and position among siblings', () => {
    const model = buildTreeRows(NODES, new Set());

    expect(ids(model)).toEqual(['A', 'B', 'C', 'D', 'E']);
    expect(model.rows.map((row) => [row.level, row.setSize, row.posInSet])).toEqual([
      [1, 2, 1],
      [2, 2, 1],
      [3, 1, 1],
      [2, 2, 2],
      [1, 2, 2],
    ]);
    // `aria-expanded` only on rows with children; leaves have none.
    expect(model.rows.map((row) => row.expanded)).toEqual([true, true, undefined, undefined, undefined]);
    expect(model.indexOf.get('D')).toBe(3);
  });

  it('leaves out every descendant of a collapsed row, at any depth', () => {
    expect(ids(buildTreeRows(NODES, new Set(['A'])))).toEqual(['A', 'E']);
    const collapsedB = buildTreeRows(NODES, new Set(['B']));
    expect(ids(collapsedB)).toEqual(['A', 'B', 'D', 'E']);
    expect(collapsedB.rows[1]?.expanded).toBe(false);
    // Collapsing a leaf (or an unknown id) changes nothing.
    expect(ids(buildTreeRows(NODES, new Set(['C', 'nope'])))).toEqual(['A', 'B', 'C', 'D', 'E']);
  });

  it('treats a node whose parent is not in the response as top-level, and reads a missing depth from the chain', () => {
    const model = buildTreeRows(
      [
        { id: 'X', parentTaskId: 'gone', depth: null },
        { id: 'Y', parentTaskId: 'X', depth: null },
      ],
      new Set(),
    );
    expect(model.rows.map((row) => [row.node.id, row.parentId, row.level])).toEqual([
      ['X', null, 1],
      ['Y', 'X', 2],
    ]);
    expect(buildTreeRows([], new Set()).rows).toEqual([]);
  });

  it('counts positions per parent when sibling groups interleave in pre-order, and on a wide level', () => {
    // A's children are split by B's subtree; the top level is split by A's.
    const model = buildTreeRows(
      [
        { id: 'A', parentTaskId: null, depth: 0 },
        { id: 'A1', parentTaskId: 'A', depth: 1 },
        { id: 'A1a', parentTaskId: 'A1', depth: 2 },
        { id: 'A1b', parentTaskId: 'A1', depth: 2 },
        { id: 'A2', parentTaskId: 'A', depth: 1 },
        { id: 'A3', parentTaskId: 'A', depth: 1 },
        { id: 'B', parentTaskId: null, depth: 0 },
      ],
      new Set(),
    );
    expect(model.rows.map((row) => [row.node.id, row.setSize, row.posInSet])).toEqual([
      ['A', 2, 1],
      ['A1', 3, 1],
      ['A1a', 2, 1],
      ['A1b', 2, 2],
      ['A2', 3, 2],
      ['A3', 3, 3],
      ['B', 2, 2],
    ]);
    // Collapsing keeps the positions (they count the siblings in the response, shown or not).
    expect(buildTreeRows(NODES, new Set(['A'])).rows.map((row) => [row.node.id, row.posInSet])).toEqual([
      ['A', 1],
      ['E', 2],
    ]);
    const wide = Array.from({ length: 2000 }, (_, index) => ({ id: `T${index}`, parentTaskId: null, depth: 0 }));
    const rows = buildTreeRows(wide, new Set()).rows;
    expect(rows.every((row, index) => row.posInSet === index + 1 && row.setSize === 2000)).toBe(true);
  });

  it('expands the path to a task', () => {
    const model = buildTreeRows(NODES, new Set());
    expect([...expandedTo(new Set(['A', 'B', 'E']), model.parentOf, 'C')]).toEqual(['E']);
  });

  it('sends the focus of a hidden task to its nearest visible ancestor, else the first row', () => {
    const model = buildTreeRows(NODES, new Set(['A']));
    expect(visibleFallback(model, 'C')).toBe('A');
    expect(visibleFallback(model, 'E')).toBe('E');
    expect(visibleFallback(model, 'unknown')).toBe('A');
    expect(visibleFallback(model, null)).toBe('A');
    expect(visibleFallback(buildTreeRows([], new Set()), 'A')).toBeNull();
  });
});

describe('tree model — key map (D-132: ↑ ↓ → ← Home End Enter)', () => {
  const model = buildTreeRows(NODES, new Set());

  it('moves up and down the visible rows, stopping at either end', () => {
    expect(treeKeyAction(model, 0, 'ArrowDown')).toEqual({ type: 'focus', index: 1 });
    expect(treeKeyAction(model, 1, 'ArrowUp')).toEqual({ type: 'focus', index: 0 });
    expect(treeKeyAction(model, 0, 'ArrowUp')).toEqual({ type: 'none' });
    expect(treeKeyAction(model, 4, 'ArrowDown')).toEqual({ type: 'none' });
  });

  it('goes to the first and last visible row with Home and End', () => {
    expect(treeKeyAction(model, 2, 'Home')).toEqual({ type: 'focus', index: 0 });
    expect(treeKeyAction(model, 2, 'End')).toEqual({ type: 'focus', index: 4 });
    const collapsed = buildTreeRows(NODES, new Set(['A']));
    expect(treeKeyAction(collapsed, 0, 'End')).toEqual({ type: 'focus', index: 1 });
  });

  it('→ expands a collapsed summary, goes to the first child of an expanded one, and leaves a leaf alone', () => {
    const collapsed = buildTreeRows(NODES, new Set(['B']));
    expect(treeKeyAction(collapsed, 1, 'ArrowRight')).toEqual({ type: 'expand', id: 'B' });
    expect(treeKeyAction(model, 1, 'ArrowRight')).toEqual({ type: 'focus', index: 2 });
    expect(treeKeyAction(model, 2, 'ArrowRight')).toEqual({ type: 'none' });
  });

  it('← collapses an expanded summary, otherwise goes to the parent row; a top-level leaf stays', () => {
    expect(treeKeyAction(model, 1, 'ArrowLeft')).toEqual({ type: 'collapse', id: 'B' });
    expect(treeKeyAction(model, 2, 'ArrowLeft')).toEqual({ type: 'focus', index: 1 });
    const collapsed = buildTreeRows(NODES, new Set(['B']));
    expect(treeKeyAction(collapsed, 1, 'ArrowLeft')).toEqual({ type: 'focus', index: 0 });
    expect(treeKeyAction(model, 4, 'ArrowLeft')).toEqual({ type: 'none' });
  });

  it('opens the task with Enter and leaves other keys and modified keys to the browser (WBS-10 owns Alt+Shift)', () => {
    expect(treeKeyAction(model, 3, 'Enter')).toEqual({ type: 'open', id: 'D' });
    expect(treeKeyAction(model, 0, 'Tab')).toBeNull();
    expect(treeKeyAction(model, 0, 'ArrowRight', { altKey: true, shiftKey: true })).toBeNull();
    expect(treeKeyAction(model, 0, 'ArrowDown', { ctrlKey: true })).toBeNull();
    expect(treeKeyAction(model, 9, 'ArrowDown')).toBeNull();
  });

  it('offers "add subtask" up to level 4 only — a child at level 5 is the deepest (D-128)', () => {
    expect(MAX_TREE_LEVEL).toBe(5);
    expect(canAddChild(1)).toBe(true);
    expect(canAddChild(4)).toBe(true);
    expect(canAddChild(5)).toBe(false);
  });
});
