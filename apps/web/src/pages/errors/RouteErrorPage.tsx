import { Button } from '@mantine/core';
import { useEffect } from 'react';
import { useTranslation } from 'react-i18next';
import { isRouteErrorResponse, Link, useRouteError } from 'react-router';

import { StatusScreen } from '@/components/StatusScreen';
import { isChunkLoadError } from '@/lib/chunk-load-error';

import { NotFoundPage } from './NotFoundPage';

/**
 * The `errorElement` of the pathless boundary child under RootLayout (`routes.tsx`), so error screens show inside
 * the root route and its route focus (NFR-083) holds for them; the root route keeps it only as the last resort for
 * an error in RootLayout itself. Replaces React Router's developer error screen with a human-readable one.
 * Technical details go to the console only.
 */
export function RouteErrorPage() {
  const error = useRouteError();
  const { t } = useTranslation('errors');
  const notFound = isRouteErrorResponse(error) && error.status === 404;

  useEffect(() => {
    if (!notFound) {
      console.error(error);
    }
  }, [error, notFound]);

  if (notFound) {
    return <NotFoundPage />;
  }

  const chunkLoadFailed = isChunkLoadError(error);

  return (
    <StatusScreen
      title={chunkLoadFailed ? t('chunkLoad.title') : t('unexpected.title')}
      description={chunkLoadFailed ? t('chunkLoad.description') : t('unexpected.description')}
      actions={
        <>
          <Button onClick={() => window.location.reload()}>{t('unexpected.reload')}</Button>
          <Button component={Link} to="/" variant="default">
            {t('unexpected.goHome')}
          </Button>
        </>
      }
    />
  );
}
