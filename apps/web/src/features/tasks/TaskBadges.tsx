import { Badge, Group, Text } from '@mantine/core';
import type { ComponentType } from 'react';
import { useTranslation } from 'react-i18next';

import {
  AlertIcon,
  CancelledIcon,
  ClockIcon,
  DoneIcon,
  InProgressIcon,
  NotStartedIcon,
  PriorityHighIcon,
  PriorityLowIcon,
  PriorityMediumIcon,
  PriorityNoneIcon,
  PriorityUrgentIcon,
  SubtaskIcon,
} from '@/components/icons';
import { useFormatters } from '@/features/account/use-formatters';

import type { Priority, StatusCategory, StatusRef, TaskSummary } from './api';
import { useStatusName } from './status';

type Icon = ComponentType<{ size?: number }>;

const CATEGORY_ICONS: Record<StatusCategory, Icon> = {
  NOT_STARTED: NotStartedIcon,
  IN_PROGRESS: InProgressIcon,
  DONE: DoneIcon,
  CANCELLED: CancelledIcon,
};

const PRIORITY_ICONS: Record<Priority, Icon> = {
  NONE: PriorityNoneIcon,
  LOW: PriorityLowIcon,
  MEDIUM: PriorityMediumIcon,
  HIGH: PriorityHighIcon,
  URGENT: PriorityUrgentIcon,
};

/**
 * A task status: its name in the UI language (`nameKo`/`nameEn`) and an icon whose shape tells the category (D-015).
 * The category is also spelled out in the tooltip text; nothing depends on colour (NFR-084).
 */
export function TaskStatusBadge({ status }: { status: StatusRef }) {
  const { t } = useTranslation('task');
  const name = useStatusName();
  const Icon = CATEGORY_ICONS[status.category];
  return (
    <Badge
      variant="default"
      tt="none"
      leftSection={<Icon size={12} />}
      title={t('categoryLabel', { category: t(`category.${status.category}`) })}
    >
      {name(status)}
    </Badge>
  );
}

/** The shape that tells a status category (D-015) — decorative: the status name next to it says the rest. */
export function StatusCategoryIcon({ category, size = 14 }: { category: StatusCategory; size?: number }) {
  const Icon = CATEGORY_ICONS[category];
  return <Icon size={size} />;
}

/** A status category on its own (the workflow settings): the category's icon and its translated name (D-015). */
export function StatusCategoryBadge({ category }: { category: StatusCategory }) {
  const { t } = useTranslation('task');
  const Icon = CATEGORY_ICONS[category];
  return (
    <Badge variant="default" tt="none" leftSection={<Icon size={12} />}>
      {t(`category.${category}`)}
    </Badge>
  );
}

/** Priority as icon + translated text (AC-327: HIGH → "높음"/"High"). */
export function PriorityBadge({ priority }: { priority: Priority }) {
  const { t } = useTranslation('task');
  const Icon = PRIORITY_ICONS[priority];
  return (
    <Group gap={4} wrap="nowrap">
      <Icon size={14} />
      <Text size="sm">{t(`priority.${priority}`)}</Text>
    </Group>
  );
}

/**
 * A due date with the server's "overdue" / "due soon" flags (`TaskSummary.overdue`·`dueSoon`, judged in my time
 * zone) as labelled text, not colour. A calendar date is never shifted by a time zone.
 */
export function DueDate({ task }: { task: Pick<TaskSummary, 'dueDate' | 'overdue' | 'dueSoon'> }) {
  const { t } = useTranslation('task');
  const { date } = useFormatters();
  if (!task.dueDate) {
    return <Text size="sm">{t('noDate')}</Text>;
  }
  return (
    <Group gap={6} wrap="wrap">
      <Text size="sm">{date(task.dueDate)}</Text>
      {/* Default badges keep dark text on white (contrast, NFR-085); only the icon is tinted, as a secondary cue. */}
      {task.overdue ? (
        <Badge variant="default" tt="none" leftSection={<AlertIcon size={12} color="var(--tf-mark-danger)" />}>
          {t('overdue')}
        </Badge>
      ) : null}
      {task.dueSoon ? (
        <Badge variant="default" tt="none" leftSection={<ClockIcon size={12} color="var(--tf-mark-warning)" />}>
          {t('dueSoon')}
        </Badge>
      ) : null}
    </Group>
  );
}

/**
 * A summary task (one with active subtasks — D-129, WBS-12): a "요약" badge and its progress as text, "진척 2/3" — the
 * done leaves of the leaves that count (cancelled ones do not). Nothing to count — every leaf cancelled (`{0, 0}`) or no
 * progress at all — is "진척 —" (D-129), never "0/0". Shape and words, not colour (NFR-235).
 */
export function SummaryBadge({ progress }: { progress: TaskSummary['progress'] }) {
  const { t } = useTranslation('task');
  return (
    <Group gap={6} wrap="wrap">
      <Badge variant="default" tt="none" leftSection={<SubtaskIcon size={12} />}>
        {t('summary.badge')}
      </Badge>
      <Text size="sm">
        {progress && progress.total > 0 ? t('summary.progress', progress) : t('summary.progressNone')}
      </Text>
    </Group>
  );
}
