import { Outlet } from 'react-router';

import { useFocusTrapRecheckGuard } from '@/app/focus/focus-trap-recheck';
import { useRouteFocus } from '@/app/router/route-focus';

/**
 * The root of every screen, signed in or out: it stays mounted across all page changes, so the app-wide focus rules
 * live here, in one place for every page — the focus on a page change (NFR-083 — `useRouteFocus`) and the guard that
 * keeps a modal's focus trap from undoing a quick second Tab out of a native date input (DEF-20261116-01 —
 * `useFocusTrapRecheckGuard`).
 */
export function RootLayout() {
  useRouteFocus();
  useFocusTrapRecheckGuard();
  return <Outlet />;
}
