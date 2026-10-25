import { useTranslation } from 'react-i18next';

import { PagePlaceholder } from '@/components/PagePlaceholder';

export function ProjectBoardPage() {
  const { t } = useTranslation('pages');
  return <PagePlaceholder title={t('projectBoard.title')} phase={5} />;
}
