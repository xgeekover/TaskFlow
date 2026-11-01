import { z } from 'zod';

import { optionalDateSchema } from '@/lib/form-values';
import { LIMITS } from '@/lib/limits';
import { codePointLength } from '@/lib/text';

/**
 * The milestone form (`CreateMilestoneRequest` / `UpdateMilestoneRequest`): a name of 1–100 characters that is not
 * blank (pattern `\S`), a due date — required, a real date in the range the API accepts (D-063) — and an optional
 * description of at most 2,000. Messages are translation keys of the `milestone` namespace.
 */
export const milestoneFormSchema = z.object({
  name: z
    .string()
    .trim()
    .min(1, 'milestone:form.nameRequired')
    .refine((value) => codePointLength(value) <= LIMITS.milestoneNameMax, 'milestone:form.nameTooLong'),
  dueDate: optionalDateSchema.refine((value) => value !== '', 'milestone:form.dueDateRequired'),
  description: z
    .string()
    .refine((value) => codePointLength(value) <= LIMITS.milestoneDescriptionMax, 'milestone:form.descriptionTooLong'),
});

export type MilestoneFormValues = z.infer<typeof milestoneFormSchema>;

export const MILESTONE_FORM_FIELDS = ['name', 'dueDate', 'description'] as const satisfies readonly (keyof MilestoneFormValues)[];
