import { Badge, Group, Paper, Stack, Text, Title } from '@mantine/core';
import { useTranslation } from 'react-i18next';

import { BlockedIcon } from '@/components/icons';
import { useFormatters } from '@/features/account/use-formatters';
import type { StatusRef, TaskSummary } from '@/features/tasks/api';
import { useStatusName } from '@/features/tasks/status';
import { StatusCategoryIcon } from '@/features/tasks/TaskBadges';

import type { BoardColumn } from './board-cache';
import { BoardCard } from './BoardCard';
import { columnHeadingId } from './ids';
import type { DragControl } from './use-board-drag';
import type { FocusRequest } from './use-board-moves';

interface BoardColumnSectionProps {
  column: BoardColumn;
  columns: readonly BoardColumn[];
  /** The statuses each status may move to under the rules, by status ID (`null` = not enforced). */
  allowedFrom: ReadonlyMap<string, ReadonlySet<string> | null>;
  canMove: boolean;
  pendingTaskIds: ReadonlySet<string>;
  /** The card whose menu is open or that is being dragged: a column the rules forbid for it says so (FR-068). */
  movingTask: TaskSummary | null;
  /** The column under the dragged card. */
  over: boolean;
  draggedTaskId: string | null;
  drag: DragControl | undefined;
  focusRequest: FocusRequest | null;
  onFocused: () => void;
  onMove: (task: TaskSummary, to: StatusRef) => void;
  onMenuOpenChange: (task: TaskSummary, opened: boolean) => void;
}

/**
 * One status column (FR-061): the status name in the UI language with its type icon, the actual number of tasks — even
 * when the board is cut at 2,000 (FR-067) — and its cards, or "no cards". While a card is being moved, a column the
 * transition rules forbid for it says so in text with an icon (FR-068); the column under a dragged card is outlined.
 */
export function BoardColumnSection({
  column,
  columns,
  allowedFrom,
  canMove,
  pendingTaskIds,
  movingTask,
  over,
  draggedTaskId,
  drag,
  focusRequest,
  onFocused,
  onMove,
  onMenuOpenChange,
}: BoardColumnSectionProps) {
  const { t } = useTranslation('task');
  const statusName = useStatusName();
  const { number } = useFormatters();
  const statusId = column.status.id;
  const headingId = columnHeadingId(statusId);
  const name = statusName(column.status);
  const allowedForMoving = movingTask ? (allowedFrom.get(movingTask.statusId) ?? null) : null;
  const blocked =
    movingTask !== null && allowedForMoving !== null && movingTask.statusId !== statusId && !allowedForMoving.has(statusId);
  const shown = column.tasks.length;

  return (
    <Paper
      component="section"
      aria-labelledby={headingId}
      withBorder
      p="sm"
      radius="md"
      // The drag finds the drop target by this attribute (`COLUMN_ATTRIBUTE`).
      data-column-id={statusId}
      style={{
        flex: '0 0 280px',
        minWidth: 0,
        // The drop target while dragging; its name and the "not allowed" text say the rest, not the outline alone.
        outline: over ? '3px solid var(--mantine-primary-color-filled)' : undefined,
        outlineOffset: over ? -3 : undefined,
      }}
    >
      <Stack gap="sm">
        <Stack gap={4}>
          <Group justify="space-between" gap="xs" wrap="nowrap" align="flex-start">
            <Group gap={6} wrap="nowrap">
              <StatusCategoryIcon category={column.status.category} />
              {/* Focusable from script: the focus lands here when a moved card is not on the board any more. */}
              <Title order={2} size="h5" id={headingId} tabIndex={-1}>
                {name}
              </Title>
            </Group>
            <Text size="sm" fw={700}>
              {t('board.count', { count: column.taskCount, number: number(column.taskCount) })}
            </Text>
          </Group>
          {shown < column.taskCount ? (
            <Text size="xs">{t('board.countShown', { shown: number(shown), total: number(column.taskCount) })}</Text>
          ) : null}
          {blocked ? (
            <Badge
              variant="default"
              tt="none"
              leftSection={<BlockedIcon size={12} />}
              style={{ alignSelf: 'flex-start' }}
            >
              {t('board.notAllowed')}
            </Badge>
          ) : null}
        </Stack>
        {shown === 0 ? (
          <Text size="sm">{t('board.emptyColumn')}</Text>
        ) : (
          <Stack
            component="ul"
            gap="xs"
            m={0}
            p={0}
            style={{ listStyle: 'none' }}
            aria-label={t('board.cards', { status: name })}
          >
            {column.tasks.map((task) => (
              <BoardCard
                key={task.id}
                task={task}
                columns={columns}
                allowed={allowedFrom.get(task.statusId) ?? null}
                canMove={canMove}
                pending={pendingTaskIds.has(task.id)}
                dragged={draggedTaskId === task.id}
                drag={drag}
                onMove={onMove}
                onMenuOpenChange={onMenuOpenChange}
                // Only the card in the column it is meant to be in: a moved card's old element may still be on screen.
                focusRequest={
                  focusRequest?.taskId === task.id && focusRequest.statusId === statusId ? focusRequest : null
                }
                onFocused={onFocused}
              />
            ))}
          </Stack>
        )}
      </Stack>
    </Paper>
  );
}
