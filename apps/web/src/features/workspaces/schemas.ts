import { z } from 'zod';

import { validationMessage } from '@/i18n/messages';
import { LIMITS } from '@/lib/limits';
import { codePointLength } from '@/lib/text';

/** `CreateWorkspaceRequest.name` / `UpdateWorkspaceRequest.name`: 1–100 characters, not blank (pattern `\S`). */
export const workspaceNameSchema = z
  .string()
  .trim()
  .min(1, validationMessage('workspaceNameRequired'))
  .refine((value) => codePointLength(value) <= LIMITS.workspaceNameMax, validationMessage('workspaceNameTooLong'));

/** Optional description, at most 1,000 characters. */
export const workspaceDescriptionSchema = z
  .string()
  .refine(
    (value) => codePointLength(value) <= LIMITS.workspaceDescriptionMax,
    validationMessage('workspaceDescriptionTooLong'),
  );

/** An empty description is sent as `null` (the contract's "no description"), not as an empty string. */
export function descriptionForRequest(value: string): string | null {
  return value.trim() === '' ? null : value;
}
