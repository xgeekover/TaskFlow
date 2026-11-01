import { Badge, Box, Button, Group, Skeleton, Stack, Text, VisuallyHidden } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useTranslation } from 'react-i18next';
import { useSearchParams } from 'react-router';

import { ErrorAlert } from '@/components/ErrorAlert';
import { LabelledPagination } from '@/components/LabelledPagination';
import { useFormatters } from '@/features/account/use-formatters';
import { useStatusName } from '@/features/tasks/status';
import { readPage, withParam } from '@/lib/search-params';

import { activitiesQuery, type TaskActivity } from './api';
import { type ActivityFormat, type ActivityMessageKey, describeActivity } from './describe';

/** The history's page in the URL (1-based — the task screen has a second paged list, the comments). */
export const ACTIVITY_PAGE_PARAM = 'activityPage';

/**
 * The task's activity history (FR-282, SCR-14 "activity" tab): newest first by page — who, when (my time zone), what
 * changed with the old and new value as they were then, and for a change another action caused (removing a member, a
 * role change, archiving a status, archiving or restoring the parent) that cause in words (`cause`, D-044).
 */
export function TaskActivities({ taskId }: { taskId: string }) {
  const { t } = useTranslation('activity');
  const { t: tCommon } = useTranslation();
  const [searchParams, setSearchParams] = useSearchParams();
  const page = readPage(searchParams, ACTIVITY_PAGE_PARAM);
  const activities = useQuery(activitiesQuery(taskId, page - 1));
  const format = useActivityFormat();
  const data = activities.data;

  const goToPage = (next: number) =>
    setSearchParams((current) => withParam(current, ACTIVITY_PAGE_PARAM, next > 1 ? String(next) : null), {
      replace: true,
    });

  if (activities.isPending) {
    return (
      <Stack gap="sm" role="status">
        <VisuallyHidden>{tCommon('loading')}</VisuallyHidden>
        {[0, 1, 2].map((index) => (
          <Skeleton key={index} height={40} aria-hidden="true" />
        ))}
      </Stack>
    );
  }
  if (!data) {
    return <ErrorAlert error={activities.error} onRetry={() => void activities.refetch()} />;
  }

  return (
    <Stack gap="md">
      <Text size="sm">{t('description')}</Text>
      {activities.isError ? <ErrorAlert error={activities.error} onRetry={() => void activities.refetch()} /> : null}
      {data.totalElements === 0 ? (
        <Text size="sm">{t('empty')}</Text>
      ) : data.items.length === 0 ? (
        <Group gap="sm">
          <Text size="sm">{t('pageEmpty')}</Text>
          <Button size="compact-sm" variant="default" onClick={() => goToPage(1)}>
            {t('firstPage')}
          </Button>
        </Group>
      ) : (
        <Box component="ol" aria-label={t('listLabel')} m={0} p={0} style={{ listStyle: 'none' }}>
          <Stack gap="xs">
            {data.items.map((activity) => (
              <ActivityEntry key={activity.id} activity={activity} format={format} />
            ))}
          </Stack>
        </Box>
      )}
      <LabelledPagination label={t('pagination')} page={page} totalPages={data.totalPages} onChange={goToPage} />
    </Stack>
  );
}

function useActivityFormat(): ActivityFormat {
  const { t } = useTranslation('activity');
  const { t: tTask } = useTranslation('task');
  const { date, dateTime, number } = useFormatters();
  const statusName = useStatusName();
  return useMemo(
    () => ({
      date,
      dateTime,
      number: (value: number) => number(value),
      statusName,
      priority: (priority) => tTask(`priority.${priority}`),
      field: (field) => t(`field.${field}`),
      customField: (name) => t('customField', { name }),
      role: (role) => t(`role.${role}`),
      none: t('none'),
      unassigned: t('unassigned'),
      unknown: t('unknownValue'),
      yes: t('yes'),
      no: t('no'),
    }),
    [t, tTask, date, dateTime, number, statusName],
  );
}

/**
 * `t` for a message from {@link describeActivity}. Its keys are the closed set `ActivityMessageKey` (each checked in
 * both languages by tests/features/activities/describe.test.ts); i18next's typings read a `Record<string, string>` of
 * values as a possible `context` option and then reject every plain key, so the call is typed loosely here.
 */
type MessageT = (key: ActivityMessageKey, values: Record<string, string>) => string;

function ActivityEntry({ activity, format }: { activity: TaskActivity; format: ActivityFormat }) {
  const { t } = useTranslation('activity');
  const message = describeActivity(activity, format);
  const translateMessage = t as unknown as MessageT;
  return (
    <Box component="li" py={6} style={{ borderBottom: '1px solid var(--mantine-color-gray-3)' }}>
      <Stack gap={2}>
        <Group gap="xs" wrap="wrap">
          <Text size="sm" fw={700}>
            {activity.actor?.displayName ?? t('system')}
          </Text>
          <Text size="xs">
            <time dateTime={activity.createdAt}>{format.dateTime(activity.createdAt)}</time>
          </Text>
        </Group>
        <Text size="sm" style={{ overflowWrap: 'anywhere' }}>
          {translateMessage(message.key, message.values)}
        </Text>
        {activity.cause !== 'USER' ? (
          <Group>
            <Badge variant="default" tt="none">
              {t('causeLabel', { cause: t(`cause.${activity.cause}`) })}
            </Badge>
          </Group>
        ) : null}
      </Stack>
    </Box>
  );
}
