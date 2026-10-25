import { useTranslation } from 'react-i18next';

import { PagePlaceholder } from '@/components/PagePlaceholder';

export function SettingsPage() {
  const { t } = useTranslation('pages');
  return <PagePlaceholder title={t('settings.title')} phase={2} />;
}
