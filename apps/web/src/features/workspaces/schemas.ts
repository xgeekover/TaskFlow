import { z } from 'zod';

import { type AttachmentLimits, parseWholeNumber, type SizeUnit, unitToBytes } from '@/features/attachments/limits';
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

/** The workspace's own limits as stored (`null` — not set), in bytes: `Workspace.attachmentMaxFileSizeBytes` / `attachmentQuotaBytes`. */
export interface StoredAttachmentLimits {
  maxFileSizeBytes: number | null;
  quotaBytes: number | null;
}

/**
 * The workspace attachment-limits form (D-149): the per-file limit in whole MB, the quota as a whole number in the
 * chosen unit (MB or GB — user decision OQ1). An empty input clears the setting (the server value applies). A typed
 * value is a whole number of at least 1 whose bytes are at most the server value (exactly the server value is
 * allowed, like the server). The value already stored is never refused here, even when an operator has since lowered
 * the server value below it: an unchanged value is not sent, and the server does not check it again — so a change to
 * the other limit can still be saved (like `AdminProjectLimitDialog`). The server still decides (422 — e.g. lowering
 * the file limit below a project override, which this form cannot know).
 */
export function attachmentLimitsSchema(
  server: Pick<AttachmentLimits, 'serverMaxFileSizeBytes' | 'serverQuotaBytes'>,
  stored: StoredAttachmentLimits,
) {
  return z
    .object({
      maxFileMb: z.string(),
      quota: z.string(),
      quotaUnit: z.enum(['MB', 'GB'] as const satisfies readonly SizeUnit[]),
    })
    .superRefine((values, ctx) => {
      const check = (
        path: 'maxFileMb' | 'quota',
        text: string,
        unit: SizeUnit,
        serverBytes: number,
        storedBytes: number | null,
      ) => {
        const value = parseWholeNumber(text);
        if (value === null) {
          return;
        }
        if (Number.isNaN(value) || value < 1) {
          ctx.addIssue({ code: 'custom', path: [path], message: validationMessage('attachmentLimitWholeNumber') });
          return;
        }
        const bytes = unitToBytes(value, unit);
        if (bytes > serverBytes && bytes !== storedBytes) {
          ctx.addIssue({ code: 'custom', path: [path], message: validationMessage('attachmentLimitAboveServer') });
        }
      };
      check('maxFileMb', values.maxFileMb, 'MB', server.serverMaxFileSizeBytes, stored.maxFileSizeBytes);
      check('quota', values.quota, values.quotaUnit, server.serverQuotaBytes, stored.quotaBytes);
    });
}
