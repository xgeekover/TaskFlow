import { Anchor, Box, Container, Group, Paper } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { Link, Outlet } from 'react-router';

import { LanguageSwitcher } from '@/components/LanguageSwitcher';
import { SkipLink } from '@/components/SkipLink';

const MAIN_CONTENT_ID = 'main-content';

/** Sign-in, registration and password reset. The language can be chosen before signing in. */
export function AuthLayout() {
  const { t } = useTranslation();

  return (
    <Box mih="100dvh" bg="gray.0">
      <SkipLink targetId={MAIN_CONTENT_ID} />
      <Container size="xs" py="xl">
        <Group component="header" justify="space-between" mb="xl" wrap="nowrap">
          <Anchor component={Link} to="/login" fw={700} fz="xl" underline="never">
            {t('appName')}
          </Anchor>
          <LanguageSwitcher />
        </Group>
        <Paper component="main" id={MAIN_CONTENT_ID} tabIndex={-1} withBorder p="xl">
          <Outlet />
        </Paper>
      </Container>
    </Box>
  );
}
