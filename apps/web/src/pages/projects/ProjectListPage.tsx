import { useTranslation } from 'react-i18next';

import { PagePlaceholder } from '@/components/PagePlaceholder';

export function ProjectListPage() {
  const { t } = useTranslation('pages');
  return <PagePlaceholder title={t('projects.title')} phase={3} />;
}
