import { z } from 'zod';

import { LIMITS } from '@/lib/limits';
import { codePointLength } from '@/lib/text';

/**
 * `CreateCommentRequest.body` / `UpdateCommentRequest.body`: plain text of 1–10,000 characters (code points — the
 * contract's unit) with at least one that is not white space (`pattern: '\S'`). The text is sent as typed — not
 * trimmed, so line breaks and indentation stay.
 */
export const commentBodySchema = z
  .string()
  .refine((value) => /\S/.test(value), 'comment:form.bodyRequired')
  .refine((value) => codePointLength(value) <= LIMITS.commentBodyMax, 'comment:form.bodyTooLong');

export const commentFormSchema = z.object({ body: commentBodySchema });

export type CommentFormValues = z.infer<typeof commentFormSchema>;
