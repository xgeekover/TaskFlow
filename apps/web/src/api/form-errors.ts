import type { FieldPath, FieldValues, UseFormSetError } from 'react-hook-form';

import { ERROR_CODE_MESSAGES, fieldErrorMessage } from './error-messages';
import { ApiError, type ErrorCode } from './errors';

export interface ServerErrorMapping<T extends FieldValues> {
  /**
   * Problem codes that are about one input, e.g. `EMAIL_ALREADY_REGISTERED` → `email`. The code's own message is shown
   * under that input (more precise than the generic field-code text).
   */
  codes?: Partial<Record<ErrorCode, FieldPath<T>>>;
  /** `fieldErrors[].field` paths whose form input has a different name. Same-named fields match by themselves. */
  fields?: Readonly<Record<string, FieldPath<T>>>;
}

/** `participantIds[2]` / `settings.decimalPlaces` → `participantIds` / `settings`. */
function topLevelName(path: string): string {
  return path.split(/[.[]/, 1)[0] ?? path;
}

/**
 * Shows a server error next to the inputs it concerns (requirements §7.1: input errors under the field, values kept),
 * focusing the first one (NFR-083).
 *
 * @param formFields the form's input names; server paths outside this list cannot be shown next to an input
 * @returns `true` when every part of the error is now shown at an input. When `false`, the caller shows the error
 *   above the form as well (e.g. `INVALID_CREDENTIALS`, `RATE_LIMITED`, or a field this form has no input for).
 */
export function applyServerErrors<T extends FieldValues>(
  error: unknown,
  setError: UseFormSetError<T>,
  formFields: readonly FieldPath<T>[],
  mapping: ServerErrorMapping<T> = {},
): boolean {
  if (!(error instanceof ApiError)) {
    return false;
  }
  const targets = new Map<FieldPath<T>, string>();
  const codeField = error.code ? mapping.codes?.[error.code] : undefined;
  if (error.code && codeField) {
    targets.set(codeField, ERROR_CODE_MESSAGES[error.code]);
  }
  let unplaced = 0;
  for (const fieldError of error.fieldErrors) {
    const path = fieldError.field;
    const field =
      path === null
        ? undefined
        : (mapping.fields?.[path] ??
          formFields.find((name) => name === path) ??
          formFields.find((name) => name === topLevelName(path)));
    if (!field) {
      unplaced += 1;
    } else if (!targets.has(field)) {
      targets.set(field, fieldErrorMessage(fieldError.code));
    }
  }
  let first = true;
  for (const [field, message] of targets) {
    setError(field, { type: 'server', message }, { shouldFocus: first });
    first = false;
  }
  // A problem code that names no field (e.g. 422 on the whole request) still needs a message above the form.
  const codeShown = codeField !== undefined || error.code === 'VALIDATION_FAILED';
  return targets.size > 0 && unplaced === 0 && codeShown;
}
