import { z } from 'zod';

import { validationMessage } from '@/i18n/messages';
import { LIMITS } from '@/lib/limits';
import { codePointLength } from '@/lib/text';

import { canBeDefault, STATUS_CATEGORIES } from './api';

/** `nameKo` / `nameEn`: 1–50 characters, not blank (pattern `\S`) — both are required (D-015). */
export const statusNameSchema = z
  .string()
  .trim()
  .min(1, validationMessage('statusNameRequired'))
  .refine((value) => codePointLength(value) <= LIMITS.statusNameMax, validationMessage('statusNameTooLong'));

/** A colour is `#RRGGBB` or nothing (`''` → `null`, the default colour). */
export const colorSchema = z
  .string()
  .trim()
  .refine((value) => value === '' || /^#[0-9a-fA-F]{6}$/.test(value), validationMessage('colorInvalid'));

/**
 * The status dialog. Category and "default" are chosen on creation only: the category never changes afterwards
 * (D-015a), and another status becomes the default from the status list. A new default must be NOT_STARTED or
 * IN_PROGRESS — the server refuses the combination in the same request with 400 (D-048 A-16 ①).
 */
export const statusFormSchema = z
  .object({
    nameKo: statusNameSchema,
    nameEn: statusNameSchema,
    category: z.enum(STATUS_CATEGORIES),
    color: colorSchema,
    isDefault: z.boolean(),
  })
  .superRefine((values, context) => {
    if (values.isDefault && !canBeDefault(values.category)) {
      context.addIssue({ code: 'custom', path: ['isDefault'], message: validationMessage('statusDefaultCategory') });
    }
  });

export type StatusFormValues = z.infer<typeof statusFormSchema>;

export const STATUS_FORM_FIELDS = [
  'nameKo',
  'nameEn',
  'category',
  'color',
  'isDefault',
] as const satisfies readonly (keyof StatusFormValues)[];
