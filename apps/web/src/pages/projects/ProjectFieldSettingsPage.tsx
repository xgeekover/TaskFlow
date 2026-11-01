import { Group, Stack, Text, Title } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { useEffect } from 'react';
import { useTranslation } from 'react-i18next';
import { useParams } from 'react-router';

import { ApiError } from '@/api/errors';
import { ContentLoader } from '@/components/ContentLoader';
import { ErrorAlert } from '@/components/ErrorAlert';
import { InaccessiblePanel } from '@/components/InaccessiblePanel';
import { PageBreadcrumbs } from '@/components/PageBreadcrumbs';
import { FieldSettings } from '@/features/custom-fields/FieldSettings';
import { type Project, projectQuery } from '@/features/projects/api';
import { ArchivedProjectBanner } from '@/features/projects/ArchivedProjectBanner';
import { projectPath } from '@/features/projects/paths';
import { ProjectViewNav } from '@/features/projects/ProjectViewNav';
import { rememberWorkspaceId, workspaceProjectsPath } from '@/features/workspaces/current-workspace';
import { workspaceDisplayName } from '@/features/workspaces/permissions';
import { usePageTitle } from '@/lib/use-page-title';

/**
 * SCR-13 custom field settings of a project. A project I cannot read is 404, shown like one that does not exist
 * (D-010). Another project id is another page.
 */
export function ProjectFieldSettingsPage() {
  const { projectId = '' } = useParams();
  return <FieldSettingsPage key={projectId} projectId={projectId} />;
}

function FieldSettingsPage({ projectId }: { projectId: string }) {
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
  return <FieldSettingsOf project={project.data} />;
}

function FieldSettingsOf({ project }: { project: Project }) {
  const { t } = useTranslation('pages');
  const { t: tProject } = useTranslation('project');
  const { t: tWorkspace } = useTranslation('workspace');
  const title = t('projectFieldSettings.title');
  usePageTitle(title);

  // Opening a project's screen makes its workspace the current one (FR-011, A-14).
  useEffect(() => {
    rememberWorkspaceId(project.workspaceId);
  }, [project.workspaceId]);

  return (
    <Stack gap="lg" maw={1100}>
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
      <ProjectViewNav projectId={project.id} current="fields" />
      {project.archived ? <ArchivedProjectBanner project={project} /> : null}
      <FieldSettings project={project} />
    </Stack>
  );
}
