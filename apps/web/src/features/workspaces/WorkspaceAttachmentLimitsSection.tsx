import { zodResolver } from '@hookform/resolvers/zod';
import { Button, Group, NativeSelect, Skeleton, Stack, Text, TextInput, VisuallyHidden } from '@mantine/core';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { type FormEvent, useMemo, useState } from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import type { z } from 'zod';

import { isApiError } from '@/api/errors';
import { applyServerErrors } from '@/api/form-errors';
import { ConflictDialog } from '@/components/ConflictDialog';
import { ErrorAlert } from '@/components/ErrorAlert';
import { useFormatters } from '@/features/account/use-formatters';
import {
  type AttachmentLimits,
  BYTES_PER_MB,
  limitToInput,
  parseWholeNumber,
  refreshAttachmentLimits,
  SIZE_UNITS,
  unitToBytes,
  workspaceAttachmentLimitsQuery,
} from '@/features/attachments/limits';
import { useTranslateMessage, validationMessage } from '@/i18n/messages';
import { notifySuccess } from '@/lib/notify';
import { useEditBase } from '@/lib/use-edit-base';

import { refreshWorkspace, type UpdateWorkspaceRequest, useUpdateWorkspace, type Workspace, workspaceKeys } from './api';
import { attachmentLimitsSchema } from './schemas';

type LimitValues = z.infer<ReturnType<typeof attachmentLimitsSchema>>;

/** The limit fields of `updateWorkspace` this form sends — only the changed ones (`null` clears a setting). */
type LimitChanges = Pick<UpdateWorkspaceRequest, 'attachmentMaxFileSizeBytes' | 'attachmentQuotaBytes'>;

const FORM_FIELDS = ['maxFileMb', 'quota'] as const;

/**
 * The stored settings as the form shows them: the file limit in MB, the quota in GB when it is a whole number of GB
 * and in MB otherwise (OQ1); a setting that is not there (`null` — the server value applies) as an empty input, the
 * quota's unit then GB.
 */
function formValues(workspace: Pick<Workspace, 'attachmentMaxFileSizeBytes' | 'attachmentQuotaBytes'>): LimitValues {
  const quota = limitToInput(workspace.attachmentQuotaBytes, 'GB');
  return {
    maxFileMb:
      workspace.attachmentMaxFileSizeBytes === null ? '' : String(workspace.attachmentMaxFileSizeBytes / BYTES_PER_MB),
    quota: quota.value,
    quotaUnit: quota.unit,
  };
}

/** Form values → the bytes they stand for (`null` for an empty input). Called on valid values only. */
function limitBytes(values: LimitValues): { file: number | null; quota: number | null } {
  const file = parseWholeNumber(values.maxFileMb);
  const quota = parseWholeNumber(values.quota);
  return {
    file: file === null ? null : unitToBytes(file, 'MB'),
    quota: quota === null ? null : unitToBytes(quota, values.quotaUnit),
  };
}

/** Only the limits whose bytes differ from the base are sent: `3072` MB for a stored 3 GB is not a change. */
function limitChanges(values: LimitValues, base: LimitValues): LimitChanges {
  const next = limitBytes(values);
  const before = limitBytes(base);
  return {
    ...(next.file === before.file ? {} : { attachmentMaxFileSizeBytes: next.file }),
    ...(next.quota === before.quota ? {} : { attachmentQuotaBytes: next.quota }),
  };
}

/**
 * SCR-06 attachment limits (D-149): what applies now and how much is used, and the workspace's own per-file limit and
 * quota. Rendered for OWNER/ADMIN only (`canEditAttachmentLimits` — members see no section and send no request, OQ4).
 * The values are read fresh from `getWorkspaceAttachmentLimits` (the server values bound the inputs).
 */
export function WorkspaceAttachmentLimitsSection({ workspace }: { workspace: Workspace }) {
  const { t } = useTranslation();
  const limits = useQuery(workspaceAttachmentLimitsQuery(workspace.id));

  if (limits.isPending) {
    return (
      <Stack gap="xs" role="status">
        <VisuallyHidden>{t('loading')}</VisuallyHidden>
        {[0, 1].map((index) => (
          <Skeleton key={index} height={36} aria-hidden="true" />
        ))}
      </Stack>
    );
  }
  if (!limits.data) {
    return <ErrorAlert error={limits.error} onRetry={() => void limits.refetch()} />;
  }
  return <WorkspaceAttachmentLimitsForm workspace={workspace} limits={limits.data} />;
}

/**
 * Saved with the workspace `version` like the details form (D-009) — the two forms share it: a conflict loads the
 * latest workspace and lets the user re-apply or discard (AC-014). 403/404 reload the workspace (my role changed). A
 * 422 `LIMIT_EXCEEDED` goes under the input it names, with a text naming every cause the server cannot tell apart.
 */
function WorkspaceAttachmentLimitsForm({ workspace, limits }: { workspace: Workspace; limits: AttachmentLimits }) {
  const { t } = useTranslation('workspace');
  const { t: tCommon } = useTranslation();
  const { fileSize } = useFormatters();
  const queryClient = useQueryClient();
  const translate = useTranslateMessage();
  const update = useUpdateWorkspace(workspace.id);
  const [formError, setFormError] = useState<unknown>(null);
  const [conflictChanges, setConflictChanges] = useState<LimitChanges | null>(null);
  const { version, attachmentMaxFileSizeBytes, attachmentQuotaBytes } = workspace;
  const schema = useMemo(
    () =>
      attachmentLimitsSchema(
        { serverMaxFileSizeBytes: limits.serverMaxFileSizeBytes, serverQuotaBytes: limits.serverQuotaBytes },
        // A stored value above a since-lowered server value stays allowed (it is not sent unchanged).
        { maxFileSizeBytes: attachmentMaxFileSizeBytes, quotaBytes: attachmentQuotaBytes },
      ),
    [limits.serverMaxFileSizeBytes, limits.serverQuotaBytes, attachmentMaxFileSizeBytes, attachmentQuotaBytes],
  );
  // The resolver follows the latest server and stored values: React Hook Form reads its options on every render.
  const form = useForm<LimitValues>({ resolver: zodResolver(schema), defaultValues: formValues(workspace) });
  const { isDirty, errors } = form.formState;
  const server = useMemo(
    () => ({ version, values: formValues({ attachmentMaxFileSizeBytes, attachmentQuotaBytes }) }),
    [version, attachmentMaxFileSizeBytes, attachmentQuotaBytes],
  );
  const baseRef = useEditBase(server, isDirty, form.reset);

  /** The 422 of a limit, under its input: the server says which field, the text names the possible causes. */
  const showLimitRefusal = (error: unknown): boolean => {
    if (!isApiError(error, 'LIMIT_EXCEEDED')) {
      return false;
    }
    const fields = new Set(error.fieldErrors.map((fieldError) => fieldError.field));
    const refused = [
      ...(fields.has('attachmentMaxFileSizeBytes')
        ? [{ field: 'maxFileMb' as const, message: validationMessage('attachmentFileLimitRefused') }]
        : []),
      ...(fields.has('attachmentQuotaBytes')
        ? [{ field: 'quota' as const, message: validationMessage('attachmentQuotaRefused') }]
        : []),
    ];
    refused.forEach(({ field, message }, index) =>
      form.setError(field, { type: 'server', message }, { shouldFocus: index === 0 }),
    );
    return refused.length > 0;
  };

  const save = (version: number, changes: LimitChanges) => {
    setFormError(null);
    update.mutate(
      { version, ...changes },
      {
        onSuccess: (saved) => {
          const values = formValues(saved);
          baseRef.current = { version: saved.version, values };
          form.reset(values);
          setConflictChanges(null);
          notifySuccess(t('limits.saved'));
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
          if (isApiError(error, 'LIMIT_EXCEEDED')) {
            // The server values may have changed: the hints and bounds are read again (the typed values stay).
            void refreshAttachmentLimits(queryClient);
          }
          const shown =
            showLimitRefusal(error) ||
            applyServerErrors(error, form.setError, FORM_FIELDS, {
              fields: { attachmentMaxFileSizeBytes: 'maxFileMb', attachmentQuotaBytes: 'quota' },
            });
          if (!shown) {
            setFormError(error);
          }
        },
      },
    );
  };

  const submitValues = (values: LimitValues) => {
    const changes = limitChanges(values, baseRef.current.values);
    if (Object.keys(changes).length === 0) {
      form.reset(baseRef.current.values);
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
          <Text size="sm">{t('limits.intro')}</Text>
          <Text size="sm">
            {t('limits.usage', { used: fileSize(limits.usedBytes), quota: fileSize(limits.quotaBytes) })}
          </Text>
          {formError ? <ErrorAlert error={formError} focusOnShow /> : null}
          <TextInput
            label={t('limits.fileLabel')}
            description={t('limits.fileHint', {
              server: fileSize(limits.serverMaxFileSizeBytes),
              effective: fileSize(limits.maxFileSizeBytes),
            })}
            inputMode="numeric"
            autoComplete="off"
            error={translate(errors.maxFileMb?.message, { max: fileSize(limits.serverMaxFileSizeBytes) })}
            {...form.register('maxFileMb')}
          />
          <Group align="flex-start" grow>
            <TextInput
              label={t('limits.quotaLabel')}
              description={t('limits.quotaHint', {
                server: fileSize(limits.serverQuotaBytes),
                effective: fileSize(limits.quotaBytes),
              })}
              inputMode="numeric"
              autoComplete="off"
              error={translate(errors.quota?.message, { max: fileSize(limits.serverQuotaBytes) })}
              {...form.register('quota')}
            />
            <NativeSelect
              label={t('limits.unitLabel')}
              description={t('limits.unitHint')}
              data={SIZE_UNITS.map((unit) => ({ value: unit, label: unit }))}
              {...form.register('quotaUnit')}
            />
          </Group>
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
