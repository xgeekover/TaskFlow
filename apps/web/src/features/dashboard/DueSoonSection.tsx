import { Text } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';

import { Section } from '@/components/Section';

import { DASHBOARD_LIST_PAGE_SIZE, myTaskListParams, myTasksQuery } from './api';
import { TaskPageResults } from './TaskPageResults';

/** The region's id; its heading (`${id}-heading`) is where my due-soon count sends the focus (AC-267). */
export const DUE_SOON_SECTION_ID = 'due-soon-tasks';

interface DueSoonSectionProps {
  /** The overview's `dueSoonDays` (the server's setting); `null` until it is known. */
  dueSoonDays: number | null;
  /** 1-based (`?dueSoonPage=`). */
  page: number;
  onPageChange: (page: number) => void;
}

/**
 * SCR-04 due soon (FR-264, P1): my tasks due soon — `listMyTasks?dueSoon=true`, the server's judgement in my time zone
 * (`today ≤ dueDate ≤ today + dueSoonDays`, open tasks) — earliest due date first (the default order).
 */
export function DueSoonSection({ dueSoonDays, page, onPageChange }: DueSoonSectionProps) {
  const { t } = useTranslation('dashboard');
  const tasks = useQuery(
    myTasksQuery(myTaskListParams({ dueSoon: true, page: page - 1, size: DASHBOARD_LIST_PAGE_SIZE })),
  );

  return (
    <Section
      id={DUE_SOON_SECTION_ID}
      title={t('dueSoon.title')}
      description={
        dueSoonDays === null ? t('dueSoon.descriptionPending') : t('dueSoon.description', { count: dueSoonDays })
      }
    >
      <TaskPageResults
        query={tasks}
        page={page}
        onPageChange={onPageChange}
        empty={<Text>{t('dueSoon.empty')}</Text>}
        caption={t('dueSoon.tableCaption')}
        paginationLabel={t('dueSoon.pagination')}
        totalText={(count) => t('dueSoon.total', { count })}
        columns={['project', 'status', 'dueDate']}
        sorted={{ column: 'dueDate', direction: 'asc' }}
      />
    </Section>
  );
}
