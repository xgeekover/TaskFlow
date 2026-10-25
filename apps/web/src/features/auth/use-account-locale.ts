import { useEffect, useRef } from 'react';

import { changeLanguage, getCurrentLanguage } from '@/i18n/i18n';

import type { CurrentUser } from './session';

/**
 * D-043 / FR-322: when a session is (re)loaded, the account's saved language replaces the one remembered from the
 * signed-out screens. It applies once per user + saved value, so a language the user picks afterwards is not
 * immediately reverted while it is being saved.
 */
export function useApplyAccountLocale(user: CurrentUser | null): void {
  const applied = useRef<string | null>(null);
  const userId = user?.id;
  const locale = user?.locale;

  useEffect(() => {
    if (!userId || !locale) {
      return;
    }
    const signature = `${userId}:${locale}`;
    if (applied.current === signature) {
      return;
    }
    applied.current = signature;
    if (getCurrentLanguage() !== locale) {
      void changeLanguage(locale);
    }
  }, [userId, locale]);
}
