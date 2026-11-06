import { Group, Progress, Stack, Table, Text, Title } from '@mantine/core';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useId } from 'react';
import { useTranslation } from 'react-i18next';

import { ApiError } from '@/api/errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { useFormatters } from '@/features/account/use-formatters';
import { refreshProject, type TaskCounts } from '@/features/projects/api';
import { ProgressValue, ProjectProgress } from '@/features/projects/ProjectBadges';
import { TaskStatusBadge } from '@/features/tasks/TaskBadges';

import { type AssigneeTaskCounts, projectDashboardQuery, type StatusTaskCount } from './api';
import { RefreshFailedNote, SectionSkeleton } from './LoadStates';

/** The `TaskCounts` numbers in the contract's order: done and cancelled apart (D-015, AC-144). */
const COUNT_FIELDS = ['total', 'notStarted', 'inProgress', 'done', 'cancelled', 'overdue', 'dueSoon'] as const;

/**
 * The task numbers of a project's overview (SCR-08, FR-243) from its project dashboard: progress and counts by category,
 * tasks by status (every active status in board order, zero included) and by assignee (unassigned last) — one answer,
 * so the parts always add up (D-081), each number exactly as the server counted it (TS-07). Polled like the other
 * dashboards; a 404 means access was lost meanwhile, so the project itself is asked again (and shown as inaccessible).
 */
export function ProjectTaskStats({ projectId }: { projectId: string }) {
  const { t } = useTranslation('dashboard');
  const queryClient = useQueryClient();
  const dashboard = useQuery(projectDashboardQuery(projectId));
  const lostAccess = dashboard.error instanceof ApiError && dashboard.error.status === 404;

  useEffect(() => {
    if (lostAccess) {
      void refreshProject(queryClient, projectId);
    }
  }, [lostAccess, queryClient, projectId]);

  if (dashboard.isPending) {
    return <SectionSkeleton rows={3} />;
  }
  if (!dashboard.data) {
    return <ErrorAlert error={dashboard.error} onRetry={() => void dashboard.refetch()} />;
  }
  const { taskCounts, byStatus, byAssignee } = dashboard.data;
  return (
    <>
      <Stack gap={4}>
        {/* A name of its own: the task section below is "Tasks" in English, and two headings must not share one. */}
        <Title order={3} size="h5">
          {t('project.countsTitle')}
        </Title>
        <ProjectProgress progress={taskCounts.progress} />
        <CountList counts={taskCounts} />
      </Stack>
      <StatusBreakdown byStatus={byStatus} total={taskCounts.total} />
      <AssigneeBreakdown byAssignee={byAssignee} />
      {dashboard.isRefetchError ? <RefreshFailedNote onRetry={() => void dashboard.refetch()} /> : null}
    </>
  );
}

function CountList({ counts }: { counts: TaskCounts }) {
  const { t } = useTranslation('project');
  const { number } = useFormatters();
  return (
    <Group component="ul" gap="md" m={0} p={0} style={{ listStyle: 'none' }}>
      {COUNT_FIELDS.map((field) => (
        <li key={field}>
          <Text size="sm" span>
            {t(`counts.${field}`)}{' '}
          </Text>
          <Text size="sm" fw={700} span>
            {number(counts[field])}
          </Text>
        </li>
      ))}
    </Group>
  );
}

/**
 * By status, in the server's order (board order). The bar only pictures each count's share of all tasks — it is hidden
 * from assistive technology, and the count written next to it is the number.
 */
function StatusBreakdown({ byStatus, total }: { byStatus: readonly StatusTaskCount[]; total: number }) {
  const { t } = useTranslation('dashboard');
  const headingId = useId();
  return (
    <Stack gap={4}>
      <Title order={3} size="h5" id={headingId}>
        {t('project.byStatusTitle')}
      </Title>
      <Stack component="ul" gap="xs" m={0} p={0} style={{ listStyle: 'none' }} aria-labelledby={headingId} maw={480}>
        {byStatus.map(({ status, count }) => (
          <li key={status.id}>
            <Group gap="sm" justify="space-between" wrap="nowrap">
              <TaskStatusBadge status={status} />
              <Text size="sm" fw={700}>
                {t('project.statusCount', { count })}
              </Text>
            </Group>
            <Progress value={total > 0 ? (count / total) * 100 : 0} size="sm" mt={4} aria-hidden="true" />
          </li>
        ))}
      </Stack>
    </Stack>
  );
}

/** By assignee, in the server's order: display name, then the unassigned tasks last (contract `byAssignee`). */
function AssigneeBreakdown({ byAssignee }: { byAssignee: readonly AssigneeTaskCounts[] }) {
  const { t } = useTranslation('dashboard');
  const { t: tProject } = useTranslation('project');
  const { t: tTask } = useTranslation('task');
  const { number } = useFormatters();
  return (
    <Stack gap={4}>
      <Title order={3} size="h5">
        {t('project.byAssigneeTitle')}
      </Title>
      {byAssignee.length === 0 ? (
        <Text size="sm">{t('project.noTasks')}</Text>
      ) : (
        <Table.ScrollContainer minWidth={760}>
          <Table striped verticalSpacing="xs">
            <Table.Caption>{t('project.byAssigneeCaption')}</Table.Caption>
            <Table.Thead>
              <Table.Tr>
                <Table.Th scope="col">{tTask('list.columnAssignee')}</Table.Th>
                {COUNT_FIELDS.map((field) => (
                  <Table.Th key={field} scope="col">
                    {tProject(`counts.${field}`)}
                  </Table.Th>
                ))}
                <Table.Th scope="col">{tProject('progress.label')}</Table.Th>
              </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {byAssignee.map(({ assignee, taskCounts }) => (
                <Table.Tr key={assignee?.id ?? 'unassigned'}>
                  <Table.Th scope="row" fw={500}>
                    {assignee?.displayName ?? tTask('unassigned')}
                  </Table.Th>
                  {COUNT_FIELDS.map((field) => (
                    <Table.Td key={field}>{number(taskCounts[field])}</Table.Td>
                  ))}
                  <Table.Td>
                    <ProgressValue progress={taskCounts.progress} />
                  </Table.Td>
                </Table.Tr>
              ))}
            </Table.Tbody>
          </Table>
        </Table.ScrollContainer>
      )}
    </Stack>
  );
}
