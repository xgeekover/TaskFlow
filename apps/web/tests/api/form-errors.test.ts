import type { FieldValues, UseFormSetError } from 'react-hook-form';
import { describe, expect, it, vi } from 'vitest';

import { ApiError, type ApiErrorInit } from '@/api/errors';
import { applyServerErrors } from '@/api/form-errors';

interface Form extends FieldValues {
  title: string;
  customFieldValues: Record<string, string>;
}

function refusal(init: Omit<ApiErrorInit, 'status'> & { status?: number }): ApiError {
  return new ApiError({ status: 400, ...init });
}

function recorder() {
  const setError = vi.fn<UseFormSetError<Form>>();
  const calls = () => setError.mock.calls.map(([name, error, options]) => ({ name, message: error.message, options }));
  return { setError, calls };
}

const INPUTS = ['title', 'customFieldValues.points'] as const;

describe('server errors at the inputs (api/form-errors.ts)', () => {
  it('shows a problem code of its own at the inputs and counts it as shown', () => {
    const { setError, calls } = recorder();
    const error = refusal({
      status: 422,
      code: 'CUSTOM_FIELD_OPTION_INVALID',
      fieldErrors: [{ field: 'customFieldValues.points', code: 'INVALID_VALUE', message: 'x' }],
    });

    const shown = applyServerErrors(error, setError, INPUTS, {
      fieldMessages: { CUSTOM_FIELD_OPTION_INVALID: 'apiErrors:code.CUSTOM_FIELD_OPTION_INVALID' },
    });

    expect(shown).toBe(true);
    expect(calls()).toEqual([
      {
        name: 'customFieldValues.points',
        message: 'apiErrors:code.CUSTOM_FIELD_OPTION_INVALID',
        options: { shouldFocus: true },
      },
    ]);
  });

  it('without its own text, a 422 at an input still asks for the summary above the form', () => {
    const { setError } = recorder();
    const error = refusal({
      status: 422,
      code: 'CUSTOM_FIELD_OPTION_INVALID',
      fieldErrors: [{ field: 'customFieldValues.points', code: 'INVALID_VALUE', message: 'x' }],
    });

    expect(applyServerErrors(error, setError, INPUTS)).toBe(false);
  });

  it('gives a group the paths no input takes, after the inputs (which keep the focus)', () => {
    const { setError, calls } = recorder();
    const error = refusal({
      code: 'VALIDATION_FAILED',
      fieldErrors: [
        { field: 'customFieldValues[0].fieldId', code: 'REQUIRED', message: 'x' },
        { field: 'title', code: 'TOO_LONG', message: 'x' },
        { field: 'customFieldValues.unknown_key', code: 'REQUIRED', message: 'x' },
      ],
    });

    const shown = applyServerErrors(error, setError, INPUTS, {
      groups: { customFieldValues: { target: 'root.customFieldValues', message: 'customField:values.groupError' } },
    });

    expect(shown).toBe(true);
    expect(calls()).toEqual([
      { name: 'title', message: 'apiErrors:field.TOO_LONG', options: { shouldFocus: true } },
      { name: 'root.customFieldValues', message: 'customField:values.groupError', options: undefined },
    ]);
  });

  it('leaves a path outside every input and group unplaced', () => {
    const { setError, calls } = recorder();
    const error = refusal({
      code: 'VALIDATION_FAILED',
      fieldErrors: [{ field: 'participantIds[1]', code: 'DUPLICATE', message: 'x' }],
    });

    expect(applyServerErrors(error, setError, INPUTS, { groups: { customFieldValues: { target: 'root.x' } } })).toBe(
      false,
    );
    expect(calls()).toEqual([]);
  });

  it('maps another spelling of a path to its input (the id path of a custom field — D-060)', () => {
    const { setError, calls } = recorder();
    const error = refusal({
      code: 'VALIDATION_FAILED',
      fieldErrors: [{ field: 'customFieldValues.0192f5d0-0000-7000-8000-000000000102', code: 'OUT_OF_RANGE', message: 'x' }],
    });

    const shown = applyServerErrors(error, setError, INPUTS, {
      fields: { 'customFieldValues.0192f5d0-0000-7000-8000-000000000102': 'customFieldValues.points' },
    });

    expect(shown).toBe(true);
    expect(calls()).toEqual([
      { name: 'customFieldValues.points', message: 'apiErrors:field.OUT_OF_RANGE', options: { shouldFocus: true } },
    ]);
  });
});
