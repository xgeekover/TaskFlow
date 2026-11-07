import { Switch, Text } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';

import { Section } from '@/components/Section';
import { useSignedInUser } from '@/features/auth/session';

import { DASHBOARD_LIST_PAGE_SIZE, overdueTasksQuery } from './api';
import { TaskPageResults } from './TaskPageResults';

/** The region's id; its heading (`${id}-heading`) is where my overdue count sends the focus (AC-267). */
export const OVERDUE_SECTION_ID = 'overdue-tasks';

interface OverdueSectionProps {
  /** The overview's `today` (my time zone) — what days overdue are counted from (D-081); `null` until it is known. */
  today: string | null;
  /** "Mine only" (`?overdueMine=true`). */
  mine: boolean;
  /** 1-based (`?overduePage=`). */
  page: number;
  onMineChange: (mine: boolean) => void;
  onPageChange: (page: number) => void;
}

/**
 * SCR-04 overdue tasks (FR-263, P1): every accessible project's overdue tasks with project, title, assignee, due date
 * and days overdue, the longest overdue first (the server's `dueDate,asc` — A-24). "Mine only" asks for my id as
 * `assigneeId`; the switch and the page are in the URL.
 */
export function OverdueSection({ today, mine, page, onMineChange, onPageChange }: OverdueSectionProps) {
  const { t } = useTranslation('dashboard');
  const me = useSignedInUser();
  const tasks = useQuery(
    overdueTasksQuery({ assigneeIds: mine ? [me.id] : [], page: page - 1, size: DASHBOARD_LIST_PAGE_SIZE }),
  );

  return (
    <Section id={OVERDUE_SECTION_ID} title={t('overdue.title')} description={t('overdue.description')}>
      <Switch
        label={t('overdue.mineOnly')}
        checked={mine}
        onChange={(event) => onMineChange(event.currentTarget.checked)}
      />
      <TaskPageResults
        query={tasks}
        page={page}
        onPageChange={onPageChange}
        empty={<Text>{mine ? t('overdue.emptyMine') : t('overdue.empty')}</Text>}
        caption={t('overdue.tableCaption')}
        paginationLabel={t('overdue.pagination')}
        totalText={(count) => t('overdue.total', { count })}
        columns={['project', 'assignee', 'dueDate', 'overdueDays']}
        today={today}
        sorted={{ column: 'dueDate', direction: 'asc' }}
      />
    </Section>
  );
}
