import { useCallback } from 'react';
import { useTranslation } from 'react-i18next';

import type { Notification } from './api';

/**
 * The sentence of a notification in the current language (SCR-16 "유형별 번역 문구"): built from its type and summary
 * fields — the server sends no text (contract `Notification`). Who caused it (`actor`, none for the due-date job) and
 * the task's title as it is now.
 */
export function useNotificationMessage(): (notification: Notification) => string {
  const { t } = useTranslation('notification');
  return useCallback(
    (notification: Notification) => {
      const values = {
        actor: notification.actor?.displayName ?? t('someone'),
        task: notification.task?.title ?? t('unknownTask'),
      };
      switch (notification.type) {
        case 'TASK_ASSIGNED':
          return t('type.TASK_ASSIGNED', values);
        case 'TASK_COMMENTED':
          return t('type.TASK_COMMENTED', values);
        case 'COMMENT_REPLIED':
          return t('type.COMMENT_REPLIED', values);
        case 'TASK_DUE_SOON':
          return t('type.TASK_DUE_SOON', values);
        case 'TASK_OVERDUE':
          return t('type.TASK_OVERDUE', values);
      }
    },
    [t],
  );
}
