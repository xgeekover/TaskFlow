import { Anchor, Button, Group, Stack, Table, Text } from '@mantine/core';
import { useDisclosure } from '@mantine/hooks';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';

import { ArchivedBadge } from '@/features/projects/ProjectBadges';
import { LIMITS } from '@/lib/limits';
import { notifySuccess } from '@/lib/notify';

import type { Task } from './api';
import { DueDate, TaskStatusBadge } from './TaskBadges';
import { TaskFormModal } from './TaskFormModal';
import { taskPath } from './paths';

interface TaskSubtasksProps {
  /** A top-level task (subtasks have none — depth 1, D-017). */
  task: Task;
  /** May add subtasks: MEMBER or above, task and project not archived. */
  canAdd: boolean;
}

/**
 * Subtasks of a top-level task, archived ones included (contract `Task.subtasks`, creation order). A parent has at
 * most 200 subtasks, archived ones counted (D-049), so adding stops there with an explanation.
 */
export function TaskSubtasks({ task, canAdd }: TaskSubtasksProps) {
  const { t } = useTranslation('task');
  const [opened, { open, close }] = useDisclosure(false);
  const limitReached = task.subtasks.length >= LIMITS.subtasksPerTaskMax;

  return (
    <Stack gap="md">
      {task.subtasks.length > 0 ? <Text size="sm">{t('subtasks.count', { count: task.subtasks.length })}</Text> : null}
      {canAdd ? (
        <Stack gap={4} align="flex-start">
          <Button variant="default" onClick={open} disabled={limitReached}>
            {t('subtasks.add')}
          </Button>
          {limitReached ? <Text size="sm">{t('subtasks.limitReached', LIMITS)}</Text> : null}
        </Stack>
      ) : null}
      {task.subtasks.length === 0 ? (
        <Text size="sm">{t('subtasks.empty')}</Text>
      ) : (
        <Table.ScrollContainer minWidth={520}>
          <Table verticalSpacing="xs">
            <Table.Caption>{t('subtasks.tableCaption')}</Table.Caption>
            <Table.Thead>
              <Table.Tr>
                <Table.Th scope="col">{t('list.columnTitle')}</Table.Th>
                <Table.Th scope="col">{t('list.columnStatus')}</Table.Th>
                <Table.Th scope="col">{t('list.columnAssignee')}</Table.Th>
                <Table.Th scope="col">{t('list.columnDue')}</Table.Th>
              </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {task.subtasks.map((subtask) => (
                <Table.Tr key={subtask.id}>
                  <Table.Th scope="row" fw={500}>
                    <Group gap="xs" wrap="wrap">
                      <Anchor component={Link} to={taskPath(subtask.id)}>
                        {subtask.title}
                      </Anchor>
                      {subtask.archived ? <ArchivedBadge label={t('archivedBadge')} /> : null}
                    </Group>
                  </Table.Th>
                  <Table.Td>
                    <TaskStatusBadge status={subtask.status} />
                  </Table.Td>
                  <Table.Td>{subtask.assignee?.displayName ?? t('unassigned')}</Table.Td>
                  <Table.Td>
                    <DueDate task={subtask} />
                  </Table.Td>
                </Table.Tr>
              ))}
            </Table.Tbody>
          </Table>
        </Table.ScrollContainer>
      )}
      <TaskFormModal
        opened={opened}
        onClose={close}
        projectId={task.projectId}
        parent={{ id: task.id, title: task.title }}
        onCreated={(subtask) => {
          close();
          notifySuccess(t('form.subtaskCreated', { title: subtask.title }));
        }}
      />
    </Stack>
  );
}
