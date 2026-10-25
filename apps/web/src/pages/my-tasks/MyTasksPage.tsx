import { useTranslation } from 'react-i18next';

import { PagePlaceholder } from '@/components/PagePlaceholder';

export function MyTasksPage() {
  const { t } = useTranslation('pages');
  return <PagePlaceholder title={t('myTasks.title')} phase={7} />;
}
