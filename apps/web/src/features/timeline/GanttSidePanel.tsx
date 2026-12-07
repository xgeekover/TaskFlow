import { Anchor, Button, Group, List, Paper, Stack, Text, Title } from '@mantine/core';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';

import { MilestoneIcon } from '@/features/milestones/MilestoneIcon';
import type { TaskSummary } from '@/features/tasks/api';
import { taskPath } from '@/features/tasks/paths';

import type { TimelineMilestone } from './api';
import { toDay } from './day';
import { useDayFormat } from './day-format';
import { unscheduledButtonId } from './ids';
import { isSummaryTask } from './layout';

/** Tasks listed at first, and added per "show more" — a response may hold up to 2,000 tasks without dates. */
const UNSCHEDULED_PAGE = 50;

interface UnscheduledListProps {
  chartId: string;
  tasks: readonly TaskSummary[];
  editable: boolean;
  onOpen: (task: TaskSummary) => void;
}

/**
 * FR-107: tasks with neither date, beside the chart — each with its WBS code (D-132), and each leaf can get its dates
 * from the same dialog as a bar. A summary's dates come from its children (D-129): it is marked as one and offers no
 * dates of its own (the server would refuse them with 422 `SCHEDULE_DERIVED`).
 */
export function UnscheduledList({ chartId, tasks, editable, onOpen }: UnscheduledListProps) {
  const { t } = useTranslation('timeline');
  const [shown, setShown] = useState(UNSCHEDULED_PAGE);
  const headingId = `${chartId}-unscheduled-heading`;
  const visible = tasks.slice(0, shown);

  return (
    <Paper component="section" aria-labelledby={headingId} withBorder p="sm">
      <Stack gap="xs">
        <Title order={2} size="h5" id={headingId}>
          {t('unscheduled.title', { count: tasks.length })}
        </Title>
        <Text size="xs">{t('unscheduled.description')}</Text>
        {tasks.length === 0 ? (
          <Text size="sm">{t('unscheduled.empty')}</Text>
        ) : (
          <List size="sm" spacing={6} listStyleType="none" p={0}>
            {visible.map((task) => (
              <List.Item key={task.id}>
                <Group gap="xs" justify="space-between" wrap="nowrap">
                  <Group gap={6} wrap="nowrap" align="baseline" style={{ minWidth: 0 }}>
                    {task.wbsCode ? (
                      <Text component="span" size="xs" className="tf-gantt-code" style={{ flexShrink: 0 }}>
                        {task.wbsCode}
                      </Text>
                    ) : null}
                    <Anchor component={Link} to={taskPath(task.id)} size="sm" lineClamp={2}>
                      {task.title}
                    </Anchor>
                  </Group>
                  {isSummaryTask(task) ? (
                    <Text component="span" size="xs" style={{ flexShrink: 0 }}>
                      {t('unscheduled.summary')}
                    </Text>
                  ) : editable ? (
                    <Button
                      id={unscheduledButtonId(chartId, task.id)}
                      size="compact-xs"
                      variant="default"
                      aria-label={t('unscheduled.setScheduleFor', { title: task.title })}
                      onClick={() => onOpen(task)}
                      style={{ flexShrink: 0 }}
                    >
                      {t('unscheduled.setSchedule')}
                    </Button>
                  ) : null}
                </Group>
              </List.Item>
            ))}
          </List>
        )}
        {tasks.length > shown ? (
          <Button size="compact-sm" variant="subtle" onClick={() => setShown((count) => count + UNSCHEDULED_PAGE)}>
            {t('unscheduled.more', { count: tasks.length - shown })}
          </Button>
        ) : null}
      </Stack>
    </Paper>
  );
}

/** The milestones drawn on the chart, as text with their target dates (FR-126 — the markers' names in a list). */
export function MilestoneLegend({ chartId, milestones }: { chartId: string; milestones: readonly TimelineMilestone[] }) {
  const { t } = useTranslation('timeline');
  const format = useDayFormat();
  const headingId = `${chartId}-milestones-heading`;
  if (milestones.length === 0) {
    return null;
  }
  return (
    <Paper component="section" aria-labelledby={headingId} withBorder p="sm">
      <Stack gap="xs">
        <Title order={2} size="h5" id={headingId}>
          {t('milestones.title', { count: milestones.length })}
        </Title>
        <List size="sm" spacing={4} listStyleType="none" p={0}>
          {milestones.map((milestone) => (
            <List.Item key={milestone.id}>
              <Group gap={4} wrap="nowrap" align="center">
                <MilestoneIcon size={12} color="var(--tf-mark-milestone)" />
                <Text size="sm">
                  {t('milestones.item', { name: milestone.name, date: format(toDay(milestone.dueDate)) })}
                </Text>
              </Group>
            </List.Item>
          ))}
        </List>
      </Stack>
    </Paper>
  );
}
