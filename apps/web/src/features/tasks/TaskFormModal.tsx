import { zodResolver } from '@hookform/resolvers/zod';
import {
  Button,
  Group,
  Modal,
  MultiSelect,
  Select,
  SimpleGrid,
  Skeleton,
  Stack,
  Text,
  Textarea,
  TextInput,
  VisuallyHidden,
} from '@mantine/core';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo, useState } from 'react';
import { type Control, Controller, useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/errors';
import { applyServerErrors } from '@/api/form-errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { useSignedInUser } from '@/features/auth/session';
import { type CustomFieldDefinition, customFieldsQuery } from '@/features/custom-fields/api';
import { CustomFieldInputs } from '@/features/custom-fields/CustomFieldInputs';
import {
  activeDefinitions,
  createValueInputs,
  CUSTOM_FIELD_GROUP,
  customFieldErrorMapping,
  type CustomFieldsFormShape,
  definitionsOutdated,
} from '@/features/custom-fields/values';
import { projectKeys, projectMembersQuery, refreshProject, workflowStatusesQuery } from '@/features/projects/api';
import { useTranslateMessage } from '@/i18n/messages';
import { LIMITS } from '@/lib/limits';

import { type CreateTaskRequest, PRIORITIES, type Task, useCreateTask } from './api';
import { assigneeOptions, participantOptions } from './member-options';
import { CREATE_TASK_FIELDS, createTaskFormSchema, type CreateTaskFormValues } from './schemas';
import { useStatusName } from './status';

const EMPTY: CreateTaskFormValues = {
  title: '',
  description: '',
  statusId: '',
  assigneeId: '',
  participantIds: [],
  priority: 'NONE',
  startDate: '',
  dueDate: '',
  customFieldValues: {},
};

/**
 * Only what was filled in is sent; omitted fields take the contract defaults (default status, `NONE`, no dates). Custom
 * field values go along when there are any (FR-041, FR-170).
 */
function toCreateRequest(
  values: CreateTaskFormValues,
  parentTaskId: string | null,
  definitions: readonly CustomFieldDefinition[],
  timeZone: string,
): CreateTaskRequest {
  const customFieldValues = createValueInputs(definitions, values.customFieldValues, timeZone);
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
    ...(customFieldValues.length > 0 ? { customFieldValues } : {}),
  };
}

interface TaskFormModalProps {
  opened: boolean;
  onClose: () => void;
  projectId: string;
  /** Creating a child of this task (at any level up to 5 — D-128). The parent is fixed here; moving is the tree's. */
  parent?: { id: string; title: string } | null;
  onCreated: (task: Task) => void;
}

/**
 * Creates a task with everything it can start with (FR-041): title, description, status (the project's statuses by
 * their name in the UI language), assignee (MANAGER/MEMBER members only), participants (any member, at most 50),
 * priority, dates (start ≤ due) and the project's custom fields (FR-170) — "create" waits until their definitions are
 * loaded, since required ones must be filled. Server errors are shown next to the input they concern.
 */
export function TaskFormModal({ opened, onClose, projectId, parent = null, onCreated }: TaskFormModalProps) {
  const { t } = useTranslation('task');
  const { t: tCommon } = useTranslation();
  const queryClient = useQueryClient();
  const translate = useTranslateMessage();
  const statusName = useStatusName();
  const { timeZone } = useSignedInUser();
  const statuses = useQuery({ ...workflowStatusesQuery(projectId), enabled: opened });
  const members = useQuery({ ...projectMembersQuery(projectId), enabled: opened });
  const fields = useQuery({ ...customFieldsQuery(projectId), enabled: opened });
  const definitions = useMemo(() => activeDefinitions(fields.data ?? []), [fields.data]);
  const schema = useMemo(() => createTaskFormSchema(definitions, timeZone), [definitions, timeZone]);
  const create = useCreateTask(projectId);
  const [formError, setFormError] = useState<unknown>(null);
  const form = useForm<CreateTaskFormValues>({ resolver: zodResolver(schema), defaultValues: EMPTY });
  const { errors } = form.formState;
  const defaultStatusId = statuses.data?.find((status) => status.isDefault)?.id ?? null;

  const close = () => {
    form.reset(EMPTY);
    setFormError(null);
    create.reset();
    onClose();
  };

  const onSubmit = form.handleSubmit((values) => {
    if (!fields.isSuccess) {
      return;
    }
    setFormError(null);
    create.mutate(toCreateRequest(values, parent?.id ?? null, definitions, timeZone), {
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
        if (definitionsOutdated(error, definitions)) {
          // A field was added, archived or made required meanwhile: show the current set; the error stays (D-060).
          void queryClient.invalidateQueries({ queryKey: projectKeys.customFields(projectId) });
        }
        const custom = customFieldErrorMapping(definitions);
        const shownAtFields = applyServerErrors(error, form.setError, [...CREATE_TASK_FIELDS, ...custom.inputs], {
          codes: {
            INVALID_STATUS: 'statusId',
            ASSIGNEE_NOT_ALLOWED: 'assigneeId',
            PARTICIPANT_NOT_ALLOWED: 'participantIds',
            INVALID_SCHEDULE: 'dueDate',
          },
          ...custom.mapping,
        });
        if (!shownAtFields) {
          setFormError(error);
        }
      },
    });
  });

  const memberItems = members.data ?? [];
  const groupError = errors.root?.[CUSTOM_FIELD_GROUP]?.message;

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
              min={LIMITS.dateMin}
              max={LIMITS.dateMax}
              error={translate(errors.startDate?.message)}
              {...form.register('startDate')}
            />
            <TextInput
              type="date"
              label={t('form.dueDate')}
              min={LIMITS.dateMin}
              max={LIMITS.dateMax}
              error={translate(errors.dueDate?.message)}
              {...form.register('dueDate')}
            />
          </SimpleGrid>
          {fields.isPending ? (
            <Stack gap="xs" role="status">
              <VisuallyHidden>{t('form.customFieldsLoading')}</VisuallyHidden>
              <Skeleton height={36} aria-hidden="true" />
            </Stack>
          ) : fields.isError ? (
            <Stack gap="xs">
              <Text size="sm">{t('form.customFieldsFailed')}</Text>
              <ErrorAlert error={fields.error} onRetry={() => void fields.refetch()} />
            </Stack>
          ) : definitions.length > 0 ? (
            <CustomFieldInputs
              definitions={definitions}
              // The custom field inputs only touch `customFieldValues` (see CustomFieldInputs).
              control={form.control as unknown as Control<CustomFieldsFormShape>}
              members={memberItems}
              groupError={groupError}
            />
          ) : null}
          <Group justify="flex-end" gap="sm">
            <Button variant="default" onClick={close}>
              {tCommon('actions.cancel')}
            </Button>
            {/* Without the field definitions, required custom fields could not be filled in: wait for them. */}
            <Button type="submit" loading={create.isPending} disabled={!fields.isSuccess}>
              {t('form.submit')}
            </Button>
          </Group>
        </Stack>
      </form>
    </Modal>
  );
}
