import { Anchor, Group, Stack, Table, Text } from '@mantine/core';
import { useMemo } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';

import { SubtaskIcon } from '@/components/icons';
import { useFormatters } from '@/features/account/use-formatters';
import type { CustomFieldDefinition } from '@/features/custom-fields/api';
import { customFieldValueText, type ValueFormat } from '@/features/custom-fields/display';
import { ArchivedBadge } from '@/features/projects/ProjectBadges';

import type { TaskListItem } from './api';
import { taskPath } from './paths';
import { DueDate, PriorityBadge, TaskStatusBadge } from './TaskBadges';
import type { ListSortField, SortKey } from './view-search';

interface TaskTableProps {
  tasks: readonly TaskListItem[];
  /** Names the table (`<caption>`). */
  caption: string;
  /** The list view's start date column (SCR-09). */
  withStartDate?: boolean;
  /** The list view's WBS code column (SCR-09 flat mode — D-132); archived tasks have none (`wbsCode` null). */
  withWbsCode?: boolean;
  /** Custom field columns (FR-086), in the fields' order. */
  fields?: readonly CustomFieldDefinition[];
  /** The order the rows are in; its first key marks its column (`aria-sort`). */
  sortKeys?: readonly SortKey[];
}

type Column = 'title' | 'status' | 'assignee' | 'priority' | 'startDate' | 'dueDate';

/** The sort fields shown as a column of their own. */
const SORTED_COLUMNS: Partial<Record<ListSortField, Column>> = {
  title: 'title',
  status: 'status',
  priority: 'priority',
  startDate: 'startDate',
  dueDate: 'dueDate',
};

/**
 * Tasks as a table (the project screen's list and SCR-09): the title links to the task (FR-085) and a subtask names its
 * parent (FR-081), status by name and type icon, assignee or "unassigned", priority with icon and text, due date with
 * the "overdue"/"due soon" labels (FR-262) — none of it by colour alone (NFR-084).
 */
export function TaskTable({
  tasks,
  caption,
  withStartDate = false,
  withWbsCode = false,
  fields = [],
  sortKeys = [],
}: TaskTableProps) {
  const { t } = useTranslation('task');
  const { t: tField } = useTranslation('customField');
  const formatters = useFormatters();
  const format = useMemo<ValueFormat>(
    () => ({
      date: formatters.date,
      dateTime: formatters.dateTime,
      number: formatters.number,
      yes: tField('display.yes'),
      no: tField('display.no'),
    }),
    [formatters, tField],
  );
  const [first] = sortKeys;
  const sortedColumn = first ? SORTED_COLUMNS[first.field] : undefined;
  const ariaSort = (column: Column) =>
    column === sortedColumn ? (first?.direction === 'desc' ? 'descending' : 'ascending') : undefined;

  return (
    <Table.ScrollContainer minWidth={withStartDate || fields.length > 0 ? 760 : 640}>
      <Table striped verticalSpacing="xs">
        <Table.Caption>{caption}</Table.Caption>
        <Table.Thead>
          <Table.Tr>
            {withWbsCode ? <Table.Th scope="col">{t('list.columnWbs')}</Table.Th> : null}
            <Table.Th scope="col" aria-sort={ariaSort('title')}>
              {t('list.columnTitle')}
            </Table.Th>
            <Table.Th scope="col" aria-sort={ariaSort('status')}>
              {t('list.columnStatus')}
            </Table.Th>
            <Table.Th scope="col">{t('list.columnAssignee')}</Table.Th>
            <Table.Th scope="col" aria-sort={ariaSort('priority')}>
              {t('list.columnPriority')}
            </Table.Th>
            {withStartDate ? (
              <Table.Th scope="col" aria-sort={ariaSort('startDate')}>
                {t('list.columnStart')}
              </Table.Th>
            ) : null}
            <Table.Th scope="col" aria-sort={ariaSort('dueDate')}>
              {t('list.columnDue')}
            </Table.Th>
            {fields.map((field) => (
              <Table.Th key={field.id} scope="col">
                {field.name}
              </Table.Th>
            ))}
          </Table.Tr>
        </Table.Thead>
        <Table.Tbody>
          {tasks.map((task) => (
            <Table.Tr key={task.id}>
              {withWbsCode ? <Table.Td style={{ whiteSpace: 'nowrap' }}>{task.wbsCode ?? t('emptyCell')}</Table.Td> : null}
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
              {withStartDate ? (
                <Table.Td>{task.startDate ? formatters.date(task.startDate) : t('noDate')}</Table.Td>
              ) : null}
              <Table.Td>
                <DueDate task={task} />
              </Table.Td>
              {fields.map((field) => {
                const value = task.customFieldValues.find((item) => item.fieldId === field.id);
                return (
                  <Table.Td key={field.id}>
                    <Text size="sm" lineClamp={3} style={{ whiteSpace: 'pre-wrap' }}>
                      {value ? customFieldValueText(value, field, format) : t('noDate')}
                    </Text>
                  </Table.Td>
                );
              })}
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>
    </Table.ScrollContainer>
  );
}
