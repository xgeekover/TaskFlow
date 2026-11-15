import { Anchor, AppShell, Burger, Flex } from '@mantine/core';
import { useDisclosure, useMediaQuery } from '@mantine/hooks';
import { useState } from 'react';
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

/**
 * Below this width the main navigation is folded behind the menu button; from it up the navigation stays open beside
 * the content (NFR-102: folded on tablets, 768–1279 px; open on desktops, 1280 px and wider). 80em = 1280 px is none of
 * Mantine's breakpoint keys (`lg` 75em, `xl` 88em), so it is a value of its own, and the one source of the media
 * query, the AppShell navbar breakpoint and the menu button.
 */
const NAV_FOLD_WIDTH = '80em';

/** Signed-in application shell. Nothing inside renders until a session is confirmed (`RequireAuth`). */
export function AppLayout() {
  return (
    <RequireAuth>
      <AppShellLayout />
    </RequireAuth>
  );
}

/** Header, main navigation (folded behind the menu button below {@link NAV_FOLD_WIDTH}) and content. */
function AppShellLayout() {
  const { t } = useTranslation();
  const { t: tNav } = useTranslation('nav');
  const isDesktop = useMediaQuery(`(min-width: ${NAV_FOLD_WIDTH})`, true, {
    getInitialValueInEffect: false,
  });
  const [navOpened, { toggle: toggleNav, close: closeNav }] = useDisclosure(false);

  // A menu opened below the fold width does not survive the wide layout: when the window reaches it, the opened state
  // is reset during that render (React renders again before committing), so back below it the navigation is folded.
  const [wasDesktop, setWasDesktop] = useState(isDesktop);
  if (isDesktop !== wasDesktop) {
    setWasDesktop(isDesktop);
    if (isDesktop) {
      closeNav();
    }
  }

  // From the fold width up the navigation is the column beside the content, whatever the menu's state: an opened
  // `mobile` navbar would be the full-width layer at the breakpoint itself (Mantine's `max-width` query includes it).
  const navCollapsed = !navOpened || isDesktop;
  // A folded navbar is only moved off-screen; `inert` also removes it from the tab order.
  const navHidden = !isDesktop && !navOpened;

  return (
    <AppShell
      header={{ height: 56 }}
      navbar={{ width: 260, breakpoint: NAV_FOLD_WIDTH, collapsed: { mobile: navCollapsed } }}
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
            {/* Only where the navigation folds: the same query as the navbar's (`hiddenFrom` takes breakpoint keys only). */}
            {isDesktop ? null : (
              <Burger
                opened={navOpened}
                onClick={toggleNav}
                size="sm"
                aria-label={navOpened ? tNav('close') : tNav('open')}
                aria-expanded={navOpened}
                aria-controls={NAVBAR_ID}
              />
            )}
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
