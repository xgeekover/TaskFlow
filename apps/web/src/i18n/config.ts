export const SUPPORTED_LANGUAGES = ['ko', 'en'] as const;

export type AppLanguage = (typeof SUPPORTED_LANGUAGES)[number];

export const DEFAULT_LANGUAGE: AppLanguage = 'ko';

/** Remembers the language chosen before sign-in. After sign-in the user's saved locale wins (Phase 2). */
export const LANGUAGE_STORAGE_KEY = 'taskflow.language';

/**
 * Each language is labelled in its own language (endonym), so the names are
 * deliberately not translated: a Korean speaker must find "한국어" even while
 * the UI is in English. They are data about the language, not UI copy.
 */
export const LANGUAGE_ENDONYMS: Record<AppLanguage, string> = {
  ko: '한국어',
  en: 'English',
};

export function isAppLanguage(value: unknown): value is AppLanguage {
  return typeof value === 'string' && (SUPPORTED_LANGUAGES as readonly string[]).includes(value);
}

export function toAppLanguage(value: unknown): AppLanguage {
  return isAppLanguage(value) ? value : DEFAULT_LANGUAGE;
}
