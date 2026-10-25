import { useTranslation } from 'react-i18next';

import { PagePlaceholder } from '@/components/PagePlaceholder';

export function LoginPage() {
  const { t } = useTranslation('pages');
  return <PagePlaceholder title={t('login.title')} phase={2} />;
}
