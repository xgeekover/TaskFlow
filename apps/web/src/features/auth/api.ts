import { useMutation, useQueryClient } from '@tanstack/react-query';

import { api, unwrap } from '@/api/client';
import type { components } from '@/api/generated/schema';
import { rememberWorkspaceId } from '@/features/workspaces/current-workspace';
import { changeLanguage } from '@/i18n/i18n';

import { endSession, SESSION_QUERY_KEY, startSession } from './session';

export type LoginRequest = components['schemas']['LoginRequest'];
export type RegisterRequest = components['schemas']['RegisterRequest'];
export type PasswordResetRequest = components['schemas']['PasswordResetRequest'];
export type PasswordResetConfirmRequest = components['schemas']['PasswordResetConfirmRequest'];

/**
 * Sign-in, registration, sign-out and password change rotate the CSRF token (contract `getCsrfToken`), so a fresh
 * one is fetched before the next state-changing request. Failing to fetch it is not fatal: the transport fetches
 * a token on demand before the next write.
 */
function refreshCsrfToken(): Promise<void> {
  return api.csrf.refresh().catch(() => undefined);
}

export function useLogin() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (body: LoginRequest) => {
      const user = unwrap(await api.POST('/auth/login', { body }));
      await refreshCsrfToken();
      return user;
    },
    onSuccess: async (user) => {
      // D-043: once signed in, the account language wins over the one chosen on the sign-in screen.
      await changeLanguage(user.locale);
      startSession(queryClient, user);
    },
  });
}

export function useRegister() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (body: RegisterRequest) => {
      // Registration signs the new user in (201 = `CurrentUser`).
      const user = unwrap(await api.POST('/auth/register', { body }));
      await refreshCsrfToken();
      return user;
    },
    onSuccess: async (user) => {
      await changeLanguage(user.locale);
      // A new account starts in its personal workspace (SCR-02).
      rememberWorkspaceId(user.personalWorkspaceId);
      startSession(queryClient, user);
    },
  });
}

export function useLogout() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async () => {
      await api.POST('/auth/logout');
      await refreshCsrfToken();
    },
    onSuccess: () => endSession(queryClient, 'signedOut'),
  });
}

/** Always 202, whether or not the email is registered (contract `requestPasswordReset`). */
export function useRequestPasswordReset() {
  return useMutation({
    mutationFn: async (body: PasswordResetRequest) => {
      await api.POST('/auth/password-reset/request', { body });
    },
  });
}

export function useConfirmPasswordReset() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (body: PasswordResetConfirmRequest) => {
      await api.POST('/auth/password-reset/confirm', { body });
    },
    // The server ended every session of the account whose password changed. Ask again whether this browser is still
    // signed in (it may be signed in as somebody else) instead of assuming.
    onSuccess: () => queryClient.invalidateQueries({ queryKey: SESSION_QUERY_KEY }),
  });
}
