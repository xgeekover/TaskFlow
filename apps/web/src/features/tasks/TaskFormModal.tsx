import { zodResolver } from '@hookform/resolvers/zod';
import { Button, Group, Modal, MultiSelect, Select, SimpleGrid, Stack, Text, Textarea, TextInput } from '@mantine/core';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Controller, useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/errors';
import { applyServerErrors } from '@/api/form-errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { projectKeys, projectMembersQuery, refreshProject, workflowStatusesQuery } from '@/features/projects/api';
import { useTranslateMessage } from '@/i18n/messages';
import { LIMITS } from '@/lib/limits';

import { type CreateTaskRequest, PRIORITIES, type Task, useCreateTask } from './api';
import { assigneeOptions, participantOptions } from './member-options';
import { CREATE_TASK_FIELDS, createTaskSchema, type CreateTaskValues } from './schemas';
import { useStatusName } from './status';

const EMPTY: CreateTaskValues = {
  title: '',
  description: '',
  statusId: '',
  assigneeId: '',
  participantIds: [],
  priority: 'NONE',
  startDate: '',
  dueDate: '',
};

/** Only what was filled in is sent; omitted fields take the contract defaults (default status, `NONE`, no dates). */
function toCreateRequest(values: CreateTaskValues, parentTaskId: string | null): CreateTaskRequest {
  return {
    title: values.title,
    ...(values.description.trim() === '' ? {} : { description: values.description }),
    ...(values.statusId ? { statusId: values.statusId } : {}),
    ...(values.assigneeId ? { assigneeId: values.assigneeId } : {}),
    ...(values.participantIds.length > 0 ? { participantIds: values.participantIds } : {}),
    priority: values.priority,
    ...(values.startDate ? { startDate: values.startDate } : {}),
    ...(values.dueDate ? { dueDate: values.dueDate } : {}),
    ...(parentTaskId ? { parentTaskId } : {}),
  };
}

interface TaskFormModalProps {
  opened: boolean;
  onClose: () => void;
  projectId: string;
  /** Creating a subtask of this task. The parent is fixed: subtasks cannot have subtasks (depth 1 — D-017). */
  parent?: { id: string; title: string } | null;
  onCreated: (task: Task) => void;
}

/**
 * Creates a task with everything Phase 3 offers (FR-041): title, description, status (the project's statuses by
 * their name in the UI language), assignee (MANAGER/MEMBER members only), participants (any member, at most 50),
 * priority and dates (start ≤ due). Server errors are shown next to the input they concern.
 */
export function TaskFormModal({ opened, onClose, projectId, parent = null, onCreated }: TaskFormModalProps) {
  const { t } = useTranslation('task');
  const { t: tCommon } = useTranslation();
  const queryClient = useQueryClient();
  const translate = useTranslateMessage();
  const statusName = useStatusName();
  const statuses = useQuery({ ...workflowStatusesQuery(projectId), enabled: opened });
  const members = useQuery({ ...projectMembersQuery(projectId), enabled: opened });
  const create = useCreateTask(projectId);
  const [formError, setFormError] = useState<unknown>(null);
  const form = useForm<CreateTaskValues>({ resolver: zodResolver(createTaskSchema), defaultValues: EMPTY });
  const { errors } = form.formState;
  const defaultStatusId = statuses.data?.find((status) => status.isDefault)?.id ?? null;

  const close = () => {
    form.reset(EMPTY);
    setFormError(null);
    create.reset();
    onClose();
  };

  const onSubmit = form.handleSubmit((values) => {
    setFormError(null);
    create.mutate(toCreateRequest(values, parent?.id ?? null), {
      onSuccess: (task) => {
        form.reset(EMPTY);
        onCreated(task);
      },
      onError: (error) => {
        if (isApiError(error, 'ASSIGNEE_NOT_ALLOWED') || isApiError(error, 'PARTICIPANT_NOT_ALLOWED')) {
          void queryClient.invalidateQueries({ queryKey: projectKeys.members(projectId) });
        }
        if (isApiError(error, 'INVALID_STATUS')) {
          void queryClient.invalidateQueries({ queryKey: projectKeys.statuses(projectId) });
        }
        if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'PROJECT_ARCHIVED')) {
          void refreshProject(queryClient, projectId);
        }
        const shownAtFields = applyServerErrors(error, form.setError, CREATE_TASK_FIELDS, {
          codes: {
            INVALID_STATUS: 'statusId',
            ASSIGNEE_NOT_ALLOWED: 'assigneeId',
            PARTICIPANT_NOT_ALLOWED: 'participantIds',
            INVALID_SCHEDULE: 'dueDate',
          },
        });
        if (!shownAtFields) {
          setFormError(error);
        }
      },
    });
  });

  const memberItems = members.data ?? [];

  return (
    <Modal
      opened={opened}
      onClose={close}
      size="lg"
      title={parent ? t('form.createSubtaskTitle') : t('form.createTitle')}
      closeButtonProps={{ 'aria-label': tCommon('actions.close') }}
    >
      <form noValidate onSubmit={(event) => void onSubmit(event)}>
        <Stack gap="md">
          {formError ? (
            <ErrorAlert
              error={formError}
              overrides={{ LIMIT_EXCEEDED: 'task:form.subtaskLimitExceeded' }}
              focusOnShow
            />
          ) : null}
          {parent ? <Text size="sm">{t('parentLabel', { title: parent.title })}</Text> : null}
          <TextInput
            label={t('form.title')}
            required
            data-autofocus
            error={translate(errors.title?.message)}
            {...form.register('title')}
          />
          <Textarea
            label={t('form.description')}
            description={t('form.descriptionHint', LIMITS)}
            autosize
            minRows={3}
            maxRows={10}
            error={translate(errors.description?.message)}
            {...form.register('description')}
          />
          {statuses.isError ? (
            <ErrorAlert error={statuses.error} onRetry={() => void statuses.refetch()} />
          ) : (
            <Controller
              control={form.control}
              name="statusId"
              render={({ field, fieldState }) => (
                <Select
                  ref={field.ref}
                  label={t('form.status')}
                  data={(statuses.data ?? []).map((status) => ({ value: status.id, label: statusName(status) }))}
                  // Untouched, the select shows the project's default status — and the request omits `statusId`,
                  // which means exactly that (contract `createTask`).
                  value={field.value || defaultStatusId}
                  onChange={(value) => field.onChange(value ?? '')}
                  onBlur={field.onBlur}
                  allowDeselect={false}
                  disabled={!statuses.data}
                  error={translate(fieldState.error?.message)}
                />
              )}
            />
          )}
          {members.isError ? <ErrorAlert error={members.error} onRetry={() => void members.refetch()} /> : null}
          <SimpleGrid cols={{ base: 1, sm: 2 }} spacing="md">
            <Controller
              control={form.control}
              name="assigneeId"
              render={({ field, fieldState }) => (
                <Select
                  ref={field.ref}
                  label={t('form.assignee')}
                  description={t('form.assigneeHint')}
                  placeholder={t('form.assigneeNone')}
                  data={assigneeOptions(memberItems, null)}
                  value={field.value || null}
                  onChange={(value) => field.onChange(value ?? '')}
                  onBlur={field.onBlur}
                  searchable
                  clearable
                  clearButtonProps={{ 'aria-label': tCommon('actions.clear') }}
                  nothingFoundMessage={t('form.nothingFound')}
                  disabled={!members.data}
                  error={translate(fieldState.error?.message)}
                />
              )}
            />
            <Controller
              control={form.control}
              name="priority"
              render={({ field }) => (
                <Select
                  ref={field.ref}
                  label={t('form.priority')}
                  data={PRIORITIES.map((priority) => ({ value: priority, label: t(`priority.${priority}`) }))}
                  value={field.value}
                  onChange={(value) => {
                    const next = PRIORITIES.find((priority) => priority === value);
                    if (next) {
                      field.onChange(next);
                    }
                  }}
                  onBlur={field.onBlur}
                  allowDeselect={false}
                />
              )}
            />
          </SimpleGrid>
          <Controller
            control={form.control}
            name="participantIds"
            render={({ field, fieldState }) => (
              <MultiSelect
                ref={field.ref}
                label={t('form.participants')}
                description={t('form.participantsHint', LIMITS)}
                data={participantOptions(memberItems, [])}
                value={field.value}
                onChange={field.onChange}
                onBlur={field.onBlur}
                searchable
                maxValues={LIMITS.taskParticipantsMax}
                nothingFoundMessage={t('form.nothingFound')}
                disabled={!members.data}
                error={translate(fieldState.error?.message)}
              />
            )}
          />
          <SimpleGrid cols={{ base: 1, sm: 2 }} spacing="md">
            <TextInput
              type="date"
              label={t('form.startDate')}
              error={translate(errors.startDate?.message)}
              {...form.register('startDate')}
            />
            <TextInput
              type="date"
              label={t('form.dueDate')}
              error={translate(errors.dueDate?.message)}
              {...form.register('dueDate')}
            />
          </SimpleGrid>
          <Group justify="flex-end" gap="sm">
            <Button variant="default" onClick={close}>
              {tCommon('actions.cancel')}
            </Button>
            <Button type="submit" loading={create.isPending}>
              {t('form.submit')}
            </Button>
          </Group>
        </Stack>
      </form>
    </Modal>
  );
}
