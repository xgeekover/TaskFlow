import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useCallback, useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';

import type { ErrorMessageOverrides } from '@/api/error-messages';
import { ApiError, isApiError } from '@/api/errors';
import { useFormatters } from '@/features/account/use-formatters';
import { refreshProject } from '@/features/projects/api';

import { moveTask, refreshTaskViews, taskKeys, type TaskTree, type TaskTreeNode, type TaskTreeParams } from './api';
import { MAX_TREE_LEVEL } from './tree-model';
import {
  applyMove,
  type DateRange,
  keyboardMove,
  leafBecomesSummary,
  type MoveBlock,
  type MoveDirection,
  moveIndex,
  type MoveTarget,
  placeOf,
  samePlace,
} from './tree-moves';

/** A move the server refused; `id` grows with each, so the same refusal twice is shown (and announced) twice. */
export interface TreeMoveFailure {
  id: number;
  error: unknown;
  taskTitle: string;
}

/** What a refusal says in place of the generic text of its code (the reason, then "it is back in its place"). */
export const TREE_MOVE_ERRORS: ErrorMessageOverrides = {
  VERSION_CONFLICT: 'task:tree.move.conflict',
  INVALID_PARENT_TASK: 'task:tree.move.invalidParent',
  LIMIT_EXCEEDED: 'task:tree.move.limit',
};

/**
 * What a blocked key or menu move says (D-132 — the first sibling, the top level, level 5, siblings the filters hide or
 * the tree's 2,000-node cap leaves out).
 * Interpolated with `title` (the task's) and `max` (the deepest level).
 */
export const TREE_MOVE_BLOCKED = {
  first: 'tree.move.blocked.first',
  last: 'tree.move.blocked.last',
  noPrevious: 'tree.move.blocked.noPrevious',
  root: 'tree.move.blocked.root',
  depth: 'tree.move.blocked.depth',
  hidden: 'tree.move.blocked.hidden',
  truncated: 'tree.move.blocked.truncated',
  truncatedTop: 'tree.move.blocked.truncatedTop',
} as const satisfies Record<MoveBlock, string>;

/**
 * When each tree filter narrows the tree. One entry per field of {@link TaskTreeParams} — a mapped type, so a filter
 * added there without an entry here does not compile (WBS-10 F1): every filter counts for the move guard.
 */
const TREE_FILTER_SET: { readonly [K in keyof TaskTreeParams]-?: (value: TaskTreeParams[K]) => boolean } = {
  assigneeIds: (value) => value.length > 0,
  unassigned: (value) => value,
  priorities: (value) => value.length > 0,
  milestoneId: (value) => value !== null,
  q: (value) => value !== null && value !== '',
  rootTaskId: (value) => value !== null,
  leafOnly: (value) => value,
  statusIds: (value) => value.length > 0,
  dueAfter: (value) => value !== null,
  dueBefore: (value) => value !== null,
};

/** The fields of {@link TaskTreeParams}, all of them (the keys of {@link TREE_FILTER_SET}). */
export const TREE_FILTER_FIELDS = Object.keys(TREE_FILTER_SET) as readonly (keyof TaskTreeParams)[];

/**
 * The tree was asked with filters (any of them — the top-level node and leaf-only ones too): a filtered tree may leave
 * out top-level tasks, so moves there are blocked ({@link groupShown} in `tree-moves`).
 */
export function treeHasFilters(params: TaskTreeParams): boolean {
  return TREE_FILTER_FIELDS.some((field) => isFilterSet(params, field));
}

function isFilterSet<K extends keyof TaskTreeParams>(params: TaskTreeParams, field: K): boolean {
  // TypeScript does not correlate `TREE_FILTER_SET[field]` with `params[field]` for a union `K`; the mapped type does.
  const isSet = TREE_FILTER_SET[field] as (value: TaskTreeParams[K]) => boolean;
  return isSet(params[field]);
}

interface MoveVariables {
  node: TaskTreeNode;
  target: MoveTarget;
  /** What the live region says once the server has saved the move (computed from the tree it was asked on). */
  message: string;
}

interface TreeMovesOptions {
  projectId: string;
  /** The tree query on screen (its key gets the optimistic step and, on a refusal, its rows back). */
  params: TaskTreeParams;
  /** The tree on screen — the cache's is read first (it may already show a move). */
  nodes: readonly TaskTreeNode[];
  /**
   * The tree on screen was cut at its 2,000 nodes (`truncated`; the cache's is read first): its top level may leave
   * out its last tasks, so no task comes up into it and its last task shown does not move down (`entersCutTopLevel` in
   * `tree-moves` — WBS-14 review R3).
   */
  truncated?: boolean;
  /**
   * The moved row is in its new place (the optimistic step), back in its old one (a refusal), or stays (a move to the
   * same place, a move while another is on its way): the grid shows it — expanding the new parent — and, with
   * `keepFocus` (a row that moves, or may), keeps the focus on it until the move has settled (D-132). A move to the same
   * place sends nothing and settles nothing, so it does not hold the focus (`keepFocus` false).
   */
  onPlaced: (taskId: string, parentTaskId: string | null, keepFocus: boolean) => void;
}

export interface TreeMoves {
  /** Moves a task to a place (a drop, or a key or menu move once it is assembled). Nothing is sent for its own place. */
  move: (node: TaskTreeNode, target: MoveTarget) => void;
  /** Alt+Shift+arrows and the row menu (D-132): the move, or the reason it is blocked in the live region. */
  moveBy: (node: TaskTreeNode, direction: MoveDirection) => void;
  /** A move is on its way (until the views have reloaded): the next one waits. */
  pending: boolean;
  /** The polite live region's text: every move, a leaf that became a summary, a blocked key (D-132). */
  announcement: string;
  failure: TreeMoveFailure | null;
  dismissFailure: () => void;
}

/**
 * The list tree's moves (D-131/D-132, WBS-10) — one entry point for the keys, the row menu and the drag: one
 * `moveTask` call shown at once (optimistic), undone with the server's reason on a refusal (409/422 — the error alert),
 * and announced politely when saved, with the dates of a dated leaf that became a summary (D-129). One move at a time:
 * the tree is reloaded after each (`refreshTaskViews`, every task view), and the next waits for that.
 */
export function useTreeMoves({ projectId, params, nodes, truncated = false, onPlaced }: TreeMovesOptions): TreeMoves {
  const { t } = useTranslation('task');
  const formatters = useFormatters();
  const queryClient = useQueryClient();
  const treeKey = taskKeys.tree(projectId, params);
  const [announcement, setAnnouncement] = useState('');
  const [failure, setFailure] = useState<TreeMoveFailure | null>(null);
  const failures = useRef(0);
  /**
   * A move is on its way — set before `mutate`, cleared once it has settled. `isPending` comes a tick late (TanStack
   * notifies its observers in a timeout), so a second key pressed right away would otherwise send a second move with
   * the same version and get a 409 for the user's own double press.
   */
  const inFlight = useRef(false);
  const placed = useRef(onPlaced);
  useEffect(() => {
    placed.current = onPlaced;
  });

  const announce = useCallback((text: string) => {
    // A repeated message must change for screen readers to read it again.
    setAnnouncement((previous) => (previous === text ? `${text}\u200b` : text));
  }, []);

  const mutation = useMutation({
    mutationFn: ({ node, target }: MoveVariables) => moveTask(node.id, { version: node.version, ...target }),
    onMutate: async ({ node, target }): Promise<{ before: TaskTree | undefined; key: typeof treeKey }> => {
      // The key of the tree the move was asked on: the options (and `treeKey`) follow each render, and the filters may
      // change before the answer comes — a refusal puts the rows back where they were taken from, not into another tree.
      const key = treeKey;
      // A reload on its way would put the old tree back over the optimistic one.
      await queryClient.cancelQueries({ queryKey: key });
      const before = queryClient.getQueryData<TaskTree>(key);
      if (before) {
        queryClient.setQueryData<TaskTree>(key, { ...before, nodes: applyMove(before.nodes, node.id, target) });
      }
      placed.current(node.id, target.parentTaskId, true);
      return { before, key };
    },
    onSuccess: (saved, { message }) => {
      queryClient.setQueryData(taskKeys.detail(saved.id), saved);
      announce(message);
    },
    onError: (error, { node }, context) => {
      if (context?.before) {
        queryClient.setQueryData<TaskTree>(context.key, context.before);
      }
      placed.current(node.id, node.parentTaskId, true);
      failures.current += 1;
      setFailure({ id: failures.current, error, taskTitle: node.title });
      if (
        isApiError(error, 'ACCESS_DENIED') ||
        isApiError(error, 'PROJECT_ARCHIVED') ||
        (error instanceof ApiError && error.status === 404)
      ) {
        // My role or the project changed since the tree loaded: show what is true now (read-only, or gone).
        void refreshProject(queryClient, projectId);
      }
    },
    // Awaited: the move stays pending until every view has the server's tree (the next move uses fresh versions).
    onSettled: async (saved, _error, { node }) => {
      try {
        await refreshTaskViews(queryClient, saved ?? node, { keepDetail: saved !== undefined });
      } finally {
        inFlight.current = false;
      }
    },
  });

  const liveTree = () => queryClient.getQueryData<TaskTree>(treeKey);
  const liveNodes = () => liveTree()?.nodes ?? nodes;

  const range = ({ startDate, dueDate }: DateRange) =>
    startDate === dueDate || startDate === null || dueDate === null
      ? formatters.date((startDate ?? dueDate) as string)
      : t('tree.move.range', { start: formatters.date(startDate), due: formatters.date(dueDate) });

  /** The live region's text for a move that is about to be shown: where the task goes, and a leaf's new dates. */
  const movedMessage = (current: readonly TaskTreeNode[], node: TaskTreeNode, target: MoveTarget): string => {
    const index = moveIndex(current);
    const after = applyMove(current, node.id, target);
    const code = after.find((candidate) => candidate.id === node.id)?.wbsCode ?? t('emptyCell');
    const parent = target.parentTaskId === null ? undefined : index.byId.get(target.parentTaskId);
    const moved = parent
      ? t('tree.move.movedUnder', { title: node.title, parent: parent.title, code })
      : t('tree.move.movedTop', { title: node.title, code });
    const summary = leafBecomesSummary(index, node.id, target);
    if (!summary) {
      return moved;
    }
    const dates =
      summary.to.startDate === null && summary.to.dueDate === null
        ? t('tree.move.summaryCleared', { parent: summary.parent.title })
        : t('tree.move.summaryDates', { parent: summary.parent.title, range: range(summary.to) });
    return `${moved} ${dates}`;
  };

  const { mutate, isPending } = mutation;

  const move = (node: TaskTreeNode, target: MoveTarget) => {
    const current = liveNodes();
    const place = placeOf(moveIndex(current), node.id);
    if (place === null || samePlace(place, target)) {
      // Nothing would change (a drop on its own place): no request, the row is the active one but holds no focus.
      placed.current(node.id, node.parentTaskId, false);
      return;
    }
    if (inFlight.current || isPending) {
      placed.current(node.id, node.parentTaskId, true);
      announce(t('tree.move.busy'));
      return;
    }
    // The version of the tree the move was asked on (the cache's — it is what the server last answered).
    const fresh = current.find((candidate) => candidate.id === node.id) ?? node;
    setFailure(null);
    inFlight.current = true;
    mutate({ node: fresh, target, message: movedMessage(current, fresh, target) });
  };

  const moveBy = (node: TaskTreeNode, direction: MoveDirection) => {
    const tree = liveTree();
    const index = moveIndex(tree?.nodes ?? nodes, {
      filtered: treeHasFilters(params),
      truncated: tree?.truncated ?? truncated,
    });
    const result = keyboardMove(index, node.id, direction);
    if (result === null) {
      return;
    }
    if ('blocked' in result) {
      announce(t(TREE_MOVE_BLOCKED[result.blocked], { title: node.title, max: MAX_TREE_LEVEL }));
      return;
    }
    move(node, result.target);
  };

  return {
    move,
    moveBy,
    pending: isPending,
    announcement,
    failure,
    dismissFailure: useCallback(() => setFailure(null), []),
  };
}
