import type { components } from '@/api/generated/schema';

import { type FakeApi, json, problem } from './fake-api';
import { PROJECT_ID } from './fixtures';

type CustomFieldDefinition = components['schemas']['CustomFieldDefinition'];
type CustomFieldOption = components['schemas']['CustomFieldOption'];
type CustomFieldSettings = components['schemas']['CustomFieldSettings'];
type CustomFieldValue = components['schemas']['CustomFieldValue'];
type CustomFieldValueInput = components['schemas']['CustomFieldValueInput'];
type CreateCustomFieldRequest = components['schemas']['CreateCustomFieldRequest'];
type UpdateCustomFieldRequest = components['schemas']['UpdateCustomFieldRequest'];
type CreateCustomFieldOptionRequest = components['schemas']['CreateCustomFieldOptionRequest'];
type UpdateCustomFieldOptionRequest = components['schemas']['UpdateCustomFieldOptionRequest'];
type VersionRequest = components['schemas']['VersionRequest'];
type FieldErrorCode = components['schemas']['FieldErrorCode'];
type Task = components['schemas']['Task'];
type UserSummary = components['schemas']['UserSummary'];

/** The fake server's custom fields of one project; tests read it to check what the screen asked for. */
export interface FakeCustomFields {
  /** Every field, archived ones included, each with all its options. */
  fields: CustomFieldDefinition[];
  byKey(fieldKey: string): CustomFieldDefinition;
}

const NOW = '2026-10-31T01:00:00Z';
const FIELD_KEY = /^[a-z][a-z0-9_]{1,49}$/;
const ACTIVE_FIELDS_MAX = 50;
const ACTIVE_OPTIONS_MAX = 100;

function invalid(field: string, code: FieldErrorCode): Response {
  return problem(400, 'VALIDATION_FAILED', { fieldErrors: [{ field, code, message: code }] });
}

/** An update with nothing but its `version` (`minProperties: 2`): 400 about the whole body (P4-T02). */
export function onlyVersion(body: object): Response | null {
  return Object.keys(body).length < 2
    ? problem(400, 'VALIDATION_FAILED', { fieldErrors: [{ field: null, code: 'REQUIRED', message: 'nothing to change' }] })
    : null;
}

function hasOptions(field: Pick<CustomFieldDefinition, 'fieldType'>): boolean {
  return field.fieldType === 'SINGLE_SELECT' || field.fieldType === 'MULTI_SELECT';
}

/** Active first by position, then archived — the contract's order for fields and options. */
function ordered<T extends { archived: boolean; position: number }>(items: readonly T[]): T[] {
  const active = items.filter((item) => !item.archived).sort((a, b) => a.position - b.position);
  return [...active, ...items.filter((item) => item.archived)];
}

function withOrderedOptions(field: CustomFieldDefinition): CustomFieldDefinition {
  return { ...field, options: ordered(field.options) };
}

function settingsFor(fieldType: CustomFieldDefinition['fieldType'], input: Record<string, unknown> = {}): CustomFieldSettings {
  return {
    multiline: fieldType === 'TEXT' ? input['multiline'] === true : null,
    decimalPlaces: fieldType === 'NUMBER' && typeof input['decimalPlaces'] === 'number' ? input['decimalPlaces'] : null,
  };
}

/** Settings keys the type does not take (contract `CustomFieldSettingsInput`). */
function foreignSettings(fieldType: CustomFieldDefinition['fieldType'], input: Record<string, unknown>): string[] {
  return Object.keys(input).filter(
    (key) => !((key === 'multiline' && fieldType === 'TEXT') || (key === 'decimalPlaces' && fieldType === 'NUMBER')),
  );
}

/**
 * The eight custom field operations of the contract (Phase 4 — `planned` on the real server for now) as an in-memory
 * server with the contract's rules: key format and uniqueness (archived fields included), active limits, the 400
 * (create) / 422 (update) boundary for settings, 409 `CUSTOM_FIELD_ARCHIVED` for an archived field and its options,
 * `version` checks, positions renumbered among active siblings, archive and restore being idempotent.
 */
export function installCustomFields(
  api: FakeApi,
  { projectId = PROJECT_ID, fields = [] }: { projectId?: string; fields?: CustomFieldDefinition[] } = {},
): FakeCustomFields {
  let created = 0;
  const state: FakeCustomFields = {
    fields: fields.map((field) => ({ ...field, options: field.options.map((option) => ({ ...option })) })),
    byKey(fieldKey) {
      const found = state.fields.find((field) => field.fieldKey === fieldKey);
      if (!found) {
        throw new Error(`No field ${fieldKey}`);
      }
      return found;
    },
  };
  const nextId = () => {
    created += 1;
    return `0192f5d0-0000-7000-8000-${String(400 + created).padStart(12, '0')}`;
  };
  const active = () => state.fields.filter((field) => !field.archived).sort((a, b) => a.position - b.position);
  const renumber = <T extends { archived: boolean; position: number }>(items: T[], moved?: T, position?: number) => {
    const rest = items.filter((item) => !item.archived && item !== moved).sort((a, b) => a.position - b.position);
    if (moved && position !== undefined) {
      rest.splice(Math.min(Math.max(position, 0), rest.length), 0, moved);
    }
    rest.forEach((item, index) => {
      item.position = index;
    });
  };
  const findOption = (optionId: string) => {
    for (const field of state.fields) {
      const option = field.options.find((item) => item.id === optionId);
      if (option) {
        return { field, option };
      }
    }
    return null;
  };

  api.on('GET', '/projects/:projectId/custom-fields', (call) => {
    const items = call.query.get('includeArchived') === 'true' ? ordered(state.fields) : active();
    return json({ items: items.map(withOrderedOptions) });
  });

  api.on('POST', '/projects/:projectId/custom-fields', (call) => {
    const body = call.body as CreateCustomFieldRequest;
    if (!FIELD_KEY.test(body.fieldKey)) {
      return invalid('fieldKey', 'INVALID_FORMAT');
    }
    if (typeof body.name !== 'string' || body.name.trim() === '') {
      return invalid('name', 'REQUIRED');
    }
    if (body.options && body.options.length > 0 && !hasOptions(body)) {
      return invalid('options', 'INVALID_VALUE');
    }
    const foreign = foreignSettings(body.fieldType, body.settings ?? {});
    if (foreign[0]) {
      return invalid(`settings.${foreign[0]}`, 'INVALID_VALUE');
    }
    if (state.fields.some((field) => field.fieldKey === body.fieldKey)) {
      return problem(409, 'CUSTOM_FIELD_KEY_DUPLICATE', {
        fieldErrors: [{ field: 'fieldKey', code: 'DUPLICATE', message: 'duplicate' }],
      });
    }
    if (active().length >= ACTIVE_FIELDS_MAX) {
      return problem(422, 'LIMIT_EXCEEDED');
    }
    const id = nextId();
    const field: CustomFieldDefinition = {
      id,
      projectId,
      fieldKey: body.fieldKey,
      name: body.name,
      fieldType: body.fieldType,
      required: body.required ?? false,
      position: 0,
      settings: settingsFor(body.fieldType, body.settings ?? {}),
      options: (body.options ?? []).map((option, position) => ({
        id: nextId(),
        fieldId: id,
        label: option.label,
        color: option.color ?? null,
        position,
        archived: false,
        archivedAt: null,
        version: 0,
      })),
      archived: false,
      archivedAt: null,
      version: 0,
      createdAt: NOW,
      updatedAt: NOW,
    };
    state.fields.push(field);
    renumber(state.fields, field, body.position ?? Number.MAX_SAFE_INTEGER);
    return json(withOrderedOptions(field), 201);
  });

  api.on('PATCH', '/custom-fields/:fieldId', (call, { fieldId = '' }) => {
    const field = state.fields.find((item) => item.id === fieldId);
    if (!field) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    const body = call.body as UpdateCustomFieldRequest & Record<string, unknown>;
    const empty = onlyVersion(body);
    if (empty) {
      return empty;
    }
    for (const fixed of ['fieldKey', 'fieldType']) {
      if (fixed in body) {
        return invalid(fixed, 'UNKNOWN_FIELD');
      }
    }
    if (field.archived) {
      return problem(409, 'CUSTOM_FIELD_ARCHIVED');
    }
    if (body.version !== field.version) {
      return problem(409, 'VERSION_CONFLICT', { currentVersion: field.version });
    }
    if (body.settings && foreignSettings(field.fieldType, body.settings).length > 0) {
      return problem(422, 'CUSTOM_FIELD_TYPE_MISMATCH');
    }
    let changed = false;
    if (body.name !== undefined && body.name !== field.name) {
      field.name = body.name;
      changed = true;
    }
    if (body.required !== undefined && body.required !== field.required) {
      field.required = body.required;
      changed = true;
    }
    if (body.settings) {
      field.settings = settingsFor(field.fieldType, { ...field.settings, ...body.settings });
      changed = true;
    }
    if (body.position !== undefined) {
      const before = active().indexOf(field);
      renumber(state.fields, field, body.position);
      changed = changed || active().indexOf(field) !== before;
    }
    if (changed) {
      field.version += 1;
      field.updatedAt = NOW;
    }
    return json(withOrderedOptions(field));
  });

  for (const action of ['archive', 'restore'] as const) {
    api.on('POST', `/custom-fields/:fieldId/${action}`, (call, { fieldId = '' }) => {
      const field = state.fields.find((item) => item.id === fieldId);
      if (!field) {
        return problem(404, 'RESOURCE_NOT_FOUND');
      }
      if (field.archived === (action === 'archive')) {
        return json(withOrderedOptions(field));
      }
      if ((call.body as VersionRequest).version !== field.version) {
        return problem(409, 'VERSION_CONFLICT', { currentVersion: field.version });
      }
      if (action === 'restore' && active().length >= ACTIVE_FIELDS_MAX) {
        return problem(422, 'LIMIT_EXCEEDED');
      }
      field.archived = action === 'archive';
      field.archivedAt = action === 'archive' ? NOW : null;
      field.version += 1;
      renumber(state.fields, action === 'restore' ? field : undefined, Number.MAX_SAFE_INTEGER);
      return json(withOrderedOptions(field));
    });
  }

  api.on('POST', '/custom-fields/:fieldId/options', (call, { fieldId = '' }) => {
    const field = state.fields.find((item) => item.id === fieldId);
    if (!field) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    const body = call.body as CreateCustomFieldOptionRequest;
    if (typeof body.label !== 'string' || body.label.trim() === '') {
      return invalid('label', 'REQUIRED');
    }
    if (field.archived) {
      return problem(409, 'CUSTOM_FIELD_ARCHIVED');
    }
    if (!hasOptions(field)) {
      return problem(422, 'CUSTOM_FIELD_TYPE_MISMATCH');
    }
    if (field.options.filter((option) => !option.archived).length >= ACTIVE_OPTIONS_MAX) {
      return problem(422, 'LIMIT_EXCEEDED');
    }
    const option: CustomFieldOption = {
      id: nextId(),
      fieldId,
      label: body.label,
      color: body.color ?? null,
      position: 0,
      archived: false,
      archivedAt: null,
      version: 0,
    };
    field.options.push(option);
    renumber(field.options, option, body.position ?? Number.MAX_SAFE_INTEGER);
    return json(option, 201);
  });

  api.on('PATCH', '/custom-field-options/:optionId', (call, { optionId = '' }) => {
    const found = findOption(optionId);
    if (!found) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    const { field, option } = found;
    const body = call.body as UpdateCustomFieldOptionRequest;
    const empty = onlyVersion(body);
    if (empty) {
      return empty;
    }
    if (field.archived) {
      return problem(409, 'CUSTOM_FIELD_ARCHIVED');
    }
    if (body.version !== option.version) {
      return problem(409, 'VERSION_CONFLICT', { currentVersion: option.version });
    }
    let changed = false;
    if (body.label !== undefined && body.label !== option.label) {
      option.label = body.label;
      changed = true;
    }
    if (body.color !== undefined && body.color !== option.color) {
      option.color = body.color;
      changed = true;
    }
    if (body.position !== undefined && !option.archived) {
      const actives = () => field.options.filter((item) => !item.archived).sort((a, b) => a.position - b.position);
      const before = actives().indexOf(option);
      renumber(field.options, option, body.position);
      changed = changed || actives().indexOf(option) !== before;
    }
    if (changed) {
      option.version += 1;
    }
    return json(option);
  });

  api.on('POST', '/custom-field-options/:optionId/archive', (call, { optionId = '' }) => {
    const found = findOption(optionId);
    if (!found) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    const { field, option } = found;
    if (field.archived) {
      return problem(409, 'CUSTOM_FIELD_ARCHIVED');
    }
    if (option.archived) {
      return json(option);
    }
    if ((call.body as VersionRequest).version !== option.version) {
      return problem(409, 'VERSION_CONFLICT', { currentVersion: option.version });
    }
    option.archived = true;
    option.archivedAt = NOW;
    option.version += 1;
    renumber(field.options);
    return json(option);
  });

  return state;
}

/** A submitted value as the server stores and returns it (contract `CustomFieldValue`). */
function storedValue(
  field: CustomFieldDefinition,
  input: CustomFieldValueInput,
  users: Readonly<Record<string, UserSummary>>,
): CustomFieldValue | null {
  const { id: fieldId, fieldKey } = field;
  switch (input.fieldType) {
    case 'TEXT':
      return input.value === null ? null : { fieldId, fieldKey, fieldType: 'TEXT', value: input.value };
    case 'NUMBER':
      return input.value === null ? null : { fieldId, fieldKey, fieldType: 'NUMBER', value: input.value };
    case 'DATE':
      return input.value === null ? null : { fieldId, fieldKey, fieldType: 'DATE', value: input.value };
    case 'DATETIME':
      return input.value === null ? null : { fieldId, fieldKey, fieldType: 'DATETIME', value: input.value };
    case 'BOOLEAN':
      return input.value === null ? null : { fieldId, fieldKey, fieldType: 'BOOLEAN', value: input.value };
    case 'SINGLE_SELECT':
      return input.value === null ? null : { fieldId, fieldKey, fieldType: 'SINGLE_SELECT', value: input.value };
    case 'MULTI_SELECT': {
      if (input.value === null) {
        return null;
      }
      // Returned in option order, whatever order they were chosen in (P4-T02).
      const order = ordered(field.options).map((option) => option.id);
      const value = [...input.value].sort((a, b) => order.indexOf(a) - order.indexOf(b));
      return { fieldId, fieldKey, fieldType: 'MULTI_SELECT', value };
    }
    case 'USER': {
      if (input.value === null) {
        return null;
      }
      const user = users[input.value] ?? { id: input.value, displayName: input.value };
      return { fieldId, fieldKey, fieldType: 'USER', value: input.value, user };
    }
  }
}

function heldOptions(task: Task, fieldId: string): string[] {
  const held = task.customFieldValues.find((value) => value.fieldId === fieldId);
  if (held?.fieldType === 'SINGLE_SELECT') {
    return [held.value];
  }
  return held?.fieldType === 'MULTI_SELECT' ? held.value : [];
}

/**
 * The server's option check for a write (D-062): a chosen option must be an active option of the field, or one this
 * task already holds — an archived option is never chosen anew (422 `CUSTOM_FIELD_OPTION_INVALID`, AC-165). The error
 * names the field by its key (D-060). `null` when the values pass.
 */
export function refusedOptions(
  task: Task,
  inputs: readonly CustomFieldValueInput[],
  fields: readonly CustomFieldDefinition[],
): Response | null {
  for (const input of inputs) {
    const field = fields.find((item) => item.id === input.fieldId);
    if (!field || input.value === null) {
      continue;
    }
    let chosen: string[];
    if (input.fieldType === 'SINGLE_SELECT') {
      chosen = [input.value];
    } else if (input.fieldType === 'MULTI_SELECT') {
      chosen = input.value;
    } else {
      continue;
    }
    const held = new Set(heldOptions(task, field.id));
    const allowed = new Set(field.options.filter((option) => !option.archived).map((option) => option.id));
    if (chosen.some((optionId) => !allowed.has(optionId) && !held.has(optionId))) {
      return problem(422, 'CUSTOM_FIELD_OPTION_INVALID', {
        fieldErrors: [{ field: `customFieldValues.${field.fieldKey}`, code: 'INVALID_VALUE', message: 'option' }],
      });
    }
  }
  return null;
}

/**
 * The task after an update with these custom field values (D-021): sent fields change (`null` clears), the others stay;
 * values of active fields only, in field order; `version` + 1.
 */
export function taskWithValues(
  task: Task,
  inputs: readonly CustomFieldValueInput[],
  fields: readonly CustomFieldDefinition[],
  users: Readonly<Record<string, UserSummary>> = {},
): Task {
  const byField = new Map(task.customFieldValues.map((value) => [value.fieldId, value]));
  for (const input of inputs) {
    const field = fields.find((item) => item.id === input.fieldId);
    if (!field) {
      continue;
    }
    const value = storedValue(field, input, users);
    if (value) {
      byField.set(field.id, value);
    } else {
      byField.delete(field.id);
    }
  }
  const values = ordered(fields)
    .filter((field) => !field.archived)
    .flatMap((field) => {
      const value = byField.get(field.id);
      return value ? [value] : [];
    });
  return { ...task, customFieldValues: values, version: task.version + 1 };
}
