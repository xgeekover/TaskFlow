import { Anchor, Box, Container, Group, Paper } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { Link, Outlet } from 'react-router';

import { ColorSchemeMenu } from '@/components/ColorSchemeMenu';
import { LanguageSwitcher } from '@/components/LanguageSwitcher';
import { SkipLink } from '@/components/SkipLink';

const MAIN_CONTENT_ID = 'main-content';

/**
 * Sign-in, registration and password reset. The language and the colour scheme (D-121) can be chosen before signing in,
 * at every width.
 */
export function AuthLayout() {
  const { t } = useTranslation();

  return (
    <Box mih="100dvh" bg="var(--tf-auth-bg)">
      <SkipLink targetId={MAIN_CONTENT_ID} />
      <Container size="xs" py="xl">
        <Group component="header" justify="space-between" mb="xl" wrap="nowrap">
          <Anchor component={Link} to="/login" fw={700} fz="xl" underline="never">
            {t('appName')}
          </Anchor>
          <Group gap={4} wrap="nowrap">
            <LanguageSwitcher />
            <ColorSchemeMenu />
          </Group>
        </Group>
        <Paper component="main" id={MAIN_CONTENT_ID} tabIndex={-1} withBorder p="xl">
          <Outlet />
        </Paper>
      </Container>
    </Box>
  );
}
