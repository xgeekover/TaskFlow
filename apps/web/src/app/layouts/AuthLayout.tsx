import { Anchor, Box, Container, Group, Paper, Stack, Text } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { Link, Outlet } from 'react-router';

import { BrandMark } from '@/components/BrandMark';
import { ColorSchemeMenu } from '@/components/ColorSchemeMenu';
import { LanguageSwitcher } from '@/components/LanguageSwitcher';
import { SkipLink } from '@/components/SkipLink';

const MAIN_CONTENT_ID = 'main-content';

/**
 * Sign-in, registration and password reset. The language and the colour scheme (D-121) can be chosen before signing in,
 * at every width: they sit alone in the top row, right-aligned. Under them, above the card, the brand block (D-122,
 * login layout 1): the mark and the app name as one link to the sign-in page, and the tagline outside the link. Both
 * stay in the banner, and the DOM follows the visual order, so Tab goes skip link → language → theme → TaskFlow →
 * the card. The name is no heading: each page has its own single h1.
 */
export function AuthLayout() {
  const { t } = useTranslation();

  return (
    <Box mih="100dvh" bg="var(--tf-auth-bg)">
      <SkipLink targetId={MAIN_CONTENT_ID} />
      <Container size="xs" py="xl">
        <Box component="header" mb="xl">
          <Group justify="flex-end" gap={4} wrap="nowrap">
            <LanguageSwitcher />
            <ColorSchemeMenu />
          </Group>
          <Stack align="center" gap={6} mt="md" ta="center">
            {/* Body text colour, not the link colour (tests/app/theme.test.tsx checks it on the sign-in background);
                `underline="never"` keeps the dark scheme's link underline (global.css) off the name. */}
            <Anchor
              component={Link}
              to="/login"
              underline="never"
              c="var(--mantine-color-text)"
              fw={700}
              fz={26}
              lh={1.2}
              display="inline-flex"
              style={{ flexDirection: 'column', alignItems: 'center', gap: 6 }}
            >
              <BrandMark size={56} />
              {t('appName')}
            </Anchor>
            <Text c="dimmed" fz="sm">
              {t('tagline')}
            </Text>
          </Stack>
        </Box>
        <Paper component="main" id={MAIN_CONTENT_ID} tabIndex={-1} withBorder p="xl">
          <Outlet />
        </Paper>
      </Container>
    </Box>
  );
}
