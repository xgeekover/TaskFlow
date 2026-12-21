import { zodResolver } from '@hookform/resolvers/zod';
import { Button, Group, Modal, Stack, Text, TextInput } from '@mantine/core';
import { useQueryClient } from '@tanstack/react-query';
import { useMemo, useState } from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { isApiError } from '@/api/errors';
import { applyServerErrors } from '@/api/form-errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { useFormatters } from '@/features/account/use-formatters';
import { BYTES_PER_MB, parseWholeNumber, unitToBytes } from '@/features/attachments/limits';
import { useTranslateMessage, validationMessage } from '@/i18n/messages';
import { notifySuccess } from '@/lib/notify';

import { type AdminProjectSummary, refreshAdminProjects, useUpdateAdminProjectAttachmentLimit } from './api';

const FORM_FIELDS = ['maxFileMb'] as const;

/** Server field → form field: the contract names the request property, the form has one input. */
const SERVER_FIELDS = { maxFileSizeBytes: 'maxFileMb' } as const;

/**
 * The override in whole MB (user decision OQ1 — the admin sets a per-file limit only, so there is no unit choice). An
 * empty input clears it. A typed value is a whole number of at least 1 whose bytes are at most the workspace's file
 * limit (`workspaceAttachmentMaxFileSizeBytes`, exactly the bound allowed — like the server). The value already stored
 * is never refused here: the server answers 200 without a change for it, even when the bound has fallen below it.
 */
function adminProjectLimitSchema(
  project: Pick<AdminProjectSummary, 'attachmentMaxFileSizeBytes' | 'workspaceAttachmentMaxFileSizeBytes'>,
) {
  return z.object({ maxFileMb: z.string() }).superRefine((values, ctx) => {
    const value = parseWholeNumber(values.maxFileMb);
    if (value === null) {
      return;
    }
    if (Number.isNaN(value) || value < 1) {
      ctx.addIssue({ code: 'custom', path: ['maxFileMb'], message: validationMessage('attachmentLimitWholeNumber') });
      return;
    }
    const bytes = unitToBytes(value, 'MB');
    if (bytes > project.workspaceAttachmentMaxFileSizeBytes && bytes !== project.attachmentMaxFileSizeBytes) {
      ctx.addIssue({
        code: 'custom',
        path: ['maxFileMb'],
        message: validationMessage('adminProjectLimitAboveWorkspace'),
      });
    }
  });
}

type LimitValues = z.infer<ReturnType<typeof adminProjectLimitSchema>>;

function formValues(project: Pick<AdminProjectSummary, 'attachmentMaxFileSizeBytes'>): LimitValues {
  const bytes = project.attachmentMaxFileSizeBytes;
  return { maxFileMb: bytes === null ? '' : String(bytes / BYTES_PER_MB) };
}

/** Valid form values → the request value (`null` clears the override). */
function requestBytes(values: LimitValues): number | null {
  const value = parseWholeNumber(values.maxFileMb);
  return value === null ? null : unitToBytes(value, 'MB');
}

interface AdminProjectLimitDialogProps {
  opened: boolean;
  /**
   * The row being edited, as the list shows it now: after a conflict or a refused value the list is read again, and the
   * dialog then saves with the new `version` and checks against the new workspace bound (the typed value stays).
   */
  project: AdminProjectSummary | null;
  onClose: () => void;
}

/**
 * The /admin per-project file limit (D-149, user decision OQ3 — one dialog per row). The modal stays mounted so focus
 * returns to the row's button when it closes; the form is keyed by the project, so another row is a fresh form.
 */
export function AdminProjectLimitDialog({ opened, project, onClose }: AdminProjectLimitDialogProps) {
  const { t } = useTranslation('admin');
  const { t: tCommon } = useTranslation();
  return (
    <Modal
      opened={opened}
      onClose={onClose}
      title={project ? t('limit.title', { name: project.name }) : ''}
      closeButtonProps={{ 'aria-label': tCommon('actions.close') }}
    >
      {project ? <AdminProjectLimitForm key={project.id} project={project} onClose={onClose} /> : null}
    </Modal>
  );
}

/**
 * Saved with the project `version` (D-009). 409 reads the list again and says the value was changed elsewhere; the
 * user saves again over the latest row. 422 `LIMIT_EXCEEDED` goes under the input and names the workspace bound (read
 * again — it may have fallen meanwhile). 404 means I am no longer an administrator, or the project is gone: the list is
 * read again, which shows the not-found panel (as the list does) or a list without that project.
 */
function AdminProjectLimitForm({ project, onClose }: { project: AdminProjectSummary; onClose: () => void }) {
  const { t } = useTranslation('admin');
  const { t: tCommon } = useTranslation();
  const { fileSize } = useFormatters();
  const translate = useTranslateMessage();
  const queryClient = useQueryClient();
  const update = useUpdateAdminProjectAttachmentLimit();
  const [formError, setFormError] = useState<unknown>(null);
  const { attachmentMaxFileSizeBytes, workspaceAttachmentMaxFileSizeBytes } = project;
  const schema = useMemo(
    () => adminProjectLimitSchema({ attachmentMaxFileSizeBytes, workspaceAttachmentMaxFileSizeBytes }),
    [attachmentMaxFileSizeBytes, workspaceAttachmentMaxFileSizeBytes],
  );
  // The resolver follows the latest row: React Hook Form reads its options on every render.
  const form = useForm<LimitValues>({ resolver: zodResolver(schema), defaultValues: formValues(project) });
  const { errors } = form.formState;
  const bound = fileSize(workspaceAttachmentMaxFileSizeBytes);

  const submit = form.handleSubmit((values) => {
    const maxFileSizeBytes = requestBytes(values);
    setFormError(null);
    if (maxFileSizeBytes === project.attachmentMaxFileSizeBytes) {
      // Nothing changed: the server would answer 200 without a change.
      onClose();
      return;
    }
    update.mutate(
      { projectId: project.id, version: project.version, maxFileSizeBytes },
      {
        onSuccess: () => {
          notifySuccess(t('limit.saved'));
          onClose();
        },
        onError: (error) => {
          if (isApiError(error, 'RESOURCE_NOT_FOUND')) {
            onClose();
            void refreshAdminProjects(queryClient);
            return;
          }
          if (isApiError(error, 'VERSION_CONFLICT') || isApiError(error, 'LIMIT_EXCEEDED')) {
            // The row (its version, its workspace bound) is read again; the typed value stays.
            void refreshAdminProjects(queryClient);
          }
          if (isApiError(error, 'LIMIT_EXCEEDED')) {
            form.setError(
              'maxFileMb',
              { type: 'server', message: validationMessage('adminProjectLimitRefused') },
              { shouldFocus: true },
            );
            return;
          }
          if (!applyServerErrors(error, form.setError, FORM_FIELDS, { fields: SERVER_FIELDS })) {
            setFormError(error);
          }
        },
      },
    );
  });

  return (
    <form noValidate onSubmit={(event) => void submit(event)}>
      <Stack gap="md">
        {formError ? (
          <ErrorAlert error={formError} overrides={{ VERSION_CONFLICT: 'admin:limit.conflict' }} focusOnShow />
        ) : null}
        <Text size="sm">{t('limit.intro')}</Text>
        <Text size="sm">
          {t('limit.current', {
            value:
              project.attachmentMaxFileSizeBytes === null
                ? t('projects.followsWorkspace')
                : fileSize(project.attachmentMaxFileSizeBytes),
            effective: fileSize(project.effectiveAttachmentMaxFileSizeBytes),
          })}
        </Text>
        <TextInput
          label={t('limit.fileLabel')}
          description={t('limit.fileHint', { bound })}
          inputMode="numeric"
          autoComplete="off"
          data-autofocus
          error={translate(errors.maxFileMb?.message, { max: bound })}
          {...form.register('maxFileMb')}
        />
        <Group justify="flex-end" gap="sm">
          <Button variant="default" onClick={onClose}>
            {tCommon('actions.cancel')}
          </Button>
          <Button type="submit" loading={update.isPending}>
            {tCommon('actions.save')}
          </Button>
        </Group>
      </Stack>
    </form>
  );
}
