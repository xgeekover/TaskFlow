import type { ErrorNamespacePath, FieldPath, FieldValues, UseFormSetError } from 'react-hook-form';

import { ERROR_CODE_MESSAGES, fieldErrorMessage } from './error-messages';
import { ApiError, type ErrorCode } from './errors';

/** Where a group of inputs shows an error about the group as a whole — usually `root.<group>` (React Hook Form). */
export type ErrorTarget<T extends FieldValues> = FieldPath<T> | ErrorNamespacePath;

export interface ServerErrorGroup<T extends FieldValues> {
  /** Where the group's own error is kept, e.g. `root.customFieldValues`, shown above the group's inputs. */
  target: ErrorTarget<T>;
  /** The text for an error the group takes because no input of it matches; defaults to the per-field code's text. */
  message?: string;
}

export interface ServerErrorMapping<T extends FieldValues> {
  /**
   * Problem codes that are about one input, e.g. `EMAIL_ALREADY_REGISTERED` → `email`. The code's own message is shown
   * under that input (more precise than the generic field-code text).
   */
  codes?: Partial<Record<ErrorCode, FieldPath<T>>>;
  /** `fieldErrors[].field` paths whose form input has a different name. Same-named fields match by themselves. */
  fields?: Readonly<Record<string, FieldPath<T>>>;
  /**
   * Problem codes whose field errors read better as a text of their own than as the generic per-field code — e.g. 422
   * `CUSTOM_FIELD_OPTION_INVALID` at a custom field says "선택할 수 없는 옵션입니다", where `fieldErrors[].code` alone
   * would only say "허용되지 않는 값입니다". Placed this way, the problem code counts as shown.
   */
  fieldMessages?: Partial<Record<ErrorCode, string>>;
  /**
   * Server paths below a top-level name (`customFieldValues…`) that no input of the form takes — an index path such as
   * `customFieldValues[0].fieldId`, or a field the form has no input for (yet) — are shown as an error of the whole
   * group instead of being dropped or only summarised above the form.
   */
  groups?: Readonly<Record<string, ServerErrorGroup<T>>>;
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
 * @returns `true` when every part of the error is now shown at an input (or at its group). When `false`, the caller
 *   shows the error above the form as well (e.g. `INVALID_CREDENTIALS`, `RATE_LIMITED`, or a field this form has no
 *   input for).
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
  // Inputs first, then groups: the first input with an error takes the focus (a group's error has nothing to focus).
  const inputTargets = new Map<FieldPath<T>, string>();
  const groupTargets = new Map<ErrorTarget<T>, string>();
  const codeField = error.code ? mapping.codes?.[error.code] : undefined;
  const codeMessage = error.code ? mapping.fieldMessages?.[error.code] : undefined;
  if (error.code && codeField) {
    inputTargets.set(codeField, ERROR_CODE_MESSAGES[error.code]);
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
    if (field) {
      if (!inputTargets.has(field)) {
        inputTargets.set(field, codeMessage ?? fieldErrorMessage(fieldError.code));
      }
      continue;
    }
    const group = path === null ? undefined : mapping.groups?.[topLevelName(path)];
    if (!group) {
      unplaced += 1;
    } else if (!groupTargets.has(group.target)) {
      groupTargets.set(group.target, group.message ?? codeMessage ?? fieldErrorMessage(fieldError.code));
    }
  }
  let first = true;
  for (const [field, message] of inputTargets) {
    setError(field, { type: 'server', message }, { shouldFocus: first });
    first = false;
  }
  for (const [target, message] of groupTargets) {
    setError(target, { type: 'server', message });
  }
  const placed = inputTargets.size + groupTargets.size;
  // A problem code that names no field (e.g. 422 on the whole request) still needs a message above the form.
  const codeShown =
    codeField !== undefined || error.code === 'VALIDATION_FAILED' || (codeMessage !== undefined && placed > 0);
  return placed > 0 && unplaced === 0 && codeShown;
}
