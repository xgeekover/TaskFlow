import { useMemo } from 'react';
import { useTranslation } from 'react-i18next';

import { useKnownSessionUser } from '@/features/auth/session';
import { toAppLanguage } from '@/i18n/config';
import { formatDate, formatDateTime, formatFileSize, formatNumber, formatPercent, formatTime } from '@/lib/format';

/**
 * Date and time formatting in the current UI language and the signed-in user's time zone (D-007, FR-324) — the same
 * zone the server uses for "today". Before sign-in the browser's zone is used.
 */
export function useFormatters() {
  const { i18n } = useTranslation();
  const language = toAppLanguage(i18n.resolvedLanguage);
  const timeZone = useKnownSessionUser()?.timeZone;

  return useMemo(
    () => ({
      dateTime: (isoTimestamp: string) => formatDateTime(isoTimestamp, language, timeZone),
      date: (isoDate: string) => formatDate(isoDate, language),
      time: (instant: Date) => formatTime(instant, language, timeZone),
      percent: (ratio: number) => formatPercent(ratio, language),
      number: (value: number, decimalPlaces: number | null = null) => formatNumber(value, language, decimalPlaces),
      fileSize: (bytes: number) => formatFileSize(bytes, language),
    }),
    [language, timeZone],
  );
}
