import { useTranslation } from 'react-i18next';

import { PagePlaceholder } from '@/components/PagePlaceholder';

export function ProjectOverviewPage() {
  const { t } = useTranslation('pages');
  return <PagePlaceholder title={t('projectOverview.title')} phase={3} />;
}
