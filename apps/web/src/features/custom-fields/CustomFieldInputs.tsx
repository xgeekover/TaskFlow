import {
  Checkbox,
  type ComboboxItem,
  type ComboboxParsedItem,
  defaultOptionsFilter,
  Fieldset,
  MultiSelect,
  type OptionsFilter,
  Select,
  SimpleGrid,
  Stack,
  Text,
  Textarea,
  TextInput,
  VisuallyHidden,
} from '@mantine/core';
import { type ReactNode, useEffect, useRef } from 'react';
import { type Control, Controller, type RefCallBack } from 'react-hook-form';
import { useTranslation } from 'react-i18next';

import { useSignedInUser } from '@/features/auth/session';
import type { ProjectMember } from '@/features/projects/api';
import type { UserSummary } from '@/features/tasks/api';
import { memberOptionLabel } from '@/features/workspaces/member-label';
import { useTranslateMessage } from '@/i18n/messages';
import { LIMITS } from '@/lib/limits';

import type { CustomFieldDefinition } from './api';
import { customFieldPath, type CustomFieldsFormShape, emptyFormValue } from './values';

interface CustomFieldInputsProps {
  /** Active fields in their order (archived fields get no input — D-021). */
  definitions: readonly CustomFieldDefinition[];
  /**
   * The form that holds `customFieldValues` — create dialog or task details. React Hook Form cannot type a control by
   * the part of a form it touches, so callers pass their control as this shape.
   */
  control: Control<CustomFieldsFormShape>;
  disabled?: boolean;
  /** The project's explicit members, offered for USER fields (D-021: a USER value is an explicit member). */
  members: readonly ProjectMember[];
  /** People the task's USER values name — shown even when the member list does not offer them. */
  currentUsers?: readonly UserSummary[];
  /** An error of the whole group (a message key) — a path no input takes (D-060). */
  groupError?: string;
  /** The surrounding region already shows the group's name as its heading; the legend then only names the group. */
  hideLegend?: boolean;
}

/**
 * The "custom fields" part of a task form (SCR-14, FR-161, FR-170): one input per field, by its type and labelled with
 * the field's name, apart from the basic fields. Input names follow the server's error paths
 * (`customFieldValues.<fieldKey>`), so its errors land next to the right input.
 */
export function CustomFieldInputs({
  definitions,
  control,
  disabled = false,
  members,
  currentUsers = [],
  groupError,
  hideLegend = false,
}: CustomFieldInputsProps) {
  const { t } = useTranslation('customField');
  const translate = useTranslateMessage();
  const errorRef = useRef<HTMLParagraphElement>(null);

  // An error about the group has no input to focus; it takes the focus unless an input with an error already has it.
  useEffect(() => {
    const active = document.activeElement;
    if (groupError && !(active instanceof HTMLElement && active.getAttribute('aria-invalid') === 'true')) {
      errorRef.current?.focus();
    }
  }, [groupError]);

  return (
    <Fieldset
      legend={hideLegend ? <VisuallyHidden>{t('values.legend')}</VisuallyHidden> : t('values.legend')}
      variant="unstyled"
    >
      <Stack gap="md">
        {groupError ? (
          <Text ref={errorRef} tabIndex={-1} role="alert" size="sm" c="var(--mantine-color-error)">
            {translate(groupError)}
          </Text>
        ) : null}
        <SimpleGrid cols={{ base: 1, sm: 2 }} spacing="md">
          {definitions.map((definition) => (
            <Controller
              key={definition.id}
              control={control}
              name={customFieldPath(definition.fieldKey)}
              defaultValue={emptyFormValue(definition.fieldType)}
              render={({ field: { ref, name, value, onChange, onBlur }, fieldState }) => (
                <FieldInput
                  definition={definition}
                  inputRef={ref}
                  name={name}
                  value={value}
                  onChange={onChange}
                  onBlur={onBlur}
                  errorMessage={fieldState.error?.message}
                  disabled={disabled}
                  members={members}
                  currentUsers={currentUsers}
                />
              )}
            />
          ))}
        </SimpleGrid>
        {definitions.length > 0 && !disabled ? <Text size="sm">{t('values.requiredNote')}</Text> : null}
      </Stack>
    </Fieldset>
  );
}

interface FieldInputProps {
  definition: CustomFieldDefinition;
  /** React Hook Form's handles of the input (`Controller`), passed one by one. */
  inputRef: RefCallBack;
  name: string;
  value: unknown;
  onChange: (value: unknown) => void;
  onBlur: () => void;
  /** A message key, translated here. */
  errorMessage: string | undefined;
  disabled: boolean;
  members: readonly ProjectMember[];
  currentUsers: readonly UserSummary[];
}

function textOf(value: unknown): string {
  return typeof value === 'string' ? value : '';
}

function listOf(value: unknown): string[] {
  return Array.isArray(value) ? value.filter((item): item is string => typeof item === 'string') : [];
}

/**
 * Hides archived options from a dropdown while keeping them in `data`: a value the task already holds keeps showing
 * (and saving) its archived option, which can be removed but never chosen anew (D-021, D-062).
 */
function withoutArchived(archivedIds: ReadonlySet<string>): OptionsFilter {
  return ({ options, search, limit }) =>
    defaultOptionsFilter({
      options: options.filter((item) => !('value' in item && archivedIds.has(item.value))),
      search,
      limit,
    }) as ComboboxParsedItem[];
}

function FieldInput({
  definition,
  inputRef,
  name,
  value,
  onChange,
  onBlur,
  errorMessage,
  disabled,
  members,
  currentUsers,
}: FieldInputProps) {
  const { t } = useTranslation('customField');
  const { t: tCommon } = useTranslation();
  const translate = useTranslateMessage();
  const { timeZone } = useSignedInUser();
  const label = definition.name;
  const error = translate(errorMessage);
  const common = {
    label,
    required: definition.required,
    disabled,
    error,
    onBlur,
  };
  const hint = (text: ReactNode) => (disabled ? undefined : text);

  switch (definition.fieldType) {
    case 'TEXT':
      return definition.settings.multiline ? (
        <Textarea
          {...common}
          ref={inputRef}
          name={name}
          description={hint(t('values.textHint', LIMITS))}
          autosize
          minRows={2}
          maxRows={8}
          value={textOf(value)}
          onChange={(event) => onChange(event.currentTarget.value)}
        />
      ) : (
        <TextInput
          {...common}
          ref={inputRef}
          name={name}
          description={hint(t('values.textHint', LIMITS))}
          value={textOf(value)}
          onChange={(event) => onChange(event.currentTarget.value)}
        />
      );
    case 'NUMBER':
      return (
        <TextInput
          {...common}
          ref={inputRef}
          name={name}
          inputMode="decimal"
          autoComplete="off"
          description={hint(t('values.numberHint', LIMITS))}
          value={textOf(value)}
          onChange={(event) => onChange(event.currentTarget.value)}
        />
      );
    case 'DATE':
      return (
        <TextInput
          {...common}
          ref={inputRef}
          name={name}
          type="date"
          min={LIMITS.dateMin}
          max={LIMITS.dateMax}
          value={textOf(value)}
          onChange={(event) => onChange(event.currentTarget.value)}
        />
      );
    case 'DATETIME':
      return (
        <TextInput
          {...common}
          ref={inputRef}
          name={name}
          type="datetime-local"
          // The stored range (D-063) as wall-clock bounds; the exact check is on the UTC instant (`valueProblem`).
          min={`${LIMITS.dateMin}T00:00`}
          max={`${LIMITS.dateMax}T23:59`}
          // Shown and typed in the account's time zone, saved as a UTC instant (D-007).
          description={t('values.dateTimeHint', { timeZone })}
          value={textOf(value)}
          onChange={(event) => onChange(event.currentTarget.value)}
        />
      );
    case 'BOOLEAN':
      return (
        <Checkbox
          ref={inputRef}
          name={name}
          label={label}
          // A checkbox always holds a value: unchecked is "no" (D-021), so "required" never blocks it.
          description={definition.required && !disabled ? t('values.booleanRequiredHint') : undefined}
          checked={value === true}
          onChange={(event) => onChange(event.currentTarget.checked)}
          onBlur={onBlur}
          disabled={disabled}
          error={error}
          aria-invalid={error ? true : undefined}
          mt={{ sm: 'lg' }}
        />
      );
    case 'SINGLE_SELECT': {
      const archived = new Set(definition.options.filter((option) => option.archived).map((option) => option.id));
      return (
        <Select
          {...common}
          ref={inputRef}
          name={name}
          data={optionItems(definition, t('values.archivedOption'))}
          filter={withoutArchived(archived)}
          value={textOf(value) || null}
          onChange={(value) => onChange(value ?? '')}
          clearable={!definition.required}
          clearButtonProps={{ 'aria-label': tCommon('actions.clear') }}
          placeholder={disabled ? undefined : t('values.choose')}
          nothingFoundMessage={t('values.noOptions')}
          description={
            archived.has(textOf(value)) ? t('values.archivedChoiceHint') : undefined
          }
        />
      );
    }
    case 'MULTI_SELECT': {
      const archived = new Set(definition.options.filter((option) => option.archived).map((option) => option.id));
      const chosen = listOf(value);
      return (
        <MultiSelect
          {...common}
          ref={inputRef}
          name={name}
          data={optionItems(definition, t('values.archivedOption'))}
          filter={withoutArchived(archived)}
          value={chosen}
          onChange={(value) => onChange(value)}
          maxValues={LIMITS.customFieldMultiSelectMax}
          clearable
          clearButtonProps={{ 'aria-label': tCommon('actions.clear') }}
          nothingFoundMessage={t('values.noOptions')}
          description={
            chosen.some((id) => archived.has(id))
              ? t('values.archivedChoicesHint')
              : hint(t('values.multiSelectHint', LIMITS))
          }
        />
      );
    }
    case 'USER':
      return (
        <Select
          {...common}
          ref={inputRef}
          name={name}
          data={userItems(members, currentUsers)}
          value={textOf(value) || null}
          onChange={(value) => onChange(value ?? '')}
          searchable
          clearable={!definition.required}
          clearButtonProps={{ 'aria-label': tCommon('actions.clear') }}
          placeholder={disabled ? undefined : t('values.chooseMember')}
          nothingFoundMessage={t('values.noMembers')}
          description={hint(t('values.userHint'))}
        />
      );
  }
}

/** Active options in their order; archived ones follow with a marker — they only label a stored value (D-021). */
function optionItems(definition: CustomFieldDefinition, archivedLabel: string): ComboboxItem[] {
  const active = definition.options.filter((option) => !option.archived);
  const archived = definition.options.filter((option) => option.archived);
  return [
    ...active.map((option) => ({ value: option.id, label: option.label })),
    ...archived.map((option) => ({ value: option.id, label: `${option.label} ${archivedLabel}` })),
  ];
}

/** Every explicit member, whatever the role, plus the people already chosen (the select must show its value). */
function userItems(members: readonly ProjectMember[], current: readonly UserSummary[]): ComboboxItem[] {
  const items = members.map((member) => ({ value: member.userId, label: memberOptionLabel(member) }));
  const missing = current
    .filter((user) => !items.some((item) => item.value === user.id))
    .map((user) => ({ value: user.id, label: user.displayName }));
  return [...items, ...missing];
}
