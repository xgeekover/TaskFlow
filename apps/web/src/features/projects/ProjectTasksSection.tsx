import { Anchor, Button, Group, SegmentedControl, Skeleton, Stack, Text, Title, VisuallyHidden } from '@mantine/core';
import { useDisclosure } from '@mantine/hooks';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Link, useNavigate, useSearchParams } from 'react-router';

import { ErrorAlert } from '@/components/ErrorAlert';
import { LabelledPagination } from '@/components/LabelledPagination';
import { Section } from '@/components/Section';
import { projectTasksQuery, taskListParams } from '@/features/tasks/api';
import { taskPath } from '@/features/tasks/paths';
import { QuickAddTask } from '@/features/tasks/QuickAddTask';
import { TaskFormModal } from '@/features/tasks/TaskFormModal';
import { TaskTable } from '@/features/tasks/TaskTable';
import { notifySuccess } from '@/lib/notify';
import { ARCHIVED_PARAM, PAGE_PARAM, readArchived, readPage, withParam } from '@/lib/search-params';

import type { Project } from './api';
import { projectViewPath } from './paths';
import { canWriteTasks, isPersonalProject } from './permissions';

/**
 * The project's tasks on its overview (SCR-08): a simple list, newest first, with "new task" for MEMBER and above
 * and the quick add box in a personal project (FR-042). Archived tasks are a separate view (`?archived=true`, D-018);
 * the page is in the URL too. Filters, sorting and custom field columns are the task list's (SCR-09), linked here.
 */
export function ProjectTasksSection({ project }: { project: Project }) {
  const { t } = useTranslation('task');
  const { t: tCommon } = useTranslation();
  const navigate = useNavigate();
  const [searchParams, setSearchParams] = useSearchParams();
  const archived = readArchived(searchParams);
  const page = readPage(searchParams);
  const tasks = useQuery(projectTasksQuery(project.id, taskListParams({ archived, page: page - 1 })));
  const [createOpened, { open: openCreate, close: closeCreate }] = useDisclosure(false);
  const canWrite = canWriteTasks(project);

  const showArchived = (next: boolean) =>
    setSearchParams(
      (current) => withParam(withParam(current, PAGE_PARAM, null), ARCHIVED_PARAM, next ? 'true' : null),
      { replace: true },
    );

  return (
    <Section
      id="project-tasks"
      title={t('list.title')}
      description={
        <>
          {t('list.overviewNote')}{' '}
          <Anchor component={Link} to={projectViewPath(project.id, 'list')}>
            {t('list.openList')}
          </Anchor>
        </>
      }
      actions={
        canWrite ? (
          <Group>
            <Button onClick={openCreate}>{t('list.create')}</Button>
          </Group>
        ) : null
      }
    >
      {canWrite && isPersonalProject(project) && !archived ? <QuickAddTask projectId={project.id} /> : null}
      <SegmentedControl
        aria-label={t('list.viewLabel')}
        value={archived ? 'archived' : 'active'}
        onChange={(value) => showArchived(value === 'archived')}
        data={[
          { value: 'active', label: t('list.viewActive') },
          { value: 'archived', label: t('list.viewArchived') },
        ]}
        style={{ alignSelf: 'flex-start' }}
      />

      {tasks.isPending ? (
        <Stack gap="xs" role="status">
          <VisuallyHidden>{tCommon('loading')}</VisuallyHidden>
          {[0, 1, 2].map((index) => (
            <Skeleton key={index} height={36} aria-hidden="true" />
          ))}
        </Stack>
      ) : tasks.isError ? (
        <ErrorAlert error={tasks.error} onRetry={() => void tasks.refetch()} />
      ) : tasks.data.items.length === 0 ? (
        archived ? (
          <Text>{t('list.emptyArchived')}</Text>
        ) : (
          <Stack gap={4}>
            <Title order={3} size="h5">
              {t('list.emptyTitle')}
            </Title>
            {canWrite ? <Text size="sm">{t('list.emptyDescription')}</Text> : null}
          </Stack>
        )
      ) : (
        <>
          <Text size="sm">{t('list.total', { count: tasks.data.totalElements })}</Text>
          <TaskTable tasks={tasks.data.items} caption={t('list.tableCaption')} />
          <LabelledPagination
            label={t('list.pagination')}
            page={page}
            totalPages={tasks.data.totalPages}
            onChange={(next) =>
              setSearchParams((current) => withParam(current, PAGE_PARAM, next > 1 ? String(next) : null), {
                replace: true,
              })
            }
          />
        </>
      )}

      <TaskFormModal
        opened={createOpened}
        onClose={closeCreate}
        projectId={project.id}
        onCreated={(task) => {
          closeCreate();
          notifySuccess(t('form.created', { title: task.title }));
          // "Go to what was created" (requirements §7.1): its page, where assignee and the rest can be refined.
          void navigate(taskPath(task.id));
        }}
      />
    </Section>
  );
}
