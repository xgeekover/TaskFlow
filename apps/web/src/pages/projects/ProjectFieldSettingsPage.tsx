import { useTranslation } from 'react-i18next';

import { PagePlaceholder } from '@/components/PagePlaceholder';

export function ProjectFieldSettingsPage() {
  const { t } = useTranslation('pages');
  return <PagePlaceholder title={t('projectFieldSettings.title')} phase={4} />;
}
