import { Button, Stack, Text } from '@mantine/core';
import type { UseQueryResult } from '@tanstack/react-query';
import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';

import { ErrorAlert } from '@/components/ErrorAlert';
import { LabelledPagination } from '@/components/LabelledPagination';

import type { TaskSummaryPage } from './api';
import { type DashboardColumn, DashboardTaskTable, type SortedColumn } from './DashboardTaskTable';
import { RefreshFailedNote, SectionSkeleton } from './LoadStates';

interface TaskPageResultsProps {
  query: UseQueryResult<TaskSummaryPage>;
  /** 1-based, as in the URL. */
  page: number;
  onPageChange: (page: number) => void;
  /** What an empty list says (requirements §7.1: what is missing). */
  empty: ReactNode;
  /** Names the table. */
  caption: string;
  /** Names the page navigation. */
  paginationLabel: string;
  /** "N in total" for the whole list, not just this page. */
  totalText: (count: number) => string;
  columns: readonly DashboardColumn[];
  today?: string | null;
  sorted?: SortedColumn | null;
}

/**
 * One page of a dashboard task list in every state (requirements §7.1): skeletons while loading, the error with a
 * retry, the empty list, a page past the end, or the table with the total and the page navigation. The previous page
 * stays on screen (`aria-busy`) while the next loads.
 */
export function TaskPageResults({
  query,
  page,
  onPageChange,
  empty,
  caption,
  paginationLabel,
  totalText,
  columns,
  today = null,
  sorted = null,
}: TaskPageResultsProps) {
  const { t } = useTranslation('dashboard');

  if (query.isPending) {
    return <SectionSkeleton />;
  }
  if (!query.data) {
    return <ErrorAlert error={query.error} onRetry={() => void query.refetch()} />;
  }
  const data = query.data;
  return (
    <>
      {data.totalElements === 0 ? (
        empty
      ) : data.items.length === 0 ? (
        <Stack gap="xs" align="flex-start">
          <Text>{t('pageEmpty')}</Text>
          <Button variant="default" onClick={() => onPageChange(1)}>
            {t('firstPage')}
          </Button>
        </Stack>
      ) : (
        <Stack gap="sm" aria-busy={query.isPlaceholderData}>
          <Text size="sm">{totalText(data.totalElements)}</Text>
          <DashboardTaskTable tasks={data.items} caption={caption} columns={columns} today={today} sorted={sorted} />
          <LabelledPagination label={paginationLabel} page={page} totalPages={data.totalPages} onChange={onPageChange} />
        </Stack>
      )}
      {query.isRefetchError ? <RefreshFailedNote onRetry={() => void query.refetch()} /> : null}
    </>
  );
}
