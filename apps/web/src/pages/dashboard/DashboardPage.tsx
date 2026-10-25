import { useTranslation } from 'react-i18next';

import { PagePlaceholder } from '@/components/PagePlaceholder';

export function DashboardPage() {
  const { t } = useTranslation('pages');
  return <PagePlaceholder title={t('dashboard.title')} phase={7} />;
}
