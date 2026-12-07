import { Alert, Skeleton, Stack, Text, VisuallyHidden } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useTranslation } from 'react-i18next';
import { useSearchParams } from 'react-router';

import { ApiError, isApiError } from '@/api/errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { InfoIcon } from '@/components/icons';
import { InaccessiblePanel } from '@/components/InaccessiblePanel';
import { Section } from '@/components/Section';
import { type Project, projectMembersQuery } from '@/features/projects/api';
import { canWriteTasks } from '@/features/projects/permissions';
import { ProjectViewLayout, ProjectViewRoute } from '@/features/projects/ProjectViewLayout';
import type { TimelineParams } from '@/features/tasks/api';
import { InvalidAddressNotice } from '@/features/tasks/InvalidAddressNotice';
import { TaskFilterBar } from '@/features/tasks/TaskFilterBar';
import {
  type CheckedParam,
  invalidFromFieldErrors,
  readBoardSearch,
  withoutInvalid,
} from '@/features/tasks/view-search';
import { timelineQuery } from '@/features/timeline/api';
import { GanttChart } from '@/features/timeline/GanttChart';

/** After a control that removed itself (reset, restore), the focus goes to the filters' heading (NFR-083). */
function focusFilters() {
  document.getElementById('timeline-filters-heading')?.focus();
}

/**
 * SCR-11 timeline (gantt) of a project: the tasks' schedules on a time axis with their dependencies, the milestones and
 * the tasks without dates (FR-101~107, FR-126). The filters are the board's — assignee (with "unassigned"), priority,
 * title search, top-level task and leaf tasks only (D-132) — with the same meaning and in the URL (D-064: the views
 * show the same tasks for the same filter).
 */
export function ProjectTimelinePage() {
  return <ProjectViewRoute>{(project) => <TimelineView project={project} />}</ProjectViewRoute>;
}

function TimelineView({ project }: { project: Project }) {
  const { t } = useTranslation('timeline');
  const { t: tTask } = useTranslation('task');
  const { t: tPages } = useTranslation('pages');
  const { t: tCommon } = useTranslation();
  const [searchParams, setSearchParams] = useSearchParams();
  const state = useMemo(() => readBoardSearch(searchParams), [searchParams]);
  const params: TimelineParams = useMemo(
    () => ({
      assigneeIds: state.params.assigneeIds,
      unassigned: state.params.unassigned,
      priorities: state.params.priorities,
      milestoneId: state.params.milestoneId,
      q: state.params.q,
      rootTaskId: state.params.rootTaskId,
      leafOnly: state.params.leafOnly,
    }),
    [state.params],
  );
  const members = useQuery(projectMembersQuery(project.id));
  const timeline = useQuery({ ...timelineQuery(project.id, params), enabled: state.invalid.length === 0 });
  const editable = canWriteTasks(project);

  const serverInvalid: CheckedParam[] = isApiError(timeline.error, 'VALIDATION_FAILED')
    ? invalidFromFieldErrors(timeline.error.fieldErrors.map((error) => error.field))
    : [];
  const invalid = state.invalid.length > 0 ? state.invalid : serverInvalid;
  const update = (next: URLSearchParams) => setSearchParams(next, { replace: true });

  // Access lost after the project loaded (removed meanwhile): the same "not found or no access" screen.
  if (timeline.error instanceof ApiError && timeline.error.status === 404) {
    return <InaccessiblePanel />;
  }

  return (
    <ProjectViewLayout project={project} view="timeline" title={tPages('projectTimeline.title')}>
      {!project.archived && project.myRole === 'VIEWER' ? (
        <Alert color="gray" variant="light" icon={<InfoIcon />}>
          <Text size="sm">{t('readOnlyViewer')}</Text>
        </Alert>
      ) : null}
      <Section id="timeline-filters" title={tTask('filters.title')}>
        {members.isError ? <ErrorAlert error={members.error} onRetry={() => void members.refetch()} /> : null}
        <TaskFilterBar
          projectId={project.id}
          search={searchParams}
          onChange={update}
          onReset={focusFilters}
          filters={params}
          members={members.data}
        />
      </Section>
      {invalid.length > 0 ? (
        <InvalidAddressNotice
          invalid={invalid}
          onRestore={() => {
            update(withoutInvalid(searchParams, invalid));
            focusFilters();
          }}
        />
      ) : timeline.isPending ? (
        <Stack gap="xs" role="status">
          <VisuallyHidden>{tCommon('loading')}</VisuallyHidden>
          {[0, 1, 2, 3, 4].map((index) => (
            <Skeleton key={index} height={32} aria-hidden="true" />
          ))}
        </Stack>
      ) : !timeline.data ? (
        <ErrorAlert error={timeline.error} title={t('loadFailed')} onRetry={() => void timeline.refetch()} />
      ) : (
        <>
          {/* A failed reload keeps the last chart on screen, with the error and a retry above it. */}
          {timeline.isError ? (
            <ErrorAlert error={timeline.error} title={t('loadFailed')} onRetry={() => void timeline.refetch()} />
          ) : null}
          <GanttChart
            projectId={project.id}
            params={params}
            timeline={timeline.data}
            // While another filter's chart is still shown (it is being replaced), nothing can be changed on it.
            editable={editable && !timeline.isPlaceholderData}
            fetching={timeline.isFetching}
          />
        </>
      )}
    </ProjectViewLayout>
  );
}
