import { Anchor, Group, Stack, Text, Title } from '@mantine/core';
import type { UseQueryResult } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';

import { ErrorAlert } from '@/components/ErrorAlert';
import { Section } from '@/components/Section';

import type { DashboardOverview } from './api';
import { RefreshFailedNote, SectionSkeleton } from './LoadStates';
import { type CountLinks, TaskCountTiles } from './TaskCountTiles';

interface MySummarySectionProps {
  overview: UseQueryResult<DashboardOverview>;
  /** Where my overdue and due-soon counts lead (AC-267); the other counts are numbers only. */
  countLinks?: CountLinks;
}

/**
 * SCR-04 "my assigned tasks" (FR-241, FR-264): the overview's `myTasks` — done and cancelled apart, my overdue and
 * due-soon counts — exactly as the server counted them; the overdue and due-soon counts open their lists (AC-267).
 * With nothing assigned it says so; the personal quick add below is the next step (requirements §7.3 SCR-04).
 */
export function MySummarySection({ overview, countLinks }: MySummarySectionProps) {
  const { t } = useTranslation('dashboard');
  const data = overview.data;

  return (
    <Section
      id="my-task-summary"
      title={t('summary.title')}
      description={t('summary.description')}
      actions={
        <Group>
          <Anchor component={Link} to="/my-tasks" size="sm">
            {t('summary.openMyTasks')}
          </Anchor>
        </Group>
      }
    >
      {overview.isPending ? (
        <SectionSkeleton rows={1} height={72} />
      ) : !data ? (
        <ErrorAlert error={overview.error} onRetry={() => void overview.refetch()} />
      ) : data.myTasks.total === 0 ? (
        <Stack gap={4}>
          <Title order={3} size="h5">
            {t('summary.emptyTitle')}
          </Title>
          <Text size="sm">{t('summary.emptyDescription')}</Text>
        </Stack>
      ) : (
        <>
          <TaskCountTiles counts={data.myTasks} links={countLinks} />
          <Text size="sm">{t('summary.dueSoonHint', { count: data.dueSoonDays })}</Text>
        </>
      )}
      {data && overview.isRefetchError ? <RefreshFailedNote onRetry={() => void overview.refetch()} /> : null}
    </Section>
  );
}
