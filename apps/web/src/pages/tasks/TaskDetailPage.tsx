import { Alert, Anchor, Group, Skeleton, Stack, Text, Title, VisuallyHidden } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useParams } from 'react-router';

import { ApiError } from '@/api/errors';
import { ContentLoader } from '@/components/ContentLoader';
import { ErrorAlert } from '@/components/ErrorAlert';
import { ArchiveIcon, InfoIcon, LockIcon } from '@/components/icons';
import { InaccessiblePanel } from '@/components/InaccessiblePanel';
import { PageBreadcrumbs } from '@/components/PageBreadcrumbs';
import { Section } from '@/components/Section';
import { useFormatters } from '@/features/account/use-formatters';
import { TASK_ATTACHMENTS_ID, TaskAttachments } from '@/features/attachments/TaskAttachments';
import { customFieldsQuery } from '@/features/custom-fields/api';
import { TaskDependencies } from '@/features/dependencies/TaskDependencies';
import { TaskMilestone } from '@/features/milestones/TaskMilestone';
import { TaskCustomFields } from '@/features/custom-fields/TaskCustomFields';
import { activeDefinitions } from '@/features/custom-fields/values';
import { type Project, projectMembersQuery, projectQuery, workflowStatusesQuery } from '@/features/projects/api';
import { projectPath } from '@/features/projects/paths';
import { canWriteTasks } from '@/features/projects/permissions';
import { ArchivedBadge } from '@/features/projects/ProjectBadges';
import { type Task, taskQuery } from '@/features/tasks/api';
import { taskPath } from '@/features/tasks/paths';
import { TaskArchiveControls } from '@/features/tasks/TaskArchiveControls';
import { PriorityBadge, TaskStatusBadge } from '@/features/tasks/TaskBadges';
import { TaskEditForm } from '@/features/tasks/TaskEditForm';
import { TaskParticipants } from '@/features/tasks/TaskParticipants';
import { TaskSubtasks } from '@/features/tasks/TaskSubtasks';
import { workflowTransitionsQuery } from '@/features/workflow/api';
import { workspaceProjectsPath } from '@/features/workspaces/current-workspace';
import { workspaceDisplayName } from '@/features/workspaces/permissions';
import { usePageTitle } from '@/lib/use-page-title';

import { TaskDiscussion } from './TaskDiscussion';

function isNotFound(error: unknown): boolean {
  return error instanceof ApiError && error.status === 404;
}

/**
 * SCR-14 task details and editing. A task I cannot read is 404 and looks exactly like one that does not exist
 * (D-010, AC-344). Another task id is another page: everything below is keyed by it, so no form or dialog carries
 * over from the previous task.
 */
export function TaskDetailPage() {
  const { taskId = '' } = useParams();
  return <TaskPage key={taskId} taskId={taskId} />;
}

function TaskPage({ taskId }: { taskId: string }) {
  const task = useQuery(taskQuery(taskId));

  if (isNotFound(task.error)) {
    return <InaccessiblePanel />;
  }
  if (task.isPending) {
    return <ContentLoader />;
  }
  if (!task.data) {
    return <ErrorAlert error={task.error} onRetry={() => void task.refetch()} />;
  }
  return <TaskInProject task={task.data} />;
}

/** The task's project gives my role and whether it is archived — both decide what can be edited. */
function TaskInProject({ task }: { task: Task }) {
  const project = useQuery(projectQuery(task.projectId));

  if (isNotFound(project.error)) {
    return <InaccessiblePanel />;
  }
  if (project.isPending) {
    return <ContentLoader />;
  }
  if (!project.data) {
    return <ErrorAlert error={project.error} onRetry={() => void project.refetch()} />;
  }
  return <TaskDetail task={task} project={project.data} />;
}

function TaskDetail({ task, project }: { task: Task; project: Project }) {
  const { t } = useTranslation('task');
  const { t: tWorkspace } = useTranslation('workspace');
  const { t: tMilestone } = useTranslation('milestone');
  const { t: tDependency } = useTranslation('dependency');
  const { t: tAttachment } = useTranslation('attachment');
  const { t: tCommon } = useTranslation();
  const { dateTime } = useFormatters();
  usePageTitle(task.title);
  const statuses = useQuery(workflowStatusesQuery(project.id));
  const members = useQuery(projectMembersQuery(project.id));
  const fields = useQuery(customFieldsQuery(project.id));
  const definitions = useMemo(() => activeDefinitions(fields.data ?? []), [fields.data]);
  // MEMBER or above in a project that is not archived (D-013a); the task itself must not be archived to be edited.
  const writable = canWriteTasks(project);
  const editable = writable && !task.archived;
  const choicesReady = statuses.isSuccess && members.isSuccess;
  // Only someone who may change the status needs the rules that limit the choice (D-015).
  const transitions = useQuery({ ...workflowTransitionsQuery(project.id), enabled: editable });

  return (
    <Stack gap="lg" maw={1000}>
      <PageBreadcrumbs
        label={t('detail.breadcrumbs')}
        items={[
          {
            label: workspaceDisplayName(project.workspace, tWorkspace),
            to: workspaceProjectsPath(project.workspaceId),
          },
          { label: project.name, to: projectPath(project.id) },
          ...(task.parentTask ? [{ label: task.parentTask.title, to: taskPath(task.parentTask.id) }] : []),
          { label: task.title },
        ]}
      />
      <Stack gap="xs">
        <Title order={1}>{task.title}</Title>
        <Group gap="sm" wrap="wrap">
          <TaskStatusBadge status={task.status} />
          <PriorityBadge priority={task.priority} />
          {task.archived ? <ArchivedBadge label={t('archivedBadge')} /> : null}
        </Group>
        {task.parentTask ? (
          <Group gap={6} wrap="wrap">
            <Text size="sm" fw={700}>
              {t('form.parent')}
            </Text>
            <Anchor component={Link} to={taskPath(task.parentTask.id)} size="sm">
              {task.parentTask.title}
            </Anchor>
            {task.parentTask.archived ? <ArchivedBadge label={t('archivedBadge')} /> : null}
          </Group>
        ) : null}
      </Stack>

      {project.archived ? (
        <Alert color="gray" variant="light" icon={<LockIcon />}>
          <Text size="sm">{t('detail.projectArchivedBanner')}</Text>
        </Alert>
      ) : null}
      {task.archived ? (
        <Alert color="gray" variant="light" icon={<ArchiveIcon />}>
          <Stack gap={4}>
            <Text size="sm" fw={700}>
              {t('detail.archivedBanner')}
            </Text>
            {task.archivedBy && task.archivedAt ? (
              <Text size="sm">
                {t('detail.archivedBy', { name: task.archivedBy.displayName, time: dateTime(task.archivedAt) })}
              </Text>
            ) : null}
            {task.archivedViaParent ? <Text size="sm">{t('detail.archivedViaParent')}</Text> : null}
          </Stack>
        </Alert>
      ) : null}
      {!project.archived && project.myRole === 'VIEWER' ? (
        <Alert color="gray" variant="light" icon={<InfoIcon />}>
          <Text size="sm">{t('detail.readOnlyViewer')}</Text>
        </Alert>
      ) : null}
      {writable ? <TaskArchiveControls task={task} /> : null}

      <Section id="task-info" title={t('detail.infoTitle')}>
        {statuses.isError || members.isError ? (
          <ErrorAlert
            error={statuses.error ?? members.error}
            onRetry={() => {
              void statuses.refetch();
              void members.refetch();
            }}
          />
        ) : null}
        {statuses.isPending || members.isPending ? (
          <Stack gap="sm" role="status">
            <VisuallyHidden>{tCommon('loading')}</VisuallyHidden>
            {[0, 1, 2].map((index) => (
              <Skeleton key={index} height={36} aria-hidden="true" />
            ))}
          </Stack>
        ) : (
          <TaskEditForm
            task={task}
            // Without the status and member lists the choices would be incomplete: show, but do not edit.
            editable={editable && choicesReady}
            statuses={statuses.data ?? []}
            members={members.data ?? []}
            transitions={transitions.data}
          />
        )}
      </Section>

      <Section id="task-custom-fields" title={t('detail.customFieldsTitle')}>
        {fields.isError ? <ErrorAlert error={fields.error} onRetry={() => void fields.refetch()} /> : null}
        {fields.isPending || members.isPending ? (
          <Stack gap="sm" role="status">
            <VisuallyHidden>{tCommon('loading')}</VisuallyHidden>
            {[0, 1].map((index) => (
              <Skeleton key={index} height={36} aria-hidden="true" />
            ))}
          </Stack>
        ) : fields.isSuccess ? (
          <TaskCustomFields
            task={task}
            project={project}
            definitions={definitions}
            members={members.data ?? []}
            // USER fields offer the project's members: without them the choice would be incomplete.
            editable={editable && members.isSuccess}
          />
        ) : null}
      </Section>

      <Section id="task-participants" title={t('participants.title')}>
        <TaskParticipants task={task} editable={editable && members.isSuccess} members={members.data ?? []} />
      </Section>

      <Section id="task-milestone" title={tMilestone('task.title')}>
        <TaskMilestone task={task} editable={editable} />
      </Section>

      {task.parentTaskId === null ? (
        <Section id="task-subtasks" title={t('subtasks.title')}>
          <TaskSubtasks task={task} canAdd={editable} />
        </Section>
      ) : (
        <Text size="sm">{t('subtasks.depthNote')}</Text>
      )}

      <Section id="task-dependencies" title={tDependency('title')}>
        <TaskDependencies task={task} editable={editable} />
      </Section>

      <Section id={TASK_ATTACHMENTS_ID} title={tAttachment('title')}>
        <TaskAttachments task={task} project={project} />
      </Section>

      <TaskDiscussion task={task} project={project} />

      <Stack gap={2}>
        <Text size="sm">
          {t('detail.createdBy', { name: task.createdBy.displayName, time: dateTime(task.createdAt) })}
        </Text>
        <Text size="sm">{t('detail.updatedAt', { time: dateTime(task.updatedAt) })}</Text>
        {task.completedAt ? (
          <Text size="sm">{t('detail.completedAt', { time: dateTime(task.completedAt) })}</Text>
        ) : null}
      </Stack>
    </Stack>
  );
}
