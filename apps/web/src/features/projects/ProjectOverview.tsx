import { SimpleGrid, Stack, Text } from '@mantine/core';
import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';

import { Section } from '@/components/Section';
import { ProjectTaskStats } from '@/features/dashboard/ProjectTaskStats';

import type { Project } from './api';
import { ProjectPeriod, ProjectStatusBadge } from './ProjectBadges';
import { ProjectTasksSection } from './ProjectTasksSection';

/**
 * SCR-08 overview: what the project is, how far it is, and its tasks. The task numbers — progress, counts by category,
 * by status and by assignee — come from the project dashboard (`getProjectDashboard`, FR-243), one answer for all of
 * them (D-081).
 */
export function ProjectOverview({ project }: { project: Project }) {
  const { t } = useTranslation('project');

  return (
    <Stack gap="lg">
      <Section id="project-summary" title={t('detail.summaryTitle')}>
        <SimpleGrid component="dl" cols={{ base: 1, sm: 2 }} spacing="sm" verticalSpacing="sm" m={0}>
          <Fact label={t('form.status')}>
            <ProjectStatusBadge status={project.status} />
          </Fact>
          <Fact label={t('period.label')}>
            <ProjectPeriod project={project} />
          </Fact>
          <Fact label={t('members.ownerBadge')}>{project.owner.displayName}</Fact>
          <Fact label={t('members.title')}>{t('memberCount', { count: project.memberCount })}</Fact>
          {project.team ? <Fact label={t('form.team')}>{project.team.name}</Fact> : null}
        </SimpleGrid>
        {/* Done and cancelled are counted apart: cancelled work is not progress (D-015, AC-144). */}
        <ProjectTaskStats projectId={project.id} />
        <Stack gap={4}>
          <Text fw={700} size="sm">
            {t('detail.description')}
          </Text>
          {/* Plain text, never HTML (contract `description`). */}
          <Text size="sm" style={{ whiteSpace: 'pre-wrap' }}>
            {project.description ?? t('detail.noDescription')}
          </Text>
        </Stack>
      </Section>
      <ProjectTasksSection project={project} />
    </Stack>
  );
}

function Fact({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div>
      <Text component="dt" size="sm" fw={700}>
        {label}
      </Text>
      <Text component="dd" size="sm" m={0}>
        {children}
      </Text>
    </div>
  );
}
