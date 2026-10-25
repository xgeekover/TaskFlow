import { useTranslation } from 'react-i18next';

import { PagePlaceholder } from '@/components/PagePlaceholder';

export function RegisterPage() {
  const { t } = useTranslation('pages');
  return <PagePlaceholder title={t('register.title')} phase={2} />;
}
