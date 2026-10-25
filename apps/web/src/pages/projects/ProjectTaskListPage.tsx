import { useTranslation } from 'react-i18next';

import { PagePlaceholder } from '@/components/PagePlaceholder';

export function ProjectTaskListPage() {
  const { t } = useTranslation('pages');
  return <PagePlaceholder title={t('projectTaskList.title')} phase={5} />;
}
