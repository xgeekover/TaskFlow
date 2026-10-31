import { zodResolver } from '@hookform/resolvers/zod';
import { Button, Checkbox, ColorSwatch, Group, Modal, Select, SimpleGrid, Stack, Text, TextInput } from '@mantine/core';
import { useQueryClient } from '@tanstack/react-query';
import { type ChangeEvent, useState } from 'react';
import { Controller, useForm, useWatch } from 'react-hook-form';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/errors';
import { applyServerErrors } from '@/api/form-errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { type Project, refreshProject } from '@/features/projects/api';
import { useTranslateMessage } from '@/i18n/messages';
import { LIMITS } from '@/lib/limits';

import {
  canBeDefault,
  refreshWorkflow,
  STATUS_CATEGORIES,
  type UpdateWorkflowStatusRequest,
  useCreateWorkflowStatus,
  useUpdateWorkflowStatus,
  type WorkflowStatus,
} from './api';
import { STATUS_FORM_FIELDS, statusFormSchema, type StatusFormValues } from './schemas';

/** What an edit changes (the body of `updateWorkflowStatus` without its `version`). */
export type StatusChanges = Omit<UpdateWorkflowStatusRequest, 'version'>;

interface StatusFormModalProps {
  opened: boolean;
  onClose: () => void;
  project: Project;
  /** The status being edited, or `null` to add one. */
  status: WorkflowStatus | null;
  /** Every opening starts from a fresh form, made from the status as it was then. */
  sessionKey: number;
  /** The status changed elsewhere first (409): the changes to offer again on top of the latest version (D-009). */
  onConflict: (statusId: string, changes: StatusChanges) => void;
  onSaved: (status: WorkflowStatus, created: boolean) => void;
}

/** Adding (FR-145) or editing (names, colour) a workflow status. */
export function StatusFormModal({
  opened,
  onClose,
  project,
  status,
  sessionKey,
  onConflict,
  onSaved,
}: StatusFormModalProps) {
  const { t } = useTranslation('workflow');
  const { t: tCommon } = useTranslation();

  return (
    <Modal
      opened={opened}
      onClose={onClose}
      title={status ? t('form.editTitle') : t('form.createTitle')}
      closeButtonProps={{ 'aria-label': tCommon('actions.close') }}
    >
      <StatusForm
        key={sessionKey}
        project={project}
        status={status}
        onCancel={onClose}
        onConflict={onConflict}
        onSaved={onSaved}
      />
    </Modal>
  );
}

type NameField = 'nameKo' | 'nameEn';

interface StatusFormProps {
  project: Project;
  status: WorkflowStatus | null;
  onCancel: () => void;
  onConflict: (statusId: string, changes: StatusChanges) => void;
  onSaved: (status: WorkflowStatus, created: boolean) => void;
}

function initialValues(status: WorkflowStatus | null): StatusFormValues {
  return status
    ? {
        nameKo: status.nameKo,
        nameEn: status.nameEn,
        category: status.category,
        color: status.color ?? '',
        isDefault: status.isDefault,
      }
    : { nameKo: '', nameEn: '', category: 'NOT_STARTED', color: '', isDefault: false };
}

function StatusForm({ project, status, onCancel, onConflict, onSaved }: StatusFormProps) {
  const { t } = useTranslation('workflow');
  const { t: tTask } = useTranslation('task');
  const { t: tCommon } = useTranslation();
  const queryClient = useQueryClient();
  const translate = useTranslateMessage();
  const create = useCreateWorkflowStatus(project.id);
  const update = useUpdateWorkflowStatus(project.id);
  const [formError, setFormError] = useState<unknown>(null);
  // The edit started from this version and these values (D-009): a newer status is a conflict, not overwritten.
  const [start] = useState(() => ({ version: status?.version ?? 0, values: initialValues(status) }));
  const form = useForm<StatusFormValues>({ resolver: zodResolver(statusFormSchema), defaultValues: start.values });
  const { errors } = form.formState;
  const [category, color, nameKo, nameEn] = useWatch({
    control: form.control,
    name: ['category', 'color', 'nameKo', 'nameEn'],
  });
  // FR-145: a name typed in one language is copied to the other while that one is empty — a suggestion the user can
  // correct. The copy follows the typing until the other name is typed in itself.
  const [following, setFollowing] = useState<NameField | null>(null);

  const onNameTyped = (field: NameField, other: NameField, event: ChangeEvent<HTMLInputElement>) => {
    const leading = following === field ? null : following;
    if (leading === other || form.getValues(other).trim() === '') {
      form.setValue(other, event.target.value, { shouldDirty: true });
      setFollowing(other);
    } else {
      setFollowing(leading);
    }
  };
  const suggested = (field: NameField, value: string) => following === field && value.trim() !== '';

  const handleError = (error: unknown, changes: StatusChanges | null) => {
    if (status && changes && isApiError(error, 'VERSION_CONFLICT')) {
      onConflict(status.id, changes);
      return;
    }
    if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'PROJECT_ARCHIVED')) {
      void refreshProject(queryClient, project.id);
    }
    if (isApiError(error, 'STATUS_ARCHIVED') || isApiError(error, 'LIMIT_EXCEEDED')) {
      void refreshWorkflow(queryClient, project.id);
    }
    if (!applyServerErrors(error, form.setError, STATUS_FORM_FIELDS)) {
      setFormError(error);
    }
  };

  const onSubmit = form.handleSubmit((values) => {
    setFormError(null);
    if (status) {
      const before = start.values;
      const changes: StatusChanges = {
        ...(values.nameKo === before.nameKo ? {} : { nameKo: values.nameKo }),
        ...(values.nameEn === before.nameEn ? {} : { nameEn: values.nameEn }),
        ...(values.color === before.color ? {} : { color: values.color || null }),
      };
      if (Object.keys(changes).length === 0) {
        onCancel();
        return;
      }
      update.mutate(
        { statusId: status.id, body: { version: start.version, ...changes } },
        { onSuccess: (saved) => onSaved(saved, false), onError: (error) => handleError(error, changes) },
      );
      return;
    }
    create.mutate(
      {
        category: values.category,
        nameKo: values.nameKo,
        nameEn: values.nameEn,
        ...(values.color ? { color: values.color } : {}),
        ...(values.isDefault ? { isDefault: true } : {}),
      },
      { onSuccess: (saved) => onSaved(saved, true), onError: (error) => handleError(error, null) },
    );
  });

  const validColor = /^#[0-9a-fA-F]{6}$/.test(color.trim()) ? color.trim() : null;

  return (
    <form noValidate onSubmit={(event) => void onSubmit(event)}>
      <Stack gap="md">
        {formError ? (
          <ErrorAlert error={formError} overrides={{ LIMIT_EXCEEDED: 'workflow:form.limitExceeded' }} focusOnShow />
        ) : null}
        <SimpleGrid cols={{ base: 1, sm: 2 }} spacing="md">
          <TextInput
            label={t('form.nameKo')}
            required
            data-autofocus
            lang="ko"
            description={suggested('nameKo', nameKo) ? t('form.suggestedFromEn') : undefined}
            error={translate(errors.nameKo?.message)}
            {...form.register('nameKo', {
              onChange: (event: ChangeEvent<HTMLInputElement>) => onNameTyped('nameKo', 'nameEn', event),
            })}
          />
          <TextInput
            label={t('form.nameEn')}
            required
            lang="en"
            description={suggested('nameEn', nameEn) ? t('form.suggestedFromKo') : undefined}
            error={translate(errors.nameEn?.message)}
            {...form.register('nameEn', {
              onChange: (event: ChangeEvent<HTMLInputElement>) => onNameTyped('nameEn', 'nameKo', event),
            })}
          />
        </SimpleGrid>
        <Text size="sm">{t('form.namesHint', LIMITS)}</Text>
        {status ? (
          <Text size="sm">
            {t('form.categoryFixed', { category: tTask(`category.${status.category}`) })}
          </Text>
        ) : (
          <Controller
            control={form.control}
            name="category"
            render={({ field, fieldState }) => (
              <Select
                ref={field.ref}
                label={t('form.category')}
                description={t('form.categoryHint')}
                data={STATUS_CATEGORIES.map((value) => ({ value, label: tTask(`category.${value}`) }))}
                value={field.value}
                onChange={(value) => {
                  const next = STATUS_CATEGORIES.find((item) => item === value);
                  if (next) {
                    field.onChange(next);
                    if (!canBeDefault(next)) {
                      form.setValue('isDefault', false);
                    }
                  }
                }}
                onBlur={field.onBlur}
                allowDeselect={false}
                error={translate(fieldState.error?.message)}
              />
            )}
          />
        )}
        <TextInput
          label={t('form.color')}
          description={t('form.colorHint')}
          placeholder="#4263EB"
          autoComplete="off"
          leftSection={validColor ? <ColorSwatch color={validColor} size={16} aria-hidden="true" /> : null}
          error={translate(errors.color?.message)}
          {...form.register('color')}
        />
        {status ? null : (
          <Controller
            control={form.control}
            name="isDefault"
            render={({ field, fieldState }) => (
              <Checkbox
                ref={field.ref}
                label={t('form.isDefault')}
                description={canBeDefault(category) ? t('form.isDefaultHint') : t('form.isDefaultNotAllowed')}
                checked={field.value}
                onChange={(event) => field.onChange(event.currentTarget.checked)}
                onBlur={field.onBlur}
                disabled={!canBeDefault(category)}
                error={translate(fieldState.error?.message)}
                aria-invalid={fieldState.error ? true : undefined}
              />
            )}
          />
        )}
        <Group justify="flex-end" gap="sm">
          <Button variant="default" onClick={onCancel}>
            {tCommon('actions.cancel')}
          </Button>
          <Button type="submit" loading={create.isPending || update.isPending}>
            {status ? tCommon('actions.save') : t('form.createSubmit')}
          </Button>
        </Group>
      </Stack>
    </form>
  );
}
