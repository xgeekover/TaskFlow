import { useCallback } from 'react';
import { useTranslation } from 'react-i18next';

import { type AppLanguage, toAppLanguage } from '@/i18n/config';

interface Named {
  nameKo: string;
  nameEn: string;
}

/** A workflow status is named by the server in both languages (D-015); the UI shows the one of its language (FR-325). */
export function statusName(status: Named, language: AppLanguage): string {
  return language === 'en' ? status.nameEn : status.nameKo;
}

/** `statusName` in the current UI language; re-renders when the language changes. */
export function useStatusName(): (status: Named) => string {
  const { i18n } = useTranslation();
  const language = toAppLanguage(i18n.resolvedLanguage);
  return useCallback((status: Named) => statusName(status, language), [language]);
}
