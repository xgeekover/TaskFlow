import { z } from 'zod';

import { colorSchema } from '@/features/workflow/schemas';
import { validationMessage } from '@/i18n/messages';
import { LIMITS } from '@/lib/limits';
import { codePointLength } from '@/lib/text';

import { CUSTOM_FIELD_TYPES, hasOptions } from './api';

/** `fieldKey`: a lower-case letter, then 1–49 lower-case letters, digits or `_` (contract pattern, D-021). */
export const FIELD_KEY_PATTERN = /^[a-z][a-z0-9_]{1,49}$/;

export const fieldKeySchema = z
  .string()
  .trim()
  .refine((value) => FIELD_KEY_PATTERN.test(value), validationMessage('fieldKeyInvalid'));

/** Field name: 1–100 characters, not blank. */
export const fieldNameSchema = z
  .string()
  .trim()
  .min(1, validationMessage('fieldNameRequired'))
  .refine((value) => codePointLength(value) <= LIMITS.customFieldNameMax, validationMessage('fieldNameTooLong'));

/** Option label: 1–100 characters, not blank. */
export const optionLabelSchema = z
  .string()
  .trim()
  .min(1, validationMessage('optionLabelRequired'))
  .refine((value) => codePointLength(value) <= LIMITS.customFieldOptionLabelMax, validationMessage('optionLabelTooLong'));

/**
 * The field dialog. Key and type are chosen on creation only — they never change afterwards (D-021), so editing keeps
 * them as they are. Settings are per type (`multiline` for TEXT, `decimalPlaces` for NUMBER — display hints only); a
 * new select field may start with options. What does not belong to the chosen type is not checked and not sent.
 */
export const fieldFormSchema = z
  .object({
    fieldKey: fieldKeySchema,
    name: fieldNameSchema,
    fieldType: z.enum(CUSTOM_FIELD_TYPES),
    required: z.boolean(),
    multiline: z.boolean(),
    /** `''` = shown as typed, `'0'`–`'9'` = that many decimals. */
    decimalPlaces: z.string(),
    options: z.array(z.object({ label: z.string() })),
  })
  .superRefine((values, context) => {
    if (!hasOptions(values.fieldType)) {
      return;
    }
    if (values.options.length > LIMITS.activeOptionsPerFieldMax) {
      context.addIssue({ code: 'custom', path: ['options'], message: validationMessage('optionsTooMany') });
    }
    values.options.forEach((option, index) => {
      const result = optionLabelSchema.safeParse(option.label);
      if (!result.success) {
        context.addIssue({
          code: 'custom',
          path: ['options', index, 'label'],
          message: result.error.issues[0]?.message ?? validationMessage('invalid'),
        });
      }
    });
  });

export type FieldFormValues = z.infer<typeof fieldFormSchema>;

export const FIELD_FORM_FIELDS = [
  'fieldKey',
  'name',
  'fieldType',
  'required',
  'multiline',
  'decimalPlaces',
  'options',
] as const satisfies readonly (keyof FieldFormValues)[];

/** The option form (add, or edit in the option list). */
export const optionFormSchema = z.object({ label: optionLabelSchema, color: colorSchema });

export type OptionFormValues = z.infer<typeof optionFormSchema>;
