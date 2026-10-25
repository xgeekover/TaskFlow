import { Button } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';

import { StatusScreen } from '@/components/StatusScreen';

export function NotFoundPage() {
  const { t } = useTranslation('errors');

  return (
    <StatusScreen
      title={t('notFound.title')}
      description={t('notFound.description')}
      actions={
        <Button component={Link} to="/">
          {t('notFound.goHome')}
        </Button>
      }
    />
  );
}
