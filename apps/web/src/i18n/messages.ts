import { useCallback } from 'react';
import { useTranslation } from 'react-i18next';

import { LIMITS } from '@/lib/limits';

import type { resources } from './resources';

type Catalog = (typeof resources)['ko'];

type ValidationKey = keyof Catalog['validation'];

/** A namespace-qualified key of the validation catalogue, e.g. `validation:passwordLength`. */
export type ValidationMessage = `validation:${ValidationKey}`;

/**
 * Form errors (React Hook Form `FieldError.message`) hold a namespace-qualified translation key, never text, so a
 * message already on screen follows a language switch. This builder keeps the key checked by tsc.
 */
export function validationMessage(key: ValidationKey): ValidationMessage {
  return `validation:${key}`;
}

type LooseT = (key: string, options?: Record<string, unknown>) => string;

/**
 * Translates a message key from a form error or an error description. Every message may use the contract limits
 * (`{{passwordMax}}` …). An unknown key (a bug, or text from somewhere unexpected) shows a generic message instead
 * of a raw key.
 */
export function useTranslateMessage(): (message: string | undefined, values?: Record<string, unknown>) => string | undefined {
  const { t, i18n } = useTranslation();
  return useCallback(
    (message, values) => {
      if (!message) {
        return undefined;
      }
      const key = i18n.exists(message) ? message : 'validation:invalid';
      // The key is only known at run time, so the typed `t` overloads cannot check it (checked by `i18n.exists`).
      return (t as unknown as LooseT)(key, { ...LIMITS, ...values });
    },
    [t, i18n],
  );
}
