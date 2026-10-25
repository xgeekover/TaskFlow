import { useTranslation } from 'react-i18next';

import { PagePlaceholder } from '@/components/PagePlaceholder';

export function NotificationsPage() {
  const { t } = useTranslation('pages');
  return <PagePlaceholder title={t('notifications.title')} phase={6} />;
}
