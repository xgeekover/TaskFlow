import { zodResolver } from '@hookform/resolvers/zod';
import { Button, ColorSwatch, Group, Modal, Stack, TextInput } from '@mantine/core';
import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useForm, useWatch } from 'react-hook-form';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/errors';
import { applyServerErrors } from '@/api/form-errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { type Project, refreshProject } from '@/features/projects/api';
import { useTranslateMessage } from '@/i18n/messages';

import {
  type CustomFieldDefinition,
  type CustomFieldOption,
  refreshCustomFields,
  type UpdateCustomFieldOptionRequest,
  useCreateCustomFieldOption,
  useUpdateCustomFieldOption,
} from './api';
import { optionFormSchema, type OptionFormValues } from './schemas';

/** What an option edit changes (the body of `updateCustomFieldOption` without its `version`). */
export type OptionChanges = Omit<UpdateCustomFieldOptionRequest, 'version'>;

interface OptionFormModalProps {
  opened: boolean;
  onClose: () => void;
  project: Project;
  field: CustomFieldDefinition;
  /** The option being edited, or `null` to add one at the end. */
  option: CustomFieldOption | null;
  sessionKey: number;
  onConflict: (optionId: string, changes: OptionChanges) => void;
  onSaved: (option: CustomFieldOption, created: boolean) => void;
}

/** Adding an option to a select field, or changing an option's label and colour (FR-165). */
export function OptionFormModal({
  opened,
  onClose,
  project,
  field,
  option,
  sessionKey,
  onConflict,
  onSaved,
}: OptionFormModalProps) {
  const { t } = useTranslation('customField');
  const { t: tCommon } = useTranslation();

  return (
    <Modal
      opened={opened}
      onClose={onClose}
      title={option ? t('options.editTitle') : t('options.addTitle', { name: field.name })}
      closeButtonProps={{ 'aria-label': tCommon('actions.close') }}
    >
      <OptionForm
        key={sessionKey}
        project={project}
        field={field}
        option={option}
        onCancel={onClose}
        onConflict={onConflict}
        onSaved={onSaved}
      />
    </Modal>
  );
}

interface OptionFormProps {
  project: Project;
  field: CustomFieldDefinition;
  option: CustomFieldOption | null;
  onCancel: () => void;
  onConflict: (optionId: string, changes: OptionChanges) => void;
  onSaved: (option: CustomFieldOption, created: boolean) => void;
}

function OptionForm({ project, field, option, onCancel, onConflict, onSaved }: OptionFormProps) {
  const { t } = useTranslation('customField');
  const { t: tWorkflow } = useTranslation('workflow');
  const { t: tCommon } = useTranslation();
  const queryClient = useQueryClient();
  const translate = useTranslateMessage();
  const create = useCreateCustomFieldOption(project.id);
  const update = useUpdateCustomFieldOption(project.id);
  const [formError, setFormError] = useState<unknown>(null);
  const [start] = useState(() => ({
    version: option?.version ?? 0,
    values: { label: option?.label ?? '', color: option?.color ?? '' },
  }));
  const form = useForm<OptionFormValues>({ resolver: zodResolver(optionFormSchema), defaultValues: start.values });
  const { errors } = form.formState;
  const color = useWatch({ control: form.control, name: 'color' });

  const handleError = (error: unknown, changes: OptionChanges | null) => {
    if (option && changes && isApiError(error, 'VERSION_CONFLICT')) {
      onConflict(option.id, changes);
      return;
    }
    if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'PROJECT_ARCHIVED')) {
      void refreshProject(queryClient, project.id);
    }
    if (isApiError(error, 'CUSTOM_FIELD_ARCHIVED') || isApiError(error, 'LIMIT_EXCEEDED')) {
      void refreshCustomFields(queryClient, project.id);
    }
    if (!applyServerErrors(error, form.setError, ['label', 'color'])) {
      setFormError(error);
    }
  };

  const onSubmit = form.handleSubmit((values) => {
    setFormError(null);
    if (option) {
      const changes: OptionChanges = {
        ...(values.label === start.values.label ? {} : { label: values.label }),
        ...(values.color === start.values.color ? {} : { color: values.color || null }),
      };
      if (Object.keys(changes).length === 0) {
        onCancel();
        return;
      }
      update.mutate(
        { optionId: option.id, body: { version: start.version, ...changes } },
        { onSuccess: (saved) => onSaved(saved, false), onError: (error) => handleError(error, changes) },
      );
      return;
    }
    create.mutate(
      { fieldId: field.id, body: { label: values.label, ...(values.color ? { color: values.color } : {}) } },
      { onSuccess: (saved) => onSaved(saved, true), onError: (error) => handleError(error, null) },
    );
  });

  const validColor = /^#[0-9a-fA-F]{6}$/.test(color.trim()) ? color.trim() : null;

  return (
    <form noValidate onSubmit={(event) => void onSubmit(event)}>
      <Stack gap="md">
        {formError ? (
          <ErrorAlert error={formError} overrides={{ LIMIT_EXCEEDED: 'customField:options.limitExceeded' }} focusOnShow />
        ) : null}
        <TextInput
          label={t('options.label')}
          required
          data-autofocus
          error={translate(errors.label?.message)}
          {...form.register('label')}
        />
        <TextInput
          label={tWorkflow('form.color')}
          description={tWorkflow('form.colorHint')}
          placeholder="#4263EB"
          autoComplete="off"
          leftSection={validColor ? <ColorSwatch color={validColor} size={16} aria-hidden="true" /> : null}
          error={translate(errors.color?.message)}
          {...form.register('color')}
        />
        <Group justify="flex-end" gap="sm">
          <Button variant="default" onClick={onCancel}>
            {tCommon('actions.cancel')}
          </Button>
          <Button type="submit" loading={create.isPending || update.isPending}>
            {option ? tCommon('actions.save') : t('options.addSubmit')}
          </Button>
        </Group>
      </Stack>
    </form>
  );
}
