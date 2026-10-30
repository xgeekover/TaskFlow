import { z } from 'zod';

import { validationMessage } from '@/i18n/messages';
import { LIMITS } from '@/lib/limits';
import { codePointLength } from '@/lib/text';

/** `CreateTeamRequest.name` / `UpdateTeamRequest.name`: 1–100 characters, not blank. */
export const teamNameSchema = z
  .string()
  .trim()
  .min(1, validationMessage('teamNameRequired'))
  .refine((value) => codePointLength(value) <= LIMITS.teamNameMax, validationMessage('teamNameTooLong'));

/** Optional description, at most 1,000 characters. */
export const teamDescriptionSchema = z
  .string()
  .refine((value) => codePointLength(value) <= LIMITS.teamDescriptionMax, validationMessage('teamDescriptionTooLong'));

export const teamFormSchema = z.object({ name: teamNameSchema, description: teamDescriptionSchema });

export type TeamFormValues = z.infer<typeof teamFormSchema>;
