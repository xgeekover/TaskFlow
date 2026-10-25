import { Center, Loader, VisuallyHidden } from '@mantine/core';
import { useTranslation } from 'react-i18next';

/** Shown while the first route module loads (router `HydrateFallback`). */
export function FullPageLoader() {
  const { t } = useTranslation();

  return (
    <Center mih="100dvh" role="status">
      <Loader aria-hidden="true" />
      <VisuallyHidden>{t('loading')}</VisuallyHidden>
    </Center>
  );
}
