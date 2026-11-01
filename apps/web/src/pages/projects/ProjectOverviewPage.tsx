import { Group, Stack, Tabs, Text, Title } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { useEffect } from 'react';
import { useTranslation } from 'react-i18next';
import { useParams, useSearchParams } from 'react-router';

import { ApiError } from '@/api/errors';
import { ContentLoader } from '@/components/ContentLoader';
import { ErrorAlert } from '@/components/ErrorAlert';
import { InaccessiblePanel } from '@/components/InaccessiblePanel';
import { PageBreadcrumbs } from '@/components/PageBreadcrumbs';
import { type Project, projectQuery } from '@/features/projects/api';
import { ArchivedProjectBanner } from '@/features/projects/ArchivedProjectBanner';
import { PROJECT_TAB_PARAM, PROJECT_TABS, type ProjectTab } from '@/features/projects/paths';
import { isProjectManager } from '@/features/projects/permissions';
import { ArchivedBadge, ProjectStatusBadge } from '@/features/projects/ProjectBadges';
import { ProjectMembersSection } from '@/features/projects/ProjectMembersSection';
import { ProjectOverview } from '@/features/projects/ProjectOverview';
import { ProjectSettings } from '@/features/projects/ProjectSettings';
import { ProjectViewNav } from '@/features/projects/ProjectViewNav';
import { ProjectWorkflow } from '@/features/workflow/ProjectWorkflow';
import { rememberWorkspaceId, workspaceProjectsPath } from '@/features/workspaces/current-workspace';
import { workspaceDisplayName } from '@/features/workspaces/permissions';
import { usePageTitle } from '@/lib/use-page-title';

/**
 * SCR-08 project details: overview (summary, progress, tasks), members, the workflow (statuses and transition rules —
 * read-only unless I manage the project) and — for managers — settings, as tabs kept in `?tab=`. A project I cannot read is 404 and shown exactly like one that does not exist (D-010, FR-023). Another
 * project id is another page: everything is keyed by it.
 */
export function ProjectOverviewPage() {
  const { projectId = '' } = useParams();
  return <ProjectPage key={projectId} projectId={projectId} />;
}

function ProjectPage({ projectId }: { projectId: string }) {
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
  return <ProjectDetail project={project.data} />;
}

function isProjectTab(value: string | null): value is ProjectTab {
  return PROJECT_TABS.some((tab) => tab === value);
}

function ProjectDetail({ project }: { project: Project }) {
  const { t } = useTranslation('project');
  const { t: tWorkspace } = useTranslation('workspace');
  usePageTitle(project.name);
  const [searchParams, setSearchParams] = useSearchParams();
  const manager = isProjectManager(project);
  const requested = searchParams.get(PROJECT_TAB_PARAM);
  // Settings are for managers only (SCR-08); anyone else asking for them gets the overview.
  const tab: ProjectTab = isProjectTab(requested) && (requested !== 'settings' || manager) ? requested : 'overview';

  // Opening a project makes its workspace the current one (FR-011, A-14).
  useEffect(() => {
    rememberWorkspaceId(project.workspaceId);
  }, [project.workspaceId]);

  return (
    <Stack gap="lg" maw={1100}>
      <PageBreadcrumbs
        label={t('detail.breadcrumbs')}
        items={[
          {
            label: workspaceDisplayName(project.workspace, tWorkspace),
            to: workspaceProjectsPath(project.workspaceId),
          },
          { label: project.name },
        ]}
      />
      <Stack gap="xs">
        <Title order={1}>{project.name}</Title>
        <Group gap="sm" wrap="wrap">
          <ProjectStatusBadge status={project.status} />
          {project.archived ? <ArchivedBadge label={t('archivedBadge')} /> : null}
          <Text size="sm">{t('myRole', { role: t(`role.${project.myRole}`) })}</Text>
          <Text size="sm">{t('ownerLabel', { name: project.owner.displayName })}</Text>
        </Group>
      </Stack>
      {/* This screen is the hub of the project's views (SCR-08): none of them is current here. */}
      <ProjectViewNav projectId={project.id} />
      {project.archived ? <ArchivedProjectBanner project={project} /> : null}
      <Tabs
        value={tab}
        keepMounted={false}
        onChange={(value) => {
          if (isProjectTab(value)) {
            // A tab is a place of its own: the task list's page and filter do not carry over.
            setSearchParams(value === 'overview' ? {} : { [PROJECT_TAB_PARAM]: value }, { replace: true });
          }
        }}
      >
        <Tabs.List aria-label={t('detail.tabsLabel')}>
          <Tabs.Tab value="overview">{t('detail.tabs.overview')}</Tabs.Tab>
          <Tabs.Tab value="members">{t('detail.tabs.members')}</Tabs.Tab>
          <Tabs.Tab value="workflow">{t('detail.tabs.workflow')}</Tabs.Tab>
          {manager ? <Tabs.Tab value="settings">{t('detail.tabs.settings')}</Tabs.Tab> : null}
        </Tabs.List>
        <Tabs.Panel value="overview" pt="lg">
          <ProjectOverview project={project} />
        </Tabs.Panel>
        <Tabs.Panel value="members" pt="lg">
          <ProjectMembersSection project={project} />
        </Tabs.Panel>
        <Tabs.Panel value="workflow" pt="lg">
          <ProjectWorkflow project={project} />
        </Tabs.Panel>
        {manager ? (
          <Tabs.Panel value="settings" pt="lg">
            <ProjectSettings project={project} />
          </Tabs.Panel>
        ) : null}
      </Tabs>
    </Stack>
  );
}
