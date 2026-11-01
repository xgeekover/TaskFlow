import { useMutation, useMutationState, useQueryClient } from '@tanstack/react-query';
import { useCallback, useMemo, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';

import { ApiError, isApiError } from '@/api/errors';
import { type Project, refreshProject } from '@/features/projects/api';
import {
  type BoardParams,
  refreshTaskViews,
  type StatusRef,
  taskKeys,
  type TaskSummary,
} from '@/features/tasks/api';
import { useStatusName } from '@/features/tasks/status';
import { directionalParticle } from '@/lib/korean';

import { changeTaskStatus } from './api';
import {
  type Board,
  boardComparator,
  type CardPlace,
  findCard,
  moveCard,
  placeCard,
  restoreCard,
  summaryOf,
} from './board-cache';

/** Moves of one project's cards in flight; the last to finish refreshes the views. */
function moveKey(projectId: string) {
  return [...taskKeys.all, 'statusMove', projectId] as const;
}

/** How a move was asked for: the card's "change status" menu (keyboard, screen readers, touch) or a drag. */
export type MoveInput = 'menu' | 'drag';

interface MoveVariables {
  task: TaskSummary;
  to: StatusRef;
  input: MoveInput;
}

/** A move the server refused; `id` grows with each, so the same refusal twice is announced twice. */
export interface MoveFailure {
  id: number;
  error: unknown;
  taskTitle: string;
}

/**
 * Where the focus goes once the moved card is on screen: the card in the column it is now shown in — a moved card is a
 * new element in another column, so the focus would otherwise fall back to the page (AC-067). After a drag the board
 * must not scroll for it (the pointer put the card where the user is looking).
 */
export interface FocusRequest {
  taskId: string;
  statusId: string;
  preventScroll: boolean;
}

export interface BoardMoves {
  /**
   * Moves a card to another status — the one entry point of every input method: the card moves at once, goes back where
   * it was with an explanation when the server refuses (422 `TRANSITION_NOT_ALLOWED`, 409, 403 — FR-348), and the
   * result is announced (AC-067).
   */
  move: (task: TaskSummary, to: StatusRef, input: MoveInput) => void;
  /** Cards with a move on its way; they take no other move until it is done. */
  pendingTaskIds: ReadonlySet<string>;
  /** The latest result for the polite live region ("'진행 중'으로 이동했습니다"). */
  announcement: string;
  failure: MoveFailure | null;
  dismissFailure: () => void;
  focusRequest: FocusRequest | null;
  /** The request was served (by the card, or by its column heading when the card is not on the board). */
  focused: () => void;
}

const MOVED_KEYS = {
  ro: 'board.moved.ro',
  euro: 'board.moved.euro',
  either: 'board.moved.either',
} as const;

/**
 * The status changes of one board (SCR-10). Moves of different cards may overlap: each undoes only its own card, and
 * the board is reloaded once the last one has finished — after a refusal that is how the latest board (409: someone
 * changed the task) and the rules (422) come back on screen; after success the list, timeline and counts follow
 * (D-064).
 */
export function useBoardMoves(project: Project, params: BoardParams): BoardMoves {
  const { t } = useTranslation('task');
  const statusName = useStatusName();
  const queryClient = useQueryClient();
  const boardKey = taskKeys.board(project.id, params);
  const compare = useMemo(() => boardComparator(params.sort), [params.sort]);
  const [announcement, setAnnouncement] = useState('');
  const [failure, setFailure] = useState<MoveFailure | null>(null);
  const [focusRequest, setFocusRequest] = useState<FocusRequest | null>(null);
  const failures = useRef(0);
  const mutationKey = moveKey(project.id);

  const announce = useCallback((text: string) => {
    // A repeated message must change for screen readers to read it again.
    setAnnouncement((previous) => (previous === text ? `${text}\u200b` : text));
  }, []);

  const mutation = useMutation({
    mutationKey,
    mutationFn: ({ task, to }: MoveVariables) => changeTaskStatus(task.id, { statusId: to.id, version: task.version }),
    onMutate: async ({ task, to, input }): Promise<{ original: CardPlace | null }> => {
      // A reload in flight must not put the card back before the server has answered.
      await queryClient.cancelQueries({ queryKey: boardKey });
      const board = queryClient.getQueryData<Board>(boardKey);
      const original = board ? findCard(board, task.id) : null;
      if (board) {
        queryClient.setQueryData<Board>(boardKey, moveCard(board, task.id, to, compare));
      }
      setFocusRequest({ taskId: task.id, statusId: to.id, preventScroll: input === 'drag' });
      return { original };
    },
    onSuccess: (saved, { to }) => {
      queryClient.setQueryData(taskKeys.detail(saved.id), saved);
      queryClient.setQueryData<Board>(boardKey, (board) => board && placeCard(board, summaryOf(saved), compare));
      const name = statusName(to);
      announce(t(MOVED_KEYS[directionalParticle(name)], { status: name }));
    },
    onError: (error, { task, input }, context) => {
      const original = context?.original;
      if (original) {
        queryClient.setQueryData<Board>(boardKey, (board) => board && restoreCard(board, original));
      }
      setFocusRequest({ taskId: task.id, statusId: task.statusId, preventScroll: input === 'drag' });
      failures.current += 1;
      setFailure({ id: failures.current, error, taskTitle: task.title });
      if (
        isApiError(error, 'ACCESS_DENIED') ||
        isApiError(error, 'PROJECT_ARCHIVED') ||
        (error instanceof ApiError && error.status === 404)
      ) {
        // My role or the project changed since the board loaded: show what is true now (read-only, or gone).
        void refreshProject(queryClient, project.id);
      }
    },
    onSettled: async (saved, _error, { task }) => {
      // A move that finished at the same moment first leaves the "in flight" count (it completes in this task), so
      // exactly one of them — the last — reloads; a reload while another card is still on its way would put that
      // card back in its old column until its answer arrives.
      await new Promise((resolve) => setTimeout(resolve, 0));
      if (queryClient.isMutating({ mutationKey }) <= 1) {
        await refreshTaskViews(queryClient, saved ?? task, { keepDetail: saved !== undefined });
      }
      // A request no card took by now (the card ended up elsewhere) must not take the focus later.
      setFocusRequest((request) => (request?.taskId === task.id ? null : request));
    },
  });

  const pending = useMutationState({
    filters: { mutationKey, status: 'pending' },
    select: (entry) => (entry.state.variables as MoveVariables | undefined)?.task.id,
  });
  const pendingTaskIds = useMemo(
    () => new Set(pending.filter((id): id is string => typeof id === 'string')),
    [pending],
  );

  const { mutate } = mutation;
  const move = useCallback(
    (task: TaskSummary, to: StatusRef, input: MoveInput) => {
      if (task.statusId === to.id || pendingTaskIds.has(task.id)) {
        return;
      }
      setFailure(null);
      mutate({ task, to, input });
    },
    [mutate, pendingTaskIds],
  );

  return {
    move,
    pendingTaskIds,
    announcement,
    failure,
    dismissFailure: useCallback(() => setFailure(null), []),
    focusRequest,
    focused: useCallback(() => setFocusRequest(null), []),
  };
}
