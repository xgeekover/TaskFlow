import { Group, Stack, Text, Title } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { type ReactNode, useEffect } from 'react';
import { useTranslation } from 'react-i18next';
import { useParams } from 'react-router';

import { ApiError } from '@/api/errors';
import { ContentLoader } from '@/components/ContentLoader';
import { ErrorAlert } from '@/components/ErrorAlert';
import { InaccessiblePanel } from '@/components/InaccessiblePanel';
import { PageBreadcrumbs } from '@/components/PageBreadcrumbs';
import { rememberWorkspaceId, workspaceProjectsPath } from '@/features/workspaces/current-workspace';
import { workspaceDisplayName } from '@/features/workspaces/permissions';
import { usePageTitle } from '@/lib/use-page-title';

import { type Project, projectQuery } from './api';
import { ArchivedProjectBanner } from './ArchivedProjectBanner';
import type { ProjectView } from './paths';
import { projectPath } from './paths';
import { ProjectViewNav } from './ProjectViewNav';

/**
 * The route of one project view (`/projects/:projectId/<view>`): loads the project and renders the view for it. A
 * project I cannot read is 404 and looks exactly like one that does not exist (D-010). Another project id is another
 * page — everything below is keyed by it, so no state carries over.
 */
export function ProjectViewRoute({ children }: { children: (project: Project) => ReactNode }) {
  const { projectId = '' } = useParams();
  return <ProjectViewLoader key={projectId} projectId={projectId} render={children} />;
}

function ProjectViewLoader({ projectId, render }: { projectId: string; render: (project: Project) => ReactNode }) {
  const project = useQuery(projectQuery(projectId));

  if (project.error instanceof ApiError && project.error.status === 404) {
    return <InaccessiblePanel />;
  }
  if (project.isPending) {
    return <ContentLoader />;
  }
  if (!project.data) {
    return <ErrorAlert error={project.error} onRetry={() => void project.refetch()} />;
  }
  return render(project.data);
}

interface ProjectViewLayoutProps {
  project: Project;
  view: ProjectView;
  /** The screen's title (h1 and document title). */
  title: string;
  description?: ReactNode;
  children: ReactNode;
}

/**
 * The frame every project view shares (SCR-09~13): where it is (workspace › project › view), its title, the project
 * and my role in it, the views navigation with this one current, and the "archived (read-only)" banner (D-018).
 * Opening a project's view makes its workspace the current one (FR-011, A-14).
 */
export function ProjectViewLayout({ project, view, title, description, children }: ProjectViewLayoutProps) {
  const { t } = useTranslation('project');
  const { t: tWorkspace } = useTranslation('workspace');
  usePageTitle(title);

  useEffect(() => {
    rememberWorkspaceId(project.workspaceId);
  }, [project.workspaceId]);

  return (
    <Stack gap="lg">
      <PageBreadcrumbs
        label={t('detail.breadcrumbs')}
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
          <Text size="sm">{t('viewOf', { name: project.name })}</Text>
          <Text size="sm">{t('myRole', { role: t(`role.${project.myRole}`) })}</Text>
        </Group>
        {description ? <Text size="sm">{description}</Text> : null}
      </Stack>
      <ProjectViewNav projectId={project.id} current={view} />
      {project.archived ? <ArchivedProjectBanner project={project} /> : null}
      {children}
    </Stack>
  );
}
