import { Anchor, AppShell, Burger, Flex, useMantineTheme } from '@mantine/core';
import { useDisclosure, useMediaQuery } from '@mantine/hooks';
import { useTranslation } from 'react-i18next';
import { Link, Outlet } from 'react-router';

import { SkipLink } from '@/components/SkipLink';
import { AccountLanguageSwitcher } from '@/features/account/AccountLanguageSwitcher';
import { RequireAuth } from '@/features/auth/guards';
import { NotificationBell } from '@/features/notifications/NotificationBell';

import { MainNavigation } from './MainNavigation';
import { UserMenu } from './UserMenu';

const NAVBAR_ID = 'app-navbar';
const MAIN_CONTENT_ID = 'main-content';

/** Signed-in application shell. Nothing inside renders until a session is confirmed (`RequireAuth`). */
export function AppLayout() {
  return (
    <RequireAuth>
      <AppShellLayout />
    </RequireAuth>
  );
}

/** Header, main navigation (collapsible below the `sm` breakpoint) and content. */
function AppShellLayout() {
  const { t } = useTranslation();
  const { t: tNav } = useTranslation('nav');
  const theme = useMantineTheme();
  const isDesktop = useMediaQuery(`(min-width: ${theme.breakpoints.sm})`, true, {
    getInitialValueInEffect: false,
  });
  const [navOpened, { toggle: toggleNav, close: closeNav }] = useDisclosure(false);

  // A collapsed mobile navbar is only moved off-screen; `inert` also removes it from the tab order.
  const navHidden = !isDesktop && !navOpened;

  return (
    <AppShell
      header={{ height: 56 }}
      navbar={{ width: 260, breakpoint: 'sm', collapsed: { mobile: !navOpened } }}
      padding="md"
    >
      <SkipLink targetId={MAIN_CONTENT_ID} />
      <AppShell.Header>
        {/* Spacing shrinks below `sm` so the header still fits a 320px-wide screen (WCAG reflow) with its controls at the
            44 px touch size there (NFR-104, global.css): the burger and the icons keep space of their own around their
            glyphs, so the gaps between them can go. `sm` and up keep the desktop spacing. */}
        <Flex
          h="100%"
          px={{ base: 4, sm: 'md' }}
          gap={{ base: 4, sm: 'xs' }}
          justify="space-between"
          align="center"
          wrap="nowrap"
        >
          <Flex gap={{ base: 0, sm: 'xs' }} align="center" wrap="nowrap">
            <Burger
              opened={navOpened}
              onClick={toggleNav}
              hiddenFrom="sm"
              size="sm"
              aria-label={navOpened ? tNav('close') : tNav('open')}
              aria-expanded={navOpened}
              aria-controls={NAVBAR_ID}
            />
            <Anchor component={Link} to="/" fw={700} fz={{ base: 'md', sm: 'lg' }} underline="never">
              {t('appName')}
            </Anchor>
          </Flex>
          <Flex gap={{ base: 0, sm: 6 }} align="center" wrap="nowrap">
            <AccountLanguageSwitcher />
            <NotificationBell />
            <UserMenu />
          </Flex>
        </Flex>
      </AppShell.Header>
      <AppShell.Navbar id={NAVBAR_ID} aria-label={tNav('label')} p="xs" inert={navHidden}>
        <MainNavigation onNavigate={closeNav} />
      </AppShell.Navbar>
      <AppShell.Main id={MAIN_CONTENT_ID} tabIndex={-1}>
        <Outlet />
      </AppShell.Main>
    </AppShell>
  );
}
