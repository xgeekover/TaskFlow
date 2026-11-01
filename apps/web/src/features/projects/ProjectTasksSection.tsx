import {
  Anchor,
  Button,
  Group,
  SegmentedControl,
  Skeleton,
  Stack,
  Table,
  Text,
  Title,
  VisuallyHidden,
} from '@mantine/core';
import { useDisclosure } from '@mantine/hooks';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Link, useNavigate, useSearchParams } from 'react-router';

import { ErrorAlert } from '@/components/ErrorAlert';
import { SubtaskIcon } from '@/components/icons';
import { LabelledPagination } from '@/components/LabelledPagination';
import { Section } from '@/components/Section';
import { projectTasksQuery, type TaskListItem, taskListParams } from '@/features/tasks/api';
import { taskPath } from '@/features/tasks/paths';
import { QuickAddTask } from '@/features/tasks/QuickAddTask';
import { DueDate, PriorityBadge, TaskStatusBadge } from '@/features/tasks/TaskBadges';
import { TaskFormModal } from '@/features/tasks/TaskFormModal';
import { notifySuccess } from '@/lib/notify';
import { ARCHIVED_PARAM, PAGE_PARAM, readArchived, readPage, withParam } from '@/lib/search-params';

import type { Project } from './api';
import { canWriteTasks, isPersonalProject } from './permissions';
import { ArchivedBadge } from './ProjectBadges';

/**
 * The project's tasks on its overview (SCR-08): a simple list, newest first, with "new task" for MEMBER and above
 * and the quick add box in a personal project (FR-042). Archived tasks are a separate view (`?archived=true`, D-018);
 * the page is in the URL too. Filters and sorting are the list view's job (Phase 5).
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
      description={t('list.laterNote')}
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
          <Table.ScrollContainer minWidth={640}>
            <Table striped verticalSpacing="xs">
              <Table.Caption>{t('list.tableCaption')}</Table.Caption>
              <Table.Thead>
                <Table.Tr>
                  <Table.Th scope="col">{t('list.columnTitle')}</Table.Th>
                  <Table.Th scope="col">{t('list.columnStatus')}</Table.Th>
                  <Table.Th scope="col">{t('list.columnAssignee')}</Table.Th>
                  <Table.Th scope="col">{t('list.columnPriority')}</Table.Th>
                  <Table.Th scope="col">{t('list.columnDue')}</Table.Th>
                </Table.Tr>
              </Table.Thead>
              <Table.Tbody>
                {tasks.data.items.map((task) => (
                  <TaskRow key={task.id} task={task} />
                ))}
              </Table.Tbody>
            </Table>
          </Table.ScrollContainer>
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

function TaskRow({ task }: { task: TaskListItem }) {
  const { t } = useTranslation('task');

  return (
    <Table.Tr>
      <Table.Th scope="row" fw={500}>
        <Stack gap={2}>
          <Group gap="xs" wrap="wrap">
            <Anchor component={Link} to={taskPath(task.id)}>
              {task.title}
            </Anchor>
            {task.archived ? <ArchivedBadge label={t('archivedBadge')} /> : null}
          </Group>
          {task.parentTask ? (
            <Group gap={4} wrap="nowrap">
              <SubtaskIcon size={14} />
              <Text size="xs">{t('parentLabel', { title: task.parentTask.title })}</Text>
            </Group>
          ) : null}
        </Stack>
      </Table.Th>
      <Table.Td>
        <TaskStatusBadge status={task.status} />
      </Table.Td>
      <Table.Td>{task.assignee?.displayName ?? t('unassigned')}</Table.Td>
      <Table.Td>
        <PriorityBadge priority={task.priority} />
      </Table.Td>
      <Table.Td>
        <DueDate task={task} />
      </Table.Td>
    </Table.Tr>
  );
}
