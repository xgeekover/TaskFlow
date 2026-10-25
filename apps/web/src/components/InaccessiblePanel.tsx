import { Button, Stack, Text, Title } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';

import { usePageTitle } from '@/lib/use-page-title';

/**
 * 404 inside the app shell: "not found" and "no access" are deliberately the same message, so the screen never
 * reveals whether something exists (D-010, FR-347). The page has no other data on it.
 */
export function InaccessiblePanel() {
  const { t } = useTranslation();
  usePageTitle(t('inaccessible.title'));

  return (
    <Stack gap="md" align="flex-start" maw={560}>
      <Title order={1}>{t('inaccessible.title')}</Title>
      <Text>{t('inaccessible.description')}</Text>
      <Button component={Link} to="/">
        {t('actions.goHome')}
      </Button>
    </Stack>
  );
}
