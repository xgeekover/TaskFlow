import { useTranslation } from 'react-i18next';

import { PagePlaceholder } from '@/components/PagePlaceholder';

export function ProjectMilestonesPage() {
  const { t } = useTranslation('pages');
  return <PagePlaceholder title={t('projectMilestones.title')} phase={5} />;
}
