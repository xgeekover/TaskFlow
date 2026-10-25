/** Why the sign-in screen is shown, passed as router state (never in the URL). */
export type LoginNotice = 'sessionExpired' | 'signedOut' | 'passwordReset';

const NOTICES: readonly LoginNotice[] = ['sessionExpired', 'signedOut', 'passwordReset'];

export function loginNoticeState(notice: LoginNotice): { notice: LoginNotice } {
  return { notice };
}

/** History state can hold anything (another app version, a manual `history.pushState`), so it is checked. */
export function readLoginNotice(state: unknown): LoginNotice | null {
  if (typeof state !== 'object' || state === null || !('notice' in state)) {
    return null;
  }
  return NOTICES.find((known) => known === state.notice) ?? null;
}
