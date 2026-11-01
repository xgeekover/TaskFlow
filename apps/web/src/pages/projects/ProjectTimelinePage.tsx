import { Alert, Group, Skeleton, Stack, Text, Title, VisuallyHidden } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { useEffect } from 'react';
import { useTranslation } from 'react-i18next';
import { useParams } from 'react-router';

import { ApiError } from '@/api/errors';
import { ContentLoader } from '@/components/ContentLoader';
import { ErrorAlert } from '@/components/ErrorAlert';
import { InfoIcon } from '@/components/icons';
import { InaccessiblePanel } from '@/components/InaccessiblePanel';
import { PageBreadcrumbs } from '@/components/PageBreadcrumbs';
import { type Project, projectQuery } from '@/features/projects/api';
import { ArchivedProjectBanner } from '@/features/projects/ArchivedProjectBanner';
import { projectPath } from '@/features/projects/paths';
import { canWriteTasks } from '@/features/projects/permissions';
import { ProjectViewNav } from '@/features/projects/ProjectViewNav';
import { NO_VIEW_FILTERS } from '@/features/tasks/api';
import { timelineQuery } from '@/features/timeline/api';
import { GanttChart } from '@/features/timeline/GanttChart';
import { rememberWorkspaceId, workspaceProjectsPath } from '@/features/workspaces/current-workspace';
import { workspaceDisplayName } from '@/features/workspaces/permissions';
import { usePageTitle } from '@/lib/use-page-title';

function isNotFound(error: unknown): boolean {
  return error instanceof ApiError && error.status === 404;
}

/**
 * SCR-11 timeline (gantt) of a project. A project I cannot read is 404, shown like one that does not exist (D-010).
 * Another project id is another page, so no scroll position, focus or dialog carries over.
 */
export function ProjectTimelinePage() {
  const { projectId = '' } = useParams();
  return <TimelinePage key={projectId} projectId={projectId} />;
}

function TimelinePage({ projectId }: { projectId: string }) {
  const project = useQuery(projectQuery(projectId));

  if (isNotFound(project.error)) {
    return <InaccessiblePanel />;
  }
  if (project.isPending) {
    return <ContentLoader />;
  }
  if (!project.data) {
    return <ErrorAlert error={project.error} onRetry={() => void project.refetch()} />;
  }
  return <TimelineOf project={project.data} />;
}

function TimelineOf({ project }: { project: Project }) {
  const { t } = useTranslation('pages');
  const { t: tProject } = useTranslation('project');
  const { t: tTimeline } = useTranslation('timeline');
  const { t: tWorkspace } = useTranslation('workspace');
  const { t: tCommon } = useTranslation();
  const title = t('projectTimeline.title');
  usePageTitle(title);
  const params = NO_VIEW_FILTERS;
  const timeline = useQuery(timelineQuery(project.id, params));
  const editable = canWriteTasks(project);

  // Opening a project's screen makes its workspace the current one (FR-011, A-14).
  useEffect(() => {
    rememberWorkspaceId(project.workspaceId);
  }, [project.workspaceId]);

  if (isNotFound(timeline.error)) {
    // Access to the project was lost since it loaded.
    return <InaccessiblePanel />;
  }

  return (
    <Stack gap="lg">
      <PageBreadcrumbs
        label={tProject('detail.breadcrumbs')}
        items={[
          {
            label: workspaceDisplayName(project.workspace, tWorkspace),
            to: workspaceProjectsPath(project.workspaceId),
          },
          { label: project.name, to: projectPath(project.id) },
          { label: title },
        ]}
      />
      <Stack gap="xs">
        <Title order={1}>{title}</Title>
        <Group gap="sm" wrap="wrap">
          <Text size="sm">{tProject('fieldSettings.projectLabel', { name: project.name })}</Text>
          <Text size="sm">{tProject('myRole', { role: tProject(`role.${project.myRole}`) })}</Text>
        </Group>
      </Stack>
      <ProjectViewNav projectId={project.id} current="timeline" />
      {project.archived ? <ArchivedProjectBanner project={project} /> : null}
      {!project.archived && project.myRole === 'VIEWER' ? (
        <Alert color="gray" variant="light" icon={<InfoIcon />}>
          <Text size="sm">{tTimeline('readOnlyViewer')}</Text>
        </Alert>
      ) : null}
      {timeline.isPending ? (
        <Stack gap="xs" role="status">
          <VisuallyHidden>{tCommon('loading')}</VisuallyHidden>
          {[0, 1, 2, 3, 4].map((index) => (
            <Skeleton key={index} height={32} aria-hidden="true" />
          ))}
        </Stack>
      ) : !timeline.data ? (
        <Stack gap="xs">
          <Text size="sm">{tTimeline('loadFailed')}</Text>
          <ErrorAlert error={timeline.error} onRetry={() => void timeline.refetch()} />
        </Stack>
      ) : (
        <>
          {/* A failed reload keeps the last chart on screen, with the error and a retry above it. */}
          {timeline.isError ? <ErrorAlert error={timeline.error} onRetry={() => void timeline.refetch()} /> : null}
          <GanttChart
            projectId={project.id}
            params={params}
            timeline={timeline.data}
            editable={editable}
            fetching={timeline.isFetching}
          />
        </>
      )}
    </Stack>
  );
}
