import { type QueryClient, useMutation, useQueryClient } from '@tanstack/react-query';

import { api, unwrap } from '@/api/client';
import type { components } from '@/api/generated/schema';
import { type CurrentUser, sessionQueryOptions, setSessionUser } from '@/features/auth/session';

export type UpdateCurrentUserRequest = components['schemas']['UpdateCurrentUserRequest'];
export type ChangePasswordRequest = components['schemas']['ChangePasswordRequest'];

/** `PATCH /auth/me` with `version` (D-041 C-01): a stale version is 409, never a silent overwrite. */
export function useUpdateAccount() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (body: UpdateCurrentUserRequest) => unwrap(await api.PATCH('/auth/me', { body })),
    onSuccess: (user) => setSessionUser(queryClient, user),
  });
}

/** `POST /auth/me/password` — other sessions end, this one stays; the CSRF token rotates (contract). */
export function useChangePassword() {
  return useMutation({
    mutationFn: async (body: ChangePasswordRequest) => {
      await api.POST('/auth/me/password', { body });
      await api.csrf.refresh().catch(() => undefined);
    },
  });
}

/** Loads the latest account from the server (after a 409) and returns it. */
export async function refetchCurrentUser(queryClient: QueryClient): Promise<CurrentUser | null> {
  const session = await queryClient.fetchQuery({ ...sessionQueryOptions, staleTime: 0 });
  return session.user;
}
