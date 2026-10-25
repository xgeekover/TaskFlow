import { useTranslation } from 'react-i18next';

import { PagePlaceholder } from '@/components/PagePlaceholder';

export function PasswordResetRequestPage() {
  const { t } = useTranslation('pages');
  return <PagePlaceholder title={t('passwordReset.title')} phase={2} />;
}
