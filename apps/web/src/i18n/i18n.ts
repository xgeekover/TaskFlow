import dayjs from 'dayjs';
import 'dayjs/locale/ko';
import i18next from 'i18next';
import { initReactI18next } from 'react-i18next';

import {
  type AppLanguage,
  DEFAULT_LANGUAGE,
  isAppLanguage,
  LANGUAGE_STORAGE_KEY,
  SUPPORTED_LANGUAGES,
  toAppLanguage,
} from './config';
import { defaultNS, namespaces, resources } from './resources';

export const i18n = i18next;

function readRememberedLanguage(): AppLanguage | null {
  try {
    const stored = window.localStorage.getItem(LANGUAGE_STORAGE_KEY);
    return isAppLanguage(stored) ? stored : null;
  } catch {
    // Storage can be blocked (privacy settings, sandboxed frames): fall back to the default language.
    return null;
  }
}

function rememberLanguage(language: AppLanguage): void {
  try {
    window.localStorage.setItem(LANGUAGE_STORAGE_KEY, language);
  } catch {
    // Not remembering is acceptable: the choice still applies to the current page view.
  }
}

/** Keeps everything outside React in sync with the active language: `<html lang>` (screen readers, hyphenation) and dayjs formatting. */
function applyDocumentLanguage(language: AppLanguage): void {
  document.documentElement.lang = language;
  dayjs.locale(language);
}

i18n.on('languageChanged', (language) => {
  applyDocumentLanguage(toAppLanguage(language));
});

void i18n.use(initReactI18next).init({
  resources,
  lng: readRememberedLanguage() ?? DEFAULT_LANGUAGE,
  fallbackLng: DEFAULT_LANGUAGE,
  supportedLngs: [...SUPPORTED_LANGUAGES],
  ns: namespaces,
  defaultNS,
  // Resources are bundled, so initialisation is synchronous and the first render is already translated.
  initAsync: false,
  interpolation: {
    // React escapes rendered values already.
    escapeValue: false,
  },
});

export function getCurrentLanguage(): AppLanguage {
  return toAppLanguage(i18n.resolvedLanguage);
}

/** Switches the UI language and remembers it for the next visit (before sign-in this is the only place it is kept). */
export async function changeLanguage(language: AppLanguage): Promise<void> {
  rememberLanguage(language);
  await i18n.changeLanguage(language);
}
