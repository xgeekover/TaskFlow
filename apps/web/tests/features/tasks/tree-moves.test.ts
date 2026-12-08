import { describe, expect, it } from 'vitest';

import {
  applyMove,
  canPlaceUnder,
  dropTarget,
  entersCutTopLevel,
  groupShown,
  keyboardMove,
  leafBecomesSummary,
  type MoveNode,
  moveIndex,
  placeOf,
  samePlace,
  subtreeHeight,
} from '@/features/tasks/tree-moves';
import { TREE_FILTER_FIELDS, treeHasFilters } from '@/features/tasks/use-tree-moves';
import { type TaskTreeParams, UNFILTERED_TREE_PARAMS } from '@/features/tasks/keys';

/** A node as `getTaskTree` sends it (only what a move reads). */
function node(id: string, parentTaskId: string | null, depth: number, wbsCode: string, extra: Partial<MoveNode> = {}) {
  return { id, title: id, parentTaskId, depth, wbsCode, subtaskCount: 0, startDate: null, dueDate: null, ...extra };
}

/**
 * 1 A
 *   1.1 A1
 *   1.2 A2
 *     1.2.1 A21
 *   1.3 A3
 * 2 B
 * 3 C
 */
function tree(): MoveNode[] {
  return [
    node('A', null, 0, '1', { subtaskCount: 3 }),
    node('A1', 'A', 1, '1.1'),
    node('A2', 'A', 1, '1.2', { subtaskCount: 1 }),
    node('A21', 'A2', 2, '1.2.1'),
    node('A3', 'A', 1, '1.3'),
    node('B', null, 0, '2'),
    node('C', null, 0, '3'),
  ];
}

/** L1 → L2 → L3 → L4, and under L4 two leaves at level 5; a sibling of L4 with one child (height 2). */
function deepTree(): MoveNode[] {
  return [
    node('L1', null, 0, '1', { subtaskCount: 1 }),
    node('L2', 'L1', 1, '1.1', { subtaskCount: 1 }),
    node('L3', 'L2', 2, '1.1.1', { subtaskCount: 2 }),
    node('L4', 'L3', 3, '1.1.1.1', { subtaskCount: 2 }),
    node('L5a', 'L4', 4, '1.1.1.1.1'),
    node('L5b', 'L4', 4, '1.1.1.1.2'),
    node('L4b', 'L3', 3, '1.1.1.2', { subtaskCount: 1 }),
    node('L5c', 'L4b', 4, '1.1.1.2.1'),
  ];
}

const outline = (nodes: readonly MoveNode[]) => nodes.map((each) => `${each.wbsCode}:${each.id}@${each.depth}`);

describe('keyboard and row-menu moves → one moveTask call (D-132, AC-390(b))', () => {
  it('indents into the previous sibling as its last child', () => {
    const index = moveIndex(tree());
    expect(keyboardMove(index, 'A2', 'indent')).toEqual({ target: { parentTaskId: 'A1', afterTaskId: null } });
    expect(keyboardMove(index, 'A3', 'indent')).toEqual({ target: { parentTaskId: 'A2', afterTaskId: 'A21' } });
    expect(keyboardMove(index, 'B', 'indent')).toEqual({ target: { parentTaskId: 'A', afterTaskId: 'A3' } });
  });

  it('does not indent the first sibling (nothing to go under), at the top level or below it', () => {
    const index = moveIndex(tree());
    expect(keyboardMove(index, 'A', 'indent')).toEqual({ blocked: 'noPrevious' });
    expect(keyboardMove(index, 'A1', 'indent')).toEqual({ blocked: 'noPrevious' });
    expect(keyboardMove(index, 'A21', 'indent')).toEqual({ blocked: 'noPrevious' });
  });

  it('outdents right after the old parent, among the parent\'s siblings', () => {
    const index = moveIndex(tree());
    expect(keyboardMove(index, 'A21', 'outdent')).toEqual({ target: { parentTaskId: 'A', afterTaskId: 'A2' } });
    expect(keyboardMove(index, 'A1', 'outdent')).toEqual({ target: { parentTaskId: null, afterTaskId: 'A' } });
  });

  it('does not outdent a top-level task', () => {
    const index = moveIndex(tree());
    expect(keyboardMove(index, 'A', 'outdent')).toEqual({ blocked: 'root' });
    expect(keyboardMove(index, 'C', 'outdent')).toEqual({ blocked: 'root' });
  });

  it('moves up and down with the neighbour\'s afterTaskId (null — first), and stops at the edges', () => {
    const index = moveIndex(tree());
    expect(keyboardMove(index, 'A2', 'up')).toEqual({ target: { parentTaskId: 'A', afterTaskId: null } });
    expect(keyboardMove(index, 'A3', 'up')).toEqual({ target: { parentTaskId: 'A', afterTaskId: 'A1' } });
    expect(keyboardMove(index, 'A1', 'down')).toEqual({ target: { parentTaskId: 'A', afterTaskId: 'A2' } });
    expect(keyboardMove(index, 'B', 'down')).toEqual({ target: { parentTaskId: null, afterTaskId: 'C' } });
    expect(keyboardMove(index, 'A1', 'up')).toEqual({ blocked: 'first' });
    expect(keyboardMove(index, 'A', 'up')).toEqual({ blocked: 'first' });
    expect(keyboardMove(index, 'A3', 'down')).toEqual({ blocked: 'last' });
    expect(keyboardMove(index, 'A21', 'down')).toEqual({ blocked: 'last' });
  });

  it('blocks an indent that would put the task, or a level of its subtree, below level 5 (D-128)', () => {
    const index = moveIndex(deepTree());
    // A level-5 leaf under its level-5 sibling would be at level 6.
    expect(keyboardMove(index, 'L5b', 'indent')).toEqual({ blocked: 'depth' });
    // A level-4 task with a child: itself at level 5, its child at 6.
    expect(keyboardMove(index, 'L4b', 'indent')).toEqual({ blocked: 'depth' });
    expect(subtreeHeight(index, 'L4b')).toBe(2);
    // The same task without its child may go.
    const leaf = moveIndex(deepTree().filter((each) => each.id !== 'L5c').map((each) => ({ ...each, subtaskCount: 0 })));
    expect(keyboardMove(leaf, 'L4b', 'indent')).toEqual({ target: { parentTaskId: 'L4', afterTaskId: 'L5b' } });
  });

  it('counts children the filters left out of the response (subtaskCount) towards the depth', () => {
    // L4b's child is not in a filtered response, but the server counts it.
    const index = moveIndex(deepTree().filter((each) => each.id !== 'L5c'));
    expect(subtreeHeight(index, 'L4b')).toBe(2);
    expect(keyboardMove(index, 'L4b', 'indent')).toEqual({ blocked: 'depth' });
  });

  it('knows nothing of an unknown task', () => {
    expect(keyboardMove(moveIndex(tree()), 'nope', 'up')).toBeNull();
  });
});

describe('a filtered tree: moves only within fully shown sibling groups (review R1)', () => {
  /**
   * A filtered response (codes from the whole tree):
   * 1 P        — 3 children, 2 shown (1.2 hidden)
   *   1.1 P1
   *   1.3 P3
   * 2 Q        — 1 child, none shown
   * 3 R
   */
  const nodes = () => [
    node('P', null, 0, '1', { subtaskCount: 3 }),
    node('P1', 'P', 1, '1.1'),
    node('P3', 'P', 1, '1.3'),
    node('Q', null, 0, '2', { subtaskCount: 1 }),
    node('R', null, 0, '3'),
  ];
  const filtered = () => moveIndex(nodes(), { filtered: true });

  it('knows a group is shown in full: every child under a parent, the top level only without filters', () => {
    const index = filtered();
    expect(groupShown(index, 'P')).toBe(false);
    expect(groupShown(index, 'Q')).toBe(false);
    expect(groupShown(index, 'P1')).toBe(true);
    expect(groupShown(index, 'R')).toBe(true);
    expect(groupShown(index, null)).toBe(false);
    expect(groupShown(index, 'nope')).toBe(false);
    expect(groupShown(moveIndex(nodes()), null)).toBe(true);
    const whole = moveIndex(tree());
    expect([null, 'A', 'A2', 'A21', 'B'].every((parent) => groupShown(whole, parent))).toBe(true);
  });

  it('blocks an indent under a parent whose children are all hidden (it would land first)', () => {
    const index = filtered();
    expect(keyboardMove(index, 'R', 'indent')).toEqual({ blocked: 'hidden' });
    expect(dropTarget(index, 'R', 'Q', 'inside')).toBeNull();
    expect(dropTarget(index, 'R', 'Q', 'first')).toBeNull();
  });

  it('blocks an indent under a parent with only some children shown (it would land before the hidden ones)', () => {
    const index = filtered();
    expect(keyboardMove(index, 'Q', 'indent')).toEqual({ blocked: 'hidden' });
    expect(dropTarget(index, 'R', 'P', 'inside')).toBeNull();
    expect(dropTarget(index, 'R', 'P', 'first')).toBeNull();
    expect(dropTarget(index, 'R', 'P1', 'before')).toBeNull();
    expect(dropTarget(index, 'R', 'P3', 'after')).toBeNull();
  });

  it('blocks up and down among siblings the filters hide some of — and says so, not "first" or "last"', () => {
    const index = filtered();
    expect(keyboardMove(index, 'P3', 'up')).toEqual({ blocked: 'hidden' });
    expect(keyboardMove(index, 'P1', 'down')).toEqual({ blocked: 'hidden' });
    expect(keyboardMove(index, 'P1', 'up')).toEqual({ blocked: 'hidden' });
    expect(keyboardMove(index, 'P3', 'down')).toEqual({ blocked: 'hidden' });
    // No sibling shown before it, but a hidden one may be there.
    expect(keyboardMove(index, 'P1', 'indent')).toEqual({ blocked: 'hidden' });
  });

  it('blocks moves in the top level of a filtered tree (up, down, outdent into it, drops before or after)', () => {
    const index = filtered();
    expect(keyboardMove(index, 'R', 'up')).toEqual({ blocked: 'hidden' });
    expect(keyboardMove(index, 'P', 'down')).toEqual({ blocked: 'hidden' });
    expect(keyboardMove(index, 'P1', 'outdent')).toEqual({ blocked: 'hidden' });
    expect(dropTarget(index, 'P1', 'R', 'after')).toBeNull();
    expect(dropTarget(index, 'P1', 'Q', 'before')).toBeNull();
    // A top-level task's outdent is still "already at the top".
    expect(keyboardMove(index, 'R', 'outdent')).toEqual({ blocked: 'root' });
  });

  it('still moves within a group shown in full, and checks the depth before the filters', () => {
    const index = filtered();
    // P1 has no children at all: P3 goes under it as its only child.
    expect(keyboardMove(index, 'P3', 'indent')).toEqual({ target: { parentTaskId: 'P1', afterTaskId: null } });
    expect(dropTarget(index, 'R', 'P1', 'inside')).toEqual({ parentTaskId: 'P1', afterTaskId: null });
    // Past level 5 is said as such, even under a parent the filters hide children of (clearing them would not help):
    // L4 has a hidden third child, and L4b with its child would reach level 6 under it.
    const deep = moveIndex(
      deepTree().map((each) => (each.id === 'L4' ? { ...each, subtaskCount: 3 } : each)),
      { filtered: true },
    );
    expect(keyboardMove(deep, 'L4b', 'indent')).toEqual({ blocked: 'depth' });
  });

  it('moves as before in the same tree without filters: the top level is whole', () => {
    const index = moveIndex(nodes());
    expect(keyboardMove(index, 'R', 'up')).toEqual({ target: { parentTaskId: null, afterTaskId: 'P' } });
    expect(keyboardMove(index, 'P', 'down')).toEqual({ target: { parentTaskId: null, afterTaskId: 'Q' } });
    expect(keyboardMove(index, 'P1', 'outdent')).toEqual({ target: { parentTaskId: null, afterTaskId: 'P' } });
    expect(dropTarget(index, 'P1', 'R', 'after')).toEqual({ parentTaskId: null, afterTaskId: 'R' });
  });
});

describe('a tree without filters past its 2,000 nodes (WBS-10 review c2)', () => {
  /**
   * An unfiltered response cut by the 2,000-node cap in pre-order: the last top-level task's children are cut off.
   * 1 A        — 2 children, both shown
   *   1.1 A1
   *   1.2 A2
   * 2 Z        — 3 children, 1 shown (1 … 2,000 end here)
   *   2.1 Z1
   */
  const nodes = () => [
    node('A', null, 0, '1', { subtaskCount: 2 }),
    node('A1', 'A', 1, '1.1'),
    node('A2', 'A', 1, '1.2'),
    node('Z', null, 0, '2', { subtaskCount: 3 }),
    node('Z1', 'Z', 1, '2.1'),
  ];

  /** The response says it was cut (`truncated`). */
  const cut = () => moveIndex(nodes(), { truncated: true });

  it('says the cap, not the filters, when a move needs a group the cap cut', () => {
    const index = cut();
    // Its own group cut: up and down, and an indent with no sibling shown before it.
    expect(keyboardMove(index, 'Z1', 'up')).toEqual({ blocked: 'truncated' });
    expect(keyboardMove(index, 'Z1', 'down')).toEqual({ blocked: 'truncated' });
    expect(keyboardMove(index, 'Z1', 'indent')).toEqual({ blocked: 'truncated' });
    // An indent under the cut group (it would land before the children past the cap).
    const underCut = moveIndex([...nodes(), node('Y', null, 0, '3')], { truncated: true });
    expect(keyboardMove(underCut, 'Y', 'indent')).toEqual({ blocked: 'truncated' });
    // A drop into it is refused as in a filtered tree.
    expect(dropTarget(index, 'A2', 'Z1', 'after')).toBeNull();
  });

  it('still moves where every sibling is shown — but no task up into the top level (WBS-14 review R3)', () => {
    const index = cut();
    expect(keyboardMove(index, 'A2', 'up')).toEqual({ target: { parentTaskId: 'A', afterTaskId: null } });
    expect(keyboardMove(index, 'A2', 'indent')).toEqual({ target: { parentTaskId: 'A1', afterTaskId: null } });
    // One more top-level task would renumber the ones past the cap.
    expect(keyboardMove(index, 'Z1', 'outdent')).toEqual({ blocked: 'truncatedTop' });
    // The same nodes in a response that was not cut: the top level is whole.
    expect(keyboardMove(moveIndex(nodes()), 'Z1', 'outdent')).toEqual({ target: { parentTaskId: null, afterTaskId: 'Z' } });
  });

  it('says the filters when the same tree was asked with filters', () => {
    const index = moveIndex(nodes(), { filtered: true, truncated: true });
    expect(keyboardMove(index, 'Z1', 'up')).toEqual({ blocked: 'hidden' });
    expect(keyboardMove(index, 'Z1', 'outdent')).toEqual({ blocked: 'hidden' });
  });
});

describe('the top level of a tree cut at its 2,000 nodes: reorders of its own tasks only (WBS-14 review R3)', () => {
  /**
   * An unfiltered response cut in pre-order: the top-level tasks after Z are past the cap, and so are two of Z's
   * children — the ones shown (A, B, Z) are the first ones, all of them. The hidden ones' WBS codes change only when
   * the number of top-level tasks before them changes or a task passes one of them.
   * 1 A        — 2 children, both shown
   *   1.1 A1
   *   1.2 A2
   * 2 B        — a leaf
   * 3 Z        — 3 children, 1 shown (1 … 2,000 end here; 4, 5 … are not in the response)
   *   3.1 Z1
   */
  const nodes = () => [
    node('A', null, 0, '1', { subtaskCount: 2 }),
    node('A1', 'A', 1, '1.1'),
    node('A2', 'A', 1, '1.2'),
    node('B', null, 0, '2'),
    node('Z', null, 0, '3', { subtaskCount: 3 }),
    node('Z1', 'Z', 1, '3.1'),
  ];
  const cut = () => moveIndex(nodes(), { truncated: true });

  it('counts the top level of a cut tree as shown for its own tasks, the groups under a parent as before', () => {
    const index = cut();
    expect(groupShown(index, null)).toBe(true);
    expect(groupShown(index, 'A')).toBe(true);
    expect(groupShown(index, 'B')).toBe(true);
    expect(groupShown(index, 'Z')).toBe(false);
    // A task from below entering the top level, whatever its parent and wherever it lands.
    expect(entersCutTopLevel(index, 'A1', { parentTaskId: null, afterTaskId: 'A' })).toBe(true);
    expect(entersCutTopLevel(index, 'Z1', { parentTaskId: null, afterTaskId: null })).toBe(true);
    // A top-level task reordered (right after the last one shown too), or a task going below the top level.
    expect(entersCutTopLevel(index, 'B', { parentTaskId: null, afterTaskId: 'Z' })).toBe(false);
    expect(entersCutTopLevel(index, 'A1', { parentTaskId: 'B', afterTaskId: null })).toBe(false);
    expect(entersCutTopLevel(moveIndex(nodes()), 'A1', { parentTaskId: null, afterTaskId: 'A' })).toBe(false);
  });

  it('1. reorders a top-level task anywhere among the ones shown — right after the last one too', () => {
    const index = cut();
    // The first task's up is "first" again, not the cap; its indent has nothing to go under.
    expect(keyboardMove(index, 'A', 'up')).toEqual({ blocked: 'first' });
    expect(keyboardMove(index, 'A', 'indent')).toEqual({ blocked: 'noPrevious' });
    // Two early top-level tasks swap, by either of them.
    expect(keyboardMove(index, 'B', 'up')).toEqual({ target: { parentTaskId: null, afterTaskId: null } });
    expect(keyboardMove(index, 'A', 'down')).toEqual({ target: { parentTaskId: null, afterTaskId: 'B' } });
    // The last two swap, by either of them: B lands right after Z, Z in front of B.
    expect(keyboardMove(index, 'B', 'down')).toEqual({ target: { parentTaskId: null, afterTaskId: 'Z' } });
    expect(keyboardMove(index, 'Z', 'up')).toEqual({ target: { parentTaskId: null, afterTaskId: 'A' } });
    // Drops of a top-level task before or after any top-level row.
    expect(dropTarget(index, 'B', 'Z', 'after')).toEqual({ parentTaskId: null, afterTaskId: 'Z' });
    expect(dropTarget(index, 'A', 'Z', 'after')).toEqual({ parentTaskId: null, afterTaskId: 'Z' });
    expect(dropTarget(index, 'Z', 'A', 'before')).toEqual({ parentTaskId: null, afterTaskId: null });
    expect(dropTarget(index, 'A', 'Z', 'before')).toEqual({ parentTaskId: null, afterTaskId: 'B' });
  });

  it('1. blocks only the last top-level task shown going down — its next one is past the cap', () => {
    const index = cut();
    // Never "last": it is not the last one.
    expect(keyboardMove(index, 'Z', 'down')).toEqual({ blocked: 'truncatedTop' });
    // Cut inside the first top-level task: the only one shown.
    const one = moveIndex(nodes().slice(0, 2), { truncated: true });
    expect(keyboardMove(one, 'A', 'up')).toEqual({ blocked: 'first' });
    expect(keyboardMove(one, 'A', 'down')).toEqual({ blocked: 'truncatedTop' });
    // A top-level task's outdent is still "already at the top".
    expect(keyboardMove(index, 'B', 'outdent')).toEqual({ blocked: 'root' });
  });

  it('2. blocks every move that brings a task from below into the top level — whatever its parent, wherever it lands', () => {
    const index = cut();
    // Outdents of a level-2 task: under the first top-level task and under the last one shown.
    expect(keyboardMove(index, 'A1', 'outdent')).toEqual({ blocked: 'truncatedTop' });
    expect(keyboardMove(index, 'Z1', 'outdent')).toEqual({ blocked: 'truncatedTop' });
    // Drops before or after a top-level row, first among them included.
    expect(dropTarget(index, 'A1', 'A', 'before')).toBeNull();
    expect(dropTarget(index, 'A1', 'B', 'after')).toBeNull();
    expect(dropTarget(index, 'A1', 'Z', 'before')).toBeNull();
    expect(dropTarget(index, 'A1', 'Z', 'after')).toBeNull();
    expect(dropTarget(index, 'Z1', 'A', 'before')).toBeNull();
    // Only the top level: a deeper outdent, and a drop inside a top-level row whose children are all shown, still go.
    expect(keyboardMove(moveIndex(tree(), { truncated: true }), 'A21', 'outdent')).toEqual({
      target: { parentTaskId: 'A', afterTaskId: 'A2' },
    });
    expect(dropTarget(index, 'Z1', 'B', 'inside')).toEqual({ parentTaskId: 'B', afterTaskId: null });
  });

  it('3. takes a top-level task out of the top level only into a group it shows in full', () => {
    const index = cut();
    // B as A's last child (both of A's children shown); Z under B (a leaf).
    expect(keyboardMove(index, 'B', 'indent')).toEqual({ target: { parentTaskId: 'A', afterTaskId: 'A2' } });
    expect(keyboardMove(index, 'Z', 'indent')).toEqual({ target: { parentTaskId: 'B', afterTaskId: null } });
    expect(dropTarget(index, 'B', 'A', 'inside')).toEqual({ parentTaskId: 'A', afterTaskId: 'A2' });
    // Not into Z, whose children the cap cut: it would land before them.
    const afterZ = moveIndex([...nodes(), node('Y', null, 0, '4')], { truncated: true });
    expect(keyboardMove(afterZ, 'Y', 'indent')).toEqual({ blocked: 'truncated' });
    expect(dropTarget(index, 'B', 'Z', 'inside')).toBeNull();
    expect(dropTarget(index, 'B', 'Z', 'first')).toBeNull();
  });

  it('4. keeps the filters\' reason in a cut tree asked with filters — for top-level reorders too', () => {
    const index = moveIndex(nodes(), { filtered: true, truncated: true });
    expect(groupShown(index, null)).toBe(false);
    expect(keyboardMove(index, 'B', 'up')).toEqual({ blocked: 'hidden' });
    expect(keyboardMove(index, 'A', 'up')).toEqual({ blocked: 'hidden' });
    expect(keyboardMove(index, 'A', 'down')).toEqual({ blocked: 'hidden' });
    expect(keyboardMove(index, 'Z', 'down')).toEqual({ blocked: 'hidden' });
    expect(keyboardMove(index, 'A1', 'outdent')).toEqual({ blocked: 'hidden' });
    expect(keyboardMove(index, 'Z1', 'outdent')).toEqual({ blocked: 'hidden' });
    expect(dropTarget(index, 'A1', 'A', 'before')).toBeNull();
    expect(dropTarget(index, 'A1', 'B', 'after')).toBeNull();
  });

  it('4. moves as before at the top level of a tree that was not cut', () => {
    const index = moveIndex(nodes(), { truncated: false });
    expect(groupShown(index, null)).toBe(true);
    expect(keyboardMove(index, 'A', 'up')).toEqual({ blocked: 'first' });
    expect(keyboardMove(index, 'B', 'up')).toEqual({ target: { parentTaskId: null, afterTaskId: null } });
    expect(keyboardMove(index, 'B', 'down')).toEqual({ target: { parentTaskId: null, afterTaskId: 'Z' } });
    expect(keyboardMove(index, 'Z', 'down')).toEqual({ blocked: 'last' });
    expect(keyboardMove(index, 'A1', 'outdent')).toEqual({ target: { parentTaskId: null, afterTaskId: 'A' } });
    expect(keyboardMove(index, 'Z1', 'outdent')).toEqual({ target: { parentTaskId: null, afterTaskId: 'Z' } });
    expect(dropTarget(index, 'A1', 'B', 'after')).toEqual({ parentTaskId: null, afterTaskId: 'B' });
    expect(dropTarget(index, 'A1', 'Z', 'after')).toEqual({ parentTaskId: null, afterTaskId: 'Z' });
    expect(dropTarget(index, 'A1', 'A', 'before')).toEqual({ parentTaskId: null, afterTaskId: null });
    expect(keyboardMove(moveIndex(nodes()), 'Z', 'down')).toEqual({ blocked: 'last' });
  });
});

describe('every tree filter counts for the move guard (WBS-10 F1 — the hierarchy filters of WBS-12 included)', () => {
  const ROOT = '0192f5d0-0000-7000-8000-000000000a01';
  const STATUS = '0192f5d0-0000-7000-8000-000000000a02';
  const PERSON = '0192f5d0-0000-7000-8000-000000000a03';
  /** Each field of `TaskTreeParams` set on its own (the record type below wants one per field — a new one must join). */
  const ONE_FILTER: { [K in keyof TaskTreeParams]-?: Pick<TaskTreeParams, K> } = {
    assigneeIds: { assigneeIds: [PERSON] },
    unassigned: { unassigned: true },
    priorities: { priorities: ['HIGH'] },
    milestoneId: { milestoneId: '0192f5d0-0000-7000-8000-000000000a04' },
    q: { q: '보고서' },
    rootTaskId: { rootTaskId: ROOT },
    leafOnly: { leafOnly: true },
    statusIds: { statusIds: [STATUS] },
    dueAfter: { dueAfter: '2026-10-01' },
    dueBefore: { dueBefore: '2026-10-31' },
  };
  const cases = Object.entries(ONE_FILTER).map(([field, set]) => [field, { ...UNFILTERED_TREE_PARAMS, ...set }] as const);

  /**
   * The tree such a filter may answer with (codes from the whole tree): the top level is never known to be whole, and
   * P's group is cut — 3 children, 2 shown.
   * 1 P
   *   1.1 P1
   *   1.3 P3
   * 2 R
   */
  const answer = () => [
    node('P', null, 0, '1', { subtaskCount: 3 }),
    node('P1', 'P', 1, '1.1'),
    node('P3', 'P', 1, '1.3'),
    node('R', null, 0, '2'),
  ];

  it('has a case for every field of the tree parameters, and no filter in the unfiltered ones', () => {
    expect([...TREE_FILTER_FIELDS].sort()).toEqual(Object.keys(ONE_FILTER).sort());
    expect(Object.keys(UNFILTERED_TREE_PARAMS).sort()).toEqual(Object.keys(ONE_FILTER).sort());
    expect(treeHasFilters(UNFILTERED_TREE_PARAMS)).toBe(false);
    // The values that mean "no filter": an empty search, leafOnly=false.
    expect(treeHasFilters({ ...UNFILTERED_TREE_PARAMS, q: '', leafOnly: false, rootTaskId: null })).toBe(false);
  });

  it.each(cases)('%s alone is a filtered tree', (_field, params) => {
    expect(treeHasFilters(params)).toBe(true);
  });

  it.each(cases)('%s alone blocks top-level moves and moves in a partly shown group', (_field, params) => {
    const index = moveIndex(answer(), { filtered: treeHasFilters(params) });
    // The top level: up, down, an outdent into it, drops before or after a top-level row.
    expect(keyboardMove(index, 'R', 'up')).toEqual({ blocked: 'hidden' });
    expect(keyboardMove(index, 'P', 'down')).toEqual({ blocked: 'hidden' });
    expect(keyboardMove(index, 'P1', 'outdent')).toEqual({ blocked: 'hidden' });
    expect(dropTarget(index, 'P1', 'R', 'after')).toBeNull();
    // P's group (a hidden 1.2): up, down, an indent or a drop into it.
    expect(keyboardMove(index, 'P3', 'up')).toEqual({ blocked: 'hidden' });
    expect(keyboardMove(index, 'P1', 'down')).toEqual({ blocked: 'hidden' });
    expect(dropTarget(index, 'R', 'P', 'inside')).toBeNull();
  });

  it('leaves the same tree movable at the top level without filters', () => {
    const index = moveIndex(answer(), { filtered: treeHasFilters(UNFILTERED_TREE_PARAMS) });
    expect(keyboardMove(index, 'R', 'up')).toEqual({ target: { parentTaskId: null, afterTaskId: null } });
  });
});

describe('mouse drops → one moveTask call', () => {
  it('lands before, after or inside the row under the pointer, or above an expanded summary\'s first child', () => {
    const index = moveIndex(tree());
    expect(dropTarget(index, 'C', 'A2', 'before')).toEqual({ parentTaskId: 'A', afterTaskId: 'A1' });
    expect(dropTarget(index, 'C', 'A1', 'before')).toEqual({ parentTaskId: 'A', afterTaskId: null });
    expect(dropTarget(index, 'C', 'A2', 'after')).toEqual({ parentTaskId: 'A', afterTaskId: 'A2' });
    expect(dropTarget(index, 'C', 'A2', 'inside')).toEqual({ parentTaskId: 'A2', afterTaskId: 'A21' });
    expect(dropTarget(index, 'C', 'B', 'inside')).toEqual({ parentTaskId: 'B', afterTaskId: null });
    expect(dropTarget(index, 'C', 'A2', 'first')).toEqual({ parentTaskId: 'A2', afterTaskId: null });
    // Its own neighbour: before the next sibling is after the previous one, not after itself.
    expect(dropTarget(index, 'A2', 'A3', 'before')).toEqual({ parentTaskId: 'A', afterTaskId: 'A1' });
  });

  it('refuses the task itself, its descendants and places below level 5', () => {
    const index = moveIndex(tree());
    expect(dropTarget(index, 'A2', 'A2', 'inside')).toBeNull();
    expect(dropTarget(index, 'A', 'A21', 'after')).toBeNull();
    expect(dropTarget(index, 'A2', 'A21', 'before')).toBeNull();
    const deep = moveIndex(deepTree());
    expect(dropTarget(deep, 'L4b', 'L5a', 'inside')).toBeNull();
    expect(dropTarget(deep, 'L4b', 'L5a', 'after')).toBeNull();
    expect(dropTarget(deep, 'L5c', 'L5a', 'inside')).toBeNull();
    expect(dropTarget(deep, 'L5c', 'L5a', 'after')).toEqual({ parentTaskId: 'L4', afterTaskId: 'L5a' });
    expect(canPlaceUnder(deep, 'L1', null)).toBe(true);
  });

  it('tells its own place apart (a drop there sends nothing)', () => {
    const index = moveIndex(tree());
    const place = placeOf(index, 'A3');
    const drop = dropTarget(index, 'A3', 'A2', 'after');
    expect(place).toEqual({ parentTaskId: 'A', afterTaskId: 'A2' });
    expect(place !== null && drop !== null && samePlace(place, drop)).toBe(true);
    expect(samePlace({ parentTaskId: 'A', afterTaskId: 'A2' }, { parentTaskId: 'A', afterTaskId: 'A1' })).toBe(false);
    expect(placeOf(index, 'A')).toEqual({ parentTaskId: null, afterTaskId: null });
  });
});

describe('the optimistic step (applyMove)', () => {
  it('indents: the subtree goes under the new parent in pre-order, levels and codes follow', () => {
    const after = applyMove(tree(), 'A3', { parentTaskId: 'A2', afterTaskId: 'A21' });
    expect(outline(after)).toEqual(['1:A@0', '1.1:A1@1', '1.2:A2@1', '1.2.1:A21@2', '1.2.2:A3@2', '2:B@0', '3:C@0']);
    expect(after.find((each) => each.id === 'A3')?.parentTaskId).toBe('A2');
    expect(after.find((each) => each.id === 'A2')?.subtaskCount).toBe(2);
    expect(after.find((each) => each.id === 'A')?.subtaskCount).toBe(2);
  });

  it('outdents a summary with its subtree: after the old parent\'s subtree, the next siblings shift', () => {
    const after = applyMove(tree(), 'A2', { parentTaskId: null, afterTaskId: 'A' });
    expect(outline(after)).toEqual(['1:A@0', '1.1:A1@1', '1.2:A3@1', '2:A2@0', '2.1:A21@1', '3:B@0', '4:C@0']);
  });

  it('moves among siblings (up, down, to the top) and keeps the nodes it does not change', () => {
    const before = tree();
    const down = applyMove(before, 'A1', { parentTaskId: 'A', afterTaskId: 'A2' });
    expect(outline(down)).toEqual(['1:A@0', '1.1:A2@1', '1.1.1:A21@2', '1.2:A1@1', '1.3:A3@1', '2:B@0', '3:C@0']);
    expect(down.find((each) => each.id === 'B')).toBe(before.find((each) => each.id === 'B'));
    const top = applyMove(before, 'C', { parentTaskId: null, afterTaskId: null });
    expect(outline(top)).toEqual(['1:C@0', '2:A@0', '2.1:A1@1', '2.2:A2@1', '2.2.1:A21@2', '2.3:A3@1', '3:B@0']);
  });

  it('shifts the codes from the server\'s, so they stay right when the filters hide siblings', () => {
    // A filtered tree: A's children 1.2 and 1.4 are hidden (codes come from the whole tree).
    const filtered = [
      node('A', null, 0, '1', { subtaskCount: 4 }),
      node('A1', 'A', 1, '1.1'),
      node('A3', 'A', 1, '1.3'),
      node('B', null, 0, '2'),
    ];
    // A3 down one would be after a hidden one; here: up to the first place.
    expect(outline(applyMove(filtered, 'A3', { parentTaskId: 'A', afterTaskId: null }))).toEqual([
      '1:A@0',
      '1.1:A3@1',
      '1.2:A1@1',
      '2:B@0',
    ]);
    // A1 outdented after A: A3 becomes 1.2 (the hidden 1.2 becomes 1.1).
    expect(outline(applyMove(filtered, 'A1', { parentTaskId: null, afterTaskId: 'A' }))).toEqual([
      '1:A@0',
      '1.2:A3@1',
      '2:A1@0',
      '3:B@0',
    ]);
  });

  it('gives a leaf that becomes a summary its child\'s range (D-129): one date is that day, none is empty', () => {
    const dated = [
      node('P', null, 0, '1', { startDate: '2026-10-01', dueDate: '2026-10-10' }),
      node('Q', null, 0, '2', { dueDate: '2026-11-03' }),
      node('R', null, 0, '3'),
    ];
    const withQ = applyMove(dated, 'Q', { parentTaskId: 'P', afterTaskId: null });
    expect(withQ[0]).toMatchObject({ startDate: '2026-11-03', dueDate: '2026-11-03', subtaskCount: 1 });
    expect(withQ[1]).toMatchObject({ parentTaskId: 'P', depth: 1, wbsCode: '1.1' });
    const withR = applyMove(dated, 'R', { parentTaskId: 'P', afterTaskId: null });
    expect(withR[0]).toMatchObject({ startDate: null, dueDate: null });
    // A summary already: its dates come with the reload (its other children are not all in the response).
    const summary = [{ ...dated[0], subtaskCount: 2 } as MoveNode, dated[1] as MoveNode];
    expect(applyMove(summary, 'Q', { parentTaskId: 'P', afterTaskId: null })[0]).toMatchObject({
      startDate: '2026-10-01',
      dueDate: '2026-10-10',
    });
  });
});

describe('a dated leaf that becomes a summary (D-129, D-132 — the live region says it)', () => {
  const nodes = [
    node('P', null, 0, '1', { startDate: '2026-10-01', dueDate: '2026-10-10' }),
    node('Q', null, 0, '2'),
    node('R', null, 0, '3', { startDate: '2026-11-03', dueDate: '2026-11-07' }),
    node('S', null, 0, '4', { startDate: '2026-10-01', dueDate: '2026-10-10' }),
    node('U', null, 0, '5'),
  ];
  const index = moveIndex(nodes);

  it('reports the dates it loses to an undated child (empty) or takes from a dated one', () => {
    expect(leafBecomesSummary(index, 'Q', { parentTaskId: 'P', afterTaskId: null })).toMatchObject({
      parent: { id: 'P' },
      from: { startDate: '2026-10-01', dueDate: '2026-10-10' },
      to: { startDate: null, dueDate: null },
    });
    expect(leafBecomesSummary(index, 'R', { parentTaskId: 'P', afterTaskId: null })?.to).toEqual({
      startDate: '2026-11-03',
      dueDate: '2026-11-07',
    });
  });

  it('says nothing when nothing changes: an undated leaf, the same dates, a summary already, the top level', () => {
    expect(leafBecomesSummary(index, 'Q', { parentTaskId: 'U', afterTaskId: null })).toBeNull();
    expect(leafBecomesSummary(index, 'S', { parentTaskId: 'P', afterTaskId: null })).toBeNull();
    expect(leafBecomesSummary(index, 'Q', { parentTaskId: null, afterTaskId: 'P' })).toBeNull();
    const summary = moveIndex(nodes.map((each) => (each.id === 'P' ? { ...each, subtaskCount: 1 } : each)));
    expect(leafBecomesSummary(summary, 'Q', { parentTaskId: 'P', afterTaskId: null })).toBeNull();
  });
});
