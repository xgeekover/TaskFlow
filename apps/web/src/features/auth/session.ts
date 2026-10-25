import { type QueryClient, queryOptions, useQuery } from '@tanstack/react-query';
import { createContext, useContext } from 'react';

import { api, unwrap } from '@/api/client';
import { ApiError, isAuthenticationRequired } from '@/api/errors';
import type { components } from '@/api/generated/schema';

export type CurrentUser = components['schemas']['CurrentUser'];

/** Why nobody is signed in, when the app knows: the sign-in screen explains it. */
export type SignedOutReason = 'expired' | 'signedOut';

/**
 * The client's knowledge of the server session (server state, so it lives in TanStack Query — D-043, CLAUDE.md §4).
 * `user === null` means "no valid session"; `signedOutReason` says how it ended when this tab saw it end.
 */
export interface SessionState {
  user: CurrentUser | null;
  signedOutReason: SignedOutReason | null;
}

export const SESSION_QUERY_KEY = ['auth', 'session'] as const;

function isSessionKey(queryKey: readonly unknown[]): boolean {
  return queryKey[0] === SESSION_QUERY_KEY[0] && queryKey[1] === SESSION_QUERY_KEY[1];
}

/** `GET /auth/me`: 200 = signed in, 401 = no session (contract `getCurrentUser`). Other failures stay errors. */
export const sessionQueryOptions = queryOptions({
  queryKey: SESSION_QUERY_KEY,
  queryFn: async ({ client, signal }): Promise<SessionState> => {
    try {
      const user = unwrap(await api.GET('/auth/me', { signal }));
      return { user, signedOutReason: null };
    } catch (error) {
      if (error instanceof ApiError && error.status === 401) {
        // A user who was signed in a moment ago and now gets 401 lost the session (idle expiry, FR-309).
        const previous = client.getQueryData<SessionState>(SESSION_QUERY_KEY);
        const signedOutReason = previous?.user ? 'expired' : (previous?.signedOutReason ?? null);
        return { user: null, signedOutReason };
      }
      throw error;
    }
  },
});

/** Subscribes to the session and loads it if needed (guards). */
export function useSession() {
  return useQuery(sessionQueryOptions);
}

/**
 * The session as far as it is already known, without ever requesting it — for code that also runs on public screens
 * (e.g. formatting a time before sign-in), where an extra `/auth/me` call would be pointless.
 */
export function useKnownSessionUser(): CurrentUser | null {
  const { data } = useQuery({ ...sessionQueryOptions, enabled: false });
  return data?.user ?? null;
}

/**
 * The user `RequireAuth` last rendered with. Provided through context rather than read from the query in each
 * component: when the session ends (401), a child that re-renders for its own reason (e.g. showing that 401) before
 * the guard has replaced it would otherwise already see "no user" — the guard's snapshot keeps the tree consistent
 * until the guard redirects.
 */
export const SignedInUserContext = createContext<CurrentUser | null>(null);

/**
 * The signed-in user inside the protected area. `RequireAuth` renders its children only with a user, so a missing
 * user here is a programming error (a component used outside the guard).
 */
export function useSignedInUser(): CurrentUser {
  const user = useContext(SignedInUserContext);
  if (!user) {
    throw new Error('useSignedInUser() must be used below <RequireAuth>.');
  }
  return user;
}

/** Drops every cached query except the session: the next user of this browser must never see the previous one's data. */
export function clearUserData(queryClient: QueryClient): void {
  queryClient.removeQueries({ predicate: (query) => !isSessionKey(query.queryKey) });
}

/** The signed-in user changed (sign-in, registration) — or only their data did (account settings saved). */
export function setSessionUser(queryClient: QueryClient, user: CurrentUser): void {
  queryClient.setQueryData<SessionState>(SESSION_QUERY_KEY, { user, signedOutReason: null });
}

/** After sign-in or registration: a new session starts from an empty cache. */
export function startSession(queryClient: QueryClient, user: CurrentUser): void {
  clearUserData(queryClient);
  setSessionUser(queryClient, user);
}

/** After sign-out or a password reset. The guard then sends the user to the sign-in screen. */
export function endSession(queryClient: QueryClient, reason: SignedOutReason | null): void {
  queryClient.setQueryData<SessionState>(SESSION_QUERY_KEY, { user: null, signedOutReason: reason });
  clearUserData(queryClient);
}

/**
 * Global 401 handling (QueryCache/MutationCache `onError`): any request answered with 401 `AUTHENTICATION_REQUIRED`
 * means the session is gone. Marking it expired makes `RequireAuth` redirect a protected screen to
 * `/login?returnTo=…`; public screens are unaffected. A failed sign-in (`INVALID_CREDENTIALS`) is not a session loss.
 */
export function handleRequestError(queryClient: QueryClient, error: unknown, queryKey?: readonly unknown[]): void {
  if (!isAuthenticationRequired(error) || (queryKey && isSessionKey(queryKey))) {
    return;
  }
  const current = queryClient.getQueryData<SessionState>(SESSION_QUERY_KEY);
  if (current?.user) {
    queryClient.setQueryData<SessionState>(SESSION_QUERY_KEY, { user: null, signedOutReason: 'expired' });
  }
}
