import { useTranslation } from 'react-i18next';

import { PagePlaceholder } from '@/components/PagePlaceholder';

export function PasswordResetConfirmPage() {
  const { t } = useTranslation('pages');
  return <PagePlaceholder title={t('passwordResetConfirm.title')} phase={2} />;
}
