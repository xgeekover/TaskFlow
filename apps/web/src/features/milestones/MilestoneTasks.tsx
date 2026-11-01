import { Anchor, Button, Group, Paper, Skeleton, Stack, Table, Text, Title, VisuallyHidden } from '@mantine/core';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';

import { isApiError } from '@/api/errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { LabelledPagination } from '@/components/LabelledPagination';
import { useErrorText } from '@/components/use-error-text';
import { type Project, refreshProject } from '@/features/projects/api';
import { projectTasksQuery, taskListParams } from '@/features/tasks/api';
import { taskPath } from '@/features/tasks/paths';
import { DueDate, TaskStatusBadge } from '@/features/tasks/TaskBadges';
import { notifyError, notifySuccess } from '@/lib/notify';

import { type Milestone, refreshMilestones, useUnlinkMilestoneTask } from './api';
import { LinkTasksModal } from './LinkTasksModal';

export const MILESTONE_TASKS_ID = 'milestone-tasks';

interface MilestoneTasksProps {
  project: Project;
  milestone: Milestone;
  /** 1-based, as in the URL. */
  page: number;
  onPage: (page: number) => void;
  onClose: () => void;
  /** MEMBER or above in a project that is not archived (FR-124): link and unlink. */
  canLink: boolean;
}

/**
 * The tasks linked to one milestone (`listTasks?milestoneId=` — tasks that are not archived, newest first, by page),
 * with "link tasks" and "unlink" for members. An archived milestone keeps its links and can lose them, but takes no
 * new ones (FR-123).
 */
export function MilestoneTasks({ project, milestone, page, onPage, onClose, canLink }: MilestoneTasksProps) {
  const { t } = useTranslation('milestone');
  const { t: tCommon } = useTranslation();
  const queryClient = useQueryClient();
  const errorText = useErrorText();
  const tasks = useQuery(projectTasksQuery(project.id, taskListParams({ milestoneId: milestone.id, page: page - 1 })));
  const unlink = useUnlinkMilestoneTask(project.id);
  const [linking, setLinking] = useState<{ key: number; open: boolean } | null>(null);
  const headingId = `${MILESTONE_TASKS_ID}-heading`;
  // After an unlink the row goes away; the focus moves to the next row's button, or the panel's heading.
  const focusAfter = useRef<string | null>(null);
  const items = tasks.data?.items;

  useEffect(() => {
    if (focusAfter.current && !unlink.isPending) {
      const target = document.getElementById(focusAfter.current) ?? document.getElementById(headingId);
      focusAfter.current = null;
      target?.focus();
    }
  }, [items, unlink.isPending, headingId]);

  const remove = (taskId: string, title: string, index: number) => {
    const next = items?.[index + 1] ?? items?.[index - 1];
    focusAfter.current = next ? `${MILESTONE_TASKS_ID}-unlink-${next.id}` : headingId;
    unlink.mutate(
      { milestoneId: milestone.id, taskId },
      {
        onSuccess: () => notifySuccess(t('tasks.unlinked', { title })),
        onError: (error) => {
          if (isApiError(error, 'RESOURCE_NOT_FOUND')) {
            notifySuccess(t('tasks.unlinkGone', { title }));
            return;
          }
          if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'PROJECT_ARCHIVED')) {
            void refreshProject(queryClient, project.id);
          }
          notifyError(errorText(error).message);
        },
      },
    );
  };

  return (
    <Paper component="section" id={MILESTONE_TASKS_ID} aria-labelledby={headingId} withBorder p="lg">
      <Stack gap="md">
        <Group justify="space-between" align="flex-start" gap="sm">
          <Stack gap={4}>
            <Title order={2} size="h3" id={headingId} tabIndex={-1}>
              {t('tasks.title', { name: milestone.name })}
            </Title>
            <Text size="sm">{t('tasks.description')}</Text>
          </Stack>
          <Button variant="default" size="compact-sm" onClick={onClose}>
            {t('tasks.close')}
          </Button>
        </Group>
        {canLink && !milestone.archived ? (
          <Group>
            <Button onClick={() => setLinking({ key: Date.now(), open: true })}>{t('tasks.link')}</Button>
          </Group>
        ) : null}
        {canLink && milestone.archived ? <Text size="sm">{t('tasks.linkArchivedHint')}</Text> : null}
        {tasks.isPending ? (
          <Stack gap="xs" role="status">
            <VisuallyHidden>{tCommon('loading')}</VisuallyHidden>
            {[0, 1, 2].map((index) => (
              <Skeleton key={index} height={32} aria-hidden="true" />
            ))}
          </Stack>
        ) : tasks.isError ? (
          <ErrorAlert error={tasks.error} onRetry={() => void tasks.refetch()} />
        ) : tasks.data.items.length === 0 ? (
          <Text size="sm">{t('tasks.empty')}</Text>
        ) : (
          <>
            <Text size="sm">{t('tasks.total', { count: tasks.data.totalElements })}</Text>
            <Table.ScrollContainer minWidth={560}>
              <Table striped verticalSpacing="xs">
                <Table.Caption>{t('tasks.tableCaption', { name: milestone.name })}</Table.Caption>
                <Table.Thead>
                  <Table.Tr>
                    <Table.Th scope="col">{t('tasks.columnTitle')}</Table.Th>
                    <Table.Th scope="col">{t('tasks.columnStatus')}</Table.Th>
                    <Table.Th scope="col">{t('tasks.columnDue')}</Table.Th>
                    {canLink ? <Table.Th scope="col">{t('tasks.columnActions')}</Table.Th> : null}
                  </Table.Tr>
                </Table.Thead>
                <Table.Tbody>
                  {tasks.data.items.map((task, index) => (
                    <Table.Tr key={task.id}>
                      <Table.Th scope="row" fw={500}>
                        <Anchor component={Link} to={taskPath(task.id)}>
                          {task.title}
                        </Anchor>
                      </Table.Th>
                      <Table.Td>
                        <TaskStatusBadge status={task.status} />
                      </Table.Td>
                      <Table.Td>
                        <DueDate task={task} />
                      </Table.Td>
                      {canLink ? (
                        <Table.Td>
                          <Button
                            id={`${MILESTONE_TASKS_ID}-unlink-${task.id}`}
                            size="compact-sm"
                            variant="default"
                            aria-label={t('tasks.unlinkFor', { title: task.title })}
                            loading={unlink.isPending && unlink.variables?.taskId === task.id}
                            onClick={() => remove(task.id, task.title, index)}
                          >
                            {t('tasks.unlink')}
                          </Button>
                        </Table.Td>
                      ) : null}
                    </Table.Tr>
                  ))}
                </Table.Tbody>
              </Table>
            </Table.ScrollContainer>
            <LabelledPagination
              label={t('tasks.pagination')}
              page={page}
              totalPages={tasks.data.totalPages}
              onChange={onPage}
            />
          </>
        )}
      </Stack>
      {canLink && !milestone.archived ? (
        <LinkTasksModal
          opened={linking?.open ?? false}
          sessionKey={linking?.key ?? 0}
          project={project}
          milestone={milestone}
          onClose={() => setLinking((current) => (current ? { ...current, open: false } : null))}
          onLinked={(saved, count) => {
            setLinking((current) => (current ? { ...current, open: false } : null));
            notifySuccess(t('link.done', { count, name: saved.name }));
            void refreshMilestones(queryClient, project.id);
          }}
        />
      ) : null}
    </Paper>
  );
}
