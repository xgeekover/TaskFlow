import { Group, Skeleton, Stack, VisuallyHidden } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useTranslation } from 'react-i18next';
import { useSearchParams } from 'react-router';

import { ApiError, isApiError } from '@/api/errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { InaccessiblePanel } from '@/components/InaccessiblePanel';
import { Section } from '@/components/Section';
import { boardQuery } from '@/features/board/api';
import { BOARD_COLUMNS_ID } from '@/features/board/ids';
import { TaskBoard } from '@/features/board/TaskBoard';
import { type Project, projectMembersQuery } from '@/features/projects/api';
import { ProjectViewLayout, ProjectViewRoute } from '@/features/projects/ProjectViewLayout';
import { InvalidAddressNotice } from '@/features/tasks/InvalidAddressNotice';
import { TaskFilterBar } from '@/features/tasks/TaskFilterBar';
import {
  type CheckedParam,
  invalidFromFieldErrors,
  readBoardSearch,
  withoutInvalid,
} from '@/features/tasks/view-search';

/**
 * After a control that removed itself (reset, restore), the focus goes to the board it changed (NFR-083) — or, while
 * there is no board yet (the address was refused), to the filters above it.
 */
function focusBoard() {
  (document.getElementById(BOARD_COLUMNS_ID) ?? document.getElementById('board-filters-heading'))?.focus();
}

/**
 * SCR-10 kanban board: the project's active statuses as columns of cards (FR-061·062), moved with the "change status"
 * menu of a card (FR-064, K-3) — optimistically, back with the reason when refused (FR-348). Filters — assignee (with
 * "unassigned"), priority, title search, top-level task and leaf tasks only (D-132) — mean what they mean in the list
 * and live in the URL (FR-066).
 */
export function ProjectBoardPage() {
  return <ProjectViewRoute>{(project) => <BoardView project={project} />}</ProjectViewRoute>;
}

function BoardView({ project }: { project: Project }) {
  const { t } = useTranslation('task');
  const { t: tPages } = useTranslation('pages');
  const { t: tCommon } = useTranslation();
  const [searchParams, setSearchParams] = useSearchParams();
  const state = useMemo(() => readBoardSearch(searchParams), [searchParams]);
  const members = useQuery(projectMembersQuery(project.id));
  const board = useQuery({ ...boardQuery(project.id, state.params), enabled: state.invalid.length === 0 });

  const serverInvalid: CheckedParam[] = isApiError(board.error, 'VALIDATION_FAILED')
    ? invalidFromFieldErrors(board.error.fieldErrors.map((error) => error.field))
    : [];
  const invalid = state.invalid.length > 0 ? state.invalid : serverInvalid;
  const update = (next: URLSearchParams) => setSearchParams(next, { replace: true });

  // Access lost after the project loaded (removed meanwhile): the same "not found or no access" screen.
  if (board.error instanceof ApiError && board.error.status === 404) {
    return <InaccessiblePanel />;
  }

  return (
    <ProjectViewLayout
      project={project}
      view="board"
      title={tPages('projectBoard.title')}
      description={t('board.description')}
    >
      <Section id="board-filters" title={t('filters.title')}>
        {members.isError ? <ErrorAlert error={members.error} onRetry={() => void members.refetch()} /> : null}
        <TaskFilterBar
          projectId={project.id}
          search={searchParams}
          onChange={update}
          onReset={focusBoard}
          filters={state.params}
          members={members.data}
        />
      </Section>
      {invalid.length > 0 ? (
        <InvalidAddressNotice
          invalid={invalid}
          onRestore={() => {
            update(withoutInvalid(searchParams, invalid));
            focusBoard();
          }}
        />
      ) : board.isPending ? (
        <Stack gap="xs" role="status">
          <VisuallyHidden>{tCommon('loading')}</VisuallyHidden>
          <Group align="flex-start" wrap="nowrap" gap="sm" aria-hidden="true">
            {[0, 1, 2, 3].map((index) => (
              <Skeleton key={index} height={240} width={280} radius="md" />
            ))}
          </Group>
        </Stack>
      ) : board.isError ? (
        <ErrorAlert error={board.error} onRetry={() => void board.refetch()} />
      ) : (
        <TaskBoard project={project} board={board.data} params={state.params} stale={board.isPlaceholderData} />
      )}
    </ProjectViewLayout>
  );
}
