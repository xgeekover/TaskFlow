import type { resources } from '@/i18n/resources';

import { ApiError, type ErrorCode, type FieldErrorCode } from './errors';

type ApiErrorCatalog = (typeof resources)['ko']['apiErrors'];

/** A translation key under `apiErrors:code.*`; tsc rejects a key whose Korean message does not exist. */
export type ErrorCodeMessage = `apiErrors:code.${keyof ApiErrorCatalog['code']}`;
export type FieldErrorMessage = `apiErrors:field.${keyof ApiErrorCatalog['field']}`;

/**
 * Every contract `ErrorCode` (56, decision-log D-010/D-028) → its user message. The type is an exhaustive
 * `Record`: when the contract gains a code, `npm run gen:api` regenerates the union and tsc fails right here until a
 * message (in both languages — tests/i18n/keys.test.ts) is added. Messages never come from the problem `title`/`detail`.
 */
export const ERROR_CODE_MESSAGES: Record<ErrorCode, ErrorCodeMessage> = {
  VALIDATION_FAILED: 'apiErrors:code.VALIDATION_FAILED',
  MALFORMED_REQUEST: 'apiErrors:code.MALFORMED_REQUEST',
  PASSWORD_POLICY_VIOLATION: 'apiErrors:code.PASSWORD_POLICY_VIOLATION',
  PASSWORD_RESET_TOKEN_INVALID: 'apiErrors:code.PASSWORD_RESET_TOKEN_INVALID',
  CURRENT_PASSWORD_MISMATCH: 'apiErrors:code.CURRENT_PASSWORD_MISMATCH',
  AUTHENTICATION_REQUIRED: 'apiErrors:code.AUTHENTICATION_REQUIRED',
  INVALID_CREDENTIALS: 'apiErrors:code.INVALID_CREDENTIALS',
  ACCESS_DENIED: 'apiErrors:code.ACCESS_DENIED',
  CSRF_INVALID: 'apiErrors:code.CSRF_INVALID',
  RESOURCE_NOT_FOUND: 'apiErrors:code.RESOURCE_NOT_FOUND',
  METHOD_NOT_ALLOWED: 'apiErrors:code.METHOD_NOT_ALLOWED',
  VERSION_CONFLICT: 'apiErrors:code.VERSION_CONFLICT',
  EMAIL_ALREADY_REGISTERED: 'apiErrors:code.EMAIL_ALREADY_REGISTERED',
  MEMBER_ALREADY_EXISTS: 'apiErrors:code.MEMBER_ALREADY_EXISTS',
  DEPENDENCY_ALREADY_EXISTS: 'apiErrors:code.DEPENDENCY_ALREADY_EXISTS',
  CUSTOM_FIELD_KEY_DUPLICATE: 'apiErrors:code.CUSTOM_FIELD_KEY_DUPLICATE',
  TASK_ALREADY_IN_MILESTONE: 'apiErrors:code.TASK_ALREADY_IN_MILESTONE',
  PROJECT_ARCHIVED: 'apiErrors:code.PROJECT_ARCHIVED',
  TASK_ARCHIVED: 'apiErrors:code.TASK_ARCHIVED',
  PARENT_ARCHIVED: 'apiErrors:code.PARENT_ARCHIVED',
  STATUS_ARCHIVED: 'apiErrors:code.STATUS_ARCHIVED',
  MILESTONE_ARCHIVED: 'apiErrors:code.MILESTONE_ARCHIVED',
  COMMENT_DELETED: 'apiErrors:code.COMMENT_DELETED',
  PAYLOAD_TOO_LARGE: 'apiErrors:code.PAYLOAD_TOO_LARGE',
  UNSUPPORTED_MEDIA_TYPE: 'apiErrors:code.UNSUPPORTED_MEDIA_TYPE',
  FILE_TYPE_NOT_ALLOWED: 'apiErrors:code.FILE_TYPE_NOT_ALLOWED',
  USER_NOT_REGISTERED: 'apiErrors:code.USER_NOT_REGISTERED',
  NOT_WORKSPACE_MEMBER: 'apiErrors:code.NOT_WORKSPACE_MEMBER',
  LAST_OWNER_REQUIRED: 'apiErrors:code.LAST_OWNER_REQUIRED',
  PROJECT_OWNER_NOT_MANAGER: 'apiErrors:code.PROJECT_OWNER_NOT_MANAGER',
  PERSONAL_WORKSPACE_RESTRICTED: 'apiErrors:code.PERSONAL_WORKSPACE_RESTRICTED',
  TEAM_NOT_IN_WORKSPACE: 'apiErrors:code.TEAM_NOT_IN_WORKSPACE',
  LIMIT_EXCEEDED: 'apiErrors:code.LIMIT_EXCEEDED',
  INVALID_STATUS: 'apiErrors:code.INVALID_STATUS',
  INVALID_DEFAULT_STATUS: 'apiErrors:code.INVALID_DEFAULT_STATUS',
  STATUS_REPLACEMENT_REQUIRED: 'apiErrors:code.STATUS_REPLACEMENT_REQUIRED',
  LAST_ACTIVE_STATUS: 'apiErrors:code.LAST_ACTIVE_STATUS',
  TRANSITION_NOT_ALLOWED: 'apiErrors:code.TRANSITION_NOT_ALLOWED',
  INVALID_PARENT_TASK: 'apiErrors:code.INVALID_PARENT_TASK',
  ASSIGNEE_NOT_ALLOWED: 'apiErrors:code.ASSIGNEE_NOT_ALLOWED',
  PARTICIPANT_NOT_ALLOWED: 'apiErrors:code.PARTICIPANT_NOT_ALLOWED',
  INVALID_SCHEDULE: 'apiErrors:code.INVALID_SCHEDULE',
  SCHEDULE_DERIVED: 'apiErrors:code.SCHEDULE_DERIVED',
  DEPENDENCY_CYCLE: 'apiErrors:code.DEPENDENCY_CYCLE',
  TASK_NOT_IN_PROJECT: 'apiErrors:code.TASK_NOT_IN_PROJECT',
  CUSTOM_FIELD_NOT_IN_PROJECT: 'apiErrors:code.CUSTOM_FIELD_NOT_IN_PROJECT',
  CUSTOM_FIELD_TYPE_MISMATCH: 'apiErrors:code.CUSTOM_FIELD_TYPE_MISMATCH',
  CUSTOM_FIELD_OPTION_INVALID: 'apiErrors:code.CUSTOM_FIELD_OPTION_INVALID',
  CUSTOM_FIELD_ARCHIVED: 'apiErrors:code.CUSTOM_FIELD_ARCHIVED',
  CUSTOM_FIELD_REQUIRED: 'apiErrors:code.CUSTOM_FIELD_REQUIRED',
  CUSTOM_FIELD_VALUE_INVALID: 'apiErrors:code.CUSTOM_FIELD_VALUE_INVALID',
  INVALID_PARENT_COMMENT: 'apiErrors:code.INVALID_PARENT_COMMENT',
  PREVIEW_NOT_SUPPORTED: 'apiErrors:code.PREVIEW_NOT_SUPPORTED',
  WIKI_MOVE_INVALID: 'apiErrors:code.WIKI_MOVE_INVALID',
  WIKI_FILE_REFERENCE_INVALID: 'apiErrors:code.WIKI_FILE_REFERENCE_INVALID',
  RATE_LIMITED: 'apiErrors:code.RATE_LIMITED',
  INTERNAL_ERROR: 'apiErrors:code.INTERNAL_ERROR',
};

/** Every contract `FieldErrorCode` (8) → its message, exhaustive in the same way. */
export const FIELD_ERROR_MESSAGES: Record<FieldErrorCode, FieldErrorMessage> = {
  REQUIRED: 'apiErrors:field.REQUIRED',
  INVALID_FORMAT: 'apiErrors:field.INVALID_FORMAT',
  TOO_SHORT: 'apiErrors:field.TOO_SHORT',
  TOO_LONG: 'apiErrors:field.TOO_LONG',
  OUT_OF_RANGE: 'apiErrors:field.OUT_OF_RANGE',
  INVALID_VALUE: 'apiErrors:field.INVALID_VALUE',
  DUPLICATE: 'apiErrors:field.DUPLICATE',
  UNKNOWN_FIELD: 'apiErrors:field.UNKNOWN_FIELD',
};

const UNKNOWN_MESSAGE = 'apiErrors:unknown';
const NETWORK_MESSAGE = 'apiErrors:network';
const RATE_LIMITED_UNTIL_MESSAGE = 'apiErrors:rateLimitedUntil';

/** A screen may phrase a code more precisely for its own context (e.g. which limit `LIMIT_EXCEEDED` hit). */
export type ErrorMessageOverrides = Partial<Record<ErrorCode, string>>;

export interface ErrorDescription {
  /** Namespace-qualified translation key. */
  message: string;
  /** When a rate limit (429) ends, from `Retry-After`; the message then names this time. */
  retryAt: Date | null;
  /**
   * Shown with "general" errors (unexpected server errors, unknown codes, non-problem responses) so a user can quote
   * it to an administrator (requirements §7.1, FR-326). Domain errors a user can fix themselves do not show it.
   */
  traceId: string | null;
  code: ErrorCode | null;
}

function hasOwn<K extends string>(record: Record<K, unknown>, key: string): key is K {
  return Object.prototype.hasOwnProperty.call(record, key);
}

/** A message for a field-level code; an unknown code from a newer server gets the generic text. */
export function fieldErrorMessage(code: string): string {
  return hasOwn(FIELD_ERROR_MESSAGES, code) ? FIELD_ERROR_MESSAGES[code] : 'validation:invalid';
}

/** Maps anything a request can throw to a user message. Pure, so the mapping is testable without rendering. */
export function describeError(error: unknown, overrides: ErrorMessageOverrides = {}): ErrorDescription {
  if (!(error instanceof ApiError)) {
    // `fetch` rejects (TypeError) only when no HTTP answer arrived at all.
    return { message: NETWORK_MESSAGE, retryAt: null, traceId: null, code: null };
  }
  const { code, retryAt } = error;
  if (code === null || !hasOwn(ERROR_CODE_MESSAGES, code)) {
    return { message: UNKNOWN_MESSAGE, retryAt: null, traceId: error.traceId, code: null };
  }
  const override = overrides[code];
  if (override) {
    return { message: override, retryAt, traceId: null, code };
  }
  if (code === 'RATE_LIMITED' && retryAt) {
    return { message: RATE_LIMITED_UNTIL_MESSAGE, retryAt, traceId: null, code };
  }
  return {
    message: ERROR_CODE_MESSAGES[code],
    retryAt,
    traceId: code === 'INTERNAL_ERROR' ? error.traceId : null,
    code,
  };
}
