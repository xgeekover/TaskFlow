import { z } from 'zod';

import { ApiError, type ErrorCode } from '@/api/errors';
import { validationMessage, type ValidationMessage } from '@/i18n/messages';
import { parseDecimalInput, toPlainDecimal } from '@/lib/decimal';
import { type EditBase, sameValue } from '@/lib/edit-base';
import { isDateInRange, isInstantInRange, isIsoDate } from '@/lib/form-values';
import { LIMITS } from '@/lib/limits';
import { codePointLength } from '@/lib/text';
import { fromZonedInputValue, isZonedInputValue, toZonedInputValue } from '@/lib/zoned-time';

import type { CustomFieldDefinition, CustomFieldType, CustomFieldValue, CustomFieldValueInput } from './api';

/**
 * What one custom field input holds: text for TEXT, NUMBER, DATE, DATETIME and the single choices (`''` = no value), the
 * checkbox state for BOOLEAN, the chosen option ids for MULTI_SELECT.
 */
export type CustomFieldFormValue = string | boolean | string[];

/** A task form's custom field inputs, keyed by `fieldKey`. */
export type CustomFieldFormValues = Record<string, CustomFieldFormValue>;

/**
 * The custom field part of a task form. Its inputs are named `customFieldValues.<fieldKey>` — the path the server's
 * errors use once a field is resolved in the project (D-050, D-060).
 */
export interface CustomFieldsFormShape {
  customFieldValues: CustomFieldFormValues;
}

export const CUSTOM_FIELD_GROUP = 'customFieldValues';

/** Where the group's own error lives (React Hook Form root error): shown above the custom field inputs. */
export const CUSTOM_FIELD_GROUP_ERROR = 'root.customFieldValues';

export function customFieldPath(fieldKey: string): `customFieldValues.${string}` {
  return `${CUSTOM_FIELD_GROUP}.${fieldKey}`;
}

/** The fields a task form offers: active ones in their order. Archived fields get no input (D-021, FR-170). */
export function activeDefinitions(definitions: readonly CustomFieldDefinition[]): CustomFieldDefinition[] {
  return definitions.filter((definition) => !definition.archived).sort((a, b) => a.position - b.position);
}

export function emptyFormValue(fieldType: CustomFieldType): CustomFieldFormValue {
  switch (fieldType) {
    case 'BOOLEAN':
      return false;
    case 'MULTI_SELECT':
      return [];
    default:
      return '';
  }
}

// Form state is typed loosely by React Hook Form (paths are dynamic), so every read checks the shape.
function asText(value: unknown): string {
  return typeof value === 'string' ? value : '';
}

function asList(value: unknown): string[] {
  return Array.isArray(value) ? value.filter((item): item is string => typeof item === 'string') : [];
}

function asFlag(value: unknown): boolean {
  return value === true;
}

/** A stored value as its input's content; a DATETIME is shown in `timeZone` (the account's — D-007). */
export function toFormValue(
  definition: CustomFieldDefinition,
  value: CustomFieldValue | undefined,
  timeZone: string | undefined,
): CustomFieldFormValue {
  if (!value || value.fieldType !== definition.fieldType) {
    return emptyFormValue(definition.fieldType);
  }
  switch (value.fieldType) {
    case 'TEXT':
    case 'DATE':
    case 'SINGLE_SELECT':
    case 'USER':
      return value.value;
    case 'NUMBER':
      return toPlainDecimal(value.value);
    case 'DATETIME':
      return toZonedInputValue(value.value, timeZone);
    case 'BOOLEAN':
      return value.value;
    case 'MULTI_SELECT':
      return [...value.value];
  }
}

/** The inputs' content for a task: its stored values of the given fields, empty inputs for the rest. */
export function formValuesFor(
  definitions: readonly CustomFieldDefinition[],
  values: readonly CustomFieldValue[],
  timeZone: string | undefined,
): CustomFieldFormValues {
  const byField = new Map(values.map((value) => [value.fieldId, value]));
  return Object.fromEntries(
    definitions.map((definition) => [definition.fieldKey, toFormValue(definition, byField.get(definition.id), timeZone)]),
  );
}

/** Whether an input holds nothing to save. A checkbox always holds a value — unchecked is `false` (D-021). */
export function isEmptyValue(definition: CustomFieldDefinition, value: unknown): boolean {
  switch (definition.fieldType) {
    case 'BOOLEAN':
      return false;
    case 'MULTI_SELECT':
      return asList(value).length === 0;
    default:
      return asText(value).trim() === '';
  }
}

/**
 * What is wrong with an input's content, as a validation message key — the contract's rules (FR-168~170), checked
 * before sending. `null` when it can be saved. Dates must lie in the stored range (D-063); a DATETIME is judged by its
 * UTC instant, so `timeZone` is the one the input is read in (the account's).
 */
export function valueProblem(
  definition: CustomFieldDefinition,
  value: unknown,
  timeZone?: string,
): ValidationMessage | null {
  if (isEmptyValue(definition, value)) {
    return definition.required ? validationMessage('customFieldRequired') : null;
  }
  switch (definition.fieldType) {
    case 'TEXT':
      return codePointLength(asText(value)) > LIMITS.customFieldTextMax
        ? validationMessage('customFieldTextTooLong')
        : null;
    case 'NUMBER': {
      const parsed = parseDecimalInput(asText(value));
      if (parsed.kind === 'invalid') {
        return validationMessage('customFieldNumberInvalid');
      }
      return parsed.kind === 'outOfRange' ? validationMessage('customFieldNumberOutOfRange') : null;
    }
    case 'DATE': {
      const date = asText(value).trim();
      if (!isIsoDate(date)) {
        return validationMessage('dateInvalid');
      }
      return isDateInRange(date) ? null : validationMessage('dateOutOfRange');
    }
    case 'DATETIME': {
      const local = asText(value).trim();
      const instant = isZonedInputValue(local) ? fromZonedInputValue(local, timeZone) : null;
      if (instant === null) {
        return validationMessage('customFieldDateTimeInvalid');
      }
      return isInstantInRange(instant) ? null : validationMessage('dateOutOfRange');
    }
    case 'MULTI_SELECT':
      return asList(value).length > LIMITS.customFieldMultiSelectMax
        ? validationMessage('customFieldMultiSelectTooMany')
        : null;
    default:
      return null;
  }
}

const formValueSchema = z.union([z.string(), z.boolean(), z.array(z.string())]);

/** The `customFieldValues` part of a task form, checked against the project's active fields. */
export function customFieldValuesSchema(definitions: readonly CustomFieldDefinition[], timeZone?: string) {
  return z.record(z.string(), formValueSchema).superRefine((values, context) => {
    for (const definition of definitions) {
      const problem = valueProblem(definition, values[definition.fieldKey], timeZone);
      if (problem) {
        context.addIssue({ code: 'custom', path: [definition.fieldKey], message: problem });
      }
    }
  });
}

/**
 * An input's content as the contract value of its field type (`CustomFieldValueInput` — FR-170): a JSON number for
 * NUMBER, a UTC instant without fractional seconds for DATETIME, option ids for the selects. An empty input is `null`,
 * which clears the value (an update) — a MULTI_SELECT is cleared with `null`, never `[]`.
 */
export function toInputValue(
  definition: CustomFieldDefinition,
  value: unknown,
  timeZone: string | undefined,
): CustomFieldValueInput {
  const fieldId = definition.id;
  switch (definition.fieldType) {
    case 'TEXT': {
      const text = asText(value);
      return { fieldId, fieldType: 'TEXT', value: text.trim() === '' ? null : text };
    }
    case 'NUMBER': {
      const parsed = parseDecimalInput(asText(value));
      return { fieldId, fieldType: 'NUMBER', value: parsed.kind === 'number' ? parsed.value : null };
    }
    case 'DATE': {
      const date = asText(value).trim();
      return { fieldId, fieldType: 'DATE', value: date === '' ? null : date };
    }
    case 'DATETIME':
      return { fieldId, fieldType: 'DATETIME', value: fromZonedInputValue(asText(value).trim(), timeZone) };
    case 'BOOLEAN':
      return { fieldId, fieldType: 'BOOLEAN', value: asFlag(value) };
    case 'SINGLE_SELECT':
      return { fieldId, fieldType: 'SINGLE_SELECT', value: asText(value) || null };
    case 'MULTI_SELECT': {
      const ids = asList(value);
      return { fieldId, fieldType: 'MULTI_SELECT', value: ids.length > 0 ? ids : null };
    }
    case 'USER':
      return { fieldId, fieldType: 'USER', value: asText(value) || null };
  }
}

/**
 * The values of a new task: every filled input, and every required checkbox — unchecked is `false`, which is a value
 * (D-021), so a required BOOLEAN never blocks creation. Empty optional inputs are left out.
 */
export function createValueInputs(
  definitions: readonly CustomFieldDefinition[],
  values: CustomFieldFormValues,
  timeZone: string | undefined,
): CustomFieldValueInput[] {
  return definitions
    .filter((definition) => {
      const value = values[definition.fieldKey];
      return definition.fieldType === 'BOOLEAN'
        ? definition.required || asFlag(value)
        : !isEmptyValue(definition, value);
    })
    .map((definition) => toInputValue(definition, values[definition.fieldKey], timeZone));
}

/**
 * The values to send for a saved task (D-021, FR-171): only inputs that changed from the stored values — an emptied
 * input sends `null` — plus each required checkbox the task has no value for. The screen shows that checkbox unchecked,
 * and the state after the update must hold every required field (422 `CUSTOM_FIELD_REQUIRED`).
 */
export function changedValueInputs(
  definitions: readonly CustomFieldDefinition[],
  values: CustomFieldFormValues,
  base: CustomFieldFormValues,
  storedFieldIds: ReadonlySet<string>,
  timeZone: string | undefined,
): CustomFieldValueInput[] {
  return definitions
    .filter((definition) => {
      const value = values[definition.fieldKey];
      const before = base[definition.fieldKey];
      const changed =
        !(isEmptyValue(definition, value) && isEmptyValue(definition, before)) && !sameValue(value, before);
      const missingRequiredFlag =
        definition.fieldType === 'BOOLEAN' && definition.required && !storedFieldIds.has(definition.id);
      return changed || missingRequiredFlag;
    })
    .map((definition) => toInputValue(definition, values[definition.fieldKey], timeZone));
}

export interface FieldsFollowUp {
  base: EditBase<CustomFieldFormValues>;
  /** Inputs that now show the server's value — the user had not changed them. */
  resets: CustomFieldFormValues;
}

/**
 * How a task's custom field inputs follow newer server data (D-009), field by field. An input the user has not changed
 * shows the server's value; a changed one keeps the user's. The edit moves on to the new `version` unless an input the
 * user changed was also changed on the server — then it stays on the old one, so saving reports the conflict (409)
 * instead of overwriting. A field that appears meanwhile (added or restored) starts from the server's value. Done per
 * field rather than per form because the definitions and the task load separately.
 *
 * @param changedByUser whether the user changed the input of a field the edit already knew
 */
export function followServerFields(
  base: EditBase<CustomFieldFormValues>,
  server: EditBase<CustomFieldFormValues>,
  changedByUser: (fieldKey: string) => boolean,
): FieldsFollowUp {
  const values = { ...base.values };
  const resets: CustomFieldFormValues = {};
  let conflict = false;
  for (const [fieldKey, serverValue] of Object.entries(server.values)) {
    const known = Object.prototype.hasOwnProperty.call(base.values, fieldKey);
    if (known && sameValue(base.values[fieldKey], serverValue)) {
      continue;
    }
    if (known && changedByUser(fieldKey)) {
      conflict = true;
      continue;
    }
    values[fieldKey] = serverValue;
    resets[fieldKey] = serverValue;
  }
  return { base: { version: conflict ? base.version : server.version, values }, resets };
}

/** Problem codes about custom field values whose own text says more at the input than the per-field code. */
const CUSTOM_FIELD_FIELD_MESSAGES: Partial<Record<ErrorCode, string>> = {
  CUSTOM_FIELD_REQUIRED: 'validation:customFieldRequired',
  CUSTOM_FIELD_NOT_IN_PROJECT: 'apiErrors:code.CUSTOM_FIELD_NOT_IN_PROJECT',
  CUSTOM_FIELD_TYPE_MISMATCH: 'apiErrors:code.CUSTOM_FIELD_TYPE_MISMATCH',
  CUSTOM_FIELD_OPTION_INVALID: 'apiErrors:code.CUSTOM_FIELD_OPTION_INVALID',
  CUSTOM_FIELD_VALUE_INVALID: 'apiErrors:code.CUSTOM_FIELD_VALUE_INVALID',
};

/** Options for `applyServerErrors` (api/form-errors.ts) that place custom field errors. */
export interface CustomFieldErrorMapping {
  /** The inputs' names, for the list of form fields. */
  inputs: `customFieldValues.${string}`[];
  mapping: {
    fields: Record<string, `customFieldValues.${string}`>;
    fieldMessages: Partial<Record<ErrorCode, string>>;
    groups: Record<string, { target: typeof CUSTOM_FIELD_GROUP_ERROR; message: string }>;
  };
}

/**
 * How the server's error paths about custom field values reach the inputs (D-050, D-060). A field of this project is
 * named by its key once resolved (`customFieldValues.<fieldKey>` — 422s and the required check) and by the submitted id
 * before (`customFieldValues.<fieldId>` — 400 format checks, made before project access is known): both lead to the same
 * input. Everything else below `customFieldValues` — an index path (`customFieldValues[0].fieldId`: a missing or
 * malformed id, an unknown property) or a field this form has no input for (one added since the form was opened) — is an
 * error of the whole group, shown above the custom field inputs.
 */
export function customFieldErrorMapping(definitions: readonly CustomFieldDefinition[]): CustomFieldErrorMapping {
  return {
    inputs: definitions.map((definition) => customFieldPath(definition.fieldKey)),
    mapping: {
      fields: Object.fromEntries(
        definitions.map((definition) => [customFieldPath(definition.id), customFieldPath(definition.fieldKey)]),
      ),
      fieldMessages: CUSTOM_FIELD_FIELD_MESSAGES,
      groups: { [CUSTOM_FIELD_GROUP]: { target: CUSTOM_FIELD_GROUP_ERROR, message: 'customField:values.groupError' } },
    },
  };
}

const RELOADING_CODES: readonly ErrorCode[] = [
  'CUSTOM_FIELD_NOT_IN_PROJECT',
  'CUSTOM_FIELD_TYPE_MISMATCH',
  'CUSTOM_FIELD_OPTION_INVALID',
  'CUSTOM_FIELD_REQUIRED',
];

/**
 * Whether the form's field definitions may be out of date: the server refused a value for a reason the definitions
 * decide (a field archived, an option archived, a field made required meanwhile), or named a field the form has no
 * input for. The definitions are then loaded again — the error itself stays on screen.
 */
export function definitionsOutdated(error: unknown, definitions: readonly CustomFieldDefinition[]): boolean {
  if (!(error instanceof ApiError)) {
    return false;
  }
  if (error.code && RELOADING_CODES.includes(error.code)) {
    return true;
  }
  const known = new Set<string>(
    definitions.flatMap((definition) => [customFieldPath(definition.fieldKey), customFieldPath(definition.id)]),
  );
  return error.fieldErrors.some(
    ({ field }) => field !== null && field.startsWith(CUSTOM_FIELD_GROUP) && !known.has(field),
  );
}
