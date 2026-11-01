import { Skeleton, Stack, Text, VisuallyHidden } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';

import { ErrorAlert } from '@/components/ErrorAlert';
import type { Project } from '@/features/projects/api';
import type { Task } from '@/features/tasks/api';
import { LIMITS } from '@/lib/limits';

import { attachmentsQuery } from './api';
import { AttachmentListing } from './AttachmentListing';
import { AttachmentUploader } from './AttachmentUploader';
import { canUploadTaskAttachment } from './permissions';

export const TASK_ATTACHMENTS_ID = 'task-attachments';

interface TaskAttachmentsProps {
  task: Task;
  project: Project;
}

/**
 * The task's attachment section (SCR-15): what may be uploaded, "Attach files" for members and managers (a viewer sees
 * none — they attach to their own comments instead), and every file of the task and its comments, newest first.
 */
export function TaskAttachments({ task, project }: TaskAttachmentsProps) {
  const { t } = useTranslation('attachment');
  const { t: tCommon } = useTranslation();
  const attachments = useQuery(attachmentsQuery(task.id));
  const items = attachments.data ?? [];
  const full = items.length >= LIMITS.taskAttachmentsMax;

  return (
    <Stack gap="md">
      <Text size="sm">{t('rules', LIMITS)}</Text>
      {canUploadTaskAttachment(project, task) ? (
        full ? (
          <Text size="sm">{t('upload.taskLimitReached', LIMITS)}</Text>
        ) : (
          <AttachmentUploader
            id={`${TASK_ATTACHMENTS_ID}-upload`}
            target={{ kind: 'task', taskId: task.id }}
            projectId={project.id}
            label={t('upload.button')}
          />
        )
      ) : (
        <Text size="sm">
          {project.archived
            ? t('upload.projectArchivedHint')
            : task.archived
              ? t('upload.taskArchivedHint')
              : t('upload.viewerHint')}
        </Text>
      )}
      {attachments.isPending ? (
        <Stack gap="xs" role="status">
          <VisuallyHidden>{tCommon('loading')}</VisuallyHidden>
          {[0, 1].map((index) => (
            <Skeleton key={index} height={28} aria-hidden="true" />
          ))}
        </Stack>
      ) : attachments.isError ? (
        <ErrorAlert error={attachments.error} onRetry={() => void attachments.refetch()} />
      ) : items.length === 0 ? (
        <Text size="sm">{t('empty')}</Text>
      ) : (
        <>
          <Text size="sm">{t('count', { count: items.length })}</Text>
          <AttachmentListing
            attachments={items}
            task={task}
            project={project}
            variant="table"
            label={t('table.caption')}
            idPrefix={TASK_ATTACHMENTS_ID}
            fallbackFocusId={`${TASK_ATTACHMENTS_ID}-heading`}
          />
        </>
      )}
    </Stack>
  );
}
