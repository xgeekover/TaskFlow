import { describe, expect, it } from 'vitest';

import { ApiError } from '@/api/errors';
import type { components } from '@/api/generated/schema';
import {
  activeDefinitions,
  changedValueInputs,
  createValueInputs,
  customFieldErrorMapping,
  customFieldValuesSchema,
  definitionsOutdated,
  followServerFields,
  formValuesFor,
  toInputValue,
} from '@/features/custom-fields/values';

import { customField, FIELD_IDS, fieldOption, fieldsOfEveryType, OTHER_MEMBER_ID, OPTION_IDS } from '../../support/fixtures';

type CustomFieldDefinition = components['schemas']['CustomFieldDefinition'];
type CustomFieldValue = components['schemas']['CustomFieldValue'];

const SEOUL = 'Asia/Seoul';
const FIELDS = fieldsOfEveryType();

function field(fieldKey: string): CustomFieldDefinition {
  const found = FIELDS.find((item) => item.fieldKey === fieldKey);
  if (!found) {
    throw new Error(fieldKey);
  }
  return found;
}

const STORED: CustomFieldValue[] = [
  { fieldId: FIELD_IDS.text, fieldKey: 'summary', fieldType: 'TEXT', value: '👍 한글' },
  { fieldId: FIELD_IDS.number, fieldKey: 'points', fieldType: 'NUMBER', value: -0.000000001 },
  { fieldId: FIELD_IDS.date, fieldKey: 'launch_date', fieldType: 'DATE', value: '2026-10-25' },
  { fieldId: FIELD_IDS.dateTime, fieldKey: 'due_at', fieldType: 'DATETIME', value: '2026-10-25T15:30:00Z' },
  { fieldId: FIELD_IDS.flag, fieldKey: 'approved', fieldType: 'BOOLEAN', value: false },
  { fieldId: FIELD_IDS.single, fieldKey: 'stage', fieldType: 'SINGLE_SELECT', value: OPTION_IDS.build },
  { fieldId: FIELD_IDS.multi, fieldKey: 'labels', fieldType: 'MULTI_SELECT', value: [OPTION_IDS.frontend] },
  {
    fieldId: FIELD_IDS.user,
    fieldKey: 'reviewer',
    fieldType: 'USER',
    value: OTHER_MEMBER_ID,
    user: { id: OTHER_MEMBER_ID, displayName: '김철수' },
  },
];

describe('custom field values in a task form (FR-170, D-021)', () => {
  it('shows stored values in their inputs: plain decimals, the account time zone', () => {
    expect(formValuesFor(FIELDS, STORED, SEOUL)).toEqual({
      summary: '👍 한글',
      points: '-0.000000001',
      launch_date: '2026-10-25',
      due_at: '2026-10-26T00:30',
      approved: false,
      stage: OPTION_IDS.build,
      labels: [OPTION_IDS.frontend],
      reviewer: OTHER_MEMBER_ID,
    });
    expect(formValuesFor(FIELDS, [], SEOUL)).toEqual({
      summary: '',
      points: '',
      launch_date: '',
      due_at: '',
      approved: false,
      stage: '',
      labels: [],
      reviewer: '',
    });
  });

  it('turns every type into the contract value: number, UTC instant without fractions, option ids, user id', () => {
    const inputs = {
      summary: '첫 줄\n둘째 줄',
      points: '12345.123456789',
      launch_date: '2026-11-03',
      due_at: '2026-10-26T00:30',
      approved: true,
      stage: OPTION_IDS.launch,
      labels: [OPTION_IDS.backend, OPTION_IDS.design],
      reviewer: OTHER_MEMBER_ID,
    };
    expect(FIELDS.map((definition) => toInputValue(definition, inputs[definition.fieldKey as keyof typeof inputs], SEOUL))).toEqual([
      { fieldId: FIELD_IDS.text, fieldType: 'TEXT', value: '첫 줄\n둘째 줄' },
      { fieldId: FIELD_IDS.number, fieldType: 'NUMBER', value: 12345.123456789 },
      { fieldId: FIELD_IDS.date, fieldType: 'DATE', value: '2026-11-03' },
      { fieldId: FIELD_IDS.dateTime, fieldType: 'DATETIME', value: '2026-10-25T15:30:00Z' },
      { fieldId: FIELD_IDS.flag, fieldType: 'BOOLEAN', value: true },
      { fieldId: FIELD_IDS.single, fieldType: 'SINGLE_SELECT', value: OPTION_IDS.launch },
      { fieldId: FIELD_IDS.multi, fieldType: 'MULTI_SELECT', value: [OPTION_IDS.backend, OPTION_IDS.design] },
      { fieldId: FIELD_IDS.user, fieldType: 'USER', value: OTHER_MEMBER_ID },
    ]);
    // The number is sent as a JSON number, digits unchanged.
    expect(JSON.stringify(toInputValue(field('points'), '123456.123456789', SEOUL))).toContain('"value":123456.123456789');
  });

  it('clears with null — a multi-select with null, never an empty list (FR-171)', () => {
    expect(toInputValue(field('labels'), [], SEOUL)).toEqual({
      fieldId: FIELD_IDS.multi,
      fieldType: 'MULTI_SELECT',
      value: null,
    });
    expect(toInputValue(field('summary'), '   ', SEOUL).value).toBeNull();
    expect(toInputValue(field('due_at'), '', SEOUL).value).toBeNull();
  });

  it('creates with the filled inputs and every required checkbox (unchecked = false)', () => {
    const required = [
      customField({ id: FIELD_IDS.flag, fieldKey: 'approved', name: '승인됨', fieldType: 'BOOLEAN', required: true }),
      customField({ id: FIELD_IDS.text, fieldKey: 'summary', fieldType: 'TEXT' }),
      customField({ id: FIELD_IDS.number, fieldKey: 'points', fieldType: 'NUMBER' }),
    ];
    expect(createValueInputs(required, { approved: false, summary: '', points: '3' }, SEOUL)).toEqual([
      { fieldId: FIELD_IDS.flag, fieldType: 'BOOLEAN', value: false },
      { fieldId: FIELD_IDS.number, fieldType: 'NUMBER', value: 3 },
    ]);
    // An optional checkbox left unchecked is no value.
    expect(createValueInputs(FIELDS, formValuesFor(FIELDS, [], SEOUL), SEOUL)).toEqual([]);
  });

  it('updates with the changed inputs only, plus a required checkbox the task has no value for', () => {
    const base = formValuesFor(FIELDS, STORED, SEOUL);
    const values = { ...base, points: '', labels: [OPTION_IDS.frontend], summary: '👍 한글 수정' };
    expect(changedValueInputs(FIELDS, values, base, new Set(STORED.map((value) => value.fieldId)), SEOUL)).toEqual([
      { fieldId: FIELD_IDS.text, fieldType: 'TEXT', value: '👍 한글 수정' },
      { fieldId: FIELD_IDS.number, fieldType: 'NUMBER', value: null },
    ]);

    const requiredFlag = [customField({ id: FIELD_IDS.flag, fieldKey: 'approved', fieldType: 'BOOLEAN', required: true })];
    const empty = formValuesFor(requiredFlag, [], SEOUL);
    expect(changedValueInputs(requiredFlag, empty, empty, new Set(), SEOUL)).toEqual([
      { fieldId: FIELD_IDS.flag, fieldType: 'BOOLEAN', value: false },
    ]);
    // Stored already: nothing to send when it did not change.
    expect(changedValueInputs(requiredFlag, empty, empty, new Set([FIELD_IDS.flag]), SEOUL)).toEqual([]);
  });

  it('checks the contract rules before sending', () => {
    const definitions = [
      customField({ id: FIELD_IDS.text, fieldKey: 'summary', fieldType: 'TEXT', required: true }),
      field('points'),
      field('due_at'),
      field('labels'),
      field('launch_date'),
    ];
    const schema = customFieldValuesSchema(definitions);
    const issues = (values: Record<string, unknown>) => {
      const result = schema.safeParse(values);
      return result.success ? [] : result.error.issues.map((issue) => `${issue.path.join('.')}:${issue.message}`);
    };
    const valid = { summary: 'a', points: '', due_at: '', labels: [], launch_date: '' };

    expect(issues(valid)).toEqual([]);
    expect(issues({ ...valid, summary: '  ' })).toEqual(['summary:validation:customFieldRequired']);
    expect(issues({ ...valid, summary: 'a'.repeat(5000) })).toEqual([]);
    expect(issues({ ...valid, summary: '😀'.repeat(5001) })).toEqual(['summary:validation:customFieldTextTooLong']);
    expect(issues({ ...valid, points: '1.1234567891' })).toEqual(['points:validation:customFieldNumberOutOfRange']);
    expect(issues({ ...valid, points: '12abc' })).toEqual(['points:validation:customFieldNumberInvalid']);
    expect(issues({ ...valid, due_at: '2026-02-30T10:00' })).toEqual(['due_at:validation:customFieldDateTimeInvalid']);
    expect(issues({ ...valid, launch_date: '2026-02-30' })).toEqual(['launch_date:validation:dateInvalid']);
    expect(issues({ ...valid, launch_date: '0999-12-31' })).toEqual(['launch_date:validation:dateOutOfRange']);
    const ids = Array.from({ length: 51 }, (_, index) => `option-${index}`);
    expect(issues({ ...valid, labels: ids })).toEqual(['labels:validation:customFieldMultiSelectTooMany']);
  });

  it('judges a date and time by its UTC instant against the stored range (D-063)', () => {
    const schema = customFieldValuesSchema([field('due_at')], SEOUL);
    const problems = (value: string) => {
      const result = schema.safeParse({ due_at: value });
      return result.success ? [] : result.error.issues.map((issue) => issue.message);
    };

    // Just after midnight in Seoul is still the day before in UTC: the wall clock says 1000, the instant 0999.
    expect(problems('1000-01-01T00:30')).toEqual(['validation:dateOutOfRange']);
    expect(problems('1000-01-02T00:00')).toEqual([]);
    expect(problems('9999-12-31T23:59')).toEqual([]);
  });

  it('offers archived fields no input; an archived option the task holds is sent as it is (D-062)', () => {
    const archived = customField({ id: FIELD_IDS.archived, fieldKey: 'legacy', archived: true, position: 0 });
    expect(activeDefinitions([archived, ...FIELDS]).map((definition) => definition.fieldKey)).not.toContain('legacy');

    const multi = {
      ...field('labels'),
      options: [
        fieldOption({ id: OPTION_IDS.frontend, label: '프런트엔드' }),
        fieldOption({ id: OPTION_IDS.backend, label: '백엔드', archived: true, archivedAt: '2026-10-30T00:00:00Z' }),
      ],
    };
    const held = { labels: [OPTION_IDS.backend] };
    expect(
      changedValueInputs([multi], { labels: [OPTION_IDS.backend, OPTION_IDS.frontend] }, held, new Set([multi.id]), SEOUL),
    ).toEqual([
      { fieldId: FIELD_IDS.multi, fieldType: 'MULTI_SELECT', value: [OPTION_IDS.backend, OPTION_IDS.frontend] },
    ]);
  });
});

describe('following newer server data field by field (D-009)', () => {
  const base = { version: 3, values: { summary: 'A', points: '1' } };

  it('shows the server value in untouched inputs and moves to the new version', () => {
    const server = { version: 4, values: { summary: 'B', points: '1', stage: OPTION_IDS.plan } };
    expect(followServerFields(base, server, () => false)).toEqual({
      base: { version: 4, values: { summary: 'B', points: '1', stage: OPTION_IDS.plan } },
      // `stage` appeared meanwhile (a restored field): it starts from the server's value.
      resets: { summary: 'B', stage: OPTION_IDS.plan },
    });
  });

  it('keeps an input the user changed and stays on the old version when the server changed it too', () => {
    const server = { version: 4, values: { summary: 'B', points: '2' } };
    const followed = followServerFields(base, server, (fieldKey) => fieldKey === 'summary');
    expect(followed).toEqual({ base: { version: 3, values: { summary: 'A', points: '2' } }, resets: { points: '2' } });
  });

  it('moves on when the server changed only what the user did not touch', () => {
    const server = { version: 4, values: { summary: 'A', points: '2' } };
    expect(followServerFields(base, server, (fieldKey) => fieldKey === 'summary').base.version).toBe(4);
  });
});

describe('server error paths of custom field values (D-050, D-060)', () => {
  it('leads the key path and the id path of a field to the same input; the rest to the group', () => {
    const { inputs, mapping } = customFieldErrorMapping([field('points')]);
    expect(inputs).toEqual(['customFieldValues.points']);
    expect(mapping.fields).toEqual({ [`customFieldValues.${FIELD_IDS.number}`]: 'customFieldValues.points' });
    expect(mapping.groups['customFieldValues']?.target).toBe('root.customFieldValues');
  });

  it('reloads the definitions when the server names a field the form does not know or refuses for their sake', () => {
    const definitions = [field('points')];
    const named = (fieldPath: string, code: ApiError['code'] = 'VALIDATION_FAILED') =>
      new ApiError({ status: 400, code, fieldErrors: [{ field: fieldPath, code: 'REQUIRED', message: 'x' }] });

    expect(definitionsOutdated(named('customFieldValues.points'), definitions)).toBe(false);
    expect(definitionsOutdated(named(`customFieldValues.${FIELD_IDS.number}`), definitions)).toBe(false);
    expect(definitionsOutdated(named('customFieldValues.added_later'), definitions)).toBe(true);
    expect(definitionsOutdated(named('customFieldValues[0].fieldId'), definitions)).toBe(true);
    expect(definitionsOutdated(named('customFieldValues.points', 'CUSTOM_FIELD_OPTION_INVALID'), definitions)).toBe(true);
    expect(definitionsOutdated(named('title'), definitions)).toBe(false);
    expect(definitionsOutdated(new Error('network'), definitions)).toBe(false);
  });
});
