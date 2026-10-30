import { Button, Group, Stack, Text } from '@mantine/core';
import { useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/errors';
import { ConfirmDialog } from '@/components/ConfirmDialog';
import { ArchiveIcon } from '@/components/icons';
import { useErrorText } from '@/components/use-error-text';
import { refreshProject } from '@/features/projects/api';
import { notifyError, notifySuccess } from '@/lib/notify';

import { type Task, taskKeys, useSetTaskArchived } from './api';

interface TaskArchiveControlsProps {
  task: Task;
}

/**
 * Archive and restore (MEMBER or above — D-013a; the caller hides this from viewers and in archived projects).
 * Archiving asks first and says that active subtasks go with it (D-018). Restoring a subtask whose parent is still
 * archived is not possible (409 `PARENT_ARCHIVED`), which the screen explains instead of offering the button.
 */
export function TaskArchiveControls({ task }: TaskArchiveControlsProps) {
  const { t } = useTranslation('task');
  const queryClient = useQueryClient();
  const errorText = useErrorText();
  const setArchived = useSetTaskArchived(task.id);
  const [confirming, setConfirming] = useState(false);
  // The task version the decision was based on (D-009); after a 409 the server's version.
  const [version, setVersion] = useState(task.version);
  const archiveButton = useRef<HTMLButtonElement>(null);
  const restoreButton = useRef<HTMLButtonElement>(null);
  // The button that was used disappears when the state flips; focus moves to its counterpart (NFR-083).
  const moveFocus = useRef(false);
  const activeSubtasks = task.subtasks.filter((subtask) => !subtask.archived).length;
  const parentArchived = task.parentTask?.archived ?? false;

  useEffect(() => {
    if (moveFocus.current) {
      moveFocus.current = false;
      (task.archived ? restoreButton : archiveButton).current?.focus();
    }
  }, [task.archived]);

  /** Reloads what may have changed when the server refused (a newer version, my role, the parent's state). */
  const reload = (error: unknown) => {
    if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'PROJECT_ARCHIVED')) {
      void refreshProject(queryClient, task.projectId);
    }
    return queryClient.invalidateQueries({ queryKey: taskKeys.detail(task.id) });
  };

  const restore = () => {
    moveFocus.current = true;
    setArchived.mutate(
      { archive: false, version: task.version },
      {
        onSuccess: () => notifySuccess(t('archive.restored')),
        onError: (error) => {
          moveFocus.current = false;
          void reload(error);
          notifyError(errorText(error).message);
        },
      },
    );
  };

  const archive = () => {
    moveFocus.current = true;
    return setArchived.mutateAsync({ archive: true, version }).then(
      () => {
        setConfirming(false);
        notifySuccess(t('archive.done'));
      },
      async (error: unknown) => {
        moveFocus.current = false;
        if (isApiError(error, 'VERSION_CONFLICT')) {
          // The dialog now says the task changed elsewhere; confirming again uses the server's version.
          setVersion(error.currentVersion ?? version);
        }
        await reload(error).catch(() => undefined);
        throw error;
      },
    );
  };

  return (
    <>
      {task.archived ? (
        <Stack gap={4} align="flex-start">
          <Button
            ref={restoreButton}
            variant="default"
            disabled={parentArchived}
            loading={setArchived.isPending}
            onClick={restore}
          >
            {t('archive.restore')}
          </Button>
          <Text size="sm">{parentArchived ? t('archive.restoreBlocked') : t('archive.restoreNote')}</Text>
        </Stack>
      ) : (
        <Group>
          <Button
            ref={archiveButton}
            variant="default"
            leftSection={<ArchiveIcon size={16} />}
            onClick={() => {
              setVersion(task.version);
              setConfirming(true);
            }}
          >
            {t('archive.action')}
          </Button>
        </Group>
      )}
      <ConfirmDialog
        opened={confirming}
        targetKey={task.id}
        title={t('archive.title')}
        confirmLabel={t('archive.submit')}
        danger
        onClose={() => setConfirming(false)}
        onConfirm={archive}
      >
        <Stack gap="xs">
          <Text fw={700}>{t('archive.confirm', { title: task.title })}</Text>
          <Text size="sm">{t('archive.description')}</Text>
          {activeSubtasks > 0 ? <Text size="sm">{t('archive.withSubtasks', { count: activeSubtasks })}</Text> : null}
        </Stack>
      </ConfirmDialog>
    </>
  );
}
