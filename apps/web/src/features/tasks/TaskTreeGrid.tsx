import './task-tree.css';

import { ActionIcon, Anchor, Badge, Box, Group, Menu, Progress, Table, Text } from '@mantine/core';
import {
  type FocusEvent,
  type KeyboardEvent,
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

import { ChevronDownIcon, MoreIcon } from '@/components/icons';
import { useFormatters } from '@/features/account/use-formatters';
import { notifySuccess } from '@/lib/notify';
import { revealScrollTop, virtualRows } from '@/lib/virtual-rows';

import type { TaskTreeNode } from './api';
import { taskPath } from './paths';
import { DueDate, PriorityBadge, TaskStatusBadge } from './TaskBadges';
import { TaskFormModal } from './TaskFormModal';
import { buildTreeRows, canAddChild, expandedTo, treeKeyAction, type TreeRow, visibleFallback } from './tree-model';

/** Every row has this height (one line per cell), so the rows can be virtualised by index. */
export const TREE_ROW_HEIGHT = 44;
const HEADER_HEIGHT = 40;
const INDENT = 20;
const COLUMNS = 8;
/** How long the focus waits for a task's row to appear (a new child arrives with the refetch). */
const FOLLOW_TIMEOUT_MS = 5000;

interface TaskTreeGridProps {
  projectId: string;
  /** `getTaskTree` nodes, WBS pre-order. */
  nodes: readonly TaskTreeNode[];
  /** May add subtasks (MEMBER or above in a project that is not archived). */
  canWrite: boolean;
}

/**
 * SCR-09 tree mode (D-132, WBS-09): the project's tasks as a WAI-ARIA treegrid — WBS code, title indented by level with
 * an expand/collapse button, status, assignee, priority, start, due and progress (text and bar — not by colour alone).
 * One tab stop (roving `tabindex` on the rows) and the D-132 key map (`tree-model.ts`); collapsed rows are local state,
 * not remembered between visits. Rows are virtualised (`aria-rowcount`/`aria-rowindex`); the focused row is always
 * rendered, and the focus follows a task, not a row index. Context rows of a filtered tree (`matched=false`) are
 * marked in text. The row menu (Shift+F10, the context menu key, or its button) adds a subtask with the usual form,
 * except on a level-5 row (D-128). Editing the tree (indent, outdent, moving) is WBS-10.
 *
 * The scroller has no fixed height (at most `min(70vh, 720px)`), so its height follows the rows until it reaches the
 * cap: it is measured whenever its box changes size (a ResizeObserver) and whenever the number of visible rows
 * changes, so a grid that mounted with a few rows renders enough of them once the data grows.
 */
export function TaskTreeGrid({ projectId, nodes, canWrite }: TaskTreeGridProps) {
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

  const model = useMemo(() => buildTreeRows(nodes, collapsed), [nodes, collapsed]);
  const currentId = visibleFallback(model, activeId);
  const activeIndex = currentId === null ? -1 : (model.indexOf.get(currentId) ?? -1);
  const visibleCount = model.rows.length;
  const items = virtualRows({
    scrollTop: firstRow * TREE_ROW_HEIGHT,
    // One row more than the box: the top row may be partly scrolled out, so the window reaches one row lower.
    viewportHeight: viewportHeight > 0 ? viewportHeight - HEADER_HEIGHT + TREE_ROW_HEIGHT : 0,
    count: visibleCount,
    rowHeight: TREE_ROW_HEIGHT,
    keep: activeIndex >= 0 ? [activeIndex] : [],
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

  // Read again when rows come or go (new data, expand, collapse) — before the paint, so no blank band shows.
  useLayoutEffect(() => {
    measure();
  }, [measure, visibleCount]);

  // The focused row left the grid (a refetch dropped it, say) while the focus was on it: the focus goes to the row that
  // took over the tab stop (its nearest visible ancestor, else the first row) instead of falling to the page.
  useLayoutEffect(() => {
    if (currentId === null || activeId === null || currentId === activeId || focusedRow.current !== activeId) {
      return;
    }
    const active = document.activeElement;
    if (active !== null && active !== document.body) {
      return;
    }
    scrollerRef.current?.querySelector<HTMLElement>(`tr[data-task-id="${currentId}"]`)?.focus({ preventScroll: true });
  }, [activeId, currentId]);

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

  function reveal(index: number) {
    const element = scrollerRef.current;
    if (!element) {
      return;
    }
    const next = revealScrollTop(index, TREE_ROW_HEIGHT, element.scrollTop, element.clientHeight, HEADER_HEIGHT);
    if (next !== element.scrollTop) {
      element.scrollTop = next;
      setFirstRow(Math.floor(next / TREE_ROW_HEIGHT));
    }
  }

  /** Moves the roving tab stop and the focus to a task's row (scrolled into view, rendered if it was not). */
  const focusTask = (taskId: string) => {
    setActiveId(taskId);
    const index = model.indexOf.get(taskId);
    if (index !== undefined) {
      reveal(index);
    }
    focusTarget.current = { taskId, since: Date.now() };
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
      if (canWrite && canAddChild(row.level)) {
        event.preventDefault();
        setMenuFor(row.node.id);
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
    const withMenu = canWrite && canAddChild(row.level);
    const progress = node.progress;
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
          }
        }}
        onBlur={(event) => onRowBlur(event, node.id)}
        onKeyDown={(event) => onRowKeyDown(event, index, row)}
        // The focus ring is the app's (task-tree.css — `--tf-focus-ring`).
        style={{ height: TREE_ROW_HEIGHT }}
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
                  <Menu.Item data-autofocus onClick={() => setChildOf(node)}>
                    {t('tree.addChild')}
                  </Menu.Item>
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
        {/* The row menu is only mentioned where rows can have one (not for a VIEWER or in an archived project). */}
        {t(canWrite ? 'tree.instructionsWithMenu' : 'tree.instructions')}
      </Text>
      {/* The grid scrolls inside this box both ways (a wide table, like the flat one's scroll container — NFR-103). */}
      <div
        ref={scrollerRef}
        className="tf-tree-scroller"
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
          focusTarget.current = { taskId: task.id, since: Date.now() };
        }}
      />
    </Box>
  );
}
