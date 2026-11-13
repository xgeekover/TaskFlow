import { Outlet } from 'react-router';

import { useRouteFocus } from '@/app/router/route-focus';

/**
 * The root of every screen, signed in or out: it stays mounted across all page changes, so the focus rules of a page
 * change (NFR-083 — `useRouteFocus`) live here, in one place for every page.
 */
export function RootLayout() {
  useRouteFocus();
  return <Outlet />;
}
