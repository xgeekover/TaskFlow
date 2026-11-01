import {
  Button,
  Group,
  MultiSelect,
  Paper,
  SegmentedControl,
  Skeleton,
  Stack,
  Text,
  Title,
  VisuallyHidden,
} from '@mantine/core';
import { useDisclosure } from '@mantine/hooks';
import { useQuery } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useTranslation } from 'react-i18next';
import { useNavigate, useSearchParams } from 'react-router';

import { ApiError, isApiError } from '@/api/errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { InaccessiblePanel } from '@/components/InaccessiblePanel';
import { LabelledPagination } from '@/components/LabelledPagination';
import { Section } from '@/components/Section';
import { customFieldsQuery } from '@/features/custom-fields/api';
import { activeDefinitions } from '@/features/custom-fields/values';
import { type Project, projectMembersQuery, workflowStatusesQuery } from '@/features/projects/api';
import { canWriteTasks, isPersonalProject } from '@/features/projects/permissions';
import { ProjectViewLayout, ProjectViewRoute } from '@/features/projects/ProjectViewLayout';
import { projectTasksQuery } from '@/features/tasks/api';
import { taskPath } from '@/features/tasks/paths';
import { InvalidAddressNotice } from '@/features/tasks/InvalidAddressNotice';
import { QuickAddTask } from '@/features/tasks/QuickAddTask';
import { TaskFilterBar } from '@/features/tasks/TaskFilterBar';
import { TaskFormModal } from '@/features/tasks/TaskFormModal';
import { TaskSortControl } from '@/features/tasks/TaskSortControl';
import { TaskTable } from '@/features/tasks/TaskTable';
import {
  type CheckedParam,
  hasFilters,
  invalidFromFieldErrors,
  readListSearch,
  shownColumns,
  withArchived,
  withColumns,
  withoutInvalid,
  withSort,
} from '@/features/tasks/view-search';
import { notifySuccess } from '@/lib/notify';
import { PAGE_PARAM, withParam } from '@/lib/search-params';

const RESULTS_ID = 'task-results';

/** After a control that removed itself (reset, restore), the focus goes to the results it changed (NFR-083). */
function focusResults() {
  document.getElementById(`${RESULTS_ID}-heading`)?.focus();
}

/**
 * SCR-09 task list: a project's tasks as a table to filter, sort and page through (FR-081~085) — all of it in the URL,
 * so a reload or a shared address shows the same (AC-087). Subtasks are listed with their parent's title; a row's
 * title opens the task (SCR-14); MEMBER and above get "new task" (VIEWER does not — AC-089). Custom field columns can
 * be added (FR-086). A hand-edited address the server would refuse (400) is named, with the way back to the defaults.
 */
export function ProjectTaskListPage() {
  return <ProjectViewRoute>{(project) => <TaskListView project={project} />}</ProjectViewRoute>;
}

function TaskListView({ project }: { project: Project }) {
  const { t } = useTranslation('task');
  const { t: tPages } = useTranslation('pages');
  const { t: tCommon } = useTranslation();
  const navigate = useNavigate();
  const [searchParams, setSearchParams] = useSearchParams();
  const state = useMemo(() => readListSearch(searchParams), [searchParams]);
  const statuses = useQuery(workflowStatusesQuery(project.id));
  const members = useQuery(projectMembersQuery(project.id));
  const fields = useQuery(customFieldsQuery(project.id));
  const definitions = useMemo(() => activeDefinitions(fields.data ?? []), [fields.data]);
  const columns = shownColumns(definitions, state.columns);
  const tasks = useQuery({ ...projectTasksQuery(project.id, state.params), enabled: state.invalid.length === 0 });
  const [createOpened, { open: openCreate, close: closeCreate }] = useDisclosure(false);
  const canWrite = canWriteTasks(project);
  const filtered = hasFilters(searchParams);

  // A 400 the address checks did not foresee names its parameters too (`fieldErrors[].field`).
  const serverInvalid: CheckedParam[] = isApiError(tasks.error, 'VALIDATION_FAILED')
    ? invalidFromFieldErrors(tasks.error.fieldErrors.map((error) => error.field))
    : [];
  const invalid = state.invalid.length > 0 ? state.invalid : serverInvalid;
  const update = (next: URLSearchParams) => setSearchParams(next, { replace: true });

  // Access lost after the project loaded (removed meanwhile): the same "not found or no access" screen.
  if (tasks.error instanceof ApiError && tasks.error.status === 404) {
    return <InaccessiblePanel />;
  }

  return (
    <ProjectViewLayout project={project} view="list" title={tPages('projectTaskList.title')}>
      {canWrite ? (
        <Group>
          <Button onClick={openCreate}>{t('list.create')}</Button>
        </Group>
      ) : null}
      {canWrite && isPersonalProject(project) && !state.params.archived ? <QuickAddTask projectId={project.id} /> : null}

      <Section id="task-filters" title={t('filters.title')}>
        <SegmentedControl
          aria-label={t('list.viewLabel')}
          value={state.params.archived ? 'archived' : 'active'}
          onChange={(value) => update(withArchived(searchParams, value === 'archived'))}
          data={[
            { value: 'active', label: t('list.viewActive') },
            { value: 'archived', label: t('list.viewArchived') },
          ]}
          style={{ alignSelf: 'flex-start' }}
        />
        {statuses.isError ? <ErrorAlert error={statuses.error} onRetry={() => void statuses.refetch()} /> : null}
        {members.isError ? <ErrorAlert error={members.error} onRetry={() => void members.refetch()} /> : null}
        <TaskFilterBar
          search={searchParams}
          onChange={update}
          onReset={focusResults}
          filters={state.params}
          members={members.data}
          statuses={statuses.data ?? []}
          withDueRange
        />
      </Section>

      <Section id="task-order" title={t('sort.title')}>
        <TaskSortControl keys={state.sortKeys} onChange={(keys) => update(withSort(searchParams, keys))} />
        {definitions.length > 0 ? (
          <MultiSelect
            label={t('listView.columns')}
            description={t('listView.columnsHint')}
            data={definitions.map((definition) => ({ value: definition.fieldKey, label: definition.name }))}
            value={columns.map((definition) => definition.fieldKey)}
            onChange={(fieldKeys) => update(withColumns(searchParams, fieldKeys))}
            clearable
            clearButtonProps={{ 'aria-label': tCommon('actions.clear') }}
            nothingFoundMessage={t('listView.columnsEmpty')}
            maw={480}
          />
        ) : null}
      </Section>

      <Section id={RESULTS_ID} title={t('list.title')}>
        {invalid.length > 0 ? (
          <InvalidAddressNotice
            invalid={invalid}
            onRestore={() => {
              update(withoutInvalid(searchParams, invalid));
              focusResults();
            }}
          />
        ) : tasks.isPending ? (
          <Stack gap="xs" role="status">
            <VisuallyHidden>{tCommon('loading')}</VisuallyHidden>
            {[0, 1, 2].map((index) => (
              <Skeleton key={index} height={36} aria-hidden="true" />
            ))}
          </Stack>
        ) : tasks.isError ? (
          <ErrorAlert error={tasks.error} onRetry={() => void tasks.refetch()} />
        ) : tasks.data.items.length === 0 ? (
          tasks.data.totalElements > 0 ? (
            <Stack gap="xs" align="flex-start">
              <Text>{t('listView.pageEmpty')}</Text>
              <Button variant="default" onClick={() => update(withParam(searchParams, PAGE_PARAM, null))}>
                {t('listView.firstPage')}
              </Button>
            </Stack>
          ) : filtered ? (
            <Paper withBorder p="md">
              <Stack gap={4}>
                <Title order={3} size="h5">
                  {t('listView.emptyFilteredTitle')}
                </Title>
                <Text size="sm">{t('listView.emptyFilteredDescription')}</Text>
              </Stack>
            </Paper>
          ) : state.params.archived ? (
            <Text>{t('list.emptyArchived')}</Text>
          ) : (
            <Paper withBorder p="md">
              <Stack gap={4}>
                <Title order={3} size="h5">
                  {t('list.emptyTitle')}
                </Title>
                {canWrite ? <Text size="sm">{t('list.emptyDescription')}</Text> : null}
              </Stack>
            </Paper>
          )
        ) : (
          <Stack gap="sm" aria-busy={tasks.isPlaceholderData}>
            <Text size="sm">{t('list.total', { count: tasks.data.totalElements })}</Text>
            <TaskTable
              tasks={tasks.data.items}
              caption={t('list.tableCaption')}
              withStartDate
              fields={columns}
              sortKeys={state.sortKeys}
            />
            <LabelledPagination
              label={t('list.pagination')}
              page={state.params.page + 1}
              totalPages={tasks.data.totalPages}
              onChange={(next) => update(withParam(searchParams, PAGE_PARAM, next > 1 ? String(next) : null))}
            />
          </Stack>
        )}
      </Section>

      <TaskFormModal
        opened={createOpened}
        onClose={closeCreate}
        projectId={project.id}
        onCreated={(task) => {
          closeCreate();
          notifySuccess(t('form.created', { title: task.title }));
          // "Go to what was created" (requirements §7.1).
          void navigate(taskPath(task.id));
        }}
      />
    </ProjectViewLayout>
  );
}
