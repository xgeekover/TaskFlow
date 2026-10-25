import { NativeSelect } from '@mantine/core';
import { useTranslation } from 'react-i18next';

import { isAppLanguage, LANGUAGE_ENDONYMS, SUPPORTED_LANGUAGES, toAppLanguage } from '@/i18n/config';
import { changeLanguage } from '@/i18n/i18n';

/** Native `<select>`: keyboard and screen-reader support come from the browser. */
export function LanguageSwitcher() {
  const { t, i18n } = useTranslation();

  return (
    <NativeSelect
      aria-label={t('language.label')}
      size="xs"
      w={{ base: 92, sm: 112 }}
      value={toAppLanguage(i18n.resolvedLanguage)}
      onChange={(event) => {
        const next = event.currentTarget.value;
        if (isAppLanguage(next)) {
          void changeLanguage(next);
        }
      }}
    >
      {SUPPORTED_LANGUAGES.map((language) => (
        <option key={language} value={language} lang={language}>
          {LANGUAGE_ENDONYMS[language]}
        </option>
      ))}
    </NativeSelect>
  );
}
