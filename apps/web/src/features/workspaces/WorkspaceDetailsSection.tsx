import { zodResolver } from '@hookform/resolvers/zod';
import { Button, Group, Stack, Text, Textarea, TextInput } from '@mantine/core';
import { useQueryClient } from '@tanstack/react-query';
import { type FormEvent, useMemo, useState } from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { isApiError } from '@/api/errors';
import { applyServerErrors } from '@/api/form-errors';
import { ConflictDialog } from '@/components/ConflictDialog';
import { ErrorAlert } from '@/components/ErrorAlert';
import { useTranslateMessage } from '@/i18n/messages';
import { type ChangedFields, changedFields, hasChanges } from '@/lib/edit-base';
import { LIMITS } from '@/lib/limits';
import { notifySuccess } from '@/lib/notify';
import { useEditBase } from '@/lib/use-edit-base';

import { refreshWorkspace, useUpdateWorkspace, type Workspace, workspaceKeys } from './api';
import { canEditDetails } from './permissions';
import { descriptionForRequest, workspaceDescriptionSchema, workspaceNameSchema } from './schemas';

const detailsSchema = z.object({
  name: workspaceNameSchema,
  description: workspaceDescriptionSchema,
});

type DetailsValues = z.infer<typeof detailsSchema>;

function formValues(workspace: Workspace): DetailsValues {
  return { name: workspace.name, description: workspace.description ?? '' };
}

/** Form values → request fields (an emptied description becomes `null`, which clears it). */
function toRequestChanges(changes: ChangedFields<DetailsValues>) {
  return {
    ...(changes.name === undefined ? {} : { name: changes.name }),
    ...(changes.description === undefined ? {} : { description: descriptionForRequest(changes.description) }),
  };
}

/** SCR-06 workspace name and description. */
export function WorkspaceDetailsSection({ workspace }: { workspace: Workspace }) {
  const { t } = useTranslation('workspace');

  if (!canEditDetails(workspace)) {
    return (
      <Stack gap="xs">
        {workspace.type === 'TEAM' ? (
          <>
            <Text fw={700}>{t('detail.description')}</Text>
            <Text style={{ whiteSpace: 'pre-wrap' }}>{workspace.description ?? t('detail.noDescription')}</Text>
            <Text size="sm" c="dimmed">
              {t('detail.readOnlyHint')}
            </Text>
          </>
        ) : (
          <Text>{t('detail.personalHint')}</Text>
        )}
      </Stack>
    );
  }
  return <WorkspaceDetailsForm workspace={workspace} />;
}

/**
 * Saved with the workspace `version` (D-009): when someone else saved first, the latest values are loaded and a
 * conflict dialog lets the user re-apply or discard their edit (AC-014). A 403 means my role changed meanwhile.
 */
function WorkspaceDetailsForm({ workspace }: { workspace: Workspace }) {
  const { t } = useTranslation('workspace');
  const { t: tCommon } = useTranslation();
  const queryClient = useQueryClient();
  const translate = useTranslateMessage();
  const update = useUpdateWorkspace(workspace.id);
  const [formError, setFormError] = useState<unknown>(null);
  const [conflictChanges, setConflictChanges] = useState<ChangedFields<DetailsValues> | null>(null);
  const form = useForm<DetailsValues>({ resolver: zodResolver(detailsSchema), defaultValues: formValues(workspace) });
  const { isDirty, errors } = form.formState;
  const server = useMemo(
    () => ({ version: workspace.version, values: { name: workspace.name, description: workspace.description ?? '' } }),
    [workspace.version, workspace.name, workspace.description],
  );
  const baseRef = useEditBase(server, isDirty, form.reset);

  const save = (version: number, changes: ChangedFields<DetailsValues>) => {
    setFormError(null);
    update.mutate(
      { version, ...toRequestChanges(changes) },
      {
        onSuccess: (saved) => {
          const values = formValues(saved);
          baseRef.current = { version: saved.version, values };
          form.reset(values);
          setConflictChanges(null);
          notifySuccess(t('detail.saved'));
        },
        onError: (error) => {
          if (isApiError(error, 'VERSION_CONFLICT')) {
            void queryClient
              .refetchQueries({ queryKey: workspaceKeys.detail(workspace.id), exact: true })
              .catch(() => undefined)
              .then(() => setConflictChanges(changes));
            return;
          }
          setConflictChanges(null);
          if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'RESOURCE_NOT_FOUND')) {
            // My role (or membership) changed since the page loaded: show what is true now.
            void refreshWorkspace(queryClient, workspace.id);
          }
          if (!applyServerErrors(error, form.setError, ['name', 'description'])) {
            setFormError(error);
          }
        },
      },
    );
  };

  const submitValues = (values: DetailsValues) => {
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
    const values = formValues(workspace);
    baseRef.current = { version: workspace.version, values };
    form.reset(values);
    setConflictChanges(null);
  };

  return (
    <>
      <form noValidate onSubmit={onSubmit}>
        <Stack gap="md">
          {formError ? <ErrorAlert error={formError} focusOnShow /> : null}
          <TextInput
            label={t('detail.name')}
            required
            error={translate(errors.name?.message)}
            {...form.register('name')}
          />
          <Textarea
            label={t('detail.description')}
            description={t('create.descriptionHint', LIMITS)}
            autosize
            minRows={2}
            maxRows={8}
            error={translate(errors.description?.message)}
            {...form.register('description')}
          />
          <Group>
            {/* Never disabled, so focus can return here from the conflict dialog; an unchanged form is not sent. */}
            <Button type="submit" loading={update.isPending}>
              {tCommon('actions.save')}
            </Button>
          </Group>
        </Stack>
      </form>
      <ConflictDialog
        opened={conflictChanges !== null}
        reapplying={update.isPending}
        onReapply={() => {
          if (conflictChanges) {
            save(workspace.version, conflictChanges);
          }
        }}
        onDiscard={discard}
        onClose={() => setConflictChanges(null)}
      />
    </>
  );
}
