import { Alert, Anchor, Box, Group, Paper, Stack, Text, VisuallyHidden } from '@mantine/core';
import { useCallback, useEffect, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';

import { ErrorAlert } from '@/components/ErrorAlert';
import { BlockedIcon, InfoIcon } from '@/components/icons';
import { useFormatters } from '@/features/account/use-formatters';
import type { Project } from '@/features/projects/api';
import { projectViewPath } from '@/features/projects/paths';
import { canWriteTasks } from '@/features/projects/permissions';
import type { BoardParams, StatusRef, TaskSummary } from '@/features/tasks/api';
import { viewFilterSearch } from '@/features/tasks/view-search';
import { allowedTargets } from '@/features/workflow/transitions';
import { LIMITS } from '@/lib/limits';

import { type Board, findCard } from './board-cache';
import { BoardColumnSection } from './BoardColumnSection';
import { BOARD_COLUMNS_ID, columnHeadingId } from './ids';
import { useBoardDrag } from './use-board-drag';
import { useBoardMoves } from './use-board-moves';

interface TaskBoardProps {
  project: Project;
  board: Board;
  params: BoardParams;
  /** The previous board is still on screen while one for new filters loads: no moves until it is there. */
  stale: boolean;
}

/**
 * SCR-10 board body: the status columns side by side (scrolling sideways when they do not fit — the scroll area itself
 * takes the focus, so it scrolls with the keyboard), moves by the cards' "change status" menu and by dragging (D-067),
 * both through one status change — optimistic, undone with the reason when refused (FR-348), the result announced
 * politely — the notice when the response was cut at 2,000 tasks (FR-067) and the transition rules note (FR-068).
 * VIEWER and archived projects see the board without moves (SCR-10).
 */
export function TaskBoard({ project, board, params, stale }: TaskBoardProps) {
  const { t } = useTranslation('task');
  const { number } = useFormatters();
  const moves = useBoardMoves(project, params);
  const [menuTask, setMenuTask] = useState<TaskSummary | null>(null);
  const writable = canWriteTasks(project);
  const canMove = writable && !stale;
  const { move, pendingTaskIds, focusRequest, focused } = moves;

  const moveWithMenu = useCallback((task: TaskSummary, to: StatusRef) => move(task, to, 'menu'), [move]);
  const moveByDrag = useCallback((task: TaskSummary, to: StatusRef) => move(task, to, 'drag'), [move]);
  const isPending = useCallback((taskId: string) => pendingTaskIds.has(taskId), [pendingTaskIds]);
  const { drag, control, scrollArea, ghost } = useBoardDrag({ board, isPending, onDrop: moveByDrag });

  const onMenuOpenChange = useCallback((task: TaskSummary, opened: boolean) => {
    setMenuTask((current) => (opened ? task : current?.id === task.id ? null : current));
  }, []);

  const allowedFrom = useMemo(
    () => new Map(board.columns.map((column) => [column.status.id, allowedTargets(board, column.status.id)])),
    [board],
  );
  const movingTask = drag?.task ?? menuTask;

  // A moved card that is not on the board (filtered out, or past the 2,000 cut) cannot take the focus: its column
  // heading does, so the focus is never lost to the page (K-3).
  useEffect(() => {
    if (focusRequest && !findCard(board, focusRequest.taskId)) {
      document
        .getElementById(columnHeadingId(focusRequest.statusId))
        ?.focus({ preventScroll: focusRequest.preventScroll });
      focused();
    }
  }, [board, focusRequest, focused]);

  return (
    <Stack gap="md">
      {/* Polite: a successful move is announced without interrupting (AC-067); a refusal is an alert of its own. */}
      <VisuallyHidden role="status" aria-live="polite" aria-atomic="true">
        {moves.announcement}
      </VisuallyHidden>
      {moves.failure ? (
        <ErrorAlert
          // A new refusal is a new alert, so it is announced even when the text is the same.
          key={moves.failure.id}
          error={moves.failure.error}
          title={t('board.moveFailed', { title: moves.failure.taskTitle })}
          overrides={{ VERSION_CONFLICT: 'task:board.conflict' }}
          onClose={moves.dismissFailure}
          closeLabel={t('board.dismiss')}
        >
          <Text size="sm">{t('board.reverted')}</Text>
        </ErrorAlert>
      ) : null}
      {board.truncated ? (
        <Alert color="yellow" variant="light" icon={<InfoIcon />}>
          <Stack gap={4} align="flex-start">
            <Text size="sm" fw={700}>
              {t('board.truncatedTitle')}
            </Text>
            <Text size="sm">{t('board.truncatedDescription', { max: number(LIMITS.viewTasksMax) })}</Text>
            <Anchor component={Link} to={projectViewPath(project.id, 'list', viewFilterSearch(params))} size="sm">
              {t('board.openList')}
            </Anchor>
          </Stack>
        </Alert>
      ) : null}
      {project.myRole === 'VIEWER' ? <Text size="sm">{t('board.readOnlyViewer')}</Text> : null}
      {board.enforceTransitions && writable ? (
        <Group gap={6} wrap="nowrap" align="flex-start">
          <BlockedIcon size={16} />
          <Text size="sm">{t('board.transitionsOn')}</Text>
        </Group>
      ) : null}
      <Box
        ref={scrollArea}
        id={BOARD_COLUMNS_ID}
        component="section"
        aria-label={t('board.columns')}
        aria-busy={stale}
        tabIndex={0}
        style={{ overflowX: 'auto' }}
        pb="xs"
      >
        <Group align="flex-start" wrap="nowrap" gap="sm">
          {board.columns.map((column) => (
            <BoardColumnSection
              key={column.status.id}
              column={column}
              columns={board.columns}
              allowedFrom={allowedFrom}
              canMove={canMove}
              pendingTaskIds={pendingTaskIds}
              movingTask={movingTask}
              over={drag?.overStatusId === column.status.id}
              draggedTaskId={drag?.task.id ?? null}
              drag={canMove ? control : undefined}
              focusRequest={focusRequest}
              onFocused={focused}
              onMove={moveWithMenu}
              onMenuOpenChange={onMenuOpenChange}
            />
          ))}
        </Group>
      </Box>
      {drag ? (
        // The card under the pointer; the pointer goes through it to the column below (the drop target).
        <Paper
          ref={ghost}
          withBorder
          shadow="md"
          p="xs"
          radius="md"
          aria-hidden="true"
          style={{
            position: 'fixed',
            left: 0,
            top: 0,
            width: 240,
            pointerEvents: 'none',
            zIndex: 1000,
            transform: `translate(${drag.startX + 12}px, ${drag.startY + 12}px)`,
          }}
        >
          <Text size="sm" fw={600} lineClamp={2}>
            {drag.task.title}
          </Text>
        </Paper>
      ) : null}
    </Stack>
  );
}
