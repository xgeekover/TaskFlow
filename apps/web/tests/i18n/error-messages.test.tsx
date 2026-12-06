import { render, screen } from '@testing-library/react';
import { act } from 'react';
import { beforeEach, describe, expect, expectTypeOf, it } from 'vitest';

import {
  describeError,
  ERROR_CODE_MESSAGES,
  type ErrorCodeMessage,
  FIELD_ERROR_MESSAGES,
  fieldErrorMessage,
} from '@/api/error-messages';
import { ApiError, type ErrorCode, type FieldErrorCode } from '@/api/errors';
import { AppProviders } from '@/app/providers/AppProviders';
import { ErrorAlert } from '@/components/ErrorAlert';
import { changeLanguage, i18n } from '@/i18n/i18n';
import type koApiErrors from '@/i18n/ko/apiErrors.json';

import { createTestQueryClient } from '../test-utils';

describe('error code → message mapping (D-028, NFR-063, I-4)', () => {
  it('is exhaustive over the contract enums — checked by tsc (`npm run typecheck`)', () => {
    // Same key sets as the generated contract unions: a new ErrorCode without a message fails compilation.
    expectTypeOf<keyof typeof ERROR_CODE_MESSAGES>().toEqualTypeOf<ErrorCode>();
    expectTypeOf<keyof typeof FIELD_ERROR_MESSAGES>().toEqualTypeOf<FieldErrorCode>();
    // The Korean catalogue (source of the key types) has exactly one message per contract code.
    expectTypeOf<keyof (typeof koApiErrors)['code']>().toEqualTypeOf<ErrorCode>();
    expectTypeOf<keyof (typeof koApiErrors)['field']>().toEqualTypeOf<FieldErrorCode>();

    // @ts-expect-error — a mapping that misses a code must not compile (proves the Record is exhaustive).
    const incomplete: Record<ErrorCode, ErrorCodeMessage> = { VALIDATION_FAILED: 'apiErrors:code.VALIDATION_FAILED' };
    expect(Object.keys(incomplete)).toHaveLength(1);
  });

  it('covers the 57 error codes and 8 field codes of the contract', () => {
    // 56 → 57: SCHEDULE_DERIVED (WBS-06, D-129 — a summary task's dates are derived from its subtasks).
    expect(Object.keys(ERROR_CODE_MESSAGES)).toHaveLength(57);
    expect(Object.keys(FIELD_ERROR_MESSAGES)).toHaveLength(8);
  });

  it('has a Korean and an English message for every code', () => {
    const keys = [...Object.values(ERROR_CODE_MESSAGES), ...Object.values(FIELD_ERROR_MESSAGES)];
    for (const language of ['ko', 'en']) {
      // Read each language's own resources: `exists`/`t` would silently fall back to Korean.
      const missing = keys.filter((key) => {
        const [namespace = '', path = ''] = key.split(':');
        const text: unknown = i18n.getResource(language, namespace, path);
        return typeof text !== 'string' || text.trim() === '';
      });
      expect({ language, missing }).toEqual({ language, missing: [] });
    }
  });

  it('maps every code to its own key (no copy-paste slip)', () => {
    for (const [code, key] of Object.entries(ERROR_CODE_MESSAGES)) {
      expect(key).toBe(`apiErrors:code.${code}`);
    }
  });
});

describe('describeError', () => {
  it('uses the code, never the developer-facing title or detail', () => {
    const error = new ApiError({ status: 409, code: 'VERSION_CONFLICT', title: 'Version conflict', detail: 'x' });
    expect(describeError(error)).toEqual({
      message: 'apiErrors:code.VERSION_CONFLICT',
      retryAt: null,
      traceId: null,
      code: 'VERSION_CONFLICT',
    });
  });

  it('falls back to a generic message with the trace ID for a code this build does not know', () => {
    const error = new ApiError({ status: 418, code: 'BRAND_NEW_CODE' as ErrorCode, traceId: 'trace-9' });
    expect(describeError(error)).toMatchObject({ message: 'apiErrors:unknown', traceId: 'trace-9', code: null });
  });

  it('treats a response without a problem body as unknown, and a failed fetch as a network error', () => {
    expect(describeError(new ApiError({ status: 502 }))).toMatchObject({ message: 'apiErrors:unknown' });
    expect(describeError(new TypeError('Failed to fetch'))).toMatchObject({ message: 'apiErrors:network' });
  });

  it('maps the two wiki codes (D-127) to their own messages as user-fixable domain errors', () => {
    for (const code of ['WIKI_MOVE_INVALID', 'WIKI_FILE_REFERENCE_INVALID'] as const) {
      const described = describeError(new ApiError({ status: 422, code, traceId: 'trace-wiki' }));
      expect(described).toEqual({ message: `apiErrors:code.${code}`, retryAt: null, traceId: null, code });
      const ko: unknown = i18n.getResource('ko', 'apiErrors', `code.${code}`);
      const en: unknown = i18n.getResource('en', 'apiErrors', `code.${code}`);
      expect(typeof ko === 'string' && typeof en === 'string' && ko !== en).toBe(true);
    }
  });

  it('maps SCHEDULE_DERIVED (D-129) to its own message as a user-fixable domain error', () => {
    const described = describeError(new ApiError({ status: 422, code: 'SCHEDULE_DERIVED', traceId: 'trace-wbs' }));
    expect(described).toEqual({
      message: 'apiErrors:code.SCHEDULE_DERIVED',
      retryAt: null,
      traceId: null,
      code: 'SCHEDULE_DERIVED',
    });
    const ko: unknown = i18n.getResource('ko', 'apiErrors', 'code.SCHEDULE_DERIVED');
    const en: unknown = i18n.getResource('en', 'apiErrors', 'code.SCHEDULE_DERIVED');
    expect(typeof ko === 'string' && typeof en === 'string' && ko !== en).toBe(true);
    // Not the generic schedule message: the user can't fix this by picking other dates.
    expect(described.message).not.toBe('apiErrors:code.INVALID_SCHEDULE');
  });

  it('shows the trace ID for unexpected server errors only', () => {
    expect(describeError(new ApiError({ status: 500, code: 'INTERNAL_ERROR', traceId: 't-1' })).traceId).toBe('t-1');
    expect(describeError(new ApiError({ status: 422, code: 'LIMIT_EXCEEDED', traceId: 't-2' })).traceId).toBeNull();
  });

  it('names the retry time of a rate limit when the server sent Retry-After', () => {
    const error = new ApiError({ status: 429, code: 'RATE_LIMITED', retryAfterSeconds: 60, receivedAt: 0 });
    expect(describeError(error)).toMatchObject({ message: 'apiErrors:rateLimitedUntil', retryAt: new Date(60_000) });
    expect(describeError(new ApiError({ status: 429, code: 'RATE_LIMITED' })).message).toBe(
      'apiErrors:code.RATE_LIMITED',
    );
  });

  it('lets a screen phrase a code for its context', () => {
    const error = new ApiError({ status: 422, code: 'LIMIT_EXCEEDED' });
    expect(describeError(error, { LIMIT_EXCEEDED: 'workspace:create.limitExceeded' }).message).toBe(
      'workspace:create.limitExceeded',
    );
  });

  it('maps field codes, with a generic message for unknown ones', () => {
    expect(fieldErrorMessage('TOO_LONG')).toBe('apiErrors:field.TOO_LONG');
    expect(fieldErrorMessage('SOMETHING_NEW')).toBe('validation:invalid');
  });
});

describe('ErrorAlert', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  function renderAlert(error: unknown) {
    return render(
      <AppProviders queryClient={createTestQueryClient()} env="test">
        <ErrorAlert error={error} />
      </AppProviders>,
    );
  }

  it('shows the current language message and follows a language switch (AC-328)', async () => {
    renderAlert(new ApiError({ status: 409, code: 'VERSION_CONFLICT' }));

    expect(screen.getByRole('alert')).toHaveTextContent('다른 곳에서 먼저 변경되었습니다');
    expect(screen.queryByText('VERSION_CONFLICT')).not.toBeInTheDocument();

    await act(() => changeLanguage('en'));
    expect(screen.getByRole('alert')).toHaveTextContent('This was changed somewhere else first');
  });

  it('shows the generic message and the trace ID for an unknown code (AC-328, FR-326)', () => {
    renderAlert(new ApiError({ status: 500, code: 'NOT_IN_THIS_BUILD' as ErrorCode, traceId: 'trace-77' }));

    expect(screen.getByRole('alert')).toHaveTextContent('알 수 없는 오류가 발생했습니다.');
    expect(screen.getByText('오류 추적 ID: trace-77')).toBeInTheDocument();
  });
});
