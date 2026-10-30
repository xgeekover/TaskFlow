import { Badge, Group, Progress, Text } from '@mantine/core';
import type { ComponentType } from 'react';
import { useTranslation } from 'react-i18next';

import { ArchiveIcon, CancelledIcon, ClockIcon, DoneIcon, InProgressIcon, NotStartedIcon } from '@/components/icons';
import { useFormatters } from '@/features/account/use-formatters';

import type { Project, ProjectStatus } from './api';

const STATUS_ICONS: Record<ProjectStatus, ComponentType<{ size?: number }>> = {
  PLANNED: NotStartedIcon,
  ACTIVE: InProgressIcon,
  ON_HOLD: ClockIcon,
  COMPLETED: DoneIcon,
  CANCELLED: CancelledIcon,
};

/** The project status as icon + translated text (never colour alone — NFR-084). */
export function ProjectStatusBadge({ status }: { status: ProjectStatus }) {
  const { t } = useTranslation('project');
  const Icon = STATUS_ICONS[status];
  return (
    <Badge variant="default" tt="none" leftSection={<Icon size={12} />}>
      {t(`status.${status}`)}
    </Badge>
  );
}

/** "Archived": a project or task that is read-only until restored (D-018). */
export function ArchivedBadge({ label }: { label: string }) {
  return (
    <Badge variant="default" tt="none" leftSection={<ArchiveIcon size={12} />}>
      {label}
    </Badge>
  );
}

/** `start ~ due`, one side only, or "no dates" — calendar dates, never shifted by a time zone. */
export function ProjectPeriod({ project }: { project: Pick<Project, 'startDate' | 'dueDate'> }) {
  const { t } = useTranslation('project');
  const { date } = useFormatters();
  const { startDate, dueDate } = project;
  if (startDate && dueDate) {
    return <>{t('period.range', { start: date(startDate), due: date(dueDate) })}</>;
  }
  if (startDate) {
    return <>{t('period.from', { start: date(startDate) })}</>;
  }
  if (dueDate) {
    return <>{t('period.until', { due: date(dueDate) })}</>;
  }
  return <>{t('period.none')}</>;
}

/**
 * Progress = DONE ÷ (all − CANCELLED), from the server's `taskCounts.progress` (D-015). `null` (no task to measure)
 * is shown as "—" (A-08). The bar is labelled; the percentage is also written out.
 */
export function ProjectProgress({ progress, withBar = true }: { progress: number | null; withBar?: boolean }) {
  const { t } = useTranslation('project');
  const { percent } = useFormatters();
  if (progress === null) {
    return (
      <Group gap="xs" wrap="nowrap">
        <Text size="sm">{t('progress.label')}</Text>
        <Text size="sm" fw={700} title={t('progress.noneHint')}>
          {t('progress.none')}
        </Text>
      </Group>
    );
  }
  const value = Math.round(progress * 100);
  return (
    <Group gap="xs" wrap="nowrap">
      <Text size="sm">{t('progress.label')}</Text>
      {withBar ? <Progress value={value} aria-label={t('progress.label')} w={96} size="md" /> : null}
      <Text size="sm" fw={700}>
        {percent(progress)}
      </Text>
    </Group>
  );
}
