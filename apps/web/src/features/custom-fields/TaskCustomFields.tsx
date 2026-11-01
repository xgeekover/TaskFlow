import { zodResolver } from '@hookform/resolvers/zod';
import { Anchor, Button, Group, Stack, Text } from '@mantine/core';
import { useQueryClient } from '@tanstack/react-query';
import { type FormEvent, useEffect, useMemo, useRef, useState } from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';
import { z } from 'zod';

import { isApiError } from '@/api/errors';
import { applyServerErrors } from '@/api/form-errors';
import { ConflictDialog } from '@/components/ConflictDialog';
import { ErrorAlert } from '@/components/ErrorAlert';
import { useSignedInUser } from '@/features/auth/session';
import { type Project, type ProjectMember, projectKeys, refreshProject } from '@/features/projects/api';
import { projectFieldSettingsPath } from '@/features/projects/paths';
import { canManageProject } from '@/features/projects/permissions';
import { type Task, taskKeys, type UserSummary, useUpdateTask } from '@/features/tasks/api';
import { type EditBase, sameValue } from '@/lib/edit-base';
import { notifySuccess } from '@/lib/notify';

import type { CustomFieldDefinition, CustomFieldValueInput } from './api';
import { CustomFieldInputs } from './CustomFieldInputs';
import {
  changedValueInputs,
  CUSTOM_FIELD_GROUP,
  customFieldErrorMapping,
  customFieldPath,
  type CustomFieldFormValues,
  type CustomFieldsFormShape,
  customFieldValuesSchema,
  definitionsOutdated,
  followServerFields,
  formValuesFor,
} from './values';

interface TaskCustomFieldsProps {
  task: Task;
  project: Project;
  /** The project's active fields in their order. */
  definitions: readonly CustomFieldDefinition[];
  members: readonly ProjectMember[];
  /** MEMBER or above, task and project not archived (D-018, D-013a). */
  editable: boolean;
}

/**
 * SCR-14 custom field area (FR-161): the project's active fields, each with an input of its type, apart from the basic
 * fields — archived fields are not shown (D-021). Saved on their own, with the task `version`, sending only the
 * changed values: the basic fields' save never sends them (D-021 — a field made required later does not block an
 * unrelated edit), this one always runs the server's required check. When the fields change meanwhile (one added,
 * archived or restored), the form stays: typed values and shown errors are kept, a new field starts from the task's
 * value (D-060).
 */
export function TaskCustomFields({ task, project, definitions, members, editable }: TaskCustomFieldsProps) {
  const { t } = useTranslation('customField');
  const queryClient = useQueryClient();
  const { timeZone } = useSignedInUser();
  const update = useUpdateTask(task.id);
  const [formError, setFormError] = useState<unknown>(null);
  const [conflict, setConflict] = useState<CustomFieldValueInput[] | null>(null);
  const schema = useMemo(
    () => z.object({ customFieldValues: customFieldValuesSchema(definitions, timeZone) }),
    [definitions, timeZone],
  );
  const server = useMemo<EditBase<CustomFieldFormValues>>(
    () => ({ version: task.version, values: formValuesFor(definitions, task.customFieldValues, timeZone) }),
    [task, definitions, timeZone],
  );
  const form = useForm<CustomFieldsFormShape>({
    resolver: zodResolver(schema),
    defaultValues: { customFieldValues: server.values },
  });
  const { errors } = form.formState;
  // The version and values the edit started from (D-009), following newer server data field by field.
  const baseRef = useRef(server);

  useEffect(() => {
    const { base, resets } = followServerFields(
      baseRef.current,
      server,
      (fieldKey) => !sameValue(form.getValues(customFieldPath(fieldKey)), baseRef.current.values[fieldKey]),
    );
    baseRef.current = base;
    for (const [fieldKey, value] of Object.entries(resets)) {
      // Not something the user typed: shown as the new starting point, not as a change; a shown error stays.
      form.resetField(customFieldPath(fieldKey), { defaultValue: value, keepError: true });
    }
  }, [server, form]);
  const storedFieldIds = useMemo(() => new Set(task.customFieldValues.map((value) => value.fieldId)), [task]);
  const currentUsers = useMemo(
    () =>
      task.customFieldValues.flatMap((value): UserSummary[] => (value.fieldType === 'USER' ? [value.user] : [])),
    [task],
  );

  const save = (version: number, customFieldValues: CustomFieldValueInput[]) => {
    setFormError(null);
    update.mutate(
      { version, customFieldValues },
      {
        onSuccess: (saved) => {
          const values = formValuesFor(definitions, saved.customFieldValues, timeZone);
          baseRef.current = { version: saved.version, values };
          form.reset({ customFieldValues: values });
          setConflict(null);
          notifySuccess(t('values.saved'));
        },
        onError: (error) => {
          if (isApiError(error, 'VERSION_CONFLICT')) {
            // Show the dialog only once the latest task is on screen (D-009).
            void queryClient
              .refetchQueries({ queryKey: taskKeys.detail(task.id), exact: true })
              .catch(() => undefined)
              .then(() => setConflict(customFieldValues));
            return;
          }
          setConflict(null);
          if (isApiError(error, 'TASK_ARCHIVED') || isApiError(error, 'PARENT_ARCHIVED')) {
            void queryClient.invalidateQueries({ queryKey: taskKeys.detail(task.id) });
          }
          if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'PROJECT_ARCHIVED')) {
            void refreshProject(queryClient, task.projectId);
          }
          if (isApiError(error, 'CUSTOM_FIELD_VALUE_INVALID')) {
            // A chosen person left the project meanwhile.
            void queryClient.invalidateQueries({ queryKey: projectKeys.members(task.projectId) });
          }
          if (definitionsOutdated(error, definitions)) {
            void queryClient.invalidateQueries({ queryKey: projectKeys.customFields(task.projectId) });
          }
          const custom = customFieldErrorMapping(definitions);
          if (!applyServerErrors(error, form.setError, custom.inputs, custom.mapping)) {
            setFormError(error);
          }
        },
      },
    );
  };

  const submitValues = ({ customFieldValues: values }: CustomFieldsFormShape) => {
    // An archived option the task already holds may stay in its value (D-062); one is never chosen anew, since the
    // inputs do not offer archived options.
    const inputs = changedValueInputs(definitions, values, baseRef.current.values, storedFieldIds, timeZone);
    if (inputs.length === 0) {
      form.reset({ customFieldValues: values });
      return;
    }
    save(baseRef.current.version, inputs);
  };

  const onSubmit = (event: FormEvent<HTMLFormElement>) => {
    void form.handleSubmit(submitValues)(event);
  };

  const discard = () => {
    const values = formValuesFor(definitions, task.customFieldValues, timeZone);
    baseRef.current = { version: task.version, values };
    form.reset({ customFieldValues: values });
    setConflict(null);
  };

  if (definitions.length === 0) {
    return (
      <Stack gap={4}>
        <Text size="sm">{t('values.none')}</Text>
        {canManageProject(project) ? (
          <Anchor component={Link} to={projectFieldSettingsPath(project.id)} size="sm">
            {t('values.manageLink')}
          </Anchor>
        ) : null}
      </Stack>
    );
  }

  return (
    <>
      <form noValidate onSubmit={onSubmit}>
        <Stack gap="md">
          {formError ? <ErrorAlert error={formError} focusOnShow /> : null}
          <CustomFieldInputs
            definitions={definitions}
            control={form.control}
            disabled={!editable}
            members={members}
            currentUsers={currentUsers}
            groupError={errors.root?.[CUSTOM_FIELD_GROUP]?.message}
            hideLegend
          />
          {editable ? (
            <Group>
              {/* Never disabled, so focus can return here from the conflict dialog (AC-348). The name differs from the
                  basic fields' "save" on purpose: both are on the page. */}
              <Button type="submit" loading={update.isPending}>
                {t('values.save')}
              </Button>
            </Group>
          ) : null}
        </Stack>
      </form>
      <ConflictDialog
        opened={conflict !== null}
        reapplying={update.isPending}
        onReapply={() => {
          if (conflict) {
            save(task.version, conflict);
          }
        }}
        onDiscard={discard}
        onClose={() => setConflict(null)}
      />
    </>
  );
}
