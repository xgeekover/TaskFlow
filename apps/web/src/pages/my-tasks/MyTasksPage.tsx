import { Group, Paper, Select, Stack, Switch, Text, Title } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { useId, useMemo } from 'react';
import { useTranslation } from 'react-i18next';
import { useSearchParams } from 'react-router';

import { isApiError } from '@/api/errors';
import { Section } from '@/components/Section';
import { useSignedInUser } from '@/features/auth/session';
import { myTasksQuery } from '@/features/dashboard/api';
import type { SortedColumn } from '@/features/dashboard/DashboardTaskTable';
import {
  PAGE_PARAM,
  readMyTasksSearch,
  type SortPreset,
  withIncludeClosed,
  withoutSort,
  withPage,
  withSortPreset,
} from '@/features/dashboard/search';
import { TaskPageResults } from '@/features/dashboard/TaskPageResults';
import { PersonalTodoQuickAdd } from '@/features/projects/PersonalTodoQuickAdd';
import { InvalidAddressNotice } from '@/features/tasks/InvalidAddressNotice';
import { usePageTitle } from '@/lib/use-page-title';

const RESULTS_ID = 'my-task-list';

/** After a control that removed itself (restore), the focus goes to the results it changed (NFR-083). */
function focusResults() {
  document.getElementById(`${RESULTS_ID}-heading`)?.focus();
}

function isSortPreset(value: string | null): value is SortPreset {
  return value === 'dueDateAsc' || value === 'dueDateDesc';
}

/**
 * SCR-05 my tasks (FR-242, FR-262): the tasks assigned to me in every accessible project, personal and team — open
 * ones (`statusCategory=NOT_STARTED&statusCategory=IN_PROGRESS`) unless done and cancelled are switched on — with the
 * project, status, priority and due date with the server's overdue / due soon labels; by due date (the server's
 * default, A-23) or due date last first; by page. All of it is in the URL. A row opens the task (SCR-14); the personal
 * quick add writes into my default project. Asked again every 120 s while visible, on return and after my task writes.
 */
export function MyTasksPage() {
  const { t } = useTranslation('dashboard');
  const { t: tPages } = useTranslation('pages');
  usePageTitle(tPages('myTasks.title'));
  const me = useSignedInUser();
  const closedHintId = useId();
  const [searchParams, setSearchParams] = useSearchParams();
  const state = useMemo(() => readMyTasksSearch(searchParams), [searchParams]);
  const tasks = useQuery({ ...myTasksQuery(state.params), enabled: state.invalid.length === 0 });
  // A 400 the address check did not foresee: the order is the only thing an address can get wrong here (the page is
  // read leniently, the size is fixed).
  const serverRefused = isApiError(tasks.error, 'VALIDATION_FAILED');
  const invalid = state.invalid.length > 0 ? state.invalid : serverRefused ? (['sort'] as const) : [];
  const update = (next: URLSearchParams) => setSearchParams(next, { replace: true });
  const [first] = state.sortKeys;
  const sorted: SortedColumn | null =
    first && (first.field === 'title' || first.field === 'priority' || first.field === 'dueDate')
      ? { column: first.field, direction: first.direction }
      : null;
  const sortOptions = [
    { value: 'dueDateAsc', label: t('myTasks.sortOptions.dueDateAsc') },
    { value: 'dueDateDesc', label: t('myTasks.sortOptions.dueDateDesc') },
    // Only for an address with another valid order: it is shown as such, and cannot be chosen again.
    ...(state.preset === null ? [{ value: 'custom', label: t('myTasks.sortOptions.custom'), disabled: true }] : []),
  ];

  return (
    <Stack gap="lg" maw={1100}>
      <Stack gap={4}>
        <Title order={1}>{tPages('myTasks.title')}</Title>
        <Text>{t('myTasks.intro')}</Text>
      </Stack>

      <PersonalTodoQuickAdd workspaceId={me.personalWorkspaceId} />

      <Section id={RESULTS_ID} title={t('myTasks.listTitle')}>
        <Group gap="lg" align="flex-end" wrap="wrap">
          {/* Not the switch's own `description`: Mantine puts it inside the <label>, which would make it part of the name. */}
          <Stack gap={4}>
            <Switch
              label={t('myTasks.includeClosed')}
              aria-describedby={closedHintId}
              checked={state.includeClosed}
              onChange={(event) => update(withIncludeClosed(searchParams, event.currentTarget.checked))}
            />
            <Text size="xs" id={closedHintId}>
              {t('myTasks.includeClosedHint')}
            </Text>
          </Stack>
          <Select
            label={t('myTasks.sort')}
            description={t('myTasks.sortHint')}
            data={sortOptions}
            value={state.preset ?? 'custom'}
            onChange={(value) => {
              if (isSortPreset(value)) {
                update(withSortPreset(searchParams, value));
              }
            }}
            allowDeselect={false}
            w={320}
          />
        </Group>
        {invalid.length > 0 ? (
          <InvalidAddressNotice
            invalid={invalid}
            onRestore={() => {
              update(withoutSort(searchParams));
              focusResults();
            }}
          />
        ) : (
          <TaskPageResults
            query={tasks}
            page={state.params.page + 1}
            onPageChange={(page) => update(withPage(searchParams, PAGE_PARAM, page))}
            empty={
              <Paper withBorder p="md">
                <Stack gap={4}>
                  <Title order={3} size="h5">
                    {t('myTasks.emptyTitle')}
                  </Title>
                  {state.includeClosed ? null : <Text size="sm">{t('myTasks.emptyOpenDescription')}</Text>}
                </Stack>
              </Paper>
            }
            caption={t('myTasks.tableCaption')}
            paginationLabel={t('myTasks.pagination')}
            totalText={(count) => t('myTasks.total', { count })}
            columns={['project', 'status', 'priority', 'dueDate']}
            sorted={sorted}
          />
        )}
      </Section>
    </Stack>
  );
}
