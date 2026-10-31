import { zodResolver } from '@hookform/resolvers/zod';
import { Button, Checkbox, Code, Group, Modal, Select, Stack, Text, TextInput } from '@mantine/core';
import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Controller, useFieldArray, useForm, useWatch } from 'react-hook-form';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/errors';
import { applyServerErrors } from '@/api/form-errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { type Project, refreshProject } from '@/features/projects/api';
import { useTranslateMessage } from '@/i18n/messages';
import { LIMITS } from '@/lib/limits';

import {
  CUSTOM_FIELD_TYPES,
  type CreateCustomFieldRequest,
  type CustomFieldDefinition,
  type CustomFieldSettingsInput,
  type CustomFieldType,
  hasOptions,
  refreshCustomFields,
  type UpdateCustomFieldRequest,
  useCreateCustomField,
  useUpdateCustomField,
} from './api';
import { FIELD_FORM_FIELDS, fieldFormSchema, type FieldFormValues } from './schemas';

/** What an edit changes (the body of `updateCustomField` without its `version`). */
export type FieldChanges = Omit<UpdateCustomFieldRequest, 'version'>;

/** The form path of an initial option's label (the server says `options[0].label`). */
function optionLabelPath(index: number): `options.${number}.label` {
  return `options.${index}.label`;
}

const DECIMAL_PLACES = Array.from({ length: LIMITS.customFieldDecimalPlacesMax + 1 }, (_, index) => String(index));

function initialValues(field: CustomFieldDefinition | null): FieldFormValues {
  return {
    fieldKey: field?.fieldKey ?? '',
    name: field?.name ?? '',
    fieldType: field?.fieldType ?? 'TEXT',
    required: field?.required ?? false,
    multiline: field?.settings.multiline ?? false,
    decimalPlaces:
      field?.settings.decimalPlaces === null || field?.settings.decimalPlaces === undefined
        ? ''
        : String(field.settings.decimalPlaces),
    options: [],
  };
}

/** The settings a type takes (contract `CustomFieldSettingsInput` — any other key is refused). */
function settingsOf(values: FieldFormValues): CustomFieldSettingsInput | undefined {
  if (values.fieldType === 'TEXT') {
    return { multiline: values.multiline };
  }
  if (values.fieldType === 'NUMBER') {
    return { decimalPlaces: values.decimalPlaces === '' ? null : Number(values.decimalPlaces) };
  }
  return undefined;
}

function toCreateRequest(values: FieldFormValues): CreateCustomFieldRequest {
  const settings = settingsOf(values);
  const options = hasOptions(values.fieldType) ? values.options.map((option) => ({ label: option.label.trim() })) : [];
  return {
    fieldKey: values.fieldKey,
    name: values.name,
    fieldType: values.fieldType,
    required: values.required,
    ...(settings ? { settings } : {}),
    ...(options.length > 0 ? { options } : {}),
  };
}

function changesOf(values: FieldFormValues, before: FieldFormValues): FieldChanges {
  const settings = settingsOf(values);
  const settingsChanged =
    (values.fieldType === 'TEXT' && values.multiline !== before.multiline) ||
    (values.fieldType === 'NUMBER' && values.decimalPlaces !== before.decimalPlaces);
  return {
    ...(values.name === before.name ? {} : { name: values.name }),
    ...(values.required === before.required ? {} : { required: values.required }),
    ...(settingsChanged && settings ? { settings } : {}),
  };
}

interface FieldFormModalProps {
  opened: boolean;
  onClose: () => void;
  project: Project;
  /** The field being edited, or `null` to add one. */
  field: CustomFieldDefinition | null;
  /** Every opening starts from a fresh form, made from the field as it was then. */
  sessionKey: number;
  /** The field changed elsewhere first (409): the changes to offer again on top of the latest version (D-009). */
  onConflict: (fieldId: string, changes: FieldChanges) => void;
  onSaved: (field: CustomFieldDefinition, created: boolean) => void;
}

/** SCR-13 adding (FR-163) or editing (FR-164 — name, required, settings) a custom field. */
export function FieldFormModal({ opened, onClose, project, field, sessionKey, onConflict, onSaved }: FieldFormModalProps) {
  const { t } = useTranslation('customField');
  const { t: tCommon } = useTranslation();

  return (
    <Modal
      opened={opened}
      onClose={onClose}
      size="lg"
      title={field ? t('form.editTitle') : t('form.createTitle')}
      closeButtonProps={{ 'aria-label': tCommon('actions.close') }}
    >
      <FieldForm
        key={sessionKey}
        project={project}
        field={field}
        onCancel={onClose}
        onConflict={onConflict}
        onSaved={onSaved}
      />
    </Modal>
  );
}

interface FieldFormProps {
  project: Project;
  field: CustomFieldDefinition | null;
  onCancel: () => void;
  onConflict: (fieldId: string, changes: FieldChanges) => void;
  onSaved: (field: CustomFieldDefinition, created: boolean) => void;
}

function FieldForm({ project, field, onCancel, onConflict, onSaved }: FieldFormProps) {
  const { t } = useTranslation('customField');
  const { t: tCommon } = useTranslation();
  const queryClient = useQueryClient();
  const translate = useTranslateMessage();
  const create = useCreateCustomField(project.id);
  const update = useUpdateCustomField(project.id);
  const [formError, setFormError] = useState<unknown>(null);
  // The edit started from this version and these values (D-009).
  const [start] = useState(() => ({ version: field?.version ?? 0, values: initialValues(field) }));
  const form = useForm<FieldFormValues>({ resolver: zodResolver(fieldFormSchema), defaultValues: start.values });
  const { errors } = form.formState;
  const options = useFieldArray({ control: form.control, name: 'options' });
  const fieldType = useWatch({ control: form.control, name: 'fieldType' });

  const handleError = (error: unknown, changes: FieldChanges | null) => {
    if (field && changes && isApiError(error, 'VERSION_CONFLICT')) {
      onConflict(field.id, changes);
      return;
    }
    if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'PROJECT_ARCHIVED')) {
      void refreshProject(queryClient, project.id);
    }
    if (
      isApiError(error, 'CUSTOM_FIELD_ARCHIVED') ||
      isApiError(error, 'CUSTOM_FIELD_TYPE_MISMATCH') ||
      isApiError(error, 'LIMIT_EXCEEDED')
    ) {
      void refreshCustomFields(queryClient, project.id);
    }
    const shown = applyServerErrors(error, form.setError, FIELD_FORM_FIELDS, {
      codes: { CUSTOM_FIELD_KEY_DUPLICATE: 'fieldKey' },
      fields: {
        'settings.multiline': 'multiline',
        'settings.decimalPlaces': 'decimalPlaces',
        ...Object.fromEntries(options.fields.map((_, index) => [`options[${index}].label`, optionLabelPath(index)])),
      },
    });
    if (!shown) {
      setFormError(error);
    }
  };

  const onSubmit = form.handleSubmit((values) => {
    setFormError(null);
    if (field) {
      const changes = changesOf(values, start.values);
      if (Object.keys(changes).length === 0) {
        onCancel();
        return;
      }
      update.mutate(
        { fieldId: field.id, body: { version: start.version, ...changes } },
        { onSuccess: (saved) => onSaved(saved, false), onError: (error) => handleError(error, changes) },
      );
      return;
    }
    create.mutate(toCreateRequest(values), {
      onSuccess: (saved) => onSaved(saved, true),
      onError: (error) => handleError(error, null),
    });
  });

  const typeLabel = (type: CustomFieldType) => t(`type.${type}`);

  return (
    <form noValidate onSubmit={(event) => void onSubmit(event)}>
      <Stack gap="md">
        {formError ? (
          <ErrorAlert
            error={formError}
            overrides={{ LIMIT_EXCEEDED: 'customField:form.limitExceeded' }}
            focusOnShow
          />
        ) : null}
        {field ? (
          // Key and type never change (D-021): shown, not offered as inputs.
          <Stack gap={4}>
            <Text size="sm">
              {t('form.fixedKey')} <Code>{field.fieldKey}</Code>
            </Text>
            <Text size="sm">{t('form.fixedType', { type: typeLabel(field.fieldType) })}</Text>
            <Text size="sm">{t('form.fixedHint')}</Text>
          </Stack>
        ) : null}
        <TextInput
          label={t('form.name')}
          required
          data-autofocus
          error={translate(errors.name?.message)}
          {...form.register('name')}
        />
        {field ? null : (
          <>
            <TextInput
              label={t('form.fieldKey')}
              description={t('form.fieldKeyHint', LIMITS)}
              required
              autoComplete="off"
              spellCheck={false}
              error={translate(errors.fieldKey?.message)}
              {...form.register('fieldKey')}
            />
            <Controller
              control={form.control}
              name="fieldType"
              render={({ field: input, fieldState }) => (
                <Select
                  ref={input.ref}
                  label={t('form.fieldType')}
                  description={t('form.fieldTypeHint')}
                  data={CUSTOM_FIELD_TYPES.map((type) => ({ value: type, label: typeLabel(type) }))}
                  value={input.value}
                  onChange={(value) => {
                    const next = CUSTOM_FIELD_TYPES.find((type) => type === value);
                    if (next) {
                      input.onChange(next);
                    }
                  }}
                  onBlur={input.onBlur}
                  allowDeselect={false}
                  required
                  error={translate(fieldState.error?.message)}
                />
              )}
            />
          </>
        )}
        <Controller
          control={form.control}
          name="required"
          render={({ field: input }) => (
            <Checkbox
              ref={input.ref}
              label={t('form.required')}
              description={t('form.requiredHint')}
              checked={input.value}
              onChange={(event) => input.onChange(event.currentTarget.checked)}
              onBlur={input.onBlur}
            />
          )}
        />
        {fieldType === 'TEXT' ? (
          <Controller
            control={form.control}
            name="multiline"
            render={({ field: input, fieldState }) => (
              <Checkbox
                ref={input.ref}
                label={t('form.multiline')}
                checked={input.value}
                onChange={(event) => input.onChange(event.currentTarget.checked)}
                onBlur={input.onBlur}
                error={translate(fieldState.error?.message)}
              />
            )}
          />
        ) : null}
        {fieldType === 'NUMBER' ? (
          <Controller
            control={form.control}
            name="decimalPlaces"
            render={({ field: input, fieldState }) => (
              <Select
                ref={input.ref}
                label={t('form.decimalPlaces')}
                description={t('form.decimalPlacesHint')}
                data={[
                  { value: '', label: t('form.decimalPlacesAsTyped') },
                  ...DECIMAL_PLACES.map((value) => ({ value, label: t('form.decimalPlacesValue', { count: Number(value) }) })),
                ]}
                value={input.value}
                onChange={(value) => input.onChange(value ?? '')}
                onBlur={input.onBlur}
                allowDeselect={false}
                error={translate(fieldState.error?.message)}
              />
            )}
          />
        ) : null}
        {!field && hasOptions(fieldType) ? (
          <Stack gap="xs">
            <Text size="sm" fw={700}>
              {t('form.options')}
            </Text>
            <Text size="sm">{t('form.optionsHint', LIMITS)}</Text>
            {errors.options?.message ? (
              <Text size="sm" c="var(--mantine-color-error)" role="alert">
                {translate(errors.options.message)}
              </Text>
            ) : null}
            {options.fields.map((item, index) => (
              <Group key={item.id} align="flex-start" gap="sm" wrap="nowrap">
                <TextInput
                  label={t('form.optionLabel', { number: index + 1 })}
                  required
                  style={{ flex: 1 }}
                  error={translate(errors.options?.[index]?.label?.message)}
                  {...form.register(`options.${index}.label`)}
                />
                <Button
                  variant="default"
                  mt={26}
                  aria-label={t('form.optionRemoveFor', { number: index + 1 })}
                  onClick={() => options.remove(index)}
                >
                  {t('form.optionRemove')}
                </Button>
              </Group>
            ))}
            <Group>
              <Button
                variant="default"
                disabled={options.fields.length >= LIMITS.activeOptionsPerFieldMax}
                onClick={() => options.append({ label: '' }, { shouldFocus: true })}
              >
                {t('form.optionAdd')}
              </Button>
            </Group>
          </Stack>
        ) : null}
        <Group justify="flex-end" gap="sm">
          <Button variant="default" onClick={onCancel}>
            {tCommon('actions.cancel')}
          </Button>
          <Button type="submit" loading={create.isPending || update.isPending}>
            {field ? tCommon('actions.save') : t('form.createSubmit')}
          </Button>
        </Group>
      </Stack>
    </form>
  );
}
