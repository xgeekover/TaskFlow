import { Button } from '@mantine/core';
import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { Navigate, Outlet, useLocation, useSearchParams } from 'react-router';

import { FullPageLoader } from '@/components/FullPageLoader';
import { StatusScreen } from '@/components/StatusScreen';

import { loginNoticeState } from './login-notice';
import { LOGIN_PATH, loginPathFor, RETURN_TO_PARAM, sanitizeReturnTo } from './return-to';
import { SignedInUserContext, useSession } from './session';
import { useApplyAccountLocale } from './use-account-locale';

/**
 * Protected screens (FR-310): nothing renders until the session is known; without one the user goes to
 * `/login?returnTo=<this page>` — with a "session expired" notice when the session ended while in use (FR-309) —
 * and after an explicit sign-out to the plain sign-in screen.
 */
export function RequireAuth({ children }: { children: ReactNode }) {
  const { t } = useTranslation('auth');
  const { t: tCommon } = useTranslation();
  const location = useLocation();
  const session = useSession();
  const user = session.data?.user ?? null;
  useApplyAccountLocale(user);

  if (session.isPending) {
    return <FullPageLoader />;
  }
  if (!session.data) {
    // Neither "signed in" nor "signed out" is known (server unreachable): do not guess either way.
    return (
      <StatusScreen
        title={t('session.loadFailedTitle')}
        description={t('session.loadFailedDescription')}
        actions={<Button onClick={() => void session.refetch()}>{tCommon('actions.retry')}</Button>}
      />
    );
  }
  if (!user) {
    const reason = session.data.signedOutReason;
    if (reason === 'signedOut') {
      return <Navigate to={LOGIN_PATH} replace state={loginNoticeState('signedOut')} />;
    }
    return (
      <Navigate
        to={loginPathFor(location)}
        replace
        state={reason === 'expired' ? loginNoticeState('sessionExpired') : undefined}
      />
    );
  }
  return <SignedInUserContext value={user}>{children}</SignedInUserContext>;
}

/**
 * Sign-in and registration: a signed-in visitor is sent on to `returnTo` (only if it is a path of this app) or the
 * dashboard (FR-310). The form shows at once without waiting for the session check, which only redirects.
 */
export function GuestOnlyRoute() {
  const session = useSession();
  const [searchParams] = useSearchParams();

  if (session.data?.user) {
    return <Navigate to={sanitizeReturnTo(searchParams.get(RETURN_TO_PARAM)) ?? '/'} replace />;
  }
  return <Outlet />;
}
