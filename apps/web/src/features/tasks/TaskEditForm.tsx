import { zodResolver } from '@hookform/resolvers/zod';
import { Button, Group, Select, SimpleGrid, Stack, Textarea, TextInput } from '@mantine/core';
import { useQueryClient } from '@tanstack/react-query';
import { type FormEvent, useMemo, useState } from 'react';
import { Controller, useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/errors';
import { applyServerErrors } from '@/api/form-errors';
import { ConflictDialog } from '@/components/ConflictDialog';
import { ErrorAlert } from '@/components/ErrorAlert';
import { type ProjectMember, projectKeys, refreshProject, type WorkflowStatus } from '@/features/projects/api';
import type { WorkflowTransitionConfig } from '@/features/workflow/api';
import { allowedTargets } from '@/features/workflow/transitions';
import { useTranslateMessage } from '@/i18n/messages';
import { type ChangedFields, changedFields, hasChanges } from '@/lib/edit-base';
import { blankToNull } from '@/lib/form-values';
import { LIMITS } from '@/lib/limits';
import { notifySuccess } from '@/lib/notify';
import { useEditBase } from '@/lib/use-edit-base';

import { PRIORITIES, type Task, taskKeys, type UpdateTaskRequest, useUpdateTask } from './api';
import { assigneeOptions } from './member-options';
import { EDIT_TASK_FIELDS, editTaskSchema, type EditTaskValues } from './schemas';
import { useStatusName } from './status';

function formValues(task: Task): EditTaskValues {
  return {
    title: task.title,
    description: task.description ?? '',
    statusId: task.statusId,
    assigneeId: task.assigneeId ?? '',
    priority: task.priority,
    startDate: task.startDate ?? '',
    dueDate: task.dueDate ?? '',
  };
}

/**
 * Changed form fields → PATCH fields: an emptied description, assignee or date is sent as `null` (clears it). A summary
 * task's dates are never sent — they come from its children and the server refuses them even unchanged (422
 * `SCHEDULE_DERIVED`, D-129).
 */
function toUpdateRequest(
  version: number,
  changes: ChangedFields<EditTaskValues>,
  summary: boolean,
): UpdateTaskRequest {
  return {
    version,
    ...(changes.title === undefined ? {} : { title: changes.title }),
    ...(changes.description === undefined ? {} : { description: blankToNull(changes.description) }),
    ...(changes.statusId === undefined ? {} : { statusId: changes.statusId }),
    ...(changes.assigneeId === undefined ? {} : { assigneeId: changes.assigneeId || null }),
    ...(changes.priority === undefined ? {} : { priority: changes.priority }),
    ...(summary || changes.startDate === undefined ? {} : { startDate: changes.startDate || null }),
    ...(summary || changes.dueDate === undefined ? {} : { dueDate: changes.dueDate || null }),
  };
}

interface TaskEditFormProps {
  task: Task;
  /** MEMBER or above, task and project not archived. Otherwise every control is disabled and there is no save. */
  editable: boolean;
  statuses: readonly WorkflowStatus[];
  members: readonly ProjectMember[];
  /**
   * The project's transition rules, when loaded. While they are enforced, only the statuses allowed from the task's
   * saved status are offered (D-015, FR-148); the server still decides (422 `TRANSITION_NOT_ALLOWED`).
   */
  transitions?: WorkflowTransitionConfig;
}

/**
 * SCR-14 basic fields. Saved with the task `version`, sending only what changed (D-009, FR-044). When someone else
 * saved first (409), the latest task is loaded and the conflict dialog offers to apply my changes on top of it or to
 * discard them (FR-345, AC-348) — nothing is saved before the choice.
 */
export function TaskEditForm({ task, editable, statuses, members, transitions }: TaskEditFormProps) {
  const { t } = useTranslation('task');
  const { t: tCommon } = useTranslation();
  const queryClient = useQueryClient();
  const translate = useTranslateMessage();
  const statusName = useStatusName();
  const update = useUpdateTask(task.id);
  const [formError, setFormError] = useState<unknown>(null);
  const [conflictChanges, setConflictChanges] = useState<ChangedFields<EditTaskValues> | null>(null);
  const form = useForm<EditTaskValues>({ resolver: zodResolver(editTaskSchema), defaultValues: formValues(task) });
  const { isDirty, errors } = form.formState;
  const server = useMemo(() => ({ version: task.version, values: formValues(task) }), [task]);
  const baseRef = useEditBase(server, isDirty, form.reset);
  // A summary task (it has active children): its dates are derived, shown read-only and never sent (D-129).
  const summary = task.subtaskCount > 0;

  const allowed = useMemo(() => allowedTargets(transitions, task.statusId), [transitions, task.statusId]);
  const statusOptions = useMemo(() => {
    const options = statuses.map((status) => ({
      value: status.id,
      label: statusName(status),
      disabled: allowed !== null && status.id !== task.statusId && !allowed.has(status.id),
    }));
    // The current status may be archived meanwhile (Phase 4); it must still be shown.
    if (!options.some((option) => option.value === task.statusId)) {
      options.unshift({
        value: task.statusId,
        label: t('form.statusArchived', { name: statusName(task.status) }),
        disabled: false,
      });
    }
    return options;
  }, [statuses, statusName, task.statusId, task.status, t, allowed]);

  const save = (version: number, changes: ChangedFields<EditTaskValues>) => {
    setFormError(null);
    update.mutate(toUpdateRequest(version, changes, summary), {
      onSuccess: (saved) => {
        const values = formValues(saved);
        baseRef.current = { version: saved.version, values };
        form.reset(values);
        setConflictChanges(null);
        notifySuccess(t('detail.saved'));
      },
      onError: (error) => {
        if (isApiError(error, 'VERSION_CONFLICT')) {
          // Show the dialog only once the latest task is on screen (D-009).
          void queryClient
            .refetchQueries({ queryKey: taskKeys.detail(task.id), exact: true })
            .catch(() => undefined)
            .then(() => setConflictChanges(changes));
          return;
        }
        setConflictChanges(null);
        if (
          isApiError(error, 'TASK_ARCHIVED') ||
          isApiError(error, 'PARENT_ARCHIVED') ||
          isApiError(error, 'SCHEDULE_DERIVED')
        ) {
          void queryClient.invalidateQueries({ queryKey: taskKeys.detail(task.id) });
        }
        if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'PROJECT_ARCHIVED')) {
          // My role or the project changed since the page loaded: show what is true now.
          void refreshProject(queryClient, task.projectId);
        }
        if (isApiError(error, 'ASSIGNEE_NOT_ALLOWED')) {
          void queryClient.invalidateQueries({ queryKey: projectKeys.members(task.projectId) });
        }
        if (isApiError(error, 'INVALID_STATUS')) {
          void queryClient.invalidateQueries({ queryKey: projectKeys.statuses(task.projectId) });
        }
        if (isApiError(error, 'TRANSITION_NOT_ALLOWED')) {
          // The rules changed since they were loaded: offer what is allowed now.
          void queryClient.invalidateQueries({ queryKey: projectKeys.transitions(task.projectId) });
        }
        const shownAtFields = applyServerErrors(error, form.setError, EDIT_TASK_FIELDS, {
          codes: {
            INVALID_STATUS: 'statusId',
            TRANSITION_NOT_ALLOWED: 'statusId',
            ASSIGNEE_NOT_ALLOWED: 'assigneeId',
            INVALID_SCHEDULE: 'dueDate',
            SCHEDULE_DERIVED: 'startDate',
          },
        });
        if (!shownAtFields) {
          setFormError(error);
        }
      },
    });
  };

  const submitValues = (values: EditTaskValues) => {
    const changes = changedFields(values, baseRef.current.values);
    if (!hasChanges(changes)) {
      form.reset(values);
      return;
    }
    save(baseRef.current.version, changes);
  };

  const onSubmit = (event: FormEvent<HTMLFormElement>) => {
    void form.handleSubmit(submitValues)(event);
  };

  const discard = () => {
    const values = formValues(task);
    baseRef.current = { version: task.version, values };
    form.reset(values);
    setConflictChanges(null);
  };

  const disabled = !editable;

  return (
    <>
      <form noValidate onSubmit={onSubmit}>
        <Stack gap="md">
          {formError ? <ErrorAlert error={formError} focusOnShow /> : null}
          <TextInput
            label={t('form.title')}
            required
            disabled={disabled}
            error={translate(errors.title?.message)}
            {...form.register('title')}
          />
          <Textarea
            label={t('form.description')}
            description={editable ? t('form.descriptionHint', LIMITS) : undefined}
            autosize
            minRows={3}
            maxRows={14}
            disabled={disabled}
            error={translate(errors.description?.message)}
            {...form.register('description')}
          />
          <SimpleGrid cols={{ base: 1, sm: 2 }} spacing="md">
            <Controller
              control={form.control}
              name="statusId"
              render={({ field, fieldState }) => (
                <Select
                  ref={field.ref}
                  label={t('form.status')}
                  description={
                    editable && allowed !== null
                      ? t('form.statusTransitionsHint', { name: statusName(task.status) })
                      : undefined
                  }
                  data={statusOptions}
                  value={field.value}
                  onChange={(value) => {
                    if (value) {
                      field.onChange(value);
                    }
                  }}
                  onBlur={field.onBlur}
                  allowDeselect={false}
                  disabled={disabled}
                  error={translate(fieldState.error?.message)}
                />
              )}
            />
            <Controller
              control={form.control}
              name="assigneeId"
              render={({ field, fieldState }) => (
                <Select
                  ref={field.ref}
                  label={t('form.assignee')}
                  description={editable ? t('form.assigneeHint') : undefined}
                  placeholder={t('form.assigneeNone')}
                  data={assigneeOptions(members, task.assignee)}
                  value={field.value || null}
                  onChange={(value) => field.onChange(value ?? '')}
                  onBlur={field.onBlur}
                  searchable
                  clearable
                  clearButtonProps={{ 'aria-label': tCommon('actions.clear') }}
                  nothingFoundMessage={t('form.nothingFound')}
                  disabled={disabled}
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
                  disabled={disabled}
                />
              )}
            />
          </SimpleGrid>
          <SimpleGrid cols={{ base: 1, sm: 2 }} spacing="md">
            <TextInput
              type="date"
              label={t('form.startDate')}
              description={summary ? t('form.scheduleDerived') : undefined}
              min={LIMITS.dateMin}
              max={LIMITS.dateMax}
              disabled={disabled}
              readOnly={summary}
              error={translate(errors.startDate?.message)}
              {...form.register('startDate')}
            />
            <TextInput
              type="date"
              label={t('form.dueDate')}
              description={summary ? t('form.scheduleDerived') : undefined}
              min={LIMITS.dateMin}
              max={LIMITS.dateMax}
              disabled={disabled}
              readOnly={summary}
              error={translate(errors.dueDate?.message)}
              {...form.register('dueDate')}
            />
          </SimpleGrid>
          {editable ? (
            <Group>
              {/* Never disabled, so focus can return here from the conflict dialog (AC-348); an unchanged form is
                  not sent. */}
              <Button type="submit" loading={update.isPending}>
                {tCommon('actions.save')}
              </Button>
            </Group>
          ) : null}
        </Stack>
      </form>
      <ConflictDialog
        opened={conflictChanges !== null}
        reapplying={update.isPending}
        onReapply={() => {
          if (conflictChanges) {
            save(task.version, conflictChanges);
          }
        }}
        onDiscard={discard}
        onClose={() => setConflictChanges(null)}
      />
    </>
  );
}
