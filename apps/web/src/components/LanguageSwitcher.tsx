import { NativeSelect } from '@mantine/core';
import { useTranslation } from 'react-i18next';

import { type AppLanguage, isAppLanguage, LANGUAGE_ENDONYMS, SUPPORTED_LANGUAGES, toAppLanguage } from '@/i18n/config';
import { changeLanguage } from '@/i18n/i18n';

interface LanguageSelectProps {
  value: AppLanguage;
  onChange: (language: AppLanguage) => void;
  /** Accessible name; defaults to "Language". */
  label?: string;
  /** Shows the label above the control instead of only as its accessible name. */
  visibleLabel?: boolean;
  description?: string;
  disabled?: boolean;
  size?: 'xs' | 'sm';
}

/** Native `<select>`: keyboard and screen-reader support come from the browser. */
export function LanguageSelect({
  value,
  onChange,
  label,
  visibleLabel = false,
  description,
  disabled,
  size = 'xs',
}: LanguageSelectProps) {
  const { t } = useTranslation();
  const name = label ?? t('language.label');

  return (
    <NativeSelect
      label={visibleLabel ? name : undefined}
      aria-label={visibleLabel ? undefined : name}
      description={description}
      size={size}
      w={visibleLabel ? undefined : { base: 92, sm: 112 }}
      value={value}
      disabled={disabled}
      onChange={(event) => {
        const next = event.currentTarget.value;
        if (isAppLanguage(next)) {
          onChange(next);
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

/** Before sign-in: the choice is remembered in this browser only (D-043). */
export function LanguageSwitcher() {
  const { i18n } = useTranslation();

  return (
    <LanguageSelect
      value={toAppLanguage(i18n.resolvedLanguage)}
      onChange={(language) => {
        void changeLanguage(language);
      }}
    />
  );
}
