import './task-tree.css';

import { ActionIcon, Anchor, Badge, Box, Group, Menu, Paper, Progress, Table, Text, VisuallyHidden } from '@mantine/core';
import {
  type FocusEvent,
  type KeyboardEvent,
  type PointerEvent,
  type UIEvent,
  useCallback,
  useEffect,
  useId,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
} from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useNavigate } from 'react-router';

import { ErrorAlert } from '@/components/ErrorAlert';
import { ChevronDownIcon, MoreIcon } from '@/components/icons';
import { useFormatters } from '@/features/account/use-formatters';
import { notifySuccess } from '@/lib/notify';
import { revealScrollTop, virtualRows } from '@/lib/virtual-rows';

import type { TaskTreeNode, TaskTreeParams } from './api';
import { taskPath } from './paths';
import { DueDate, PriorityBadge, TaskStatusBadge } from './TaskBadges';
import { TaskFormModal } from './TaskFormModal';
import {
  buildTreeRows,
  canAddChild,
  expandedTo,
  MAX_TREE_LEVEL,
  treeKeyAction,
  type TreeRow,
  visibleFallback,
} from './tree-model';
import { keyboardMove, MOVE_DIRECTIONS, type MoveDirection, type MoveIndex, moveIndex } from './tree-moves';
import { DROP_OPEN_ATTRIBUTE, DROP_ROW_ATTRIBUTE, useTreeDrag } from './use-tree-drag';
import { TREE_MOVE_BLOCKED, TREE_MOVE_ERRORS, treeHasFilters, useTreeMoves } from './use-tree-moves';

/** Every row has this height (one line per cell), so the rows can be virtualised by index. */
export const TREE_ROW_HEIGHT = 44;
const HEADER_HEIGHT = 40;
const INDENT = 20;
const COLUMNS = 8;
/** How long the focus waits for a task's row to appear (a new child arrives with the refetch). */
const FOLLOW_TIMEOUT_MS = 5000;

/** A row the focus goes to once it is rendered (it may arrive with the refetch), for at most {@link FOLLOW_TIMEOUT_MS}. */
function followTarget(taskId: string): { taskId: string; since: number } {
  return { taskId, since: Date.now() };
}

/** Alt+Shift+arrows (D-132 — the wiki tree's keys, not Tab: the grid is one tab stop, WCAG 2.1.2). */
const MOVE_KEYS: Partial<Record<string, MoveDirection>> = {
  ArrowUp: 'up',
  ArrowDown: 'down',
  ArrowRight: 'indent',
  ArrowLeft: 'outdent',
};

const MOVE_LABELS = {
  indent: 'tree.move.indent',
  outdent: 'tree.move.outdent',
  up: 'tree.move.up',
  down: 'tree.move.down',
} as const satisfies Record<MoveDirection, string>;

/** The key of each move, shown next to its menu item (for sighted users — the instructions say it to everyone). */
const MOVE_SHORTCUTS = {
  indent: 'tree.move.shortcut.indent',
  outdent: 'tree.move.shortcut.outdent',
  up: 'tree.move.shortcut.up',
  down: 'tree.move.shortcut.down',
} as const satisfies Record<MoveDirection, string>;

interface TaskTreeGridProps {
  projectId: string;
  /** `getTaskTree` nodes, WBS pre-order. */
  nodes: readonly TaskTreeNode[];
  /** May add subtasks and move tasks (MEMBER or above in a project that is not archived). */
  canWrite: boolean;
  /** The tree query's parameters — its cache key, where a move shows at once (WBS-10). */
  params: TaskTreeParams;
  /** The previous tree is still on screen while one for new filters loads: no moves until it is there. */
  stale?: boolean;
  /**
   * The response was cut at its 2,000 nodes (`truncated`): no move into a group the cut left tasks out of, and no task
   * from below into its top level (WBS-14 review R3).
   */
  truncated?: boolean;
}

/**
 * SCR-09 tree mode (D-132, WBS-09): the project's tasks as a WAI-ARIA treegrid — WBS code, title indented by level with
 * an expand/collapse button, status, assignee, priority, start, due and progress (text and bar — not by colour alone).
 * One tab stop (roving `tabindex` on the rows) and the D-132 key map (`tree-model.ts`); collapsed rows are local state,
 * not remembered between visits. Rows are virtualised (`aria-rowcount`/`aria-rowindex`); the focused row is always
 * rendered, and the focus follows a task, not a row index. Context rows of a filtered tree (`matched=false`) are
 * marked in text. The row menu (Shift+F10, the context menu key, or its button) adds a subtask with the usual form
 * (not on a level-5 row — D-128) and moves the task.
 *
 * Editing (WBS-10, D-132): Alt+Shift+→/←/↑/↓ and the row menu indent, outdent and move the task among its siblings, and
 * a mouse drag drops it before, after or inside another row (`use-tree-drag` — the board's pointer rules, D-068). Each
 * is one `moveTask` call (`use-tree-moves`): shown at once, undone with the server's reason when refused, announced in
 * a polite live region — also when a dated leaf becomes a summary and takes its children's dates (D-129) — and the
 * focus stays on the moved row. A VIEWER (and an archived project) gets none of it. In a filtered tree — and in one cut
 * at its 2,000 nodes — moves are offered only within fully shown sibling groups (`groupShown` in `tree-moves`):
 * elsewhere the key says why, the menu item is marked with the reason, and a drop is refused.
 *
 * The scroller has no fixed height (at most `min(70vh, 720px)`), so its height follows the rows until it reaches the
 * cap: it is measured whenever its box changes size (a ResizeObserver) and whenever the number of visible rows
 * changes, so a grid that mounted with a few rows renders enough of them once the data grows.
 */
export function TaskTreeGrid({
  projectId,
  nodes,
  canWrite,
  params,
  stale = false,
  truncated = false,
}: TaskTreeGridProps) {
  const { t } = useTranslation('task');
  const navigate = useNavigate();
  const formatters = useFormatters();
  const instructionsId = useId();
  const [collapsed, setCollapsed] = useState<ReadonlySet<string>>(() => new Set());
  const [activeId, setActiveId] = useState<string | null>(null);
  const [menuFor, setMenuFor] = useState<string | null>(null);
  const [childOf, setChildOf] = useState<TaskTreeNode | null>(null);
  // The first row at the top of the box, not the raw scroll position: the grid renders again only when it changes.
  const [firstRow, setFirstRow] = useState(0);
  const [viewportHeight, setViewportHeight] = useState(0);
  const scrollerRef = useRef<HTMLDivElement>(null);
  const focusTarget = useRef<{ taskId: string; since: number } | null>(null);
  /** The row that has the DOM focus (null once the focus went elsewhere) — to keep it in the grid when the row goes. */
  const focusedRow = useRef<string | null>(null);
  /**
   * The row a move is showing: it keeps the focus while its move is on its way — a row that moves in the DOM loses it —
   * and is scrolled into view in its new place (or back in its old one).
   */
  const keepFocus = useRef<string | null>(null);
  const canMove = canWrite && !stale;
  // A filtered tree takes moves only within sibling groups it shows in full (`groupShown` — WBS-10 review R1), and so
  // does a tree cut at its 2,000 nodes, whose top level takes reorders of its own tasks only (WBS-14 review R3).
  const filtered = treeHasFilters(params);

  const model = useMemo(() => buildTreeRows(nodes, collapsed), [nodes, collapsed]);
  const treeIndex = useMemo(() => moveIndex(nodes, { filtered, truncated }), [nodes, filtered, truncated]);
  const currentId = visibleFallback(model, activeId);
  const activeIndex = currentId === null ? -1 : (model.indexOf.get(currentId) ?? -1);
  const visibleCount = model.rows.length;

  const moves = useTreeMoves({
    projectId,
    params,
    nodes,
    truncated,
    onPlaced: (taskId, parentTaskId, keep) => {
      if (parentTaskId !== null) {
        // The row must be shown where it went: its new parent (and that parent's ancestors) expanded.
        setCollapsed((current) => {
          const next = expandedTo(current, model.parentOf, parentTaskId);
          next.delete(parentTaskId);
          return next.size === current.size ? current : next;
        });
      }
      setActiveId(taskId);
      if (keep) {
        keepFocus.current = taskId;
      }
    },
  });
  const { drag, control: dragControl, ghost } = useTreeDrag({
    nodes: () => nodes,
    filtered,
    truncated,
    canStart: () => canMove && !moves.pending,
    onDrop: moves.move,
    scroller: scrollerRef,
  });
  const dragIndex = drag ? (model.indexOf.get(drag.node.id) ?? -1) : -1;

  const items = virtualRows({
    scrollTop: firstRow * TREE_ROW_HEIGHT,
    // One row more than the box: the top row may be partly scrolled out, so the window reaches one row lower.
    viewportHeight: viewportHeight > 0 ? viewportHeight - HEADER_HEIGHT + TREE_ROW_HEIGHT : 0,
    count: visibleCount,
    rowHeight: TREE_ROW_HEIGHT,
    // The focused row, and the dragged one while the box scrolls by itself (its pointer capture goes with its element).
    keep: [activeIndex, dragIndex].filter((kept) => kept >= 0),
  });

  const measure = useCallback(() => {
    const element = scrollerRef.current;
    if (element) {
      setViewportHeight(element.clientHeight);
    }
  }, []);

  // The box changes size with the window and with its rows (up to its maximum height).
  useLayoutEffect(() => {
    const element = scrollerRef.current;
    if (!element) {
      return undefined;
    }
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(element);
    return () => observer.disconnect();
  }, [measure]);

  const reveal = useCallback((rowIndex: number) => {
    const element = scrollerRef.current;
    if (!element) {
      return;
    }
    const next = revealScrollTop(rowIndex, TREE_ROW_HEIGHT, element.scrollTop, element.clientHeight, HEADER_HEIGHT);
    if (next !== element.scrollTop) {
      element.scrollTop = next;
      setFirstRow(Math.floor(next / TREE_ROW_HEIGHT));
    }
  }, []);

  // Read again when rows come or go (new data, expand, collapse) — before the paint, so no blank band shows. With fewer
  // rows the browser may have clamped the scroll position without a scroll event (L1): the window follows it.
  useLayoutEffect(() => {
    measure();
    const element = scrollerRef.current;
    if (element) {
      setFirstRow(Math.floor(Math.max(0, element.scrollTop) / TREE_ROW_HEIGHT));
    }
  }, [measure, visibleCount]);

  // The focused row left the grid (a refetch dropped it, say) while the focus was on it: the focus goes to the row that
  // took over the tab stop (its nearest visible ancestor, else the first row) instead of falling to the page — scrolled
  // into view, since that row may be far from where the focus was (I1).
  useLayoutEffect(() => {
    if (currentId === null || activeId === null || currentId === activeId || focusedRow.current !== activeId) {
      return;
    }
    const active = document.activeElement;
    if (active !== null && active !== document.body) {
      return;
    }
    if (activeIndex >= 0) {
      reveal(activeIndex);
    }
    scrollerRef.current?.querySelector<HTMLElement>(`tr[data-task-id="${currentId}"]`)?.focus({ preventScroll: true });
  }, [activeId, currentId, activeIndex, reveal]);

  // A moved row (its move on its way): in view wherever the move put it, and focused again when its element moved in the
  // DOM and lost the focus — taken back only from the page or another row, never from what the user went to meanwhile.
  useLayoutEffect(() => {
    const taskId = keepFocus.current;
    const element = scrollerRef.current;
    const rowIndex = taskId === null ? undefined : model.indexOf.get(taskId);
    if (taskId === null || !element || rowIndex === undefined) {
      return;
    }
    reveal(rowIndex);
    const row = element.querySelector<HTMLElement>(`tr[data-task-id="${taskId}"]`);
    const now = document.activeElement;
    const mayTakeBack =
      now === null || now === document.body || (element.contains(now) && now.matches('tr[data-task-id]'));
    if (row && now !== row && mayTakeBack) {
      row.focus({ preventScroll: true });
    }
  }, [model, reveal]);

  // Once the move has settled (the tree reloaded), the focus is the user's again.
  useEffect(() => {
    if (moves.pending) {
      return undefined;
    }
    const timer = window.setTimeout(() => {
      keepFocus.current = null;
    }, 0);
    return () => window.clearTimeout(timer);
  }, [moves.pending]);

  // The focus left the grid (the user went on to another control): no row takes it back later — neither a new child
  // that arrives with the refetch (I3) nor a moved row.
  useEffect(() => {
    const onFocusIn = (event: globalThis.FocusEvent) => {
      const element = scrollerRef.current;
      if (element && event.target instanceof Node && !element.contains(event.target)) {
        focusTarget.current = null;
        keepFocus.current = null;
      }
    };
    document.addEventListener('focusin', onFocusIn);
    return () => document.removeEventListener('focusin', onFocusIn);
  }, []);

  // A task to focus once its row is rendered (after a key that scrolled, a new child that arrives with the refetch).
  useEffect(() => {
    const target = focusTarget.current;
    if (!target) {
      return;
    }
    const row = scrollerRef.current?.querySelector<HTMLElement>(`tr[data-task-id="${target.taskId}"]`);
    if (row) {
      const index = model.indexOf.get(target.taskId);
      if (index !== undefined) {
        reveal(index);
      }
      if (document.activeElement !== row) {
        row.focus({ preventScroll: true });
      }
      focusTarget.current = null;
    } else if (Date.now() - target.since > FOLLOW_TIMEOUT_MS) {
      focusTarget.current = null;
    }
  });

  /** Moves the roving tab stop and the focus to a task's row (scrolled into view, rendered if it was not). */
  const focusTask = (taskId: string) => {
    setActiveId(taskId);
    const index = model.indexOf.get(taskId);
    if (index !== undefined) {
      reveal(index);
    }
    focusTarget.current = followTarget(taskId);
    const row = scrollerRef.current?.querySelector<HTMLElement>(`tr[data-task-id="${taskId}"]`);
    if (row) {
      row.focus({ preventScroll: true });
      focusTarget.current = null;
    }
  };

  const toggle = (taskId: string, expand: boolean) => {
    setCollapsed((current) => {
      const next = new Set(current);
      if (expand) {
        next.delete(taskId);
      } else {
        next.add(taskId);
      }
      return next;
    });
  };

  const onRowKeyDown = (event: KeyboardEvent<HTMLTableRowElement>, index: number, row: TreeRow<TaskTreeNode>) => {
    if (event.target !== event.currentTarget) {
      return;
    }
    if ((event.key === 'F10' && event.shiftKey) || event.key === 'ContextMenu') {
      if (canWrite) {
        event.preventDefault();
        setMenuFor(row.node.id);
      }
      return;
    }
    const direction =
      event.altKey && event.shiftKey && !event.ctrlKey && !event.metaKey ? MOVE_KEYS[event.key] : undefined;
    if (direction) {
      // A VIEWER's (or an archived project's) Alt+Shift+arrows do nothing here (no editing — D-132).
      if (canMove) {
        event.preventDefault();
        moves.moveBy(row.node, direction);
      }
      return;
    }
    const action = treeKeyAction(model, index, event.key, event);
    if (!action) {
      return;
    }
    event.preventDefault();
    if (action.type === 'focus') {
      const target = model.rows[action.index];
      if (target) {
        focusTask(target.node.id);
      }
    } else if (action.type === 'expand' || action.type === 'collapse') {
      toggle(action.id, action.type === 'expand');
    } else if (action.type === 'open') {
      void navigate(taskPath(action.id));
    }
  };

  const onScroll = (event: UIEvent<HTMLDivElement>) => {
    // Same row, same state: React skips the render, so scrolling within a row costs nothing.
    setFirstRow(Math.floor(Math.max(0, event.currentTarget.scrollTop) / TREE_ROW_HEIGHT));
  };

  const onRowBlur = (event: FocusEvent<HTMLTableRowElement>, taskId: string) => {
    if (event.target !== event.currentTarget) {
      return;
    }
    if (event.relatedTarget !== null) {
      // The focus moved to another element (another row sets itself in its own focus handler).
      focusedRow.current = null;
      return;
    }
    // The focus went nowhere: the page lost it (a click outside any control, another window) — or the row is being
    // removed, which the layout effect above repairs. Only a row still in the document gave the focus away.
    const row = event.currentTarget;
    window.setTimeout(() => {
      if (row.isConnected && focusedRow.current === taskId && document.activeElement !== row) {
        focusedRow.current = null;
      }
    }, 0);
  };

  const renderRow = (row: TreeRow<TaskTreeNode>, index: number) => {
    const { node } = row;
    const withMenu = canWrite;
    const progress = node.progress;
    const dropZone = drag?.overId === node.id ? (drag.target ? (drag.zone ?? undefined) : 'none') : undefined;
    return (
      <Table.Tr
        key={node.id}
        data-task-id={node.id}
        tabIndex={node.id === currentId ? 0 : -1}
        aria-level={row.level}
        aria-setsize={row.setSize}
        aria-posinset={row.posInSet}
        aria-expanded={row.expanded}
        aria-rowindex={index + 2}
        onFocus={(event) => {
          if (event.target === event.currentTarget) {
            focusedRow.current = node.id;
            setActiveId(node.id);
            if (keepFocus.current !== node.id) {
              // Another row took the focus: the moved one does not take it back.
              keepFocus.current = null;
            }
          }
        }}
        onBlur={(event) => onRowBlur(event, node.id)}
        onKeyDown={(event) => onRowKeyDown(event, index, row)}
        // A mouse drag from the row moves the task (`use-tree-drag` finds the drop row by `data-drop-task-id`).
        {...(canMove
          ? {
              [DROP_ROW_ATTRIBUTE]: node.id,
              // Its children are shown right below it: the bottom of the row is above the first of them.
              [DROP_OPEN_ATTRIBUTE]: row.hasChildren && row.expanded ? true : undefined,
              'data-drop': dropZone,
              'data-drag-source': drag?.subtree.has(node.id) || undefined,
              onPointerDown: (event: PointerEvent<HTMLTableRowElement>) => dragControl.press(event, node),
              onPointerMove: dragControl.follow,
              onPointerUp: dragControl.release,
              onPointerCancel: dragControl.cancel,
              onLostPointerCapture: dragControl.lose,
            }
          : {})}
        // The focus ring is the app's (task-tree.css — `--tf-focus-ring`), as are the drop lines.
        style={{
          height: TREE_ROW_HEIGHT,
          // Above the first child: the line starts where the children's titles do.
          ...(dropZone === 'first' ? { '--tf-tree-drop-indent': `${row.level * INDENT}px` } : {}),
        }}
      >
        <Table.Td role="gridcell" style={{ whiteSpace: 'nowrap' }}>{node.wbsCode ?? t('emptyCell')}</Table.Td>
        <Table.Th scope="row" fw={500}>
          <Group gap={4} wrap="nowrap" pl={(row.level - 1) * INDENT}>
            {row.hasChildren ? (
              <ActionIcon
                variant="subtle"
                color="gray"
                size="sm"
                tabIndex={-1}
                aria-label={t(row.expanded ? 'tree.collapse' : 'tree.expand', { title: node.title })}
                // The focus stays on the row (one tab stop): the button is for the mouse, the keys do the same.
                onMouseDown={(event) => event.preventDefault()}
                onClick={() => {
                  toggle(node.id, !row.expanded);
                  focusTask(node.id);
                }}
              >
                <ChevronDownIcon
                  size={14}
                  style={{ transform: row.expanded ? undefined : 'rotate(-90deg)', transition: 'transform 120ms' }}
                />
              </ActionIcon>
            ) : (
              <Box w={22} aria-hidden="true" style={{ flexShrink: 0 }} />
            )}
            <Anchor component={Link} to={taskPath(node.id)} tabIndex={-1} size="sm" truncate="end" maw={360}>
              {node.title}
            </Anchor>
            {node.matched ? null : (
              <Badge variant="default" tt="none" style={{ flexShrink: 0 }}>
                {t('tree.context')}
              </Badge>
            )}
            {withMenu ? (
              <Menu
                opened={menuFor === node.id}
                onChange={(opened) => setMenuFor(opened ? node.id : null)}
                onClose={() => {
                  if (childOf === null) {
                    focusTask(node.id);
                  }
                }}
                position="bottom-end"
                // The menu opens on its first available item (`data-autofocus`), not on Mantine's hidden focus
                // placeholder, which would take the initial focus and cost an extra ↓ (WBS-13 F-a).
                withInitialFocusPlaceholder={false}
              >
                <Menu.Target>
                  <ActionIcon
                    variant="subtle"
                    color="gray"
                    size="sm"
                    tabIndex={-1}
                    ml="auto"
                    aria-label={t('tree.rowMenu', { title: node.title })}
                  >
                    <MoreIcon size={14} />
                  </ActionIcon>
                </Menu.Target>
                <Menu.Dropdown>
                  <RowMenuItems
                    node={node}
                    index={treeIndex}
                    canAdd={canAddChild(row.level)}
                    canMove={canMove}
                    onAddChild={() => setChildOf(node)}
                    onMove={(direction) => moves.moveBy(node, direction)}
                  />
                </Menu.Dropdown>
              </Menu>
            ) : null}
          </Group>
        </Table.Th>
        <Table.Td role="gridcell">
          <TaskStatusBadge status={node.status} />
        </Table.Td>
        <Table.Td role="gridcell">
          <Text size="sm" truncate="end" maw={160}>
            {node.assignee?.displayName ?? t('unassigned')}
          </Text>
        </Table.Td>
        <Table.Td role="gridcell">
          <PriorityBadge priority={node.priority} />
        </Table.Td>
        <Table.Td role="gridcell" style={{ whiteSpace: 'nowrap' }}>
          {node.startDate ? formatters.date(node.startDate) : t('noDate')}
        </Table.Td>
        <Table.Td role="gridcell" style={{ whiteSpace: 'nowrap' }}>
          <DueDate task={node} />
        </Table.Td>
        <Table.Td role="gridcell">
          {progress && progress.total > 0 ? (
            <Group gap={6} wrap="nowrap">
              <Text size="sm" style={{ whiteSpace: 'nowrap' }}>
                {t('tree.progress', progress)}
              </Text>
              {/* The text says it; the bar only shows it at a glance. */}
              <Progress value={(progress.done / progress.total) * 100} w={56} size="sm" aria-hidden="true" />
            </Group>
          ) : (
            <Text size="sm">{t('emptyCell')}</Text>
          )}
        </Table.Td>
      </Table.Tr>
    );
  };

  return (
    <Box>
      <Text id={instructionsId} size="sm" mb="xs">
        {/* The row menu and the moves are only mentioned where there are any (not for a VIEWER or in an archived project). */}
        {t(canWrite ? 'tree.instructionsWithMenu' : 'tree.instructions')}
      </Text>
      {/* Polite: a move is announced without interrupting; a refusal is an alert of its own (below). */}
      <VisuallyHidden role="status" aria-live="polite" aria-atomic="true" className="tf-tree-moves">
        {moves.announcement}
      </VisuallyHidden>
      {moves.failure ? (
        <Box mb="xs">
          <ErrorAlert
            // A new refusal is a new alert, so it is announced even when the text is the same.
            key={moves.failure.id}
            error={moves.failure.error}
            title={t('tree.move.failed', { title: moves.failure.taskTitle })}
            overrides={TREE_MOVE_ERRORS}
            onClose={moves.dismissFailure}
            closeLabel={t('board.dismiss')}
          >
            <Text size="sm">{t('tree.move.reverted')}</Text>
          </ErrorAlert>
        </Box>
      ) : null}
      {/* The grid scrolls inside this box both ways (a wide table, like the flat one's scroll container — NFR-103). */}
      <div
        ref={scrollerRef}
        className="tf-tree-scroller"
        data-dragging={drag ? true : undefined}
        // Over a row that refuses the drop: the "not allowed" cursor on the whole box — the dragged row holds the
        // pointer capture, so the cursor is its (inherited) one, not the row's under the pointer (review R6).
        data-refused={drag && drag.overId !== null && drag.target === null ? true : undefined}
        onScroll={onScroll}
        style={{ maxHeight: 'min(70vh, 720px)', overflow: 'auto', position: 'relative' }}
      >
        <Table
          role="treegrid"
          aria-label={t('tree.caption')}
          aria-describedby={instructionsId}
          aria-rowcount={model.rows.length + 1}
          aria-colcount={COLUMNS}
          miw={1040}
          stickyHeader
          highlightOnHover
          verticalSpacing={6}
        >
          <Table.Thead>
            <Table.Tr aria-rowindex={1} style={{ height: HEADER_HEIGHT }}>
              <Table.Th scope="col">{t('list.columnWbs')}</Table.Th>
              <Table.Th scope="col">{t('list.columnTitle')}</Table.Th>
              <Table.Th scope="col">{t('list.columnStatus')}</Table.Th>
              <Table.Th scope="col">{t('list.columnAssignee')}</Table.Th>
              <Table.Th scope="col">{t('list.columnPriority')}</Table.Th>
              <Table.Th scope="col">{t('list.columnStart')}</Table.Th>
              <Table.Th scope="col">{t('list.columnDue')}</Table.Th>
              <Table.Th scope="col">{t('tree.columnProgress')}</Table.Th>
            </Table.Tr>
          </Table.Thead>
          <Table.Tbody>
            {items.map((item) => {
              if (item.kind === 'gap') {
                return (
                  <tr key={item.key} aria-hidden="true">
                    <td colSpan={COLUMNS} style={{ height: item.size, padding: 0, border: 0 }} />
                  </tr>
                );
              }
              const row = model.rows[item.index];
              return row ? renderRow(row, item.index) : null;
            })}
          </Table.Tbody>
        </Table>
      </div>
      <TaskFormModal
        opened={childOf !== null}
        onClose={() => {
          const parent = childOf;
          setChildOf(null);
          if (parent) {
            focusTask(parent.id);
          }
        }}
        projectId={projectId}
        parent={childOf ? { id: childOf.id, title: childOf.title } : null}
        onCreated={(task) => {
          const parent = childOf;
          setChildOf(null);
          notifySuccess(t('form.subtaskCreated', { title: task.title }));
          if (parent) {
            // Show the new child: its parent (and the parent's ancestors) expanded, the focus on it once it arrives.
            setCollapsed((current) => {
              const next = expandedTo(current, model.parentOf, parent.id);
              next.delete(parent.id);
              return next;
            });
          }
          setActiveId(task.id);
          focusTarget.current = followTarget(task.id);
        }}
      />
      {drag ? (
        // The task under the pointer; the pointer goes through it to the row below (the drop target).
        <Paper
          ref={ghost}
          withBorder
          shadow="md"
          p="xs"
          radius="md"
          aria-hidden="true"
          className="tf-tree-ghost"
          style={{ transform: `translate(${drag.startX + 12}px, ${drag.startY + 12}px)` }}
        >
          <Text size="sm" fw={600} lineClamp={2}>
            {drag.node.title}
          </Text>
        </Paper>
      ) : null}
    </Box>
  );
}

interface RowMenuItemsProps {
  node: TaskTreeNode;
  index: MoveIndex<TaskTreeNode>;
  /** "Add subtask" — not on a level-5 row (D-128). */
  canAdd: boolean;
  /** Moves may be asked for (not while the tree of other filters is still on screen). */
  canMove: boolean;
  onAddChild: () => void;
  onMove: (direction: MoveDirection) => void;
}

/**
 * The row menu's items (D-132): "add subtask", then indent, outdent, move up and move down. Where the key would be
 * blocked (the first sibling's indent and up, the last one's down, a top-level task's outdent, an indent past level 5,
 * siblings the filters hide) the item is marked unavailable (`aria-disabled`, dimmed) but stays in the arrow-key order
 * — Mantine skips truly disabled items — with the reason as its description (and tooltip), and choosing it announces
 * the reason, like the key (review R5). While the tree of other filters is still on screen (`canMove` false) the items
 * are disabled outright. Rendered only while the menu is open, so the rules are worked out for that row alone.
 */
function RowMenuItems({ node, index, canAdd, canMove, onAddChild, onMove }: RowMenuItemsProps) {
  const { t } = useTranslation('task');
  const reasonId = useId();
  const results = new Map(
    MOVE_DIRECTIONS.map((direction) => [direction, canMove ? keyboardMove(index, node.id, direction) : null] as const),
  );
  const reasonOf = (direction: MoveDirection): string | null => {
    const result = results.get(direction);
    return result && 'blocked' in result
      ? t(TREE_MOVE_BLOCKED[result.blocked], { title: node.title, max: MAX_TREE_LEVEL })
      : null;
  };
  const allowed = (direction: MoveDirection) => {
    const result = results.get(direction);
    return result !== null && result !== undefined && 'target' in result;
  };
  const first = canAdd ? 'add' : MOVE_DIRECTIONS.find(allowed);
  return (
    <>
      {canAdd ? (
        <Menu.Item data-autofocus onClick={onAddChild}>
          {t('tree.addChild')}
        </Menu.Item>
      ) : null}
      {MOVE_DIRECTIONS.map((direction) => {
        const reason = reasonOf(direction);
        return (
          <Menu.Item
            key={direction}
            disabled={!canMove}
            className="tf-tree-menu-item"
            {...(reason === null
              ? {}
              : { 'aria-disabled': true, 'aria-describedby': `${reasonId}-${direction}`, title: reason })}
            data-autofocus={first === direction ? true : undefined}
            rightSection={
              <Text size="xs" c="dimmed" aria-hidden="true">
                {t(MOVE_SHORTCUTS[direction])}
              </Text>
            }
            onClick={() => onMove(direction)}
          >
            {t(MOVE_LABELS[direction])}
          </Menu.Item>
        );
      })}
      {/* The reasons, for `aria-describedby` only (a hidden element still names what refers to it). */}
      {MOVE_DIRECTIONS.map((direction) => {
        const reason = reasonOf(direction);
        return reason === null ? null : (
          <span key={direction} id={`${reasonId}-${direction}`} hidden>
            {reason}
          </span>
        );
      })}
    </>
  );
}
