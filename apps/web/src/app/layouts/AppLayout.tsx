import { Anchor, AppShell, Burger, Flex } from '@mantine/core';
import { useDisclosure, useMediaQuery } from '@mantine/hooks';
import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, Outlet } from 'react-router';

import { BrandMark } from '@/components/BrandMark';
import { ColorSchemeMenu } from '@/components/ColorSchemeMenu';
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

/**
 * From this width up (Mantine `xs`, 576 px) the header also holds the language select; below it the header keeps the
 * theme button (D-121, the user's choice Q1 = B) and leaves the language to the settings page (FR-323), so the header
 * still fits a 320 px screen with 44 px targets (NFR-104). The select is not rendered below it (not hidden by CSS), so
 * it also leaves the tab order.
 */
const HEADER_LANGUAGE_WIDTH = '36em';

/**
 * Escape is left to these: inside a dialog, a menu or a list box, or on a popup trigger whose popup is open
 * (`aria-haspopup` not `false` and `aria-expanded="true"` — Mantine 9.7.3's Combobox / Select input carries `listbox`,
 * its Menu target `menu`, its Popover target `dialog`), Escape closes that popup and not the navigation layer. An
 * expanded disclosure button (`aria-expanded` without a popup, e.g. a section's show/hide toggle) has no Escape of its
 * own: there Escape folds the layer.
 */
const OWN_ESCAPE =
  '[role="dialog"], [role="alertdialog"], [role="menu"], [role="listbox"], ' +
  '[aria-haspopup]:not([aria-haspopup="false"]):not([aria-haspopup=""])[aria-expanded="true"]';

/** The navigation's link of the current page (`aria-current`, MainNavigation), else its first link. */
function navigationLinkToFocus(navbar: HTMLElement | null): HTMLElement | null {
  return (
    navbar?.querySelector<HTMLElement>('a[aria-current="page"]') ?? navbar?.querySelector<HTMLElement>('a[href]') ?? null
  );
}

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
  const showsHeaderLanguage = useMediaQuery(`(min-width: ${HEADER_LANGUAGE_WIDTH})`, true, {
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

  const navbarRef = useRef<HTMLDivElement>(null);
  const burgerRef = useRef<HTMLButtonElement | null>(null);
  /** The menu button had the focus when it left the document (at the fold width): the focus fell to `body` with it. */
  const burgerLeftFocused = useRef(false);
  const attachBurger = useCallback((burger: HTMLButtonElement | null) => {
    burgerRef.current = burger;
    // React calls this cleanup while the button is still in the document, right before it removes the button.
    return () => {
      burgerLeftFocused.current = burger !== null && burger.ownerDocument.activeElement === burger;
      burgerRef.current = null;
    };
  }, []);

  // The focus at the fold threshold, after the DOM changed and before paint. Reaching the fold width with the focus on
  // the menu button (which is not rendered there), the focus goes into the navigation instead of to `body`; going
  // below it with the focus in the navigation (folded, so `inert`), the focus goes to the menu button.
  useLayoutEffect(() => {
    if (isDesktop) {
      if (!burgerLeftFocused.current) return;
      burgerLeftFocused.current = false;
      const focused = document.activeElement;
      if (focused === null || focused === document.body) navigationLinkToFocus(navbarRef.current)?.focus();
    } else if (navbarRef.current?.contains(document.activeElement)) {
      burgerRef.current?.focus();
    }
  }, [isDesktop]);

  // Below the fold width the opened navigation is a layer: Escape closes it and gives the focus to the menu button.
  // The listener is on the document in the capture phase, so it sees the page as it was when the key was pressed
  // (before any popup's own Escape handling changed it), and it is there only while the layer is open.
  const layerOpen = navOpened && !isDesktop;
  useEffect(() => {
    if (!layerOpen) return undefined;
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key !== 'Escape' || event.defaultPrevented || event.isComposing) return;
      const target = event.target instanceof Element ? event.target : null;
      const popup = target?.closest(OWN_ESCAPE);
      // The menu-button exception changes nothing with today's markup: the menu button carries `aria-expanded` but no
      // `aria-haspopup` (Mantine 9.7.3's Burger renders none, nor does this layout), so neither it nor an ancestor
      // matches OWN_ESCAPE and Escape on it folds the layer anyway. It stays as a defence (P8-FIX-F5, review R3): should
      // the menu button ever get `aria-haspopup`, Escape on it must still fold the layer it opened.
      if (popup && popup !== burgerRef.current) return;
      closeNav();
      burgerRef.current?.focus();
    };
    document.addEventListener('keydown', onKeyDown, true);
    return () => document.removeEventListener('keydown', onKeyDown, true);
  }, [layerOpen, closeNav]);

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
                ref={attachBurger}
                opened={navOpened}
                onClick={toggleNav}
                size="sm"
                aria-label={navOpened ? tNav('close') : tNav('open')}
                aria-expanded={navOpened}
                aria-controls={NAVBAR_ID}
              />
            )}
            {/* The mark (D-122) is decorative, so the link's name stays the app name. 22 px with a 6 px gap below `sm`,
                26 px with 8 px from `sm` up: 28 px of the 320 px header (NFR-104, p8-viewports). */}
            <Anchor
              component={Link}
              to="/"
              fw={700}
              fz={{ base: 'md', sm: 'lg' }}
              underline="never"
              display="inline-flex"
              style={{ alignItems: 'center' }}
            >
              <BrandMark size={{ base: 22, sm: 26 }} me={{ base: 6, sm: 8 }} />
              {t('appName')}
            </Anchor>
          </Flex>
          <Flex gap={{ base: 0, sm: 6 }} align="center" wrap="nowrap">
            {showsHeaderLanguage ? <AccountLanguageSwitcher /> : null}
            <ColorSchemeMenu />
            <NotificationBell />
            <UserMenu />
          </Flex>
        </Flex>
      </AppShell.Header>
      <AppShell.Navbar ref={navbarRef} id={NAVBAR_ID} aria-label={tNav('label')} p="xs" inert={navHidden}>
        <MainNavigation onNavigate={closeNav} />
      </AppShell.Navbar>
      <AppShell.Main id={MAIN_CONTENT_ID} tabIndex={-1}>
        <Outlet />
      </AppShell.Main>
    </AppShell>
  );
}
