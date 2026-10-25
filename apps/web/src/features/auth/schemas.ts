import { z } from 'zod';

import { validationMessage } from '@/i18n/messages';
import { LIMITS } from '@/lib/limits';
import { codePointLength, utf8ByteLength } from '@/lib/text';

/**
 * Client-side checks with the same limits as the contract request schemas (the server stays the authority — these
 * only spare a round trip). Messages are translation keys; see `useTranslateMessage`.
 */

/** Trimmed, then 1–254 characters in email format (`RegisterRequest.email`, `LoginRequest.email` …). */
export const emailSchema = z
  .string()
  .trim()
  .min(1, validationMessage('emailRequired'))
  .max(LIMITS.emailMax, validationMessage('emailTooLong'))
  .pipe(z.email(validationMessage('emailInvalid')));

/** Trimmed display name: not blank, at most 50 characters (`displayName`, pattern `\S`). */
export const displayNameSchema = z
  .string()
  .trim()
  .min(1, validationMessage('displayNameRequired'))
  .refine((value) => codePointLength(value) <= LIMITS.displayNameMax, validationMessage('displayNameTooLong'));

/** Sign-in and current-password fields: the policy is not re-checked there, only an upper bound (contract). */
export const existingPasswordSchema = (requiredKey: 'passwordRequired' | 'currentPasswordRequired') =>
  z
    .string()
    .min(1, validationMessage(requiredKey))
    .refine((value) => codePointLength(value) <= LIMITS.loginPasswordMax, validationMessage('passwordTooLong'));

/**
 * The new-password policy (D-012): 8–64 characters (`VALIDATION_FAILED` on the server), at most 72 UTF-8 bytes and
 * not the email (`PASSWORD_POLICY_VIOLATION`). The email comparison ignores case and surrounding spaces, a little
 * stricter than an exact comparison, so the server never has to reject such a password.
 * Adds at most one issue, the first rule broken, at `path`.
 */
export function checkNewPassword(
  password: string,
  context: z.RefinementCtx,
  path: string,
  email?: string,
): void {
  let message: string | null = null;
  const length = codePointLength(password);
  if (length === 0) {
    message = validationMessage('passwordRequired');
  } else if (length < LIMITS.passwordMin || length > LIMITS.passwordMax) {
    message = validationMessage('passwordLength');
  } else if (utf8ByteLength(password) > LIMITS.passwordMaxBytes) {
    message = validationMessage('passwordBytes');
  } else if (email && password.trim().toLowerCase() === email.trim().toLowerCase()) {
    message = validationMessage('passwordSameAsEmail');
  }
  if (message) {
    context.addIssue({ code: 'custom', path: [path], message });
  }
}

/** The "type it again" field next to a new password. */
export function checkPasswordConfirmation(
  password: string,
  confirmation: string,
  context: z.RefinementCtx,
  path: string,
): void {
  if (confirmation === '') {
    context.addIssue({ code: 'custom', path: [path], message: validationMessage('passwordConfirmRequired') });
  } else if (confirmation !== password) {
    context.addIssue({ code: 'custom', path: [path], message: validationMessage('passwordMismatch') });
  }
}
