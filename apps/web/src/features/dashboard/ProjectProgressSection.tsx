import { Anchor, Button, Group, Paper, Stack, Text, Title } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';

import { ErrorAlert } from '@/components/ErrorAlert';
import { LabelledPagination } from '@/components/LabelledPagination';
import { Section } from '@/components/Section';
import type { Project } from '@/features/projects/api';
import { projectPath } from '@/features/projects/paths';
import { ProjectProgress } from '@/features/projects/ProjectBadges';
import { useCurrentWorkspace, workspaceProjectsPath } from '@/features/workspaces/current-workspace';
import { workspaceDisplayName } from '@/features/workspaces/permissions';

import { dashboardProjectsQuery } from './api';
import { RefreshFailedNote, SectionSkeleton } from './LoadStates';

interface ProjectProgressSectionProps {
  /** 1-based (`?projectPage=`). */
  page: number;
  onPageChange: (page: number) => void;
}

/**
 * SCR-04 project progress (FR-241): a card per accessible, not archived project of any workspace, with the progress
 * the server computed (`taskCounts.progress` — rounded only, "—" without anything to measure; TS-07). Without any
 * project, the way to create one (requirements §7.3 SCR-04).
 */
export function ProjectProgressSection({ page, onPageChange }: ProjectProgressSectionProps) {
  const { t } = useTranslation('dashboard');
  const { currentId } = useCurrentWorkspace();
  const projects = useQuery(dashboardProjectsQuery(page - 1));
  const data = projects.data;

  return (
    <Section id="project-progress" title={t('projects.title')} description={t('projects.description')}>
      {projects.isPending ? (
        <SectionSkeleton rows={2} height={72} />
      ) : !data ? (
        <ErrorAlert error={projects.error} onRetry={() => void projects.refetch()} />
      ) : data.totalElements === 0 ? (
        <Stack gap="xs" align="flex-start">
          <Title order={3} size="h5">
            {t('projects.emptyTitle')}
          </Title>
          <Text size="sm">{t('projects.emptyDescription')}</Text>
          <Button component={Link} to={workspaceProjectsPath(currentId)} variant="light">
            {t('projects.openProjects')}
          </Button>
        </Stack>
      ) : data.items.length === 0 ? (
        <Stack gap="xs" align="flex-start">
          <Text>{t('pageEmpty')}</Text>
          <Button variant="default" onClick={() => onPageChange(1)}>
            {t('firstPage')}
          </Button>
        </Stack>
      ) : (
        <Stack gap="sm" aria-busy={projects.isPlaceholderData}>
          <Text size="sm">{t('projects.total', { count: data.totalElements })}</Text>
          <Stack component="ul" gap="sm" m={0} p={0} style={{ listStyle: 'none' }}>
            {data.items.map((project) => (
              <ProjectCard key={project.id} project={project} />
            ))}
          </Stack>
          <LabelledPagination
            label={t('projects.pagination')}
            page={page}
            totalPages={data.totalPages}
            onChange={onPageChange}
          />
        </Stack>
      )}
      {data && projects.isRefetchError ? <RefreshFailedNote onRetry={() => void projects.refetch()} /> : null}
    </Section>
  );
}

function ProjectCard({ project }: { project: Project }) {
  const { t } = useTranslation('dashboard');
  const { t: tProject } = useTranslation('project');
  const { t: tWorkspace } = useTranslation('workspace');
  const counts = project.taskCounts;

  return (
    <Paper component="li" withBorder p="md">
      <Stack gap={6}>
        <Group gap="sm" wrap="wrap">
          <Anchor component={Link} to={projectPath(project.id)} fw={700}>
            {project.name}
          </Anchor>
          <Text size="sm">{t('projects.workspace', { name: workspaceDisplayName(project.workspace, tWorkspace) })}</Text>
        </Group>
        <Group gap="md" wrap="wrap">
          <ProjectProgress progress={counts.progress} />
          <Text size="sm">{tProject('counts.summary', { total: counts.total, done: counts.done })}</Text>
        </Group>
      </Stack>
    </Paper>
  );
}
