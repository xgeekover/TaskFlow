import { Anchor, Group, Paper, Stack, Text, VisuallyHidden } from '@mantine/core';
import { memo, useEffect, useRef } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';

import { CalendarIcon, SubtaskIcon, UserIcon } from '@/components/icons';
import type { StatusRef, TaskSummary } from '@/features/tasks/api';
import { taskPath } from '@/features/tasks/paths';
import { DueDate, PriorityBadge, SummaryBadge } from '@/features/tasks/TaskBadges';

import type { BoardColumn } from './board-cache';
import { StatusMenu } from './StatusMenu';
import type { DragControl } from './use-board-drag';

interface BoardCardProps {
  task: TaskSummary;
  columns: readonly BoardColumn[];
  allowed: ReadonlySet<string> | null;
  /** MEMBER or above in a project that is not archived; otherwise neither the menu nor a drag moves the card. */
  canMove: boolean;
  pending: boolean;
  /** This card is the one being dragged (shown faded where it was). */
  dragged: boolean;
  /** Pointer handlers of the board's drag; absent when cards cannot be moved (VIEWER — SCR-10). */
  drag: DragControl | undefined;
  onMove: (task: TaskSummary, to: StatusRef) => void;
  onMenuOpenChange: (task: TaskSummary, opened: boolean) => void;
  /** Take the focus once on screen (after a move, or a move undone) — without scrolling after a drag (AC-067). */
  focusRequest: { preventScroll: boolean } | null;
  onFocused: () => void;
}

/**
 * One card (FR-062): its WBS code (D-132, WBS-12), the title (opens the task), a subtask's parent, for a summary task
 * the "요약" badge with its progress, priority as icon and text, the assignee or "unassigned", the due date with
 * "overdue"/"due soon" labels (FR-262) — each with a spoken name for its value, none told by colour — and the "change
 * status" menu. With the mouse the card can also be dragged by any part that is not
 * its link or button (D-067). Memoised: a drag or a menu re-renders the board, not every card.
 */
export const BoardCard = memo(function BoardCard({
  task,
  columns,
  allowed,
  canMove,
  pending,
  dragged,
  drag,
  onMove,
  onMenuOpenChange,
  focusRequest,
  onFocused,
}: BoardCardProps) {
  const { t } = useTranslation('task');
  const menuButton = useRef<HTMLButtonElement>(null);

  useEffect(() => {
    if (focusRequest) {
      menuButton.current?.focus({ preventScroll: focusRequest.preventScroll });
      onFocused();
    }
  }, [focusRequest, onFocused]);

  return (
    <Paper
      component="li"
      withBorder
      p="sm"
      radius="md"
      data-task-id={task.id}
      onPointerDown={drag ? (event) => drag.press(event, task) : undefined}
      onPointerMove={drag?.follow}
      onPointerUp={drag?.release}
      onPointerCancel={drag?.cancel}
      onLostPointerCapture={drag?.lose}
      style={{
        cursor: drag ? 'grab' : undefined,
        // Carrying a card must not select the text it passes over.
        userSelect: drag ? 'none' : undefined,
        opacity: dragged ? 0.5 : undefined,
      }}
    >
      <Stack gap={6}>
        {task.wbsCode ? (
          <Text size="xs">
            <VisuallyHidden>{`${t('board.wbsCode')}: `}</VisuallyHidden>
            {task.wbsCode}
          </Text>
        ) : null}
        <Anchor component={Link} to={taskPath(task.id)} fw={600} size="sm" draggable={false}>
          {task.title}
        </Anchor>
        {task.parentTask ? (
          <Group gap={4} wrap="nowrap">
            <SubtaskIcon size={12} />
            <Text size="xs">{t('parentLabel', { title: task.parentTask.title })}</Text>
          </Group>
        ) : null}
        {task.subtaskCount > 0 ? <SummaryBadge progress={task.progress} /> : null}
        <Group gap={6} wrap="nowrap">
          <VisuallyHidden>{t('board.priority')}</VisuallyHidden>
          <PriorityBadge priority={task.priority} />
        </Group>
        <Group gap={6} wrap="nowrap">
          <UserIcon size={14} />
          <Text size="sm">
            <VisuallyHidden>{`${t('board.assignee')}: `}</VisuallyHidden>
            {task.assignee?.displayName ?? t('unassigned')}
          </Text>
        </Group>
        <Group gap={6} wrap="nowrap" align="flex-start">
          <CalendarIcon size={14} />
          <VisuallyHidden>{t('board.due')}</VisuallyHidden>
          <DueDate task={task} />
        </Group>
        <Group justify="flex-end">
          <StatusMenu
            task={task}
            columns={columns}
            allowed={allowed}
            disabled={!canMove}
            pending={pending}
            onMove={(to) => onMove(task, to)}
            onOpenChange={(opened) => onMenuOpenChange(task, opened)}
            buttonRef={menuButton}
          />
        </Group>
      </Stack>
    </Paper>
  );
});
