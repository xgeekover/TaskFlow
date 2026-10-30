import { z } from 'zod';

import { validationMessage } from '@/i18n/messages';
import { checkSchedule, optionalDateSchema } from '@/lib/form-values';
import { LIMITS } from '@/lib/limits';
import { codePointLength } from '@/lib/text';

import { PROJECT_STATUSES } from './api';

/** `CreateProjectRequest.name` / `UpdateProjectRequest.name`: 1–100 characters, not blank (pattern `\S`). */
export const projectNameSchema = z
  .string()
  .trim()
  .min(1, validationMessage('projectNameRequired'))
  .refine((value) => codePointLength(value) <= LIMITS.projectNameMax, validationMessage('projectNameTooLong'));

/** Optional description, at most 5,000 characters. */
export const projectDescriptionSchema = z
  .string()
  .refine(
    (value) => codePointLength(value) <= LIMITS.projectDescriptionMax,
    validationMessage('projectDescriptionTooLong'),
  );

/**
 * The project form (create dialog and settings): dates are `YYYY-MM-DD` or `''`, the team is a team id or `''` for
 * "no team". `startDate ≤ dueDate` (422 `INVALID_SCHEDULE` on the server — AC-023).
 */
export const projectFormSchema = z
  .object({
    name: projectNameSchema,
    description: projectDescriptionSchema,
    status: z.enum(PROJECT_STATUSES),
    startDate: optionalDateSchema,
    dueDate: optionalDateSchema,
    teamId: z.string(),
  })
  .superRefine((values, context) => checkSchedule(values.startDate, values.dueDate, context));

export type ProjectFormValues = z.infer<typeof projectFormSchema>;

export const PROJECT_FORM_FIELDS = ['name', 'description', 'status', 'startDate', 'dueDate', 'teamId'] as const;
