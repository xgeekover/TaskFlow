import { useTranslation } from 'react-i18next';

import { PagePlaceholder } from '@/components/PagePlaceholder';

export function ProjectTimelinePage() {
  const { t } = useTranslation('pages');
  return <PagePlaceholder title={t('projectTimeline.title')} phase={5} />;
}
