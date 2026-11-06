import { Anchor, Group, Stack, Table, Text } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';

import { SubtaskIcon } from '@/components/icons';
import { projectPath } from '@/features/projects/paths';
import type { TaskSummary } from '@/features/tasks/api';
import { taskPath } from '@/features/tasks/paths';
import { DueDate, PriorityBadge, TaskStatusBadge } from '@/features/tasks/TaskBadges';

import { overdueDays } from './days';

/** The columns after the title (which is always first — the row header). */
export type DashboardColumn = 'project' | 'assignee' | 'status' | 'priority' | 'dueDate' | 'overdueDays';

export interface SortedColumn {
  column: 'title' | 'priority' | 'dueDate';
  direction: 'asc' | 'desc';
}

interface DashboardTaskTableProps {
  tasks: readonly TaskSummary[];
  /** Names the table (`<caption>`). */
  caption: string;
  columns: readonly DashboardColumn[];
  /** The server's `today` (the overview's — my time zone): days overdue are counted from it, never from the browser. */
  today?: string | null;
  /** The order the rows are in, marked on its column (`aria-sort`). */
  sorted?: SortedColumn | null;
}

/**
 * Task summaries of the dashboards (SCR-04, SCR-05) — the same task model as the project's list (D-014): the title
 * links to the task (SCR-14) and a subtask names its parent; the project links to its screen; status by name and
 * category icon, priority with icon and text, the due date with the server's "overdue"/"due soon" labels (FR-262) —
 * none of it by colour alone (NFR-084). Rows stay in the server's order.
 */
export function DashboardTaskTable({ tasks, caption, columns, today = null, sorted = null }: DashboardTaskTableProps) {
  const { t } = useTranslation('dashboard');
  const { t: tTask } = useTranslation('task');
  const ariaSort = (column: SortedColumn['column']) =>
    sorted?.column === column ? (sorted.direction === 'desc' ? 'descending' : 'ascending') : undefined;
  const has = (column: DashboardColumn) => columns.includes(column);
  const daysText = (dueDate: string | null) => {
    const days = today === null ? null : overdueDays(today, dueDate);
    return days === null ? tTask('noDate') : t('overdue.days', { count: days });
  };

  return (
    <Table.ScrollContainer minWidth={columns.length > 3 ? 720 : 560}>
      <Table striped verticalSpacing="xs">
        <Table.Caption>{caption}</Table.Caption>
        <Table.Thead>
          <Table.Tr>
            <Table.Th scope="col" aria-sort={ariaSort('title')}>
              {tTask('list.columnTitle')}
            </Table.Th>
            {has('project') ? <Table.Th scope="col">{t('columns.project')}</Table.Th> : null}
            {has('assignee') ? <Table.Th scope="col">{tTask('list.columnAssignee')}</Table.Th> : null}
            {has('status') ? <Table.Th scope="col">{tTask('list.columnStatus')}</Table.Th> : null}
            {has('priority') ? (
              <Table.Th scope="col" aria-sort={ariaSort('priority')}>
                {tTask('list.columnPriority')}
              </Table.Th>
            ) : null}
            {has('dueDate') ? (
              <Table.Th scope="col" aria-sort={ariaSort('dueDate')}>
                {tTask('list.columnDue')}
              </Table.Th>
            ) : null}
            {has('overdueDays') ? <Table.Th scope="col">{t('columns.overdueDays')}</Table.Th> : null}
          </Table.Tr>
        </Table.Thead>
        <Table.Tbody>
          {tasks.map((task) => (
            <Table.Tr key={task.id}>
              <Table.Th scope="row" fw={500}>
                <Stack gap={2}>
                  <Anchor component={Link} to={taskPath(task.id)}>
                    {task.title}
                  </Anchor>
                  {task.parentTask ? (
                    <Group gap={4} wrap="nowrap">
                      <SubtaskIcon size={14} />
                      <Text size="xs">{tTask('parentLabel', { title: task.parentTask.title })}</Text>
                    </Group>
                  ) : null}
                </Stack>
              </Table.Th>
              {has('project') ? (
                <Table.Td>
                  <Anchor component={Link} to={projectPath(task.projectId)} size="sm">
                    {task.project.name}
                  </Anchor>
                </Table.Td>
              ) : null}
              {has('assignee') ? <Table.Td>{task.assignee?.displayName ?? tTask('unassigned')}</Table.Td> : null}
              {has('status') ? (
                <Table.Td>
                  <TaskStatusBadge status={task.status} />
                </Table.Td>
              ) : null}
              {has('priority') ? (
                <Table.Td>
                  <PriorityBadge priority={task.priority} />
                </Table.Td>
              ) : null}
              {has('dueDate') ? (
                <Table.Td>
                  <DueDate task={task} />
                </Table.Td>
              ) : null}
              {has('overdueDays') ? <Table.Td>{daysText(task.dueDate)}</Table.Td> : null}
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>
    </Table.ScrollContainer>
  );
}
