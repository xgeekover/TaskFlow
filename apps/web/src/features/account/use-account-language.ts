import { useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/errors';
import { useErrorText } from '@/components/use-error-text';
import { useSignedInUser } from '@/features/auth/session';
import { type AppLanguage, toAppLanguage } from '@/i18n/config';
import { changeLanguage } from '@/i18n/i18n';
import { notifyError } from '@/lib/notify';

import { refetchCurrentUser, useUpdateAccount } from './api';

/**
 * The UI language of a signed-in user (FR-323, SCR-17): a choice applies at once and is saved to the account, so it
 * also follows the user to other devices (D-043). If saving fails the previous language comes back — the screen never
 * claims a language the account does not have. A 409 means the account changed elsewhere: the latest settings are
 * loaded and the user is asked to choose again (no automatic overwrite — D-009).
 */
export function useAccountLanguage() {
  const queryClient = useQueryClient();
  const user = useSignedInUser();
  const { i18n } = useTranslation();
  const { t } = useTranslation('settings');
  const errorText = useErrorText();
  const update = useUpdateAccount();
  const language = toAppLanguage(i18n.resolvedLanguage);

  const recover = async (error: unknown, previous: AppLanguage) => {
    if (isApiError(error, 'VERSION_CONFLICT')) {
      const latest = await refetchCurrentUser(queryClient).catch(() => null);
      await changeLanguage(latest?.locale ?? previous);
      notifyError(t('language.conflict'));
      return;
    }
    await changeLanguage(previous);
    notifyError(t('language.saveFailed', { reason: errorText(error).message }));
  };

  const change = (next: AppLanguage) => {
    if (next === language) {
      return;
    }
    const previous = language;
    void changeLanguage(next);
    if (next === user.locale) {
      return;
    }
    update.mutate({ version: user.version, locale: next }, { onError: (error) => void recover(error, previous) });
  };

  return { language, change, saving: update.isPending };
}
