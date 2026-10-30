import { zodResolver } from '@hookform/resolvers/zod';
import { Button, Group, List, Modal, MultiSelect, Stack, Text } from '@mantine/core';
import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Controller, useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { isApiError } from '@/api/errors';
import { applyServerErrors } from '@/api/form-errors';
import { ConflictDialog } from '@/components/ConflictDialog';
import { ErrorAlert } from '@/components/ErrorAlert';
import { useErrorText } from '@/components/use-error-text';
import { type ProjectMember, projectKeys, refreshProject } from '@/features/projects/api';
import { useTranslateMessage } from '@/i18n/messages';
import { LIMITS } from '@/lib/limits';
import { notifyError, notifySuccess } from '@/lib/notify';

import { type Task, taskKeys, useReplaceTaskParticipants } from './api';
import { participantOptions } from './member-options';
import { participantIdsSchema } from './schemas';

const participantsFormSchema = z.object({ participantIds: participantIdsSchema });
type ParticipantsValues = z.infer<typeof participantsFormSchema>;

/** One opening of the editor: a fresh form started from the task as it was then, saved with that `version`. */
interface EditSession {
  key: number;
  version: number;
  participantIds: string[];
}

interface TaskParticipantsProps {
  task: Task;
  editable: boolean;
  members: readonly ProjectMember[];
}

/**
 * Participants of a task (D-020): any project member, at most 50. Being a participant grants no access. The whole
 * list is replaced at once (`PUT …/participants`, idempotent) with the task `version` seen when editing started; a
 * conflict (409) loads the latest task first and then offers to apply the edit again or drop it (FR-345).
 */
export function TaskParticipants({ task, editable, members }: TaskParticipantsProps) {
  const { t } = useTranslation('task');
  const { t: tCommon } = useTranslation();
  const queryClient = useQueryClient();
  const errorText = useErrorText();
  const replace = useReplaceTaskParticipants(task.id);
  const [opened, setOpened] = useState(false);
  const [session, setSession] = useState<EditSession | null>(null);
  const [dialogError, setDialogError] = useState<unknown>(null);
  const [conflict, setConflict] = useState<string[] | null>(null);

  const save = (participantIds: string[], version: number, placeAtField?: (error: unknown) => boolean) => {
    setDialogError(null);
    replace.mutate(
      { participantIds, version },
      {
        onSuccess: () => {
          setOpened(false);
          setConflict(null);
          notifySuccess(t('participants.saved'));
        },
        onError: (error) => {
          if (isApiError(error, 'VERSION_CONFLICT')) {
            setOpened(false);
            void queryClient
              .refetchQueries({ queryKey: taskKeys.detail(task.id), exact: true })
              .catch(() => undefined)
              .then(() => setConflict(participantIds));
            return;
          }
          setConflict(null);
          if (isApiError(error, 'PARTICIPANT_NOT_ALLOWED')) {
            void queryClient.invalidateQueries({ queryKey: projectKeys.members(task.projectId) });
          }
          if (isApiError(error, 'TASK_ARCHIVED')) {
            void queryClient.invalidateQueries({ queryKey: taskKeys.detail(task.id) });
          }
          if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'PROJECT_ARCHIVED')) {
            void refreshProject(queryClient, task.projectId);
          }
          if (placeAtField?.(error)) {
            return;
          }
          if (placeAtField) {
            setDialogError(error);
          } else {
            notifyError(errorText(error).message);
          }
        },
      },
    );
  };

  return (
    <Stack gap="sm">
      {task.participants.length === 0 ? (
        <Text size="sm">{t('participants.none')}</Text>
      ) : (
        <List size="sm" spacing={4}>
          {task.participants.map((participant) => (
            <List.Item key={participant.id}>{participant.displayName}</List.Item>
          ))}
        </List>
      )}
      {editable ? (
        <Group>
          <Button
            variant="default"
            onClick={() => {
              setDialogError(null);
              replace.reset();
              setSession({ key: Date.now(), version: task.version, participantIds: task.participantIds });
              setOpened(true);
            }}
          >
            {t('participants.edit')}
          </Button>
        </Group>
      ) : null}
      <Modal
        opened={opened}
        onClose={() => setOpened(false)}
        title={t('participants.dialogTitle')}
        closeButtonProps={{ 'aria-label': tCommon('actions.close') }}
      >
        {session ? (
          <ParticipantsForm
            key={session.key}
            initial={session.participantIds}
            options={participantOptions(members, task.participants)}
            pending={replace.isPending}
            error={dialogError}
            onCancel={() => setOpened(false)}
            onSubmit={(participantIds, placeAtField) => save(participantIds, session.version, placeAtField)}
          />
        ) : null}
      </Modal>
      <ConflictDialog
        opened={conflict !== null}
        reapplying={replace.isPending}
        onReapply={() => {
          if (conflict) {
            save(conflict, task.version);
          }
        }}
        onDiscard={() => setConflict(null)}
        onClose={() => setConflict(null)}
      />
    </Stack>
  );
}

interface ParticipantsFormProps {
  initial: string[];
  options: { value: string; label: string }[];
  pending: boolean;
  error: unknown;
  onCancel: () => void;
  /** `placeAtField` shows a server error under the input; it returns `true` when it did. */
  onSubmit: (participantIds: string[], placeAtField: (error: unknown) => boolean) => void;
}

function ParticipantsForm({ initial, options, pending, error, onCancel, onSubmit }: ParticipantsFormProps) {
  const { t } = useTranslation('task');
  const { t: tCommon } = useTranslation();
  const translate = useTranslateMessage();
  const form = useForm<ParticipantsValues>({
    resolver: zodResolver(participantsFormSchema),
    defaultValues: { participantIds: initial },
  });

  const submit = form.handleSubmit(({ participantIds }) =>
    onSubmit(participantIds, (serverError) =>
      applyServerErrors(serverError, form.setError, ['participantIds'], {
        codes: { PARTICIPANT_NOT_ALLOWED: 'participantIds' },
      }),
    ),
  );

  return (
    <form noValidate onSubmit={(event) => void submit(event)}>
      <Stack gap="md">
        {error ? <ErrorAlert error={error} focusOnShow /> : null}
        <Controller
          control={form.control}
          name="participantIds"
          render={({ field, fieldState }) => (
            <MultiSelect
              ref={field.ref}
              label={t('form.participants')}
              description={t('form.participantsHint', LIMITS)}
              data={options}
              value={field.value}
              onChange={field.onChange}
              onBlur={field.onBlur}
              searchable
              maxValues={LIMITS.taskParticipantsMax}
              nothingFoundMessage={t('form.nothingFound')}
              error={translate(fieldState.error?.message)}
              data-autofocus
            />
          )}
        />
        <Group justify="flex-end" gap="sm">
          <Button variant="default" onClick={onCancel}>
            {tCommon('actions.cancel')}
          </Button>
          <Button type="submit" loading={pending}>
            {tCommon('actions.save')}
          </Button>
        </Group>
      </Stack>
    </form>
  );
}
