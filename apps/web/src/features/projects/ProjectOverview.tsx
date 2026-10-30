import { Anchor, Group, SimpleGrid, Stack, Text } from '@mantine/core';
import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';

import { Section } from '@/components/Section';

import type { Project } from './api';
import { ProjectPeriod, ProjectProgress, ProjectStatusBadge } from './ProjectBadges';
import { ProjectTasksSection } from './ProjectTasksSection';

/** SCR-08 overview: what the project is, how far it is, and its tasks. */
export function ProjectOverview({ project }: { project: Project }) {
  const { t } = useTranslation('project');
  const counts = project.taskCounts;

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
          <Fact label={t('progress.label')}>
            <ProjectProgress progress={counts.progress} />
          </Fact>
        </SimpleGrid>
        <Stack gap={4}>
          <Text fw={700} size="sm">
            {t('counts.title')}
          </Text>
          {/* Done and cancelled are counted apart: cancelled work is not progress (D-015, AC-144). */}
          <Group component="ul" gap="md" m={0} p={0} style={{ listStyle: 'none' }}>
            <CountItem label={t('counts.total')} value={counts.total} />
            <CountItem label={t('counts.notStarted')} value={counts.notStarted} />
            <CountItem label={t('counts.inProgress')} value={counts.inProgress} />
            <CountItem label={t('counts.done')} value={counts.done} />
            <CountItem label={t('counts.cancelled')} value={counts.cancelled} />
            <CountItem label={t('counts.overdue')} value={counts.overdue} />
            <CountItem label={t('counts.dueSoon')} value={counts.dueSoon} />
          </Group>
        </Stack>
        <Stack gap={4}>
          <Text fw={700} size="sm">
            {t('detail.description')}
          </Text>
          {/* Plain text, never HTML (contract `description`). */}
          <Text size="sm" style={{ whiteSpace: 'pre-wrap' }}>
            {project.description ?? t('detail.noDescription')}
          </Text>
        </Stack>
        <ProjectViews projectId={project.id} />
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

function CountItem({ label, value }: { label: string; value: number }) {
  return (
    <li>
      <Text size="sm" span>
        {label}{' '}
      </Text>
      <Text size="sm" fw={700} span>
        {value}
      </Text>
    </li>
  );
}

/** The other views of this project (SCR-08 is their hub); they open the screens of later phases. */
function ProjectViews({ projectId }: { projectId: string }) {
  const { t } = useTranslation('project');
  const views = [
    { to: `/projects/${projectId}/list`, label: t('detail.viewList') },
    { to: `/projects/${projectId}/board`, label: t('detail.viewBoard') },
    { to: `/projects/${projectId}/timeline`, label: t('detail.viewTimeline') },
    { to: `/projects/${projectId}/milestones`, label: t('detail.viewMilestones') },
    { to: `/projects/${projectId}/settings/fields`, label: t('detail.viewFields') },
  ];
  return (
    <nav aria-label={t('detail.views')}>
      <Group component="ul" gap="md" m={0} p={0} style={{ listStyle: 'none' }}>
        {views.map((view) => (
          <li key={view.to}>
            <Anchor component={Link} to={view.to} size="sm">
              {view.label}
            </Anchor>
          </li>
        ))}
      </Group>
    </nav>
  );
}
