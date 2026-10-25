import { useTranslation } from 'react-i18next';

import { PagePlaceholder } from '@/components/PagePlaceholder';

export function TaskDetailPage() {
  const { t } = useTranslation('pages');
  return <PagePlaceholder title={t('taskDetail.title')} phase={3} />;
}
