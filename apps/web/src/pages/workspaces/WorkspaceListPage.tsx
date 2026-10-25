import { useTranslation } from 'react-i18next';

import { PagePlaceholder } from '@/components/PagePlaceholder';

export function WorkspaceListPage() {
  const { t } = useTranslation('pages');
  return <PagePlaceholder title={t('workspaces.title')} phase={2} />;
}
