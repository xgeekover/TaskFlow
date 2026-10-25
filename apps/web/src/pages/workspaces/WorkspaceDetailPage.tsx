import { useTranslation } from 'react-i18next';

import { PagePlaceholder } from '@/components/PagePlaceholder';

export function WorkspaceDetailPage() {
  const { t } = useTranslation('pages');
  return <PagePlaceholder title={t('workspaceDetail.title')} phase={2} />;
}
