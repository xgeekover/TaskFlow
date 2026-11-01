import { z } from 'zod';

import type { CustomFieldDefinition } from '@/features/custom-fields/api';
import { customFieldValuesSchema } from '@/features/custom-fields/values';
import { validationMessage } from '@/i18n/messages';
import { checkSchedule, optionalDateSchema } from '@/lib/form-values';
import { LIMITS } from '@/lib/limits';
import { codePointLength } from '@/lib/text';

import { PRIORITIES } from './api';

/** `CreateTaskRequest.title`: 1–200 characters, not blank (pattern `\S` — AC-042). */
export const taskTitleSchema = z
  .string()
  .trim()
  .min(1, validationMessage('taskTitleRequired'))
  .refine((value) => codePointLength(value) <= LIMITS.taskTitleMax, validationMessage('taskTitleTooLong'));

/** Plain text (never rendered as HTML), at most 20,000 characters. */
export const taskDescriptionSchema = z
  .string()
  .refine((value) => codePointLength(value) <= LIMITS.taskDescriptionMax, validationMessage('taskDescriptionTooLong'));

/** At most 50 participants (D-047, contract `maxItems`); duplicates are impossible in a multi-select. */
export const participantIdsSchema = z
  .array(z.string())
  .max(LIMITS.taskParticipantsMax, validationMessage('participantsTooMany'));

const taskFields = {
  title: taskTitleSchema,
  description: taskDescriptionSchema,
  /** `''` = the project's default status (create only — the contract default). */
  statusId: z.string(),
  /** `''` = unassigned. */
  assigneeId: z.string(),
  priority: z.enum(PRIORITIES),
  startDate: optionalDateSchema,
  dueDate: optionalDateSchema,
};

/** The basic fields of the create form (FR-041). */
export const createTaskSchema = z
  .object({ ...taskFields, participantIds: participantIdsSchema })
  .superRefine((values, context) => checkSchedule(values.startDate, values.dueDate, context));

export type CreateTaskValues = z.infer<typeof createTaskSchema>;

/**
 * The whole create form: the basic fields and an input per active custom field of the project (FR-168~170), checked
 * against the definitions loaded with the form.
 */
export function createTaskFormSchema(definitions: readonly CustomFieldDefinition[], timeZone?: string) {
  return z
    .object({
      ...taskFields,
      participantIds: participantIdsSchema,
      customFieldValues: customFieldValuesSchema(definitions, timeZone),
    })
    .superRefine((values, context) => checkSchedule(values.startDate, values.dueDate, context));
}

export type CreateTaskFormValues = z.infer<ReturnType<typeof createTaskFormSchema>>;

/** The detail form; participants are replaced separately with `PUT …/participants` (contract `updateTask`). */
export const editTaskSchema = z
  .object(taskFields)
  .superRefine((values, context) => checkSchedule(values.startDate, values.dueDate, context));

export type EditTaskValues = z.infer<typeof editTaskSchema>;

export const EDIT_TASK_FIELDS = [
  'title',
  'description',
  'statusId',
  'assigneeId',
  'priority',
  'startDate',
  'dueDate',
] as const satisfies readonly (keyof EditTaskValues)[];

export const CREATE_TASK_FIELDS = [...EDIT_TASK_FIELDS, 'participantIds'] as const;

/** The quick add box: a title is all it takes (FR-042). */
export const quickAddSchema = z.object({ title: taskTitleSchema });
